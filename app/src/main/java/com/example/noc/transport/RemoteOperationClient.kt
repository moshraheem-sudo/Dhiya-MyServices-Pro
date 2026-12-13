package com.example.noc.transport

import com.example.core.security.ProductionReadOnlyGuard

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Phase 7C.2-E.1-B: Android client for the broker's typed operation routing
 * (`POST /pipe/operation` + `/pipe/operation-cancel`, Phase 7C.2-E.1-A).
 *
 * Contract properties:
 *  - Typed requests only: [RemoteOperationParams] mirrors the gateway's
 *    closed read-only operation set. There is no field anywhere in this API
 *    that can carry a device credential — device secrets stay in the
 *    gateway vault / device drivers; the app sends deviceId + operation +
 *    params only. Nothing here ever falls back to raw relay channels
 *    (`/pipe/open|write|read|udp|http` are not used by this client).
 *  - Auth reuses the existing relay settings: the bearer token comes from
 *    the hot-swapped [ConfigurableRelayTransport] endpoint config, whose
 *    token the ViewModel decrypts from Keystore ciphertext (Phase 7C.1).
 *    The token is held in memory only and never logged or persisted here.
 *  - Correlation: every request carries a requestId; a success whose
 *    returned requestId/operation does not match is a protocol error and
 *    its reading is discarded.
 *  - Deadlines/cancellation: `timeoutMs` is validated (100ms..60s) and
 *    bounds the HTTP call; coroutine cancellation aborts the call AND
 *    best-effort sends `/pipe/operation-cancel` (in a NonCancellable scope)
 *    so the broker/gateway unwind the in-flight operation.
 *  - Company isolation: companyId (explicit per request or from the VM's
 *    active-company provider) is sent for broker verification against the
 *    enrolled record; the broker derives authority from the record, and
 *    this client never treats a client-supplied scope as trusted.
 *  - Accurate states: broker outcomes map to distinct [RemoteOperationOutcome]
 *    states (denied reason, offline vs stale gateway, handler-unavailable,
 *    timeout, auth) and feed the shared [RelayConnectionTracker] exactly
 *    like heartbeat results do. Direct-LAN transport and all subscriber
 *    interfaces are untouched — this client is additive.
 */
sealed class RemoteOperationParams(val wire: String) {
    /** Returns a client-side validation error, or null when well-formed. */
    abstract fun validate(): String?
    abstract fun toJson(): JSONObject

    data class RouterOsRead(val path: String, val query: String? = null) : RemoteOperationParams("routeros_read") {
        override fun validate(): String? = when {
            path.isBlank() || path.length > 256 -> "routeros path length"
            !path.startsWith("/") || path.startsWith("//") -> "routeros path must be absolute"
            path.contains("..") -> "routeros path traversal"
            path.any { it.code <= 0x20 || it.code == 0x7F } -> "routeros path controls"
            query != null && (query.length > 256 || query.any { it == '\n' || it == '\r' || it.code == 0x7F }) -> "routeros query"
            else -> null
        }
        override fun toJson(): JSONObject = JSONObject().put("path", path).put("query", query ?: "")
    }

    data class RouterOsRestRead(val path: String, val query: String? = null) : RemoteOperationParams("routeros_rest_read") {
        override fun validate(): String? = when {
            path.isBlank() || path.length > 256 -> "routeros-rest path length"
            !path.startsWith("/rest/") || path == "/rest/" -> "routeros-rest path must be a /rest/ collection"
            path.contains("..") || path.contains("//") || path.contains('\\') -> "routeros-rest path traversal"
            path.contains('%') || path.contains('?') || path.contains('#') -> "routeros-rest path encoding"
            path.any { it.code <= 0x20 || it.code == 0x7F } -> "routeros-rest path controls"
            query != null && (query.length > 256 || query.any { it == '\n' || it == '\r' || it == '#' || it.code == 0x7F }) -> "routeros-rest query"
            else -> null
        }
        override fun toJson(): JSONObject = JSONObject().put("path", path).put("query", query ?: "")
    }

    data class SnmpGet(val oid: String) : RemoteOperationParams("snmp_get") {
        override fun validate(): String? = validateOid(oid)
        override fun toJson(): JSONObject = JSONObject().put("oid", oid)
    }

    data class SnmpWalk(val rootOid: String, val maxEntries: Int = 100) : RemoteOperationParams("snmp_walk") {
        override fun validate(): String? =
            validateOid(rootOid) ?: if (maxEntries !in 1..1000) "snmp walk maxEntries range" else null
        override fun toJson(): JSONObject = JSONObject().put("rootOid", rootOid).put("maxEntries", maxEntries)
    }

    /** Named reading only — arbitrary command strings are unrepresentable. */
    data class SshRead(val readingKey: String) : RemoteOperationParams("ssh_read") {
        override fun validate(): String? =
            if (!READING_KEY.matches(readingKey)) "ssh reading key" else null
        override fun toJson(): JSONObject = JSONObject().put("readingKey", readingKey)
    }

    data class CpeTelemetry(val section: String = "all") : RemoteOperationParams("cpe_telemetry_read") {
        override fun validate(): String? =
            if (!READING_KEY.matches(section)) "cpe section" else null
        override fun toJson(): JSONObject = JSONObject().put("section", section)
    }

    object OntOptical : RemoteOperationParams("ont_optical_read") {
        override fun validate(): String? = null
        override fun toJson(): JSONObject = JSONObject()
    }

    companion object {
        private val OID = Regex("""^(\.\d+)+$""")
        private val READING_KEY = Regex("""^[a-z0-9][a-z0-9_-]{1,63}$""")
        private fun validateOid(oid: String): String? = when {
            oid.isBlank() || oid.length > 128 -> "oid length"
            !OID.matches(oid) -> "oid format"
            else -> null
        }
    }
}

/** One typed operation submission. Deliberately has no credential fields. */
data class RemoteOperationRequest(
    val deviceId: String,
    val params: RemoteOperationParams,
    val companyId: String? = null,
    val siteId: String? = null,
    val gatewayId: String? = null,
    val timeoutMs: Long = 10_000L,
    val requestId: String = UUID.randomUUID().toString()
)

/** Accurate, distinct outcome states for one remote operation. */
sealed class RemoteOperationOutcome {
    abstract val requestId: String?

    data class Success(
        override val requestId: String,
        val operation: String,
        val reading: Map<String, String>,
        val durationMs: Long
    ) : RemoteOperationOutcome()

    /** Broker/gateway authorization denial with the machine-readable reason. */
    data class Denied(val reason: String, override val requestId: String? = null) : RemoteOperationOutcome()

    /** Client-side or broker validation rejection (nothing was dispatched). */
    data class InvalidRequest(val error: String, override val requestId: String? = null) : RemoteOperationOutcome()

    object AuthFailed : RemoteOperationOutcome() { override val requestId: String? = null }
    data class Unconfigured(val detail: String) : RemoteOperationOutcome() { override val requestId: String? = null }
    object GatewayOffline : RemoteOperationOutcome() { override val requestId: String? = null }
    object GatewayStale : RemoteOperationOutcome() { override val requestId: String? = null }
    object HandlerUnavailable : RemoteOperationOutcome() { override val requestId: String? = null }
    data class Timeout(override val requestId: String?) : RemoteOperationOutcome()
    object DuplicateRequest : RemoteOperationOutcome() { override val requestId: String? = null }

    /** Handler/driver failure; [detail] is the fixed-vocabulary code. */
    data class Failed(val detail: String, override val requestId: String? = null) : RemoteOperationOutcome()

    data class TransportFailure(val detail: String) : RemoteOperationOutcome() { override val requestId: String? = null }
    data class ProtocolError(val detail: String, override val requestId: String? = null) : RemoteOperationOutcome()
}

class RemoteOperationClient(
    private val relayTransport: ConfigurableRelayTransport,
    private val tracker: RelayConnectionTracker? = null,
    private val companyIdProvider: () -> String? = { null }
) {
    private val REQUEST_ID = Regex("""^[A-Za-z0-9._-]{1,128}$""")

    private fun clientFor(timeoutMs: Long) = okhttp3.OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout((timeoutMs + 5_000L).coerceIn(1_000L, 70_000L), TimeUnit.MILLISECONDS)
        .callTimeout((timeoutMs + 5_000L).coerceIn(1_000L, 70_000L), TimeUnit.MILLISECONDS)
        .build()

    /** Relay config snapshot or the precise unconfigured outcome. */
    private fun configuredTransport(timeoutMs: Long): Pair<HttpRelayDeviceTransport?, RemoteOperationOutcome.Unconfigured?> {
        val cfg = relayTransport.config
        if (!cfg.enabled) return null to RemoteOperationOutcome.Unconfigured("relay disabled in settings")
        if (cfg.baseUrl.isBlank()) return null to RemoteOperationOutcome.Unconfigured("relay broker URL not configured")
        if (cfg.token.isBlank()) return null to RemoteOperationOutcome.Unconfigured("relay gateway token missing")
        return HttpRelayDeviceTransport(cfg.baseUrl, { cfg.token }, clientFor(timeoutMs)) to null
    }

    suspend fun execute(request: RemoteOperationRequest): RemoteOperationOutcome {
        val allowed = when (val params = request.params) {
            is RemoteOperationParams.RouterOsRead ->
                ProductionReadOnlyGuard.allowsBinaryRead(params.path.removeSuffix("/print") + "/print")
            is RemoteOperationParams.RouterOsRestRead -> ProductionReadOnlyGuard.allowsResource(params.path)
            else -> true // Other sealed reads have their own typed validators below.
        }
        if (!allowed) return RemoteOperationOutcome.InvalidRequest("RouterOS resource denied")
        request.params.validate()?.let { return RemoteOperationOutcome.InvalidRequest(it) }
        // Centralized Production Read-Only Guard: closed typed-op allowlist,
        // fail-closed before any frame approaches the broker/gateway.
        ProductionReadOnlyGuard.requireReadOnlyRelayOperation(request.params.wire).exceptionOrNull()?.let {
            return RemoteOperationOutcome.InvalidRequest(it.message ?: "production-readonly-guard denied operation")
        }
        if (!REQUEST_ID.matches(request.requestId)) return RemoteOperationOutcome.InvalidRequest("bad requestId")
        if (request.deviceId.isBlank() || request.deviceId.length > 128) return RemoteOperationOutcome.InvalidRequest("deviceId")
        if (request.timeoutMs !in 100L..60_000L) return RemoteOperationOutcome.InvalidRequest("bad timeoutMs")

        val (transport, unconfigured) = configuredTransport(request.timeoutMs)
        if (unconfigured != null) return unconfigured

        val body = JSONObject()
            .put("requestId", request.requestId)
            .put("deviceId", request.deviceId)
            .put("operation", request.params.wire)
            .put("params", request.params.toJson())
            .put("timeoutMs", request.timeoutMs)
        (request.companyId ?: companyIdProvider())?.takeIf { it.isNotBlank() }?.let { body.put("companyId", it) }
        request.siteId?.takeIf { it.isNotBlank() }?.let { body.put("siteId", it) }
        request.gatewayId?.takeIf { it.isNotBlank() }?.let { body.put("gatewayId", it) }

        val (probe, json) = try {
            transport!!.postJson("/pipe/operation", body)
        } catch (e: CancellationException) {
            // Abort confirmed at the broker too (best effort, NonCancellable).
            withContext(NonCancellable) { runCatching { cancel(request.requestId) } }
            throw e
        }
        if (json == null) {
            return when (probe.state) {
                ConnectivityState.AUTH_FAILED -> {
                    tracker?.onUnauthorized()
                    RemoteOperationOutcome.AuthFailed
                }
                ConnectivityState.UNSUPPORTED -> RemoteOperationOutcome.Unconfigured("relay endpoint not configured")
                ConnectivityState.TIMEOUT -> {
                    tracker?.onFailure(System.currentTimeMillis())
                    RemoteOperationOutcome.Timeout(request.requestId)
                }
                else -> {
                    tracker?.onFailure(System.currentTimeMillis())
                    RemoteOperationOutcome.TransportFailure("relay transport ${probe.state}").also { }
                }
            }
        }
        val err = json.optString("error")
        val result = json.optString("result")
        return when {
            result == "ok" && err.isBlank() -> {
                val echoedId = json.optString("requestId").ifBlank { request.requestId }
                val echoedOp = json.optString("operation").ifBlank { request.params.wire }
                if (echoedId != request.requestId || echoedOp != request.params.wire) {
                    RemoteOperationOutcome.ProtocolError("correlation-mismatch", request.requestId)
                } else {
                    tracker?.onSuccess(System.currentTimeMillis())
                    RemoteOperationOutcome.Success(
                        requestId = request.requestId,
                        operation = request.params.wire,
                        reading = readingMap(json.optJSONObject("reading")),
                        durationMs = json.optLong("durationMs", 0L)
                    )
                }
            }
            err == "denied" -> RemoteOperationOutcome.Denied(
                json.optString("reason").ifBlank { "denied" }, request.requestId
            )
            err in DENIED_REASONS -> RemoteOperationOutcome.Denied(err, request.requestId)
            err == "gateway-offline" -> RemoteOperationOutcome.GatewayOffline
            err == "gateway-stale" -> RemoteOperationOutcome.GatewayStale
            err == "handler-unavailable" -> RemoteOperationOutcome.HandlerUnavailable
            err == "timeout" -> RemoteOperationOutcome.Timeout(request.requestId)
            err == "duplicate-request" -> RemoteOperationOutcome.DuplicateRequest
            err == "operation-limit" -> RemoteOperationOutcome.Failed("operation-limit", request.requestId)
            err == "failed" -> {
                val detail = json.optString("detail").ifBlank { "failed" }.take(64)
                // Handler-level deadline expiry surfaces as failed/timeout (the
                // drivers' fixed code) rather than the dispatcher's TimedOut
                // result; both are the same accurate state for the caller.
                // (Confirmed end-to-end in 7C.2-E.2-A.)
                if (detail == "timeout") RemoteOperationOutcome.Timeout(request.requestId)
                else RemoteOperationOutcome.Failed(detail, request.requestId)
            }
            err == "protocol-error" -> RemoteOperationOutcome.ProtocolError("broker protocol-error", request.requestId)
            err == "interrupted" -> RemoteOperationOutcome.Failed("interrupted", request.requestId)
            err in INVALID_ERRORS -> RemoteOperationOutcome.InvalidRequest(err, request.requestId)
            probe.state == ConnectivityState.AUTH_FAILED -> {
                tracker?.onUnauthorized()
                RemoteOperationOutcome.AuthFailed
            }
            else -> RemoteOperationOutcome.ProtocolError(
                "unexpected broker response (${err.ifBlank { probe.state.name }})", request.requestId
            )
        }
    }

    /** Best-effort application cancel of one in-flight operation. */
    suspend fun cancel(requestId: String): Boolean {
        if (!REQUEST_ID.matches(requestId)) return false
        val (transport, unconfigured) = configuredTransport(3_000L)
        if (unconfigured != null || transport == null) return false
        val (_, json) = try {
            transport.postJson("/pipe/operation-cancel", JSONObject().put("requestId", requestId))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return false
        }
        return json?.optBoolean("cancelled", false) ?: false
    }

    private fun readingMap(obj: JSONObject?): Map<String, String> {
        if (obj == null) return emptyMap()
        val out = LinkedHashMap<String, String>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            if (out.size >= 512) break
            val key = keys.next()
            val v = obj.opt(key)
            val text = when (v) {
                is String -> v
                is Number, is Boolean -> v.toString()
                else -> continue // nested/null values are never surfaced
            }
            out[key] = text
        }
        return out
    }

    companion object {
        private val DENIED_REASONS = setOf(
            "gateway-mismatch", "company-mismatch", "site-mismatch",
            "device-not-authorized", "operation-not-allowed", "policy-expired"
        )
        private val INVALID_ERRORS = setOf(
            "bad params", "bad requestId", "bad timeoutMs", "unknown-operation",
            "operation required", "deviceId required", "bad json"
        )
    }
}
