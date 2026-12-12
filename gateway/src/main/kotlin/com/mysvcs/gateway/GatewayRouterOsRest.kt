package com.mysvcs.gateway

import java.net.Socket
import java.util.Base64
import javax.net.ssl.SSLContext

/**
 * Phase 7C.2-D.4-C.2: RouterOS REST read-only handler (HTTPS GET).
 *
 * Mirrors the Android app's MikroTik REST knowledge (Basic auth + JSON,
 * /rest/system/resource, /rest/system/identity, /rest/ppp/active,
 * /rest/interface[/wireless|wifi/registration-table]) hardened to the
 * gateway contract:
 *  - HTTPS ONLY with a verified SSLContext and HTTPS endpoint identification
 *    (hostname/IP SAN), exactly like the RouterOS binary TLS path. Plainness
 *    is not an option at this layer; loopback fixtures inject their own
 *    connector/context like the CPE drivers do.
 *  - GET only — the handler builds no other method, so write verbs
 *    (PUT/POST/DELETE) are unrepresentable here, and redirects are REFUSED
 *    (`redirect-rejected`), never followed to an unvalidated location.
 *  - explicit per-device endpoint allowlists authorized BEFORE credentials
 *    resolve and BEFORE any packet is sent (zero connections on denial);
 *    a device with no allowlist entry is entirely denied
 *  - device-scoped credentials only (vault protocol scope "routeros-rest"
 *    via the policy-checked providers, or the env RouterOS credentials);
 *    a vault miss never falls back to env credentials
 *  - no automatic protocol fallback: this handler exists only when REST is
 *    explicitly enabled; its failures never retry over the binary API
 *  - one propagated deadline bounds connect+request+read (sliced socket
 *    reads) so dispatcher cancellation on revocation/policy-shrink is prompt
 *  - results are the device's scalar fields flattened like the binary
 *    handler output (`rows`, single-row unprefixed, multi-row `idx.key`);
 *    nested values are dropped, never echoed as structure
 */
class RouterOsRestReadHandler(
    private val resolver: DeviceEndpointResolver,
    private val usernameProvider: (deviceId: String) -> String,
    private val passwordProvider: (deviceId: String) -> CharArray?,
    private val endpointAllowlists: Map<String, List<String>>,
    private val ioTimeoutMs: Long = 4_000L,
    private val connectTimeoutMs: Int = 3_500,
    private val sslContext: SSLContext? = null,
    private val httpConnector: (host: String, port: Int, useTls: Boolean, timeoutMs: Int, sslContext: SSLContext?) -> Socket =
        { h, p, u, t, ctx -> GatewayHttpSession.defaultConnect(h, p, u, t, ctx) }
) : OperationHandler {

    override fun execute(request: OperationRequest): Map<String, String> = execute(request, Long.MAX_VALUE)

    override fun execute(request: OperationRequest, deadlineMs: Long): Map<String, String> {
        val opDeadline = minOf(deadlineMs, System.currentTimeMillis() + ioTimeoutMs.coerceAtLeast(1L))
        val params = request.params as? OperationParams.RouterOsRestRead ?: throw DriverFailureException("params-mismatch")
        val device = resolver.resolve(request.deviceId) ?: throw DriverFailureException("device-unresolved")
        if (!device.proto.equals("http", ignoreCase = true)) throw DriverFailureException("device-proto-mismatch")
        // Authorization BEFORE credentials and BEFORE network.
        val prefixes = endpointAllowlists[request.deviceId]
        if (prefixes.isNullOrEmpty() || !routerOsRestPathAllowed(params.path, prefixes)) {
            throw DriverFailureException("endpoint-not-allowed")
        }
        if (Thread.currentThread().isInterrupted) throw DriverFailureException("cancelled")
        val username = usernameProvider(request.deviceId).trim()
        if (username.isBlank()) throw DriverFailureException("unconfigured")
        val passwordChars = passwordProvider(request.deviceId) ?: throw DriverFailureException("unconfigured")
        val authHeader = try {
            if (passwordChars.isEmpty()) throw DriverFailureException("unconfigured")
            "Basic " + Base64.getEncoder().encodeToString("$username:${String(passwordChars)}".toByteArray(Charsets.UTF_8))
        } finally {
            passwordChars.fill('\u0000')
        }

        val fullPath = if (params.query.isNullOrBlank()) params.path else "${params.path}?${params.query}"
        val session = GatewayHttpSession(
            host = device.host.trim(),
            port = device.port,
            useTls = true,
            deadlineMs = opDeadline,
            sslContext = sslContext,
            connectTimeoutMs = connectTimeoutMs,
            socketConnector = httpConnector
        )
        val response = session.request(
            "GET", fullPath,
            headers = mapOf("Authorization" to authHeader, "Accept" to "application/json")
        )
        return when {
            response.status in 300..399 -> throw DriverFailureException("redirect-rejected")
            response.status == 401 || response.status == 403 -> throw DriverFailureException("auth-failed")
            response.status in 200..299 -> flatten(response.body)
            else -> throw DriverFailureException("http-error")
        }
    }

    private fun flatten(body: String): Map<String, String> {
        val parsed = GatewayJson.parse(body) ?: throw DriverFailureException("bad-response")
        val rows: List<Map<String, Any?>> = when (parsed) {
            is List<*> -> parsed.map { item ->
                (item as? Map<*, *>)?.entries?.associate { (k, v) -> k.toString() to v }
                    ?: throw DriverFailureException("bad-response")
            }
            is Map<*, *> -> listOf(parsed.entries.associate { (k, v) -> k.toString() to v })
            else -> throw DriverFailureException("bad-response")
        }
        // RouterOS error payloads may ride a 2xx in odd versions: refuse structurally.
        if (rows.size == 1 && (rows[0].containsKey("error") || rows[0].containsKey("detail"))) {
            throw DriverFailureException("device-error")
        }
        val out = LinkedHashMap<String, String>()
        out["rows"] = rows.size.toString()
        rows.forEachIndexed { idx, row ->
            var added = 0
            for ((k, v) in row) {
                if (added >= 256) break // per-row field cap
                val text = when (v) {
                    is String -> v
                    is Boolean -> v.toString()
                    is Number -> if (v is Double && v == v.toLong().toDouble()) v.toLong().toString() else v.toString()
                    else -> continue // nested/null values are not echoed
                }
                out[if (rows.size == 1) k else "$idx.$k"] = text
                added++
            }
        }
        return out
    }

    companion object {
        /**
         * Segment-boundary prefix match: "/rest/system" allows
         * "/rest/system/resource" but not "/rest/systemX" or "/rest/system-evil".
         * Both path and prefixes are trailing-slash normalized; the request
         * path shape is already Coarse-validated (no encoding/traversal).
         */
        fun routerOsRestPathAllowed(path: String, prefixes: List<String>): Boolean {
            // Defence in depth: the dispatcher/params validation already rejects
            // these shapes, but the matcher itself never honors them either.
            if (path.contains("..") || path.contains("//") || path.contains('%') || path.contains('\\')) return false
            val normalized = path.trimEnd('/').ifEmpty { "/" }
            return prefixes.any { raw ->
                val prefix = raw.trim().trimEnd('/').ifEmpty { "/" }
                normalized == prefix || normalized.startsWith("$prefix/")
            }
        }
    }
}
