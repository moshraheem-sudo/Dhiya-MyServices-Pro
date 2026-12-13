package com.example.noc.engine

import com.example.core.security.ProductionReadOnlyGuard
import com.example.noc.adapters.MikroTikBinaryApiChannel
import com.example.noc.adapters.RealSnmpClient
import com.example.noc.contracts.SnmpTargetSpec
import com.example.noc.contracts.SnmpVersion
import com.example.noc.config.DeviceConfigValidation
import com.example.noc.contracts.CompanyApiOutcome
import com.example.noc.adapters.SnmpV3AuthConfig
import com.example.noc.contracts.MikroTikProtocolKind
import com.example.noc.contracts.RouterOsCredentialHandle
import com.example.noc.model.ManagementProtocol
import com.example.noc.transport.ConnectivityState
import com.example.noc.transport.DeviceTransport
import com.example.noc.transport.DirectDeviceTransport
import com.example.noc.transport.TransportSockets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Phase 7B.3 — strictly isolated READ-ONLY diagnostic mode.
 * Safety contract (all enforced in code, not just UI):
 *  1. Explicit manual approval required for every run.
 *  2. Target allowlist: loopback/private IPv4 always allowed; public IPs/hostnames
 *     only when the exact host string is in the allowlist (default empty).
 *  3. Per-host rate limit (default 10 s between runs).
 *  4. Hard timeouts per step; cooperative cancellation.
 *  5. Sanitized results: secrets/usernames never echoed; details truncated.
 *  6. Read-only operations only (identity reads / SNMP GET / TCP connect).
 *     SSH diagnostic performs TCP reachability only — no auth attempt.
 */
class SafeDiagnosticRunner(
    private val transport: DeviceTransport = DirectDeviceTransport(),
    allowlistedHosts: Set<String> = emptySet(),
    private val minIntervalMs: Long = 10_000L,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    @Volatile private var allowlistedHosts: Set<String> = allowlistedHosts
    fun setAllowlist(hosts: Set<String>) { allowlistedHosts = hosts }
    data class Target(
        val host: String,
        val port: Int,
        val protocol: ManagementProtocol,
        val username: String = "",
        val secret: String = "",
        val snmpPrivProtocol: String = "NONE"
    )

    enum class StepStatus { OK, FAIL, SKIPPED, BLOCKED }

    data class Step(val name: String, val status: StepStatus, val latencyMs: Long, val detail: String)

    data class Report(
        val host: String,
        val protocol: ManagementProtocol,
        val approved: Boolean,
        val allowed: Boolean,
        val steps: List<Step>,
        val verdictEn: String,
        val verdictAr: String,
        val elapsedMs: Long,
        val atMillis: Long
    ) {
        /** Sanitized single-block rendering safe to show/log: no secrets possible by construction. */
        fun render(): String = buildString {
            appendLine("Diagnostic ${protocol.labelEn} -> $host (${if (allowed) "allowed" else "BLOCKED"}, approved=$approved)")
            steps.forEach { appendLine("  [${it.status}] ${it.name} (${it.latencyMs} ms): ${it.detail}") }
            appendLine("Verdict: $verdictEn / $verdictAr")
            append("Elapsed ${elapsedMs} ms")
        }
    }

    private val lastRunByHost = mutableMapOf<String, Long>()

    fun isAllowed(host: String): Boolean {
        val h = host.trim()
        return when (DeviceConfigValidation.classifyHost(h)) {
            DeviceConfigValidation.HostClass.LOOPBACK,
            DeviceConfigValidation.HostClass.PRIVATE_LAN -> true
            DeviceConfigValidation.HostClass.PUBLIC,
            DeviceConfigValidation.HostClass.HOSTNAME -> allowlistedHosts.contains(h)
            DeviceConfigValidation.HostClass.INVALID -> false
        }
    }

    fun sanitize(raw: String, vararg secrets: String?): String {
        var out = raw.replace('\n', ' ').replace('\r', ' ')
        secrets.forEach { s -> if (!s.isNullOrBlank()) out = out.replace(s, "***") }
        out = Regex("(?i)(password|passwd|secret|token|community)\\s*[:=]\\s*\\S+").replace(out, "$1=***")
        return out.trim().take(200)
    }

    suspend fun run(target: Target, approved: Boolean): Report {
        val started = clock()
        val host = target.host.trim()
        fun finish(allowed: Boolean, steps: List<Step>, en: String, ar: String): Report {
            lastRunByHost[host.lowercase()] = started
            return Report(host, target.protocol, approved, allowed, steps, en, ar, (clock() - started).coerceAtLeast(0), started)
        }
        if (!approved) {
            return finish(false, listOf(Step("approval", StepStatus.BLOCKED, 0, "Manual approval not granted; nothing was sent.")),
                "Not approved — no traffic sent.", "غير معتمد — لم يُرسل أي اتصال.")
        }
        if (target.port !in 1..65535 || ProductionReadOnlyGuard.validateProductionDeviceTarget(host, true).isFailure ||
            !isAllowed(host)) {
            return finish(false, listOf(Step("allowlist", StepStatus.BLOCKED, 0,
                "Host is not loopback/private and not in the explicit allowlist.")),
                "Blocked by allowlist.", "محظور بقائمة السماح.")
        }
        val last = lastRunByHost[host.lowercase()]
        if (last != null && started - last < minIntervalMs) {
            return finish(false, listOf(Step("rate-limit", StepStatus.BLOCKED, 0,
                "Rate limited: wait at least ${minIntervalMs} ms between runs to this host.")),
                "Rate limited.", "تم الحد من المعدل.")
        }
        val steps = mutableListOf<Step>()
        val secrets = arrayOf(target.secret, target.username)
        try {
            // Step 1: TCP reachability through the selected transport (gate).
            val t0 = clock()
            val gate = withTimeoutOrNull(3000) { transport.tcpConnect(host, target.port, 2000) }
            currentCoroutineContext().ensureActive()
            if (gate == null) {
                steps += Step("tcp-connect", StepStatus.FAIL, clock() - t0, "Timed out (diagnostic budget).")
                return finish(true, steps, "Target did not answer within timeout (not proof of outage).",
                    "الهدف لم يرد خلال المهلة (ليس دليل انقطاع).")
            }
            if (gate.state != ConnectivityState.MEASURED) {
                steps += Step("tcp-connect", StepStatus.FAIL, clock() - t0, sanitize(gate.toString(), *secrets))
                return finish(true, steps, "TCP connect failed via ${transport.kind}: ${gate.state}.",
                    "فشل اتصال TCP عبر ${transport.kind}.")
            }
            steps += Step("tcp-connect", StepStatus.OK, clock() - t0, "Connected via ${transport.kind}.")

            // Step 2: protocol read (identity only).
            val p0 = clock()
            when (target.protocol) {
                ManagementProtocol.ROUTEROS_API_PLAIN, ManagementProtocol.ROUTEROS_API_TLS -> {
                    val kind = if (target.protocol == ManagementProtocol.ROUTEROS_API_TLS) MikroTikProtocolKind.BINARY_API_TLS_8729 else MikroTikProtocolKind.BINARY_API_8728
                    val channel = MikroTikBinaryApiChannel(kind, socketConnector = TransportSockets.tcpConnector(transport))
                    val handle = RouterOsCredentialHandle(host, target.port, kind, target.username, true)
                    val out = withTimeoutOrNull(6000) { channel.readSystemIdentity(handle, target.secret) }
                    when (out) {
                        is CompanyApiOutcome.Success -> steps += Step("routeros-identity", StepStatus.OK, clock() - p0,
                            sanitize("${out.data.identityName} ${out.data.routerOsVersion} ${out.data.boardName}", *secrets))
                        null -> steps += Step("routeros-identity", StepStatus.FAIL, clock() - p0, "Timed out.")
                        else -> steps += Step("routeros-identity", StepStatus.FAIL, clock() - p0, sanitize(out.toString(), *secrets))
                    }
                }
                ManagementProtocol.ROUTEROS_REST -> {
                    val out = withTimeoutOrNull(6000) {
                        transport.httpExchange(host, target.port, "/rest/system/identity",
                            useHttps = target.port != 80, headers = mapOf("Accept" to "application/json"),
                            basicAuth = if (target.username.isNotBlank()) "${target.username}:${target.secret}" else null)
                    }
                    when {
                        out == null -> steps += Step("rest-identity", StepStatus.SKIPPED, clock() - p0,
                            "Selected transport cannot carry HTTP body (fail closed, nothing sent directly).")
                        out.statusCode in 200..299 -> steps += Step("rest-identity", StepStatus.OK, clock() - p0,
                            sanitize(out.body.take(120), *secrets))
                        else -> steps += Step("rest-identity", StepStatus.FAIL, clock() - p0, "HTTP ${out.statusCode}")
                    }
                }
                ManagementProtocol.SNMPV2C, ManagementProtocol.SNMPV3 -> {
                    val client = RealSnmpClient(udpExchange = TransportSockets.udpExchange(transport))
                    val version = if (target.protocol == ManagementProtocol.SNMPV3) SnmpVersion.V3_AUTH_PRIV else SnmpVersion.V2C
                    val secRef = target.username
                    if (version == SnmpVersion.V3_AUTH_PRIV) {
                        client.registerV3Config(secRef, SnmpV3AuthConfig(
                            username = secRef, authPassword = target.secret,
                            privPassword = if (target.snmpPrivProtocol == "AES") target.secret else "",
                            useSha256 = target.snmpPrivProtocol == "AES", useAesPriv = target.snmpPrivProtocol == "AES"))
                    }
                    val spec = SnmpTargetSpec(host, target.port, version, secRef)
                    val out = withTimeoutOrNull(7000) { client.probeVendorMetrics(spec, "generic") }
                    when (out) {
                        is CompanyApiOutcome.Success -> steps += Step("snmp-sysdescr", StepStatus.OK, clock() - p0,
                            sanitize(out.data.sysDescr ?: out.data.sysName ?: "responded", *secrets))
                        null -> steps += Step("snmp-sysdescr", StepStatus.FAIL, clock() - p0, "Timed out.")
                        else -> steps += Step("snmp-sysdescr", StepStatus.FAIL, clock() - p0, sanitize(out.toString(), *secrets))
                    }
                }
                ManagementProtocol.SSH -> {
                    steps += Step("ssh-auth", StepStatus.SKIPPED, clock() - p0,
                        "TCP reachable; no SSH authentication attempted in diagnostic mode (pin + approval-gated probe runs via monitoring only).")
                }
                else -> {
                    steps += Step("protocol-read", StepStatus.SKIPPED, clock() - p0, "No read operation for ${target.protocol.labelEn}.")
                }
            }
            currentCoroutineContext().ensureActive()
        } catch (e: CancellationException) {
            steps += Step("cancelled", StepStatus.BLOCKED, 0, "Diagnostic cancelled by user.")
            return finish(true, steps, "Cancelled.", "أُلغي.")
        }
        val ok = steps.any { it.status == StepStatus.OK && it.name != "tcp-connect" } || steps.size == 2 && steps[1].status == StepStatus.SKIPPED
        return finish(true, steps,
            if (ok) "Read-only diagnostic completed." else "TCP reachable but protocol read failed — check community/credentials/port (not an outage verdict).",
            if (ok) "اكتمل التشخيص للقراءة فقط." else "TCP متاح لكن قراءة البروتوكول فشلت — تحقق من المجتمع/البيانات/المنفذ.")
    }

    /** Blocking convenience for UI callers already on a background dispatcher. */
    fun runBlocking(target: Target, approved: Boolean): Report = runBlocking { run(target, approved) }
}
