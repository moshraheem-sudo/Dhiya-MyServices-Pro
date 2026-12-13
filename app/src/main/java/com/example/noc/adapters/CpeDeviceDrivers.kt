package com.example.noc.adapters

import com.example.core.security.ProductionReadOnlyGuard
import com.example.noc.contracts.CompanyApiOutcome
import com.example.noc.contracts.MikroTikProtocolKind
import com.example.noc.contracts.RouterOsCredentialHandle
import com.example.noc.model.CpeCredentialFamily
import com.example.noc.transport.DeviceTransport
import com.example.noc.transport.TransportSockets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.EOFException
import java.net.Socket
import java.net.URLEncoder

/**
 * Phase 7B.4 — read-only subscriber-device (CPE/ONT) web drivers.
 *
 * Clean-room implementations of the documented original service flows
 * (Huawei ONT token login + opticinfo, ZTE session optical page, Ubiquiti
 * airOS form login + status, Tenda form login + getStatus, TP-Link legacy
 * CGI login + status, MikroTik binary API identity). Every driver makes
 * exactly ONE authentication attempt with the single explicitly-authorized
 * credential the caller resolved — there is no credential cycling/fallback,
 * so repeated use cannot cause device lockouts from automation.
 *
 * Auth failure is a distinct outcome (never folded into packet loss).
 * TP-Link Archer RSA-encrypted login is reported Unsupported rather than faked.
 */
sealed class CpeReadOutcome {
    data class Success(
        val fields: Map<String, String>,
        val rxDbm: Double? = null,
        val signalDbm: Int? = null,
        val summary: String = ""
    ) : CpeReadOutcome()
    data class AuthFailed(val reason: String) : CpeReadOutcome()
    data class Unreachable(val reason: String) : CpeReadOutcome()
    /** Phase 7B.5: socket timeout is distinct from unreachable and from measured loss. */
    data class TimedOut(val reason: String) : CpeReadOutcome()
    data class Unsupported(val reason: String) : CpeReadOutcome()
    data class Failed(val reason: String) : CpeReadOutcome()
}

/** Minimal HTTP/1.1 client over a transport-provided socket, with cookie jar. */
internal class CpeHttpSession(
    private val transport: DeviceTransport,
    private val host: String,
    private val port: Int,
    private val useTls: Boolean = false,
    private val timeoutMs: Int = 6000
) {
    data class Response(val status: Int, val headers: Map<String, String>, val body: String)

    private val cookies = linkedMapOf<String, String>()

    suspend fun request(method: String, path: String, formBody: String? = null): Response =
        withContext(Dispatchers.IO) {
            if (port !in 1..65535 || host != host.trim() ||
                ProductionReadOnlyGuard.validateProductionDeviceTarget(host, useTls).isFailure ||
                !ProductionReadOnlyGuard.allowsCpeRequest(method, path, formBody)) {
                throw java.io.IOException("CPE request denied")
            }
            val socket: Socket = TransportSockets.tcpConnector(transport)(host, port, useTls)
                ?: throw java.io.IOException("Transport ${transport.kind} cannot provide a socket for HTTP device login")
            socket.soTimeout = timeoutMs
            socket.use { sock ->
                val out = sock.getOutputStream()
                val head = buildString {
                    append("$method $path HTTP/1.1\r\n")
                    append("Host: $host:$port\r\n")
                    append("Connection: close\r\n")
                    append("User-Agent: MyServicesPro-CPE-Reader/1.0\r\n")
                    if (cookies.isNotEmpty()) append("Cookie: ${cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }}\r\n")
                    if (formBody != null) {
                        append("Content-Type: application/x-www-form-urlencoded\r\n")
                        append("Content-Length: ${formBody.toByteArray(Charsets.UTF_8).size}\r\n")
                    }
                    append("\r\n")
                }
                out.write(head.toByteArray(Charsets.UTF_8))
                if (formBody != null) out.write(formBody.toByteArray(Charsets.UTF_8))
                out.flush()
                readResponse(sock)
            }
        }

    private fun readResponse(sock: Socket): Response {
        val inp = BufferedInputStream(sock.getInputStream())
        val headerLines = mutableListOf<String>()
        var line: String?
        while (true) {
            line = readLine(inp) ?: throw EOFException("No HTTP response from $host")
            if (line.isEmpty()) break
            headerLines.add(line)
        }
        val status = headerLines.firstOrNull()?.split(" ")?.getOrNull(1)?.toIntOrNull() ?: 0
        val headers = mutableMapOf<String, String>()
        headerLines.drop(1).forEach { l ->
            val idx = l.indexOf(':')
            if (idx > 0) {
                val k = l.substring(0, idx).trim().lowercase()
                val v = l.substring(idx + 1).trim()
                headers[k] = v
                if (k == "set-cookie") {
                    val pair = v.substringBefore(';').trim()
                    val eq = pair.indexOf('=')
                    if (eq > 0) cookies[pair.substring(0, eq).trim()] = pair.substring(eq + 1).trim()
                }
            }
        }
        val bodyBytes: ByteArray = when {
            headers["transfer-encoding"]?.contains("chunked", true) == true -> readChunked(inp)
            headers.containsKey("content-length") -> {
                val len = headers["content-length"]!!.toIntOrNull() ?: 0
                inp.readNBytes(len)
            }
            else -> inp.readBytes()
        }
        return Response(status, headers, bodyBytes.toString(Charsets.UTF_8))
    }

    private fun readLine(inp: BufferedInputStream): String? {
        val sb = StringBuilder()
        var prev = -1
        while (true) {
            val b = inp.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (prev == '\r'.code && b == '\n'.code) {
                sb.deleteCharAt(sb.length - 1)
                return sb.toString()
            }
            sb.append(b.toChar()); prev = b
        }
    }

    private fun readChunked(inp: BufferedInputStream): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        while (true) {
            val sizeLine = readLine(inp) ?: break
            val size = sizeLine.trim().substringBefore(';').toIntOrNull(16) ?: 0
            if (size == 0) { readLine(inp); break }
            out.write(inp.readNBytes(size))
            readLine(inp) // trailing CRLF
        }
        return out.toByteArray()
    }

    fun form(vararg pairs: Pair<String, String>): String =
        pairs.joinToString("&") { (k, v) -> "${enc(k)}=${enc(v)}" }

    private fun enc(v: String): String = URLEncoder.encode(v, "UTF-8")

    // Cookie access for drivers (session tokens)
    fun cookie(name: String): String? = cookies[name]
    fun putCookie(name: String, value: String) { cookies[name] = value }
}

private fun sanitizeReason(raw: String, vararg secrets: String?): String {
    var out = raw.replace('\n', ' ').replace('\r', ' ')
    secrets.forEach { s -> if (!s.isNullOrBlank()) out = out.replace(s, "***") }
    out = Regex("(?i)(password|passwd|secret|token|community)\\s*[:=]\\s*\\S+").replace(out, "$1=***")
    return out.take(160)
}

private fun parseRxDbm(body: String): Double? {
    val patterns = listOf(
        // 7B.5 fix: [^0-9-] class forces the capture to start at the actual number
        // (the previous [^<]{0,40} could backtrack into the digits, yielding 1.25 for -21.25).
        Regex("(?i)(?:rxpwr|rxPower|rx_power)[^0-9-]{0,10}(-?\\d{1,3}\\.\\d+)"),
        Regex("(?i)optical[^0-9-]{0,40}(-?\\d{1,3}\\.\\d+)\\s*dBm"),
        Regex("(-?\\d{1,3}\\.\\d+)\\s*(?:dBm)", RegexOption.IGNORE_CASE)
    )
    for (p in patterns) p.find(body)?.let { return it.groupValues[1].toDoubleOrNull() }
    return null
}

private fun parseSignalDbm(body: String): Int? {
    val patterns = listOf(
        Regex("(?i)\"(?:signal|rssi|signalStrength)\"\\s*:\\s*(-?\\d{1,3})"),
        Regex("(?i)(?:signal|rssi)[^0-9-]{0,20}(-?\\d{1,3})\\s*dBm?", RegexOption.IGNORE_CASE)
    )
    for (p in patterns) p.find(body)?.let { return it.groupValues[1].toIntOrNull() }
    return null
}

/** Single-attempt read-only dispatch. Caller must have explicitly authorized (profileId, target). */
object CpeDeviceDrivers {

    suspend fun readDevice(
        family: CpeCredentialFamily,
        transport: DeviceTransport,
        host: String,
        port: Int,
        username: String,
        secret: String
    ): CpeReadOutcome {
        if (host.isBlank()) return CpeReadOutcome.Failed("Empty target host")
        return try {
            when (family) {
                CpeCredentialFamily.ONT_HUAWEI_ZTE -> HuaweiOntDriver.read(transport, host, port, username, secret)
                CpeCredentialFamily.UBIQUITI -> UbiquitiAirOsDriver.read(transport, host, port, username, secret)
                CpeCredentialFamily.TPLINK_LEGACY -> TpLinkLegacyDriver.read(transport, host, port, username, secret)
                CpeCredentialFamily.TPLINK_ARCHER_TENDA -> TendaDriver.read(transport, host, port, secret)
                CpeCredentialFamily.MIKROTIK_CPE -> MikroTikCpeDriver.read(transport, host, port, username, secret)
            }
        } catch (e: java.net.SocketTimeoutException) {
            CpeReadOutcome.TimedOut(sanitizeReason(e.message ?: "device did not answer in time", secret))
        } catch (e: java.io.IOException) {
            CpeReadOutcome.Unreachable(sanitizeReason(e.message ?: "connect failed", secret))
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            CpeReadOutcome.Failed(sanitizeReason(e.message ?: e.javaClass.simpleName, secret))
        }
    }
}

private object HuaweiOntDriver {
    suspend fun read(transport: DeviceTransport, host: String, port: Int, user: String, secret: String): CpeReadOutcome {
        // Evidence (huawei_ont_service): devices are addressed https:// :443 as well as http:// :80.
        val s = CpeHttpSession(transport, host, port, useTls = port == 443)
        // 1) Documented token pre-fetch (rand count / login page carries onttoken).
        val pre = s.request("GET", "/asp/GetRandCount.asp")
        if (pre.status !in 200..399) return CpeReadOutcome.Unreachable("Huawei pre-login HTTP ${pre.status}")
        val token = Regex("(?i)name=[\"']onttoken[\"'][^>]*value=[\"']([0-9a-fA-F]+)[\"']").find(pre.body)?.groupValues?.get(1)
            ?: Regex("[0-9a-fA-F]{16,}").find(pre.body)?.groupValues?.get(0)
            ?: Regex("(?i)onttoken[^0-9a-fA-F]*([0-9a-fA-F]{8,})").find(pre.body)?.groupValues?.get(1).orEmpty()
        // Evidence: login request carries Cookie body:Language:english:id=-1 plus the
        // UserName=/&PassWord=/&x.X_HW_Token= form fields (huawei_ont_service strings).
        s.putCookie("body:Language:english:id", "-1")
        // 2) Single login attempt with the explicitly selected credential.
        val login = s.request("POST", "/login.cgi", s.form("UserName" to user, "PassWord" to secret, "onttoken" to token, "x.X_HW_Token" to token))
        val sid = s.cookie("sid")
        val loginLooksFailed = login.status == 401 || login.body.contains("login", true) && sid == null && !login.body.contains("optic", true)
        if (sid == null && loginLooksFailed) {
            return CpeReadOutcome.AuthFailed("Huawei ONT login rejected (sid cookie absent)")
        }
        // 3) Read-only optical info page.
        val info = s.request("GET", "/html/amp/opticinfo/opticinfo.asp")
        if (info.status == 401 || info.body.contains("/login", true) && parseRxDbm(info.body) == null) {
            return CpeReadOutcome.AuthFailed("Huawei ONT session not authenticated for opticinfo")
        }
        // Evidence parse sources: stOpticInfo("..","..","..","..","..") and stSendStatus("..").
        // Arg semantics are not labeled in evidence, so args are surfaced neutrally;
        // rxDbm is taken only from a dBm-suffixed arg or a plausible negative decimal arg.
        val opticArgs = Regex("(?i)new stOpticInfo\\s*\\(\\s*\"([^\"]*)\"\\s*,\\s*\"([^\"]*)\"\\s*,\\s*\"([^\"]*)\"\\s*,\\s*\"([^\"]*)\"\\s*,\\s*\"([^\"]*)\"")
            .find(info.body)?.let { m -> (1..5).map { m.groupValues[it] } }
        val sendStatus = Regex("(?i)new stSendStatus\\s*\\(\\s*\"([^\"]*)\"").find(info.body)?.groupValues?.get(1)
        val rxFromArgs = opticArgs?.let { args ->
            // Prefer an explicit dBm-suffixed arg; otherwise a negative decimal in
            // the plausible RX window (temperature/voltage args are positive).
            args.firstNotNullOfOrNull { arg ->
                Regex("(-?\\d{1,3}\\.\\d+)\\s*dBm", RegexOption.IGNORE_CASE).find(arg)?.groupValues?.get(1)?.toDoubleOrNull()
            } ?: args.firstNotNullOfOrNull { arg ->
                arg.trim().toDoubleOrNull()?.takeIf { it in -40.0..-1.0 }
            }
        }
        val rx = parseRxDbm(info.body) ?: rxFromArgs
        return CpeReadOutcome.Success(
            fields = buildMap {
                put("httpStatus", info.status.toString())
                opticArgs?.let { put("opticInfo", it.joinToString(" | ")) }
                if (!sendStatus.isNullOrBlank()) put("sendStatus", sendStatus)
            },
            rxDbm = rx,
            summary = rx?.let { "Huawei ONT RX ${it} dBm" } ?: "Huawei ONT opticinfo fetched (no RX value parsed)"
        )
    }
}

private object UbiquitiAirOsDriver {
    suspend fun read(transport: DeviceTransport, host: String, port: Int, user: String, secret: String): CpeReadOutcome {
        val s = CpeHttpSession(transport, host, port, useTls = port == 443)
        val login = s.request("POST", "/login.cgi", s.form("username" to user, "password" to secret))
        val authed = s.cookie("SESSIONID") != null || s.cookie("ubnt_runtime") != null || login.status in 300..399
        if (!authed || login.body.contains("Invalid credentials", true)) {
            return CpeReadOutcome.AuthFailed("Ubiquiti airOS login rejected")
        }
        val st = s.request("GET", "/index.cgi?uri=/status.cgi")
        if (st.status == 401) return CpeReadOutcome.AuthFailed("Ubiquiti session expired after login")
        val sig = parseSignalDbm(st.body)
        val ssid = Regex("(?i)\"ssid\"\\s*:\\s*\"([^\"]+)\"").find(st.body)?.groupValues?.get(1)
        // Evidence-confirmed airOS status keys (ubnt_api strings): ccq / tx_ccq /
        // fwVersion|firmwareVersion / uptime. Parsed defensively; absent keys are omitted.
        fun jsonStr(key: String): String? =
            Regex("(?i)\"$key\"\\s*:\\s*\"([^\"]+)\"").find(st.body)?.groupValues?.get(1)
        fun jsonNum(key: String): String? =
            Regex("(?i)\"$key\"\\s*:\\s*(-?[0-9]+(?:\\.[0-9]+)?)").find(st.body)?.groupValues?.get(1)
        return CpeReadOutcome.Success(
            fields = buildMap {
                ssid?.let { put("ssid", it) }
                put("httpStatus", st.status.toString())
                jsonNum("ccq")?.let { put("ccq", it) }
                jsonNum("tx_ccq")?.let { put("txCcq", it) }
                (jsonStr("fwVersion") ?: jsonStr("firmwareVersion"))?.let { put("firmware", it) }
                jsonNum("uptime")?.let { put("uptime", it) }
            },
            signalDbm = sig,
            summary = sig?.let { "Ubiquiti signal ${it} dBm" } ?: "Ubiquiti airOS status fetched"
        )
    }
}

private object TendaDriver {
    suspend fun read(transport: DeviceTransport, host: String, port: Int, secret: String): CpeReadOutcome {
        val s = CpeHttpSession(transport, host, port, useTls = port == 443)
        s.request("GET", "/login.html")
        val login = s.request("POST", "/login/Auth", s.form("password" to secret))
        if (login.status == 401 || login.body.contains("\"errCode\":1", true) || login.body.contains("login failed", true)) {
            return CpeReadOutcome.AuthFailed("Tenda login rejected")
        }
        val st = s.request("GET", "/goform/getStatus?random=${System.currentTimeMillis() % 100000}")
        if (st.status == 401) return CpeReadOutcome.AuthFailed("Tenda session not authenticated")
        // Evidence (tenda_service): read-only /goform/getWifi?random=&modules=wifiBasicCfg
        // exposes wifiSSID / wifiSSID_5G / wifiEn[_5G] / wifiSecurityMode[_5G].
        // The Wi-Fi password fields (wifiPwd[_5G]) present in that payload are
        // deliberately NEVER parsed or surfaced by this read-only driver.
        val wifi = runCatching {
            s.request("GET", "/goform/getWifi?random=${System.currentTimeMillis() % 100000}&modules=wifiBasicCfg")
        }.getOrNull()
        fun wifiStr(key: String): String? =
            wifi?.let { Regex("(?i)\"$key\"\\s*:\\s*\"([^\"]*)\"").find(it.body)?.groupValues?.get(1) }
        val sig = parseSignalDbm(st.body)
        val ssid = Regex("(?i)\"(?:ssid|wifiSSID)\"\\s*:\\s*\"([^\"]+)\"").find(st.body)?.groupValues?.get(1)
            ?: wifiStr("wifiSSID")
        return CpeReadOutcome.Success(
            fields = buildMap {
                ssid?.let { put("ssid", it) }
                put("httpStatus", st.status.toString())
                wifiStr("wifiSSID_5G")?.takeIf { it.isNotBlank() }?.let { put("ssid5g", it) }
                wifiStr("wifiEn")?.let { put("wifiEnabled", it) }
                wifiStr("wifiEn_5G")?.let { put("wifiEnabled5g", it) }
                wifiStr("wifiSecurityMode")?.let { put("security", it) }
                wifiStr("wifiSecurityMode_5G")?.let { put("security5g", it) }
            },
            signalDbm = sig,
            summary = sig?.let { "Tenda signal ${it} dBm" } ?: "Tenda status fetched"
        )
    }
}

private object TpLinkLegacyDriver {
    suspend fun read(transport: DeviceTransport, host: String, port: Int, user: String, secret: String): CpeReadOutcome {
        val s = CpeHttpSession(transport, host, port, useTls = port == 443)
        val login = s.request("POST", "/userRpm/LoginRpm.htm", s.form("Username" to user, "Password" to secret, "Save" to "Login"))
        val stok = s.cookie("tpSocialIcon") ?: s.cookie("Cookie") ?: login.headers["set-cookie"]
        val st = s.request("GET", "/userRpm/StatusRpm.htm")
        if (st.status == 401 || (st.body.contains("password", true) && stok == null && !st.body.contains("Uptime", true))) {
            return CpeReadOutcome.AuthFailed("TP-Link legacy login rejected")
        }
        val uptime = Regex("(?i)Uptime[^0-9A-Za-z]{0,20}([0-9][^<]{0,40})").find(st.body)?.groupValues?.get(1)?.trim()
        val sig = parseSignalDbm(st.body)
        return CpeReadOutcome.Success(
            fields = buildMap { uptime?.let { put("uptime", it) }; put("httpStatus", st.status.toString()) },
            signalDbm = sig,
            summary = uptime?.let { "TP-Link uptime $it" } ?: "TP-Link legacy status fetched"
        )
    }
}

private object MikroTikCpeDriver {
    suspend fun read(transport: DeviceTransport, host: String, port: Int, user: String, secret: String): CpeReadOutcome {
        val tls = port == 8729
        val kind = if (tls) MikroTikProtocolKind.BINARY_API_TLS_8729 else MikroTikProtocolKind.BINARY_API_8728
        val channel = MikroTikBinaryApiChannel(kind, socketConnector = TransportSockets.tcpConnector(transport))
        val handle = RouterOsCredentialHandle(host, port, kind, user, true)
        return when (val out = channel.readSystemIdentity(handle, secret)) {
            is CompanyApiOutcome.Success -> CpeReadOutcome.Success(
                fields = mapOf(
                    "identity" to out.data.identityName,
                    "board" to out.data.boardName,
                    "version" to out.data.routerOsVersion
                ),
                summary = "MikroTik ${out.data.identityName} ${out.data.routerOsVersion}"
            )
            is CompanyApiOutcome.Unauthorized -> CpeReadOutcome.AuthFailed("MikroTik API authentication failed")
            is CompanyApiOutcome.Unconfigured -> CpeReadOutcome.Unsupported(sanitizeReason(out.reason, secret))
            is CompanyApiOutcome.TransportFailure ->
                if (out.cause.contains("timed out", true) || out.cause.contains("timeout", true)) {
                    CpeReadOutcome.TimedOut(sanitizeReason(out.cause, secret))
                } else {
                    CpeReadOutcome.Unreachable(sanitizeReason(out.cause, secret))
                }
            else -> CpeReadOutcome.Failed("MikroTik API read failed (${out.javaClass.simpleName})")
        }
    }
}

/** ZTE ONT read-only optical fetch (documented session flow), used when vendor preference is ZTE. */
object ZteOntDriver {
    suspend fun readOptical(transport: DeviceTransport, host: String, port: Int, user: String, secret: String): CpeReadOutcome {
        val s = CpeHttpSession(transport, host, port, useTls = port == 443)
        val start = s.request("GET", "/start.ghtml")
        if (start.status !in 200..399) return CpeReadOutcome.Unreachable("ZTE start page HTTP ${start.status}")
        val token = Regex("(?i)name=[\"']sessionid[\"'][^>]*value=[\"']([^\"']+)[\"']").find(start.body)?.groupValues?.get(1)
            ?: s.cookie("sessionid") ?: ""
        if (token.isNotBlank()) s.putCookie("sessionid", token)
        // Single login attempt only when a login form/token flow is present.
        val login = s.request("POST", "/login.gch", s.form("username" to user, "password" to secret, "sessionid" to token, "action" to "login"))
        if (login.status == 401) return CpeReadOutcome.AuthFailed("ZTE ONT login rejected")
        val page = s.request("GET", "/getpage.gch?pid=1002&nextpage=html/amp/opticinfo.asp")
        if (page.status == 401) return CpeReadOutcome.AuthFailed("ZTE ONT session not authenticated")
        val rx = parseRxDbm(page.body)
        return CpeReadOutcome.Success(
            fields = mapOf("httpStatus" to page.status.toString()),
            rxDbm = rx,
            summary = rx?.let { "ZTE ONT RX ${it} dBm" } ?: "ZTE ONT page fetched (no RX value parsed)"
        )
    }
}
