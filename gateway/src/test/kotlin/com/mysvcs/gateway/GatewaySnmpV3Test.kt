package com.mysvcs.gateway

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Phase 7C.2-D.4-C.1 — synthetic loopback SNMPv3 agent fixture.
 * The agent performs real USM discovery, HMAC verification and AES-CFB
 * decryption; modes simulate wrong keys, replayed/wrong msgIds and a
 * plaintext-downgrade response. No SET exists in client or fixture.
 */
class GatewaySnmpV3Test {

    private enum class Mode { NORMAL, WRONG_KEY, REPLAY_MSGID, STALE_TIME, DOWNGRADE_PLAIN }

    private inner class V3Agent(
        val authPass: String,
        val privPass: String = "",
        val useSha256: Boolean = false
    ) : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = socket.localPort
        val packets = AtomicInteger(0)
        val authRequests = AtomicInteger(0)
        @Volatile var mode = Mode.NORMAL
        @Volatile private var running = true
        val engineId = byteArrayOf(0x80.toByte(), 0x00, 0x1F, 0x88.toByte(), 0x80.toByte(), 0x01, 0x02, 0x03, 0x04)
        val boots = 7
        val engineTime = 3600
        val values = linkedMapOf(
            ".1.3.6.1.2.1.1.1.0" to "v3-sysdescr",
            ".1.3.6.1.2.1.1.5.0" to "v3-gw",
            ".1.3.6.1.2.1.1.5.1" to "v3-gw-1"
        )

        val thread = Thread({ loop() }, "v3-fixture-agent").apply { isDaemon = true; start() }

        private fun loop() {
            val buf = ByteArray(8192)
            while (running) {
                val pkt = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(pkt)
                } catch (_: Exception) {
                    break
                }
                packets.incrementAndGet()
                try {
                    val resp = handle(pkt.data.copyOf(pkt.length)) ?: continue
                    socket.send(DatagramPacket(resp, resp.size, pkt.address, pkt.port))
                } catch (_: Exception) {
                }
            }
        }

        override fun close() {
            running = false
            runCatching { socket.close() }
        }

        private fun tlvInt(v: Long) = SnmpV3Codec.tlv(0x02, java.math.BigInteger.valueOf(v).toByteArray())
        private fun putInt(b: ByteArray, off: Int, v: Int) {
            b[off] = (v ushr 24).toByte(); b[off + 1] = (v ushr 16).toByte()
            b[off + 2] = (v ushr 8).toByte(); b[off + 3] = v.toByte()
        }
        private fun octet(b: ByteArray) = SnmpV3Codec.tlv(0x04, b)
        private fun seq(b: ByteArray) = SnmpV3Codec.tlv(0x30, b)

        private fun headerOf(b: ByteArray): Triple<Int, List<SnmpV3Codec.Tlv>, SnmpV3Codec.Tlv> {
            val top = SnmpV3Codec.readTlv(b, 0)
            val parts = SnmpV3Codec.children(b, top.valueStart, top.valueEnd)
            val global = SnmpV3Codec.children(b, parts[1].valueStart, parts[1].valueEnd)
            val msgId = java.math.BigInteger(b.copyOfRange(global[0].valueStart, global[0].valueEnd)).toInt()
            val secOctet = parts[2]
            val secSeq = SnmpV3Codec.readTlv(b, secOctet.valueStart)
            val usm = SnmpV3Codec.children(b, secSeq.valueStart, secSeq.valueEnd)
            return Triple(msgId, usm, parts[3])
        }

        private fun buildResponse(
            msgId: Int, username: String, authPw: String, privPw: String,
            pduTag: Int, varBinds: List<Pair<String, ByteArray>>, errorStatus: Int = 0,
            respBoots: Int = boots, respTime: Int = engineTime, plainScoped: Boolean = false
        ): ByteArray {
            val usePriv = privPw.isNotEmpty() && !plainScoped
            val flags = (0x01 or (if (usePriv) 0x02 else 0) or 0x04).toByte()
            val global = seq(tlvInt(msgId.toLong()) + tlvInt(4096) + octet(byteArrayOf(flags)) + tlvInt(3))
            val vbOut = ByteArrayOutputStream()
            varBinds.forEach { (oid, v) ->
                vbOut.write(seq(SnmpV3Codec.tlv(0x06, SnmpBer.encodeOid(oid)) + octet(v)))
            }
            val pdu = SnmpV3Codec.tlv(
                pduTag,
                tlvInt(msgId.toLong()) + tlvInt(errorStatus.toLong()) + tlvInt(0) + seq(vbOut.toByteArray())
            )
            val plain = seq(octet(engineId) + octet(ByteArray(0)) + pdu)
            val privSalt = if (usePriv) ByteArray(8) { it.toByte() } else ByteArray(0)
            val scoped = if (usePriv) {
                val privKey = SnmpV3Codec.localize(privPw.toCharArray(), engineId, useSha256, 16)
                val iv = ByteArray(16)
                putInt(iv, 0, respBoots); putInt(iv, 4, respTime)
                System.arraycopy(privSalt, 0, iv, 8, 8)
                val cipher = Cipher.getInstance("AES/CFB/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(privKey, "AES"), IvParameterSpec(iv))
                octet(cipher.doFinal(plain))
            } else plain
            val authLen = if (useSha256) 24 else 12
            fun sec(authParam: ByteArray) = octet(
                seq(
                    octet(engineId) + tlvInt(respBoots.toLong()) + tlvInt(respTime.toLong()) +
                        octet(username.toByteArray(Charsets.UTF_8)) + octet(authParam) + octet(privSalt)
                )
            )
            val unsigned = seq(tlvInt(3) + global + sec(ByteArray(authLen)) + scoped)
            val authKey = SnmpV3Codec.localize(authPw.toCharArray(), engineId, useSha256, if (useSha256) 32 else 20)
            val macAlg = if (useSha256) "HmacSHA256" else "HmacSHA1"
            val mac = Mac.getInstance(macAlg).apply { init(SecretKeySpec(authKey, macAlg)) }.doFinal(unsigned)
            return seq(tlvInt(3) + global + sec(mac.copyOf(authLen)) + scoped)
        }

        private fun handle(b: ByteArray): ByteArray? {
            val (msgId, usm, scoped) = headerOf(b)
            val user = String(b.copyOfRange(usm[3].valueStart, usm[3].valueEnd), Charsets.UTF_8)
            val reqEngineId = b.copyOfRange(usm[0].valueStart, usm[0].valueEnd)
            if (reqEngineId.isEmpty()) {
                // Discovery: answer with our engine params in a Report PDU (plain).
                val vbOut = seq(
                    seq(SnmpV3Codec.tlv(0x06, SnmpBer.encodeOid(".1.3.6.1.6.3.15.1.1.3.0")) + SnmpV3Codec.tlv(0x05, ByteArray(0)))
                )
                val report = SnmpV3Codec.tlv(0xA8, tlvInt(msgId.toLong()) + tlvInt(0) + tlvInt(0) + vbOut)
                val scopedOut = seq(octet(engineId) + octet(ByteArray(0)) + report)
                val global = seq(tlvInt(msgId.toLong()) + tlvInt(4096) + octet(byteArrayOf(0x04)) + tlvInt(3))
                val sec = octet(
                    seq(
                        octet(engineId) + tlvInt(boots.toLong()) + tlvInt(engineTime.toLong()) +
                            octet(ByteArray(0)) + octet(ByteArray(0)) + octet(ByteArray(0))
                    )
                )
                return seq(tlvInt(3) + global + sec + scopedOut)
            }
            authRequests.incrementAndGet()
            // Verify request MAC with our credentials.
            val authParam = usm[4]
            val receivedMac = b.copyOfRange(authParam.valueStart, authParam.valueEnd)
            val zeroed = b.copyOf()
            for (i in authParam.valueStart until authParam.valueEnd) zeroed[i] = 0
            val authLen = if (useSha256) 24 else 12
            val key = SnmpV3Codec.localize(authPass.toCharArray(), engineId, useSha256, if (useSha256) 32 else 20)
            val macAlg = if (useSha256) "HmacSHA256" else "HmacSHA1"
            val computed = Mac.getInstance(macAlg).apply { init(SecretKeySpec(key, macAlg)) }.doFinal(zeroed)
            val macOk = MessageDigest.isEqual(computed.copyOf(authLen), receivedMac)
            if (!macOk) {
                // Wrong password: signed Report with our (correct) key over a report PDU.
                return buildResponse(msgId, user, authPass, "", 0xA8, listOf(".1.3.6.1.6.3.15.1.1.4.0" to ByteArray(0)))
            }
            // Decrypt scoped if encrypted; PDU offsets live in `pduBuf`.
            val pduBuf: ByteArray
            val pdu: SnmpV3Codec.Tlv
            if (scoped.tag == 0x04) {
                val privSalt = b.copyOfRange(usm[5].valueStart, usm[5].valueEnd)
                val reqTime = java.math.BigInteger(b.copyOfRange(usm[2].valueStart, usm[2].valueEnd)).toInt()
                val reqBoots = java.math.BigInteger(b.copyOfRange(usm[1].valueStart, usm[1].valueEnd)).toInt()
                val privKey = SnmpV3Codec.localize(privPass.toCharArray(), engineId, useSha256, 16)
                val iv = ByteArray(16)
                putInt(iv, 0, reqBoots); putInt(iv, 4, reqTime)
                System.arraycopy(privSalt, 0, iv, 8, 8)
                val cipher = Cipher.getInstance("AES/CFB/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(privKey, "AES"), IvParameterSpec(iv))
                pduBuf = cipher.doFinal(b.copyOfRange(scoped.valueStart, scoped.valueEnd))
                val top = SnmpV3Codec.readTlv(pduBuf, 0)
                pdu = SnmpV3Codec.children(pduBuf, top.valueStart, top.valueEnd)[2]
            } else {
                pduBuf = b
                pdu = SnmpV3Codec.children(b, scoped.valueStart, scoped.valueEnd)[2]
            }
            val pduChildren = SnmpV3Codec.children(pduBuf, pdu.valueStart, pdu.valueEnd)
            val vbList = SnmpV3Codec.children(pduBuf, pduChildren[3].valueStart, pduChildren[3].valueEnd)
            val firstVb = SnmpV3Codec.children(pduBuf, vbList[0].valueStart, vbList[0].valueEnd)
            val reqOid = SnmpBer.decodeOid(pduBuf.copyOfRange(firstVb[0].valueStart, firstVb[0].valueEnd))

            val signPass = if (mode == Mode.WRONG_KEY) "wrong-signing-pass" else authPass
            val respMsgId = if (mode == Mode.REPLAY_MSGID) msgId + 999 else msgId
            val respTime = if (mode == Mode.STALE_TIME) engineTime - 10 else engineTime
            val plainDowngrade = mode == Mode.DOWNGRADE_PLAIN
            return if (pdu.tag == 0xA0) { // GET
                val v = values[reqOid]
                if (v == null) {
                    buildResponse(respMsgId, user, signPass, privPass, 0xA2,
                        listOf(reqOid to ByteArray(0)), respTime = respTime, plainScoped = plainDowngrade)
                        .let { resp -> if (v == null) resp else resp }
                } else {
                    buildResponse(respMsgId, user, signPass, privPass, 0xA2,
                        listOf(reqOid to v.toByteArray()), respTime = respTime, plainScoped = plainDowngrade)
                }
            } else { // GETNEXT
                val next = values.keys.filter { it > reqOid }.minOrNull()
                val vbListOut: List<Pair<String, ByteArray>> =
                    if (next == null) listOf(reqOid to ByteArray(0)) else listOf(next to values[next]!!.toByteArray())
                buildResponse(respMsgId, user, signPass, privPass, 0xA2, vbListOut, respTime = respTime, plainScoped = plainDowngrade)
            }
        }
    }

    private fun policy(port: Int) = GatewayPolicy(
        gatewayId = "gw-1", companyId = "lab-co", siteId = "site-a", policyVersion = 1,
        policyExpiresAtMs = System.currentTimeMillis() + 3_600_000,
        appliedAtMs = System.currentTimeMillis(),
        devices = listOf(
            PolicyDevice("dev-v3", "127.0.0.1", port, "udp", "site-a", setOf(OperationType.SNMP_GET, OperationType.SNMP_WALK))
        ),
        allowedOps = setOf(OperationType.SNMP_GET, OperationType.SNMP_WALK),
        maxConcurrentOps = 4, opTimeoutMs = 5_000
    )

    private fun handler(
        agent: V3Agent, cred: SnmpV3Credential?, useSha256: Boolean = agent.useSha256,
        allowlists: Map<String, List<String>> = mapOf("dev-v3" to listOf(".1.3.6.1.2.1.1"))
    ): SnmpV3ReadHandler = SnmpV3ReadHandler(
        resolver = DeviceEndpointResolver { id -> policy(agent.port).devices.firstOrNull { it.deviceId == id } },
        credentialProvider = { _ -> cred?.let { SnmpV3Credential(it.username, it.authPassword.copyOf(), it.privPassword.copyOf()) } },
        oidAllowlists = allowlists,
        ioTimeoutMs = 1_500,
        useSha256 = useSha256
    )

    private fun request(params: OperationParams) = OperationRequest(
        nonce = "v3-nonce-${System.nanoTime()}", gatewayId = "gw-1", companyId = "lab-co", siteId = "site-a",
        deviceId = "dev-v3",
        operation = if (params is OperationParams.SnmpWalk) OperationType.SNMP_WALK else OperationType.SNMP_GET,
        params = params,
        issuedAtMs = System.currentTimeMillis(), expiresAtMs = System.currentTimeMillis() + 60_000
    )

    @After
    fun cleanup() {
        // agents closed via use{} in tests
    }

    // ------------------------------------------------------------------- tests

    @Test
    fun authPrivSha1GetSucceeds() {
        V3Agent("authpw1", "privpw1", useSha256 = false).use { agent ->
            val h = handler(agent, SnmpV3Credential("v3user", "authpw1".toCharArray(), "privpw1".toCharArray()))
            val result = h.execute(request(OperationParams.SnmpGet(".1.3.6.1.2.1.1.5.0")))
            assertEquals(".1.3.6.1.2.1.1.5.0", result["oid"])
            assertEquals("v3-gw", result["value"])
            assertEquals(1, agent.authRequests.get())
        }
    }

    @Test
    fun authNoPrivSha256GetSucceeds() {
        V3Agent("authpw256", "", useSha256 = true).use { agent ->
            val h = handler(agent, SnmpV3Credential("v3user", "authpw256".toCharArray()))
            val result = h.execute(request(OperationParams.SnmpGet(".1.3.6.1.2.1.1.1.0")))
            assertEquals("v3-sysdescr", result["value"])
        }
    }

    @Test
    fun walkSucceedsWithAuthPriv() {
        V3Agent("authpw1", "privpw1").use { agent ->
            val h = handler(agent, SnmpV3Credential("v3user", "authpw1".toCharArray(), "privpw1".toCharArray()))
            val result = h.execute(request(OperationParams.SnmpWalk(".1.3.6.1.2.1.1.5", 10)))
            assertEquals("2", result["count"])
            assertEquals("v3-gw", result["0.value"])
            assertEquals("v3-gw-1", result["1.value"])
        }
    }

    @Test
    fun wrongPasswordFailsAuthentication() {
        V3Agent("authpw1", "privpw1").use { agent ->
            val h = handler(agent, SnmpV3Credential("v3user", "WRONG".toCharArray(), "privpw1".toCharArray()))
            try {
                h.execute(request(OperationParams.SnmpGet(".1.3.6.1.2.1.1.5.0")))
                fail("wrong password must fail")
            } catch (e: DriverFailureException) {
                assertEquals("auth-failed", e.code)
            }
        }
    }

    @Test
    fun replayedMsgIdRejected() {
        V3Agent("authpw1", "privpw1").use { agent ->
            agent.mode = Mode.REPLAY_MSGID
            val h = handler(agent, SnmpV3Credential("v3user", "authpw1".toCharArray(), "privpw1".toCharArray()))
            try {
                h.execute(request(OperationParams.SnmpGet(".1.3.6.1.2.1.1.5.0")))
                fail("replayed msgId must be rejected")
            } catch (e: DriverFailureException) {
                assertEquals("response-id-mismatch", e.code)
            }
        }
    }

    @Test
    fun staleEngineTimeRejected() {
        V3Agent("authpw1", "privpw1").use { agent ->
            agent.mode = Mode.STALE_TIME
            val h = handler(agent, SnmpV3Credential("v3user", "authpw1".toCharArray(), "privpw1".toCharArray()))
            try {
                h.execute(request(OperationParams.SnmpGet(".1.3.6.1.2.1.1.5.0")))
                fail("stale engine time must be rejected")
            } catch (e: DriverFailureException) {
                assertEquals("stale-engine-time", e.code)
            }
        }
    }

    @Test
    fun plaintextDowngradeResponseRejectedForPrivProfile() {
        V3Agent("authpw1", "privpw1").use { agent ->
            agent.mode = Mode.DOWNGRADE_PLAIN
            val h = handler(agent, SnmpV3Credential("v3user", "authpw1".toCharArray(), "privpw1".toCharArray()))
            try {
                h.execute(request(OperationParams.SnmpGet(".1.3.6.1.2.1.1.5.0")))
                fail("plaintext response to priv profile must be rejected (no downgrade)")
            } catch (e: DriverFailureException) {
                assertEquals("security-level-mismatch", e.code)
            }
        }
    }

    @Test
    fun oidOutsideAllowlistDeniedWithoutNetwork() {
        V3Agent("authpw1", "privpw1").use { agent ->
            val h = handler(agent, SnmpV3Credential("v3user", "authpw1".toCharArray(), "privpw1".toCharArray()))
            try {
                h.execute(request(OperationParams.SnmpGet(".1.3.6.1.4.1.99999.1")))
                fail("non-allowlisted OID must be denied")
            } catch (e: DriverFailureException) {
                assertEquals("oid-not-allowed", e.code)
            }
            assertEquals("zero packets on authorization failure", 0, agent.packets.get())

            val noAllow = handler(
                agent, SnmpV3Credential("v3user", "authpw1".toCharArray(), "privpw1".toCharArray()),
                allowlists = emptyMap()
            )
            try {
                noAllow.execute(request(OperationParams.SnmpGet(".1.3.6.1.2.1.1.5.0")))
                fail("missing allowlist must fail closed")
            } catch (e: DriverFailureException) {
                assertEquals("oid-not-allowed", e.code)
            }
            assertEquals(0, agent.packets.get())
        }
    }

    @Test
    fun missingCredentialFailsClosedWithoutNetwork() {
        V3Agent("authpw1", "privpw1").use { agent ->
            val h = handler(agent, cred = null)
            try {
                h.execute(request(OperationParams.SnmpGet(".1.3.6.1.2.1.1.5.0")))
                fail("missing credential must fail closed")
            } catch (e: DriverFailureException) {
                assertEquals("unconfigured", e.code)
            }
            assertEquals(0, agent.packets.get())
        }
    }

    @Test
    fun deadlineBoundsDiscoveryAgainstSilentAgent() {
        V3Agent("authpw1", "privpw1").use { agent ->
            // Agent mode NORMAL still answers; use a dead port instead via resolver override.
            val deadPort = DatagramSocket(0).use { it.localPort }
            val h = SnmpV3ReadHandler(
                resolver = DeviceEndpointResolver { id ->
                    PolicyDevice(id, "127.0.0.1", deadPort, "udp", "site-a", setOf(OperationType.SNMP_GET))
                },
                credentialProvider = { _ -> SnmpV3Credential("v3user", "authpw1".toCharArray(), "privpw1".toCharArray()) },
                oidAllowlists = mapOf("dev-v3" to listOf(".1.3.6.1.2.1.1")),
                ioTimeoutMs = 5_000
            )
            val started = System.currentTimeMillis()
            try {
                h.execute(request(OperationParams.SnmpGet(".1.3.6.1.2.1.1.5.0")), started + 500)
                fail("silent agent must time out at the propagated deadline")
            } catch (e: DriverFailureException) {
                assertEquals("timeout", e.code)
            }
            val elapsed = System.currentTimeMillis() - started
            assertTrue("elapsed ${elapsed}ms must be bounded by the 500ms deadline", elapsed < 2_500)
        }
    }

    @Test
    fun vaultSnmpV3ProviderParsesScopedSecret() {
        val vault = GatewayCredentialVault.createEmpty()
        vault.put(
            CredentialScope("lab-co", "site-a", "dev-v3", "snmpv3"),
            "v3user", "authpw1:privpw1".toCharArray()
        )
        vault.put(
            CredentialScope("lab-co", "site-a", "dev-v3np", "snmpv3"),
            "npuser", "onlyauth".toCharArray()
        )
        val pol = policy(0).copy(
            devices = listOf(
                PolicyDevice("dev-v3", "127.0.0.1", 161, "udp", "site-a", setOf(OperationType.SNMP_GET)),
                PolicyDevice("dev-v3np", "127.0.0.1", 161, "udp", "site-a", setOf(OperationType.SNMP_GET))
            )
        )
        val providers = VaultCredentialProviders(vault) { pol }
        val provider = providers.snmpV3CredentialProvider()
        val c1 = provider("dev-v3")
        assertNotNull(c1)
        assertEquals("v3user", c1!!.username)
        assertEquals("authpw1", String(c1.authPassword))
        assertEquals("privpw1", String(c1.privPassword))
        c1.wipe()
        val c2 = provider("dev-v3np")
        assertNotNull(c2)
        assertEquals("onlyauth", String(c2!!.authPassword))
        assertEquals("", String(c2.privPassword))
        // No fallback: unknown device / wrong protocol scope resolve to null.
        assertNull(provider("dev-unknown"))
        assertNull(providers.secretProvider("snmp")("dev-v3")) // v2c scope has no entry
    }

    @Test
    fun oidAllowlistParserAndMatcher() {
        val parsed = parseSnmpV3OidAllowlists("dev-a=.1.3.6.1.2.1.1|.1.3.6.1.4.1.14988 ; dev-b=1.3.6.1.2.1.2")
        assertEquals(listOf(".1.3.6.1.2.1.1", ".1.3.6.1.4.1.14988"), parsed["dev-a"])
        assertEquals(listOf("1.3.6.1.2.1.2"), parsed["dev-b"])
        assertTrue(snmpOidAllowed(".1.3.6.1.2.1.1.5.0", parsed["dev-a"]!!))
        assertTrue(snmpOidAllowed("1.3.6.1.2.1.1", parsed["dev-a"]!!))
        assertTrue(!snmpOidAllowed(".1.3.6.1.2.1.10.0", parsed["dev-a"]!!))
        assertTrue(!snmpOidAllowed(".1.3.6.1.2.1.1x", parsed["dev-a"]!!))
    }
}
