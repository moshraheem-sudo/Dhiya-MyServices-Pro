package com.example.noc.adapters

import com.example.core.security.ProductionReadOnlyGuard
import com.example.noc.contracts.CompanyApiOutcome
import com.example.noc.contracts.MikroTikProtocolKind
import com.example.noc.contracts.MikroTikTransportChannel
import com.example.noc.contracts.RouterOsCredentialHandle
import com.example.noc.contracts.RouterOsSystemIdentity
import com.example.noc.contracts.SpecProvenance
import com.example.noc.model.DataFreshness
import com.example.noc.model.PppoeSession
import com.example.noc.model.PppoeSessionStatus
import com.example.noc.model.TelemetrySource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocketFactory

data class RouterOsInterfaceStats(
    val name: String,
    val type: String,
    val running: Boolean,
    val disabled: Boolean,
    val rxBytes: Long,
    val txBytes: Long,
    val linkDowns: Int
)

data class RouterOsWirelessStation(
    val macAddress: String,
    val interfaceName: String,
    val signalStrengthDbm: Int,
    val txCcqPct: Int,
    val rxRate: String,
    val txRate: String,
    val uptimeText: String
)

data class MikroTikTelemetryBundle(
    val protocolUsed: MikroTikProtocolKind,
    val identity: RouterOsSystemIdentity,
    val cpuCount: Int = 1,
    val totalMemoryBytes: Long = 0L,
    val architectureName: String = "",
    val interfaces: List<RouterOsInterfaceStats> = emptyList(),
    val activeSessions: List<PppoeSession> = emptyList(),
    val wirelessStations: List<RouterOsWirelessStation> = emptyList(),
    val unsupportedFeatures: List<String> = emptyList(),
    val latencyMs: Long = 0L,
    val freshness: DataFreshness = DataFreshness.MEASURED
)

/**
 * Strictly Read-Only RouterOS v7 REST client implementing MikroTikTransportChannel.
 * Only executes HTTP GET calls; rejects unencrypted public IPs via ManagementAccessGuard.
 */
class MikroTikRestTransportChannel(
    private val client: OkHttpClient = defaultHttpClient(),
    private val useHttps: Boolean = true,
    private val schemeOverride: String? = null,
    /** Phase 7B.2: when set, every REST request/response flows through this transport
     *  (selected route/relay) instead of a direct OkHttp call to the device. */
    private val transport: com.example.noc.transport.DeviceTransport? = null
) : MikroTikTransportChannel {

    override val protocolKind: MikroTikProtocolKind = MikroTikProtocolKind.REST_V7_HTTPS
    override val provenance: SpecProvenance = SpecProvenance.CONFIRMED_LOCAL_RUNTIME

    override suspend fun readSystemIdentity(
        handle: RouterOsCredentialHandle,
        secret: String
    ): CompanyApiOutcome<RouterOsSystemIdentity> = withContext(Dispatchers.IO) {
        val guard = ProductionReadOnlyGuard.validateProductionDeviceTarget(handle.host, (schemeOverride ?: if (useHttps) "https" else "http") == "https")
        if (guard.isFailure) {
            return@withContext CompanyApiOutcome.Unauthorized(403, guard.exceptionOrNull()?.message ?: "Blocked host")
        }
        val start = System.currentTimeMillis()
        when (val res = executeGet(handle, secret, "/rest/system/resource")) {
            is CompanyApiOutcome.Success -> {
                val obj = JSONObject(res.data)
                val idObj = when (val idRes = executeGet(handle, secret, "/rest/system/identity")) {
                    is CompanyApiOutcome.Success -> runCatching { JSONObject(idRes.data) }.getOrNull()
                    else -> null
                }
                CompanyApiOutcome.Success(
                    RouterOsSystemIdentity(
                        identityName = idObj?.optString("name")?.ifBlank { handle.host } ?: handle.host,
                        routerOsVersion = obj.optString("version", "7.x"),
                        boardName = obj.optString("board-name", "MikroTik"),
                        cpuLoadPct = obj.optString("cpu-load", "0").toIntOrNull() ?: 0,
                        freeMemoryBytes = obj.optString("free-memory", "0").toLongOrNull() ?: 0L,
                        uptimeText = obj.optString("uptime", "")
                    ),
                    System.currentTimeMillis() - start
                )
            }
            is CompanyApiOutcome.Unauthorized -> res
            is CompanyApiOutcome.Unconfigured -> res
            is CompanyApiOutcome.TransportFailure -> res
        }
    }

    override suspend fun fetchActivePppoeSessions(
        handle: RouterOsCredentialHandle,
        secret: String
    ): CompanyApiOutcome<List<PppoeSession>> = withContext(Dispatchers.IO) {
        val guard = ProductionReadOnlyGuard.validateProductionDeviceTarget(handle.host, (schemeOverride ?: if (useHttps) "https" else "http") == "https")
        if (guard.isFailure) {
            return@withContext CompanyApiOutcome.Unauthorized(403, guard.exceptionOrNull()?.message ?: "Blocked host")
        }
        when (val res = executeGet(handle, secret, "/rest/ppp/active")) {
            is CompanyApiOutcome.Success -> {
                val parsed = parseRestPppActive(res.data, handle.host)
                    ?: return@withContext CompanyApiOutcome.TransportFailure("Invalid RouterOS active session response")
                CompanyApiOutcome.Success(parsed, res.latencyMs)
            }
            is CompanyApiOutcome.Unauthorized -> res
            is CompanyApiOutcome.Unconfigured -> res
            is CompanyApiOutcome.TransportFailure -> res
        }
    }

    override suspend fun disconnectPppoeSession(
        handle: RouterOsCredentialHandle,
        secret: String,
        sessionId: String
    ): CompanyApiOutcome<Unit> {
        // Strictly read-only enforced in Cloud Phase 3
        return CompanyApiOutcome.Unauthorized(
            403,
            "Read-only MikroTik policy enforced: PPPoE disconnect mutation is disabled."
        )
    }

    suspend fun collectFullTelemetry(
        handle: RouterOsCredentialHandle,
        secret: String
    ): CompanyApiOutcome<MikroTikTelemetryBundle> = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val idOutcome = readSystemIdentity(handle, secret)
        if (idOutcome !is CompanyApiOutcome.Success) {
            return@withContext when (idOutcome) {
                is CompanyApiOutcome.Unauthorized -> idOutcome
                is CompanyApiOutcome.Unconfigured -> idOutcome
                is CompanyApiOutcome.TransportFailure -> idOutcome
                is CompanyApiOutcome.Success -> error("unreachable")
            }
        }
        val resRaw = (executeGet(handle, secret, "/rest/system/resource") as? CompanyApiOutcome.Success)?.data
        val resObj = resRaw?.let { runCatching { JSONObject(it) }.getOrNull() }

        val unsupported = mutableListOf<String>()
        val interfaces = when (val ifaceOut = executeGet(handle, secret, "/rest/interface")) {
            is CompanyApiOutcome.Success -> parseRestInterfaces(ifaceOut.data)
            else -> { unsupported.add("interface counters unavailable"); emptyList() }
        }
        val sessions = when (val sessOut = fetchActivePppoeSessions(handle, secret)) {
            is CompanyApiOutcome.Success -> sessOut.data
            else -> { unsupported.add("active sessions unavailable"); emptyList() }
        }

        val wireless = when (val legacyW = executeGet(handle, secret, "/rest/interface/wireless/registration-table")) {
            is CompanyApiOutcome.Success -> parseRestWireless(legacyW.data)
            else -> when (val wifiWave = executeGet(handle, secret, "/rest/interface/wifi/registration-table")) {
                is CompanyApiOutcome.Success -> parseRestWireless(wifiWave.data)
                else -> {
                    unsupported.add("wireless/wifi registration-table unavailable")
                    emptyList()
                }
            }
        }

        CompanyApiOutcome.Success(
            MikroTikTelemetryBundle(
                protocolUsed = protocolKind,
                identity = idOutcome.data,
                cpuCount = resObj?.optString("cpu-count", "1")?.toIntOrNull() ?: 1,
                totalMemoryBytes = resObj?.optString("total-memory", "0")?.toLongOrNull() ?: 0L,
                architectureName = resObj?.optString("architecture-name", "").orEmpty(),
                interfaces = interfaces,
                activeSessions = sessions,
                wirelessStations = wireless,
                unsupportedFeatures = unsupported,
                latencyMs = System.currentTimeMillis() - start,
                freshness = DataFreshness.MEASURED
            ),
            System.currentTimeMillis() - start
        )
    }

    private suspend fun executeGet(handle: RouterOsCredentialHandle, secret: String, path: String): CompanyApiOutcome<String> {
        if (handle.username.isBlank() || secret.isBlank()) {
            return CompanyApiOutcome.Unconfigured("أدخل اسم المستخدم وكلمة المرور للوصول إلى RouterOS REST")
        }
        val scheme = schemeOverride ?: if (useHttps) "https" else "http"
        if (!ProductionReadOnlyGuard.allowsRouterOsGet(handle.host, scheme, handle.port, path, handle.useReadOnlyEnforced)) {
            return CompanyApiOutcome.Unauthorized(403, "RouterOS read denied")
        }
        if (transport != null) {
            val tls = schemeOverride?.let { it == "https" } ?: useHttps
            val guard = ProductionReadOnlyGuard.validateProductionDeviceTarget(handle.host, tls)
            if (guard.isFailure) {
                return CompanyApiOutcome.Unauthorized(403, guard.exceptionOrNull()?.message ?: "Blocked host")
            }
            val startT = System.currentTimeMillis()
            return try {
                val out = transport.httpExchange(
                    host = handle.host.trim(), port = handle.port, path = path, useHttps = tls,
                    headers = mapOf("Accept" to "application/json"),
                    basicAuth = handle.username.trim() + ":" + secret
                ) ?: return CompanyApiOutcome.TransportFailure(
                    "Selected transport ${transport.kind} cannot carry HTTP response body; REST via this route unsupported (fail closed)")
                val elapsedT = System.currentTimeMillis() - startT
                when {
                    out.statusCode == 401 || out.statusCode == 403 ->
                        CompanyApiOutcome.Unauthorized(out.statusCode, "فشل المصادقة (HTTP ${out.statusCode})")
                    out.statusCode in 200..299 -> CompanyApiOutcome.Success(out.body, elapsedT)
                    else -> CompanyApiOutcome.TransportFailure("HTTP ${out.statusCode} on $path")
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                CompanyApiOutcome.TransportFailure(e.localizedMessage ?: "Connection timeout")
            }
        }
        val url = "$scheme://${handle.host.trim()}:${handle.port}$path"
        val start = System.currentTimeMillis()
        return try {
            val req = Request.Builder()
                .url(url)
                .get()
                .header("Authorization", Credentials.basic(handle.username.trim(), secret))
                .header("Accept", "application/json")
                .build()
            client.newBuilder().followRedirects(false).followSslRedirects(false).build().newCall(req).execute().use { resp ->
                val elapsed = System.currentTimeMillis() - start
                val body = resp.body?.string().orEmpty()
                when {
                    resp.code == 401 || resp.code == 403 ->
                        CompanyApiOutcome.Unauthorized(resp.code, "فشل المصادقة (HTTP ${resp.code})")
                    resp.isSuccessful -> CompanyApiOutcome.Success(body, elapsed)
                    else -> CompanyApiOutcome.TransportFailure("HTTP ${resp.code} on $path")
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            CompanyApiOutcome.TransportFailure(e.localizedMessage ?: "Connection timeout")
        }
    }

    companion object {
        private fun defaultHttpClient() = OkHttpClient.Builder()
            .connectTimeout(3000, TimeUnit.MILLISECONDS)
            .readTimeout(4000, TimeUnit.MILLISECONDS)
            .build()

        internal fun parseRestInterfaces(json: String): List<RouterOsInterfaceStats> {
            val arr = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
            return buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        RouterOsInterfaceStats(
                            name = o.optString("name", "ether$i"),
                            type = o.optString("type", "ether"),
                            running = o.optString("running", "false").equals("true", true),
                            disabled = o.optString("disabled", "false").equals("true", true),
                            rxBytes = o.optString("rx-byte").toLongOrNull() ?: -1L,
                            txBytes = o.optString("tx-byte").toLongOrNull() ?: -1L,
                            linkDowns = o.optString("link-downs", "0").toIntOrNull() ?: 0
                        )
                    )
                }
            }
        }

        internal fun parseRestPppActive(json: String, nasHost: String): List<PppoeSession>? {
            val arr = runCatching { JSONArray(json) }.getOrNull() ?: return null
            val now = System.currentTimeMillis()
            return buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: return null
                    val user = o.optString("name", "").trim()
                    if (user.isBlank()) return null
                    val uptimeSec = parseRouterOsDurationSeconds(o.optString("uptime", "0s"))
                    val sid = o.optString(".id", "ros_${user}_$i")
                    add(
                        PppoeSession(
                            sessionId = sid,
                            acctUniqueId = "ros_${nasHost}_$sid",
                            companyId = "",
                            subscriberId = "",
                            subscriberName = user,
                            username = user,
                            nasNodeId = "",
                            nasIpAddress = nasHost,
                            siteId = "",
                            sectorId = null,
                            framedIpAddress = o.optString("address", ""),
                            callingStationMac = o.optString("caller-id", ""),
                            status = PppoeSessionStatus.ACTIVE,
                            startedAtMillis = now - uptimeSec * 1000L,
                            lastInterimMillis = now,
                            uptimeSeconds = uptimeSec,
                            telemetrySource = TelemetrySource.ROUTEROS_API_RO,
                            freshness = DataFreshness.MEASURED
                        )
                    )
                }
            }
        }

        internal fun parseRestWireless(json: String): List<RouterOsWirelessStation> {
            val arr = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
            return buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val rawSig = o.optString("signal-strength", "-70")
                        .substringBefore("@").replace("dBm", "").trim().toIntOrNull() ?: -70
                    add(
                        RouterOsWirelessStation(
                            macAddress = o.optString("mac-address", ""),
                            interfaceName = o.optString("interface", "wlan1"),
                            signalStrengthDbm = rawSig,
                            txCcqPct = o.optString("tx-ccq", o.optString("ccq", "90")).toIntOrNull() ?: 90,
                            rxRate = o.optString("rx-rate", ""),
                            txRate = o.optString("tx-rate", ""),
                            uptimeText = o.optString("uptime", "")
                        )
                    )
                }
            }
        }

        fun parseRouterOsDurationSeconds(raw: String): Long {
            val regex = Regex("""(?:(\d+)w)?(?:(\d+)d)?(?:(\d+)h)?(?:(\d+)m)?(?:(\d+)s)?""")
            val match = regex.find(raw.trim().lowercase()) ?: return 0L
            val w = match.groupValues[1].toLongOrNull() ?: 0L
            val d = match.groupValues[2].toLongOrNull() ?: 0L
            val h = match.groupValues[3].toLongOrNull() ?: 0L
            val m = match.groupValues[4].toLongOrNull() ?: 0L
            val s = match.groupValues[5].toLongOrNull() ?: 0L
            return w * 604800L + d * 86400L + h * 3600L + m * 60L + s
        }
    }
}

/**
 * Standard documented MikroTik RouterOS Binary API client (ports 8728 plaintext LAN & 8729 API-SSL).
 * Supports both post-6.43 single-stage /login and legacy pre-6.43 MD5 challenge-response.
 * Strictly read-only commands (/system/identity, /system/resource, /interface/print, /ppp/active/print, registration-table).
 */
/** Default direct socket connector (legacy behaviour when no transport is configured). */
val MikroTikChannelsDefaultSocket: (String, Int, Boolean) -> Socket = { host, port, useTls ->
    require(port in 1..65535 && ProductionReadOnlyGuard.validateProductionDeviceTarget(host, useTls).isSuccess)
    val sock = if (useTls) SSLSocketFactory.getDefault().createSocket() else Socket()
    if (sock is javax.net.ssl.SSLSocket) {
        sock.sslParameters = sock.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
    }
    sock.connect(InetSocketAddress(host.trim(), port), 3500)
    sock
}

class MikroTikBinaryApiChannel(
    override val protocolKind: MikroTikProtocolKind = MikroTikProtocolKind.BINARY_API_TLS_8729,
    private val socketConnector: (String, Int, Boolean) -> Socket = MikroTikChannelsDefaultSocket
) : MikroTikTransportChannel {

    override val provenance: SpecProvenance = SpecProvenance.CONFIRMED_LOCAL_RUNTIME

    override suspend fun readSystemIdentity(
        handle: RouterOsCredentialHandle,
        secret: String
    ): CompanyApiOutcome<RouterOsSystemIdentity> = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        when (val bundle = collectFullTelemetry(handle, secret)) {
            is CompanyApiOutcome.Success -> CompanyApiOutcome.Success(bundle.data.identity, System.currentTimeMillis() - start)
            is CompanyApiOutcome.Unauthorized -> bundle
            is CompanyApiOutcome.Unconfigured -> bundle
            is CompanyApiOutcome.TransportFailure -> bundle
        }
    }

    override suspend fun fetchActivePppoeSessions(
        handle: RouterOsCredentialHandle,
        secret: String
    ): CompanyApiOutcome<List<PppoeSession>> = withContext(Dispatchers.IO) {
        when (val bundle = collectFullTelemetry(handle, secret)) {
            is CompanyApiOutcome.Success -> CompanyApiOutcome.Success(bundle.data.activeSessions, bundle.latencyMs)
            is CompanyApiOutcome.Unauthorized -> bundle
            is CompanyApiOutcome.Unconfigured -> bundle
            is CompanyApiOutcome.TransportFailure -> bundle
        }
    }

    override suspend fun disconnectPppoeSession(
        handle: RouterOsCredentialHandle,
        secret: String,
        sessionId: String
    ): CompanyApiOutcome<Unit> =
        CompanyApiOutcome.Unauthorized(403, "Read-only MikroTik policy enforced: Binary API write commands are disabled.")

    suspend fun collectFullTelemetry(
        handle: RouterOsCredentialHandle,
        secret: String
    ): CompanyApiOutcome<MikroTikTelemetryBundle> = withContext(Dispatchers.IO) {
        val useTls = handle.protocolKind == MikroTikProtocolKind.BINARY_API_TLS_8729 ||
            protocolKind == MikroTikProtocolKind.BINARY_API_TLS_8729
        if (!handle.useReadOnlyEnforced || handle.port !in 1..65535) {
            return@withContext CompanyApiOutcome.Unauthorized(403, "Read-only profile required")
        }
        val guard = ProductionReadOnlyGuard.validateProductionDeviceTarget(handle.host, useTls)
        if (guard.isFailure) {
            return@withContext CompanyApiOutcome.Unauthorized(403, guard.exceptionOrNull()?.message ?: "Blocked host")
        }
        if (handle.username.isBlank() || secret.isBlank()) {
            return@withContext CompanyApiOutcome.Unconfigured("يرجى إدخال اسم المستخدم وكلمة المرور لـ RouterOS Binary API")
        }

        val start = System.currentTimeMillis()
        try {
            socketConnector(handle.host.trim(), handle.port, useTls).use { sock ->
                sock.soTimeout = 4000
                val out = sock.getOutputStream()
                val inp = sock.getInputStream()

                // Authenticate
                val loginOutcome = authenticate(inp, out, handle.username.trim(), secret)
                if (loginOutcome != null) return@withContext loginOutcome

                // /system/identity/print
                val idSentences = executeCommand(inp, out, listOf("/system/identity/print"))
                val identityName = idSentences.firstOrNull { it.type == "!re" }?.attrs?.get("name") ?: handle.host

                // /system/resource/print
                val resAttrs = executeCommand(inp, out, listOf("/system/resource/print"))
                    .firstOrNull { it.type == "!re" }?.attrs.orEmpty()

                val identity = RouterOsSystemIdentity(
                    identityName = identityName,
                    routerOsVersion = resAttrs["version"] ?: "6.x/7.x",
                    boardName = resAttrs["board-name"] ?: "MikroTik",
                    cpuLoadPct = resAttrs["cpu-load"]?.toIntOrNull() ?: 0,
                    freeMemoryBytes = resAttrs["free-memory"]?.toLongOrNull() ?: 0L,
                    uptimeText = resAttrs["uptime"].orEmpty()
                )

                // /interface/print
                val ifaces = executeCommand(inp, out, listOf("/interface/print"))
                    .filter { it.type == "!re" }
                    .mapIndexed { idx, s ->
                        RouterOsInterfaceStats(
                            name = s.attrs["name"] ?: "ether$idx",
                            type = s.attrs["type"] ?: "ether",
                            running = s.attrs["running"] == "true",
                            disabled = s.attrs["disabled"] == "true",
                            rxBytes = s.attrs["rx-byte"]?.toLongOrNull() ?: -1L,
                            txBytes = s.attrs["tx-byte"]?.toLongOrNull() ?: -1L,
                            linkDowns = s.attrs["link-downs"]?.toIntOrNull() ?: 0
                        )
                    }

                // /ppp/active/print
                val now = System.currentTimeMillis()
                val replies = executeCommand(inp, out, listOf("/ppp/active/print"))
                val unavailable = replies.lastOrNull()?.type != "!done" || replies.any {
                    it.type == "!trap" || (it.type == "!re" && it.attrs["name"].isNullOrBlank())
                }
                val pppSessions = (if (unavailable) emptyList() else replies)
                    .filter { it.type == "!re" }
                    .mapIndexedNotNull { idx, s ->
                        val user = s.attrs["name"].orEmpty()
                        if (user.isBlank()) return@mapIndexedNotNull null
                        val uptimeSec = MikroTikRestTransportChannel.parseRouterOsDurationSeconds(s.attrs["uptime"].orEmpty())
                        val sid = s.attrs[".id"] ?: "bin_${user}_$idx"
                        PppoeSession(
                            sessionId = sid,
                            acctUniqueId = "ros_${handle.host}_$sid",
                            companyId = "",
                            subscriberId = "",
                            subscriberName = user,
                            username = user,
                            nasNodeId = "",
                            nasIpAddress = handle.host,
                            siteId = "",
                            sectorId = null,
                            framedIpAddress = s.attrs["address"].orEmpty(),
                            callingStationMac = s.attrs["caller-id"].orEmpty(),
                            status = PppoeSessionStatus.ACTIVE,
                            startedAtMillis = now - uptimeSec * 1000L,
                            lastInterimMillis = now,
                            uptimeSeconds = uptimeSec,
                            telemetrySource = TelemetrySource.ROUTEROS_API_RO,
                            freshness = DataFreshness.MEASURED
                        )
                    }

                val unsupported = mutableListOf<String>()
                if (unavailable) unsupported.add("active sessions unavailable")
                val wirelessSentences = executeCommand(inp, out, listOf("/interface/wireless/registration-table/print"))
                val wireless = if (wirelessSentences.any { it.type == "!trap" } || wirelessSentences.none { it.type == "!re" }) {
                    val wifiSentences = executeCommand(inp, out, listOf("/interface/wifi/registration-table/print"))
                    if (wifiSentences.any { it.type == "!trap" } && wifiSentences.none { it.type == "!re" }) {
                        unsupported.add("wireless registration-table unsupported on this RouterOS device")
                        emptyList()
                    } else mapBinaryWireless(wifiSentences)
                } else {
                    mapBinaryWireless(wirelessSentences)
                }

                val elapsed = System.currentTimeMillis() - start
                CompanyApiOutcome.Success(
                    MikroTikTelemetryBundle(
                        protocolUsed = handle.protocolKind,
                        identity = identity,
                        cpuCount = resAttrs["cpu-count"]?.toIntOrNull() ?: 1,
                        totalMemoryBytes = resAttrs["total-memory"]?.toLongOrNull() ?: 0L,
                        architectureName = resAttrs["architecture-name"].orEmpty(),
                        interfaces = ifaces,
                        activeSessions = pppSessions,
                        wirelessStations = wireless,
                        unsupportedFeatures = unsupported,
                        latencyMs = elapsed,
                        freshness = DataFreshness.MEASURED
                    ),
                    elapsed
                )
            }
        } catch (e: Exception) {
            CompanyApiOutcome.TransportFailure(
                "تعذر الاتصال بـ RouterOS Binary API (${handle.host}:${handle.port}): ${e.localizedMessage ?: "Timeout"}"
            )
        }
    }

    private fun mapBinaryWireless(sentences: List<BinarySentence>): List<RouterOsWirelessStation> =
        sentences.filter { it.type == "!re" }.map { s ->
            val sig = (s.attrs["signal-strength"] ?: s.attrs["signal"] ?: "-70")
                .substringBefore("@").replace("dBm", "").trim().toIntOrNull() ?: -70
            RouterOsWirelessStation(
                macAddress = s.attrs["mac-address"].orEmpty(),
                interfaceName = s.attrs["interface"].orEmpty(),
                signalStrengthDbm = sig,
                txCcqPct = (s.attrs["tx-ccq"] ?: s.attrs["ccq"] ?: "90").toIntOrNull() ?: 90,
                rxRate = s.attrs["rx-rate"].orEmpty(),
                txRate = s.attrs["tx-rate"].orEmpty(),
                uptimeText = s.attrs["uptime"].orEmpty()
            )
        }

    private fun authenticate(
        inp: InputStream,
        out: OutputStream,
        username: String,
        password: String
    ): CompanyApiOutcome.Unauthorized? {
        val resp1 = executeCommand(inp, out, listOf("/login", "=name=$username", "=password=$password"))
        val trap = resp1.firstOrNull { it.type == "!trap" || it.type == "!fatal" }
        if (trap != null) {
            return CompanyApiOutcome.Unauthorized(401, trap.attrs["message"] ?: "RouterOS login rejected")
        }
        val challengeHex = resp1.firstOrNull { it.type == "!done" }?.attrs?.get("ret")
        if (!challengeHex.isNullOrBlank()) {
            // Pre-6.43 legacy MD5 challenge login
            val challengeBytes = challengeHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            val md5 = MessageDigest.getInstance("MD5").apply {
                update(0.toByte())
                update(password.toByteArray(Charsets.UTF_8))
                update(challengeBytes)
            }.digest()
            val responseHex = "00" + md5.joinToString("") { "%02x".format(it) }
            val resp2 = executeCommand(inp, out, listOf("/login", "=name=$username", "=response=$responseHex"))
            val trap2 = resp2.firstOrNull { it.type == "!trap" || it.type == "!fatal" }
            if (trap2 != null) {
                return CompanyApiOutcome.Unauthorized(401, trap2.attrs["message"] ?: "RouterOS MD5 login rejected")
            }
        }
        return null
    }

    data class BinarySentence(val type: String, val attrs: Map<String, String>)

    companion object {
        internal fun encodeSentence(words: List<String>): ByteArray {
            val bos = ByteArrayOutputStream()
            words.forEach { w ->
                val bytes = w.toByteArray(Charsets.UTF_8)
                writeEncodedLength(bos, bytes.size)
                bos.write(bytes)
            }
            bos.write(0) // terminating empty word
            return bos.toByteArray()
        }

        internal fun executeCommand(
            inp: InputStream,
            out: OutputStream,
            words: List<String>
        ): List<BinarySentence> {
            val login = words.size == 3 && words[0] == "/login" && words[1].startsWith("=name=") &&
                (words[2].startsWith("=password=") || words[2].startsWith("=response="))
            require(login || (words.size == 1 && ProductionReadOnlyGuard.allowsBinaryRead(words.single()))) {
                "RouterOS command denied"
            }
            out.write(encodeSentence(words))
            out.flush()
            val result = mutableListOf<BinarySentence>()
            while (true) {
                val sentence = readSentence(inp) ?: break
                result.add(sentence)
                if (sentence.type == "!done" || sentence.type == "!fatal") break
            }
            return result
        }

        internal fun readSentence(inp: InputStream): BinarySentence? {
            val words = mutableListOf<String>()
            while (true) {
                val len = readEncodedLength(inp) ?: return null
                if (len == 0) break
                val buf = ByteArray(len)
                var readTotal = 0
                while (readTotal < len) {
                    val r = inp.read(buf, readTotal, len - readTotal)
                    if (r < 0) throw EOFException("Unexpected EOF reading RouterOS sentence")
                    readTotal += r
                }
                words.add(String(buf, Charsets.UTF_8))
            }
            if (words.isEmpty()) return null
            val type = words.first()
            val attrs = linkedMapOf<String, String>()
            words.drop(1).forEach { w ->
                if (w.startsWith("=")) {
                    val body = w.substring(1)
                    val eqIdx = body.indexOf('=')
                    if (eqIdx > 0) {
                        attrs[body.substring(0, eqIdx)] = body.substring(eqIdx + 1)
                    } else {
                        attrs[body] = ""
                    }
                }
            }
            return BinarySentence(type, attrs)
        }

        private fun writeEncodedLength(out: ByteArrayOutputStream, len: Int) {
            when {
                len < 0x80 -> out.write(len)
                len < 0x4000 -> {
                    val v = len or 0x8000
                    out.write((v shr 8) and 0xFF)
                    out.write(v and 0xFF)
                }
                len < 0x200000 -> {
                    val v = len or 0xC00000
                    out.write((v shr 16) and 0xFF)
                    out.write((v shr 8) and 0xFF)
                    out.write(v and 0xFF)
                }
                len < 0x10000000 -> {
                    val v = len or 0xE0000000.toInt()
                    out.write((v shr 24) and 0xFF)
                    out.write((v shr 16) and 0xFF)
                    out.write((v shr 8) and 0xFF)
                    out.write(v and 0xFF)
                }
                else -> {
                    out.write(0xF0)
                    out.write((len shr 24) and 0xFF)
                    out.write((len shr 16) and 0xFF)
                    out.write((len shr 8) and 0xFF)
                    out.write(len and 0xFF)
                }
            }
        }

        private fun readEncodedLength(inp: InputStream): Int? {
            val first = inp.read()
            if (first < 0) return null
            return when {
                (first and 0x80) == 0 -> first
                (first and 0xC0) == 0x80 -> {
                    val b2 = inp.read().takeIf { it >= 0 } ?: throw EOFException()
                    ((first and 0x3F) shl 8) or b2
                }
                (first and 0xE0) == 0xC0 -> {
                    val b2 = inp.read().takeIf { it >= 0 } ?: throw EOFException()
                    val b3 = inp.read().takeIf { it >= 0 } ?: throw EOFException()
                    ((first and 0x1F) shl 16) or (b2 shl 8) or b3
                }
                (first and 0xF0) == 0xE0 -> {
                    val b2 = inp.read().takeIf { it >= 0 } ?: throw EOFException()
                    val b3 = inp.read().takeIf { it >= 0 } ?: throw EOFException()
                    val b4 = inp.read().takeIf { it >= 0 } ?: throw EOFException()
                    ((first and 0x0F) shl 24) or (b2 shl 16) or (b3 shl 8) or b4
                }
                else -> {
                    val b1 = inp.read().takeIf { it >= 0 } ?: throw EOFException()
                    val b2 = inp.read().takeIf { it >= 0 } ?: throw EOFException()
                    val b3 = inp.read().takeIf { it >= 0 } ?: throw EOFException()
                    val b4 = inp.read().takeIf { it >= 0 } ?: throw EOFException()
                    (b1 shl 24) or (b2 shl 16) or (b3 shl 8) or b4
                }
            }
        }
    }
}
