package com.example.noc.transport

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import okhttp3.Call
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

    private suspend fun post(path: String, body: JSONObject): ProbeOutcome = postJson(path, body).first

    /** Returns outcome + raw JSON body (for channel lifecycle). Cancellation cancels the OkHttp call. */
    suspend fun postJson(path: String, body: JSONObject): Pair<ProbeOutcome, JSONObject?> = withContext(Dispatchers.IO) {
        val b = base() ?: return@withContext blocked(path) to null
        val token = tokenProvider()
            ?: return@withContext ProbeOutcome.Failed(ConnectivityState.AUTH_FAILED, "Relay token missing", 0) to null
        val start = System.currentTimeMillis()
        var call: Call? = null
        try {
            val req = Request.Builder().url(b + path)
                .header("Authorization", "Bearer $token")
                .post(body.toString().toRequestBody("application/json".toMediaType())).build()
            val c = client.newCall(req); call = c
            try { currentCoroutineContext()[kotlinx.coroutines.Job]?.invokeOnCompletion { runCatching { c.cancel() } } } catch (_: Throwable) {}
            c.execute().use { resp ->
                val text = runCatching { resp.body?.string() }.getOrNull().orEmpty()
                val json = runCatching { if (text.isNotBlank()) JSONObject(text) else null }.getOrNull()
                val outcome = when {
                    resp.code == 401 || resp.code == 403 -> ProbeOutcome.Failed(
                        ConnectivityState.AUTH_FAILED, "relay HTTP " + resp.code, System.currentTimeMillis() - start)
                    resp.isSuccessful -> ProbeOutcome.TcpConnected(System.currentTimeMillis() - start)
                    else -> ProbeOutcome.Failed(
                        ConnectivityState.UNREACHABLE, "relay HTTP " + resp.code, System.currentTimeMillis() - start)
                }
                outcome to json
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Exception) {
            ProbeOutcome.Failed(ConnectivityState.TIMEOUT, e.localizedMessage ?: "relay failure", System.currentTimeMillis() - start) to null
        }
    }

    /** Channel lifecycle (Phase 7B): open returns broker channel id, close releases it. */
    suspend fun openChannel(host: String, port: Int): Pair<ProbeOutcome, String?> {
        val (outcome, json) = postJson("/pipe/open", JSONObject().put("op", "open").put("host", host).put("port", port))
        val id = json?.optString("channel")?.takeIf { it.isNotBlank() } ?: json?.optString("id")?.takeIf { it.isNotBlank() }
        return outcome to id
    }
    suspend fun closeChannel(channelId: String): ProbeOutcome =
        post("/pipe/close", JSONObject().put("op", "close").put("channel", channelId))
    suspend fun pingChannel(channelId: String): ProbeOutcome =
        post("/pipe/ping", JSONObject().put("op", "ping").put("channel", channelId))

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
    private val httpFallback: HttpRelayDeviceTransport = HttpRelayDeviceTransport(),
    /** wss:// or ws:// URL of the operator-owned relay mux. Blank = WS unavailable, HTTP fallback only. */
    private val wsUrl: String = "",
    private val tokenProvider: () -> String = { "" },
    private val client: okhttp3.OkHttpClient = okhttp3.OkHttpClient()
) : DeviceTransport {
    override val kind: TransportKind = TransportKind.RELAY_WS

    /** One request/response over a short-lived WebSocket: send JSON op, await first text reply. */
    private suspend fun wsRequest(json: String, timeoutMs: Int): String? {
        if (wsUrl.isBlank()) return null
        val token = tokenProvider()
        if (token.isBlank()) return null
        val reply = kotlinx.coroutines.CompletableDeferred<String?>()
        val request = okhttp3.Request.Builder().url(wsUrl)
            .header("Authorization", "Bearer $token").build()
        val ws = client.newWebSocket(request, object : okhttp3.WebSocketListener() {
            override fun onMessage(webSocket: okhttp3.WebSocket, text: String) {
                if (!reply.isCompleted) reply.complete(text)
            }
            override fun onFailure(webSocket: okhttp3.WebSocket, t: Throwable, response: okhttp3.Response?) {
                if (!reply.isCompleted) reply.complete(null)
            }
        })
        return try {
            ws.send(json)
            kotlinx.coroutines.withTimeoutOrNull(timeoutMs.toLong()) { reply.await() }
        } catch (e: Exception) { null } finally { ws.close(1000, null) }
    }

    override suspend fun tcpConnect(host: String, port: Int, timeoutMs: Int): ProbeOutcome {
        val start = System.currentTimeMillis()
        val reply = wsRequest("{\"op\":\"ping\",\"host\":\"$host\",\"port\":$port}", timeoutMs)
        if (reply != null && reply.contains("\"pong\"")) {
            return ProbeOutcome.TcpConnected(System.currentTimeMillis() - start)
        }
        if (reply != null) return ProbeOutcome.Failed(ConnectivityState.UNREACHABLE, "WS relay target unreachable", System.currentTimeMillis() - start)
        // WS unavailable/failed: fall back to configured HTTP relay (original-app behaviour).
        val r = httpFallback.tcpConnect(host, port, timeoutMs)
        return if (r.state == ConnectivityState.UNSUPPORTED) ProbeOutcome.Failed(
            ConnectivityState.UNSUPPORTED,
            "WS relay mux not configured; HTTP fallback also unconfigured. Production remote blocked.", r.latencyMs
        ) else r
    }
    override suspend fun udpExchange(host: String, port: Int, payload: ByteArray, timeoutMs: Int): ProbeOutcome {
        val start = System.currentTimeMillis()
        val b64 = java.util.Base64.getEncoder().encodeToString(payload)
        val reply = wsRequest("{\"op\":\"udp\",\"host\":\"$host\",\"port\":$port,\"data\":\"$b64\"}", timeoutMs)
        if (reply != null) {
            val m = Regex("\"data\"\\s*:\\s*\"([^\"]*)\"").find(reply)
            if (m != null) {
                val bytes = runCatching { java.util.Base64.getDecoder().decode(m.groupValues[1]) }.getOrNull()
                if (bytes != null) return ProbeOutcome.UdpReplied(bytes, System.currentTimeMillis() - start)
            }
            return ProbeOutcome.Failed(ConnectivityState.UNREACHABLE, "WS relay udp reply malformed", System.currentTimeMillis() - start)
        }
        return httpFallback.udpExchange(host, port, payload, timeoutMs)
    }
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
