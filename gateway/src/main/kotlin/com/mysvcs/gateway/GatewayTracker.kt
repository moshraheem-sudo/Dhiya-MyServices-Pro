package com.mysvcs.gateway

/**
 * Gateway link states (Phase 7C.2-B). Fail-closed terminal states:
 * [UNAUTHORIZED] (bad/expired token or identity mismatch), [REVOKED]
 * (broker revoked this gateway), [CONFIG_REJECTED] (config for another
 * company). [UNCONFIGURED] and [CONFIG_STALE] are fail-closed but
 * recoverable: the link may be up, yet nothing may be forwarded.
 */
enum class GatewayLinkState {
    DISCONNECTED, CONNECTING, CONNECTED, STALE,
    UNAUTHORIZED, REVOKED, UNCONFIGURED, CONFIG_STALE, CONFIG_REJECTED, STOPPED
}

data class GatewayDevice(
    val host: String,
    val port: Int,
    val proto: String,
    /** Phase 7C.2-C; empty = derived host:port when a policy is built. */
    val deviceId: String = "",
    /** Phase 7C.2-C; empty = inherits the gateway site. */
    val siteId: String = "",
    /** Phase 7C.2-C wire operation names; empty = all read-only types. */
    val ops: Set<String> = emptySet()
)

data class GatewayConfigSnapshot(
    val gatewayId: String,
    val companyId: String,
    val label: String,
    val configVersion: Long,
    val expiresAtMs: Long,
    val devices: List<GatewayDevice>,
    val appliedAtMs: Long,
    /** Phase 7C.2-C authorization policy fields (broker-pushed, versioned with configVersion). */
    val siteId: String = "",
    val policyExpiresAtMs: Long = 0L,
    val allowedOps: Set<String> = emptySet(),
    val maxConcurrentOps: Int = 4,
    val opTimeoutMs: Long = 10_000L
)

enum class ConfigApplyResult { APPLIED, IGNORED_STALE_VERSION, REJECTED_COMPANY, REJECTED_IDENTITY }

/**
 * Pure gateway link state machine (no I/O), mirroring the app's
 * RelayConnectionTracker discipline: sticky terminal auth states,
 * age-based STALE/CONFIG_STALE decay via [tick], explicit config
 * freshness. All methods are synchronized; safe from runtime threads.
 */
class GatewayLinkTracker(
    private val expectedCompanyId: String? = null,
    private val expectedGatewayId: String? = null,
    private val staleAfterMs: Long = 45_000L,
    private val maxConfigAgeMs: Long = 30L * 60_000L
) {
    @Volatile
    var state: GatewayLinkState = GatewayLinkState.DISCONNECTED
        private set

    @Volatile
    var config: GatewayConfigSnapshot? = null
        private set

    @Volatile
    var tokenExpiresAtMs: Long = 0L
        private set

    @Volatile
    private var socketOpen = false

    @Volatile
    private var connecting = false

    @Volatile
    private var terminal: GatewayLinkState? = null

    @Volatile
    private var lastHeartbeatOkAtMs: Long = 0L

    @Synchronized
    fun onConnecting() {
        if (terminal != null) return
        connecting = true
        socketOpen = false
        state = GatewayLinkState.CONNECTING
    }

    @Synchronized
    fun onSocketOpen(nowMs: Long) {
        if (terminal != null) return
        connecting = false
        socketOpen = true
        lastHeartbeatOkAtMs = nowMs
        state = derive(nowMs)
    }

    @Synchronized
    fun onHeartbeatOk(nowMs: Long, expiresAtMs: Long) {
        if (terminal != null) return
        lastHeartbeatOkAtMs = nowMs
        if (expiresAtMs > 0L) tokenExpiresAtMs = expiresAtMs
        state = derive(nowMs)
    }

    /** Identity check from `hello-ok`: another company's (or another gateway's)
     *  identity must fail closed (7C.2-D.4-B.2 strict identity separation). */
    @Synchronized
    fun onHelloOk(nowMs: Long, gatewayId: String?, companyId: String?, expiresAtMs: Long) {
        if (terminal != null) return
        if (expiresAtMs > 0L) tokenExpiresAtMs = expiresAtMs
        val identityMismatch = expectedGatewayId != null && gatewayId != null && gatewayId != expectedGatewayId
        if (identityMismatch || (expectedCompanyId != null && companyId != null && companyId != expectedCompanyId)) {
            terminal = GatewayLinkState.CONFIG_REJECTED
            socketOpen = false
            state = GatewayLinkState.CONFIG_REJECTED
            return
        }
        state = derive(nowMs)
    }

    @Synchronized
    fun onConfigApplied(snapshot: GatewayConfigSnapshot): ConfigApplyResult {
        val current = config
        return when {
            terminal != null -> ConfigApplyResult.IGNORED_STALE_VERSION
            expectedGatewayId != null && snapshot.gatewayId != expectedGatewayId -> {
                terminal = GatewayLinkState.CONFIG_REJECTED
                socketOpen = false
                state = GatewayLinkState.CONFIG_REJECTED
                ConfigApplyResult.REJECTED_IDENTITY
            }
            expectedCompanyId != null && snapshot.companyId != expectedCompanyId -> {
                terminal = GatewayLinkState.CONFIG_REJECTED
                socketOpen = false
                state = GatewayLinkState.CONFIG_REJECTED
                ConfigApplyResult.REJECTED_COMPANY
            }
            current != null && snapshot.configVersion < current.configVersion ->
                ConfigApplyResult.IGNORED_STALE_VERSION
            else -> {
                config = snapshot
                if (snapshot.expiresAtMs > 0L) tokenExpiresAtMs = snapshot.expiresAtMs
                if (terminal == null) state = derive(snapshot.appliedAtMs)
                ConfigApplyResult.APPLIED
            }
        }
    }

    @Synchronized
    fun onUnauthorized() {
        terminal = GatewayLinkState.UNAUTHORIZED
        socketOpen = false
        connecting = false
        state = GatewayLinkState.UNAUTHORIZED
    }

    @Synchronized
    fun onRevoked() {
        terminal = GatewayLinkState.REVOKED
        socketOpen = false
        connecting = false
        state = GatewayLinkState.REVOKED
    }

    @Synchronized
    fun onTransportLost() {
        socketOpen = false
        connecting = false
        if (terminal == null) state = GatewayLinkState.DISCONNECTED
    }

    @Synchronized
    fun onStopped() {
        terminal = GatewayLinkState.STOPPED
        socketOpen = false
        connecting = false
        state = GatewayLinkState.STOPPED
    }

    fun isTerminal(): Boolean = terminal != null && terminal != GatewayLinkState.STOPPED

    /** Age-based re-derivation without network activity. Returns current state. */
    @Synchronized
    fun tick(nowMs: Long): GatewayLinkState {
        if (terminal != null) {
            state = terminal!!
            return state
        }
        state = derive(nowMs)
        return state
    }

    /** Usable = link up AND fresh valid config. Everything else fails closed. */
    fun isUsable(nowMs: Long = System.currentTimeMillis()): Boolean =
        tick(nowMs) == GatewayLinkState.CONNECTED

    private fun derive(nowMs: Long): GatewayLinkState {
        val term = terminal
        if (term != null) return term
        if (!socketOpen) return if (connecting) GatewayLinkState.CONNECTING else GatewayLinkState.DISCONNECTED
        if (tokenExpiresAtMs > 0L && nowMs >= tokenExpiresAtMs) {
            // Fail closed: an expired token must not ride a lingering socket.
            terminal = GatewayLinkState.UNAUTHORIZED
            return GatewayLinkState.UNAUTHORIZED
        }
        val cfg = config ?: return GatewayLinkState.UNCONFIGURED
        if (nowMs - cfg.appliedAtMs > maxConfigAgeMs) return GatewayLinkState.CONFIG_STALE
        if (lastHeartbeatOkAtMs > 0L && nowMs - lastHeartbeatOkAtMs > staleAfterMs) return GatewayLinkState.STALE
        return GatewayLinkState.CONNECTED
    }
}
