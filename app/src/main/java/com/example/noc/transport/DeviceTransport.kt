package com.example.noc.transport

import com.example.core.security.ProductionReadOnlyGuard
import com.example.noc.adapters.ManagementAccessGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** Phase 7A unified transport. Clean-room design; no MyServices infra/endpoints. */
enum class ConnectivityState(val labelEn: String, val labelAr: String) {
    UNMEASURED("Unmeasured", "غير مقاس"),
    MEASURED("Measured", "مقاس مباشرة"),
    CACHED("Cached", "مخزّن مؤقتاً"),
    STALE("Stale", "قديم"),
    UNREACHABLE("Unreachable", "غير قابل للوصول"),
    TIMEOUT("Timeout", "انتهت المهلة"),
    AUTH_FAILED("Authentication failed", "فشل المصادقة"),
    UNSUPPORTED("Unsupported", "غير مدعوم")
}

data class OutageAssessment(
    val state: ConnectivityState,
    val isPhysicalOutageConfirmed: Boolean,
    val summaryEn: String,
    val consecutiveFailures: Int = 0
) {
    companion object {
        /**
         * Phase 7B.1 correction: repeated UNREACHABLE results alone NEVER prove a physical
         * device failure (route/filtering/power/IP changes can all mimic it). Confirmation
         * requires independent corroboration (parent/agent evidence, physical sighting, or a
         * verified on-LAN route plus corroboratingParent flag from the caller).
         */
        fun assess(
            state: ConnectivityState,
            consecutiveFailures: Int,
            routeVerified: Boolean,
            corroboratedByParentOrAgent: Boolean = false
        ): OutageAssessment {
            val confirmed = state == ConnectivityState.UNREACHABLE && routeVerified &&
                consecutiveFailures >= 2 && corroboratedByParentOrAgent
            val summary = when {
                confirmed -> "Outage corroborated: repeated unreachable on verified route + parent/agent evidence."
                state == ConnectivityState.TIMEOUT -> "Timeout only - not an outage (slow/filtered/wrong route possible)."
                state == ConnectivityState.AUTH_FAILED -> "Authentication failed - check credentials/community. Not an outage."
                state == ConnectivityState.UNSUPPORTED -> "Unsupported vendor/protocol path. Not an outage."
                state == ConnectivityState.UNMEASURED -> "Not yet measured on the selected route."
                state == ConnectivityState.CACHED -> "Last measured value served from cache."
                state == ConnectivityState.STALE -> "Last measurement is stale; re-probe before judging."
                state == ConnectivityState.UNREACHABLE && consecutiveFailures >= 2 ->
                    "Repeated unreachable on this route - suspected only; does NOT prove physical failure without corroboration."
                state == ConnectivityState.UNREACHABLE -> "Unreachable on this route (first failure) - re-probe; not an outage."
                else -> "Measured reachable."
            }
            return OutageAssessment(state, confirmed, summary, consecutiveFailures)
        }
    }
}

enum class TransportKind { DIRECT, RELAY_HTTP, RELAY_WS, LOOPBACK_FIXTURE, DISABLED }

sealed interface ProbeOutcome {
    val state: ConnectivityState
    val latencyMs: Long
    data class TcpConnected(override val latencyMs: Long) : ProbeOutcome {
        override val state: ConnectivityState = ConnectivityState.MEASURED
    }
    data class UdpReplied(val bytes: ByteArray, override val latencyMs: Long) : ProbeOutcome {
        override val state: ConnectivityState = ConnectivityState.MEASURED
        override fun equals(other: Any?): Boolean =
            other is UdpReplied && bytes.contentEquals(other.bytes) && latencyMs == other.latencyMs
        override fun hashCode(): Int = 31 * bytes.contentHashCode() + latencyMs.hashCode()
    }
    data class Failed(
        override val state: ConnectivityState,
        val reason: String,
        override val latencyMs: Long = 0L
    ) : ProbeOutcome
}

/** Full HTTP response carried over a transport (Phase 7B.2: REST lifecycle).
 *  Null from [DeviceTransport.httpExchange] means this transport cannot carry a
 *  request/response body exchange (e.g. disabled); callers must fail closed. */
data class HttpExchangeOutcome(val statusCode: Int, val body: String, val latencyMs: Long)

interface DeviceTransport {
    val kind: TransportKind
    suspend fun tcpConnect(host: String, port: Int, timeoutMs: Int = 2000): ProbeOutcome
    suspend fun udpExchange(host: String, port: Int, payload: ByteArray, timeoutMs: Int = 2000): ProbeOutcome
    /** Open a connected byte-stream socket through this transport (RouterOS binary API, SSH).
     *  Returns null when this transport cannot provide a stream (HTTP relay channel is not a socket). */
    fun openSocket(host: String, port: Int, useTls: Boolean, timeoutMs: Int = 3500): Socket? = null
    suspend fun httpGet(
        host: String, port: Int, path: String, useHttps: Boolean,
        headers: Map<String, String> = emptyMap(), timeoutMs: Int = 3000
    ): ProbeOutcome
    /** Request/response HTTP exchange returning status + body, through this transport.
     *  Default null = unsupported (fail closed at callers that need a body, e.g. RouterOS REST). */
    suspend fun httpExchange(
        host: String, port: Int, path: String, useHttps: Boolean,
        headers: Map<String, String> = emptyMap(), basicAuth: String? = null, timeoutMs: Int = 4000
    ): HttpExchangeOutcome? = null
}

object DeviceAddressPolicy {
    fun isPrivateV4(host: String): Boolean {
        val clean = host.trim()
        if (ManagementAccessGuard.isPrivateOrWireGuardIp(clean)) return true
        val p = clean.split(".")
        if (p.size != 4 || p.any { it.toIntOrNull() !in 0..255 }) return false
        val a = p[0].toInt(); val b = p[1].toInt()
        return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 100 && b in 64..127)
    }
    fun isLoopback(host: String): Boolean = host.trim() == "127.0.0.1" || host.trim().equals("localhost", true)
    fun guardDirect(host: String, useHttpsOrTunnel: Boolean): Result<String> =
        ProductionReadOnlyGuard.validateProductionDeviceTarget(host, useHttpsOrTunnel)
}

class DirectDeviceTransport(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS).readTimeout(4, TimeUnit.SECONDS).build()
) : DeviceTransport {
    override val kind: TransportKind = TransportKind.DIRECT

    override suspend fun httpExchange(
        host: String, port: Int, path: String, useHttps: Boolean,
        headers: Map<String, String>, basicAuth: String?, timeoutMs: Int
    ): HttpExchangeOutcome? = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val scheme = if (useHttps) "https" else "http"
        if (!ProductionReadOnlyGuard.allowsResource(path)) return@withContext null
        val reqBuilder = Request.Builder().url("$scheme://${host.trim()}:$port$path")
        headers.forEach { (k, v) -> reqBuilder.header(k, v) }
        if (!basicAuth.isNullOrBlank()) {
            val parts = basicAuth.split(":", limit = 2)
            reqBuilder.header("Authorization", Credentials.basic(parts.getOrElse(0) { "" }, parts.getOrElse(1) { "" }))
        }
        if (DeviceAddressPolicy.guardDirect(host, useHttps).isFailure) return@withContext null
        val request = reqBuilder.build()
        if (!ProductionReadOnlyGuard.isReadOnlyHttpMethod(request.method)) return@withContext null
        val resp = httpClient.newBuilder().followRedirects(false).followSslRedirects(false).build()
            .newCall(request).execute()
        resp.use { HttpExchangeOutcome(it.code, it.body?.string().orEmpty(), System.currentTimeMillis() - start) }
    }

    override fun openSocket(host: String, port: Int, useTls: Boolean, timeoutMs: Int): Socket? {
        if (port !in 1..65535 || DeviceAddressPolicy.guardDirect(host, useTls).isFailure) return null
        val sock = if (useTls) javax.net.ssl.SSLSocketFactory.getDefault().createSocket()
            else Socket()
        if (sock is javax.net.ssl.SSLSocket) {
            sock.sslParameters = sock.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
        }
        sock.connect(InetSocketAddress(host.trim(), port), timeoutMs)
        return sock
    }

    override suspend fun tcpConnect(host: String, port: Int, timeoutMs: Int): ProbeOutcome =
        withContext(Dispatchers.IO) {
            val start = System.currentTimeMillis()
            if (DeviceAddressPolicy.guardDirect(host, useHttpsOrTunnel = false).isFailure) {
                return@withContext ProbeOutcome.Failed(
                    ConnectivityState.UNSUPPORTED,
                    "Direct cleartext to non-private host blocked; use relay/TLS.", 0
                )
            }
            try {
                Socket().use { it.connect(InetSocketAddress(InetAddress.getByName(host.trim()), port), timeoutMs) }
                ProbeOutcome.TcpConnected(System.currentTimeMillis() - start)
            } catch (e: SocketTimeoutException) {
                ProbeOutcome.Failed(ConnectivityState.TIMEOUT, "TCP connect timeout", System.currentTimeMillis() - start)
            } catch (e: UnknownHostException) {
                ProbeOutcome.Failed(ConnectivityState.UNREACHABLE, "Unknown host", System.currentTimeMillis() - start)
            } catch (e: Exception) {
                ProbeOutcome.Failed(ConnectivityState.UNREACHABLE, e.localizedMessage ?: "connect failed", System.currentTimeMillis() - start)
            }
        }

    override suspend fun udpExchange(host: String, port: Int, payload: ByteArray, timeoutMs: Int): ProbeOutcome =
        withContext(Dispatchers.IO) {
            val start = System.currentTimeMillis()
            if (DeviceAddressPolicy.guardDirect(host, false).isFailure || port !in 1..65535)
                return@withContext ProbeOutcome.Failed(ConnectivityState.UNSUPPORTED, "UDP target denied", 0)
            val read = com.example.noc.adapters.RealSnmpClient.authorizedPacket(host, port, payload)
                ?: return@withContext ProbeOutcome.Failed(ConnectivityState.UNSUPPORTED, "Unverified UDP packet", 0)
            try {
                DatagramSocket().use { s ->
                    s.soTimeout = timeoutMs
                    val addr = InetAddress.getByName(host.trim())
                    s.send(DatagramPacket(read, read.size, addr, port))
                    val buf = ByteArray(65535)
                    val resp = DatagramPacket(buf, buf.size)
                    s.receive(resp)
                    ProbeOutcome.UdpReplied(resp.data.copyOf(resp.length), System.currentTimeMillis() - start)
                }
            } catch (e: java.net.SocketTimeoutException) {
                ProbeOutcome.Failed(ConnectivityState.TIMEOUT, "UDP timeout", System.currentTimeMillis() - start)
            } catch (e: Exception) {
                ProbeOutcome.Failed(ConnectivityState.UNREACHABLE, e.localizedMessage ?: "udp failed", System.currentTimeMillis() - start)
            }
        }

    override suspend fun httpGet(
        host: String, port: Int, path: String, useHttps: Boolean,
        headers: Map<String, String>, timeoutMs: Int
    ): ProbeOutcome = withContext(Dispatchers.IO) {
        val guard = DeviceAddressPolicy.guardDirect(host, useHttpsOrTunnel = useHttps)
        if (guard.isFailure) {
            return@withContext ProbeOutcome.Failed(
                ConnectivityState.UNSUPPORTED,
                guard.exceptionOrNull()?.message ?: "blocked", 0
            )
        }
        tcpConnect(host, port, timeoutMs)
    }
}

class DisabledRelayTransport(
    private val reason: String = "Relay not configured (no authorized broker). Direct LAN only."
) : DeviceTransport {
    override val kind: TransportKind = TransportKind.DISABLED
    private fun blocked() = ProbeOutcome.Failed(ConnectivityState.UNSUPPORTED, reason, 0)
    override suspend fun tcpConnect(host: String, port: Int, timeoutMs: Int): ProbeOutcome = blocked()
    override suspend fun udpExchange(host: String, port: Int, payload: ByteArray, timeoutMs: Int): ProbeOutcome = blocked()
    override suspend fun httpGet(
        host: String, port: Int, path: String, useHttps: Boolean,
        headers: Map<String, String>, timeoutMs: Int
    ): ProbeOutcome = blocked()
}

class LoopbackRelayTransport(
    private val tcpHandlers: Map<String, (ByteArray) -> ByteArray> = emptyMap(),
    private val udpHandlers: Map<String, (ByteArray) -> ByteArray> = emptyMap()
) : DeviceTransport {
    override val kind: TransportKind = TransportKind.LOOPBACK_FIXTURE
    override fun openSocket(host: String, port: Int, useTls: Boolean, timeoutMs: Int): Socket? {
        if (!DeviceAddressPolicy.isLoopback(host)) return null
        val sock = Socket()
        sock.connect(InetSocketAddress(host.trim(), port), timeoutMs)
        return sock
    }
    override suspend fun tcpConnect(host: String, port: Int, timeoutMs: Int): ProbeOutcome {
        val key = "$host:$port"
        return if (tcpHandlers.containsKey(key) || udpHandlers.containsKey(key)) ProbeOutcome.TcpConnected(1)
        else ProbeOutcome.Failed(ConnectivityState.UNREACHABLE, "loopback fixture: no handler for $key", 1)
    }
    override suspend fun udpExchange(host: String, port: Int, payload: ByteArray, timeoutMs: Int): ProbeOutcome {
        val h = udpHandlers["$host:$port"]
            ?: return ProbeOutcome.Failed(ConnectivityState.TIMEOUT, "loopback fixture: no udp handler", 1)
        return ProbeOutcome.UdpReplied(h(payload), 1)
    }
    override suspend fun httpGet(
        host: String, port: Int, path: String, useHttps: Boolean,
        headers: Map<String, String>, timeoutMs: Int
    ): ProbeOutcome = tcpConnect(host, port, timeoutMs)
}

class RoutingDeviceTransport(
    private val direct: DeviceTransport = DirectDeviceTransport(),
    private val relay: DeviceTransport = DisabledRelayTransport(),
    private val isOnTargetLan: () -> Boolean = { false }
) : DeviceTransport {
    override val kind: TransportKind get() = relay.kind
    private fun pick(host: String): DeviceTransport {
        val onLan = isOnTargetLan()
        return if (onLan && (DeviceAddressPolicy.isPrivateV4(host) || DeviceAddressPolicy.isLoopback(host))) direct
        else if (relay.kind != TransportKind.DISABLED) relay
        else if (DeviceAddressPolicy.isLoopback(host)) direct
        else relay
    }
    override fun openSocket(host: String, port: Int, useTls: Boolean, timeoutMs: Int): Socket? =
        pick(host).openSocket(host, port, useTls, timeoutMs)
    override suspend fun tcpConnect(host: String, port: Int, timeoutMs: Int): ProbeOutcome =
        pick(host).tcpConnect(host, port, timeoutMs)
    override suspend fun udpExchange(host: String, port: Int, payload: ByteArray, timeoutMs: Int): ProbeOutcome =
        pick(host).udpExchange(host, port, payload, timeoutMs)
    override suspend fun httpGet(
        host: String, port: Int, path: String, useHttps: Boolean,
        headers: Map<String, String>, timeoutMs: Int
    ): ProbeOutcome = pick(host).httpGet(host, port, path, useHttps, headers, timeoutMs)
    override suspend fun httpExchange(
        host: String, port: Int, path: String, useHttps: Boolean,
        headers: Map<String, String>, basicAuth: String?, timeoutMs: Int
    ): HttpExchangeOutcome? = pick(host).httpExchange(host, port, path, useHttps, headers, basicAuth, timeoutMs)
}

/** Bridges a [DeviceTransport] into the socket/UDP injection points of vendor clients,
 *  so protocol traffic (RouterOS binary API, SNMP, SSH) actually flows over the selected
 *  transport instead of only passing a preflight gate. */
object TransportSockets {
    fun tcpConnector(transport: DeviceTransport): (String, Int, Boolean) -> Socket =
        { host, port, useTls ->
            transport.openSocket(host, port, useTls)
                ?: throw java.io.IOException("Transport ${transport.kind} cannot provide a TCP stream socket")
        }

    fun udpExchange(transport: DeviceTransport): com.example.noc.adapters.UdpPacketExchange =
        com.example.noc.adapters.UdpPacketExchange { host, port, payload, timeoutMs ->
            when (val out = kotlinx.coroutines.runBlocking {
                transport.udpExchange(host, port, payload, timeoutMs)
            }) {
                is ProbeOutcome.UdpReplied -> out.bytes
                is ProbeOutcome.TcpConnected -> ByteArray(0)
                is ProbeOutcome.Failed -> throw java.io.IOException("UDP via ${transport.kind} failed: ${out.state} ${out.reason}")
            }
        }
}
