package com.example.core.security

import com.example.noc.adapters.ManagementAccessGuard
import com.example.noc.model.DeviceCredentialProfile
import com.example.noc.model.ManagementProtocol
import com.example.noc.transport.ReadOnlyCommandPolicy

/**
 * Centralized Production Read-Only Guard (recovery phase, 2026-12-13).
 *
 * Single fail-closed entry point that every production-facing read path in
 * Dhiya must pass before anything approaches a real network device, the
 * relay broker, or a production management interface:
 *
 *  - Typed relay operations: only the closed read-only operation set may be
 *    dispatched (`routeros_read`, `routeros_rest_read`, `snmp_get`,
 *    `snmp_walk`, `ssh_read`, `cpe_telemetry_read`, `ont_optical_read`). Unknown,
 *    blank, or mutating-sounding operations are denied client-side before
 *    any frame is sent (the broker re-checks independently).
 *  - HTTP probes: GET/HEAD only. CPE authentication uses separate, fixed login forms.
 *  - SSH device commands: exact commands via [ReadOnlyCommandPolicy].
 *  - Device targets: delegated to [ManagementAccessGuard] (private RFC1918/
 *    CGNAT/WireGuard or HTTPS/tunnel only; public management IPs denied).
 *
 * The guard has no allow-by-default path and no setting that disables it:
 * subscription/financial/network-configuration mutations against production
 * systems are outside every API this guard approves. Dhiya's own ERP data
 * (its own cloud/Room stores) is not production-device traffic and is not
 * gated here.
 */
object ProductionReadOnlyGuard {

    /** Closed typed read-only relay operation set (mirrors RemoteOperationParams wires). */
    val READ_ONLY_RELAY_OPERATIONS: Set<String> = setOf(
        "routeros_read",
        "routeros_rest_read",
        "snmp_get",
        "snmp_walk",
        "ssh_read",
        "cpe_telemetry_read",
        "ont_optical_read"
    )

    private val routerOsPaths = setOf(
        "/rest/system/resource", "/rest/system/identity", "/rest/interface",
        "/rest/ppp/active", "/rest/interface/wireless/registration-table",
        "/rest/interface/wifi/registration-table"
    )

    fun matchesProfile(profile: DeviceCredentialProfile, company: String, host: String,
                       protocol: ManagementProtocol, port: Int = profile.port): Boolean =
        profile.readOnlyEnforced && company.isNotBlank() && profile.companyId == company &&
            host.isNotBlank() && profile.host.trim().equals(host.trim(), ignoreCase = true) &&
            profile.protocol == protocol && port in 1..65535 && profile.port == port

    private val cpePages = setOf(
        "/asp/GetRandCount.asp", "/html/amp/opticinfo/opticinfo.asp", "/index.cgi?uri=/status.cgi",
        "/login.html", "/userRpm/StatusRpm.htm", "/start.ghtml",
        "/getpage.gch?pid=1002&nextpage=html/amp/opticinfo.asp"
    )
    private val statusPage = Regex("/goform/getStatus[?]random=[0-9]{1,5}")
    private val wifiPage = Regex("/goform/getWifi[?]random=[0-9]{1,5}&modules=wifiBasicCfg")

    /** Only vendor authentication can carry a form. Never accept generic device POSTs. */
    fun allowsCpeRequest(method: String, path: String, form: String?): Boolean {
        if (method == "GET") return form == null &&
            (path in cpePages || statusPage.matches(path) || wifiPage.matches(path))
        if (method != "POST" || form.isNullOrBlank() || form.any { it.code !in 33..126 }) return false
        val pairs = form.split('&')
        if (pairs.any { '=' !in it }) return false
        val keys = pairs.map { it.substringBefore('=') }
        return when (path) {
            "/login.cgi" -> keys == listOf("username", "password") ||
                keys == listOf("UserName", "PassWord", "onttoken", "x.X_HW_Token")
            "/login/Auth" -> keys == listOf("password")
            "/userRpm/LoginRpm.htm" -> keys == listOf("Username", "Password", "Save") && pairs.last() == "Save=Login"
            "/login.gch" -> keys == listOf("username", "password", "sessionid", "action") && pairs.last() == "action=login"
            else -> false
        }
    }

    fun allowsBroker(url: String, rawChannel: Boolean): Boolean {
        val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return false
        if (uri.host.isNullOrBlank() || uri.userInfo != null || uri.query != null || uri.fragment != null) return false
        val local = uri.host == "127.0.0.1" || uri.host.equals("localhost", true) || uri.host == "[::1]"
        if (rawChannel && !local) return false
        return uri.scheme in setOf("https", "wss") || (local && uri.scheme in setOf("http", "ws"))
    }

    fun allowsResource(path: String): Boolean = path in routerOsPaths

    fun allowsBinaryRead(path: String): Boolean =
        path.endsWith("/print") && allowsResource("/rest" + path.removeSuffix("/print"))

    fun allowsSnmpPdu(tag: Byte): Boolean = tag == 0xA0.toByte() || tag == 0xA1.toByte()

    fun allowsRouterOsGet(host: String, scheme: String, port: Int, path: String, readOnly: Boolean): Boolean {
        if (!readOnly || path !in routerOsPaths || port !in 1..65535) return false
        if (scheme != "https" && scheme != "http") return false
        return validateProductionDeviceTarget(host, scheme == "https").isSuccess
    }

    private val READ_ONLY_HTTP_METHODS: Set<String> = setOf("GET", "HEAD")

    fun isReadOnlyRelayOperation(operation: String?): Boolean =
        operation != null && operation.trim().lowercase() in READ_ONLY_RELAY_OPERATIONS

    /** Fail-closed: anything outside the closed set is denied before dispatch. */
    fun requireReadOnlyRelayOperation(operation: String?): Result<Unit> =
        if (isReadOnlyRelayOperation(operation)) {
            Result.success(Unit)
        } else {
            Result.failure(
                SecurityException(
                    "Production Read-Only Guard denied relay operation " +
                        "'${operation ?: ""}' — only closed read-only typed operations may reach a production gateway."
                )
            )
        }

    fun isReadOnlyHttpMethod(method: String?): Boolean =
        method != null && method.trim().uppercase() in READ_ONLY_HTTP_METHODS

    /** Fail-closed: only GET/HEAD device probes may reach production devices. */
    fun requireReadOnlyHttpMethod(method: String?): Result<Unit> =
        if (isReadOnlyHttpMethod(method)) {
            Result.success(Unit)
        } else {
            Result.failure(
                SecurityException(
                    "Production Read-Only Guard denied HTTP method '${method ?: ""}' toward a production device — GET/HEAD reads only."
                )
            )
        }

    /** SSH reads only, via the single [ReadOnlyCommandPolicy]. */
    fun requireReadOnlySshCommand(command: String): Result<Unit> =
        if (ReadOnlyCommandPolicy.isAllowed(command)) {
            Result.success(Unit)
        } else {
            Result.failure(SecurityException(ReadOnlyCommandPolicy.denialReason(command)))
        }

    /** Production management target must be private/tunnel or HTTPS (single [ManagementAccessGuard] rule). */
    fun validateProductionDeviceTarget(host: String, useHttpsOrTunnel: Boolean): Result<String> =
        host.trim().let { target ->
            val numeric = target.split('.')
            val literal = numeric.size == 4 && numeric.all {
                it.toIntOrNull() in 0..255 && it.toInt().toString() == it
            }
            val localName = listOf(".local", ".internal", ".wg").any { target.endsWith(it, true) }
            if (!target.matches(Regex("[A-Za-z0-9.-]+")) ||
                (!useHttpsOrTunnel && !literal && !localName && !target.equals("localhost", true))) {
                Result.failure(SecurityException("Invalid management target"))
            } else if (target.equals("localhost", true)) Result.success(target)
            else ManagementAccessGuard.validateReadOnlyTarget(target, useHttpsOrTunnel)
        }
}
