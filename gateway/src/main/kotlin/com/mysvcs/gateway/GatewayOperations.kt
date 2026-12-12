package com.mysvcs.gateway

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Phase 7C.2-C: typed read-only operation contract + edge authorization.
 *
 * The contract is closed by construction: [OperationType] contains ONLY
 * read operations (there is no write/set/delete operation to authorize),
 * SSH takes a named reading key (never an arbitrary command string), and
 * RouterOS takes a read path. [OperationDispatcher] authorizes against the
 * broker-pushed versioned policy (company/site/device/operation scope,
 * policy expiry + staleness, request identity/expiry, replay protection,
 * resource limits) BEFORE any handler runs — a denial never touches the
 * network or a device handler. Handlers are lab fixtures in this phase;
 * real protocol handlers arrive in a later phase behind this same gate.
 */
enum class OperationType(val wire: String) {
    ROUTEROS_READ("routeros_read"),
    ROUTEROS_REST_READ("routeros_rest_read"),
    SNMP_GET("snmp_get"),
    SNMP_WALK("snmp_walk"),
    SSH_READ("ssh_read"),
    CPE_TELEMETRY_READ("cpe_telemetry_read"),
    ONT_OPTICAL_READ("ont_optical_read");

    companion object {
        val ALL: Set<OperationType> = values().toSet()
        fun fromWire(w: String?): OperationType? = values().firstOrNull { it.wire.equals(w?.trim(), ignoreCase = true) }
    }
}

/** Who originated the request. Only application-originated requests may dispatch;
 *  the gateway itself never originates operations (role separation). */
enum class RequestOrigin(val wire: String) {
    APP("app"), BROKER("broker"), GATEWAY("gateway");
    companion object {
        fun fromWire(w: String?): RequestOrigin? = values().firstOrNull { it.wire.equals(w?.trim(), ignoreCase = true) }
    }
}

/** Typed, validated operation parameters — one shape per operation type. */
sealed class OperationParams {
    /** Returns a denial detail, or null when valid. */
    abstract fun validate(): String?

    data class RouterOsRead(val path: String, val query: String? = null) : OperationParams() {
        override fun validate(): String? = when {
            path.isBlank() || path.length > 256 -> "routeros path length"
            !path.startsWith("/") || path.startsWith("//") -> "routeros path must be absolute"
            path.contains("..") -> "routeros path traversal"
            path.any { it.code <= 0x20 || it.code == 0x7F } -> "routeros path controls"
            query != null && (query.length > 256 || query.any { it == '\n' || it == '\r' || it.code == 0x7F }) -> "routeros query"
            else -> null
        }
    }

    /**
     * RouterOS REST read (7C.2-D.4-C.2). Distinct operation from the binary
     * API: selecting it never falls back to binary (or vice versa). [path]
     * must be a /rest/... collection path; the per-device endpoint allowlist
     * in the handler is the authorization authority — this validation is the
     * coarse shape check. Encoded traversal (%xx), fragments and backslashes
     * are unrepresentable so allowlist matching cannot be bypassed by encoding.
     */
    data class RouterOsRestRead(val path: String, val query: String? = null) : OperationParams() {
        override fun validate(): String? = when {
            path.isBlank() || path.length > 256 -> "routeros-rest path length"
            !path.startsWith("/rest/") || path == "/rest/" -> "routeros-rest path must be a /rest/ collection"
            path.contains("..") || path.contains("//") || path.contains('\\') -> "routeros-rest path traversal"
            path.contains('%') || path.contains('?') || path.contains('#') -> "routeros-rest path encoding"
            path.any { it.code <= 0x20 || it.code == 0x7F } -> "routeros-rest path controls"
            query != null && (query.length > 256 || query.any { it == '\n' || it == '\r' || it == '#' || it.code == 0x7F }) -> "routeros-rest query"
            else -> null
        }
    }

    data class SnmpGet(val oid: String) : OperationParams() {
        override fun validate(): String? = validateOid(oid)
    }

    data class SnmpWalk(val rootOid: String, val maxEntries: Int = 100) : OperationParams() {
        override fun validate(): String? =
            validateOid(rootOid) ?: if (maxEntries !in 1..1000) "snmp walk maxEntries range" else null
    }

    /** Named reading only (e.g. "system-resources"); arbitrary commands are unrepresentable. */
    data class SshRead(val readingKey: String) : OperationParams() {
        override fun validate(): String? =
            if (!READING_KEY.matches(readingKey)) "ssh reading key" else null
    }

    data class CpeTelemetry(val section: String = "all") : OperationParams() {
        override fun validate(): String? =
            if (!READING_KEY.matches(section)) "cpe section" else null
    }

    object OntOptical : OperationParams() {
        override fun validate(): String? = null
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

    /** Expected params class for an operation type (contract pairing). */
    fun matchesType(type: OperationType): Boolean = when (type) {
        OperationType.ROUTEROS_READ -> this is RouterOsRead
        OperationType.ROUTEROS_REST_READ -> this is RouterOsRestRead
        OperationType.SNMP_GET -> this is SnmpGet
        OperationType.SNMP_WALK -> this is SnmpWalk
        OperationType.SSH_READ -> this is SshRead
        OperationType.CPE_TELEMETRY_READ -> this is CpeTelemetry
        OperationType.ONT_OPTICAL_READ -> this is OntOptical
    }
}

data class OperationRequest(
    val requestId: String = UUID.randomUUID().toString(),
    /** Replay-protection nonce: single-use, recorded when a request is accepted for dispatch. */
    val nonce: String = UUID.randomUUID().toString(),
    val gatewayId: String,
    val companyId: String,
    val siteId: String,
    val deviceId: String,
    val operation: OperationType,
    val params: OperationParams,
    val issuedAtMs: Long,
    val expiresAtMs: Long,
    val origin: RequestOrigin = RequestOrigin.APP,
    val protocolVersion: Int = 1
) {
    /** Request lifetime cap enforced by the dispatcher (5 minutes). */
    companion object { const val MAX_REQUEST_TTL_MS = 300_000L }
}

enum class DenyReason {
    NO_POLICY, POLICY_EXPIRED, POLICY_STALE, LINK_NOT_USABLE,
    GATEWAY_MISMATCH, COMPANY_MISMATCH, SITE_MISMATCH,
    DEVICE_NOT_AUTHORIZED, OPERATION_NOT_ALLOWED, ORIGIN_NOT_ALLOWED,
    REQUEST_EXPIRED, CLOCK_SKEW, REPLAYED_REQUEST, INVALID_PARAMS, RESOURCE_LIMIT
}

sealed class OperationResult {
    abstract val requestId: String
    abstract val resultWire: String

    data class Success(
        override val requestId: String,
        val operation: OperationType,
        val reading: Map<String, String>,
        val durationMs: Long
    ) : OperationResult() { override val resultWire = "ok" }

    data class Denied(
        override val requestId: String,
        val reason: DenyReason,
        val detail: String = ""
    ) : OperationResult() { override val resultWire = "denied:${reason.name.lowercase()}" }

    /** Authorization passed, but no handler is registered for this operation yet. */
    data class HandlerUnavailable(
        override val requestId: String,
        val operation: OperationType
    ) : OperationResult() { override val resultWire = "handler-unavailable" }

    data class Failed(
        override val requestId: String,
        val detail: String
    ) : OperationResult() { override val resultWire = "failed" }

    data class TimedOut(
        override val requestId: String,
        val operation: OperationType,
        val timeoutMs: Long
    ) : OperationResult() { override val resultWire = "timeout" }

    fun toFrameJson(): String = when (this) {
        is Success -> GatewayJson.obj(
            "op" to "operation-result", "requestId" to requestId,
            "result" to resultWire, "operation" to operation.wire,
            "durationMs" to durationMs,
            "reading" to reading.entries.joinToString(",") { (k, v) -> "\"${GatewayJson.escape(k)}\":\"${GatewayJson.escape(v)}\"" }.let { "{$it}" }
        )
        is Denied -> GatewayJson.obj(
            "op" to "operation-result", "requestId" to requestId,
            "result" to resultWire, "reason" to reason.name.lowercase()
        )
        is HandlerUnavailable -> GatewayJson.obj(
            "op" to "operation-result", "requestId" to requestId,
            "result" to resultWire, "operation" to operation.wire
        )
        is Failed -> GatewayJson.obj(
            // detail is the dispatcher's fixed-vocabulary code (e.g. "cancelled",
            // driver failure codes, exception class names) — never payloads.
            "op" to "operation-result", "requestId" to requestId, "result" to resultWire, "detail" to detail
        )
        is TimedOut -> GatewayJson.obj(
            "op" to "operation-result", "requestId" to requestId,
            "result" to resultWire, "operation" to operation.wire
        )
    }
}

/** A device entry inside an authorized gateway policy. */
data class PolicyDevice(
    val deviceId: String,
    val host: String,
    val port: Int,
    val proto: String,
    val siteId: String,
    val allowedOps: Set<OperationType>
)

/** Versioned broker-pushed authorization policy (from a config snapshot). */
data class GatewayPolicy(
    val gatewayId: String,
    val companyId: String,
    val siteId: String,
    val policyVersion: Long,
    val policyExpiresAtMs: Long,
    val appliedAtMs: Long,
    val devices: List<PolicyDevice>,
    val allowedOps: Set<OperationType>,
    val maxConcurrentOps: Int,
    val opTimeoutMs: Long
) {
    fun device(deviceId: String): PolicyDevice? = devices.firstOrNull { it.deviceId == deviceId }
}

/** Resolve broker config-snapshot fields into an enforceable policy.
 *  Empty broker fields inherit: deviceId=host:port, device site=gateway site,
 *  empty ops=all read-only types, missing policy expiry=token expiry. */
fun GatewayConfigSnapshot.toPolicy(): GatewayPolicy {
    val allOps = OperationType.ALL
    fun opsOf(wire: Set<String>): Set<OperationType> =
        wire.mapNotNull { OperationType.fromWire(it) }.toSet().ifEmpty { allOps }
    return GatewayPolicy(
        gatewayId = gatewayId,
        companyId = companyId,
        siteId = siteId,
        policyVersion = configVersion,
        policyExpiresAtMs = if (policyExpiresAtMs > 0L) policyExpiresAtMs else expiresAtMs,
        appliedAtMs = appliedAtMs,
        devices = devices.map { d ->
            PolicyDevice(
                deviceId = d.deviceId.ifBlank { "${d.host}:${d.port}" },
                host = d.host, port = d.port, proto = d.proto,
                siteId = d.siteId.ifBlank { siteId },
                allowedOps = opsOf(d.ops)
            )
        },
        allowedOps = opsOf(allowedOps),
        maxConcurrentOps = maxConcurrentOps.coerceIn(1, 16),
        opTimeoutMs = opTimeoutMs.coerceAtLeast(1L)
    )
}

/** Lab/future protocol handler. Returns reading fields; must be read-only. */
fun interface OperationHandler {
    fun execute(request: OperationRequest): Map<String, String>

    /** Deadline-propagated execution (7C.2-D.4-A): [deadlineMs] is the dispatcher's
     *  overall operation deadline (policy timeout, capped by request expiry).
     *  Handlers must bound all socket/transport waits by it and abort promptly
     *  on thread interruption. Default delegates to the deadline-free form. */
    fun execute(request: OperationRequest, deadlineMs: Long): Map<String, String> = execute(request)
}

/** Driver failure with a sanitized, fixed-vocabulary code (never carries
 *  credentials, device payloads or exception messages). The dispatcher
 *  surfaces [code] as the FAILED detail; any other exception type is
 *  reported by class name only. */
class DriverFailureException(val code: String) : Exception(code)

/**
 * Edge authorization + dispatch gate. Authorization runs first and denies
 * before any handler (network access) is touched. The handler runs on a
 * daemon executor bounded by the policy timeout and concurrency limit.
 */
class OperationDispatcher(
    private val policyProvider: () -> GatewayPolicy?,
    private val linkUsableProvider: () -> Boolean = { true },
    private val handlers: Map<OperationType, OperationHandler> = emptyMap(),
    /** Policy snapshot older than this (by appliedAt) is POLICY_STALE even if unexpired. */
    private val maxPolicyAgeMs: Long = 30L * 60_000L,
    private val maxClockSkewMs: Long = 60_000L,
    private val maxReplayEntries: Int = 10_000,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val seenNonces = ConcurrentHashMap<String, Long>() // nonce -> request expiry
    private val activeFutures = ConcurrentHashMap<Future<*>, Pair<String, OperationType>>()
    /** 7C.2-E.1-A: requestId -> in-flight future, for broker/app cancellation. */
    private val requestFutures = ConcurrentHashMap<String, Future<*>>()

    /** Cancels one in-flight operation by requestId (broker operation-cancel). */
    fun cancelRequest(requestId: String): Boolean =
        requestFutures[requestId]?.cancel(true) ?: false

    /** Cancels every in-flight operation (revocation / policy invalidation / link loss).
     *  Interrupts handler threads; deadline-sliced drivers unwind and close sockets. */
    fun cancelActive() {
        activeFutures.keys.forEach { it.cancel(true) }
    }

    /** 7C.2-D.4-B.2: cancels only in-flight operations matching [predicate]
     *  (e.g. device/operation removed from the pushed policy mid-flight). */
    fun cancelActiveWhere(predicate: (deviceId: String, operation: OperationType) -> Boolean) {
        activeFutures.entries.forEach { (future, deviceAndOp) ->
            if (predicate(deviceAndOp.first, deviceAndOp.second)) future.cancel(true)
        }
    }

    fun activeCount(): Int = activeFutures.size
    private val replayLock = Any()
    private val semaphore = Semaphore(16, true) // hard ceiling; policy limit clamps below
    private val inFlight = java.util.concurrent.atomic.AtomicInteger(0)
    private val executor = Executors.newCachedThreadPool { r ->
        Thread(r, "gateway-op").apply { isDaemon = true }
    }

    fun dispatch(request: OperationRequest): OperationResult {
        val now = clock()
        val policy = policyProvider()
            ?: return denied(request, DenyReason.NO_POLICY)
        if (policy.policyExpiresAtMs > 0L && now >= policy.policyExpiresAtMs)
            return denied(request, DenyReason.POLICY_EXPIRED, "v=${policy.policyVersion}")
        if (now - policy.appliedAtMs > maxPolicyAgeMs)
            return denied(request, DenyReason.POLICY_STALE, "v=${policy.policyVersion}")
        if (!linkUsableProvider()) return denied(request, DenyReason.LINK_NOT_USABLE)
        if (request.protocolVersion != 1) return denied(request, DenyReason.INVALID_PARAMS, "protocolVersion")
        if (request.origin != RequestOrigin.APP) return denied(request, DenyReason.ORIGIN_NOT_ALLOWED, request.origin.wire)
        if (request.gatewayId != policy.gatewayId) return denied(request, DenyReason.GATEWAY_MISMATCH)
        if (request.companyId != policy.companyId) return denied(request, DenyReason.COMPANY_MISMATCH)
        if (request.siteId != policy.siteId) return denied(request, DenyReason.SITE_MISMATCH, "request-site")
        // Request identity / validity window (before any replay bookkeeping).
        if (request.requestId.isBlank() || request.requestId.length > 128 ||
            request.nonce.isBlank() || request.nonce.length > 256)
            return denied(request, DenyReason.INVALID_PARAMS, "identity")
        if (request.issuedAtMs <= 0L || request.expiresAtMs <= request.issuedAtMs ||
            request.expiresAtMs - request.issuedAtMs > OperationRequest.MAX_REQUEST_TTL_MS)
            return denied(request, DenyReason.INVALID_PARAMS, "validity-window")
        if (request.issuedAtMs > now + maxClockSkewMs) return denied(request, DenyReason.CLOCK_SKEW)
        if (now > request.expiresAtMs) return denied(request, DenyReason.REQUEST_EXPIRED)
        // Device + operation scope.
        val device = policy.device(request.deviceId)
            ?: return denied(request, DenyReason.DEVICE_NOT_AUTHORIZED, request.deviceId.take(64))
        if (device.siteId != policy.siteId) return denied(request, DenyReason.SITE_MISMATCH, "device-site")
        if (request.operation !in policy.allowedOps || request.operation !in device.allowedOps)
            return denied(request, DenyReason.OPERATION_NOT_ALLOWED, request.operation.wire)
        if (!request.params.matchesType(request.operation))
            return denied(request, DenyReason.INVALID_PARAMS, "params-type")
        request.params.validate()?.let { return denied(request, DenyReason.INVALID_PARAMS, it) }

        // Resource limit refused BEFORE the nonce is burned (a refused request may retry).
        if (inFlight.get() >= policy.maxConcurrentOps) return denied(request, DenyReason.RESOURCE_LIMIT)
        if (!semaphore.tryAcquire()) return denied(request, DenyReason.RESOURCE_LIMIT)
        inFlight.incrementAndGet()
        try {
            if (!recordNonce(request)) return denied(request, DenyReason.REPLAYED_REQUEST)
            val handler = handlers[request.operation]
                ?: return OperationResult.HandlerUnavailable(request.requestId, request.operation)
            val started = clock()
            // Overall deadline propagated into the handler (real-time based;
            // the injected auth clock may be virtual in tests).
            val realNow = System.currentTimeMillis()
            var opDeadline = realNow + policy.opTimeoutMs.coerceAtLeast(1L)
            if (request.expiresAtMs > realNow && request.expiresAtMs < opDeadline) opDeadline = request.expiresAtMs
            val future: Future<Map<String, String>> = executor.submit<Map<String, String>> { handler.execute(request, opDeadline) }
            activeFutures[future] = request.deviceId to request.operation
            requestFutures[request.requestId] = future
            return try {
                val reading = future.get(policy.opTimeoutMs.coerceAtLeast(1L), TimeUnit.MILLISECONDS)
                OperationResult.Success(request.requestId, request.operation, reading, (clock() - started).coerceAtLeast(0L))
            } catch (e: TimeoutException) {
                future.cancel(true)
                OperationResult.TimedOut(request.requestId, request.operation, policy.opTimeoutMs)
            } catch (e: Exception) {
                // future.cancel(true) from cancelActive()/timeout surfaces here.
                val detail = when {
                    e is java.util.concurrent.CancellationException -> "cancelled"
                    (e.cause as? DriverFailureException) != null -> (e.cause as DriverFailureException).code
                    else -> (e.cause ?: e).javaClass.simpleName
                }
                OperationResult.Failed(request.requestId, detail)
            } finally {
                requestFutures.remove(request.requestId, future)
                activeFutures.remove(future)
            }
        } finally {
            inFlight.decrementAndGet()
            semaphore.release()
        }
    }

    fun shutdown() {
        executor.shutdownNow()
    }

    private fun denied(request: OperationRequest, reason: DenyReason, detail: String = ""): OperationResult =
        OperationResult.Denied(request.requestId, reason, detail)

    /** Records a nonce as spent. Returns false on replay or a full replay cache. */
    private fun recordNonce(request: OperationRequest): Boolean = synchronized(replayLock) {
        val now = clock()
        seenNonces.entries.removeIf { it.value < now }
        if (seenNonces.containsKey(request.nonce)) return false
        if (seenNonces.size >= maxReplayEntries) return false
        seenNonces[request.nonce] = request.expiresAtMs
        true
    }
}

/** Parse an `operation-request` broker frame into a typed request (null on malformed). */
fun parseOperationRequestFrame(body: Map<String, Any?>): OperationRequest? {
    val operation = OperationType.fromWire(GatewayJson.str(body, "operation")) ?: return null
    val paramsObj = GatewayJson.asObject(body["params"]) ?: return null
    val params: OperationParams = when (operation) {
        OperationType.ROUTEROS_READ -> OperationParams.RouterOsRead(
            GatewayJson.str(paramsObj, "path") ?: return null,
            GatewayJson.str(paramsObj, "query")
        )
        OperationType.ROUTEROS_REST_READ -> OperationParams.RouterOsRestRead(
            GatewayJson.str(paramsObj, "path") ?: return null,
            GatewayJson.str(paramsObj, "query")
        )
        OperationType.SNMP_GET -> OperationParams.SnmpGet(GatewayJson.str(paramsObj, "oid") ?: return null)
        OperationType.SNMP_WALK -> OperationParams.SnmpWalk(
            GatewayJson.str(paramsObj, "rootOid") ?: return null,
            GatewayJson.long(paramsObj, "maxEntries", 100L).toInt()
        )
        OperationType.SSH_READ -> OperationParams.SshRead(GatewayJson.str(paramsObj, "readingKey") ?: return null)
        OperationType.CPE_TELEMETRY_READ -> OperationParams.CpeTelemetry(GatewayJson.str(paramsObj, "section") ?: "all")
        OperationType.ONT_OPTICAL_READ -> OperationParams.OntOptical
    }
    return OperationRequest(
        requestId = GatewayJson.str(body, "requestId") ?: return null,
        nonce = GatewayJson.str(body, "nonce") ?: return null,
        gatewayId = GatewayJson.str(body, "gatewayId") ?: return null,
        companyId = GatewayJson.str(body, "companyId") ?: return null,
        siteId = GatewayJson.str(body, "siteId") ?: "",
        deviceId = GatewayJson.str(body, "deviceId") ?: return null,
        operation = operation,
        params = params,
        issuedAtMs = GatewayJson.long(body, "issuedAtMs"),
        expiresAtMs = GatewayJson.long(body, "expiresAtMs"),
        origin = RequestOrigin.fromWire(GatewayJson.str(body, "origin")) ?: return null,
        protocolVersion = GatewayJson.long(body, "protocolVersion", 1L).toInt()
    )
}
