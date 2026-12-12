package com.example

import com.example.noc.transport.ConfigurableRelayTransport
import com.example.noc.transport.RelayConnectionTracker
import com.example.noc.transport.RelayEndpointConfig
import com.example.noc.transport.RemoteOperationClient
import com.example.noc.transport.RemoteOperationParams
import com.example.noc.transport.RemoteOperationRequest
import com.mysvcs.gateway.CpeProfile
import com.mysvcs.gateway.CpeVendor
import com.mysvcs.gateway.DeviceCredential
import com.mysvcs.gateway.DeviceEndpointResolver
import com.mysvcs.gateway.GatewayCpeDrivers
import com.mysvcs.gateway.GatewayDeviceDrivers
import com.mysvcs.gateway.GatewayRuntime
import com.mysvcs.gateway.GatewaySshDrivers
import com.mysvcs.gateway.OntProfile
import com.mysvcs.gateway.OntVendor
import com.mysvcs.gateway.OperationType
import com.mysvcs.gateway.SnmpV3Credential
import com.mysvcs.relay.BrokerConfig
import com.mysvcs.relay.RelayBroker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Paths
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.time.Duration
import java.util.Base64
import java.util.Collections
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.TrustManagerFactory

/**
 * Phase 7C.2-E.2-B — remaining-protocol end-to-end verification, same real
 * chain as E.2-A (Android client -> real RelayBroker -> real GatewayRuntime
 * -> real gateway drivers) for: RouterOS REST over verified TLS, SNMPv3
 * authPriv, SSH (pinned host key), Ubiquiti CPE telemetry, Huawei ONT
 * optical. Device side is synthetic loopback fixtures only (independently
 * implemented server protocols; shared wire serializers copied locally
 * because the gateway's are module-internal). No mock broker.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NocPhase7C2E2BTest {

    private val envs = mutableListOf<Env>()
    @After fun tearDown() { envs.forEach { runCatching { it.close() } }; envs.clear() }

    // -------------------------------------------------- RouterOS REST (TLS)

    private fun makeP12(dir: File, name: String, san: String): File {
        val keytoolName = if (System.getProperty("os.name")?.lowercase()?.contains("win") == true) "keytool.exe" else "keytool"
        val keytool = Paths.get(System.getProperty("java.home") ?: "", "bin", keytoolName)
        assumeTrue("keytool not available", Files.isRegularFile(keytool))
        val p12 = File(dir, name)
        val proc = ProcessBuilder(
            keytool.toString(), "-genkeypair", "-alias", "ros",
            "-keyalg", "RSA", "-keysize", "2048", "-validity", "3650",
            "-dname", "CN=127.0.0.1", "-ext", san,
            "-keystore", p12.absolutePath, "-storetype", "PKCS12",
            "-storepass", "testpass", "-keypass", "testpass"
        ).redirectErrorStream(true).start()
        proc.inputStream.readBytes()
        assertTrue(proc.waitFor(30, TimeUnit.SECONDS))
        assertEquals(0, proc.exitValue())
        return p12
    }

    private fun contexts(p12: File): Pair<SSLContext, SSLContext> {
        val ks = KeyStore.getInstance("PKCS12")
        p12.inputStream().use { ks.load(it, "testpass".toCharArray()) }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(ks, "testpass".toCharArray())
        val serverCtx = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        tmf.init(ks)
        val trustCtx = SSLContext.getInstance("TLS").apply { init(null, tmf.trustManagers, null) }
        return serverCtx to trustCtx
    }

    /** TLS RouterOS REST fixture: real handshake, records method/path/auth. */
    private inner class TlsRestServer(ctx: SSLContext) : AutoCloseable {
        val serverSocket: SSLServerSocket =
            (ctx.serverSocketFactory.createServerSocket(0, 50, InetAddress.getByName("127.0.0.1")) as SSLServerSocket)
        val port: Int get() = serverSocket.localPort
        val requests = Collections.synchronizedList(mutableListOf<Triple<String, String, String?>>())
        @Volatile var body = "[{\"version\":\"7.15.3\",\"cpu-load\":\"4\",\"password\":\"LEAKME\"}]"
        @Volatile var status = 200
        @Volatile private var running = true
        val thread = Thread({
            while (running) {
                val client = try { serverSocket.accept() } catch (_: Exception) { break }
                try {
                    client.soTimeout = 5_000
                    val input = client.getInputStream().bufferedReader()
                    val line = input.readLine() ?: run { client.close(); return@Thread }
                    val parts = line.split(" ")
                    var auth: String? = null
                    while (true) { val l = input.readLine() ?: break; if (l.isEmpty()) break
                        if (l.lowercase().startsWith("authorization:")) auth = l.substringAfter(':').trim() }
                    requests.add(Triple(parts.getOrElse(0) { "" }, parts.getOrElse(1) { "" }, auth))
                    val payload = body.toByteArray(Charsets.UTF_8)
                    val out = client.getOutputStream()
                    out.write("HTTP/1.1 $status X\r\nContent-Type: application/json\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                    out.write(payload); out.flush()
                } catch (_: Exception) {
                } finally { runCatching { client.close() } }
            }
        }, "e2eb-rest-tls").apply { isDaemon = true; start() }
        override fun close() { running = false; runCatching { serverSocket.close() } }
    }

    /** Plain-HTTP REST fixture: a verified-TLS handler must refuse it. */
    private inner class PlainRestServer : AutoCloseable {
        val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = socket.localPort
        val connections = AtomicInteger(0)
        @Volatile private var running = true
        val thread = Thread({
            while (running) {
                val client = try { socket.accept() } catch (_: Exception) { break }
                connections.incrementAndGet()
                runCatching { client.close() }
            }
        }, "e2eb-rest-plain").apply { isDaemon = true; start() }
        override fun close() { running = false; runCatching { socket.close() } }
    }

    // ------------------------------------------------------------ SNMPv3

    /** Minimal BER + USM localize (SHA-1) for the fixture agent. */
    private object V3Wire {
        data class Tlv(val tag: Int, val valueStart: Int, val valueEnd: Int, val next: Int)
        fun readTlv(b: ByteArray, off: Int): Tlv {
            val tag = b[off].toInt() and 0xFF
            var pos = off + 1
            val first = b[pos++].toInt() and 0xFF
            val len = if (first and 0x80 == 0) first else {
                val n = first and 0x7F; var acc = 0
                repeat(n) { acc = (acc shl 8) or (b[pos++].toInt() and 0xFF) }; acc
            }
            return Tlv(tag, pos, pos + len, pos + len)
        }
        fun children(b: ByteArray, from: Int, until: Int): List<Tlv> {
            val out = mutableListOf<Tlv>(); var pos = from
            while (pos < until) { val n = readTlv(b, pos); out.add(n); pos = n.next }
            return out
        }
        fun tlv(tag: Int, value: ByteArray): ByteArray {
            val out = ByteArrayOutputStream(); out.write(tag)
            when { value.size < 0x80 -> out.write(value.size)
                value.size <= 0xFF -> { out.write(0x81); out.write(value.size) }
                else -> { out.write(0x82); out.write((value.size shr 8) and 0xFF); out.write(value.size and 0xFF) } }
            out.write(value); return out.toByteArray()
        }
        fun encodeOid(oid: String): ByteArray {
            val arcs = oid.removePrefix(".").split(".").filter { it.isNotEmpty() }.map { it.toLong() }
            val out = ByteArrayOutputStream()
            require(arcs.size >= 2)
            out.write((arcs[0] * 40 + arcs[1]).toInt())
            for (arc in arcs.drop(2)) {
                var v = arc; val enc = mutableListOf<Int>()
                do { enc.add(0, (v and 0x7F).toInt()); v = v shr 7 } while (v > 0L)
                for (i in enc.indices) out.write(if (i < enc.size - 1) enc[i] or 0x80 else enc[i])
            }
            return out.toByteArray()
        }
        fun decodeOid(b: ByteArray): String {
            if (b.isEmpty()) return ""
            val sb = StringBuilder(".${(b[0].toInt() and 0xFF) / 40}.${(b[0].toInt() and 0xFF) % 40}")
            var arc = 0L
            for (bb in b.copyOfRange(1, b.size)) {
                arc = (arc shl 7) or (bb.toLong() and 0x7F)
                if (bb.toInt() and 0x80 == 0) { sb.append('.').append(arc); arc = 0 }
            }
            return sb.toString()
        }
        fun localizeSha1(password: String, engineId: ByteArray, len: Int): ByteArray {
            val passBytes = password.toByteArray(Charsets.UTF_8)
            val md = MessageDigest.getInstance("SHA-1")
            var remaining = 1_048_576; var idx = 0; val buf = ByteArray(64)
            while (remaining > 0) {
                for (i in buf.indices) { buf[i] = passBytes[idx % passBytes.size]; idx++ }
                md.update(buf, 0, minOf(64, remaining)); remaining -= 64
            }
            val ku = md.digest()
            val md2 = MessageDigest.getInstance("SHA-1")
            md2.update(ku); md2.update(engineId); md2.update(ku)
            return md2.digest().copyOf(len)
        }
    }

    /** SNMPv3 authPriv (SHA-1/AES) agent fixture with real USM handling. */
    private inner class V3Agent(val authPass: String, val privPass: String) : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = socket.localPort
        val packets = AtomicInteger(0)
        val authRequests = AtomicInteger(0)
        @Volatile var wrongSign = false
        @Volatile private var running = true
        val engineId = byteArrayOf(0x80.toByte(), 0, 0x1F, 0x88.toByte(), 0, 1, 2, 3, 4)
        val boots = 7
        val engineTime = 3600
        val values = linkedMapOf(".1.3.6.1.2.1.1.1.0" to "v3-sysdescr", ".1.3.6.1.2.1.1.5.0" to "v3-gw")
        val thread = Thread({ loop() }, "e2eb-v3").apply { isDaemon = true; start() }

        private fun loop() {
            val buf = ByteArray(8192)
            while (running) {
                val pkt = DatagramPacket(buf, buf.size)
                try { socket.receive(pkt) } catch (_: Exception) { break }
                packets.incrementAndGet()
                try {
                    val resp = handle(pkt.data.copyOf(pkt.length)) ?: continue
                    socket.send(DatagramPacket(resp, resp.size, pkt.address, pkt.port))
                } catch (_: Exception) { }
            }
        }
        override fun close() { running = false; runCatching { socket.close() } }

        private fun tlvInt(v: Long) = V3Wire.tlv(0x02, BigInteger.valueOf(v).toByteArray())
        private fun putInt(b: ByteArray, off: Int, v: Int) {
            b[off] = (v ushr 24).toByte(); b[off + 1] = (v ushr 16).toByte()
            b[off + 2] = (v ushr 8).toByte(); b[off + 3] = v.toByte()
        }
        private fun octet(b: ByteArray) = V3Wire.tlv(0x04, b)
        private fun seq(b: ByteArray) = V3Wire.tlv(0x30, b)

        private fun headerOf(b: ByteArray): Triple<Int, List<V3Wire.Tlv>, V3Wire.Tlv> {
            val top = V3Wire.readTlv(b, 0)
            val parts = V3Wire.children(b, top.valueStart, top.valueEnd)
            val global = V3Wire.children(b, parts[1].valueStart, parts[1].valueEnd)
            val msgId = BigInteger(b.copyOfRange(global[0].valueStart, global[0].valueEnd)).toInt()
            val secSeq = V3Wire.readTlv(b, parts[2].valueStart)
            val usm = V3Wire.children(b, secSeq.valueStart, secSeq.valueEnd)
            return Triple(msgId, usm, parts[3])
        }

        private fun buildResponse(msgId: Int, username: String, authPw: String, privPw: String,
                                  pduTag: Int, varBinds: List<Pair<String, ByteArray>>): ByteArray {
            val usePriv = privPw.isNotEmpty()
            val flags = (0x01 or (if (usePriv) 0x02 else 0) or 0x04).toByte()
            val global = seq(tlvInt(msgId.toLong()) + tlvInt(4096) + octet(byteArrayOf(flags)) + tlvInt(3))
            val vbOut = ByteArrayOutputStream()
            varBinds.forEach { (oid, v) -> vbOut.write(seq(V3Wire.tlv(0x06, V3Wire.encodeOid(oid)) + octet(v))) }
            val pdu = V3Wire.tlv(pduTag, tlvInt(msgId.toLong()) + tlvInt(0) + tlvInt(0) + seq(vbOut.toByteArray()))
            val plain = seq(octet(engineId) + octet(ByteArray(0)) + pdu)
            val privSalt = if (usePriv) ByteArray(8) { it.toByte() } else ByteArray(0)
            val scoped = if (usePriv) {
                val privKey = V3Wire.localizeSha1(privPw, engineId, 16)
                val iv = ByteArray(16); putInt(iv, 0, boots); putInt(iv, 4, engineTime)
                System.arraycopy(privSalt, 0, iv, 8, 8)
                val cipher = Cipher.getInstance("AES/CFB/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(privKey, "AES"), IvParameterSpec(iv))
                octet(cipher.doFinal(plain))
            } else plain
            val authLen = 12
            fun sec(authParam: ByteArray) = octet(seq(
                octet(engineId) + tlvInt(boots.toLong()) + tlvInt(engineTime.toLong()) +
                    octet(username.toByteArray(Charsets.UTF_8)) + octet(authParam) + octet(privSalt)))
            val unsigned = seq(tlvInt(3) + global + sec(ByteArray(authLen)) + scoped)
            val authKey = V3Wire.localizeSha1(authPw, engineId, 20)
            val mac = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(authKey, "HmacSHA1")) }.doFinal(unsigned)
            return seq(tlvInt(3) + global + sec(mac.copyOf(authLen)) + scoped)
        }

        private fun handle(b: ByteArray): ByteArray? {
            val (msgId, usm, scoped) = headerOf(b)
            val user = String(b.copyOfRange(usm[3].valueStart, usm[3].valueEnd), Charsets.UTF_8)
            val reqEngineId = b.copyOfRange(usm[0].valueStart, usm[0].valueEnd)
            if (reqEngineId.isEmpty()) {
                val vbOut = seq(seq(V3Wire.tlv(0x06, V3Wire.encodeOid(".1.3.6.1.6.3.15.1.1.3.0")) + V3Wire.tlv(0x05, ByteArray(0))))
                val report = V3Wire.tlv(0xA8, tlvInt(msgId.toLong()) + tlvInt(0) + tlvInt(0) + vbOut)
                val scopedOut = seq(octet(engineId) + octet(ByteArray(0)) + report)
                val global = seq(tlvInt(msgId.toLong()) + tlvInt(4096) + octet(byteArrayOf(0x04)) + tlvInt(3))
                val sec = octet(seq(octet(engineId) + tlvInt(boots.toLong()) + tlvInt(engineTime.toLong()) +
                    octet(ByteArray(0)) + octet(ByteArray(0)) + octet(ByteArray(0))))
                return seq(tlvInt(3) + global + sec + scopedOut)
            }
            authRequests.incrementAndGet()
            val authParam = usm[4]
            val receivedMac = b.copyOfRange(authParam.valueStart, authParam.valueEnd)
            val zeroed = b.copyOf()
            for (i in authParam.valueStart until authParam.valueEnd) zeroed[i] = 0
            val key = V3Wire.localizeSha1(authPass, engineId, 20)
            val computed = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(key, "HmacSHA1")) }.doFinal(zeroed)
            if (!MessageDigest.isEqual(computed.copyOf(12), receivedMac)) {
                return buildResponse(msgId, user, authPass, "", 0xA8, listOf(".1.3.6.1.6.3.15.1.1.4.0" to ByteArray(0)))
            }
            val pduBuf: ByteArray; val pdu: V3Wire.Tlv
            if (scoped.tag == 0x04) {
                val privSalt = b.copyOfRange(usm[5].valueStart, usm[5].valueEnd)
                val reqTime = BigInteger(b.copyOfRange(usm[2].valueStart, usm[2].valueEnd)).toInt()
                val reqBoots = BigInteger(b.copyOfRange(usm[1].valueStart, usm[1].valueEnd)).toInt()
                val privKey = V3Wire.localizeSha1(privPass, engineId, 16)
                val iv = ByteArray(16); putInt(iv, 0, reqBoots); putInt(iv, 4, reqTime)
                System.arraycopy(privSalt, 0, iv, 8, 8)
                val cipher = Cipher.getInstance("AES/CFB/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(privKey, "AES"), IvParameterSpec(iv))
                pduBuf = cipher.doFinal(b.copyOfRange(scoped.valueStart, scoped.valueEnd))
                val top = V3Wire.readTlv(pduBuf, 0)
                pdu = V3Wire.children(pduBuf, top.valueStart, top.valueEnd)[2]
            } else { pduBuf = b; pdu = V3Wire.children(b, scoped.valueStart, scoped.valueEnd)[2] }
            val pduChildren = V3Wire.children(pduBuf, pdu.valueStart, pdu.valueEnd)
            val vbList = V3Wire.children(pduBuf, pduChildren[3].valueStart, pduChildren[3].valueEnd)
            val firstVb = V3Wire.children(pduBuf, vbList[0].valueStart, vbList[0].valueEnd)
            val reqOid = V3Wire.decodeOid(pduBuf.copyOfRange(firstVb[0].valueStart, firstVb[0].valueEnd))
            val signPass = if (wrongSign) "wrong-signing-pass" else authPass
            return if (pdu.tag == 0xA0) {
                val v = values[reqOid]
                buildResponse(msgId, user, signPass, privPass, 0xA2,
                    listOf(reqOid to (v?.toByteArray() ?: ByteArray(0))))
            } else {
                val next = values.keys.filter { it > reqOid }.minOrNull()
                buildResponse(msgId, user, signPass, privPass, 0xA2,
                    if (next == null) listOf(reqOid to ByteArray(0)) else listOf(next to values[next]!!.toByteArray()))
            }
        }
    }

    // ----------------------------------------------------------------- SSH

    private object SshWire2 {
        val GROUP14_PRIME = BigInteger(
            "FFFFFFFFFFFFFFFFC90FDAA22168C234C4C6628B80DC1CD129024E088A67CC74020BBEA63B139B22514A08798E3404DDEF9519B3CD3A431B302B0A6DF25F14374FE1356D6D51C245E485B576625E7EC6F44C42E9A637ED6B0BFF5CB6F406B7EDEE386BFB5A899FA5AE9F24117C4B1FE649286651ECE45B3DC2007CB8A163BF0598DA48361C55D39A69163FA8FD24CF5F83655D23DCA3AD961C62F356208552BB9ED529077096966D670C354E4ABC9804F1746C08CA18217C32905E462E36CE3BE39E772C180E86039B2783A2EC07A28FB5C55DF06F4C52C9DE2BCBF6955817183995497CEA956AE515D2261898FA051015728E5A8AACAA68FFFFFFFFFFFFFFFF", 16)
        fun u32(v: Long): ByteArray = byteArrayOf(((v shr 24) and 0xFF).toByte(), ((v shr 16) and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte(), (v and 0xFF).toByte())
        fun string(bytes: ByteArray): ByteArray = u32(bytes.size.toLong()) + bytes
        fun string(s: String): ByteArray = string(s.toByteArray(Charsets.UTF_8))
        fun bool(b: Boolean): ByteArray = byteArrayOf(if (b) 1 else 0)
        fun mpint(v: BigInteger): ByteArray {
            var bytes = v.toByteArray()
            if (bytes.size > 1 && bytes[0].toByte().toInt() == 0) bytes = bytes.copyOfRange(1, bytes.size)
            return string(bytes)
        }
        fun nameList(names: List<String>): ByteArray = string(names.joinToString(","))
        fun payload(vararg parts: ByteArray): ByteArray {
            val out = ByteArrayOutputStream(); parts.forEach { out.write(it) }; return out.toByteArray()
        }
        class Reader(private val bytes: ByteArray) {
            var pos = 0
            fun byte(): Int { if (pos >= bytes.size) throw java.io.EOFException(); return bytes[pos++].toInt() and 0xFF }
            fun bool(): Boolean = byte() != 0
            fun u32(): Long {
                if (pos + 4 > bytes.size) throw java.io.EOFException()
                val v = ((bytes[pos].toLong() and 0xFF) shl 24) or ((bytes[pos + 1].toLong() and 0xFF) shl 16) or ((bytes[pos + 2].toLong() and 0xFF) shl 8) or (bytes[pos + 3].toLong() and 0xFF)
                pos += 4; return v
            }
            fun string(): ByteArray {
                val len = u32(); if (len > bytes.size - pos) throw java.io.EOFException()
                val out = bytes.copyOfRange(pos, pos + len.toInt()); pos += len.toInt(); return out
            }
            fun mpint(): BigInteger { val b = string(); return if (b.isEmpty()) BigInteger.ZERO else BigInteger(1, b) }
        }
        fun fingerprint(blob: ByteArray): String =
            "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(blob))
    }

    /** Minimal SSH server fixture (DH group14-sha256, aes128-ctr, hmac-sha2-256). */
    private inner class SshFixtureServer : AutoCloseable {
        val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = socket.localPort
        val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val hostKeyBlob: ByteArray = run {
            val pub = keyPair.public as RSAPublicKey
            SshWire2.payload(SshWire2.string("ssh-rsa"), SshWire2.mpint(pub.publicExponent), SshWire2.mpint(pub.modulus))
        }
        val fingerprint: String = SshWire2.fingerprint(hostKeyBlob)
        val accepts = AtomicInteger(0)
        val authAttempts = AtomicInteger(0)
        val authUsers = Collections.synchronizedList(mutableListOf<String>())
        val execCommands = Collections.synchronizedList(mutableListOf<String>())
        @Volatile var hang = false
        @Volatile var expectedPassword = "e2e-ssh-pass"
        @Volatile private var running = true
        val thread = Thread({ serveLoop() }, "e2eb-ssh").apply { isDaemon = true; start() }
        override fun close() { running = false; runCatching { socket.close() } }
        private fun serveLoop() {
            while (running) {
                val client = try { socket.accept() } catch (_: Exception) { break }
                accepts.incrementAndGet()
                try { handle(client) } catch (_: Exception) { } finally { runCatching { client.close() } }
            }
        }
        private fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)
        private fun handle(client: Socket) {
            client.soTimeout = 10_000
            val input = client.getInputStream(); val output = client.getOutputStream()
            output.write("SSH-2.0-FixtureServer_1.0\r\n".toByteArray(Charsets.US_ASCII)); output.flush()
            val clientVersion = readVersionLine(input)
            if (hang) { Thread.sleep(15_000); return }
            val peer = ServerTransport(client, input, output)
            val clientKexInit = peer.readPacket() ?: return
            val serverKexInit = SshWire2.payload(
                byteArrayOf(20), ByteArray(16).also { SecureRandom().nextBytes(it) },
                SshWire2.nameList(listOf("diffie-hellman-group14-sha256")),
                SshWire2.nameList(listOf("rsa-sha2-256", "ssh-rsa")),
                SshWire2.nameList(listOf("aes128-ctr")), SshWire2.nameList(listOf("aes128-ctr")),
                SshWire2.nameList(listOf("hmac-sha2-256")), SshWire2.nameList(listOf("hmac-sha2-256")),
                SshWire2.nameList(listOf("none")), SshWire2.nameList(listOf("none")),
                SshWire2.string(ByteArray(0)), SshWire2.string(ByteArray(0)),
                SshWire2.bool(false), SshWire2.u32(0))
            peer.sendPacket(serverKexInit)
            val dhInit = peer.readPacket() ?: return
            val dr = SshWire2.Reader(dhInit)
            if (dr.byte() != 30) return
            val e = dr.mpint(); val p = SshWire2.GROUP14_PRIME
            val y = BigInteger(256, SecureRandom()).mod(p - BigInteger.ONE) + BigInteger.ONE
            val f = BigInteger.valueOf(2).modPow(y, p)
            val k = e.modPow(y, p)
            val h = sha256(SshWire2.string(clientVersion) + SshWire2.string("SSH-2.0-FixtureServer_1.0") +
                SshWire2.string(clientKexInit) + SshWire2.string(serverKexInit) +
                SshWire2.string(hostKeyBlob) + SshWire2.mpint(e) + SshWire2.mpint(f) + SshWire2.mpint(k))
            val sig = Signature.getInstance("SHA256withRSA").apply {
                initSign(keyPair.private as RSAPrivateKey); update(h) }.sign()
            val sigBlob = SshWire2.payload(SshWire2.string("rsa-sha2-256"), SshWire2.string(sig))
            peer.sendPacket(SshWire2.payload(byteArrayOf(31), SshWire2.string(hostKeyBlob), SshWire2.mpint(f), SshWire2.string(sigBlob)))
            val newKeys = peer.readPacket() ?: return
            if (newKeys.isEmpty() || (newKeys[0].toInt() and 0xFF) != 21) return
            peer.sendPacket(byteArrayOf(21))
            fun derive(letter: String, len: Int): ByteArray =
                sha256(SshWire2.mpint(k) + h + letter.toByteArray(Charsets.US_ASCII) + h).copyOf(len)
            peer.enableCrypto(derive("D", 16), derive("B", 16), derive("F", 32), derive("C", 16), derive("A", 16), derive("E", 32))
            var clientChannelId = -1L
            while (true) {
                val packet = peer.readPacket() ?: return
                if (packet.isEmpty()) continue
                val r = SshWire2.Reader(packet)
                when (r.byte()) {
                    5 -> { val service = String(r.string(), Charsets.UTF_8)
                        peer.sendPacket(SshWire2.payload(byteArrayOf(6), SshWire2.string(service))) }
                    50 -> {
                        val user = String(r.string(), Charsets.UTF_8); r.string()
                        val method = String(r.string(), Charsets.UTF_8); r.bool()
                        val password = String(r.string(), Charsets.UTF_8)
                        authUsers.add(user); authAttempts.incrementAndGet()
                        if (method == "password" && password == expectedPassword) peer.sendPacket(byteArrayOf(52))
                        else peer.sendPacket(SshWire2.payload(byteArrayOf(51), SshWire2.string("password"), SshWire2.bool(false)))
                    }
                    90 -> {
                        val type = String(r.string(), Charsets.UTF_8); clientChannelId = r.u32()
                        if (type != "session") {
                            peer.sendPacket(SshWire2.payload(byteArrayOf(92), SshWire2.u32(clientChannelId), SshWire2.u32(1), SshWire2.string("unknown channel type"))); return }
                        peer.sendPacket(SshWire2.payload(byteArrayOf(91), SshWire2.u32(clientChannelId), SshWire2.u32(0), SshWire2.u32(1_000_000), SshWire2.u32(32_768)))
                    }
                    98 -> {
                        val wanted = r.u32(); val reqType = String(r.string(), Charsets.UTF_8); val wantReply = r.bool()
                        if (reqType == "exec") {
                            val command = String(r.string(), Charsets.UTF_8); execCommands.add(command)
                            if (wantReply) peer.sendPacket(SshWire2.payload(byteArrayOf(99), SshWire2.u32(wanted)))
                            val stdout = "uptime-line\nsecond-line\n".toByteArray(Charsets.UTF_8)
                            var off = 0
                            while (off < stdout.size) {
                                val chunk = stdout.copyOfRange(off, minOf(stdout.size, off + 512))
                                peer.sendPacket(SshWire2.payload(byteArrayOf(94), SshWire2.u32(0), SshWire2.string(chunk)))
                                off += chunk.size }
                            peer.sendPacket(SshWire2.payload(byteArrayOf(98), SshWire2.u32(0), SshWire2.string("exit-status"), SshWire2.bool(false), SshWire2.u32(0)))
                            peer.sendPacket(SshWire2.payload(byteArrayOf(96), SshWire2.u32(0)))
                            peer.sendPacket(SshWire2.payload(byteArrayOf(97), SshWire2.u32(0)))
                            return }
                        if (wantReply) peer.sendPacket(SshWire2.payload(byteArrayOf(100), SshWire2.u32(wanted)))
                    }
                    else -> { }
                }
            }
        }
        private fun readVersionLine(input: java.io.InputStream): String {
            val sb = StringBuilder()
            while (true) { val b = input.read(); if (b < 0 || b == '\n'.code) break; sb.append(b.toChar()) }
            return sb.toString().trimEnd('\r')
        }
        private inner class ServerTransport(
            private val socket: Socket, private val input: java.io.InputStream, private val output: java.io.OutputStream
        ) {
            private var encCipher: Cipher? = null; private var decCipher: Cipher? = null
            private var encMac: Mac? = null; private var decMac: Mac? = null
            private var seqOut = 0L; private var seqIn = 0L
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
                val plain = SshWire2.u32((payload.size + 1 + paddingLen).toLong()) + byteArrayOf(paddingLen.toByte()) + payload + padding
                val outBytes = if (encCipher != null) {
                    val encrypted = encCipher!!.update(plain.copyOfRange(4, plain.size))
                    val mac = encMac!!.run { reset(); update(SshWire2.u32(seqOut)); update(plain); doFinal() }
                    plain.copyOf(4) + encrypted + mac } else plain
                synchronized(output) { output.write(outBytes); output.flush() }
                seqOut++
            }
            fun readPacket(): ByteArray? {
                val lenBytes = ByteArray(4); if (!readExact(lenBytes)) return null
                val packetLen = ((lenBytes[0].toLong() and 0xFF) shl 24) or ((lenBytes[1].toLong() and 0xFF) shl 16) or ((lenBytes[2].toLong() and 0xFF) shl 8) or (lenBytes[3].toLong() and 0xFF)
                if (packetLen < 1 || packetLen > 256_000) return null
                val body = ByteArray(packetLen.toInt()); if (!readExact(body)) return null
                val plainBody: ByteArray
                if (decCipher != null) {
                    plainBody = decCipher!!.update(body)
                    val macBytes = ByteArray(32); if (!readExact(macBytes)) return null
                    val expected = decMac!!.run { reset(); update(SshWire2.u32(seqIn)); update(lenBytes); update(plainBody); doFinal() }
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
                while (read < buf.size) { val r = input.read(buf, read, buf.size - read); if (r < 0) return false; read += r }
                return true
            }
        }
    }

    // ------------------------------------------------------- HTTP fixtures

    /** Route-based plain-HTTP fixture for Ubiquiti CPE + Huawei ONT flows. */
    private inner class HttpFixture : AutoCloseable {
        val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = socket.localPort
        val requests = Collections.synchronizedList(mutableListOf<Triple<String, String, String>>())
        @Volatile var handler: (method: String, path: String, body: String) ->
            Triple<Int, Map<String, String>, String> = { _, _, _ -> Triple(404, emptyMap(), "") }
        @Volatile private var running = true
        val thread = Thread({
            while (running) {
                val client = try { socket.accept() } catch (_: Exception) { break }
                Thread({
                    try {
                        client.soTimeout = 5_000
                        val input = client.getInputStream().bufferedReader()
                        val line = input.readLine() ?: run { client.close(); return@Thread }
                        val parts = line.split(" ")
                        var len = 0
                        while (true) { val l = input.readLine() ?: break; if (l.isEmpty()) break
                            if (l.lowercase().startsWith("content-length:")) len = l.substringAfter(':').trim().toIntOrNull() ?: 0 }
                        val reqBody = if (len > 0) { val buf = CharArray(len); var read = 0
                            while (read < len) { val n = input.read(buf, read, len - read); if (n < 0) break; read += n }
                            String(buf, 0, read) } else ""
                        val method = parts.getOrElse(0) { "" }; val path = parts.getOrElse(1) { "" }
                        requests.add(Triple(method, path, reqBody))
                        val (status, headers, body) = handler(method, path, reqBody)
                        val payload = body.toByteArray(Charsets.UTF_8)
                        val head = buildString {
                            append("HTTP/1.1 $status X\r\n"); append("Content-Length: ${payload.size}\r\n")
                            headers.forEach { (k, v) -> append("$k: $v\r\n") }
                            append("Connection: close\r\n\r\n") }
                        client.getOutputStream().write(head.toByteArray(Charsets.US_ASCII))
                        client.getOutputStream().write(payload); client.getOutputStream().flush()
                    } catch (_: Exception) {
                    } finally { runCatching { client.close() } }
                }).apply { isDaemon = true }.start()
            }
        }, "e2eb-http").apply { isDaemon = true; start() }
        override fun close() { running = false; runCatching { socket.close() } }
    }

    // ------------------------------------------------------------------ env

    private inner class Env : AutoCloseable {
        val tmpDir: File = Files.createTempDirectory("e2eb-rest").toFile()
        val restP12: File = makeP12(tmpDir, "rest.p12", "san=ip:127.0.0.1")
        val restCtxPair = contexts(restP12)
        val restTrust: SSLContext = restCtxPair.second
        val rest = TlsRestServer(restCtxPair.first)
        val plainRest = PlainRestServer()
        val v3 = V3Agent("e2e-auth-pass", "e2e-priv-pass")
        val ssh = SshFixtureServer()
        val cpeHttp = HttpFixture()
        val ontHttp = HttpFixture()
        val sshPins = mutableMapOf("dev-ssh" to ssh.fingerprint)

        val broker = RelayBroker(BrokerConfig(bindHost = "127.0.0.1", port = 0, adminToken = "test-admin-token", auditSink = {}))
        val httpPort: Int = broker.start()
        val http = HttpClient.newHttpClient()
        lateinit var gatewayId: String
        lateinit var token: String
        val runtimeRef = AtomicReference<GatewayRuntime?>(null)
        var runtime: GatewayRuntime? = null
        val tracker = RelayConnectionTracker()
        lateinit var client: RemoteOperationClient

        init {
            cpeHttp.handler = { method, path, _ ->
                when {
                    method == "POST" && path == "/login.cgi" ->
                        Triple(200, mapOf("Set-Cookie" to "SESSIONID=fixture-session"), "ok")
                    method == "GET" && path.startsWith("/index.cgi") ->
                        Triple(200, emptyMap(), """{"ssid":"CPE-LINK","ccq":92,"fwVersion":"v8.7.0","uptime":123456,"signal":-58}""")
                    else -> Triple(404, emptyMap(), "")
                }
            }
            ontHttp.handler = { method, path, _ ->
                when {
                    method == "GET" && path == "/asp/GetRandCount.asp" ->
                        Triple(200, emptyMap(), """<input name="onttoken" value="0123456789abcdef"/>""")
                    method == "POST" && path == "/login.cgi" ->
                        Triple(200, mapOf("Set-Cookie" to "sid=fixture-sid"), "ok")
                    method == "GET" && path == "/html/amp/opticinfo/opticinfo.asp" ->
                        Triple(200, emptyMap(), """<html>RxPower -22.5 dBm</html>""")
                    else -> Triple(404, emptyMap(), "")
                }
            }
            val (code, body) = adminPost(
                "/admin/enroll",
                """{"companyId":"lab-co","siteId":"site-a","label":"e2eb-gw",""" +
                    """"allowedOps":["routeros_rest_read","snmp_get","ssh_read","cpe_telemetry_read","ont_optical_read"],""" +
                    """"policyTtlMs":3600000,"maxConcurrentOps":4,"opTimeoutMs":5000,""" +
                    """"devices":[""" +
                    """{"host":"127.0.0.1","port":${rest.port},"proto":"http","deviceId":"dev-rest","siteId":"site-a","ops":["routeros_rest_read"]},""" +
                    """{"host":"127.0.0.1","port":${plainRest.port},"proto":"http","deviceId":"dev-rest-plain","siteId":"site-a","ops":["routeros_rest_read"]},""" +
                    """{"host":"127.0.0.1","port":${v3.port},"proto":"udp","deviceId":"dev-v3","siteId":"site-a","ops":["snmp_get"]},""" +
                    """{"host":"127.0.0.1","port":${ssh.port},"proto":"tcp","deviceId":"dev-ssh","siteId":"site-a","ops":["ssh_read"]},""" +
                    """{"host":"127.0.0.1","port":${cpeHttp.port},"proto":"tcp","deviceId":"dev-cpe","siteId":"site-a","ops":["cpe_telemetry_read"]},""" +
                    """{"host":"127.0.0.1","port":${ontHttp.port},"proto":"tcp","deviceId":"dev-ont","siteId":"site-a","ops":["ont_optical_read"]}]}"""
            )
            assertEquals("enroll failed: $body", 201, code)
            val enrolled = org.json.JSONObject(body)
            gatewayId = enrolled.getString("gatewayId")
            token = enrolled.getString("token")

            val resolver = DeviceEndpointResolver { id -> runtimeRef.get()?.policySnapshot()?.device(id) }
            val handlers = mutableMapOf<OperationType, Any>()
            @Suppress("UNCHECKED_CAST")
            val drivers = GatewayDeviceDrivers.readOnlyHandlers(
                resolver = resolver,
                snmpV3CredentialProvider = { id -> if (id == "dev-v3") SnmpV3Credential("e2euser", "e2e-auth-pass".toCharArray(), "e2e-priv-pass".toCharArray()) else null },
                snmpV3OidAllowlists = mapOf("dev-v3" to listOf(".1.3.6.1.2.1.1")),
                snmpV3UseSha256 = false,
                routerOsSslContext = restTrust,
                routerOsRestEnabled = true,
                routerOsRestUsernameProvider = { _ -> "fixture-admin" },
                routerOsRestPasswordProvider = { _ -> "fixture-pass".toCharArray() },
                routerOsRestEndpointAllowlists = mapOf(
                    "dev-rest" to listOf("/rest/system/resource"),
                    "dev-rest-plain" to listOf("/rest/system/resource")
                )
            )
            val all = mutableMapOf<OperationType, com.mysvcs.gateway.OperationHandler>()
            all.putAll(drivers)
            val sshHandler = GatewaySshDrivers.readOnlyHandler(
                resolver = resolver, username = "e2euser",
                passwordProvider = { id -> if (id == "dev-ssh") "e2e-ssh-pass".toCharArray() else null },
                hostKeyPins = sshPins,
                commandMap = mapOf("device-uptime" to "uptime"),
                ioTimeoutMs = 10_000L
            )!!
            all[OperationType.SSH_READ] = sshHandler
            all.putAll(GatewayCpeDrivers.readOnlyHandlers(
                resolver = resolver,
                ontProfiles = mapOf("dev-ont" to OntProfile(OntVendor.HUAWEI)),
                cpeProfiles = mapOf("dev-cpe" to CpeProfile(CpeVendor.UBIQUITI)),
                credentialProvider = { id -> when (id) {
                    "dev-cpe" -> DeviceCredential("e2euser", "e2e-cpe-pass".toCharArray())
                    "dev-ont" -> DeviceCredential("e2eont", "e2e-ont-pass".toCharArray())
                    else -> null } }
            ))
            handlers.clear()
            val rt = GatewayRuntime(
                GatewayRuntime.GatewayRuntimeConfig(
                    brokerWsUrl = "ws://127.0.0.1:${broker.actualWsPort}/ws",
                    token = token, gatewayId = gatewayId, expectedCompanyId = "lab-co",
                    label = "e2eb-gw", heartbeatIntervalMs = 200, staleAfterMs = 5_000,
                    reconnectBaseMs = 50, reconnectCapMs = 200, maxReconnectAttempts = 0,
                    connectTimeoutMs = 3_000, operationHandlers = all
                )
            )
            runtime = rt
            runtimeRef.set(rt)
            rt.start()
            assertTrue("gateway usable", rt.awaitUsable(8_000))

            val transport = ConfigurableRelayTransport(
                RelayEndpointConfig(enabled = true, baseUrl = "http://127.0.0.1:$httpPort", token = token))
            client = RemoteOperationClient(transport, tracker) { "lab-co" }
        }

        fun adminPost(path: String, json: String): Pair<Int, String> {
            val req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$httpPort$path"))
                .header("Authorization", "Bearer test-admin-token")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .timeout(Duration.ofSeconds(10)).build()
            val resp = http.send(req, HttpResponse.BodyHandlers.ofString())
            return resp.statusCode() to resp.body()
        }

        override fun close() {
            runtime?.stop(); broker.stop(); rest.close(); plainRest.close()
            v3.close(); ssh.close(); cpeHttp.close(); ontHttp.close()
            runCatching { tmpDir.deleteRecursively() }
        }
    }

    private fun env(): Env = Env().also { envs.add(it) }

    private fun success(outcome: Any): com.example.noc.transport.RemoteOperationOutcome.Success =
        outcome as? com.example.noc.transport.RemoteOperationOutcome.Success
            ?: throw AssertionError("expected Success, got $outcome")

    // ---------------------------------------------------------------- tests

    @Test
    fun routerOsRestFailuresAreAccurate() = runBlocking {
        val e = env()
        // Non-allowlisted endpoint: refused before credentials/network.
        val deniedPath = e.client.execute(RemoteOperationRequest(
            "dev-rest", RemoteOperationParams.RouterOsRestRead("/rest/system/identity"), requestId = "e2eb-rest-2"))
        assertEquals(com.example.noc.transport.RemoteOperationOutcome.Failed("endpoint-not-allowed", "e2eb-rest-2"), deniedPath)
        assertEquals(0, e.rest.requests.size)
        // Plain-HTTP endpoint: verified TLS handshake must fail (no plaintext fallback).
        val plain = e.client.execute(RemoteOperationRequest(
            "dev-rest-plain", RemoteOperationParams.RouterOsRestRead("/rest/system/resource"), requestId = "e2eb-rest-3"))
        val failed = plain as? com.example.noc.transport.RemoteOperationOutcome.Failed
            ?: throw AssertionError("expected Failed, got $plain")
        assertEquals("connect-failed", failed.detail)
    }

    @Test
    fun snmpV3AuthPrivEndToEnd() = runBlocking {
        val e = env()
        val outcome = e.client.execute(RemoteOperationRequest(
            "dev-v3", RemoteOperationParams.SnmpGet(".1.3.6.1.2.1.1.1.0"), requestId = "e2eb-v3-1"))
        val ok = success(outcome)
        assertEquals("v3-sysdescr", ok.reading["value"])
        assertEquals(".1.3.6.1.2.1.1.1.0", ok.reading["oid"])
        assertTrue("agent verified at least one authenticated request", e.v3.authRequests.get() >= 1)
    }

    @Test
    fun snmpV3WrongSigningKeyFailsAuthFailed() = runBlocking {
        val e = env()
        e.v3.wrongSign = true
        val outcome = e.client.execute(RemoteOperationRequest(
            "dev-v3", RemoteOperationParams.SnmpGet(".1.3.6.1.2.1.1.1.0"), requestId = "e2eb-v3-2"))
        assertEquals(com.example.noc.transport.RemoteOperationOutcome.Failed("auth-failed", "e2eb-v3-2"), outcome)
        e.v3.wrongSign = false
    }

    @Test
    fun sshExecEndToEndWithPinnedHostKey() = runBlocking {
        val e = env()
        val outcome = e.client.execute(RemoteOperationRequest(
            "dev-ssh", RemoteOperationParams.SshRead("device-uptime"), requestId = "e2eb-ssh-1"))
        val ok = success(outcome)
        assertEquals("0", ok.reading["exit"])
        assertTrue("stdout carries fixture lines: ${ok.reading}", (ok.reading["stdout"] ?: "").contains("uptime-line"))
        assertFalse(outcome.toString().contains("e2e-ssh-pass"))
        synchronized(e.ssh.execCommands) { assertEquals(listOf("uptime"), e.ssh.execCommands.toList()) }
        synchronized(e.ssh.authUsers) { assertEquals(listOf("e2euser"), e.ssh.authUsers.toList()) }
    }

    @Test
    fun sshHostKeyMismatchFailsBeforeAuthentication() = runBlocking {
        val e = env()
        val wrongPin = "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(ByteArray(32) { 0x41 })
        e.sshPins["dev-ssh"] = wrongPin
        val outcome = e.client.execute(RemoteOperationRequest(
            "dev-ssh", RemoteOperationParams.SshRead("device-uptime"), requestId = "e2eb-ssh-2"))
        assertEquals(com.example.noc.transport.RemoteOperationOutcome.Failed("host-key-mismatch", "e2eb-ssh-2"), outcome)
        assertEquals("no auth attempt on pin mismatch", 0, e.ssh.authAttempts.get())
        e.sshPins["dev-ssh"] = e.ssh.fingerprint
    }

    @Test
    fun sshCancellationInterruptsHandler() = runBlocking {
        val e = env()
        e.ssh.hang = true
        val deferred = async(Dispatchers.IO) {
            e.client.execute(RemoteOperationRequest(
                "dev-ssh", RemoteOperationParams.SshRead("device-uptime"),
                timeoutMs = 10_000, requestId = "e2eb-ssh-3"))
        }
        val deadline = System.currentTimeMillis() + 5_000
        while (e.ssh.accepts.get() == 0 && System.currentTimeMillis() < deadline) Thread.sleep(25)
        assertTrue("ssh fixture saw the connection", e.ssh.accepts.get() >= 1)
        assertTrue("broker cancel accepted", e.client.cancel("e2eb-ssh-3"))
        val outcome = deferred.await()
        assertEquals(com.example.noc.transport.RemoteOperationOutcome.Failed("cancelled", "e2eb-ssh-3"), outcome)
        e.ssh.hang = false
    }

    @Test
    fun cpeUbiquitiTelemetryEndToEnd() = runBlocking {
        val e = env()
        val outcome = e.client.execute(RemoteOperationRequest(
            "dev-cpe", RemoteOperationParams.CpeTelemetry("all"), requestId = "e2eb-cpe-1"))
        val ok = success(outcome)
        assertEquals("ubiquiti", ok.reading["vendor"])
        assertEquals("CPE-LINK", ok.reading["ssid"])
        assertEquals("-58", ok.reading["signalDbm"])
        assertEquals("92", ok.reading["ccq"])
        synchronized(e.cpeHttp.requests) {
            val seen = e.cpeHttp.requests.map { it.first to it.second }
            assertTrue("login first: $seen", seen.first() == ("POST" to "/login.cgi"))
            assertTrue("status fetched: $seen", seen.any { it.first == "GET" && it.second.startsWith("/index.cgi") })
        }
    }

    @Test
    fun ontHuaweiOpticalEndToEnd() = runBlocking {
        val e = env()
        val outcome = e.client.execute(RemoteOperationRequest(
            "dev-ont", RemoteOperationParams.OntOptical, requestId = "e2eb-ont-1"))
        val ok = success(outcome)
        assertEquals("huawei", ok.reading["vendor"])
        assertEquals("-22.5", ok.reading["rxDbm"])
        synchronized(e.ontHttp.requests) {
            val paths = e.ontHttp.requests.map { it.second }
            assertTrue("token fetched: $paths", paths.contains("/asp/GetRandCount.asp"))
            assertTrue("optic info fetched: $paths", paths.contains("/html/amp/opticinfo/opticinfo.asp"))
        }
    }
}
