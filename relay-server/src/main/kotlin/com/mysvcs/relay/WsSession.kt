package com.mysvcs.relay

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.SequenceInputStream
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/**
 * RFC6455 WebSocket session for the relay mux (Phase 7C.1).
 * Ops mirror the HTTP pipe: ping (reachability probe), udp (one exchange),
 * open/write/close (TCP streaming channels). All targets are allowlisted
 * per gateway exactly like the HTTP pipe. Client frames must be masked
 * (RFC6455 §5.3); oversize frames are rejected with close code 1009.
 */
object WsSession {

    private const val OP_CONT = 0x0
    private const val OP_TEXT = 0x1
    private const val OP_BINARY = 0x2
    private const val OP_CLOSE = 0x8
    private const val OP_PING = 0x9
    private const val OP_PONG = 0xA

    internal class FrameIdleTimeout : Exception()

    /**
     * Raw-socket WebSocket session. The JDK HttpServer cannot be used for the
     * upgrade: its request-body stream is length-delimited by Content-Length
     * (absent on upgrade requests), so frames would read as instant EOF.
     * The broker therefore listens for WS on a dedicated raw socket port,
     * performs the RFC6455 handshake manually, and preserves any frame bytes
     * that arrived in the same packet as the handshake headers.
     */
    fun serveSocket(
        socket: Socket,
        config: BrokerConfig,
        store: GatewayStore,
        registry: ChannelRegistry,
        audit: AuditLog,
        gatewayLinks: GatewayLinkRegistry,
        authenticate: (String?) -> GatewayRecord?
    ) {
        socket.tcpNoDelay = true
        socket.keepAlive = true
        val rawIn: InputStream = socket.getInputStream()
        val output: OutputStream = socket.getOutputStream()
        socket.soTimeout = 10_000
        // --- handshake: read until end of HTTP headers (cap 64 KiB) ---
        val headerBuf = ByteArrayOutputStream()
        var leftover = ByteArray(0)
        var headerText: String? = null
        try {
            val chunk = ByteArray(4096)
            while (headerText == null) {
                val n = rawIn.read(chunk)
                if (n < 0) { try { socket.close() } catch (_: Exception) { }; return }
                headerBuf.write(chunk, 0, n)
                if (headerBuf.size() > 65_536) { writeSimple(socket, "HTTP/1.1 400 Bad Request"); return }
                val all = headerBuf.toByteArray()
                val idx = indexOfDoubleCrlf(all)
                if (idx >= 0) {
                    headerText = String(all, 0, idx, Charsets.ISO_8859_1)
                    leftover = all.copyOfRange(idx + 4, all.size)
                }
            }
        } catch (_: Exception) {
            try { socket.close() } catch (_: Exception) { }
            return
        }
        val headers = parseHeaders(headerText!!)
        val bearer = headers["authorization"]?.removePrefix("Bearer ")?.trim()
        val gw = authenticate(bearer)
        if (gw == null) {
            audit.log(null, null, "ws-auth", null, "denied")
            writeSimple(socket, "HTTP/1.1 401 Unauthorized")
            return
        }
        val key = headers["sec-websocket-key"]?.takeIf { it.isNotBlank() }
        val upgrade = headers["upgrade"] ?: ""
        if (key == null || !upgrade.equals("websocket", ignoreCase = true)) {
            writeSimple(socket, "HTTP/1.1 400 Bad Request")
            return
        }
        val accept = Base64.getEncoder().encodeToString(
            MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.ISO_8859_1))
        )
        output.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n").toByteArray(Charsets.ISO_8859_1))
        output.flush()
        socket.soTimeout = 120_000 // idle between frames: we send a ping and keep waiting
        val input: InputStream = SequenceInputStream(ByteArrayInputStream(leftover), rawIn) 
        store.heartbeat(gw)
        val sendLock = Any()
        val myChannels = ConcurrentHashMap.newKeySet<String>()

        fun sendText(msg: String) {
            val payload = msg.toByteArray(Charsets.UTF_8)
            synchronized(sendLock) {
                writeFrame(output, OP_TEXT, payload, fin = true)
                output.flush()
            }
        }
        fun sendRaw(opcode: Int, payload: ByteArray) {
            synchronized(sendLock) {
                writeFrame(output, opcode, payload, fin = true)
                output.flush()
            }
        }

        // Phase 7C.2-B: independent gateway runtime link (dial-out identity +
        // config sync + heartbeat). Carries NO device traffic in this phase.
        if (headers["x-mysvcs-role"].equals("gateway", ignoreCase = true)) {
            serveGatewaySession(socket, gw, input, store, gatewayLinks, audit, ::sendText, ::sendRaw)
            return
        }

        val broker = WsBroker82(config, store, registry, audit)
        val fragBuf = java.io.ByteArrayOutputStream()
        var fragActive = false
        try {
            audit.log(gw.gatewayId, gw.companyId, "ws-open", null, "ok")
            loop@ while (true) {
                val frame = try {
                    readFrame(input, config.maxMessageBytes)
                } catch (_: FrameIdleTimeout) {
                    sendRaw(OP_PING, ByteArray(0))
                    continue@loop
                } ?: break@loop
                store.touch(gw)
                when (frame.opcode) {
                    OP_PING -> sendRaw(OP_PONG, frame.payload)
                    OP_PONG -> { }
                    OP_CLOSE -> {
                        sendRaw(OP_CLOSE, frame.payload)
                        break@loop
                    }
                    OP_TEXT, OP_BINARY -> {
                        fragBuf.reset()
                        fragBuf.write(frame.payload)
                        fragActive = !frame.fin
                        if (frame.fin) {
                            val msg = String(fragBuf.toByteArray(), Charsets.UTF_8)
                            fragBuf.reset(); fragActive = false
                            if (!broker.dispatch(msg, gw, myChannels, ::sendText)) break@loop
                        }
                    }
                    OP_CONT -> {
                        if (!fragActive) { sendText("{\"op\":\"error\",\"error\":\"unexpected-continuation\"}"); continue@loop }
                        fragBuf.write(frame.payload)
                        if (fragBuf.size() > config.maxMessageBytes) {
                            sendRaw(OP_CLOSE, byteArrayOf(0x03, 0xF1.toByte())) // 1009
                            break@loop
                        }
                        if (frame.fin) {
                            val msg = String(fragBuf.toByteArray(), Charsets.UTF_8)
                            fragBuf.reset(); fragActive = false
                            if (!broker.dispatch(msg, gw, myChannels, ::sendText)) break@loop
                        }
                    }
                    else -> sendText("{\"op\":\"error\",\"error\":\"bad-opcode\"}")
                }
            }
        } catch (_: Exception) {
            // Client went away mid-frame: cleanup below.
        } finally {
            for (id in myChannels) registry.close(id, gw.gatewayId, "ws-session-end")
            audit.log(gw.gatewayId, gw.companyId, "ws-close", null, "ok")
            try { socket.close() } catch (_: Exception) { }
        }
    }

    /** Gateway-role session: hello/config/heartbeat/revoke frames only. */
    private fun serveGatewaySession(
        socket: Socket,
        gw: GatewayRecord,
        input: InputStream,
        store: GatewayStore,
        gatewayLinks: GatewayLinkRegistry,
        audit: AuditLog,
        sendText: (String) -> Unit,
        sendRaw: (Int, ByteArray) -> Unit
    ) {
        val link = GatewayLink(gw.gatewayId, gw.companyId, sendText) {
            try { socket.close() } catch (_: Exception) { }
        }
        gatewayLinks.register(link)
        store.heartbeat(gw)
        sendText(JsonMini.objJson(
            "op" to JsonMini.strField("hello-ok"),
            "gatewayId" to JsonMini.strField(gw.gatewayId),
            "companyId" to JsonMini.strField(gw.companyId),
            "label" to JsonMini.strField(gw.label),
            "expiresAtMs" to gw.expiresAtMs.toString(),
            "configVersion" to gw.configVersion.toString(),
            "serverTimeMs" to System.currentTimeMillis().toString()
        ))
        link.send(GatewayLinkRegistry.configFrame(gw))
        try {
            loop@ while (true) {
                val frame = try {
                    readFrame(input, 64 * 1024)
                } catch (_: FrameIdleTimeout) {
                    sendRaw(OP_PING, ByteArray(0))
                    continue@loop
                } ?: break@loop
                when (frame.opcode) {
                    OP_PING -> sendRaw(OP_PONG, frame.payload)
                    OP_PONG -> { }
                    OP_CLOSE -> { sendRaw(OP_CLOSE, frame.payload); break@loop }
                    OP_TEXT, OP_BINARY -> {
                        val msg = String(frame.payload, Charsets.UTF_8)
                        val body = try { JsonMini.asObject(JsonMini.parse(msg)) } catch (_: Exception) { null }
                        when (body?.let { JsonMini.str(it, "op") }) {
                            "heartbeat" -> {
                                val now = System.currentTimeMillis()
                                store.heartbeat(gw, now)
                                store.touch(gw, now)
                                sendText(JsonMini.objJson(
                                    "op" to JsonMini.strField("heartbeat-ok"),
                                    "gatewayId" to JsonMini.strField(gw.gatewayId),
                                    "expiresAtMs" to gw.expiresAtMs.toString(),
                                    "configVersion" to gw.configVersion.toString(),
                                    "serverTimeMs" to now.toString()
                                ))
                            }
                            "operation-result" -> {
                                // Phase 7C.2-C: gateway reports a dispatched operation outcome.
                                // Phase 7C.2-E.1-A: correlated to the submitting application
                                // request (field-sanitized at ingress in the registry).
                                // Audit identifiers + outcome only — never result payloads.
                                val reqId = JsonMini.str(body, "requestId") ?: "-"
                                val result = JsonMini.str(body, "result") ?: "-"
                                gatewayLinks.completePending(gw.gatewayId, body)
                                audit.log(gw.gatewayId, gw.companyId, "gateway-operation", reqId.take(36), result.take(24))
                            }
                            "config-request" -> link.send(GatewayLinkRegistry.configFrame(gw))
                            "hello" -> { /* duplicate hello on a live link: re-send config */
                                link.send(GatewayLinkRegistry.configFrame(gw))
                            }
                            else -> sendText("{\"op\":\"error\",\"error\":\"unknown-gateway-op\"}")
                        }
                    }
                    else -> sendText("{\"op\":\"error\",\"error\":\"bad-opcode\"}")
                }
            }
        } catch (_: Exception) {
            // Gateway went away mid-session: cleanup below.
        } finally {
            gatewayLinks.unregister(gw.gatewayId)
            audit.log(gw.gatewayId, gw.companyId, "gateway-link", null, "ok", "disconnected")
            try { socket.close() } catch (_: Exception) { }
        }
    }

    internal class Frame(val fin: Boolean, val opcode: Int, val payload: ByteArray)

    private fun writeSimple(socket: Socket, statusLine: String) {
        try {
            socket.getOutputStream().write(("$statusLine\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").toByteArray(Charsets.ISO_8859_1))
            socket.getOutputStream().flush()
        } catch (_: Exception) { } finally {
            try { socket.close() } catch (_: Exception) { }
        }
    }

    private fun indexOfDoubleCrlf(b: ByteArray): Int {
        for (i in 0 until b.size - 3) {
            if (b[i] == '\r'.code.toByte() && b[i + 1] == '\n'.code.toByte() && b[i + 2] == '\r'.code.toByte() && b[i + 3] == '\n'.code.toByte()) return i
        }
        return -1
    }

    private fun parseHeaders(text: String): Map<String, String> {
        val out = HashMap<String, String>()
        for (line in text.split("\r\n").drop(1)) {
            val c = line.indexOf(':')
            if (c > 0) out[line.substring(0, c).trim().lowercase()] = line.substring(c + 1).trim()
        }
        return out
    }

    /** Returns null on clean EOF / close-handshake start. Throws on oversize; [FrameIdleTimeout] when idle between frames. */
    internal fun readFrame(input: InputStream, maxPayload: Int): Frame? {
        val b0 = try { input.read() } catch (_: SocketTimeoutException) { throw FrameIdleTimeout() }
        if (b0 < 0) return null
        val fin = (b0 and 0x80) != 0
        val opcode = b0 and 0x0F
        val b1 = input.read()
        if (b1 < 0) return null
        val masked = (b1 and 0x80) != 0
        var len = (b1 and 0x7F).toLong()
        if (len == 126L) {
            val hi = input.read(); val lo = input.read()
            if (hi < 0 || lo < 0) return null
            len = ((hi shl 8) or lo).toLong()
        } else if (len == 127L) {
            var v = 0L
            repeat(8) { val b = input.read(); if (b < 0) return null; v = (v shl 8) or b.toLong() }
            len = v
        }
        if (len > maxPayload && opcode != OP_CLOSE) throw IllegalArgumentException("frame too large")
        val maskKey = if (masked) ByteArray(4).also { readFully(input, it) } else null
        val payload = ByteArray(len.toInt())
        readFully(input, payload)
        if (maskKey != null) {
            for (i in payload.indices) payload[i] = (payload[i].toInt() xor maskKey[i % 4].toInt()).toByte()
        }
        return Frame(fin, opcode, payload)
    }

    private fun readFully(input: InputStream, buf: ByteArray) {
        var off = 0
        while (off < buf.size) {
            val n = input.read(buf, off, buf.size - off)
            if (n < 0) throw java.io.EOFException("unexpected EOF in frame")
            off += n
        }
    }

    internal fun writeFrame(output: OutputStream, opcode: Int, payload: ByteArray, fin: Boolean) {
        val b0 = ((if (fin) 0x80 else 0x00) or (opcode and 0x0F)).toByte()
        output.write(b0.toInt())
        when {
            payload.size < 126 -> output.write(payload.size)
            payload.size <= 0xFFFF -> {
                output.write(126)
                output.write((payload.size ushr 8) and 0xFF)
                output.write(payload.size and 0xFF)
            }
            else -> {
                output.write(127)
                val len = payload.size.toLong()
                for (shift in 56 downTo 0 step 8) output.write(((len ushr shift) and 0xFF).toInt())
            }
        }
        output.write(payload)
    }
}

/** Op dispatch for one WebSocket session, isolated for testability. */
internal class WsBroker82(
    private val config: BrokerConfig,
    private val store: GatewayStore,
    private val registry: ChannelRegistry,
    private val audit: AuditLog
) {
    /** Returns false when the session should terminate. */
    fun dispatch(
        text: String,
        gw: GatewayRecord,
        myChannels: MutableSet<String>,
        sendText: (String) -> Unit
    ): Boolean {
        val body = try {
            JsonMini.asObject(JsonMini.parse(text))
        } catch (_: Exception) {
            sendText("{\"op\":\"error\",\"error\":\"bad-json\"}")
            return true
        }
        val op = JsonMini.str(body, "op") ?: ""
        when (op) {
            "ping" -> {
                val host = JsonMini.str(body, "host")?.trim()?.takeIf { it.isNotBlank() }
                val port = JsonMini.int(body, "port")
                if (host == null || port !in 1..65535) {
                    sendText("{\"op\":\"error\",\"error\":\"bad-target\"}"); return true
                }
                if (!store.isAuthorized(gw, host, port, DeviceProto.TCP)) {
                    audit.log(gw.gatewayId, gw.companyId, "ws-ping", "$host:$port", "denied", "not-allowlisted")
                    sendText("{\"op\":\"error\",\"error\":\"unauthorized\"}"); return true
                }
                val ok = try {
                    ChannelRegistry.connect(host, port, 3_000, useTls = false).use { true }
                } catch (_: Exception) { false }
                audit.log(gw.gatewayId, gw.companyId, "ws-ping", "$host:$port", if (ok) "ok" else "error", if (ok) "pong" else "unreachable")
                sendText(if (ok) "{\"op\":\"pong\"}" else "{\"op\":\"error\",\"error\":\"unreachable\"}")
            }
            "udp" -> {
                val host = JsonMini.str(body, "host")?.trim()?.takeIf { it.isNotBlank() }
                val port = JsonMini.int(body, "port")
                val dataB64 = JsonMini.str(body, "data") ?: ""
                val payload = try { Base64.getDecoder().decode(dataB64) } catch (_: Exception) { null }
                if (host == null || port !in 1..65535 || payload == null) {
                    sendText("{\"op\":\"error\",\"error\":\"bad-request\"}"); return true
                }
                if (!store.isAuthorized(gw, host, port, DeviceProto.UDP)) {
                    audit.log(gw.gatewayId, gw.companyId, "ws-udp", "$host:$port", "denied", "not-allowlisted")
                    sendText("{\"op\":\"error\",\"error\":\"unauthorized\"}"); return true
                }
                if (payload.size > config.maxMessageBytes) {
                    sendText("{\"op\":\"error\",\"error\":\"too-large\"}"); return true
                }
                try {
                    val replyBytes = udpExchangeOnce(host, port, payload, config.udpTimeoutMs)
                    audit.log(gw.gatewayId, gw.companyId, "ws-udp", "$host:$port", "ok", "bytes=${replyBytes.size}")
                    sendText(JsonMini.objJson(
                        "op" to JsonMini.strField("udp"),
                        "data" to JsonMini.strField(Base64.getEncoder().encodeToString(replyBytes))
                    ))
                } catch (_: SocketTimeoutException) {
                    sendText(JsonMini.objJson("op" to JsonMini.strField("udp"), "data" to JsonMini.strField("")))
                } catch (_: Exception) {
                    sendText("{\"op\":\"error\",\"error\":\"udp-failed\"}")
                }
            }
            "open" -> {
                val host = JsonMini.str(body, "host")?.trim()?.takeIf { it.isNotBlank() }
                val port = JsonMini.int(body, "port")
                val tls = JsonMini.bool(body, "tls")
                if (host == null || port !in 1..65535) {
                    sendText("{\"op\":\"error\",\"error\":\"bad-target\"}"); return true
                }
                if (!store.isAuthorized(gw, host, port, DeviceProto.TCP)) {
                    audit.log(gw.gatewayId, gw.companyId, "ws-open-channel", "$host:$port", "denied", "not-allowlisted")
                    sendText("{\"op\":\"error\",\"error\":\"unauthorized\"}"); return true
                }
                if (registry.countFor(gw.gatewayId) >= config.maxChannelsPerGateway) {
                    sendText("{\"op\":\"error\",\"error\":\"channel-limit\"}"); return true
                }
                val socket = try {
                    ChannelRegistry.connect(host, port, config.tcpConnectTimeoutMs, useTls = tls)
                } catch (_: Exception) {
                    audit.log(gw.gatewayId, gw.companyId, "ws-open-channel", "$host:$port", "error", "connect-failed")
                    sendText("{\"op\":\"error\",\"error\":\"connect-failed\"}"); return true
                }
                var chRef: TcpChannel? = null
                val ch = registry.create(gw, host, port, socket,
                    onEof = {
                        val c = chRef
                        if (c != null) {
                            sendText(JsonMini.objJson(
                                "op" to JsonMini.strField("closed"),
                                "channel" to JsonMini.strField(c.channelId)
                            ))
                            registry.close(c.channelId, gw.gatewayId, "peer-eof")
                            myChannels.remove(c.channelId)
                        }
                    }
                )
                if (ch == null) {
                    try { socket.close() } catch (_: Exception) { }
                    sendText("{\"op\":\"error\",\"error\":\"channel-limit\"}"); return true
                }
                chRef = ch
                myChannels.add(ch.channelId)
                audit.log(gw.gatewayId, gw.companyId, "ws-open-channel", "$host:$port", "ok")
                sendText(JsonMini.objJson(
                    "op" to JsonMini.strField("opened"),
                    "channel" to JsonMini.strField(ch.channelId)
                ))
                // Arm the push consumer (flushes anything the device sent early), then reply opened.
                ch.armPushConsumer { bytes ->
                    sendText(JsonMini.objJson(
                        "op" to JsonMini.strField("data"),
                        "channel" to JsonMini.strField(ch.channelId),
                        "data" to JsonMini.strField(Base64.getEncoder().encodeToString(bytes))
                    ))
                }
            }
            "write" -> {
                val chId = JsonMini.str(body, "channel") ?: ""
                val ch = registry.get(chId, gw.gatewayId)
                val data = try { Base64.getDecoder().decode(JsonMini.str(body, "data") ?: "") } catch (_: Exception) { null }
                if (ch == null || data == null) {
                    sendText("{\"op\":\"error\",\"error\":\"unknown-channel\"}"); return true
                }
                if (data.size > config.maxMessageBytes) {
                    sendText("{\"op\":\"error\",\"error\":\"too-large\"}"); return true
                }
                try {
                    ch.write(data)
                } catch (_: Exception) {
                    sendText("{\"op\":\"error\",\"error\":\"write-failed\"}")
                }
            }
            "close" -> {
                val chId = JsonMini.str(body, "channel") ?: ""
                if (registry.close(chId, gw.gatewayId, "ws-client-close")) myChannels.remove(chId)
            }
            else -> sendText("{\"op\":\"error\",\"error\":\"unknown-op\"}")
        }
        return true
    }
}
