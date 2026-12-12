package com.mysvcs.gateway

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.math.BigInteger
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Phase 7C.2-D.2 controlled local SSH fixtures: an in-JVM minimal SSH
 * server (DH group14-sha256, aes128-ctr, hmac-sha2-256, RSA host key,
 * password auth, exec channel) on loopback. The server framing/crypto is
 * implemented here independently of the client under test (shared only
 * the SshWire serializers), so handshake/auth/exec interop is genuinely
 * exercised. Synthetic credentials and host key only; no real devices.
 */
class GatewaySshDriverTest {

    private var now = System.currentTimeMillis()
    private var nonceSeq = 0
    private val dispatchers = mutableListOf<OperationDispatcher>()
    private val closables = mutableListOf<Closeable>()
    private lateinit var server: FixtureSshServer

    @Before
    fun setUp() {
        server = FixtureSshServer()
        closables.add(Closeable { server.close() })
    }

    @After
    fun tearDown() {
        dispatchers.forEach { runCatching { it.shutdown() } }
        dispatchers.clear()
        closables.forEach { runCatching { it.close() } }
        closables.clear()
    }

    // ------------------------------------------------------------- fixtures

    private enum class Mode { NORMAL, EXIT1, TOOLARGE, HANG, SHA1SIG }

    private inner class FixtureSshServer {
        val socket = ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
        val port: Int get() = socket.localPort
        val keyPair: KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val hostKeyBlob: ByteArray = run {
            val pub = keyPair.public as RSAPublicKey
            SshWire.payload(SshWire.string("ssh-rsa"), SshWire.mpint(pub.publicExponent), SshWire.mpint(pub.modulus))
        }
        val fingerprint: String = sshHostKeyFingerprint(hostKeyBlob)
        val accepts = AtomicInteger(0)
        val authAttempts = AtomicInteger(0)
        val authUsers = Collections.synchronizedList(mutableListOf<String>())
        val execCommands = Collections.synchronizedList(mutableListOf<String>())
        val channelOpens = AtomicInteger(0)
        @Volatile var mode = Mode.NORMAL
        @Volatile var expectedPassword = "fixture-ssh-pass"
        @Volatile var running = true
        val thread = Thread({ serveLoop() }, "fixture-ssh").apply { isDaemon = true; start() }

        fun close() {
            running = false
            runCatching { socket.close() }
        }

        private fun serveLoop() {
            while (running) {
                val client = try { socket.accept() } catch (_: Exception) { break }
                accepts.incrementAndGet()
                try { handle(client) } catch (_: Exception) { } finally { runCatching { client.close() } }
            }
        }

        private fun handle(client: Socket) {
            client.soTimeout = 10_000
            val input = client.getInputStream()
            val output = client.getOutputStream()
            output.write("SSH-2.0-FixtureServer_1.0\r\n".toByteArray(Charsets.US_ASCII))
            output.flush()
            val clientVersion = readVersionLine(input)
            if (mode == Mode.HANG) { Thread.sleep(15_000); return }

            val peer = ServerTransport(client, input, output)
            val clientKexInit = peer.readPacket() ?: return
            val serverKexInit = SshWire.payload(
                byteArrayOf(20), ByteArray(16).also { SecureRandom().nextBytes(it) },
                SshWire.nameList(listOf("diffie-hellman-group14-sha256")),
                SshWire.nameList(listOf("rsa-sha2-256", "ssh-rsa")),
                SshWire.nameList(listOf("aes128-ctr")),
                SshWire.nameList(listOf("aes128-ctr")),
                SshWire.nameList(listOf("hmac-sha2-256")),
                SshWire.nameList(listOf("hmac-sha2-256")),
                SshWire.nameList(listOf("none")),
                SshWire.nameList(listOf("none")),
                SshWire.string(ByteArray(0)), SshWire.string(ByteArray(0)),
                SshWire.bool(false), SshWire.u32(0)
            )
            peer.sendPacket(serverKexInit)
            val dhInit = peer.readPacket() ?: return
            val dr = SshWire.Reader(dhInit)
            if (dr.byte() != 30) return
            val e = dr.mpint()
            val p = SshWire.GROUP14_PRIME
            val y = BigInteger(256, SecureRandom()).mod(p - BigInteger.ONE) + BigInteger.ONE
            val f = SshWire.GROUP14_GENERATOR.modPow(y, p)
            val k = e.modPow(y, p)
            val h = sha256(
                SshWire.string(clientVersion) + SshWire.string("SSH-2.0-FixtureServer_1.0") +
                    SshWire.string(clientKexInit) + SshWire.string(serverKexInit) +
                    SshWire.string(hostKeyBlob) + SshWire.mpint(e) + SshWire.mpint(f) + SshWire.mpint(k)
            )
            val privateKey = keyPair.private as RSAPrivateKey
            // 7C.2-D.4-B.2 fixture mode: legacy SHA1 (ssh-rsa) signature must be rejected.
            val sigAlg = if (mode == Mode.SHA1SIG) "SHA1withRSA" else "SHA256withRSA"
            val sig = Signature.getInstance(sigAlg).apply {
                initSign(privateKey); update(h)
            }.sign()
            val sigBlob = SshWire.payload(
                SshWire.string(if (mode == Mode.SHA1SIG) "ssh-rsa" else "rsa-sha2-256"),
                SshWire.string(sig)
            )
            peer.sendPacket(
                SshWire.payload(
                    byteArrayOf(31), SshWire.string(hostKeyBlob), SshWire.mpint(f), SshWire.string(sigBlob)
                )
            )
            val newKeys = peer.readPacket() ?: return
            if (newKeys.isEmpty() || (newKeys[0].toInt() and 0xFF) != 21) return
            peer.sendPacket(byteArrayOf(21))
            fun derive(letter: String, len: Int): ByteArray {
                val base = SshWire.mpint(k) + h + letter.toByteArray(Charsets.US_ASCII) + h
                return sha256(base).copyOf(len)
            }
            peer.enableCrypto(
                encKey = derive("D", 16), encIv = derive("B", 16), encMacKey = derive("F", 32),
                decKey = derive("C", 16), decIv = derive("A", 16), decMacKey = derive("E", 32)
            )

            var clientChannelId = -1L
            while (true) {
                val packet = peer.readPacket() ?: return
                if (packet.isEmpty()) continue
                val r = SshWire.Reader(packet)
                when (r.byte()) {
                    5 -> {
                        val service = String(r.string(), Charsets.UTF_8)
                        peer.sendPacket(SshWire.payload(byteArrayOf(6), SshWire.string(service)))
                    }
                    50 -> {
                        val user = String(r.string(), Charsets.UTF_8)
                        r.string() // service
                        val method = String(r.string(), Charsets.UTF_8)
                        r.bool() // has password
                        val password = String(r.string(), Charsets.UTF_8)
                        authUsers.add(user)
                        authAttempts.incrementAndGet()
                        if (method == "password" && password == expectedPassword) {
                            peer.sendPacket(byteArrayOf(52))
                        } else {
                            peer.sendPacket(SshWire.payload(byteArrayOf(51), SshWire.string("password"), SshWire.bool(false)))
                        }
                    }
                    90 -> {
                        channelOpens.incrementAndGet()
                        val type = String(r.string(), Charsets.UTF_8)
                        clientChannelId = r.u32()
                        if (type != "session") {
                            peer.sendPacket(SshWire.payload(byteArrayOf(92), SshWire.u32(clientChannelId), SshWire.u32(1), SshWire.string("unknown channel type")))
                            return
                        }
                        peer.sendPacket(
                            SshWire.payload(
                                byteArrayOf(91), SshWire.u32(clientChannelId), SshWire.u32(0),
                                SshWire.u32(1_000_000), SshWire.u32(32_768)
                            )
                        )
                    }
                    98 -> {
                        val wanted = r.u32()
                        val reqType = String(r.string(), Charsets.UTF_8)
                        val wantReply = r.bool()
                        if (reqType == "exec") {
                            val command = String(r.string(), Charsets.UTF_8)
                            execCommands.add(command)
                            if (wantReply) peer.sendPacket(SshWire.payload(byteArrayOf(99), SshWire.u32(wanted)))
                            val stdout: ByteArray
                            val status: Long
                            when (mode) {
                                Mode.TOOLARGE -> { stdout = ByteArray(2000) { 'x'.code.toByte() }; status = 0 }
                                Mode.EXIT1 -> { stdout = "boom\n".toByteArray(); status = 1 }
                                else -> { stdout = "uptime-line\nsecond-line\n".toByteArray(); status = 0 }
                            }
                            var off = 0
                            while (off < stdout.size) {
                                val chunk = stdout.copyOfRange(off, minOf(stdout.size, off + 512))
                                peer.sendPacket(SshWire.payload(byteArrayOf(94), SshWire.u32(0), SshWire.string(chunk)))
                                off += chunk.size
                            }
                            peer.sendPacket(
                                SshWire.payload(
                                    byteArrayOf(98), SshWire.u32(0), SshWire.string("exit-status"),
                                    SshWire.bool(false), SshWire.u32(status)
                                )
                            )
                            peer.sendPacket(SshWire.payload(byteArrayOf(96), SshWire.u32(0)))
                            peer.sendPacket(SshWire.payload(byteArrayOf(97), SshWire.u32(0)))
                            return
                        }
                        if (wantReply) peer.sendPacket(SshWire.payload(byteArrayOf(100), SshWire.u32(wanted)))
                    }
                    else -> { /* ignore */ }
                }
            }
        }

        private fun readVersionLine(input: java.io.InputStream): String {
            val sb = StringBuilder()
            while (true) {
                val b = input.read()
                if (b < 0 || b == '\n'.code) break
                sb.append(b.toChar())
            }
            return sb.toString().trimEnd('\r')
        }

        private fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

        /** Server-side packet transport (independent reimplementation of client framing). */
        private inner class ServerTransport(
            private val socket: Socket,
            private val input: java.io.InputStream,
            private val output: java.io.OutputStream
        ) {
            private var encCipher: Cipher? = null
            private var decCipher: Cipher? = null
            private var encMac: Mac? = null
            private var decMac: Mac? = null
            private var seqOut = 0L
            private var seqIn = 0L
            private val random = SecureRandom()

            fun enableCrypto(encKey: ByteArray, encIv: ByteArray, encMacKey: ByteArray, decKey: ByteArray, decIv: ByteArray, decMacKey: ByteArray) {
                encCipher = Cipher.getInstance("AES/CTR/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(encKey, "AES"), IvParameterSpec(encIv)) }
                decCipher = Cipher.getInstance("AES/CTR/NoPadding").apply { init(Cipher.DECRYPT_MODE, SecretKeySpec(decKey, "AES"), IvParameterSpec(decIv)) }
                encMac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(encMacKey, "HmacSHA256")) }
                decMac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(decMacKey, "HmacSHA256")) }
            }

            fun sendPacket(payload: ByteArray) {
                val blockSize = if (encCipher != null) 16 else 8
                var paddingLen = blockSize - ((payload.size + 5) % blockSize)
                if (paddingLen < 4) paddingLen += blockSize
                val padding = ByteArray(paddingLen).also { random.nextBytes(it) }
                val plain = SshWire.u32((payload.size + 1 + paddingLen).toLong()) + byteArrayOf(paddingLen.toByte()) + payload + padding
                val outBytes = if (encCipher != null) {
                    val encrypted = encCipher!!.update(plain.copyOfRange(4, plain.size))
                    val mac = encMac!!.run { reset(); update(SshWire.u32(seqOut)); update(plain); doFinal() }
                    plain.copyOf(4) + encrypted + mac
                } else plain
                synchronized(output) { output.write(outBytes); output.flush() }
                seqOut++
            }

            fun readPacket(): ByteArray? {
                val lenBytes = ByteArray(4)
                if (!readExact(lenBytes)) return null
                val packetLen = ((lenBytes[0].toLong() and 0xFF) shl 24) or ((lenBytes[1].toLong() and 0xFF) shl 16) or
                    ((lenBytes[2].toLong() and 0xFF) shl 8) or (lenBytes[3].toLong() and 0xFF)
                if (packetLen < 1 || packetLen > 256_000) return null
                val body = ByteArray(packetLen.toInt())
                if (!readExact(body)) return null
                val plainBody: ByteArray
                if (decCipher != null) {
                    plainBody = decCipher!!.update(body)
                    val macBytes = ByteArray(32)
                    if (!readExact(macBytes)) return null
                    val expected = decMac!!.run {
                        reset(); update(SshWire.u32(seqIn)); update(lenBytes); update(plainBody); doFinal()
                    }
                    if (!MessageDigest.isEqual(expected, macBytes)) return null
                } else plainBody = body
                seqIn++
                val paddingLen = plainBody[0].toInt() and 0xFF
                val payloadLen = plainBody.size - 1 - paddingLen
                if (payloadLen < 0) return null
                return plainBody.copyOfRange(1, 1 + payloadLen)
            }

            private fun readExact(buf: ByteArray): Boolean {
                var read = 0
                while (read < buf.size) {
                    val r = input.read(buf, read, buf.size - read)
                    if (r < 0) return false
                    read += r
                }
                return true
            }
        }
    }

    // -------------------------------------------------------------- helpers

    private fun policy(allowedOps: Set<OperationType> = OperationType.ALL) = GatewayPolicy(
        gatewayId = "gw-1", companyId = "lab-co", siteId = "site-a", policyVersion = 1,
        policyExpiresAtMs = now + 3_600_000L, appliedAtMs = now,
        devices = listOf(PolicyDevice("dev-cpe", "127.0.0.1", server.port, "tcp", "site-a", OperationType.ALL)),
        allowedOps = allowedOps, maxConcurrentOps = 4, opTimeoutMs = 10_000L
    )

    private fun handler(
        p: GatewayPolicy,
        pins: Map<String, String> = mapOf("dev-cpe" to server.fingerprint),
        commands: Map<String, String> = mapOf("device-uptime" to "uptime"),
        passwordProvider: (deviceId: String) -> CharArray? = { "fixture-ssh-pass".toCharArray() },
        ioTimeoutMs: Long = 10_000L,
        maxOutputBytes: Int = 65_536
    ) = SshReadHandler(
        resolver = DeviceEndpointResolver { id -> p.device(id) },
        username = "fixture-user",
        passwordProvider = passwordProvider,
        hostKeyPins = pins,
        commandMap = commands,
        ioTimeoutMs = ioTimeoutMs,
        maxOutputBytes = maxOutputBytes
    )

    private fun dispatcher(p: GatewayPolicy, h: OperationHandler) = OperationDispatcher(
        policyProvider = { p },
        handlers = mapOf(OperationType.SSH_READ to h),
        clock = { now }
    ).also { dispatchers.add(it) }

    private fun request(readingKey: String = "device-uptime") = OperationRequest(
        nonce = "ssh-${++nonceSeq}", gatewayId = "gw-1", companyId = "lab-co", siteId = "site-a",
        deviceId = "dev-cpe", operation = OperationType.SSH_READ,
        params = OperationParams.SshRead(readingKey),
        issuedAtMs = now, expiresAtMs = now + 60_000L
    )

    // ---------------------------------------------------------------- tests

    @Test
    fun execSucceedsThroughDispatcherWithExactMappedCommandAndWipedPassword() {
        val p = policy()
        val passwordChars = "fixture-ssh-pass".toCharArray()
        val h = handler(p, passwordProvider = { passwordChars })
        val result = dispatcher(p, h).dispatch(request())

        assertTrue("expected Success got $result", result is OperationResult.Success)
        val reading = (result as OperationResult.Success).reading
        assertEquals("0", reading["exit"])
        assertTrue("stdout should carry fixture lines: $reading", reading["stdout"]!!.contains("uptime-line"))
        assertEquals(listOf("uptime"), server.execCommands.toList())
        assertEquals(listOf("fixture-user"), server.authUsers.toList())
        assertTrue("password provider array must be wiped", passwordChars.all { it == '\u0000' })
        assertFalse("password must not leak into the result", result.toString().contains("fixture-ssh-pass"))
    }

    @Test
    fun hostKeyMismatchFailsBeforeAuthentication() {
        val wrongPin = "SHA256:" + java.util.Base64.getEncoder().withoutPadding()
            .encodeToString(ByteArray(32) { 0x41 })
        val p = policy()
        val result = dispatcher(p, handler(p, pins = mapOf("dev-cpe" to wrongPin))).dispatch(request())

        assertTrue("expected Failed got $result", result is OperationResult.Failed)
        assertEquals("host-key-mismatch", (result as OperationResult.Failed).detail)
        assertEquals(0, server.authAttempts.get())
        assertEquals(0, server.execCommands.size)
    }

    @Test
    fun unpinnedDeviceFailsBeforeConnecting() {
        val p = policy()
        val acceptsBefore = server.accepts.get()
        val result = dispatcher(p, handler(p, pins = emptyMap())).dispatch(request())

        assertTrue("expected Failed got $result", result is OperationResult.Failed)
        assertEquals("host-key-unpinned", (result as OperationResult.Failed).detail)
        assertEquals(acceptsBefore, server.accepts.get())
    }

    @Test
    fun unknownReadingFailsBeforeConnecting() {
        val p = policy()
        val acceptsBefore = server.accepts.get()
        val result = dispatcher(p, handler(p)).dispatch(request("arbitrary-command-key"))

        assertTrue("expected Failed got $result", result is OperationResult.Failed)
        assertEquals("unknown-reading", (result as OperationResult.Failed).detail)
        assertEquals(acceptsBefore, server.accepts.get())
        assertEquals(0, server.execCommands.size)
    }

    @Test
    fun wrongPasswordFailsSanitized() {
        val p = policy()
        val result = dispatcher(p, handler(p, passwordProvider = { "wrong-pass".toCharArray() })).dispatch(request())

        assertTrue("expected Failed got $result", result is OperationResult.Failed)
        assertEquals("auth-failed", (result as OperationResult.Failed).detail)
        assertEquals(1, server.authAttempts.get())
        assertFalse(result.toString().contains("wrong-pass"))
        assertEquals(0, server.execCommands.size)
    }

    @Test
    fun sha1RsaSignatureRejectedBeforeAuthentication() {
        server.mode = Mode.SHA1SIG
        val p = policy()
        val result = dispatcher(p, handler(p)).dispatch(request())

        assertTrue("expected Failed got $result", result is OperationResult.Failed)
        assertEquals("host-key-type-unsupported", (result as OperationResult.Failed).detail)
        assertEquals("SHA1 signatures must never reach password authentication", 0, server.authAttempts.get())
        assertEquals(0, server.execCommands.size)
    }

    @Test
    fun nonZeroExitStatusFails() {
        server.mode = Mode.EXIT1
        val p = policy()
        val result = dispatcher(p, handler(p)).dispatch(request())

        assertTrue("expected Failed got $result", result is OperationResult.Failed)
        assertEquals("exit-status-1", (result as OperationResult.Failed).detail)
    }

    @Test
    fun outputBeyondCapFails() {
        server.mode = Mode.TOOLARGE
        val p = policy()
        val result = dispatcher(p, handler(p, maxOutputBytes = 1024)).dispatch(request())

        assertTrue("expected Failed got $result", result is OperationResult.Failed)
        assertEquals("output-too-large", (result as OperationResult.Failed).detail)
    }

    @Test
    fun unauthorizedDeniedBeforeConnect() {
        val p = policy(allowedOps = OperationType.ALL - OperationType.SSH_READ)
        val acceptsBefore = server.accepts.get()
        val result = dispatcher(p, handler(p)).dispatch(request())

        assertTrue(result is OperationResult.Denied)
        assertEquals(DenyReason.OPERATION_NOT_ALLOWED, (result as OperationResult.Denied).reason)
        assertEquals(acceptsBefore, server.accepts.get())
    }

    @Test
    fun silentServerTimesOutBounded() {
        server.mode = Mode.HANG
        val p = policy()
        val h = handler(p, ioTimeoutMs = 600L)
        val started = System.nanoTime()
        try {
            h.execute(request())
            fail("expected DriverFailureException timeout")
        } catch (e: DriverFailureException) {
            assertEquals("timeout", e.code)
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertTrue("bounded by deadline, elapsed=$elapsedMs", elapsedMs < 4_000)
    }

    @Test
    fun invalidCommandMappingsRejectedAtConstruction() {
        val p = policy()
        try {
            handler(p, commands = mapOf("bad" to "uptime; rm -rf /"))
            fail("expected IllegalArgumentException for shell metacharacters")
        } catch (_: IllegalArgumentException) {
        }
        try {
            handler(p, commands = mapOf("Bad Key" to "uptime"))
            fail("expected IllegalArgumentException for invalid reading key")
        } catch (_: IllegalArgumentException) {
        }
    }
}
