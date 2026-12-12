package com.mysvcs.gateway

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLParameters

/**
 * Phase 7C.2-D.3: CPE telemetry + ONT optical read drivers behind the
 * 7C.2-C dispatcher. Endpoint flows and field parsing mirror the Android
 * app's proven CPE drivers (same project knowledge), hardened to the
 * gateway contract:
 *  - explicit per-device vendor profiles (no profile = unsupported-model,
 *    denied by the handler before connecting)
 *  - TP-Link Archer (RSA/AES encrypted management protocol) is reported
 *    unsupported BY DESIGN, exactly like the app — never attempted
 *  - explicit read endpoints only (login/status pages of each vendor);
 *    no configuration endpoints are ever requested
 *  - TLS (port 443 or profile-pinned) uses a verified SSLContext with
 *    HTTPS endpoint identification; an insecure context can only be
 *    injected by an explicit lab caller
 *  - one overall deadline bounds connect+login+read; socket reads are
 *    sliced so dispatcher cancellation is prompt
 *  - results are secret-free: strict field whitelists per vendor — the
 *    Tenda wifiPwd fields present in its payload are NEVER extracted
 */
data class DeviceCredential(val username: String, val secret: CharArray)

enum class OntVendor { HUAWEI, ZTE }
data class OntProfile(val vendor: OntVendor, val useTls: Boolean? = null)

enum class CpeVendor { UBIQUITI, TPLINK_LEGACY, TENDA, MIKROTIK, TPLINK_ARCHER }
data class CpeProfile(val vendor: CpeVendor, val useTls: Boolean? = null)

// ------------------------------------------------------------ HTTP session

/** Minimal HTTP/1.1 client with a cookie jar over a deadline-bounded socket. */
internal class GatewayHttpSession(
    private val host: String,
    private val port: Int,
    private val useTls: Boolean,
    private val deadlineMs: Long,
    private val sslContext: SSLContext? = null,
    private val connectTimeoutMs: Int = 5_000,
    private val socketConnector: (host: String, port: Int, useTls: Boolean, timeoutMs: Int, sslContext: SSLContext?) -> Socket =
        { h, p, u, t, ctx -> defaultConnect(h, p, u, t, ctx) }
) {
    data class Response(val status: Int, val headers: Map<String, String>, val body: String)

    private val cookies = linkedMapOf<String, String>()

    fun cookie(name: String): String? = cookies[name]
    fun putCookie(name: String, value: String) { cookies[name] = value }

    fun form(vararg pairs: Pair<String, String>): String =
        pairs.joinToString("&") { (k, v) -> "${enc(k)}=${enc(v)}" }

    private fun enc(v: String): String = URLEncoder.encode(v, "UTF-8")

    fun request(method: String, path: String, formBody: String? = null, headers: Map<String, String> = emptyMap()): Response {
        val remaining = deadlineMs - System.currentTimeMillis()
        if (remaining <= 0) throw DriverFailureException("timeout")
        val socket = try {
            socketConnector(host, port, useTls, minOf(connectTimeoutMs.toLong(), remaining).toInt().coerceAtLeast(1), sslContext)
        } catch (e: SocketTimeoutException) {
            throw DriverFailureException("timeout")
        } catch (e: DriverFailureException) {
            throw e
        } catch (_: Exception) {
            throw DriverFailureException("connect-failed")
        }
        socket.use { sock ->
            val input = SlicedInput(sock)
            val out = sock.getOutputStream()
            val head = buildString {
                append("$method $path HTTP/1.1\r\n")
                append("Host: $host:$port\r\n")
                append("Connection: close\r\n")
                append("User-Agent: MySvcsGateway-CPE-Reader/1.0\r\n")
                // Internal callers only build these headers; CR/LF injection is refused here.
                for ((name, value) in headers) {
                    if (name.any { it == ':' || it.code <= 0x20 } || value.any { it == '\n' || it == '\r' }) {
                        throw DriverFailureException("transport-failure")
                    }
                    append("$name: $value\r\n")
                }
                if (cookies.isNotEmpty()) append("Cookie: ${cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }}\r\n")
                if (formBody != null) {
                    append("Content-Type: application/x-www-form-urlencoded\r\n")
                    append("Content-Length: ${formBody.toByteArray(Charsets.UTF_8).size}\r\n")
                }
                append("\r\n")
            }
            try {
                out.write(head.toByteArray(Charsets.UTF_8))
                if (formBody != null) out.write(formBody.toByteArray(Charsets.UTF_8))
                out.flush()
            } catch (e: SocketTimeoutException) {
                throw DriverFailureException("timeout")
            } catch (e: IOException) {
                throw DriverFailureException("transport-failure")
            }
            return readResponse(input)
        }
    }

    private fun readResponse(input: SlicedInput): Response {
        val headerLines = mutableListOf<String>()
        while (true) {
            val line = input.readLine() ?: throw DriverFailureException("transport-eof")
            if (line.isEmpty()) break
            headerLines.add(line)
        }
        val status = headerLines.firstOrNull()?.split(" ")?.getOrNull(1)?.toIntOrNull() ?: 0
        val headers = mutableMapOf<String, String>()
        headerLines.drop(1).forEach { l ->
            val idx = l.indexOf(':')
            if (idx > 0) {
                val k = l.substring(0, idx).trim().lowercase(Locale.ROOT)
                val v = l.substring(idx + 1).trim()
                headers[k] = v
                if (k == "set-cookie") {
                    val pair = v.substringBefore(';').trim()
                    val eq = pair.indexOf('=')
                    if (eq > 0) cookies[pair.substring(0, eq).trim()] = pair.substring(eq + 1).trim()
                }
            }
        }
        val bodyBytes = when {
            headers["transfer-encoding"]?.contains("chunked", true) == true -> readChunked(input)
            headers.containsKey("content-length") -> {
                val len = headers["content-length"]!!.toIntOrNull() ?: 0
                if (len < 0 || len > 1_048_576) throw DriverFailureException("transport-failure")
                input.readNBytes(len)
            }
            else -> input.readToEnd()
        }
        return Response(status, headers, bodyBytes.toString(Charsets.UTF_8))
    }

    private fun readChunked(input: SlicedInput): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val sizeLine = input.readLine() ?: break
            val size = sizeLine.trim().substringBefore(';').toIntOrNull(16) ?: 0
            if (size == 0) { input.readLine(); break }
            if (size < 0 || out.size() + size > 1_048_576) throw DriverFailureException("transport-failure")
            out.write(input.readNBytes(size))
            input.readLine() // trailing CRLF
        }
        return out.toByteArray()
    }

    /** Deadline-sliced input: 50 ms socket slices, interrupt/deadline checked between slices. */
    private inner class SlicedInput(private val socket: Socket) {
        private val raw: InputStream = socket.getInputStream()

        private fun sliceRead(buf: ByteArray, off: Int, len: Int): Int {
            while (true) {
                if (Thread.currentThread().isInterrupted) throw DriverFailureException("cancelled")
                val now = System.currentTimeMillis()
                if (now >= deadlineMs) throw DriverFailureException("timeout")
                socket.soTimeout = minOf(50L, (deadlineMs - now).coerceAtLeast(1L)).toInt()
                try {
                    return raw.read(buf, off, len)
                } catch (e: SocketTimeoutException) {
                    // slice elapsed: re-check deadline/interruption
                } catch (e: IOException) {
                    throw DriverFailureException("transport-failure")
                }
            }
        }

        fun readLine(): String? {
            val sb = StringBuilder()
            val one = ByteArray(1)
            while (true) {
                val n = sliceRead(one, 0, 1)
                if (n < 0) return if (sb.isEmpty()) null else sb.toString()
                val b = one[0].toInt() and 0xFF
                if (b == '\n'.code) {
                    return sb.toString().trimEnd('\r')
                }
                sb.append(b.toChar())
                if (sb.length > 8192) throw DriverFailureException("transport-failure")
            }
        }

        fun readNBytes(n: Int): ByteArray {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(minOf(8192, maxOf(n, 1)))
            var remaining = n
            while (remaining > 0) {
                val r = sliceRead(buf, 0, minOf(buf.size, remaining))
                if (r < 0) throw DriverFailureException("transport-eof")
                out.write(buf, 0, r)
                remaining -= r
            }
            return out.toByteArray()
        }

        fun readToEnd(): ByteArray {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (true) {
                val r = sliceRead(buf, 0, buf.size)
                if (r < 0) break
                out.write(buf, 0, r)
                if (out.size() > 1_048_576) throw DriverFailureException("transport-failure")
            }
            return out.toByteArray()
        }
    }

    companion object {
        fun defaultConnect(host: String, port: Int, useTls: Boolean, timeoutMs: Int, sslContext: SSLContext?): Socket {
            val addr = InetSocketAddress(host.trim(), port)
            if (!useTls) {
                return Socket().apply { connect(addr, timeoutMs.coerceAtLeast(1)) }
            }
            val ctx = sslContext ?: SSLContext.getDefault()
            val sock = ctx.socketFactory.createSocket() as javax.net.ssl.SSLSocket
            // Verified TLS: HTTPS endpoint identification (hostname/IP SAN checked).
            sock.sslParameters = SSLParameters().apply {
                endpointIdentificationAlgorithm = "HTTPS"
                // SNI for DNS names; IP literals rely on SAN matching instead.
                serverNames = if (host.trim().matches(Regex("\\d{1,3}(\\.\\d{1,3}){3}")) || host.contains(':')) {
                    ctx.defaultSSLParameters.serverNames
                } else {
                    listOf(javax.net.ssl.SNIHostName(host.trim()))
                }
                cipherSuites = ctx.defaultSSLParameters.cipherSuites
                protocols = ctx.defaultSSLParameters.protocols
            }
            sock.connect(addr, timeoutMs.coerceAtLeast(1))
            sock.startHandshake()
            return sock
        }
    }
}

// --------------------------------------------------------------- parsing

internal fun parseRxDbm(body: String): Double? {
    val patterns = listOf(
        Regex("(?i)(?:rxpwr|rxPower|rx_power)[^0-9-]{0,10}(-?\\d{1,3}\\.\\d+)"),
        Regex("(?i)optical[^0-9-]{0,40}(-?\\d{1,3}\\.\\d+)\\s*dBm"),
        Regex("(-?\\d{1,3}\\.\\d+)\\s*(?:dBm)", RegexOption.IGNORE_CASE)
    )
    for (p in patterns) p.find(body)?.let { return it.groupValues[1].toDoubleOrNull() }
    return null
}

internal fun parseSignalDbm(body: String): Int? {
    val patterns = listOf(
        Regex("(?i)\"(?:signal|rssi|signalStrength)\"\\s*:\\s*(-?\\d{1,3})"),
        Regex("(?i)(?:signal|rssi)[^0-9-]{0,20}(-?\\d{1,3})\\s*dBm?", RegexOption.IGNORE_CASE)
    )
    for (p in patterns) p.find(body)?.let { return it.groupValues[1].toIntOrNull() }
    return null
}

private fun <T> withSecret(provider: (String) -> DeviceCredential?, deviceId: String, block: (username: String, secret: String) -> T): T {
    val cred = provider(deviceId) ?: throw DriverFailureException("unconfigured")
    val secret: String = try {
        String(cred.secret)
    } finally {
        cred.secret.fill('\u0000')
    }
    if (secret.isEmpty()) throw DriverFailureException("unconfigured")
    return block(cred.username, secret)
}

// ------------------------------------------------------------- ONT driver

/**
 * Phase 7C.2-E.3-B.1: a telemetry/status response is only a measurement when
 * it actually arrived successfully. 401 stays the auth failure; any other
 * non-2xx is a device/HTTP failure — never parsed as an (empty) success.
 */
private fun requireSuccessStatus(status: Int) {
    if (status == 401) throw DriverFailureException("auth-failed")
    if (status !in 200..299) throw DriverFailureException("http-$status")
}

/** A reading map with none of [genuineKeys] carries no measurement at all. */
private fun requireGenuineReading(out: Map<String, String>, vararg genuineKeys: String) {
    if (genuineKeys.none { !out[it].isNullOrBlank() }) throw DriverFailureException("empty-reading")
}

/**
 * ONT optical readings (ONT_OPTICAL_READ): Huawei and ZTE ONT web flows
 * mirroring the app drivers. ZTE ONTs have several firmware variants; the
 * flow is fixture-verified only and reported as unverified against real
 * ZTE variants in the phase documentation.
 */
class OntOpticalHandler(
    private val resolver: DeviceEndpointResolver,
    private val profiles: Map<String, OntProfile>,
    private val credentialProvider: (deviceId: String) -> DeviceCredential?,
    private val sslContext: SSLContext? = null,
    private val ioTimeoutMs: Long = 10_000L,
    private val httpConnector: (host: String, port: Int, useTls: Boolean, timeoutMs: Int, sslContext: SSLContext?) -> Socket =
        { h, p, u, t, ctx -> GatewayHttpSession.defaultConnect(h, p, u, t, ctx) }
) : OperationHandler {

    override fun execute(request: OperationRequest): Map<String, String> = execute(request, Long.MAX_VALUE)

    override fun execute(request: OperationRequest, deadlineMs: Long): Map<String, String> {
        val device = resolver.resolve(request.deviceId) ?: throw DriverFailureException("device-unresolved")
        if (device.proto.equals("udp", ignoreCase = true)) throw DriverFailureException("device-proto-mismatch")
        val profile = profiles[device.deviceId] ?: throw DriverFailureException("unsupported-model")
        val useTls = profile.useTls ?: (device.port == 443)
        val deadline = minOf(deadlineMs, System.currentTimeMillis() + ioTimeoutMs.coerceAtLeast(1L))
        return withSecret(credentialProvider, device.deviceId) { user, secret ->
            val session = GatewayHttpSession(device.host, device.port, useTls, deadline, sslContext, socketConnector = httpConnector)
            when (profile.vendor) {
                OntVendor.HUAWEI -> readHuawei(session, user, secret)
                OntVendor.ZTE -> readZte(session, user, secret)
            }
        }
    }

    private fun readHuawei(s: GatewayHttpSession, user: String, secret: String): Map<String, String> {
        val pre = s.request("GET", "/asp/GetRandCount.asp")
        if (pre.status !in 200..399) throw DriverFailureException("http-${pre.status}")
        val token = Regex("(?i)name=[\"']onttoken[\"'][^>]*value=[\"']([0-9a-fA-F]+)[\"']").find(pre.body)?.groupValues?.get(1)
            ?: Regex("[0-9a-fA-F]{16,}").find(pre.body)?.groupValues?.get(0)
            ?: Regex("(?i)onttoken[^0-9a-fA-F]*([0-9a-fA-F]{8,})").find(pre.body)?.groupValues?.get(1).orEmpty()
        s.putCookie("body:Language:english:id", "-1")
        val login = s.request(
            "POST", "/login.cgi",
            s.form("UserName" to user, "PassWord" to secret, "onttoken" to token, "x.X_HW_Token" to token)
        )
        val sid = s.cookie("sid")
        val loginLooksFailed = login.status == 401 || (login.body.contains("login", true) && sid == null && !login.body.contains("optic", true))
        if (sid == null && loginLooksFailed) throw DriverFailureException("auth-failed")
        if (login.status == 401) throw DriverFailureException("auth-failed")
        if (login.status >= 400) throw DriverFailureException("http-${login.status}")
        val info = s.request("GET", "/html/amp/opticinfo/opticinfo.asp")
        if (info.status == 401 || (info.body.contains("/login", true) && parseRxDbm(info.body) == null)) {
            throw DriverFailureException("auth-failed")
        }
        // E.3-B.1: a 5xx/empty optic page is a failed read, not a success
        // map with vendor/httpStatus only.
        requireSuccessStatus(info.status)
        val opticArgs = Regex("(?i)new stOpticInfo\\s*\\(\\s*\"([^\"]*)\"\\s*,\\s*\"([^\"]*)\"\\s*,\\s*\"([^\"]*)\"\\s*,\\s*\"([^\"]*)\"\\s*,\\s*\"([^\"]*)\"")
            .find(info.body)?.let { m -> (1..5).map { m.groupValues[it] } }
        val sendStatus = Regex("(?i)new stSendStatus\\s*\\(\\s*\"([^\"]*)\"").find(info.body)?.groupValues?.get(1)
        val rxFromArgs = opticArgs?.let { args ->
            args.firstNotNullOfOrNull { arg ->
                Regex("(-?\\d{1,3}\\.\\d+)\\s*dBm", RegexOption.IGNORE_CASE).find(arg)?.groupValues?.get(1)?.toDoubleOrNull()
            } ?: args.firstNotNullOfOrNull { arg ->
                arg.trim().toDoubleOrNull()?.takeIf { it in -40.0..-1.0 }
            }
        }
        val rx = parseRxDbm(info.body) ?: rxFromArgs
        if (rx == null) throw DriverFailureException("empty-reading")
        val out = LinkedHashMap<String, String>()
        out["vendor"] = "huawei"
        out["httpStatus"] = info.status.toString()
        opticArgs?.let { out["opticInfo"] = it.joinToString(" | ") }
        if (!sendStatus.isNullOrBlank()) out["sendStatus"] = sendStatus
        if (rx != null) out["rxDbm"] = rx.toString()
        return out
    }

    private fun readZte(s: GatewayHttpSession, user: String, secret: String): Map<String, String> {
        val start = s.request("GET", "/start.ghtml")
        if (start.status !in 200..399) throw DriverFailureException("http-${start.status}")
        val token = Regex("(?i)name=[\"']sessionid[\"'][^>]*value=[\"']([^\"']+)[\"']").find(start.body)?.groupValues?.get(1)
            ?: s.cookie("sessionid") ?: ""
        if (token.isNotBlank()) s.putCookie("sessionid", token)
        val login = s.request(
            "POST", "/login.gch",
            s.form("username" to user, "password" to secret, "sessionid" to token, "action" to "login")
        )
        if (login.status == 401) throw DriverFailureException("auth-failed")
        if (login.status >= 400) throw DriverFailureException("http-${login.status}")
        val page = s.request("GET", "/getpage.gch?pid=1002&nextpage=html/amp/opticinfo.asp")
        requireSuccessStatus(page.status)
        val rx = parseRxDbm(page.body) ?: throw DriverFailureException("empty-reading")
        val out = LinkedHashMap<String, String>()
        out["vendor"] = "zte"
        out["httpStatus"] = page.status.toString()
        if (rx != null) out["rxDbm"] = rx.toString()
        return out
    }
}

// ------------------------------------------------------------- CPE driver

/**
 * CPE telemetry (CPE_TELEMETRY_READ): Ubiquiti airOS, legacy TP-Link,
 * Tenda and MikroTik CPE flows mirroring the app drivers. Sections map to
 * endpoints for MikroTik (wireless/ethernet/system prints); HTTP vendors
 * expose one status surface, returned for any accepted section.
 */
class CpeTelemetryHandler(
    private val resolver: DeviceEndpointResolver,
    private val profiles: Map<String, CpeProfile>,
    private val credentialProvider: (deviceId: String) -> DeviceCredential?,
    private val sslContext: SSLContext? = null,
    private val ioTimeoutMs: Long = 10_000L,
    private val httpConnector: (host: String, port: Int, useTls: Boolean, timeoutMs: Int, sslContext: SSLContext?) -> Socket =
        { h, p, u, t, ctx -> GatewayHttpSession.defaultConnect(h, p, u, t, ctx) },
    private val routerOsConnector: (host: String, port: Int, useTls: Boolean) -> Socket = { h, p, u ->
        RouterOsReadHandler.defaultConnect(h, p, u, null, 5_000)
    }
) : OperationHandler {

    override fun execute(request: OperationRequest): Map<String, String> = execute(request, Long.MAX_VALUE)

    override fun execute(request: OperationRequest, deadlineMs: Long): Map<String, String> {
        val params = request.params as? OperationParams.CpeTelemetry ?: throw DriverFailureException("params-mismatch")
        val device = resolver.resolve(request.deviceId) ?: throw DriverFailureException("device-unresolved")
        val profile = profiles[device.deviceId] ?: throw DriverFailureException("unsupported-model")
        // TP-Link Archer uses an RSA/AES-encrypted management protocol: unsupported by design (as in the app).
        if (profile.vendor == CpeVendor.TPLINK_ARCHER) throw DriverFailureException("unsupported-model")
        val deadline = minOf(deadlineMs, System.currentTimeMillis() + ioTimeoutMs.coerceAtLeast(1L))
        return withSecret(credentialProvider, device.deviceId) { user, secret ->
            when (profile.vendor) {
                CpeVendor.UBIQUITI -> ubiquiti(device, profile, deadline, user, secret)
                CpeVendor.TPLINK_LEGACY -> tpLinkLegacy(device, profile, deadline, user, secret)
                CpeVendor.TENDA -> tenda(device, profile, deadline, secret)
                CpeVendor.MIKROTIK -> mikrotik(device, deadline, params.section, user, secret)
                CpeVendor.TPLINK_ARCHER -> throw DriverFailureException("unsupported-model") // unreachable, guarded above
            }
        }
    }

    private fun session(device: PolicyDevice, profile: CpeProfile, deadline: Long): GatewayHttpSession {
        if (device.proto.equals("udp", ignoreCase = true)) throw DriverFailureException("device-proto-mismatch")
        val useTls = profile.useTls ?: (device.port == 443)
        return GatewayHttpSession(device.host, device.port, useTls, deadline, sslContext, socketConnector = httpConnector)
    }

    private fun ubiquiti(device: PolicyDevice, profile: CpeProfile, deadline: Long, user: String, secret: String): Map<String, String> {
        val s = session(device, profile, deadline)
        val login = s.request("POST", "/login.cgi", s.form("username" to user, "password" to secret))
        val authed = s.cookie("SESSIONID") != null || s.cookie("ubnt_runtime") != null || login.status in 300..399
        if (!authed || login.body.contains("Invalid credentials", true)) throw DriverFailureException("auth-failed")
        val st = s.request("GET", "/index.cgi?uri=/status.cgi")
        // E.3-B.1: HTTP 5xx/404 status pages previously parsed as empty
        // successes (vendor/httpStatus only) — a false measurement.
        requireSuccessStatus(st.status)
        fun jsonStr(key: String): String? = Regex("(?i)\"$key\"\\s*:\\s*\"([^\"]+)\"").find(st.body)?.groupValues?.get(1)
        fun jsonNum(key: String): String? = Regex("(?i)\"$key\"\\s*:\\s*(-?[0-9]+(?:\\.[0-9]+)?)").find(st.body)?.groupValues?.get(1)
        val out = LinkedHashMap<String, String>()
        out["vendor"] = "ubiquiti"
        jsonStr("ssid")?.let { out["ssid"] = it }
        out["httpStatus"] = st.status.toString()
        jsonNum("ccq")?.let { out["ccq"] = it }
        jsonNum("tx_ccq")?.let { out["txCcq"] = it }
        (jsonStr("fwVersion") ?: jsonStr("firmwareVersion"))?.let { out["firmware"] = it }
        jsonNum("uptime")?.let { out["uptime"] = it }
        parseSignalDbm(st.body)?.let { out["signalDbm"] = it.toString() }
        requireGenuineReading(out, "ssid", "ccq", "txCcq", "firmware", "uptime", "signalDbm")
        return out
    }

    private fun tenda(device: PolicyDevice, profile: CpeProfile, deadline: Long, secret: String): Map<String, String> {
        val s = session(device, profile, deadline)
        s.request("GET", "/login.html")
        val login = s.request("POST", "/login/Auth", s.form("password" to secret))
        if (login.status == 401 || login.body.contains("\"errCode\":1", true) || login.body.contains("login failed", true)) {
            throw DriverFailureException("auth-failed")
        }
        val rnd = (System.currentTimeMillis() % 100_000).toString()
        val st = s.request("GET", "/goform/getStatus?random=$rnd")
        requireSuccessStatus(st.status)
        // Whitelist ONLY: wifiPwd/wifiPwd_5G are deliberately never extracted.
        val wifi = runCatching { s.request("GET", "/goform/getWifi?random=$rnd&modules=wifiBasicCfg") }.getOrNull()
        fun wifiStr(key: String): String? =
            wifi?.let { Regex("(?i)\"$key\"\\s*:\\s*\"([^\"]*)\"").find(it.body)?.groupValues?.get(1) }
        val ssid = Regex("(?i)\"(?:ssid|wifiSSID)\"\\s*:\\s*\"([^\"]+)\"").find(st.body)?.groupValues?.get(1) ?: wifiStr("wifiSSID")
        val out = LinkedHashMap<String, String>()
        out["vendor"] = "tenda"
        ssid?.let { out["ssid"] = it }
        out["httpStatus"] = st.status.toString()
        wifiStr("wifiSSID_5G")?.takeIf { it.isNotBlank() }?.let { out["ssid5g"] = it }
        wifiStr("wifiEn")?.let { out["wifiEnabled"] = it }
        wifiStr("wifiEn_5G")?.let { out["wifiEnabled5g"] = it }
        wifiStr("wifiSecurityMode")?.let { out["security"] = it }
        wifiStr("wifiSecurityMode_5G")?.let { out["security5g"] = it }
        parseSignalDbm(st.body)?.let { out["signalDbm"] = it.toString() }
        requireGenuineReading(out, "ssid", "ssid5g", "signalDbm", "wifiEnabled", "wifiEn5G", "wifiSecurityMode", "security5g")
        return out
    }

    private fun tpLinkLegacy(device: PolicyDevice, profile: CpeProfile, deadline: Long, user: String, secret: String): Map<String, String> {
        val s = session(device, profile, deadline)
        val login = s.request("POST", "/userRpm/LoginRpm.htm", s.form("Username" to user, "Password" to secret, "Save" to "Login"))
        val stok = s.cookie("tpSocialIcon") ?: s.cookie("Cookie") ?: login.headers["set-cookie"]
        val st = s.request("GET", "/userRpm/StatusRpm.htm")
        if (st.status == 401 || (st.body.contains("password", true) && stok == null && !st.body.contains("Uptime", true))) {
            throw DriverFailureException("auth-failed")
        }
        requireSuccessStatus(st.status)
        val out = LinkedHashMap<String, String>()
        out["vendor"] = "tplink-legacy"
        Regex("(?i)Uptime[^0-9A-Za-z]{0,20}([0-9][^<]{0,40})").find(st.body)?.groupValues?.get(1)?.trim()?.let { out["uptime"] = it }
        out["httpStatus"] = st.status.toString()
        parseSignalDbm(st.body)?.let { out["signalDbm"] = it.toString() }
        requireGenuineReading(out, "uptime", "signalDbm")
        return out
    }

    private fun mikrotik(device: PolicyDevice, deadline: Long, section: String, user: String, secret: String): Map<String, String> {
        if (!device.proto.equals("tcp", ignoreCase = true)) throw DriverFailureException("device-proto-mismatch")
        val useTls = device.port == 8729
        val socket = try {
            routerOsConnector(device.host.trim(), device.port, useTls)
        } catch (e: SocketTimeoutException) {
            throw DriverFailureException("timeout")
        } catch (_: Exception) {
            throw DriverFailureException("connect-failed")
        }
        socket.use { sock ->
            // Overall propagated deadline with interrupt-sliced reads (7C.2-D.4-A).
            val input = DeadlineInputStream(sock.getInputStream(), sock, deadline)
            val output = sock.getOutputStream()
            try {
                routerOsLogin(input, output, user, secret)
                val path = when (section.lowercase(Locale.ROOT)) {
                    "wireless", "wifi" -> "/interface/wireless/print"
                    "lan", "ethernet", "ether" -> "/interface/ethernet/print"
                    else -> "/system/resource/print"
                }
                val sentences = RouterOsWire.execute(input, output, listOf(path))
                if (sentences.any { it.type == "!trap" }) throw DriverFailureException("trap")
                if (sentences.any { it.type == "!fatal" }) throw DriverFailureException("fatal")
                val out = LinkedHashMap<String, String>()
                out["vendor"] = "mikrotik"
                val rows = sentences.filter { it.type == "!re" }
                out["rows"] = rows.size.toString()
                if (rows.size == 1) {
                    rows.single().attrs.forEach { (k, v) -> if (out.size < 33) out[k] = v }
                } else {
                    rows.forEachIndexed { idx, row ->
                        row.attrs.forEach { (k, v) -> if (out.size < 33) out["row$idx.$k"] = v }
                    }
                }
                if (section.equals("system", true) || section.equals("all", true)) {
                    val identity = RouterOsWire.execute(input, output, listOf("/system/identity/print"))
                    identity.firstOrNull { it.type == "!re" }?.attrs?.get("name")?.let { out["identity"] = it }
                }
                // E.3-B.1: zero rows (and no identity) is not a measurement.
                if (rows.isEmpty() && out["identity"] == null) throw DriverFailureException("empty-reading")
                return out
            } catch (e: DriverFailureException) {
                throw e
            } catch (e: SocketTimeoutException) {
                throw DriverFailureException("timeout")
            } catch (e: EOFException) {
                throw DriverFailureException("transport-eof")
            } catch (e: IOException) {
                throw DriverFailureException("transport-failure")
            }
        }
    }

    private fun remainingMs(deadline: Long): Int {
        if (Thread.currentThread().isInterrupted) throw DriverFailureException("cancelled")
        val left = deadline - System.currentTimeMillis()
        if (left <= 0) throw DriverFailureException("timeout")
        return minOf(left, 60_000L).toInt().coerceAtLeast(1)
    }

    private fun routerOsLogin(input: java.io.InputStream, output: java.io.OutputStream, user: String, secret: String) {
        val first = RouterOsWire.execute(input, output, listOf("/login", "=name=$user", "=password=$secret"))
        if (first.any { it.type == "!trap" || it.type == "!fatal" }) throw DriverFailureException("auth-failed")
        val challengeHex = first.firstOrNull { it.type == "!done" }?.attrs?.get("ret")
        if (!challengeHex.isNullOrBlank()) {
            val challenge = try {
                challengeHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            } catch (_: Exception) {
                throw DriverFailureException("auth-failed")
            }
            val md5 = MessageDigest.getInstance("MD5").apply {
                update(0.toByte())
                update(secret.toByteArray(Charsets.UTF_8))
                update(challenge)
            }.digest()
            val response = "00" + md5.joinToString("") { "%02x".format(it) }
            val second = RouterOsWire.execute(input, output, listOf("/login", "=name=$user", "=response=$response"))
            if (second.any { it.type == "!trap" || it.type == "!fatal" }) throw DriverFailureException("auth-failed")
        }
    }
}

/** Factory wiring the CPE/ONT handlers (registered only when profiles exist). */
object GatewayCpeDrivers {
    fun readOnlyHandlers(
        resolver: DeviceEndpointResolver,
        ontProfiles: Map<String, OntProfile> = emptyMap(),
        cpeProfiles: Map<String, CpeProfile> = emptyMap(),
        credentialProvider: (deviceId: String) -> DeviceCredential?,
        sslContext: SSLContext? = null,
        ioTimeoutMs: Long = 10_000L,
        // Explicit per-protocol selection (vault): when set, ONT/CPE credentials
        // resolve ONLY their own protocol scope — no cross-protocol fallback.
        ontCredentialProvider: ((deviceId: String) -> DeviceCredential?)? = null,
        cpeCredentialProvider: ((deviceId: String) -> DeviceCredential?)? = null
    ): Map<OperationType, OperationHandler> {
        val out = mutableMapOf<OperationType, OperationHandler>()
        if (ontProfiles.isNotEmpty()) {
            out[OperationType.ONT_OPTICAL_READ] = OntOpticalHandler(resolver, ontProfiles, ontCredentialProvider ?: credentialProvider, sslContext, ioTimeoutMs)
        }
        if (cpeProfiles.isNotEmpty()) {
            out[OperationType.CPE_TELEMETRY_READ] = CpeTelemetryHandler(resolver, cpeProfiles, cpeCredentialProvider ?: credentialProvider, sslContext, ioTimeoutMs)
        }
        return out
    }
}
