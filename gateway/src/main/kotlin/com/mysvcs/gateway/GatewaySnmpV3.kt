package com.mysvcs.gateway

import java.io.ByteArrayOutputStream
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Phase 7C.2-D.4-C.1: read-only SNMPv3 USM GET/GETNEXT for the standalone
 * gateway, adapted from the Android app's SNMPv3 engine (RFC 3414/7860) and
 * hardened to gateway rules:
 *  - authPriv (AES-128 CFB) or authNoPriv (HMAC-SHA1 / HMAC-SHA256); noAuth is
 *    never accepted, and response security flags must match the profile
 *    (no downgrade to plaintext when privacy was negotiated, and vice versa).
 *  - Response HMAC is verified in constant time over the exact received bytes
 *    (authParam zeroed in place) before any varbind is trusted.
 *  - Replay checks: per-operation engine discovery, response msgId must match
 *    the request, response engineBoots/engineTime must not precede discovery.
 *  - Explicit per-device OID allowlists (fail-closed when none configured);
 *    authorization is checked BEFORE any credential use or network access.
 *  - No SET exists anywhere in this file: only GetRequest/GetNextRequest PDUs
 *    are constructible. USM Report PDUs map to sanitized failure codes.
 *  - Deadlines/cancellation flow through the shared deadline-sliced UDP
 *    transport; credentials are caller-wiped CharArrays.
 */

data class SnmpV3Credential(
    val username: String,
    val authPassword: CharArray,
    val privPassword: CharArray = CharArray(0)
) {
    fun wipe() {
        authPassword.fill('\u0000')
        privPassword.fill('\u0000')
    }
}

internal object SnmpV3Codec {
    private const val TAG_INTEGER = 0x02
    private const val TAG_OCTET = 0x04
    private const val TAG_NULL = 0x05
    private const val TAG_SEQ = 0x30
    const val TAG_GET = 0xA0
    const val TAG_GETNEXT = 0xA1
    private const val TAG_RESPONSE = 0xA2
    private const val TAG_REPORT = 0xA8

    private val random = SecureRandom()

    data class Tlv(val tag: Int, val valueStart: Int, val valueEnd: Int, val next: Int)

    fun readTlv(b: ByteArray, off: Int): Tlv {
        if (off < 0 || off + 2 > b.size) throw DriverFailureException("bad-response")
        val tag = b[off].toInt() and 0xFF
        var pos = off + 1
        val first = b[pos++].toInt() and 0xFF
        val len: Int
        if (first and 0x80 == 0) {
            len = first
        } else {
            val n = first and 0x7F
            if (n == 0 || n > 4 || pos + n > b.size) throw DriverFailureException("bad-response")
            var acc = 0
            repeat(n) { acc = (acc shl 8) or (b[pos++].toInt() and 0xFF) }
            len = acc
        }
        val valueEnd = pos + len
        if (valueEnd > b.size) throw DriverFailureException("bad-response")
        return Tlv(tag, pos, valueEnd, valueEnd)
    }

    fun children(b: ByteArray, from: Int, until: Int): List<Tlv> {
        val out = mutableListOf<Tlv>()
        var pos = from
        while (pos < until) {
            val node = readTlv(b, pos)
            if (node.next > until) throw DriverFailureException("bad-response")
            out.add(node)
            pos = node.next
        }
        return out
    }

    fun tlv(tag: Int, value: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val len = value.size
        when {
            len < 0x80 -> out.write(len)
            len <= 0xFF -> { out.write(0x81); out.write(len) }
            else -> { out.write(0x82); out.write((len shr 8) and 0xFF); out.write(len and 0xFF) }
        }
        out.write(value)
        return out.toByteArray()
    }

    private fun encodeInt(v: Long): ByteArray = tlv(TAG_INTEGER, java.math.BigInteger.valueOf(v).toByteArray())
    private fun encodeOctet(b: ByteArray): ByteArray = tlv(TAG_OCTET, b)
    private fun intValue(b: ByteArray, node: Tlv): Long =
        if (node.valueEnd <= node.valueStart) 0L
        else java.math.BigInteger(b.copyOfRange(node.valueStart, node.valueEnd)).toLong()
    private fun bytes(b: ByteArray, node: Tlv): ByteArray = b.copyOfRange(node.valueStart, node.valueEnd)

    // ------------------------------------------------------------ building

    fun buildDiscovery(msgId: Int): ByteArray {
        val global = tlv(TAG_SEQ, encodeInt(msgId.toLong()) + encodeInt(4096) + encodeOctet(byteArrayOf(0x04)) + encodeInt(3))
        val secInner = tlv(
            TAG_SEQ,
            encodeOctet(ByteArray(0)) + encodeInt(0) + encodeInt(0) +
                encodeOctet(ByteArray(0)) + encodeOctet(ByteArray(0)) + encodeOctet(ByteArray(0))
        )
        val scoped = tlv(
            TAG_SEQ,
            encodeOctet(ByteArray(0)) + encodeOctet(ByteArray(0)) +
                tlv(TAG_GET, encodeInt(msgId.toLong()) + encodeInt(0) + encodeInt(0) + tlv(TAG_SEQ, ByteArray(0)))
        )
        return tlv(TAG_SEQ, encodeInt(3) + global + encodeOctet(secInner) + scoped)
    }

    fun buildRequest(
        msgId: Int, pduTag: Int, engineId: ByteArray, engineBoots: Int, engineTime: Int,
        username: String, authPassword: CharArray, privPassword: CharArray,
        useSha256: Boolean, oids: List<String>
    ): ByteArray {
        val useAuth = authPassword.isNotEmpty()
        require(useAuth) { "auth required" }
        val usePriv = privPassword.isNotEmpty()
        val flags = (0x01 or (if (usePriv) 0x02 else 0) or 0x04).toByte()
        val global = tlv(
            TAG_SEQ,
            encodeInt(msgId.toLong()) + encodeInt(4096) + encodeOctet(byteArrayOf(flags)) + encodeInt(3)
        )
        val varBinds = ByteArrayOutputStream()
        oids.forEach { oid ->
            varBinds.write(tlv(TAG_SEQ, tlv(SnmpBer.TAG_OID, SnmpBer.encodeOid(oid)) + tlv(TAG_NULL, ByteArray(0))))
        }
        val pdu = tlv(
            pduTag,
            encodeInt(msgId.toLong()) + encodeInt(0) + encodeInt(0) + tlv(TAG_SEQ, varBinds.toByteArray())
        )
        val plainScoped = tlv(TAG_SEQ, encodeOctet(engineId) + encodeOctet(ByteArray(0)) + pdu)
        val privSalt = if (usePriv) ByteArray(8).also { random.nextBytes(it) } else ByteArray(0)
        val scopedSection = if (usePriv) {
            val privKey = localize(privPassword, engineId, useSha256, 16)
            val iv = ByteArray(16)
            putInt(iv, 0, engineBoots); putInt(iv, 4, engineTime)
            System.arraycopy(privSalt, 0, iv, 8, 8)
            val cipher = Cipher.getInstance("AES/CFB/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(privKey, "AES"), IvParameterSpec(iv))
            encodeOctet(cipher.doFinal(plainScoped))
        } else {
            plainScoped
        }
        val authLen = if (useSha256) 24 else 12
        fun secParams(authParam: ByteArray): ByteArray = encodeOctet(
            tlv(
                TAG_SEQ,
                encodeOctet(engineId) + encodeInt(engineBoots.toLong()) + encodeInt(engineTime.toLong()) +
                    encodeOctet(username.toByteArray(Charsets.UTF_8)) + encodeOctet(authParam) + encodeOctet(privSalt)
            )
        )
        val unsigned = tlv(TAG_SEQ, encodeInt(3) + global + secParams(ByteArray(authLen)) + scopedSection)
        val authKey = localize(authPassword, engineId, useSha256, if (useSha256) 32 else 20)
        val macAlg = if (useSha256) "HmacSHA256" else "HmacSHA1"
        val mac = Mac.getInstance(macAlg).apply { init(SecretKeySpec(authKey, macAlg)) }.doFinal(unsigned)
        return tlv(TAG_SEQ, encodeInt(3) + global + secParams(mac.copyOf(authLen)) + scopedSection)
    }

    private fun putInt(b: ByteArray, off: Int, v: Int) {
        b[off] = (v ushr 24).toByte(); b[off + 1] = (v ushr 16).toByte()
        b[off + 2] = (v ushr 8).toByte(); b[off + 3] = v.toByte()
    }

    // USM key localization (RFC 3414 / RFC 7860): 1M iterations of the password
    // cycle, then digest(ku + engineID + ku), truncated to [len].
    fun localize(password: CharArray, engineId: ByteArray, sha256: Boolean, len: Int): ByteArray {
        val mdAlg = if (sha256) "SHA-256" else "SHA-1"
        val passBytes = String(password).toByteArray(Charsets.UTF_8)
        require(passBytes.isNotEmpty()) { "password required" }
        val md = MessageDigest.getInstance(mdAlg)
        var remaining = 1_048_576
        var idx = 0
        val buf = ByteArray(64)
        while (remaining > 0) {
            for (i in buf.indices) {
                buf[i] = passBytes[idx % passBytes.size]
                idx++
            }
            md.update(buf, 0, minOf(64, remaining))
            remaining -= 64
        }
        val ku = md.digest()
        val md2 = MessageDigest.getInstance(mdAlg)
        md2.update(ku); md2.update(engineId); md2.update(ku)
        return md2.digest().copyOf(len)
    }

    // ------------------------------------------------------------ parsing

    data class UsmParams(val engineId: ByteArray, val engineBoots: Int, val engineTime: Int)

    private data class ParsedMessage(
        val msgId: Int,
        val flags: Int,
        val usm: List<Tlv>,          // engineId, boots, time, user, authParam, privParam (absolute offsets)
        val authParam: Tlv,
        val privSalt: Tlv,
        val scoped: Tlv,
        val version: Int
    )

    private fun parseHeader(b: ByteArray): ParsedMessage {
        val top = readTlv(b, 0)
        if (top.tag != TAG_SEQ) throw DriverFailureException("bad-response")
        val parts = children(b, top.valueStart, top.valueEnd)
        if (parts.size < 4) throw DriverFailureException("bad-response")
        val version = intValue(b, parts[0]).toInt()
        val global = children(b, parts[1].valueStart, parts[1].valueEnd)
        if (global.size < 4) throw DriverFailureException("bad-response")
        val msgId = intValue(b, global[0]).toInt()
        val flagsBytes = bytes(b, global[2])
        val flags = if (flagsBytes.isNotEmpty()) flagsBytes[0].toInt() and 0xFF else 0
        val secModel = intValue(b, global[3]).toInt()
        if (secModel != 3) throw DriverFailureException("bad-response")
        val secOctet = parts[2]
        if (secOctet.tag != TAG_OCTET) throw DriverFailureException("bad-response")
        val secSeq = readTlv(b, secOctet.valueStart)
        if (secSeq.tag != TAG_SEQ) throw DriverFailureException("bad-response")
        val usm = children(b, secSeq.valueStart, secSeq.valueEnd)
        if (usm.size < 6) throw DriverFailureException("bad-response")
        return ParsedMessage(msgId, flags, usm, usm[4], usm[5], parts[3], version)
    }

    fun parseDiscovery(b: ByteArray): UsmParams {
        val msg = parseHeader(b)
        if (msg.version != 3) throw DriverFailureException("bad-response")
        val engineId = bytes(b, msg.usm[0])
        if (engineId.isEmpty()) throw DriverFailureException("bad-response")
        return UsmParams(
            engineId,
            intValue(b, msg.usm[1]).toInt(),
            intValue(b, msg.usm[2]).toInt()
        )
    }

    /** Verifies HMAC + replay fields + security flags, then decrypts and parses varbinds. */
    fun verifyAndParse(
        b: ByteArray,
        cred: SnmpV3Credential,
        expectedMsgId: Int,
        discovered: UsmParams,
        useSha256: Boolean
    ): List<SnmpBer.VarBind> {
        val msg = parseHeader(b)
        if (msg.version != 3) throw DriverFailureException("bad-response")
        if (msg.msgId != expectedMsgId) throw DriverFailureException("response-id-mismatch")
        val expectPriv = cred.privPassword.isNotEmpty()
        val authBit = msg.flags and 0x01 != 0
        val privBit = msg.flags and 0x02 != 0
        if (!authBit) throw DriverFailureException("auth-failed")
        val engineId = bytes(b, msg.usm[0])
        if (!engineId.contentEquals(discovered.engineId)) throw DriverFailureException("engine-mismatch")
        val boots = intValue(b, msg.usm[1]).toInt()
        val time = intValue(b, msg.usm[2]).toInt()
        if (boots < discovered.engineBoots || (boots == discovered.engineBoots && time < discovered.engineTime)) {
            throw DriverFailureException("stale-engine-time")
        }
        // HMAC over the exact received bytes with authParam zeroed in place.
        val authLen = if (useSha256) 24 else 12
        val receivedMac = bytes(b, msg.authParam)
        if (receivedMac.size != authLen) throw DriverFailureException("auth-failed")
        val zeroed = b.copyOf()
        for (i in msg.authParam.valueStart until msg.authParam.valueEnd) zeroed[i] = 0
        val macAlg = if (useSha256) "HmacSHA256" else "HmacSHA1"
        val authKey = localize(cred.authPassword, engineId, useSha256, if (useSha256) 32 else 20)
        val computed = Mac.getInstance(macAlg).apply { init(SecretKeySpec(authKey, macAlg)) }.doFinal(zeroed)
        if (!MessageDigest.isEqual(computed.copyOf(authLen), receivedMac)) {
            throw DriverFailureException("auth-failed")
        }
        // Downgrade check AFTER authentication: a plaintext (or unexpectedly
        // encrypted) response to the negotiated profile is rejected even when
        // its MAC is valid.
        if (privBit != expectPriv) throw DriverFailureException("security-level-mismatch")
        // Scoped PDU: encrypted octet string iff privacy negotiated.
        val privSalt = bytes(b, msg.privSalt)
        val plainScoped: ByteArray = when {
            expectPriv -> {
                if (msg.scoped.tag != TAG_OCTET || privSalt.size != 8) {
                    throw DriverFailureException("security-level-mismatch")
                }
                val privKey = localize(cred.privPassword, engineId, useSha256, 16)
                val iv = ByteArray(16)
                putInt(iv, 0, boots); putInt(iv, 4, time)
                System.arraycopy(privSalt, 0, iv, 8, 8)
                val cipher = Cipher.getInstance("AES/CFB/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(privKey, "AES"), IvParameterSpec(iv))
                try {
                    cipher.doFinal(bytes(b, msg.scoped))
                } catch (_: Exception) {
                    throw DriverFailureException("auth-failed")
                }
            }
            else -> {
                if (msg.scoped.tag != TAG_SEQ) throw DriverFailureException("security-level-mismatch")
                // Parse directly from the original buffer offsets.
                return parseScoped(b, msg.scoped)
            }
        }
        val scopedTop = readTlv(plainScoped, 0)
        if (scopedTop.tag != TAG_SEQ) throw DriverFailureException("bad-response")
        val scopedChildren = children(plainScoped, scopedTop.valueStart, scopedTop.valueEnd)
        return parsePdu(plainScoped, scopedChildren)
    }

    private fun parseScoped(b: ByteArray, scoped: Tlv): List<SnmpBer.VarBind> {
        val scopedChildren = children(b, scoped.valueStart, scoped.valueEnd)
        if (scopedChildren.size < 3) throw DriverFailureException("bad-response")
        return parsePdu(b, scopedChildren)
    }

    private fun parsePdu(b: ByteArray, scopedChildren: List<Tlv>): List<SnmpBer.VarBind> {
        val pdu = scopedChildren[2]
        if (pdu.tag == TAG_REPORT) throw DriverFailureException("usm-report")
        if (pdu.tag != TAG_RESPONSE) throw DriverFailureException("bad-response")
        val fields = children(b, pdu.valueStart, pdu.valueEnd)
        if (fields.size < 4) throw DriverFailureException("bad-response")
        val errorStatus = intValue(b, fields[1]).toInt()
        if (errorStatus != 0) throw DriverFailureException("snmp-error-$errorStatus")
        val vbSeq = fields[3]
        val pairs = children(b, vbSeq.valueStart, vbSeq.valueEnd)
        return pairs.map { pair ->
            val ab = children(b, pair.valueStart, pair.valueEnd)
            if (ab.size < 2) throw DriverFailureException("bad-response")
            SnmpBer.VarBind(
                SnmpBer.decodeOid(bytes(b, ab[0])),
                ab[1].tag,
                bytes(b, ab[1])
            )
        }
    }
}

/** Explicit per-device OID allowlist check (prefix or exact, leading "." normalized). */
internal fun snmpOidAllowed(oid: String, prefixes: List<String>): Boolean {
    fun norm(s: String): String = "." + s.trim().trimStart('.')
    val o = norm(oid)
    return prefixes.any { p ->
        val prefix = norm(p)
        o == prefix || o.startsWith("$prefix.")
    }
}

// ------------------------------------------------------------------- handler

/** Read-only SNMPv3 GET/WALK handler (authPriv or authNoPriv; never noAuth). */
class SnmpV3ReadHandler(
    private val resolver: DeviceEndpointResolver,
    private val credentialProvider: (deviceId: String) -> SnmpV3Credential?,
    private val oidAllowlists: Map<String, List<String>> = emptyMap(),
    private val transport: SnmpUdpTransport = DatagramSnmpTransport(),
    private val ioTimeoutMs: Long = 2_000L,
    private val useSha256: Boolean = false
) : OperationHandler {
    private val msgIds = AtomicInteger((System.nanoTime() and 0x7FFFFFFFL).toInt().coerceAtLeast(1))

    override fun execute(request: OperationRequest): Map<String, String> = execute(request, Long.MAX_VALUE)

    override fun execute(request: OperationRequest, deadlineMs: Long): Map<String, String> {
        val opDeadline = minOf(deadlineMs, System.currentTimeMillis() + ioTimeoutMs.coerceAtLeast(1L) * 8L)
        val device = resolver.resolve(request.deviceId) ?: throw DriverFailureException("device-unresolved")
        if (!device.proto.equals("udp", ignoreCase = true)) throw DriverFailureException("device-proto-mismatch")
        val prefixes = oidAllowlists[request.deviceId].orEmpty()
        if (prefixes.isEmpty()) throw DriverFailureException("oid-not-allowed")
        val params = request.params
        val requestedOids: List<String> = when (params) {
            is OperationParams.SnmpGet -> listOf(params.oid)
            is OperationParams.SnmpWalk -> listOf(params.rootOid)
            else -> throw DriverFailureException("params-mismatch")
        }
        // Authorization (allowlist) is enforced before credential resolution/network.
        if (!requestedOids.all { snmpOidAllowed(it, prefixes) }) throw DriverFailureException("oid-not-allowed")
        val cred = credentialProvider(request.deviceId) ?: throw DriverFailureException("unconfigured")
        try {
            if (cred.username.isBlank() || cred.authPassword.isEmpty()) throw DriverFailureException("unconfigured")
            val engine = discover(device, opDeadline)
            return when (params) {
                is OperationParams.SnmpGet -> {
                    val vb = exchange(device, cred, engine, SnmpV3Codec.TAG_GET, params.oid, opDeadline)
                    mapOf("oid" to vb.oid, "value" to SnmpBer.formatValue(vb))
                }
                is OperationParams.SnmpWalk -> walk(device, cred, engine, params, opDeadline)
                else -> throw DriverFailureException("params-mismatch")
            }
        } finally {
            cred.wipe()
        }
    }

    private fun discover(device: PolicyDevice, opDeadline: Long): SnmpV3Codec.UsmParams {
        val msgId = nextMsgId()
        val packet = SnmpV3Codec.buildDiscovery(msgId)
        val response = exchangeRaw(device, packet, opDeadline)
        return SnmpV3Codec.parseDiscovery(response)
    }

    private fun exchangeRaw(device: PolicyDevice, packet: ByteArray, opDeadline: Long): ByteArray {
        val perExchange = System.currentTimeMillis() + ioTimeoutMs.coerceAtLeast(1L)
        val effectiveDeadline = minOf(perExchange, opDeadline)
        return try {
            transport.exchange(device.host, device.port, packet, effectiveDeadline)
        } catch (e: SocketTimeoutException) {
            throw DriverFailureException("timeout")
        } catch (e: DriverFailureException) {
            throw e
        } catch (e: Exception) {
            throw DriverFailureException("transport-failure")
        }
    }

    private fun exchange(
        device: PolicyDevice, cred: SnmpV3Credential, engine: SnmpV3Codec.UsmParams,
        pduTag: Int, oid: String, opDeadline: Long
    ): SnmpBer.VarBind {
        val msgId = nextMsgId()
        val packet = SnmpV3Codec.buildRequest(
            msgId, pduTag, engine.engineId, engine.engineBoots, engine.engineTime,
            cred.username, cred.authPassword, cred.privPassword, useSha256, listOf(oid)
        )
        val response = exchangeRaw(device, packet, opDeadline)
        val vbs = SnmpV3Codec.verifyAndParse(response, cred, msgId, engine, useSha256)
        return vbs.firstOrNull() ?: throw DriverFailureException("bad-response")
    }

    private fun walk(
        device: PolicyDevice, cred: SnmpV3Credential, engine: SnmpV3Codec.UsmParams,
        params: OperationParams.SnmpWalk, opDeadline: Long
    ): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        var current = params.rootOid
        var count = 0
        while (count < params.maxEntries) {
            if (Thread.currentThread().isInterrupted) throw DriverFailureException("cancelled")
            val vb = try {
                exchange(device, cred, engine, SnmpV3Codec.TAG_GETNEXT, current, opDeadline)
            } catch (e: DriverFailureException) {
                if (e.code == "timeout" && count > 0) break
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

    private fun nextMsgId(): Int {
        val v = msgIds.updateAndGet { if (it >= Int.MAX_VALUE - 1) 1 else it + 1 }
        return v
    }
}
