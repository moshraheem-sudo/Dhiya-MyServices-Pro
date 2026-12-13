package com.example.core.security

import com.example.noc.adapters.ManagementAccessGuard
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
 *    `snmp_walk`, `cpe_telemetry_read`, `ont_optical_read`). Unknown,
 *    blank, or mutating-sounding operations are denied client-side before
 *    any frame is sent (the broker re-checks independently).
 *  - HTTP device probes: GET/HEAD only. POST/PUT/PATCH/DELETE toward a
 *    production device are denied.
 *  - SSH device commands: delegated to [ReadOnlyCommandPolicy] (print/get/
 *    monitor/show reads only) so there is exactly one command policy.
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
        "cpe_telemetry_read",
        "ont_optical_read"
    )

    private val routerOsPaths = setOf(
        "/rest/system/resource", "/rest/system/identity", "/rest/interface",
        "/rest/ppp/active", "/rest/interface/wireless/registration-table",
        "/rest/interface/wifi/registration-table"
    )

    fun allowsRouterOsGet(host: String, scheme: String, port: Int, path: String, readOnly: Boolean): Boolean {
        if (!readOnly || path !in routerOsPaths || port !in 1..65535) return false
        if (scheme != "https" && scheme != "http") return false
        val target = host.trim()
        if (!target.matches(Regex("[A-Za-z0-9.-]+"))) return false
        if (scheme == "http" && target.first().isDigit()) {
            val parts = target.split('.')
            if (parts.size != 4 || parts.any { it.toIntOrNull() !in 0..255 || it.toInt().toString() != it }) return false
        }
        return validateProductionDeviceTarget(target, scheme == "https").isSuccess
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
        ManagementAccessGuard.validateReadOnlyTarget(host, useHttpsOrTunnel)
}
