package com.mysvcs.gateway

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Phase 7C.2-D.2: SSH read-only driver behind the 7C.2-C dispatcher.
 *
 * Minimal, zero-dependency SSH-2 client subset:
 *  - kex: diffie-hellman-group14-sha256 (RFC 3526), aes128-ctr, hmac-sha2-256
 *  - host-key verification: strict per-device SHA256 pinning (fail-closed
 *    when unpinned or mismatched, checked before any authentication)
 *    plus RSA signature verification of the exchange hash
 *    (rsa-sha2-256 / rsa-sha2-512 / ssh-rsa)
 *  - auth: password only (provider CharArray, wiped after use)
 *  - channel: exactly one session channel, one `exec` request whose
 *    command comes ONLY from the operator predefined reading-key map
 *    (exact match; map entries are validated at construction: single
 *    line, no shell metacharacters). No shell channel, no PTY, no
 *    subsystem, no port forwarding (global requests are never sent;
 *    any server global request is answered with failure if it asks).
 *
 * Deadlines: one overall deadline bounds connect + handshake + exec;
 * socket reads are sliced (50 ms) so thread interruption (dispatcher
 * cancellation) aborts promptly. Output is capped.
 */
internal object SshWire {
    const val GROUP14_PRIME_HEX =
        "FFFFFFFFFFFFFFFFC90FDAA22168C234C4C6628B80DC1CD129024E088A67CC74020BBEA63B139B22514A08798E3404DDEF9519B3CD3A431B302B0A6DF25F14374FE1356D6D51C245E485B576625E7EC6F44C42E9A637ED6B0BFF5CB6F406B7EDEE386BFB5A899FA5AE9F24117C4B1FE649286651ECE45B3DC2007CB8A163BF0598DA48361C55D39A69163FA8FD24CF5F83655D23DCA3AD961C62F356208552BB9ED529077096966D670C354E4ABC9804F1746C08CA18217C32905E462E36CE3BE39E772C180E86039B2783A2EC07A28FB5C55DF06F4C52C9DE2BCBF6955817183995497CEA956AE515D2261898FA051015728E5A8AACAA68FFFFFFFFFFFFFFFF"
    val GROUP14_PRIME: BigInteger = BigInteger(GROUP14_PRIME_HEX, 16)
    val GROUP14_GENERATOR: BigInteger = BigInteger.valueOf(2)

    fun u32(v: Long): ByteArray = byteArrayOf(
        ((v shr 24) and 0xFF).toByte(), ((v shr 16) and 0xFF).toByte(),
        ((v shr 8) and 0xFF).toByte(), (v and 0xFF).toByte()
    )

    fun string(bytes: ByteArray): ByteArray = u32(bytes.size.toLong()) + bytes
    fun string(s: String): ByteArray = string(s.toByteArray(Charsets.UTF_8))
    fun bool(b: Boolean): ByteArray = byteArrayOf(if (b) 1 else 0)
    fun mpint(v: BigInteger): ByteArray {
        // SSH mpint: two's complement, leading zero when the high bit is set.
        var bytes = v.toByteArray()
        if (bytes.size > 1 && bytes[0].toByte().toInt() == 0) bytes = bytes.copyOfRange(1, bytes.size)
        return string(bytes)
    }

    fun nameList(names: List<String>): ByteArray = string(names.joinToString(","))
    fun payload(vararg parts: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        parts.forEach { out.write(it) }
        return out.toByteArray()
    }

    class Reader(private val bytes: ByteArray) {
        var pos = 0
        fun byte(): Int {
            if (pos >= bytes.size) throw EOFException()
            return bytes[pos++].toInt() and 0xFF
        }
        fun bool(): Boolean = byte() != 0
        fun u32(): Long {
            if (pos + 4 > bytes.size) throw EOFException()
            val v = ((bytes[pos].toLong() and 0xFF) shl 24) or ((bytes[pos + 1].toLong() and 0xFF) shl 16) or
                ((bytes[pos + 2].toLong() and 0xFF) shl 8) or (bytes[pos + 3].toLong() and 0xFF)
            pos += 4
            return v
        }
        fun string(): ByteArray {
            val len = u32()
            if (len > bytes.size - pos) throw EOFException()
            val out = bytes.copyOfRange(pos, pos + len.toInt())
            pos += len.toInt()
            return out
        }
        fun mpint(): BigInteger {
            val b = string()
            return if (b.isEmpty()) BigInteger.ZERO else BigInteger(1, b)
        }
        fun remaining(): Int = bytes.size - pos
    }
}

/**
 * One SSH transport connection (client side). Packet framing per RFC 4253:
 * plain until NEWKEYS, then aes128-ctr + hmac-sha2-256 with packet_length
 * left in the clear. Reads are sliced against [deadlineMs] so interruption
 * and expiry are prompt even inside blocking socket reads.
 */
internal class SshConnection(
    private val socket: Socket,
    private val input: InputStream,
    private val output: OutputStream,
    private val deadlineMs: Long
) {
    var clientVersion: String = "SSH-2.0-MySvcsGateway_1.0"
    var peerVersion: String = ""

    private var encCipher: Cipher? = null
    private var decCipher: Cipher? = null
    private var encMac: Mac? = null
    private var decMac: Mac? = null
    private var seqOut = 0L
    private var seqIn = 0L
    private val random = SecureRandom()

    fun handshakeVersion() {
        val sb = StringBuilder()
        while (true) {
            val b = readByteSliced()
            if (b < 0) throw EOFException("version")
            if (b == '\n'.code) break
            sb.append(b.toChar())
            if (sb.length > 512) throw DriverFailureException("bad-version")
        }
        peerVersion = sb.toString().trimEnd('\r')
        if (!peerVersion.startsWith("SSH-")) throw DriverFailureException("bad-version")
        output.write("$clientVersion\r\n".toByteArray(Charsets.US_ASCII))
        output.flush()
    }

    fun enableCrypto(encKey: ByteArray, encIv: ByteArray, encMacKey: ByteArray, decKey: ByteArray, decIv: ByteArray, decMacKey: ByteArray) {
        encCipher = Cipher.getInstance("AES/CTR/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(encKey, "AES"), IvParameterSpec(encIv))
        }
        decCipher = Cipher.getInstance("AES/CTR/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(decKey, "AES"), IvParameterSpec(decIv))
        }
        encMac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(encMacKey, "HmacSHA256")) }
        decMac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(decMacKey, "HmacSHA256")) }
    }

    fun sendPacket(payload: ByteArray) {
        val blockSize = if (encCipher != null) 16 else 8
        val macLen = if (encMac != null) 32 else 0
        var paddingLen = blockSize - ((payload.size + 1 + 4) % blockSize)
        if (paddingLen < 4) paddingLen += blockSize
        val padding = ByteArray(paddingLen).also { random.nextBytes(it) }
        val packetLen = payload.size + 1 + paddingLen
        val plain = SshWire.u32(packetLen.toLong()) + byteArrayOf(paddingLen.toByte()) + payload + padding
        val body = plain.copyOfRange(4, plain.size)
        val toWrite = if (encCipher != null) {
            val encrypted = encCipher!!.update(body)
            val mac = encMac!!.run {
                reset()
                update(SshWire.u32(seqOut))
                update(plain)
                doFinal()
            }
            plain.copyOf(4) + encrypted + mac
        } else {
            plain
        }
        synchronized(output) {
            output.write(toWrite)
            output.flush()
        }
        seqOut++
        @Suppress("UNUSED_EXPRESSION") macLen
    }

    /** Reads one packet payload. Returns null on clean EOF at a packet boundary. */
    fun readPacket(): ByteArray? {
        val lenBytes = ByteArray(4)
        val first = readExactOrEof(lenBytes, 0, 4)
        if (first == 0) return null
        val packetLen = ((lenBytes[0].toLong() and 0xFF) shl 24) or ((lenBytes[1].toLong() and 0xFF) shl 16) or
            ((lenBytes[2].toLong() and 0xFF) shl 8) or (lenBytes[3].toLong() and 0xFF)
        if (packetLen < 1 || packetLen > 256_000) throw DriverFailureException("bad-packet")
        val body = ByteArray(packetLen.toInt())
        readExact(body, 0, body.size)
        val plainBody: ByteArray
        if (decCipher != null) {
            plainBody = decCipher!!.update(body)
            val macBytes = ByteArray(32)
            readExact(macBytes, 0, 32)
            val expected = decMac!!.run {
                reset()
                update(SshWire.u32(seqIn))
                update(lenBytes)
                update(plainBody)
                doFinal()
            }
            if (!MessageDigest.isEqual(expected, macBytes)) throw DriverFailureException("mac-mismatch")
        } else {
            plainBody = body
        }
        seqIn++
        val paddingLen = plainBody[0].toInt() and 0xFF
        val payloadLen = plainBody.size - 1 - paddingLen
        if (payloadLen < 0) throw DriverFailureException("bad-packet")
        return plainBody.copyOfRange(1, 1 + payloadLen)
    }

    private fun readByteSliced(): Int {
        val one = ByteArray(1)
        val n = readExactOrEof(one, 0, 1)
        return if (n == 0) -1 else one[0].toInt() and 0xFF
    }

    private fun readExactOrEof(buf: ByteArray, off: Int, len: Int): Int {
        var read = 0
        while (read < len) {
            if (Thread.currentThread().isInterrupted) throw DriverFailureException("cancelled")
            val now = System.currentTimeMillis()
            if (now >= deadlineMs) throw DriverFailureException("timeout")
            socket.soTimeout = minOf(50L, (deadlineMs - now).coerceAtLeast(1L)).toInt()
            val r = try {
                input.read(buf, off + read, len - read)
            } catch (e: SocketTimeoutException) {
                continue
            }
            if (r < 0) {
                if (read == 0) return 0
                throw EOFException("eof mid-packet")
            }
            read += r
        }
        return read
    }

    private fun readExact(buf: ByteArray, off: Int, len: Int) {
        val n = readExactOrEof(buf, off, len)
        if (n == 0 && len > 0) throw EOFException("eof")
    }
}

/** Observable OpenSSH-style host-key fingerprint: SHA256:<base64-nopad>. */
fun sshHostKeyFingerprint(hostKeyBlob: ByteArray): String =
    "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(hostKeyBlob))

/**
 * SSH read-only handler. See file header for the security contract.
 */
class SshReadHandler(
    private val resolver: DeviceEndpointResolver,
    private val username: String,
    private val passwordProvider: (deviceId: String) -> CharArray?,
    /** deviceId -> expected SSH host-key fingerprint ("SHA256:..."). Missing = fail-closed. */
    private val hostKeyPins: Map<String, String>,
    /** readingKey -> exact command. Validated at construction. */
    private val commandMap: Map<String, String>,
    private val ioTimeoutMs: Long = 15_000L,
    private val connectTimeoutMs: Int = 5_000,
    private val maxOutputBytes: Int = 65_536,
    private val socketConnector: (host: String, port: Int, timeoutMs: Int) -> Socket =
        { host, port, timeout -> Socket().apply { connect(InetSocketAddress(host.trim(), port), timeout) } },
    private val usernameProvider: (deviceId: String) -> String = { username }
) : OperationHandler {

    init {
        // A blank fixed username is allowed when usernameProvider resolves per device (vault);
        // execute() fails closed ("unconfigured") when the resolved username is blank.
        require(commandMap.keys.all { READING_KEY.matches(it) }) { "invalid reading key" }
        require(commandMap.values.all { validateCommand(it) == null }) { "invalid predefined command" }
        require(maxOutputBytes in 1..1_048_576) { "maxOutputBytes range" }
        require(ioTimeoutMs in 1..300_000) { "ioTimeoutMs range" }
    }

    override fun execute(request: OperationRequest): Map<String, String> = execute(request, Long.MAX_VALUE)

    override fun execute(request: OperationRequest, deadlineMs: Long): Map<String, String> {
        val params = request.params as? OperationParams.SshRead ?: throw DriverFailureException("params-mismatch")
        val device = resolver.resolve(request.deviceId) ?: throw DriverFailureException("device-unresolved")
        if (!device.proto.equals("tcp", ignoreCase = true)) throw DriverFailureException("device-proto-mismatch")
        // Predefined mapping ONLY — evaluated before any network connection.
        val command = commandMap[params.readingKey] ?: throw DriverFailureException("unknown-reading")
        // Strict pinning: unpinned device fails before connecting.
        val pin = hostKeyPins[device.deviceId]?.trim()?.takeIf { it.isNotBlank() }
            ?: throw DriverFailureException("host-key-unpinned")
        val effectiveUsername = usernameProvider(device.deviceId).trim()
        if (effectiveUsername.isBlank()) throw DriverFailureException("unconfigured")
        val passwordChars = passwordProvider(device.deviceId) ?: throw DriverFailureException("unconfigured")
        val password: String = try {
            String(passwordChars)
        } finally {
            passwordChars.fill('\u0000')
        }
        if (password.isEmpty()) throw DriverFailureException("unconfigured")

        val deadline = minOf(deadlineMs, System.currentTimeMillis() + ioTimeoutMs.coerceAtLeast(1L))
        val socket = try {
            socketConnector(device.host, device.port, connectTimeoutMs.coerceAtMost(remaining(deadline, connectTimeoutMs)))
        } catch (e: DriverFailureException) {
            throw e
        } catch (e: SocketTimeoutException) {
            throw DriverFailureException("timeout")
        } catch (e: Exception) {
            throw DriverFailureException("connect-failed")
        }
        socket.use { sock ->
            try {
                val conn = SshConnection(sock, sock.getInputStream(), sock.getOutputStream(), deadline)
                conn.handshakeVersion()
                val sessionId = negotiateKeys(conn, pin)
                authenticate(conn, effectiveUsername, password, sessionId)
                val stdout = execReadOnly(conn, command)
                val text = String(stdout, Charsets.UTF_8)
                return linkedMapOf(
                    "reading" to params.readingKey,
                    "exit" to "0",
                    "bytes" to stdout.size.toString(),
                    "stdout" to text
                )
            } catch (e: DriverFailureException) {
                throw e
            } catch (e: SocketTimeoutException) {
                throw DriverFailureException("timeout")
            } catch (e: EOFException) {
                throw DriverFailureException("transport-eof")
            } catch (e: IOException) {
                throw DriverFailureException(if (Thread.currentThread().isInterrupted) "cancelled" else "transport-failure")
            }
        }
    }

    // ------------------------------------------------------------- protocol

    private fun remaining(deadlineMs: Long, fallback: Int): Int {
        val left = deadlineMs - System.currentTimeMillis()
        return if (left <= 0) throw DriverFailureException("timeout") else minOf(fallback.toLong(), left).toInt()
    }

    private fun negotiateKeys(conn: SshConnection, pin: String): ByteArray {
        val random = SecureRandom()
        fun kexInit(): ByteArray {
            val cookie = ByteArray(16).also { random.nextBytes(it) }
            return SshWire.payload(
                byteArrayOf(20), cookie,
                SshWire.nameList(listOf("diffie-hellman-group14-sha256")),
                SshWire.nameList(listOf("rsa-sha2-256", "rsa-sha2-512")),
                SshWire.nameList(listOf("aes128-ctr")),
                SshWire.nameList(listOf("aes128-ctr")),
                SshWire.nameList(listOf("hmac-sha2-256")),
                SshWire.nameList(listOf("hmac-sha2-256")),
                SshWire.nameList(listOf("none")),
                SshWire.nameList(listOf("none")),
                SshWire.string(ByteArray(0)),
                SshWire.string(ByteArray(0)),
                SshWire.bool(false),
                SshWire.u32(0)
            )
        }
        val myKexInit = kexInit()
        conn.sendPacket(myKexInit)
        val peerKexInit = conn.readPacket() ?: throw DriverFailureException("transport-eof")
        validatePeerKex(peerKexInit)

        // DH exchange
        var x: BigInteger
        do {
            x = BigInteger(256, random)
        } while (x <= BigInteger.ONE || x >= SshWire.GROUP14_PRIME - BigInteger.ONE)
        val e = SshWire.GROUP14_GENERATOR.modPow(x, SshWire.GROUP14_PRIME)
        conn.sendPacket(SshWire.payload(byteArrayOf(30), SshWire.mpint(e)))
        val reply = conn.readPacket() ?: throw DriverFailureException("transport-eof")
        val reader = SshWire.Reader(reply)
        if (reader.byte() != 31) throw DriverFailureException("kex-mismatch")
        val hostKeyBlob = reader.string()
        val f = reader.mpint()
        val signatureBlob = reader.string()

        // Strict pinning BEFORE signature trust decisions / authentication.
        val fingerprint = sshHostKeyFingerprint(hostKeyBlob)
        if (!constantEquals(fingerprint, pin)) throw DriverFailureException("host-key-mismatch")
        if (f <= BigInteger.ONE || f >= SshWire.GROUP14_PRIME) throw DriverFailureException("kex-mismatch")
        val sharedK = f.modPow(x, SshWire.GROUP14_PRIME)

        val hash = sha256(
            SshWire.string(conn.clientVersion) +
                SshWire.string(conn.peerVersion) +
                SshWire.string(myKexInit) +
                SshWire.string(peerKexInit) +
                SshWire.string(hostKeyBlob) +
                SshWire.mpint(e) +
                SshWire.mpint(f) +
                SshWire.mpint(sharedK)
        )
        verifyHostSignature(hostKeyBlob, signatureBlob, hash)

        // NEWKEYS both directions; enable crypto after sending ours.
        fun derive(letter: String, length: Int): ByteArray {
            val base = SshWire.mpint(sharedK) + hash + letter.toByteArray(Charsets.US_ASCII) + hash
            val first = sha256(base)
            if (length <= first.size) return first.copyOf(length)
            val out = ByteArrayOutputStream()
            out.write(first)
            var prev = first
            while (out.size() < length) {
                prev = sha256(SshWire.mpint(sharedK) + hash + prev)
                out.write(prev)
            }
            return out.toByteArray().copyOf(length)
        }
        conn.sendPacket(byteArrayOf(21))
        // The peer's NEWKEYS is still sent in the clear: read it BEFORE enabling decryption.
        val peerNewKeys = conn.readPacket() ?: throw DriverFailureException("transport-eof")
        if (peerNewKeys.isEmpty() || (peerNewKeys[0].toInt() and 0xFF) != 21) throw DriverFailureException("kex-mismatch")
        conn.enableCrypto(
            encKey = derive("C", 16), encIv = derive("A", 16), encMacKey = derive("E", 32),
            decKey = derive("D", 16), decIv = derive("B", 16), decMacKey = derive("F", 32)
        )
        return hash
    }

    private fun validatePeerKex(payload: ByteArray) {
        val r = SshWire.Reader(payload)
        if (r.byte() != 20) throw DriverFailureException("kex-mismatch")
        r.pos += 16 // cookie
        fun names(): List<String> = String(r.string(), Charsets.UTF_8).split(",").map { it.trim() }
        val kex = names()
        val hostKey = names()
        val encC2s = names()
        val encS2c = names()
        val macC2s = names()
        val macS2c = names()
        if (!kex.contains("diffie-hellman-group14-sha256")) throw DriverFailureException("kex-mismatch")
        if (hostKey.none { it in HOST_KEY_ALGOS }) throw DriverFailureException("kex-mismatch")
        if (!encC2s.contains("aes128-ctr") || !encS2c.contains("aes128-ctr")) throw DriverFailureException("kex-mismatch")
        if (!macC2s.contains("hmac-sha2-256") || !macS2c.contains("hmac-sha2-256")) throw DriverFailureException("kex-mismatch")
    }

    private fun verifyHostSignature(hostKeyBlob: ByteArray, signatureBlob: ByteArray, hash: ByteArray) {
        try {
            val kr = SshWire.Reader(hostKeyBlob)
            val algo = String(kr.string(), Charsets.UTF_8)
            val e = kr.mpint()
            val n = kr.mpint()
            if (algo != "ssh-rsa") throw DriverFailureException("host-key-type-unsupported")
            if (n.signum() <= 0 || e.signum() <= 0) throw DriverFailureException("host-key-signature-invalid")
            val sr = SshWire.Reader(signatureBlob)
            val sigAlgo = String(sr.string(), Charsets.UTF_8)
            val sig = sr.string()
            val jca = when (sigAlgo) {
                "rsa-sha2-256" -> "SHA256withRSA"
                "rsa-sha2-512" -> "SHA512withRSA"
                // 7C.2-D.4-B.2: "ssh-rsa" (SHA1withRSA) signatures are REJECTED —
                // deprecated SHA-1. The "ssh-rsa" key blob format above is unchanged.
                else -> throw DriverFailureException("host-key-type-unsupported")
            }
            val key = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(n, e))
            val verifier = Signature.getInstance(jca).apply {
                initVerify(key)
                update(hash)
            }
            if (!verifier.verify(sig)) throw DriverFailureException("host-key-signature-invalid")
        } catch (ex: DriverFailureException) {
            throw ex
        } catch (_: Exception) {
            throw DriverFailureException("host-key-signature-invalid")
        }
    }

    private fun authenticate(conn: SshConnection, effectiveUsername: String, password: String, @Suppress("UNUSED_PARAMETER") sessionId: ByteArray) {
        conn.sendPacket(
            SshWire.payload(
                byteArrayOf(5),
                SshWire.string("ssh-userauth")
            )
        )
        awaitServiceAccept(conn, "ssh-userauth")
        conn.sendPacket(
            SshWire.payload(
                byteArrayOf(50),
                SshWire.string(effectiveUsername),
                SshWire.string("ssh-connection"),
                SshWire.string("password"),
                SshWire.bool(false),
                SshWire.string(password)
            )
        )
        while (true) {
            val packet = conn.readPacket() ?: throw DriverFailureException("transport-eof")
            if (packet.isEmpty()) continue
            when (packet[0].toInt() and 0xFF) {
                52 -> return
                60 -> continue // banner
                51, 53 -> throw DriverFailureException("auth-failed")
                else -> continue
            }
        }
    }

    private fun awaitServiceAccept(conn: SshConnection, service: String) {
        while (true) {
            val packet = conn.readPacket() ?: throw DriverFailureException("transport-eof")
            if (packet.isEmpty()) continue
            val r = SshWire.Reader(packet)
            val type = r.byte()
            if (type == 6) {
                val accepted = String(r.string(), Charsets.UTF_8)
                if (accepted == service) return
                throw DriverFailureException("auth-failed")
            }
            if (type == 80) { // global request before auth: answer failure if it wants a reply
                val wantReply = try { r.string(); r.bool() } catch (_: Exception) { false }
                if (wantReply) conn.sendPacket(byteArrayOf(82))
                continue
            }
            // Other pre-auth packets are ignored (banners etc.).
        }
    }

    private fun execReadOnly(conn: SshConnection, command: String): ByteArray {
        val localChannelId = 0L
        conn.sendPacket(
            SshWire.payload(
                byteArrayOf(90),
                SshWire.string("session"),
                SshWire.u32(localChannelId),
                SshWire.u32(1_000_000),
                SshWire.u32(32_768)
            )
        )
        var peerChannelId = -1L
        var pendingExecReply = false
        var accepted = false
        val stdout = ByteArrayOutputStream()
        var stderrBytes = 0
        var exitStatus: Int? = null
        var sawEof = false

        fun sendExec() {
            conn.sendPacket(
                SshWire.payload(
                    byteArrayOf(98),
                    SshWire.u32(peerChannelId),
                    SshWire.string("exec"),
                    SshWire.bool(true),
                    SshWire.string(command)
                )
            )
            pendingExecReply = true
        }

        while (true) {
            val packet = conn.readPacket() ?: throw DriverFailureException("transport-eof")
            if (packet.isEmpty()) continue
            val r = SshWire.Reader(packet)
            when (r.byte()) {
                91 -> { // channel open confirmation
                    r.u32() // peer id is first? order: recipient channel, sender channel, window, max packet
                    peerChannelId = r.u32()
                    r.u32(); r.u32()
                    accepted = true
                    sendExec()
                }
                92 -> throw DriverFailureException("channel-open-failed")
                93 -> { /* window adjust: we always have window available */ }
                94 -> { // data
                    r.u32()
                    val data = r.string()
                    if (stdout.size() + data.size > maxOutputBytes) throw DriverFailureException("output-too-large")
                    stdout.write(data)
                }
                95 -> { // extended data (stderr etc.): count toward cap, content discarded
                    r.u32(); r.u32()
                    val data = r.string()
                    stderrBytes += data.size
                    if (stdout.size() + stderrBytes > maxOutputBytes) throw DriverFailureException("output-too-large")
                }
                96 -> { r.u32(); sawEof = true }
                97 -> { // close
                    if (peerChannelId >= 0 && !accepted) throw DriverFailureException("channel-open-failed")
                    break
                }
                98 -> { // channel request from server
                    r.u32()
                    val reqType = String(r.string(), Charsets.UTF_8)
                    val wantReply = r.bool()
                    if (reqType == "exit-status") {
                        exitStatus = r.u32().toInt()
                    }
                    if (wantReply) conn.sendPacket(SshWire.payload(byteArrayOf(100), SshWire.u32(peerChannelId)))
                }
                99 -> { // request success (exec accepted)
                    pendingExecReply = false
                }
                100 -> { // request failure
                    if (pendingExecReply) throw DriverFailureException("exec-failed")
                    // Failure answer to our server-request reply etc.: ignore.
                }
                80 -> { // global request: never grant (no forwarding, no keepalive side effects)
                    try {
                        r.string()
                        if (r.bool()) conn.sendPacket(byteArrayOf(82))
                    } catch (_: Exception) {
                    }
                }
                else -> { /* unknown packet: ignore */ }
            }
            @Suppress("UNUSED_EXPRESSION") sawEof
        }
        val status = exitStatus ?: throw DriverFailureException("transport-eof")
        if (status != 0) throw DriverFailureException("exit-status-$status")
        return stdout.toByteArray()
    }

    private fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)
    private fun sha256(vararg parts: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        parts.forEach { md.update(it) }
        return md.digest()
    }

    private fun constantEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))

    companion object {
        private val READING_KEY = Regex("""^[a-z0-9][a-z0-9_-]{1,63}$""")
        private val HOST_KEY_ALGOS = setOf("rsa-sha2-256", "rsa-sha2-512")
        private val SHELL_META = charArrayOf(';', '&', '|', '>', '<', '$', '`', '\n', '\r')

        fun validateCommand(command: String): String? = when {
            command.isBlank() -> "blank"
            command.length > 512 -> "too long"
            command.any { it in SHELL_META || it.code == 0x7F } -> "shell metacharacters"
            else -> null
        }
    }
}

/** Factory addition: build the SSH handler when credentials are configured. */
object GatewaySshDrivers {
    fun readOnlyHandler(
        resolver: DeviceEndpointResolver,
        username: String,
        passwordProvider: ((deviceId: String) -> CharArray?)?,
        hostKeyPins: Map<String, String>,
        commandMap: Map<String, String>,
        ioTimeoutMs: Long = 15_000L,
        maxOutputBytes: Int = 65_536,
        usernameProvider: ((deviceId: String) -> String)? = null
    ): OperationHandler? {
        if (passwordProvider == null || (username.isBlank() && usernameProvider == null)) return null
        return SshReadHandler(
            resolver, username, passwordProvider, hostKeyPins, commandMap,
            ioTimeoutMs = ioTimeoutMs, maxOutputBytes = maxOutputBytes,
            usernameProvider = usernameProvider ?: { username }
        )
    }
}
