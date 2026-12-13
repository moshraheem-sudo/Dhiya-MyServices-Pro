package com.example.noc.adapters

import com.example.core.security.ProductionReadOnlyGuard
import com.example.data.model.DeviceVendor
import com.example.noc.model.ManagementProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class DeviceCapabilityProfile(
    val vendor: DeviceVendor,
    val firmwareFamily: String,
    val recommendedProtocol: ManagementProtocol,
    val supportsRestReadOnly: Boolean,
    val supportsSnmpV3: Boolean,
    val supportsPppoeSessions: Boolean,
    val supportsOpticalDom: Boolean,
    val supportsWirelessCcq: Boolean,
    val supportsUpsTelemetry: Boolean,
    val readOnlyEnforced: Boolean = true,
    val notesAr: String,
    val notesEn: String
)

object FirmwareCapabilityDetector {

    fun detect(vendorName: String, firmwareVersion: String): DeviceCapabilityProfile {
        val vendor = enumValues<DeviceVendor>().firstOrNull { it.name == vendorName } ?: DeviceVendor.OTHER
        val fw = firmwareVersion.trim().lowercase()
        return when (vendor) {
            DeviceVendor.MIKROTIK -> {
                val isV7 = fw.startsWith("7.") || fw.contains("ros7") || fw.contains("v7")
                DeviceCapabilityProfile(
                    vendor = vendor,
                    firmwareFamily = if (isV7) "RouterOS v7.x (REST API)" else "RouterOS v6.x (API-SSL/SNMPv3)",
                    recommendedProtocol = if (isV7) ManagementProtocol.ROUTEROS_REST else ManagementProtocol.ROUTEROS_API_TLS,
                    supportsRestReadOnly = isV7,
                    supportsSnmpV3 = true,
                    supportsPppoeSessions = true,
                    supportsOpticalDom = true,
                    supportsWirelessCcq = fw.contains("wave") || fw.contains("wireless") || true,
                    supportsUpsTelemetry = false,
                    notesAr = if (isV7) "قراءة REST الآمنة عبر /rest/system/resource و /rest/ppp/active (يتطلب WireGuard/LAN)"
                    else "استخدام API-SSL المنفذ 8729 أو SNMPv3 للقراءة فقط دون تعديل الإعدادات",
                    notesEn = if (isV7) "Read-only REST via /rest/system/resource & /rest/ppp/active over WireGuard/LAN"
                    else "Read-only via API-SSL 8729 or SNMPv3"
                )
            }
            DeviceVendor.UBIQUITI, DeviceVendor.MIMOSA -> DeviceCapabilityProfile(
                vendor = vendor,
                firmwareFamily = if (vendor == DeviceVendor.UBIQUITI) "airOS / UISP" else "Mimosa PTP/PTMP",
                recommendedProtocol = ManagementProtocol.SNMPV3,
                supportsRestReadOnly = false,
                supportsSnmpV3 = true,
                supportsPppoeSessions = false,
                supportsOpticalDom = false,
                supportsWirelessCcq = true,
                supportsUpsTelemetry = false,
                notesAr = "مراقبة الإشارة، الضوضاء، CCQ، وحالة المنفذ عبر SNMPv3 / Site Agent",
                notesEn = "Signal, noise floor, CCQ & link stats via SNMPv3 / Site Agent"
            )
            DeviceVendor.HUAWEI, DeviceVendor.ZTE -> DeviceCapabilityProfile(
                vendor = vendor,
                firmwareFamily = if (vendor == DeviceVendor.HUAWEI) "Huawei MA5600/MA5800 GPON" else "ZTE ZXA10 C300/C320/C600",
                recommendedProtocol = ManagementProtocol.SNMPV3,
                supportsRestReadOnly = false,
                supportsSnmpV3 = true,
                supportsPppoeSessions = false,
                supportsOpticalDom = true,
                supportsWirelessCcq = false,
                supportsUpsTelemetry = false,
                notesAr = "دعم قراءة كامل عبر SNMPv2c/v3 (منافذ PON، DOM الضوئي، المسافة، وسبب آخر فصل)",
                notesEn = "Full RO SNMPv2c/v3 support (PON matrix, optical DOM, distance & last-down cause)"
            )
            DeviceVendor.BDCOM, DeviceVendor.CDATA, DeviceVendor.VSOL -> DeviceCapabilityProfile(
                vendor = vendor,
                firmwareFamily = when (vendor) {
                    DeviceVendor.BDCOM -> "BDCOM P3310 / GP3600"
                    DeviceVendor.CDATA -> "C-Data FD11xx / FD16xx"
                    else -> "V-SOL V1600D / V1600G"
                },
                recommendedProtocol = ManagementProtocol.SNMPV2C,
                supportsRestReadOnly = false,
                supportsSnmpV3 = fw.contains("gp3600") || fw.contains("fd16") || fw.contains("v3"),
                supportsPppoeSessions = false,
                supportsOpticalDom = true,
                supportsWirelessCcq = false,
                supportsUpsTelemetry = false,
                notesAr = "قراءة جدول PON وطاقة ONU الضوئية عبر SNMPv2c (بعض طرازات EPON لا تدعم Autofind أو SNMPv3)",
                notesEn = "Read-only PON/ONU optical DOM via SNMPv2c (legacy EPON models lack autofind/SNMPv3)"
            )
            DeviceVendor.HSGQ -> DeviceCapabilityProfile(
                vendor = vendor,
                firmwareFamily = "HSGQ E04/G08 (Partial Enterprise MIB)",
                recommendedProtocol = ManagementProtocol.SNMPV2C,
                supportsRestReadOnly = false,
                supportsSnmpV3 = false,
                supportsPppoeSessions = false,
                supportsOpticalDom = true,
                supportsWirelessCcq = false,
                supportsUpsTelemetry = false,
                notesAr = "دعم قراءة جزئي عبر SNMPv2c للمنافذ وقوة الإشارة؛ اكتشاف ONT غير المهيأة غير مدعوم",
                notesEn = "Partial RO SNMPv2c for PON status and RX optical DOM; unconfigured ONT autofind unsupported"
            )
            DeviceVendor.NSC_RTV -> DeviceCapabilityProfile(
                vendor = vendor,
                firmwareFamily = "NSC RTV (Unsupported as OLT)",
                recommendedProtocol = ManagementProtocol.ICMP_TCP,
                supportsRestReadOnly = false,
                supportsSnmpV3 = false,
                supportsPppoeSessions = false,
                supportsOpticalDom = false,
                supportsWirelessCcq = false,
                supportsUpsTelemetry = false,
                notesAr = "غير مدعوم كجهاز OLT — وحدة بث/استقبال بصري بدون جدول PON/ONT قياسي",
                notesEn = "Unsupported as managed GPON/EPON OLT — RTV optical receiver without PON/ONT MIB"
            )
            DeviceVendor.CISCO -> DeviceCapabilityProfile(
                vendor = vendor,
                firmwareFamily = "IOS / IOS-XE",
                recommendedProtocol = ManagementProtocol.SNMPV3,
                supportsRestReadOnly = fw.contains("xe"),
                supportsSnmpV3 = true,
                supportsPppoeSessions = true,
                supportsOpticalDom = true,
                supportsWirelessCcq = false,
                supportsUpsTelemetry = false,
                notesAr = "مراقبة منافذ Core و BGP/OSPF عبر SNMPv3 فقط",
                notesEn = "Core port and routing counters via SNMPv3 read-only"
            )
            else -> DeviceCapabilityProfile(
                vendor = vendor,
                firmwareFamily = if (fw.contains("ups") || fw.contains("apc")) "SmartUPS / Power MIB" else "Generic CPE / Switch",
                recommendedProtocol = ManagementProtocol.SNMPV3,
                supportsRestReadOnly = false,
                supportsSnmpV3 = true,
                supportsPppoeSessions = false,
                supportsOpticalDom = false,
                supportsWirelessCcq = false,
                supportsUpsTelemetry = fw.contains("ups") || fw.contains("apc") || fw.contains("eaton"),
                notesAr = "فحص التوفر ICMP/TCP ومراقبة SNMPv3 الأساسية أو قياس طاقة UPS",
                notesEn = "ICMP/TCP availability, SNMPv3 counters, or UPS power telemetry"
            )
        }
    }

    fun allSupportedVendorProfiles(): List<DeviceCapabilityProfile> = listOf(
        detect(DeviceVendor.MIKROTIK.name, "7.15"),
        detect(DeviceVendor.MIKROTIK.name, "6.49"),
        detect(DeviceVendor.UBIQUITI.name, "airOS 8.7"),
        detect(DeviceVendor.HUAWEI.name, "MA5608T V800"),
        detect(DeviceVendor.ZTE.name, "C320 V2.1"),
        detect(DeviceVendor.BDCOM.name, "P3310D"),
        detect(DeviceVendor.CDATA.name, "FD1608S"),
        detect(DeviceVendor.VSOL.name, "V1600G1"),
        detect(DeviceVendor.HSGQ.name, "HSGQ-G08"),
        detect(DeviceVendor.NSC_RTV.name, "RTV-100"),
        detect(DeviceVendor.OTHER.name, "APC SmartUPS MIB")
    )
}

/**
 * Security guardrail preventing accidental exposure of RouterOS/SNMP management interfaces on public IPs
 * and ensuring strictly Read-Only monitoring unless explicit operator approval is granted.
 */
object ManagementAccessGuard {

    private val privateOrTunnelPrefixes = listOf(
        "10.", "192.168.", "127.", "100.64.", "100.65.", "100.66.", "100.67.",
        "172.16.", "172.17.", "172.18.", "172.19.", "172.20.", "172.21.", "172.22.", "172.23.",
        "172.24.", "172.25.", "172.26.", "172.27.", "172.28.", "172.29.", "172.30.", "172.31."
    )

    fun isPrivateOrWireGuardIp(host: String): Boolean {
        val clean = host.trim().lowercase()
        if (clean.endsWith(".local") || clean.endsWith(".internal") || clean.endsWith(".wg")) return true
        val parts = clean.split('.')
        if (parts.size != 4 || parts.any { it.toIntOrNull() !in 0..255 || it.toInt().toString() != it }) return false
        return privateOrTunnelPrefixes.any { clean.startsWith(it) } ||
            (parts.first() == "100" && parts[1].toInt() in 64..127)
    }

    fun validateReadOnlyTarget(host: String, useHttpsOrTunnel: Boolean): Result<String> {
        val clean = host.trim()
        if (clean.isBlank()) return Result.failure(IllegalArgumentException("يرجى إدخال عنوان الراوتر الداخلي أو نفق WireGuard"))
        if (!isPrivateOrWireGuardIp(clean) && !useHttpsOrTunnel) {
            return Result.failure(
                SecurityException("ممنوع فحص واجهات الإدارة على IP عام مكشوف. استخدم نفق WireGuard أو عنوان شبكة خاص (RFC1918/CGNAT).")
            )
        }
        return Result.success("عنوان إدارة مصرح به للقراءة فقط ($clean)")
    }
}

data class RouterOsReadOnlyProbeResult(
    val success: Boolean,
    val summary: String,
    val latencyMs: Long,
    val rawExcerpt: String? = null
)

/**
 * Authorized Read-Only MikroTik RouterOS v7 REST client.
 * Only executes GET requests on read-only endpoints (/rest/system/resource).
 * Never stores credentials permanently in source or executes write/POST/PATCH/DELETE calls.
 */
object MikroTikRouterOsClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(2500, TimeUnit.MILLISECONDS)
        .readTimeout(2500, TimeUnit.MILLISECONDS)
        .build()

    suspend fun probeSystemResourceReadOnly(
        host: String,
        port: Int = 443,
        useHttps: Boolean = true,
        username: String,
        password: String
    ): RouterOsReadOnlyProbeResult = withContext(Dispatchers.IO) {
        val guard = ProductionReadOnlyGuard.validateProductionDeviceTarget(host, useHttps)
        if (guard.isFailure) {
            return@withContext RouterOsReadOnlyProbeResult(
                success = false,
                summary = guard.exceptionOrNull()?.message ?: "تم حظر الوصول غير الآمن",
                latencyMs = 0L
            )
        }
        if (username.isBlank() || password.isBlank()) {
            return@withContext RouterOsReadOnlyProbeResult(
                success = false,
                summary = "أدخل اسم مستخدم وقراءة فقط (Read-Only) للاتصال بالراوتر المصرح به",
                latencyMs = 0L
            )
        }

        val scheme = if (useHttps) "https" else "http"
        val url = "$scheme://${host.trim()}:$port/rest/system/resource"
        val start = System.currentTimeMillis()
        try {
            val req = Request.Builder()
                .url(url)
                .get() // Strictly Read-Only GET
                .header("Authorization", Credentials.basic(username.trim(), password))
                .header("Accept", "application/json")
                .build()
            client.newBuilder().followRedirects(false).followSslRedirects(false).build().newCall(req).execute().use { resp ->
                val elapsed = System.currentTimeMillis() - start
                val body = resp.body?.string().orEmpty().take(300)
                if (resp.isSuccessful) {
                    RouterOsReadOnlyProbeResult(
                        success = true,
                        summary = "تمت قراءة RouterOS REST بنجاح (${elapsed}ms) — وضع القراءة فقط مفعل",
                        latencyMs = elapsed,
                        rawExcerpt = body
                    )
                } else {
                    RouterOsReadOnlyProbeResult(
                        success = false,
                        summary = "استجابة HTTP ${resp.code} من $host:$port (${elapsed}ms)",
                        latencyMs = elapsed,
                        rawExcerpt = body
                    )
                }
            }
        } catch (e: Exception) {
            val elapsed = System.currentTimeMillis() - start
            RouterOsReadOnlyProbeResult(
                success = false,
                summary = "تعذر الاتصال بـ RouterOS REST عبر $host:$port — تأكد من نفق WireGuard/LAN (${e.localizedMessage ?: "Timeout"})",
                latencyMs = elapsed
            )
        }
    }
}
