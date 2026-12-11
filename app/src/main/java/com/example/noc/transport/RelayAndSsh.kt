package com.example.noc.transport

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * Independent relay contracts (Phase 7A). Clean-room JSON+base64 frame shape for
 * OUR operator broker only. No MyServices hosts/profiles/tokens/paths.
 */
class HttpRelayDeviceTransport(
    private val baseUrl: String? = null,
    private val tokenProvider: () -> String? = { null },
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()
) : DeviceTransport {
    override val kind: TransportKind = TransportKind.RELAY_HTTP
    private fun base(): String? = baseUrl?.trim()?.trimEnd('/')?.takeIf { it.isNotBlank() }
    private fun blocked(op: String) = ProbeOutcome.Failed(
        ConnectivityState.UNSUPPORTED,
        "HTTP relay '$op' not configured: set operator broker baseUrl + token. Production remote blocked.", 0
    )

    private suspend fun post(path: String, body: JSONObject): ProbeOutcome = withContext(Dispatchers.IO) {
        val b = base() ?: return@withContext blocked(path)
        val token = tokenProvider()
            ?: return@withContext ProbeOutcome.Failed(ConnectivityState.AUTH_FAILED, "Relay token missing", 0)
        val start = System.currentTimeMillis()
        try {
            val req = Request.Builder().url(b + path)
                .header("Authorization", "Bearer $token")
                .post(body.toString().toRequestBody("application/json".toMediaType())).build()
            client.newCall(req).execute().use { resp ->
                when {
                    resp.code == 401 || resp.code == 403 -> ProbeOutcome.Failed(
                        ConnectivityState.AUTH_FAILED, "relay HTTP " + resp.code, System.currentTimeMillis() - start)
                    resp.isSuccessful -> ProbeOutcome.TcpConnected(System.currentTimeMillis() - start)
                    else -> ProbeOutcome.Failed(
                        ConnectivityState.UNREACHABLE, "relay HTTP " + resp.code, System.currentTimeMillis() - start)
                }
            }
        } catch (e: Exception) {
            ProbeOutcome.Failed(ConnectivityState.TIMEOUT, e.localizedMessage ?: "relay failure", System.currentTimeMillis() - start)
        }
    }

    private fun b64(data: ByteArray): String = Base64.getEncoder().encodeToString(data)

    override suspend fun tcpConnect(host: String, port: Int, timeoutMs: Int): ProbeOutcome {
        if (base() == null) return blocked("open")
        return post("/pipe/open", JSONObject().put("op", "open").put("host", host).put("port", port))
    }
    override suspend fun udpExchange(host: String, port: Int, payload: ByteArray, timeoutMs: Int): ProbeOutcome {
        if (base() == null) return blocked("udp")
        return post("/pipe/udp", JSONObject().put("op", "udp").put("host", host).put("port", port).put("data", b64(payload)))
    }
    override suspend fun httpGet(
        host: String, port: Int, path: String, useHttps: Boolean,
        headers: Map<String, String>, timeoutMs: Int
    ): ProbeOutcome {
        if (base() == null) return blocked("http")
        return post("/pipe/http", JSONObject().put("op", "http").put("host", host).put("port", port).put("path", path).put("https", useHttps))
    }
}

/** WS mux prepared as interface posture; delegates to HTTP fallback until operator broker exists. */
class WsRelayDeviceTransport(
    private val httpFallback: HttpRelayDeviceTransport = HttpRelayDeviceTransport()
) : DeviceTransport {
    override val kind: TransportKind = TransportKind.RELAY_WS
    override suspend fun tcpConnect(host: String, port: Int, timeoutMs: Int): ProbeOutcome {
        val r = httpFallback.tcpConnect(host, port, timeoutMs)
        return if (r.state == ConnectivityState.UNSUPPORTED) ProbeOutcome.Failed(
            ConnectivityState.UNSUPPORTED,
            "WS relay mux not configured; HTTP fallback also unconfigured. Production remote blocked.", r.latencyMs
        ) else r
    }
    override suspend fun udpExchange(host: String, port: Int, payload: ByteArray, timeoutMs: Int): ProbeOutcome =
        httpFallback.udpExchange(host, port, payload, timeoutMs)
    override suspend fun httpGet(
        host: String, port: Int, path: String, useHttps: Boolean,
        headers: Map<String, String>, timeoutMs: Int
    ): ProbeOutcome = httpFallback.httpGet(host, port, path, useHttps, headers, timeoutMs)
}

object ReadOnlyCommandPolicy {
    private val denied = listOf(
        "reboot", "shutdown", "remove", "delete", "reset", "disable", "enable",
        "disconnect", "kick", "upgrade", "import", "format", "password",
        "user add", "system reboot", "set ", "add "
    )
    private val allowedHints = listOf(
        "print", "monitor", "registration-table", "mca-status", "show ",
        "/system resource", "/interface print"
    )
    fun isAllowed(command: String): Boolean {
        val c = command.trim().lowercase()
        if (c.isEmpty()) return false
        if (denied.any { c.contains(it) }) return false
        val hasGet = c.startsWith("get ") || c.contains(" get ")
        return hasGet || allowedHints.any { c.contains(it) }
    }
    fun denialReason(command: String): String =
        "SSH command blocked by read-only policy: '" + command + "'. Only print/get/monitor/show reads are authorized."
}

interface ReadOnlySshExecutor {
    suspend fun executeReadOnly(host: String, port: Int, username: String, command: String): ProbeOutcome
}

/** No SSH library bundled: honest UNSUPPORTED, sends nothing. Inject operator SSH provider over transport. */
class UnavailableSshExecutor : ReadOnlySshExecutor {
    override suspend fun executeReadOnly(host: String, port: Int, username: String, command: String): ProbeOutcome {
        if (!ReadOnlyCommandPolicy.isAllowed(command)) {
            return ProbeOutcome.Failed(ConnectivityState.UNSUPPORTED, ReadOnlyCommandPolicy.denialReason(command), 0)
        }
        return ProbeOutcome.Failed(
            ConnectivityState.UNSUPPORTED,
            "SSH client not bundled/configured; supply operator SSH provider over DeviceTransport. No command was sent.", 0
        )
    }
}
