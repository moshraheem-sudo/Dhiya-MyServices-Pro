package com.example.noc.adapters

import com.example.core.security.ProductionReadOnlyGuard
import com.example.data.model.DeviceVendor
import com.example.noc.contracts.CompanyApiOutcome
import com.example.noc.contracts.SnmpClientContract
import com.example.noc.contracts.SnmpTargetSpec
import com.example.noc.contracts.SnmpVarBind
import com.example.noc.contracts.SnmpVersion
import com.example.noc.contracts.SpecProvenance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

data class SnmpV3AuthConfig(
    val username: String,
    val authPassword: String = "",
    val privPassword: String = "",
    val useSha256: Boolean = false,
    val useAesPriv: Boolean = false
)

data class VendorSnmpMetricProbeResult(
    val sysName: String?,
    val sysDescr: String?,
    val uptimeTicks: Long?,
    val temperatureC: Double?,
    val voltageV: Double?,
    val wirelessSignalDbm: Int?,
    val wirelessCcqPct: Int?,
    val unsupportedOids: List<String>,
    val latencyMs: Long
)

object VendorSnmpMibCatalog {
    const val OID_SYS_DESCR = "1.3.6.1.2.1.1.1.0"
    const val OID_SYS_UPTIME = "1.3.6.1.2.1.1.3.0"
    const val OID_SYS_NAME = "1.3.6.1.2.1.1.5.0"
    const val OID_IF_DESCR_PREFIX = "1.3.6.1.2.1.2.2.1.2"
    const val OID_IF_HC_IN_OCTETS_PREFIX = "1.3.6.1.2.1.31.1.1.1.6"
    const val OID_IF_HC_OUT_OCTETS_PREFIX = "1.3.6.1.2.1.31.1.1.1.10"

    // Documented MikroTik Enterprise MIB (MIKROTIK-MIB)
    const val OID_MT_VOLTAGE = "1.3.6.1.4.1.14988.1.1.3.8.0"
    const val OID_MT_TEMPERATURE = "1.3.6.1.4.1.14988.1.1.3.10.0"

    // Documented Ubiquiti airMAX / airOS MIB (UBNT-AirMAX-MIB)
    const val OID_UBNT_SIGNAL = "1.3.6.1.4.1.41112.1.4.5.1.5.1"
    const val OID_UBNT_CCQ = "1.3.6.1.4.1.41112.1.4.5.1.7.1"

    // Documented Entity-Sensor MIB temperature fallback for Cisco / Huawei / ZTE switches & OLTs
    const val OID_ENTITY_SENSOR_VALUE = "1.3.6.1.2.1.99.1.1.1.4.1"

    fun oidsForVendor(vendorName: String): List<String> {
        val v = enumValues<DeviceVendor>().firstOrNull { it.name == vendorName } ?: DeviceVendor.OTHER
        val base = mutableListOf(OID_SYS_DESCR, OID_SYS_UPTIME, OID_SYS_NAME)
        when (v) {
            DeviceVendor.MIKROTIK -> {
                base.add(OID_MT_TEMPERATURE)
                base.add(OID_MT_VOLTAGE)
            }
            DeviceVendor.UBIQUITI -> {
                base.add(OID_UBNT_SIGNAL)
                base.add(OID_UBNT_CCQ)
            }
            DeviceVendor.HUAWEI, DeviceVendor.ZTE, DeviceVendor.BDCOM, DeviceVendor.CDATA, DeviceVendor.VSOL, DeviceVendor.HSGQ, DeviceVendor.CISCO -> {
                base.add(OID_ENTITY_SENSOR_VALUE)
            }
            else -> Unit
        }
        return base
    }
}

fun interface UdpPacketExchange {
    fun exchange(host: String, port: Int, requestBytes: ByteArray, timeoutMs: Int): ByteArray
}

/**
 * Authorized Read-Only SNMP client supporting SNMPv2c and SNMPv3 (RFC 3414 USM Discovery,
 * authNoPriv SHA-1/SHA-256, and authPriv AES-128 CFB).
 * Strictly enforces ManagementAccessGuard private/WireGuard IP restrictions.
 */
class RealSnmpClient(
    private val timeoutMs: Int = 2200,
    private val maxRetries: Int = 1,
    private val udpExchange: UdpPacketExchange = UdpPacketExchange(::defaultUdpExchange)
) : SnmpClientContract {

    override val provenance: SpecProvenance = SpecProvenance.CONFIRMED_LOCAL_RUNTIME

    private val v3ConfigRegistry = java.util.concurrent.ConcurrentHashMap<String, SnmpV3AuthConfig>()

    fun registerV3Config(profileRef: String, config: SnmpV3AuthConfig) {
        if (config.authPassword.isBlank() || config.username.isBlank()) {
            v3ConfigRegistry.remove(profileRef)
            return
        }
        v3ConfigRegistry[profileRef] = config
    }

    override suspend fun getOids(
        target: SnmpTargetSpec,
        oids: List<String>
    ): CompanyApiOutcome<List<SnmpVarBind>> = withContext(Dispatchers.IO) {
        if (target.securityProfileRef.isBlank() || target.port !in 1..65535) {
            return@withContext CompanyApiOutcome.Unconfigured("SNMP read-only profile required")
        }
        val guard = ProductionReadOnlyGuard.validateProductionDeviceTarget(target.host, useHttpsOrTunnel = false)
        if (guard.isFailure) {
            return@withContext CompanyApiOutcome.Unauthorized(403, guard.exceptionOrNull()?.message ?: "Blocked host")
        }
        if (oids.isEmpty()) return@withContext CompanyApiOutcome.Success(emptyList(), 0L)

        val start = System.currentTimeMillis()
        var lastError = "SNMP timeout"
        for (attempt in 0..maxRetries) {
            try {
                val res = when (target.version) {
                    SnmpVersion.V1, SnmpVersion.V2C -> {
                        val community = target.securityProfileRef
                        val reqBytes = SnmpBerCodec.buildV2cGetRequest(community, requestId = 1001 + attempt, oids = oids)
                        val respBytes = exchangeRead(target.host.trim(), target.port, reqBytes, timeoutMs)
                        SnmpBerCodec.parseV2cResponse(respBytes)
                    }
                    SnmpVersion.V3_AUTH_PRIV -> {
                        val cfg = v3ConfigRegistry[target.securityProfileRef]
                            ?: return@withContext CompanyApiOutcome.Unconfigured("SNMPv3 profile required")
                        executeSnmpV3Get(target, cfg, oids, attempt)
                    }
                }
                return@withContext CompanyApiOutcome.Success(res, System.currentTimeMillis() - start)
            } catch (e: Exception) {
                lastError = e.localizedMessage ?: "SNMP transport error"
            }
        }
        CompanyApiOutcome.TransportFailure("SNMP ($target.host:${target.port}): $lastError")
    }

    override suspend fun walkSubtree(
        target: SnmpTargetSpec,
        rootOid: String
    ): CompanyApiOutcome<List<SnmpVarBind>> = withContext(Dispatchers.IO) {
        if (target.securityProfileRef.isBlank() || target.port !in 1..65535) {
            return@withContext CompanyApiOutcome.Unconfigured("SNMP read-only profile required")
        }
        val guard = ProductionReadOnlyGuard.validateProductionDeviceTarget(target.host, useHttpsOrTunnel = false)
        if (guard.isFailure) {
            return@withContext CompanyApiOutcome.Unauthorized(403, guard.exceptionOrNull()?.message ?: "Blocked host")
        }
        val start = System.currentTimeMillis()
        val community = target.securityProfileRef
        val collected = mutableListOf<SnmpVarBind>()
        var currentOid = rootOid
        try {
            repeat(32) { idx ->
                val vbs = when (target.version) {
                    SnmpVersion.V1, SnmpVersion.V2C -> {
                        val req = SnmpBerCodec.buildV2cGetNextRequest(community, 2000 + idx, listOf(currentOid))
                        val resp = exchangeRead(target.host.trim(), target.port, req, timeoutMs)
                        SnmpBerCodec.parseV2cResponse(resp)
                    }
                    SnmpVersion.V3_AUTH_PRIV -> {
                        val cfg = v3ConfigRegistry[target.securityProfileRef]
                            ?: return@withContext CompanyApiOutcome.Unconfigured("SNMPv3 profile required")
                        executeSnmpV3Get(target, cfg, listOf(currentOid), idx, useGetNext = true)
                    }
                }
                val first = vbs.firstOrNull() ?: return@repeat
                if (!first.oid.startsWith("$rootOid.") || first.rawValue.startsWith("UNSUPPORTED:") || first.oid == currentOid) {
                    return@withContext CompanyApiOutcome.Success(collected, System.currentTimeMillis() - start)
                }
                collected.add(first)
                currentOid = first.oid
            }
            CompanyApiOutcome.Success(collected, System.currentTimeMillis() - start)
        } catch (e: Exception) {
            if (collected.isNotEmpty()) {
                CompanyApiOutcome.Success(collected, System.currentTimeMillis() - start)
            } else {
                CompanyApiOutcome.TransportFailure("SNMP Walk error: ${e.localizedMessage ?: "Timeout"}")
            }
        }
    }

    suspend fun probeVendorMetrics(
        target: SnmpTargetSpec,
        vendorName: String
    ): CompanyApiOutcome<VendorSnmpMetricProbeResult> {
        val oids = VendorSnmpMibCatalog.oidsForVendor(vendorName)
        return when (val out = getOids(target, oids)) {
            is CompanyApiOutcome.Success -> {
                val map = out.data.associateBy { it.oid }
                val unsupported = out.data.filter { it.rawValue.startsWith("UNSUPPORTED:") }.map { it.oid }
                fun validVal(oid: String): String? = map[oid]?.rawValue?.takeIf { !it.startsWith("UNSUPPORTED:") && it.isNotBlank() }

                val rawTemp = validVal(VendorSnmpMibCatalog.OID_MT_TEMPERATURE)?.toDoubleOrNull()?.let { if (it > 150) it / 10.0 else it }
                    ?: validVal(VendorSnmpMibCatalog.OID_ENTITY_SENSOR_VALUE)?.toDoubleOrNull()
                val rawVolt = validVal(VendorSnmpMibCatalog.OID_MT_VOLTAGE)?.toDoubleOrNull()?.let { if (it > 60) it / 10.0 else it }
                CompanyApiOutcome.Success(
                    VendorSnmpMetricProbeResult(
                        sysName = validVal(VendorSnmpMibCatalog.OID_SYS_NAME),
                        sysDescr = validVal(VendorSnmpMibCatalog.OID_SYS_DESCR),
                        uptimeTicks = validVal(VendorSnmpMibCatalog.OID_SYS_UPTIME)?.toLongOrNull(),
                        temperatureC = rawTemp,
                        voltageV = rawVolt,
                        wirelessSignalDbm = validVal(VendorSnmpMibCatalog.OID_UBNT_SIGNAL)?.toIntOrNull(),
                        wirelessCcqPct = validVal(VendorSnmpMibCatalog.OID_UBNT_CCQ)?.toIntOrNull(),
                        unsupportedOids = unsupported,
                        latencyMs = out.latencyMs
                    ),
                    out.latencyMs
                )
            }
            is CompanyApiOutcome.Unauthorized -> out
            is CompanyApiOutcome.Unconfigured -> out
            is CompanyApiOutcome.TransportFailure -> out
        }
    }

    private fun executeSnmpV3Get(
        target: SnmpTargetSpec,
        cfg: SnmpV3AuthConfig,
        oids: List<String>,
        attempt: Int,
        useGetNext: Boolean = false
    ): List<SnmpVarBind> {
        val msgId = 5000 + attempt
        // 1. USM Engine Discovery (empty engineID, empty username, flags = 0x04 reportable)
        val discoveryPacket = SnmpBerCodec.buildV3DiscoveryRequest(msgId)
        val discoveryResp = exchangeRead(target.host.trim(), target.port, discoveryPacket, timeoutMs)
        val usmParams = SnmpBerCodec.parseV3UsmParams(discoveryResp)

        // 2. Build authenticated/encrypted GetRequest/GetNextRequest per RFC 3414
        val reqPacket = if (useGetNext) {
            SnmpBerCodec.buildV3GetNextRequest(
                msgId = msgId + 100,
                engineId = usmParams.engineId,
                engineBoots = usmParams.engineBoots,
                engineTime = usmParams.engineTime,
                cfg = cfg,
                oids = oids
            )
        } else {
            SnmpBerCodec.buildV3GetRequest(
                msgId = msgId + 100,
                engineId = usmParams.engineId,
                engineBoots = usmParams.engineBoots,
                engineTime = usmParams.engineTime,
                cfg = cfg,
                oids = oids
            )
        }
        val respBytes = exchangeRead(target.host.trim(), target.port, reqPacket, timeoutMs)
        return SnmpBerCodec.parseV3Response(respBytes, cfg, usmParams.engineId)
    }

    // Only codec-built GET, GETNEXT and discovery packets enter this scope.
    // The transport can switch threads. Bind the original array by identity and
    // send a snapshot so a caller cannot substitute another payload or target.
    private fun exchangeRead(host: String, port: Int, packet: ByteArray, timeout: Int): ByteArray {
        pending[packet] = Datagram(host, port, packet.copyOf())
        return try {
            udpExchange.exchange(host, port, packet, timeout)
        } finally {
            pending.remove(packet)
        }
    }

    companion object {
        private class Datagram(val host: String, val port: Int, val bytes: ByteArray)
        private val pending = java.util.concurrent.ConcurrentHashMap<ByteArray, Datagram>()

        internal fun authorizedPacket(host: String, port: Int, packet: ByteArray): ByteArray? {
            val read = pending[packet] ?: return null
            if (read.host != host || read.port != port || !read.bytes.contentEquals(packet)) return null
            return read.bytes.copyOf()
        }

        private fun defaultUdpExchange(host: String, port: Int, requestBytes: ByteArray, timeoutMs: Int): ByteArray {
            DatagramSocket().use { sock ->
                sock.soTimeout = timeoutMs
                val addr = InetAddress.getByName(host)
                sock.send(DatagramPacket(requestBytes, requestBytes.size, addr, port))
                val rxBuf = ByteArray(8192)
                val rxPkt = DatagramPacket(rxBuf, rxBuf.size)
                sock.receive(rxPkt)
                return rxPkt.data.copyOf(rxPkt.length)
            }
        }
    }
}

data class UsmEngineParams(
    val engineId: ByteArray,
    val engineBoots: Int,
    val engineTime: Int
)

/**
 * Clean ASN.1 BER SNMPv2c / SNMPv3 encoder and decoder supporting RFC 3414 HMAC-SHA1/SHA256 & AES-128 CFB.
 */
object SnmpBerCodec {

    private const val TAG_INT: Byte = 0x02
    private const val TAG_OCTET: Byte = 0x04
    private const val TAG_NULL: Byte = 0x05
    private const val TAG_OID: Byte = 0x06
    private const val TAG_SEQ: Byte = 0x30
    private const val TAG_IPADDR: Byte = 0x40
    private const val TAG_COUNTER32: Byte = 0x41
    private const val TAG_GAUGE32: Byte = 0x42
    private const val TAG_TIMETICKS: Byte = 0x43
    private const val TAG_COUNTER64: Byte = 0x46
    private const val TAG_PDU_GET: Byte = 0xA0.toByte()
    private const val TAG_PDU_GETNEXT: Byte = 0xA1.toByte()
    private const val TAG_PDU_RESPONSE: Byte = 0xA2.toByte()
    private const val TAG_PDU_REPORT: Byte = 0xA8.toByte()

    fun buildV2cGetRequest(community: String, requestId: Int, oids: List<String>): ByteArray =
        buildV2cPdu(community, requestId, TAG_PDU_GET, oids)

    fun buildV2cGetNextRequest(community: String, requestId: Int, oids: List<String>): ByteArray =
        buildV2cPdu(community, requestId, TAG_PDU_GETNEXT, oids)

    private fun buildV2cPdu(community: String, requestId: Int, pduTag: Byte, oids: List<String>): ByteArray {
        val varBinds = oids.map { oid -> tlv(TAG_SEQ, encodeOid(oid) + tlv(TAG_NULL, ByteArray(0))) }
        require(ProductionReadOnlyGuard.allowsSnmpPdu(pduTag)) { "SNMP operation denied" }
        val pduBody = encodeInt(requestId) + encodeInt(0) + encodeInt(0) + tlv(TAG_SEQ, concat(varBinds))
        return tlv(TAG_SEQ, encodeInt(1) + tlv(TAG_OCTET, community.toByteArray()) + tlv(pduTag, pduBody))
    }

    fun buildV3DiscoveryRequest(msgId: Int): ByteArray {
        val globalData = tlv(TAG_SEQ, encodeInt(msgId) + encodeInt(4096) + tlv(TAG_OCTET, byteArrayOf(0x04)) + encodeInt(3))
        val secParams = tlv(
            TAG_OCTET,
            tlv(TAG_SEQ, tlv(TAG_OCTET, ByteArray(0)) + encodeInt(0) + encodeInt(0) + tlv(TAG_OCTET, ByteArray(0)) + tlv(TAG_OCTET, ByteArray(0)) + tlv(TAG_OCTET, ByteArray(0)))
        )
        val scopedPdu = tlv(TAG_SEQ, tlv(TAG_OCTET, ByteArray(0)) + tlv(TAG_OCTET, ByteArray(0)) + tlv(TAG_PDU_GET, encodeInt(msgId) + encodeInt(0) + encodeInt(0) + tlv(TAG_SEQ, ByteArray(0))))
        return tlv(TAG_SEQ, encodeInt(3) + globalData + secParams + scopedPdu)
    }

    fun buildV3GetNextRequest(
        msgId: Int,
        engineId: ByteArray,
        engineBoots: Int,
        engineTime: Int,
        cfg: SnmpV3AuthConfig,
        oids: List<String>
    ): ByteArray = buildV3PduRequest(msgId, engineId, engineBoots, engineTime, cfg, oids, TAG_PDU_GETNEXT)

    fun buildV3GetRequest(
        msgId: Int,
        engineId: ByteArray,
        engineBoots: Int,
        engineTime: Int,
        cfg: SnmpV3AuthConfig,
        oids: List<String>
    ): ByteArray = buildV3PduRequest(msgId, engineId, engineBoots, engineTime, cfg, oids, TAG_PDU_GET)

    private fun buildV3PduRequest(
        msgId: Int,
        engineId: ByteArray,
        engineBoots: Int,
        engineTime: Int,
        cfg: SnmpV3AuthConfig,
        oids: List<String>,
        pduTag: Byte
    ): ByteArray {
        val useAuth = cfg.authPassword.isNotEmpty()
        val usePriv = useAuth && cfg.privPassword.isNotEmpty() && cfg.useAesPriv
        val flags = (if (useAuth) 0x01 else 0x00) or (if (usePriv) 0x02 else 0x00) or 0x04

        val globalData = tlv(
            TAG_SEQ,
            encodeInt(msgId) + encodeInt(4096) + tlv(TAG_OCTET, byteArrayOf(flags.toByte())) + encodeInt(3)
        )
        val varBinds = oids.map { oid -> tlv(TAG_SEQ, encodeOid(oid) + tlv(TAG_NULL, ByteArray(0))) }
        require(ProductionReadOnlyGuard.allowsSnmpPdu(pduTag)) { "SNMP operation denied" }
        val pduBody = encodeInt(msgId) + encodeInt(0) + encodeInt(0) + tlv(TAG_SEQ, concat(varBinds))
        val plainScopedPdu = tlv(TAG_SEQ, tlv(TAG_OCTET, engineId) + tlv(TAG_OCTET, ByteArray(0)) + tlv(pduTag, pduBody))

        val saltBytes = if (usePriv) ByteBuffer.allocate(8).putLong(System.nanoTime()).array() else ByteArray(0)
        val scopedSection = if (usePriv) {
            val privKey = localizeKey(cfg.privPassword, engineId, cfg.useSha256).copyOf(16)
            val iv = ByteBuffer.allocate(16).putInt(engineBoots).putInt(engineTime).put(saltBytes).array()
            val cipher = Cipher.getInstance("AES/CFB/NoPadding").apply {
                init(Cipher.ENCRYPT_MODE, SecretKeySpec(privKey, "AES"), IvParameterSpec(iv))
            }
            tlv(TAG_OCTET, cipher.doFinal(plainScopedPdu))
        } else {
            plainScopedPdu
        }

        val authLen = if (useAuth) 12 else 0
        val placeholderAuth = ByteArray(authLen)
        val secParamsUnsigned = tlv(
            TAG_OCTET,
            tlv(
                TAG_SEQ,
                tlv(TAG_OCTET, engineId) + encodeInt(engineBoots) + encodeInt(engineTime) +
                    tlv(TAG_OCTET, cfg.username.toByteArray()) +
                    tlv(TAG_OCTET, placeholderAuth) +
                    tlv(TAG_OCTET, saltBytes)
            )
        )
        val unsignedMsg = tlv(TAG_SEQ, encodeInt(3) + globalData + secParamsUnsigned + scopedSection)
        if (!useAuth) return unsignedMsg

        val authKey = localizeKey(cfg.authPassword, engineId, cfg.useSha256)
        val macAlg = if (cfg.useSha256) "HmacSHA256" else "HmacSHA1"
        val mac = Mac.getInstance(macAlg).apply { init(SecretKeySpec(authKey, macAlg)) }.doFinal(unsignedMsg)
        val authDigest = mac.copyOf(authLen)

        val secParamsSigned = tlv(
            TAG_OCTET,
            tlv(
                TAG_SEQ,
                tlv(TAG_OCTET, engineId) + encodeInt(engineBoots) + encodeInt(engineTime) +
                    tlv(TAG_OCTET, cfg.username.toByteArray()) +
                    tlv(TAG_OCTET, authDigest) +
                    tlv(TAG_OCTET, saltBytes)
            )
        )
        return tlv(TAG_SEQ, encodeInt(3) + globalData + secParamsSigned + scopedSection)
    }

    fun parseV2cResponse(bytes: ByteArray): List<SnmpVarBind> {
        val topSeq = readTlv(bytes, 0)
        val seqChildren = readChildren(topSeq.value)
        val pduTlv = seqChildren.getOrNull(2) ?: return emptyList()
        return parsePduVarBinds(pduTlv)
    }

    fun parseV3UsmParams(bytes: ByteArray): UsmEngineParams {
        val topSeq = readTlv(bytes, 0)
        val children = readChildren(topSeq.value)
        val usmOctet = children.getOrNull(2)?.value ?: return UsmEngineParams(ByteArray(0), 0, 0)
        val usmSeq = readChildren(readTlv(usmOctet, 0).value)
        val engineId = usmSeq.getOrNull(0)?.value ?: ByteArray(0)
        val boots = usmSeq.getOrNull(1)?.value?.let { decodeInt(it).toInt() } ?: 0
        val time = usmSeq.getOrNull(2)?.value?.let { decodeInt(it).toInt() } ?: 0
        return UsmEngineParams(engineId, boots, time)
    }

    fun parseV3Response(bytes: ByteArray, cfg: SnmpV3AuthConfig, engineId: ByteArray): List<SnmpVarBind> {
        val topSeq = readTlv(bytes, 0)
        val children = readChildren(topSeq.value)
        val usmOctet = children.getOrNull(2)?.value ?: return emptyList()
        val usmSeq = readChildren(readTlv(usmOctet, 0).value)
        val boots = usmSeq.getOrNull(1)?.value?.let { decodeInt(it).toInt() } ?: 0
        val time = usmSeq.getOrNull(2)?.value?.let { decodeInt(it).toInt() } ?: 0
        val privSalt = usmSeq.getOrNull(5)?.value ?: ByteArray(0)
        val scopedNode = children.getOrNull(3) ?: return emptyList()
        val plainScopedBytes = if (scopedNode.tag == TAG_OCTET && privSalt.size == 8 && cfg.privPassword.isNotEmpty()) {
            val privKey = localizeKey(cfg.privPassword, engineId, cfg.useSha256).copyOf(16)
            val iv = ByteBuffer.allocate(16).putInt(boots).putInt(time).put(privSalt).array()
            val cipher = Cipher.getInstance("AES/CFB/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(privKey, "AES"), IvParameterSpec(iv))
            }
            cipher.doFinal(scopedNode.value)
        } else {
            if (scopedNode.tag == TAG_SEQ) scopedNode.raw else scopedNode.value
        }
        val scopedChildren = readChildren(readTlv(plainScopedBytes, 0).value)
        val pduTlv = scopedChildren.getOrNull(2) ?: return emptyList()
        return parsePduVarBinds(pduTlv)
    }

    private fun parsePduVarBinds(pduTlv: BerNode): List<SnmpVarBind> {
        if (pduTlv.tag != TAG_PDU_RESPONSE && pduTlv.tag != TAG_PDU_REPORT) return emptyList()
        val pduFields = readChildren(pduTlv.value)
        val vbListSeq = pduFields.getOrNull(3) ?: return emptyList()
        return readChildren(vbListSeq.value).mapNotNull { pairSeq ->
            val pair = readChildren(pairSeq.value)
            val oidNode = pair.getOrNull(0) ?: return@mapNotNull null
            val valNode = pair.getOrNull(1) ?: return@mapNotNull null
            val oidStr = decodeOid(oidNode.value)
            val valueStr = decodeValue(valNode)
            SnmpVarBind(oidStr, valueStr)
        }
    }

    private fun decodeValue(node: BerNode): String = when (node.tag) {
        TAG_INT, TAG_COUNTER32, TAG_GAUGE32, TAG_TIMETICKS, TAG_COUNTER64 -> decodeInt(node.value).toString()
        TAG_OCTET -> String(node.value, Charsets.UTF_8)
        TAG_OID -> decodeOid(node.value)
        TAG_IPADDR -> node.value.joinToString(".") { (it.toInt() and 0xFF).toString() }
        0x80.toByte(), 0x81.toByte(), 0x82.toByte() -> "UNSUPPORTED:MIB_EXCEPTION"
        else -> ""
    }

    private fun localizeKey(password: String, engineId: ByteArray, sha256: Boolean): ByteArray {
        val mdAlg = if (sha256) "SHA-256" else "SHA-1"
        val passBytes = password.toByteArray(Charsets.UTF_8)
        val md = MessageDigest.getInstance(mdAlg)
        var remaining = 1_048_576
        var idx = 0
        val buf = ByteArray(64)
        while (remaining > 0) {
            for (i in buf.indices) {
                buf[i] = passBytes[idx % passBytes.size]
                idx++
            }
            val take = minOf(64, remaining)
            md.update(buf, 0, take)
            remaining -= take
        }
        val ku = md.digest()
        val md2 = MessageDigest.getInstance(mdAlg)
        md2.update(ku)
        md2.update(engineId)
        md2.update(ku)
        return md2.digest()
    }

    private data class BerNode(val tag: Byte, val value: ByteArray, val raw: ByteArray, val nextOffset: Int)

    private fun readTlv(data: ByteArray, offset: Int): BerNode {
        if (offset >= data.size) throw IllegalArgumentException("Truncated ASN.1 BER at $offset")
        val tag = data[offset]
        var pos = offset + 1
        val lenByte = data[pos++].toInt() and 0xFF
        val len = if ((lenByte and 0x80) == 0) {
            lenByte
        } else {
            val count = lenByte and 0x7F
            var acc = 0
            repeat(count) {
                acc = (acc shl 8) or (data[pos++].toInt() and 0xFF)
            }
            acc
        }
        val value = data.copyOfRange(pos, (pos + len).coerceAtMost(data.size))
        val end = (pos + len).coerceAtMost(data.size)
        return BerNode(tag, value, data.copyOfRange(offset, end), end)
    }

    private fun readChildren(bytes: ByteArray): List<BerNode> {
        val list = mutableListOf<BerNode>()
        var pos = 0
        while (pos < bytes.size) {
            val node = readTlv(bytes, pos)
            list.add(node)
            pos = node.nextOffset
        }
        return list
    }

    private fun tlv(tag: Byte, value: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream()
        bos.write(tag.toInt())
        val len = value.size
        when {
            len < 0x80 -> bos.write(len)
            len <= 0xFF -> {
                bos.write(0x81)
                bos.write(len)
            }
            else -> {
                bos.write(0x82)
                bos.write((len shr 8) and 0xFF)
                bos.write(len and 0xFF)
            }
        }
        bos.write(value)
        return bos.toByteArray()
    }

    private fun encodeInt(value: Int): ByteArray {
        val raw = mutableListOf<Byte>()
        var v = value
        do {
            raw.add(0, (v and 0xFF).toByte())
            v = v shr 8
        } while ((v != 0 && value >= 0) || (v != -1 && value < 0))
        if (value >= 0 && (raw.first().toInt() and 0x80) != 0) raw.add(0, 0x00)
        return tlv(TAG_INT, raw.toByteArray())
    }

    private fun decodeInt(bytes: ByteArray): Long {
        if (bytes.isEmpty()) return 0L
        var acc = if ((bytes[0].toInt() and 0x80) != 0) -1L else 0L
        for (b in bytes) acc = (acc shl 8) or (b.toInt() and 0xFF).toLong()
        return acc
    }

    private fun encodeOid(oid: String): ByteArray {
        val parts = oid.split(".").mapNotNull { it.toLongOrNull() }
        val bos = ByteArrayOutputStream()
        if (parts.size >= 2) {
            bos.write((parts[0] * 40 + parts[1]).toInt())
            for (i in 2 until parts.size) writeBase128(bos, parts[i])
        }
        return tlv(TAG_OID, bos.toByteArray())
    }

    private fun decodeOid(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val first = bytes[0].toInt() and 0xFF
        val out = mutableListOf((first / 40).toLong(), (first % 40).toLong())
        var acc = 0L
        for (i in 1 until bytes.size) {
            val b = bytes[i].toInt() and 0xFF
            acc = (acc shl 7) or (b and 0x7F).toLong()
            if ((b and 0x80) == 0) {
                out.add(acc)
                acc = 0L
            }
        }
        return out.joinToString(".")
    }

    private fun writeBase128(bos: ByteArrayOutputStream, num: Long) {
        if (num == 0L) {
            bos.write(0)
            return
        }
        val stack = mutableListOf<Int>()
        var n = num
        while (n > 0) {
            stack.add((n and 0x7F).toInt())
            n = n shr 7
        }
        for (i in stack.size - 1 downTo 0) {
            val b = stack[i] or if (i > 0) 0x80 else 0
            bos.write(b)
        }
    }

    private fun concat(items: List<ByteArray>): ByteArray {
        val bos = ByteArrayOutputStream()
        items.forEach { bos.write(it) }
        return bos.toByteArray()
    }
}
