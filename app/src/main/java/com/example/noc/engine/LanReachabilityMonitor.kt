package com.example.noc.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import com.example.noc.contracts.NetworkReachabilitySnapshot
import com.example.noc.contracts.SpecProvenance
import com.example.noc.contracts.TransportMode
import com.example.noc.contracts.VpnTransportController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address

/**
 * Runtime LAN & VPN reachability detector backed by Android ConnectivityManager & LinkProperties.
 * Evaluates whether the device is on a matching private management LAN, inside an active system VPN tunnel,
 * on cellular/external Wi-Fi outside target subnets (OUTSIDE_NETWORK_UNROUTED), or disconnected (UNKNOWN).
 *
 * RE-02 fallback timer (vpnFallbackWindowMinutes) stays null/unassigned until reverse-engineering confirms it.
 */
class LanReachabilityMonitor(
    context: Context? = null
) : VpnTransportController {

    private val connectivityManager = context?.applicationContext?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val _reachability = MutableStateFlow(NetworkReachabilitySnapshot())
    override val reachability: StateFlow<NetworkReachabilitySnapshot> = _reachability.asStateFlow()

    private var lastKnownSubnets: List<String> = emptyList()
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override suspend fun evaluateNetworkPath(targetSubnets: List<String>): NetworkReachabilitySnapshot {
        lastKnownSubnets = targetSubnets.filter { it.isNotBlank() }.distinct()
        val snap = inspectCurrentSystemNetwork(lastKnownSubnets)
        _reachability.value = snap
        return snap
    }

    override suspend fun requestVpnPipeStart(siteId: String): Result<Unit> =
        Result.failure(
            UnsupportedOperationException(
                "RE-02: In-app WireGuard pipe control is not yet provisioned; start WireGuard/L2TP via Android VPN settings."
            )
        )

    override suspend fun requestVpnPipeStop(): Result<Unit> =
        Result.failure(
            UnsupportedOperationException("No in-app VPN tunnel session is managed directly.")
        )

    fun startObserving(targetSubnetsProvider: () -> List<String>) {
        val cm = connectivityManager ?: return
        if (networkCallback != null) return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                lastKnownSubnets = targetSubnetsProvider()
                _reachability.value = inspectCurrentSystemNetwork(lastKnownSubnets)
            }

            override fun onLost(network: Network) {
                lastKnownSubnets = targetSubnetsProvider()
                _reachability.value = inspectCurrentSystemNetwork(lastKnownSubnets)
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                lastKnownSubnets = targetSubnetsProvider()
                _reachability.value = inspectCurrentSystemNetwork(lastKnownSubnets)
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                lastKnownSubnets = targetSubnetsProvider()
                _reachability.value = inspectCurrentSystemNetwork(lastKnownSubnets)
            }
        }
        runCatching {
            cm.registerDefaultNetworkCallback(cb)
            networkCallback = cb
        }
        _reachability.value = inspectCurrentSystemNetwork(targetSubnetsProvider())
    }

    fun stopObserving() {
        val cm = connectivityManager ?: return
        val cb = networkCallback ?: return
        runCatching { cm.unregisterNetworkCallback(cb) }
        networkCallback = null
    }

    private fun inspectCurrentSystemNetwork(targetSubnets: List<String>): NetworkReachabilitySnapshot {
        val cm = connectivityManager ?: return NetworkReachabilitySnapshot(
            mode = TransportMode.UNKNOWN,
            provenance = SpecProvenance.CONFIRMED_LOCAL_RUNTIME
        )

        val activeNet = cm.activeNetwork
        val caps = activeNet?.let { cm.getNetworkCapabilities(it) }
        val linkProps = activeNet?.let { cm.getLinkProperties(it) }

        @Suppress("DEPRECATION")
        val allNetworks = runCatching { cm.allNetworks.toList() }.getOrElse { emptyList() }
        val hasVpnTransport = (caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) ||
            allNetworks.any { net ->
                cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
            }
        val hasLanTransport = caps != null && (
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            )
        val hasCellular = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true

        val localIpv4s = buildList {
            linkProps?.linkAddresses?.forEach { la ->
                val addr = la.address
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    addr.hostAddress?.let { add(it) }
                }
            }
            allNetworks.forEach { net ->
                cm.getLinkProperties(net)?.linkAddresses?.forEach { la ->
                    val addr = la.address
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        addr.hostAddress?.let { add(it) }
                    }
                }
            }
        }.distinct()

        return classifyReachability(
            hasNetwork = activeNet != null && caps != null,
            hasVpnTransport = hasVpnTransport,
            hasLanTransport = hasLanTransport,
            hasCellularTransport = hasCellular,
            localIpv4Addresses = localIpv4s,
            targetSubnetsOrHosts = targetSubnets
        )
    }

    companion object {
        fun classifyReachability(
            hasNetwork: Boolean,
            hasVpnTransport: Boolean,
            hasLanTransport: Boolean,
            hasCellularTransport: Boolean,
            localIpv4Addresses: List<String>,
            targetSubnetsOrHosts: List<String>,
            activeProbeCount: Int = 0
        ): NetworkReachabilitySnapshot {
            if (!hasNetwork && !hasVpnTransport) {
                return NetworkReachabilitySnapshot(
                    mode = TransportMode.UNKNOWN,
                    isInsideTargetSubnet = false,
                    activeVpnInterfaceDetected = false,
                    activeProbeDeviceCount = activeProbeCount,
                    autoReturnToLanSupported = false,
                    vpnFallbackWindowMinutes = null,
                    provenance = SpecProvenance.CONFIRMED_LOCAL_RUNTIME
                )
            }

            val cleanTargets = targetSubnetsOrHosts.filter { it.isNotBlank() }
            val insideTargetSubnet = cleanTargets.isNotEmpty() && localIpv4Addresses.any { localIp ->
                isPrivateLanIp(localIp) && cleanTargets.any { target ->
                    matchesTargetCidrOrPrefix(localIp, target)
                }
            }

            val mode = when {
                hasVpnTransport -> TransportMode.VPN_TUNNEL
                hasLanTransport && insideTargetSubnet -> TransportMode.DIRECT_LAN
                hasLanTransport && cleanTargets.isEmpty() && localIpv4Addresses.any(::isPrivateLanIp) -> TransportMode.DIRECT_LAN
                hasCellularTransport || hasLanTransport -> TransportMode.OUTSIDE_NETWORK_UNROUTED
                else -> TransportMode.UNKNOWN
            }

            return NetworkReachabilitySnapshot(
                mode = mode,
                isInsideTargetSubnet = insideTargetSubnet,
                activeVpnInterfaceDetected = hasVpnTransport,
                activeProbeDeviceCount = activeProbeCount,
                autoReturnToLanSupported = false,
                vpnFallbackWindowMinutes = null, // RE-02/RE-09 awaiting Blutter confirmation
                provenance = SpecProvenance.CONFIRMED_LOCAL_RUNTIME,
                detectedAtMillis = System.currentTimeMillis()
            )
        }

        fun extractTargetsFromIps(ipAddresses: List<String>, extraCidrs: List<String> = emptyList()): List<String> {
            val inferredSubnets = ipAddresses.mapNotNull { ip ->
                val parts = ip.trim().split(".")
                if (parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }) {
                    "${parts[0]}.${parts[1]}.${parts[2]}.0/24"
                } else null
            }
            return (extraCidrs + inferredSubnets).filter { it.isNotBlank() }.distinct()
        }

        private fun isPrivateLanIp(ip: String): Boolean {
            val v = ipv4ToLong(ip) ?: return false
            val p10 = ipv4ToLong("10.0.0.0")!! to ipv4ToLong("10.255.255.255")!!
            val p172 = ipv4ToLong("172.16.0.0")!! to ipv4ToLong("172.31.255.255")!!
            val p192 = ipv4ToLong("192.168.0.0")!! to ipv4ToLong("192.168.255.255")!!
            val cgnat = ipv4ToLong("100.64.0.0")!! to ipv4ToLong("100.127.255.255")!!
            return (v in p10.first..p10.second) ||
                (v in p172.first..p172.second) ||
                (v in p192.first..p192.second) ||
                (v in cgnat.first..cgnat.second)
        }

        fun matchesTargetCidrOrPrefix(localIp: String, target: String): Boolean {
            val localVal = ipv4ToLong(localIp) ?: return false
            val clean = target.trim()
            if (clean.contains("/")) {
                val base = clean.substringBefore("/")
                val prefixLen = clean.substringAfter("/").toIntOrNull()?.coerceIn(0, 32) ?: return false
                val baseVal = ipv4ToLong(base) ?: return false
                val mask = if (prefixLen == 0) 0L else (-1L shl (32 - prefixLen)) and 0xFFFFFFFFL
                return (localVal and mask) == (baseVal and mask)
            }
            val targetVal = ipv4ToLong(clean) ?: return false
            val mask24 = 0xFFFFFF00L
            return (localVal and mask24) == (targetVal and mask24)
        }

        private fun ipv4ToLong(ip: String): Long? {
            val parts = ip.trim().split(".")
            if (parts.size != 4) return null
            var out = 0L
            for (p in parts) {
                val n = p.toIntOrNull() ?: return null
                if (n !in 0..255) return null
                out = (out shl 8) or n.toLong()
            }
            return out
        }
    }
}
