package com.mysvcs.gateway

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext

/** Deadline-sliced stream wrapper (7C.2-D.4-A): bounds every read by an overall
 *  deadline and checks interruption between 50ms slices so dispatcher
 *  cancellation unwinds blocking protocol reads promptly. */
internal class DeadlineInputStream(
    private val raw: InputStream,
    private val socket: Socket,
    private val deadlineMs: Long
) : FilterInputStream(raw) {
    override fun read(): Int {
        val one = ByteArray(1)
        val n = read(one, 0, 1)
        return if (n < 0) -1 else one[0].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        var readTotal = 0
        while (readTotal < len) {
            if (Thread.currentThread().isInterrupted) throw DriverFailureException("cancelled")
            val now = System.currentTimeMillis()
            if (now >= deadlineMs) throw DriverFailureException("timeout")
            socket.soTimeout = minOf(50L, (deadlineMs - now).coerceAtLeast(1L)).toInt()
            val r = try {
                raw.read(b, off + readTotal, len - readTotal)
            } catch (e: SocketTimeoutException) {
                continue
            }
            if (r < 0) return if (readTotal == 0) -1 else readTotal
            readTotal += r
        }
        return readTotal
    }
}

/**
 * Phase 7C.2-D.1: read-only RouterOS (binary API) and SNMPv2c GET/GETNEXT
 * drivers behind the 7C.2-C [OperationDispatcher] gate.
 *
 * Read-only by construction: the RouterOS driver only ever sends
 * `<path>/print` sentences; the SNMP driver only ever builds GetRequest /
 * GetNextRequest PDUs (no SET PDU exists in this code). Authorization,
 * allowlists, replay and policy freshness are enforced by the dispatcher
 * before these handlers run; handlers additionally resolve the authorized
 * device endpoint from the live policy and verify the device protocol.
 *
 * Credential handling: secrets arrive as CharArray provider results, are
 * converted only for the single protocol use, and the provider array is
 * zero-filled afterwards. Nothing here logs credentials, payloads or
 * exception messages — failures surface as fixed-vocabulary
 * [DriverFailureException] codes.
 */
fun interface DeviceEndpointResolver {
    fun resolve(deviceId: String): PolicyDevice?
}

// --------------------------------------------------------------- SNMP (BER)

internal object SnmpBer {
    const val TAG_INTEGER = 0x02
    const val TAG_OCTET_STRING = 0x04
    const val TAG_NULL = 0x05
    const val TAG_OID = 0x06
    const val TAG_IP_ADDRESS = 0x40
    const val TAG_COUNTER32 = 0x41
    const val TAG_GAUGE32 = 0x42
    const val TAG_TIMETICKS = 0x43
    const val TAG_NO_SUCH_OBJECT = 0x80
    const val TAG_NO_SUCH_INSTANCE = 0x81
    const val TAG_END_OF_MIB_VIEW = 0x82
    const val PDU_GET = 0xA0
    const val PDU_GETNEXT = 0xA1
    const val PDU_RESPONSE = 0xA2

    data class VarBind(val oid: String, val tag: Int, val value: ByteArray)
    data class Message(
        val version: Int,
        val community: String,
        val pduTag: Int,
        val requestId: Int,
        val errorStatus: Int,
        val varBinds: List<VarBind>
    )

    fun buildRequest(community: String, pduTag: Int, requestId: Int, oids: List<String>): ByteArray {
        val varBinds = ByteArrayOutputStream().also { out ->
            oids.forEach { oid -> out.write(tlv(0x30, tlv(TAG_OID, encodeOid(oid)) + tlv(TAG_NULL, ByteArray(0)))) }
        }.toByteArray()
        val pdu = tlv(
            pduTag,
            tlv(TAG_INTEGER, encodeInt(requestId.toLong())) +
                tlv(TAG_INTEGER, encodeInt(0)) +
                tlv(TAG_INTEGER, encodeInt(0)) +
                tlv(0x30, varBinds)
        )
        return tlv(
            0x30,
            tlv(TAG_INTEGER, encodeInt(1)) + // version 1 = SNMPv2c
                tlv(TAG_OCTET_STRING, community.toByteArray(Charsets.UTF_8)) +
                pdu
        )
    }

    /** Response builder (used by the lab fixture agent; also handy for tests). */
    fun buildResponse(community: String, requestId: Int, varBinds: List<VarBind>, errorStatus: Int = 0): ByteArray {
        val vbBytes = ByteArrayOutputStream().also { out ->
            varBinds.forEach { vb -> out.write(tlv(0x30, tlv(TAG_OID, encodeOid(vb.oid)) + tlv(vb.tag, vb.value))) }
        }.toByteArray()
        val pdu = tlv(
            PDU_RESPONSE,
            tlv(TAG_INTEGER, encodeInt(requestId.toLong())) +
                tlv(TAG_INTEGER, encodeInt(errorStatus.toLong())) +
                tlv(TAG_INTEGER, encodeInt(0)) +
                tlv(0x30, vbBytes)
        )
        return tlv(
            0x30,
            tlv(TAG_INTEGER, encodeInt(1)) +
                tlv(TAG_OCTET_STRING, community.toByteArray(Charsets.UTF_8)) +
                pdu
        )
    }

    fun parse(bytes: ByteArray): Message? = try {
        var pos = 0
        val root = readTlv(bytes, pos) ?: return null
        if (root.tag != 0x30) return null
        pos = root.contentStart
        val end = root.contentStart + root.length
        val versionTlv = readTlv(bytes, pos) ?: return null; pos = versionTlv.next
        val communityTlv = readTlv(bytes, pos) ?: return null; pos = communityTlv.next
        val pdu = readTlv(bytes, pos) ?: return null
        if (pdu.next > end && pdu.tag !in 0xA0..0xA8) return null
        var p = pdu.contentStart
        val reqId = readTlv(bytes, p) ?: return null; p = reqId.next
        val errStatus = readTlv(bytes, p) ?: return null; p = errStatus.next
        val errIndex = readTlv(bytes, p) ?: return null; p = errIndex.next
        val vbList = readTlv(bytes, p) ?: return null
        val varBinds = mutableListOf<VarBind>()
        var q = vbList.contentStart
        val vbEnd = vbList.contentStart + vbList.length
        while (q < vbEnd) {
            val vb = readTlv(bytes, q) ?: return null
            var r = vb.contentStart
            val oidTlv = readTlv(bytes, r) ?: return null; r = oidTlv.next
            val valTlv = readTlv(bytes, r) ?: return null
            varBinds.add(
                VarBind(
                    decodeOid(bytes.copyOfRange(oidTlv.contentStart, oidTlv.contentStart + oidTlv.length)),
                    valTlv.tag,
                    bytes.copyOfRange(valTlv.contentStart, valTlv.contentStart + valTlv.length)
                )
            )
            q = vb.next
        }
        Message(
            version = BigInteger(bytes.copyOfRange(versionTlv.contentStart, versionTlv.contentStart + versionTlv.length)).toInt(),
            community = String(bytes.copyOfRange(communityTlv.contentStart, communityTlv.contentStart + communityTlv.length), Charsets.UTF_8),
            pduTag = pdu.tag,
            requestId = BigInteger(bytes.copyOfRange(reqId.contentStart, reqId.contentStart + reqId.length)).toInt(),
            errorStatus = BigInteger(bytes.copyOfRange(errStatus.contentStart, errStatus.contentStart + errStatus.length)).toInt(),
            varBinds = varBinds
        )
    } catch (_: Exception) {
        null
    }

    fun formatValue(vb: VarBind): String = when (vb.tag) {
        TAG_INTEGER -> BigInteger(vb.value).toString()
        TAG_COUNTER32, TAG_GAUGE32, TAG_TIMETICKS ->
            if (vb.value.isEmpty()) "0" else BigInteger(1, vb.value).toString()
        TAG_OCTET_STRING -> {
            val s = String(vb.value, Charsets.UTF_8)
            if (s.all { !it.isISOControl() }) s else vb.value.joinToString("") { "%02x".format(it) }
        }
        TAG_OID -> decodeOid(vb.value)
        TAG_IP_ADDRESS -> vb.value.joinToString(".") { (it.toInt() and 0xFF).toString() }
        TAG_NULL -> "null"
        TAG_NO_SUCH_OBJECT -> "noSuchObject"
        TAG_NO_SUCH_INSTANCE -> "noSuchInstance"
        TAG_END_OF_MIB_VIEW -> "endOfMibView"
        else -> vb.value.joinToString("") { "%02x".format(it) }
    }

    internal fun encodeInt(v: Long): ByteArray = BigInteger.valueOf(v).toByteArray()

    fun encodeOid(oid: String): ByteArray {
        val arcs = oid.trim().trimStart('.').split(".").map { it.toInt() }
        require(arcs.size >= 2) { "oid" }
        val out = ByteArrayOutputStream()
        out.write(arcs[0] * 40 + arcs[1])
        for (arc in arcs.drop(2)) {
            if (arc == 0) { out.write(0); continue }
            var v = arc
            val stack = mutableListOf<Int>()
            while (v > 0) { stack.add(v and 0x7F); v = v ushr 7 }
            for (i in stack.size - 1 downTo 0) {
                var b = stack[i]
                if (i != 0) b = b or 0x80
                out.write(b)
            }
        }
        return out.toByteArray()
    }

    fun decodeOid(content: ByteArray): String {
        if (content.isEmpty()) return "."
        val arcs = mutableListOf<Long>()
        val first = content[0].toInt() and 0xFF
        val a = when { first < 40 -> 0; first < 80 -> 1; else -> 2 }
        arcs.add(a.toLong()); arcs.add((first - 40 * a).toLong())
        var cur = 0L
        for (i in 1 until content.size) {
            val b = content[i].toInt() and 0xFF
            cur = (cur shl 7) or (b and 0x7F).toLong()
            if ((b and 0x80) == 0) { arcs.add(cur); cur = 0L }
        }
        return "." + arcs.joinToString(".")
    }

    internal data class Tlv(val tag: Int, val length: Int, val contentStart: Int, val next: Int)

    internal fun readTlv(bytes: ByteArray, pos: Int): Tlv? {
        if (pos + 2 > bytes.size) return null
        val tag = bytes[pos].toInt() and 0xFF
        var p = pos + 1
        var len = bytes[p++].toInt() and 0xFF
        if ((len and 0x80) != 0) {
            val n = len and 0x7F
            if (n == 0 || n > 4 || p + n > bytes.size) return null
            len = 0
            repeat(n) { len = (len shl 8) or (bytes[p++].toInt() and 0xFF) }
        }
        if (p + len > bytes.size) return null
        return Tlv(tag, len, p, p + len)
    }

    internal fun tlv(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val len = content.size
        if (len < 0x80) out.write(len)
        else {
            val lb = mutableListOf<Int>()
            var v = len
            while (v > 0) { lb.add(v and 0xFF); v = v ushr 8 }
            out.write(0x80 or lb.size)
            for (i in lb.size - 1 downTo 0) out.write(lb[i])
        }
        out.write(content)
        return out.toByteArray()
    }

}

/** UDP exchange for SNMP. Implementations must honor [deadlineMs] and thread interruption. */
fun interface SnmpUdpTransport {
    fun exchange(host: String, port: Int, packet: ByteArray, deadlineMs: Long): ByteArray
}

/** Default DatagramSocket transport: sliced receives so dispatcher cancellation is prompt. */
class DatagramSnmpTransport : SnmpUdpTransport {
    override fun exchange(host: String, port: Int, packet: ByteArray, deadlineMs: Long): ByteArray {
        DatagramSocket().use { sock ->
            val addr = InetAddress.getByName(host.trim())
            sock.send(DatagramPacket(packet, packet.size, addr, port))
            val buf = ByteArray(8192)
            while (true) {
                if (Thread.currentThread().isInterrupted) throw DriverFailureException("cancelled")
                val remaining = deadlineMs - System.currentTimeMillis()
                if (remaining <= 0) throw SocketTimeoutException("snmp deadline")
                sock.soTimeout = minOf(remaining, 50L).toInt().coerceAtLeast(1)
                val rx = DatagramPacket(buf, buf.size)
                try {
                    sock.receive(rx)
                    return rx.data.copyOf(rx.length)
                } catch (e: SocketTimeoutException) {
                    // Slice elapsed: loop to re-check deadline/interruption.
                }
            }
        }
    }
}

/** SNMPv2c read-only GET/GETNEXT handler. Community is a read-only credential at the device. */
class SnmpReadHandler(
    private val resolver: DeviceEndpointResolver,
    private val communityProvider: (deviceId: String) -> CharArray?,
    private val transport: SnmpUdpTransport = DatagramSnmpTransport(),
    private val ioTimeoutMs: Long = 2_000L
) : OperationHandler {
    private val requestIds = AtomicInteger(1000)

    override fun execute(request: OperationRequest): Map<String, String> = execute(request, Long.MAX_VALUE)

    override fun execute(request: OperationRequest, deadlineMs: Long): Map<String, String> {
        // Dispatcher overall deadline bounds every exchange (and the whole walk);
        // ioTimeoutMs is the per-exchange slice within it.
        val opDeadline = minOf(deadlineMs, System.currentTimeMillis() + ioTimeoutMs.coerceAtLeast(1L) * 8L)
        return executeInternal(request, opDeadline)
    }

    private fun executeInternal(request: OperationRequest, opDeadline: Long): Map<String, String> {
        val params = request.params
        val device = resolver.resolve(request.deviceId) ?: throw DriverFailureException("device-unresolved")
        if (!device.proto.equals("udp", ignoreCase = true)) throw DriverFailureException("device-proto-mismatch")
        val communityChars = communityProvider(request.deviceId) ?: throw DriverFailureException("unconfigured")
        val community: String = try {
            String(communityChars)
        } finally {
            communityChars.fill('\u0000')
        }
        if (community.isBlank()) throw DriverFailureException("unconfigured")
        return when (params) {
            is OperationParams.SnmpGet -> {
                val vb = exchange(device, community, SnmpBer.PDU_GET, params.oid, opDeadline)
                mapOf("oid" to vb.oid, "value" to SnmpBer.formatValue(vb))
            }
            is OperationParams.SnmpWalk -> walk(device, community, params, opDeadline)
            else -> throw DriverFailureException("params-mismatch")
        }
    }

    private fun walk(device: PolicyDevice, community: String, params: OperationParams.SnmpWalk, opDeadline: Long): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        var current = params.rootOid
        var count = 0
        while (count < params.maxEntries) {
            if (Thread.currentThread().isInterrupted) throw DriverFailureException("cancelled")
            val vb = try {
                exchange(device, community, SnmpBer.PDU_GETNEXT, current, opDeadline)
            } catch (e: DriverFailureException) {
                if (e.code == "timeout" && count > 0) break // partial walk is a usable reading
                throw e
            }
            if (vb.tag == SnmpBer.TAG_END_OF_MIB_VIEW) break
            if (vb.oid == current || !vb.oid.startsWith(params.rootOid)) break
            out["$count.oid"] = vb.oid
            out["$count.value"] = SnmpBer.formatValue(vb)
            count++
            current = vb.oid
        }
        out["count"] = count.toString()
        return out
    }

    private fun exchange(device: PolicyDevice, community: String, pduTag: Int, oid: String, opDeadline: Long): SnmpBer.VarBind {
        val requestId = requestIds.incrementAndGet()
        val packet = SnmpBer.buildRequest(community, pduTag, requestId, listOf(oid))
        val perExchange = System.currentTimeMillis() + ioTimeoutMs.coerceAtLeast(1L)
        val effectiveDeadline = minOf(perExchange, opDeadline)
        val response = try {
            transport.exchange(device.host, device.port, packet, effectiveDeadline)
        } catch (e: SocketTimeoutException) {
            throw DriverFailureException("timeout")
        } catch (e: IOException) {
            throw DriverFailureException("transport-failure")
        }
        val msg = SnmpBer.parse(response) ?: throw DriverFailureException("bad-response")
        if (msg.pduTag != SnmpBer.PDU_RESPONSE) throw DriverFailureException("bad-response")
        if (msg.community != community) throw DriverFailureException("community-mismatch")
        if (msg.requestId != requestId) throw DriverFailureException("response-id-mismatch")
        if (msg.errorStatus != 0) throw DriverFailureException("snmp-error-${msg.errorStatus}")
        return msg.varBinds.firstOrNull() ?: throw DriverFailureException("bad-response")
    }
}

// ------------------------------------------------------------ RouterOS API

/** RouterOS binary-API wire codec (mirrors the app driver framing). */
internal object RouterOsWire {
    data class Sentence(val type: String, val attrs: Map<String, String>)

    fun encodeSentence(words: List<String>): ByteArray {
        val out = ByteArrayOutputStream()
        for (w in words) {
            val b = w.toByteArray(Charsets.UTF_8)
            writeLength(out, b.size)
            out.write(b)
        }
        out.write(0)
        return out.toByteArray()
    }

    fun readSentence(input: InputStream): Sentence? {
        val words = mutableListOf<String>()
        while (true) {
            val len = readLength(input) ?: return null
            if (len == 0) break
            if (len > 1_048_576) throw IOException("word too large")
            val buf = ByteArray(len)
            var read = 0
            while (read < len) {
                val r = input.read(buf, read, len - read)
                if (r < 0) throw EOFException("eof in word")
                read += r
            }
            words.add(String(buf, Charsets.UTF_8))
        }
        if (words.isEmpty()) return null
        val attrs = LinkedHashMap<String, String>()
        for (w in words.drop(1)) {
            if (w.startsWith("=")) {
                val body = w.substring(1)
                val eq = body.indexOf('=')
                if (eq > 0) attrs[body.substring(0, eq)] = body.substring(eq + 1) else attrs[body] = ""
            }
        }
        return Sentence(words.first(), attrs)
    }

    fun execute(input: InputStream, output: OutputStream, words: List<String>): List<Sentence> {
        output.write(encodeSentence(words))
        output.flush()
        val result = mutableListOf<Sentence>()
        while (true) {
            val s = readSentence(input) ?: break
            result.add(s)
            if (s.type == "!done" || s.type == "!fatal" || s.type == "!trap") break
        }
        return result
    }

    private fun writeLength(out: ByteArrayOutputStream, len: Int) {
        when {
            len < 0x80 -> out.write(len)
            len < 0x4000 -> { val v = len or 0x8000; out.write((v shr 8) and 0xFF); out.write(v and 0xFF) }
            len < 0x200000 -> { val v = len or 0xC00000; out.write((v shr 16) and 0xFF); out.write((v shr 8) and 0xFF); out.write(v and 0xFF) }
            len < 0x10000000 -> { val v = len or 0xE0000000.toInt(); out.write((v shr 24) and 0xFF); out.write((v shr 16) and 0xFF); out.write((v shr 8) and 0xFF); out.write(v and 0xFF) }
            else -> { out.write(0xF0); out.write((len shr 24) and 0xFF); out.write((len shr 16) and 0xFF); out.write((len shr 8) and 0xFF); out.write(len and 0xFF) }
        }
    }

    private fun readLength(input: InputStream): Int? {
        val first = input.read()
        if (first < 0) return null
        fun nextByte(): Int { val b = input.read(); if (b < 0) throw EOFException(); return b }
        return when {
            (first and 0x80) == 0 -> first
            (first and 0xC0) == 0x80 -> ((first and 0x3F) shl 8) or nextByte()
            (first and 0xE0) == 0xC0 -> ((first and 0x1F) shl 16) or (nextByte() shl 8) or nextByte()
            (first and 0xF0) == 0xE0 -> ((first and 0x0F) shl 24) or (nextByte() shl 16) or (nextByte() shl 8) or nextByte()
            else -> (nextByte() shl 24) or (nextByte() shl 16) or (nextByte() shl 8) or nextByte()
        }
    }
}

/**
 * RouterOS binary-API read-only handler (8728 plain, 8729 TLS when the
 * authorized device port is 8729). Sends ONLY `<path>/print` sentences.
 * Supports single-stage login and the legacy MD5 challenge stage.
 */
class RouterOsReadHandler(
    private val resolver: DeviceEndpointResolver,
    private val username: String,
    private val passwordProvider: (deviceId: String) -> CharArray?,
    private val ioTimeoutMs: Int = 4_000,
    private val connectTimeoutMs: Int = 3_500,
    private val sslContext: SSLContext? = null,
    private val socketConnector: (host: String, port: Int, useTls: Boolean) -> Socket = { host, port, useTls -> defaultConnect(host, port, useTls, null, 3_500) },
    private val usernameProvider: (deviceId: String) -> String = { username }
) : OperationHandler {

    override fun execute(request: OperationRequest): Map<String, String> = execute(request, Long.MAX_VALUE)

    override fun execute(request: OperationRequest, deadlineMs: Long): Map<String, String> {
        val opDeadline = minOf(deadlineMs, System.currentTimeMillis() + ioTimeoutMs.toLong().coerceAtLeast(1L))
        val params = request.params as? OperationParams.RouterOsRead ?: throw DriverFailureException("params-mismatch")
        val device = resolver.resolve(request.deviceId) ?: throw DriverFailureException("device-unresolved")
        if (!device.proto.equals("tcp", ignoreCase = true)) throw DriverFailureException("device-proto-mismatch")
        val effectiveUsername = usernameProvider(request.deviceId).trim()
        if (effectiveUsername.isBlank()) throw DriverFailureException("unconfigured")
        val passwordChars = passwordProvider(request.deviceId) ?: throw DriverFailureException("unconfigured")
        val password: String = try {
            String(passwordChars)
        } finally {
            passwordChars.fill('\u0000')
        }
        if (password.isEmpty()) throw DriverFailureException("unconfigured")

        val useTls = device.port == 8729
        val connector: (String, Int, Boolean) -> Socket =
            if (sslContext != null) ({ h, p, u -> defaultConnect(h, p, u, sslContext, connectTimeoutMs) }) else socketConnector
        val socket = try {
            connector(device.host.trim(), device.port, useTls)
        } catch (e: SocketTimeoutException) {
            throw DriverFailureException("timeout")
        } catch (e: Exception) {
            throw DriverFailureException("connect-failed")
        }
        socket.use { sock ->
            val input = DeadlineInputStream(sock.getInputStream(), sock, opDeadline)
            val output = sock.getOutputStream()
            try {
                if (Thread.currentThread().isInterrupted) throw DriverFailureException("cancelled")
                authenticate(input, output, effectiveUsername, password)
                if (Thread.currentThread().isInterrupted) throw DriverFailureException("cancelled")
                val command = if (params.path.endsWith("/print")) params.path else "${params.path}/print"
                val words = mutableListOf(command)
                params.query?.takeIf { it.isNotBlank() }?.let { words.add("?$it") }
                val sentences = RouterOsWire.execute(input, output, words)
                if (sentences.any { it.type == "!trap" }) throw DriverFailureException("trap")
                if (sentences.any { it.type == "!fatal" }) throw DriverFailureException("fatal")
                val rows = sentences.filter { it.type == "!re" }
                val reading = LinkedHashMap<String, String>()
                reading["rows"] = rows.size.toString()
                if (rows.size == 1) reading.putAll(rows.single().attrs)
                else rows.forEachIndexed { idx, s -> s.attrs.forEach { (k, v) -> reading["$idx.$k"] = v } }
                return reading
            } catch (e: DriverFailureException) {
                throw e
            } catch (e: SocketTimeoutException) {
                throw DriverFailureException("timeout")
            } catch (e: EOFException) {
                throw DriverFailureException("transport-eof")
            } catch (e: IOException) {
                throw DriverFailureException("transport-failure")
            }
        }
    }

    private fun authenticate(input: InputStream, output: OutputStream, username: String, password: String) {
        val first = RouterOsWire.execute(input, output, listOf("/login", "=name=$username", "=password=$password"))
        if (first.any { it.type == "!trap" || it.type == "!fatal" }) throw DriverFailureException("auth-failed")
        val challengeHex = first.firstOrNull { it.type == "!done" }?.attrs?.get("ret")
        if (!challengeHex.isNullOrBlank()) {
            val challenge = try {
                challengeHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            } catch (_: Exception) {
                throw DriverFailureException("auth-failed")
            }
            val md5 = MessageDigest.getInstance("MD5").apply {
                update(0.toByte())
                update(password.toByteArray(Charsets.UTF_8))
                update(challenge)
            }.digest()
            val response = "00" + md5.joinToString("") { "%02x".format(it) }
            val second = RouterOsWire.execute(input, output, listOf("/login", "=name=$username", "=response=$response"))
            if (second.any { it.type == "!trap" || it.type == "!fatal" }) throw DriverFailureException("auth-failed")
        }
    }

    companion object {
        fun defaultConnect(host: String, port: Int, useTls: Boolean, sslContext: SSLContext?, timeoutMs: Int): Socket {
            val trimmed = host.trim()
            if (!useTls) {
                return Socket().apply { connect(InetSocketAddress(trimmed, port), timeoutMs.coerceAtLeast(1)) }
            }
            val ctx = sslContext ?: SSLContext.getDefault()
            val sock = ctx.socketFactory.createSocket() as javax.net.ssl.SSLSocket
            // Verified TLS (7C.2-D.4-B.2): HTTPS endpoint identification rejects
            // certificates issued for a different host/IP; SNI set for DNS names.
            val params = ctx.defaultSSLParameters
            params.endpointIdentificationAlgorithm = "HTTPS"
            if (!isIpLiteral(trimmed)) {
                params.serverNames = listOf(javax.net.ssl.SNIHostName(trimmed))
            }
            sock.sslParameters = params
            sock.connect(InetSocketAddress(trimmed, port), timeoutMs.coerceAtLeast(1))
            sock.startHandshake()
            return sock
        }

        private fun isIpLiteral(host: String): Boolean =
            host.matches(Regex("\\d{1,3}(\\.\\d{1,3}){3}")) || host.contains(':')
    }
}

/** Factory wiring the D.1 read-only handlers that have credentials configured. */
object GatewayDeviceDrivers {
    fun readOnlyHandlers(
        resolver: DeviceEndpointResolver,
        snmpCommunityProvider: ((deviceId: String) -> CharArray?)? = null,
        routerOsUsername: String = "",
        routerOsPasswordProvider: ((deviceId: String) -> CharArray?)? = null,
        routerOsUsernameProvider: ((deviceId: String) -> String)? = null,
        routerOsSslContext: SSLContext? = null,
        snmpTransport: SnmpUdpTransport = DatagramSnmpTransport(),
        snmpIoTimeoutMs: Long = 2_000L,
        routerOsIoTimeoutMs: Int = 4_000,
        // 7C.2-D.4-C.1: when a v3 credential provider is supplied, SNMPv3 handlers
        // are registered INSTEAD of v2c (explicit version selection — v2c is never
        // used as a downgrade fallback for v3-profiled deployments).
        snmpV3CredentialProvider: ((deviceId: String) -> SnmpV3Credential?)? = null,
        snmpV3OidAllowlists: Map<String, List<String>> = emptyMap(),
        snmpV3UseSha256: Boolean = false,
        // 7C.2-D.4-C.2: RouterOS REST is a SEPARATE operation/handler, registered
        // only when explicitly enabled (below). No fallback between REST and the
        // binary API in either direction.
        routerOsRestEnabled: Boolean = false,
        routerOsRestUsernameProvider: ((deviceId: String) -> String)? = null,
        routerOsRestPasswordProvider: ((deviceId: String) -> CharArray?)? = null,
        routerOsRestEndpointAllowlists: Map<String, List<String>> = emptyMap()
    ): Map<OperationType, OperationHandler> {
        val out = mutableMapOf<OperationType, OperationHandler>()
        if (snmpV3CredentialProvider != null) {
            val snmp3 = SnmpV3ReadHandler(
                resolver, snmpV3CredentialProvider, snmpV3OidAllowlists,
                snmpTransport, snmpIoTimeoutMs, snmpV3UseSha256
            )
            out[OperationType.SNMP_GET] = snmp3
            out[OperationType.SNMP_WALK] = snmp3
        } else if (snmpCommunityProvider != null) {
            val snmp = SnmpReadHandler(resolver, snmpCommunityProvider, snmpTransport, snmpIoTimeoutMs)
            out[OperationType.SNMP_GET] = snmp
            out[OperationType.SNMP_WALK] = snmp
        }
        if (routerOsPasswordProvider != null && (routerOsUsername.isNotBlank() || routerOsUsernameProvider != null)) {
            out[OperationType.ROUTEROS_READ] = RouterOsReadHandler(
                resolver, routerOsUsername, routerOsPasswordProvider,
                ioTimeoutMs = routerOsIoTimeoutMs, sslContext = routerOsSslContext,
                usernameProvider = routerOsUsernameProvider ?: { routerOsUsername }
            )
        }
        if (routerOsRestEnabled && routerOsRestPasswordProvider != null && routerOsRestUsernameProvider != null) {
            out[OperationType.ROUTEROS_REST_READ] = RouterOsRestReadHandler(
                resolver = resolver,
                usernameProvider = routerOsRestUsernameProvider,
                passwordProvider = routerOsRestPasswordProvider,
                endpointAllowlists = routerOsRestEndpointAllowlists,
                sslContext = routerOsSslContext
            )
        }
        return out
    }
}
