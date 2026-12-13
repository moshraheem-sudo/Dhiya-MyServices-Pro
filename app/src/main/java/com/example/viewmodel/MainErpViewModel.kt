package com.example.viewmodel

import com.example.core.security.ProductionReadOnlyGuard
import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.preferences.AppFontFamily
import com.example.core.preferences.AppLanguage
import com.example.core.preferences.AppPreferencesRepository
import com.example.core.preferences.DesignStyle
import com.example.core.preferences.DisplayScale
import com.example.core.preferences.PaperSize
import com.example.core.preferences.PrinterType
import com.example.core.preferences.ThemeMode
import com.example.core.preferences.UserUiPreferences
import com.example.core.utils.NetworkProbeHelper
import com.example.data.model.ActivationRequest
import com.example.data.model.AppNotification
import com.example.data.model.Company
import com.example.data.model.DeletedSubscriberDebt
import com.example.data.model.FieldTask
import com.example.data.model.FinancialTransaction
import com.example.data.model.InventoryItem
import com.example.data.model.MessageChannel
import com.example.data.model.MessageLog
import com.example.data.model.MovementType
import com.example.data.model.NetworkDevice
import com.example.data.model.NotificationCategory
import com.example.data.model.PaymentMode
import com.example.data.model.PortalSettings
import com.example.data.model.RecurringExpense
import com.example.data.model.RegisteredDevice
import com.example.data.model.SaleRecord
import com.example.data.model.ScratchCard
import com.example.data.model.ServicePackage
import com.example.data.model.SettlementRecord
import com.example.data.model.StockMovement
import com.example.data.model.Subscriber
import com.example.data.model.SubscriberStatus
import com.example.data.model.TeamMember
import com.example.data.model.TeamRole
import com.example.data.model.TransactionType
import com.example.data.model.UserAccount
import com.example.data.repository.ErpRepository
import com.example.data.repository.FinanceAndInventoryRepository
import com.example.data.repository.GuestLocalStore
import com.example.data.repository.GuestSnapshot
import com.example.data.repository.PosCartLine
import com.example.data.model.TaskStatus
import com.example.noc.adapters.FiberOltDriverRegistry
import com.example.noc.adapters.MikroTikBinaryApiChannel
import com.example.noc.adapters.MikroTikRestTransportChannel
import com.example.noc.adapters.RealSnmpClient
import com.example.noc.adapters.SnmpV3AuthConfig
import com.example.noc.contracts.CompanyApiOutcome
import com.example.noc.contracts.MikroTikProtocolKind
import com.example.noc.contracts.NetworkReachabilitySnapshot
import com.example.noc.contracts.SnmpTargetSpec
import com.example.noc.contracts.SnmpVersion
import com.example.noc.engine.AlertAndMaintenanceEngine
import com.example.noc.engine.LanReachabilityMonitor
import com.example.noc.engine.LiveNetworkProbeCoordinator
import com.example.noc.engine.MonitoringWorkScheduler
import com.example.noc.engine.NocBackupRestoreEngine
import com.example.noc.model.AlertRecord
import com.example.noc.model.AlertSeverity
import com.example.noc.model.AlertTargetType
import com.example.noc.model.BoxPortStatus
import com.example.noc.model.DataFreshness
import com.example.noc.model.DeviceInspectionRecord
import com.example.noc.model.DistributionBox
import com.example.noc.model.DistributionBoxPort
import com.example.noc.model.DistributionBoxStatus
import com.example.noc.model.FiberSplitter
import com.example.noc.model.IncidentLinkRecord
import com.example.noc.model.InspectionResult
import com.example.noc.model.MaintenanceWindow
import com.example.noc.model.ManagementProtocol
import com.example.noc.model.MonitoringProfile
import com.example.noc.model.NocBackupValidationReport
import com.example.noc.model.NocDirectionalLink
import com.example.noc.model.NocNode
import com.example.noc.model.NocNodeState
import com.example.noc.model.NocOutage
import com.example.noc.model.NocPop
import com.example.noc.model.NocRegion
import com.example.noc.model.NocSector
import com.example.noc.model.NocSite
import com.example.noc.model.NocSnapshot
import com.example.noc.model.NocSubscriberBinding
import com.example.noc.model.NocWorkspaceMode
import com.example.noc.model.OltDevice
import com.example.noc.model.OnuDevice
import com.example.noc.model.OpticalReadingSample
import com.example.noc.model.OutageConfidenceLevel
import com.example.noc.model.OutageSeverity
import com.example.noc.model.OutageStatus
import com.example.noc.model.OutageTargetType
import com.example.noc.model.PonPort
import com.example.noc.model.PreventiveMaintenanceSchedule
import com.example.noc.model.SectorTechnology
import com.example.noc.model.TelemetryPoint
import com.example.noc.model.TelemetryQuality
import com.example.noc.model.TelemetrySource
import com.example.noc.model.TowerDevicePlacement
import com.example.noc.model.TowerLevel
import com.example.noc.repository.NocLocalEngine
import com.example.noc.repository.PersistentNocRepository
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.UUID

private const val TAG = "MainErpViewModel"

class MainErpViewModel(
    private val userId: String,
    private val isGuestMode: Boolean,
    private val erpRepo: ErpRepository,
    private val finRepo: FinanceAndInventoryRepository,
    private val prefsRepo: AppPreferencesRepository,
    val guestStore: GuestLocalStore? = if (isGuestMode) GuestLocalStore() else null,
    private val persistentNocRepo: PersistentNocRepository? = null,
    private val lanMonitor: LanReachabilityMonitor? = null,
    // Phase 7C.1: hot-swappable operator relay (disabled by default — identical
    // fail-closed behavior to the previous hardcoded DisabledRelayTransport).
    private val relayTransport: com.example.noc.transport.ConfigurableRelayTransport =
        com.example.noc.transport.ConfigurableRelayTransport(),
    // Phase 7B.1/7B.2: single selected transport shared by coordinator + OLT delegate probe.
    private val routingTransport: com.example.noc.transport.RoutingDeviceTransport = com.example.noc.transport.RoutingDeviceTransport(
        direct = com.example.noc.transport.DirectDeviceTransport(),
        relay = relayTransport,
        isOnTargetLan = {
            lanMonitor?.reachability?.value?.mode ==
                com.example.noc.contracts.TransportMode.DIRECT_LAN
        }
    ),
    private val appContext: Context? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(MainErpUiState(isGuestMode = isGuestMode))
    val uiState: StateFlow<MainErpUiState> = _uiState.asStateFlow()

    // Phase 7C.1: declared before init{} — startRelayStatusLoop() launches on
    // Dispatchers.Main.immediate, which can run inline during construction.
    private val relayTracker = com.example.noc.transport.RelayConnectionTracker()

    // Phase 7C.2-E.1-B: typed remote-operation client over the broker. Reuses
    // the hot-swapped relay endpoint config (token decrypted from Keystore
    // ciphertext by the relay status loop) and feeds the shared tracker;
    // company isolation comes from the active company in UI state. Additive:
    // direct-LAN probing and all subscriber interfaces are unchanged.
    /** Explicit nodeId -> RemoteDeviceMapping configuration for E.3-A.
     *  Phase 7C.2-E.3-C.2: reactive persisted configuration (empty by
     *  default — no automatic mappings are ever derived). The broker
     *  remains the authority for every dispatched operation. */
    private val _remoteDeviceMappings =
        kotlinx.coroutines.flow.MutableStateFlow<Map<String, com.example.noc.engine.RemoteDeviceMapping>>(emptyMap())
    val remoteDeviceMappingsFlow: kotlinx.coroutines.flow.StateFlow<Map<String, com.example.noc.engine.RemoteDeviceMapping>> =
        _remoteDeviceMappings.asStateFlow()
    val remoteDeviceMappings: Map<String, com.example.noc.engine.RemoteDeviceMapping>
        get() = _remoteDeviceMappings.value
    private var lastRemoteMappingsJson: String? = null

    val remoteOperationClient = com.example.noc.transport.RemoteOperationClient(
        relayTransport = relayTransport,
        tracker = relayTracker,
        companyIdProvider = { _uiState.value.activeCompany?.id }
    )

    private val probeCoordinator: LiveNetworkProbeCoordinator? = persistentNocRepo?.let { repo ->
        LiveNetworkProbeCoordinator(
            persistentRepo = repo,
            transport = routingTransport,
            routeVerified = {
                lanMonitor?.reachability?.value?.mode ==
                    com.example.noc.contracts.TransportMode.DIRECT_LAN
            },
            // Phase 7C.2-E.3-A: remote gateway polling for explicitly mapped
            // nodes when not on the verified direct LAN. Providers read
            // the client/mappings lazily, after construction. Mappings
            // are explicit configuration only — none are fabricated here; an
            // empty set preserves today's direct-LAN behavior exactly.
            remoteOperationClientProvider = { remoteOperationClient },
            remoteMappingsProvider = { _remoteDeviceMappings.value }
        )
    }

    val nocEngine = NocLocalEngine()
    private val _nocWorkspaceMode = MutableStateFlow(
        if (persistentNocRepo != null) NocWorkspaceMode.LIVE_PERSISTENT else NocWorkspaceMode.SYNTHETIC_DEMO
    )
    private val _liveProbeLog = MutableStateFlow<String?>(null)
    private val _lastBackupValidation = MutableStateFlow<NocBackupValidationReport?>(null)
    private var latestUnscopedLiveNoc: NocSnapshot = NocSnapshot(workspaceMode = NocWorkspaceMode.LIVE_PERSISTENT)
    private var latestUnscopedSubscribers: List<Subscriber> = emptyList()
    private var latestUnscopedDevices: List<NetworkDevice> = emptyList()

    init {
        // Phase 7B.4: purge legacy plaintext CPE credential keys from DataStore (one-time, idempotent).
        viewModelScope.launch { runCatching { prefsRepo.purgeLegacyPlaintextCpeCredentials() } }
        // Phase 7C.1: wire persisted relay settings into the shared transport + heartbeat status.
        startRelayStatusLoop()
        // Phase 7C.2-E.3-C.2: load persisted remote mappings (fail-closed decode).
        viewModelScope.launch {
            prefsRepo.preferencesFlow.collect { prefs ->
                val json = prefs.remoteDeviceMappingsJson
                if (json != lastRemoteMappingsJson) {
                    lastRemoteMappingsJson = json
                    _remoteDeviceMappings.value =
                        com.example.noc.engine.RemoteDeviceMappingCodec.decode(json)
                    _uiState.update { it.copy(remoteDeviceMappings = scopedRemoteEntries(prefs)) }
                }
            }
        }
        lanMonitor?.startObserving { computeTargetSubnets(_uiState.value) }
        if (persistentNocRepo != null) {
            viewModelScope.launch {
                persistentNocRepo.recoverInterruptedRuns()
            }
        }

        val persistentFlow = persistentNocRepo?.observeLiveSnapshot()
            ?: flowOf(NocSnapshot(workspaceMode = NocWorkspaceMode.SYNTHETIC_DEMO))
        val reachabilityFlow = lanMonitor?.reachability ?: flowOf(NetworkReachabilitySnapshot())
        val sweepRunningFlow = probeCoordinator?.isSweepRunning ?: flowOf(false)

        combine(
            _nocWorkspaceMode,
            persistentFlow,
            nocEngine.state,
            reachabilityFlow,
            _liveProbeLog
        ) { mode, liveSnap, demoSnap, reachSnap, liveLog ->
            latestUnscopedLiveNoc = liveSnap
            if (mode == NocWorkspaceMode.LIVE_PERSISTENT && persistentNocRepo != null) {
                liveSnap.copy(
                    workspaceMode = NocWorkspaceMode.LIVE_PERSISTENT,
                    syntheticBannerEnabled = false,
                    reachability = reachSnap,
                    routerOsProbeLog = liveLog ?: liveSnap.routerOsProbeLog
                )
            } else {
                demoSnap.copy(
                    workspaceMode = NocWorkspaceMode.SYNTHETIC_DEMO,
                    syntheticBannerEnabled = true,
                    reachability = reachSnap,
                    routerOsProbeLog = liveLog ?: demoSnap.routerOsProbeLog
                )
            }
        }.combine(sweepRunningFlow) { combinedNoc, running ->
            combinedNoc.copy(isProbeSweepRunning = running)
        }.onEach { combinedNoc ->
            _uiState.update { cur ->
                cur.copy(noc = scopeNocSnapshot(combinedNoc, cur.prefs, cur.activeCompany))
            }
        }.launchIn(viewModelScope)

        if (isGuestMode && guestStore != null) {
            observeGuestMode(guestStore)
        } else {
            viewModelScope.launch {
                erpRepo.ensureUserAndDeviceInitialized().onFailure(::reportError)
            }
            observeCloudData()
        }
    }

    override fun onCleared() {
        lanMonitor?.stopObserving()
        super.onCleared()
    }

    // ------------------------------------------------------------------
    // Phase 7C.1: operator relay status (heartbeat-driven, token never exposed)
    // ------------------------------------------------------------------
    private fun publishRelayStatus() {
        _uiState.update { cur ->
            cur.copy(
                relayConnState = relayTracker.state,
                relayLastHeartbeatMs = relayTracker.lastOkAtMs,
                relayTokenExpiresAtMs = relayTracker.tokenExpiresAtMs,
                relayConsecutiveFailures = relayTracker.consecutiveFailures
            )
        }
    }

    private fun startRelayStatusLoop() {
        var lastKey = ""
        viewModelScope.launch {
            prefsRepo.preferencesFlow.collect { prefs ->
                val key = "${prefs.relayEnabled}|${prefs.relayBaseUrl}|${prefs.relayWsUrl}|${prefs.relayTokenCipher}"
                if (key != lastKey) {
                    lastKey = key
                    val token = runCatching { prefsRepo.decryptRelayToken(prefs.relayTokenCipher) }.getOrDefault("")
                    relayTransport.config = com.example.noc.transport.RelayEndpointConfig(
                        enabled = prefs.relayEnabled,
                        baseUrl = prefs.relayBaseUrl,
                        wsUrl = prefs.relayWsUrl,
                        token = token
                    )
                    relayTracker.reset()
                    relayTracker.onConfig(relayTransport.config.isConfigured(), System.currentTimeMillis())
                    publishRelayStatus()
                }
            }
        }
        viewModelScope.launch { relayHeartbeatLoop() }
    }

    private suspend fun relayAttemptOnce() {
        val now = System.currentTimeMillis()
        try {
            val (outcome, json) = relayTransport.heartbeat()
            when (outcome.state) {
                com.example.noc.transport.ConnectivityState.MEASURED ->
                    relayTracker.onSuccess(now, json?.optLong("expiresAtMs", 0L) ?: 0L)
                com.example.noc.transport.ConnectivityState.AUTH_FAILED -> relayTracker.onUnauthorized()
                com.example.noc.transport.ConnectivityState.UNSUPPORTED -> relayTracker.onConfig(false, now)
                else -> relayTracker.onFailure(now)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            // A malformed broker URL or transport bug must degrade to
            // DISCONNECTED, never crash the process from the heartbeat loop.
            relayTracker.onFailure(now)
        }
        publishRelayStatus()
    }

    private suspend fun relayHeartbeatLoop() {
        while (kotlinx.coroutines.currentCoroutineContext().isActive) {
            if (!relayTransport.config.isConfigured()) {
                relayTracker.onConfig(false, System.currentTimeMillis())
                publishRelayStatus()
                kotlinx.coroutines.delay(2_000)
                continue
            }
            relayTracker.onConfig(true, System.currentTimeMillis())
            publishRelayStatus()
            relayAttemptOnce()
            val failures = relayTracker.consecutiveFailures
            val backoffMs = if (failures == 0) 30_000L
                else minOf(10_000L * (1L shl minOf(failures - 1, 5)), 300_000L)
            var remaining = backoffMs
            while (remaining > 0 && kotlinx.coroutines.currentCoroutineContext().isActive) {
                val slice = minOf(remaining, 5_000L)
                kotlinx.coroutines.delay(slice)
                remaining -= slice
                relayTracker.tick(System.currentTimeMillis())
                publishRelayStatus()
            }
        }
    }

    fun updateRelaySettings(enabled: Boolean, baseUrl: String, wsUrl: String) {
        viewModelScope.launch { runCatching { prefsRepo.updateRelaySettings(enabled, baseUrl, wsUrl) } }
    }

    fun updateRelayToken(plainToken: String) {
        viewModelScope.launch { runCatching { prefsRepo.updateRelayToken(plainToken) } }
    }

    // ── Phase 7C.2-E.3-C.2: remote device mapping settings ──────────────────
    // Explicit configuration only: mappings are never derived from devices,
    // network data, or defaults. Empty by default. Company isolation is
    // enforced here (single-company scope must match the active company;
    // combined scope must name a known company) and re-verified by the
    // broker at dispatch time. No credential material exists in a mapping.

    private fun scopedRemoteEntries(prefs: UserUiPreferences): List<RemoteDeviceMappingEntry> {
        val activeId = _uiState.value.activeCompany?.id ?: prefs.activeCompanyId
        return _remoteDeviceMappings.value.entries
            .filter { (_, m) -> prefs.allCompaniesCombined || activeId.isBlank() || m.companyId == activeId }
            .map { (nodeId, m) -> RemoteDeviceMappingEntry(nodeId, m) }
            .sortedBy { it.nodeId }
    }

    private fun persistRemoteMappings(newMap: Map<String, com.example.noc.engine.RemoteDeviceMapping>) {
        _remoteDeviceMappings.value = newMap
        val json = com.example.noc.engine.RemoteDeviceMappingCodec.encode(newMap)
        lastRemoteMappingsJson = json
        viewModelScope.launch { runCatching { prefsRepo.updateRemoteDeviceMappingsJson(json) } }
        _uiState.update {
            it.copy(remoteDeviceMappings = newMap.entries
                .filter { (_, m) ->
                    it.prefs.allCompaniesCombined || it.activeCompany == null || m.companyId == it.activeCompany.id
                }
                .map { (nodeId, m) -> RemoteDeviceMappingEntry(nodeId, m) }
                .sortedBy { e -> e.nodeId })
        }
    }

    /**
     * Validates and persists a mapping for [nodeId] (insert or edit-replace).
     * Returns null on success, otherwise a stable error code the UI localizes:
     * `role`, `node`, `company`, `onu`, `duplicate`, or `invalid`.
     */
    fun saveRemoteDeviceMapping(
        nodeId: String,
        mapping: com.example.noc.engine.RemoteDeviceMapping
    ): String? {
        val state = _uiState.value
        if (!state.rolePermissions.canManageNocTopology) return "role"
        if (nodeId.isBlank()) return "node"
        val combined = state.prefs.allCompaniesCombined
        val activeId = state.activeCompany?.id.orEmpty()
        val companyOk = if (combined) {
            state.companies.any { it.id == mapping.companyId }
        } else {
            activeId.isNotBlank() && mapping.companyId == activeId
        }
        if (!companyOk) return "company"
        if (!mapping.onuId.isNullOrBlank()) {
            val scopedOnus = state.noc.onus.filter { it.companyId == mapping.companyId }
            if (scopedOnus.isNotEmpty() && scopedOnus.none { it.id == mapping.onuId }) return "onu"
        }
        if (com.example.noc.engine.RemoteDeviceMappingCodec.isDuplicate(_remoteDeviceMappings.value, nodeId, mapping)) {
            return "duplicate"
        }
        persistRemoteMappings(_remoteDeviceMappings.value + (nodeId.trim() to mapping))
        notifySuccess("تم حفظ ربط الجهاز البعيد")
        return null
    }

    /** Deletes the mapping for [nodeId]. Returns null on success or an error code. */
    fun deleteRemoteDeviceMapping(nodeId: String): String? {
        val state = _uiState.value
        if (!state.rolePermissions.canManageNocTopology) return "role"
        val existing = _remoteDeviceMappings.value[nodeId] ?: return "notfound"
        if (!state.prefs.allCompaniesCombined) {
            val activeId = state.activeCompany?.id.orEmpty()
            if (activeId.isNotBlank() && existing.companyId != activeId) return "company"
        }
        persistRemoteMappings(_remoteDeviceMappings.value - nodeId)
        return null
    }

    /** One immediate heartbeat attempt (Settings "Test connection"). Refreshes
     *  the transport config from persisted settings first (save-then-test race-free). */
    fun testRelayConnection() {
        viewModelScope.launch {
            runCatching {
                val p = prefsRepo.preferencesFlow.first()
                relayTransport.config = com.example.noc.transport.RelayEndpointConfig(
                    enabled = p.relayEnabled,
                    baseUrl = p.relayBaseUrl,
                    wsUrl = p.relayWsUrl,
                    token = prefsRepo.decryptRelayToken(p.relayTokenCipher)
                )
            }
            if (!relayTransport.config.isConfigured()) {
                relayTracker.onConfig(false, System.currentTimeMillis())
                publishRelayStatus()
                return@launch
            }
            relayTracker.onConfig(true, System.currentTimeMillis())
            publishRelayStatus()
            relayAttemptOnce()
        }
    }

    private fun computeTargetSubnets(state: MainErpUiState): List<String> {
        val ips = state.networkDevices.map { it.ipAddress } + state.noc.nodes.map { it.ipAddress }
        val tunnelSubnets = state.noc.tunnels.flatMap { it.allowedPrivateSubnets }
        return LanReachabilityMonitor.extractTargetsFromIps(ips, tunnelSubnets)
    }

    private fun activeRawNocSnapshot(): NocSnapshot =
        if (_nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT && persistentNocRepo != null) {
            latestUnscopedLiveNoc.copy(
                reachability = lanMonitor?.reachability?.value ?: NetworkReachabilitySnapshot(),
                routerOsProbeLog = _liveProbeLog.value
            )
        } else {
            nocEngine.state.value.copy(
                reachability = lanMonitor?.reachability?.value ?: NetworkReachabilitySnapshot(),
                routerOsProbeLog = _liveProbeLog.value ?: nocEngine.state.value.routerOsProbeLog
            )
        }

    private fun scopeNocSnapshot(
        raw: NocSnapshot,
        prefs: UserUiPreferences,
        activeComp: Company?,
        subsOverride: List<Subscriber> = latestUnscopedSubscribers,
        devsOverride: List<NetworkDevice> = latestUnscopedDevices
    ): NocSnapshot = NocPhase5Delegate.scopeAndEnrichSnapshot(
        raw = raw,
        prefs = prefs,
        activeComp = activeComp,
        subscribers = subsOverride,
        networkDevices = devsOverride,
        lastBackupValidation = _lastBackupValidation.value
    )

    private fun observeGuestMode(store: GuestLocalStore) {
        combine(store.state, prefsRepo.preferencesFlow) { snap, prefs -> snap to prefs }
            .onEach { (snap, prefs) ->
                applySnapshotToUiState(
                    prefs = prefs,
                    account = snap.account,
                    devices = snap.devices,
                    companies = snap.companies,
                    packages = snap.packages,
                    subscribers = snap.subscribers,
                    cards = snap.cards,
                    networkDevices = snap.networkDevices,
                    portals = snap.portalSettings,
                    notifications = snap.notifications,
                    messageLogs = snap.messageLogs,
                    transactions = snap.transactions,
                    recurringExpenses = snap.recurringExpenses,
                    settlements = snap.settlements,
                    deletedDebts = snap.deletedDebts,
                    inventory = snap.inventoryItems,
                    sales = snap.sales,
                    movements = snap.stockMovements,
                    team = snap.teamMembers,
                    tasks = snap.fieldTasks
                )
            }
            .launchIn(viewModelScope)
    }

    private fun <T> safeFlow(source: Flow<T>, fallback: T): Flow<T> = source.catch { err ->
        val firestoreEx = generateSequence(err) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreEx == null && err is CancellationException) throw err
        Log.e(TAG, "Stream error", err)
        reportError(firestoreEx ?: err)
        emit(fallback)
    }

    private fun <T> safeListFlow(source: Flow<List<T>>): Flow<List<T>> = safeFlow(source, emptyList())

    private fun observeCloudData() {
        val partA = combine(
            safeFlow(erpRepo.observeUserAccount(userId), null),
            safeListFlow(erpRepo.observeDevices(userId)),
            safeListFlow(erpRepo.observeCompanies(userId)),
            prefsRepo.preferencesFlow,
            safeListFlow(erpRepo.observePackages(userId))
        ) { acc, dev, comp, prefs, pkg -> listOf(acc, dev, comp, prefs, pkg) }

        val partB = combine(
            safeListFlow(erpRepo.observeSubscribers(userId)),
            safeListFlow(erpRepo.observeCards(userId)),
            safeListFlow(erpRepo.observeNetworkDevices(userId)),
            safeListFlow(erpRepo.observePortalSettings(userId)),
            safeListFlow(erpRepo.observeNotifications(userId)),
            safeListFlow(erpRepo.observeMessageLogs(userId))
        ) { arr: Array<Any?> -> arr }

        val finPartA = combine(
            safeListFlow(finRepo.observeTransactions(userId)),
            safeListFlow(finRepo.observeRecurringExpenses(userId)),
            safeListFlow(finRepo.observeSettlements(userId)),
            safeListFlow(finRepo.observeDeletedDebts(userId)),
            safeListFlow(finRepo.observeInventoryItems(userId))
        ) { tx, rec, stl, del, inv -> listOf(tx, rec, stl, del, inv) }

        val finPartB = combine(
            safeListFlow(finRepo.observeSales(userId)),
            safeListFlow(finRepo.observeStockMovements(userId)),
            safeListFlow(finRepo.observeTeamMembers(userId)),
            safeListFlow(finRepo.observeFieldTasks(userId))
        ) { sales, moves, team, tasks -> listOf(sales, moves, team, tasks) }

        combine(partA, partB, finPartA, finPartB) { a, b, fa, fb ->
            @Suppress("UNCHECKED_CAST")
            GuestSnapshot(
                account = (a[0] as UserAccount?) ?: UserAccount(userId = userId),
                devices = a[1] as List<RegisteredDevice>,
                companies = a[2] as List<Company>,
                packages = a[4] as List<ServicePackage>,
                subscribers = b[0] as List<Subscriber>,
                cards = b[1] as List<ScratchCard>,
                networkDevices = b[2] as List<NetworkDevice>,
                portalSettings = b[3] as List<PortalSettings>,
                notifications = b[4] as List<AppNotification>,
                messageLogs = b[5] as List<MessageLog>,
                transactions = fa[0] as List<FinancialTransaction>,
                recurringExpenses = fa[1] as List<RecurringExpense>,
                settlements = fa[2] as List<SettlementRecord>,
                deletedDebts = fa[3] as List<DeletedSubscriberDebt>,
                inventoryItems = fa[4] as List<InventoryItem>,
                sales = fb[0] as List<SaleRecord>,
                stockMovements = fb[1] as List<StockMovement>,
                teamMembers = fb[2] as List<TeamMember>,
                fieldTasks = fb[3] as List<FieldTask>
            ) to (a[3] as UserUiPreferences)
        }.onEach { (snap, prefs) ->
            applySnapshotToUiState(
                prefs = prefs,
                account = snap.account,
                devices = snap.devices,
                companies = snap.companies,
                packages = snap.packages,
                subscribers = snap.subscribers,
                cards = snap.cards,
                networkDevices = snap.networkDevices,
                portals = snap.portalSettings,
                notifications = snap.notifications,
                messageLogs = snap.messageLogs,
                transactions = snap.transactions,
                recurringExpenses = snap.recurringExpenses,
                settlements = snap.settlements,
                deletedDebts = snap.deletedDebts,
                inventory = snap.inventoryItems,
                sales = snap.sales,
                movements = snap.stockMovements,
                team = snap.teamMembers,
                tasks = snap.fieldTasks
            )
        }.launchIn(viewModelScope)
    }

    private fun applySnapshotToUiState(
        prefs: UserUiPreferences,
        account: UserAccount?,
        devices: List<RegisteredDevice>,
        companies: List<Company>,
        packages: List<ServicePackage>,
        subscribers: List<Subscriber>,
        cards: List<ScratchCard>,
        networkDevices: List<NetworkDevice>,
        portals: List<PortalSettings>,
        notifications: List<AppNotification>,
        messageLogs: List<MessageLog>,
        transactions: List<FinancialTransaction>,
        recurringExpenses: List<RecurringExpense>,
        settlements: List<SettlementRecord>,
        deletedDebts: List<DeletedSubscriberDebt>,
        inventory: List<InventoryItem>,
        sales: List<SaleRecord>,
        movements: List<StockMovement>,
        team: List<TeamMember>,
        tasks: List<FieldTask>
    ) {
        val activeComp = if (prefs.allCompaniesCombined) companies.firstOrNull()
        else companies.firstOrNull { it.id == prefs.activeCompanyId } ?: companies.firstOrNull()

        if (!prefs.allCompaniesCombined && activeComp != null && prefs.activeCompanyId != activeComp.id) {
            viewModelScope.launch { prefsRepo.updateActiveCompany(activeComp.id, false) }
        }

        fun matches(cid: String) = prefs.allCompaniesCombined || activeComp == null || cid == activeComp.id

        val scopedPackages = packages.filter { matches(it.companyId) }.sortedBy { it.sortOrder }
        val scopedSubscribers = subscribers.filter { matches(it.companyId) }
        val scopedCards = cards.filter { matches(it.companyId) }
        val scopedDevices = networkDevices.filter { matches(it.companyId) }
        val scopedNotifs = notifications.filter { matches(it.companyId) }
            .sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }
        val scopedLogs = messageLogs.filter { matches(it.companyId) }.sortedByDescending { it.sentAtMillis }
        val scopedTxs = transactions.filter { matches(it.companyId) }.sortedByDescending { it.occurredAtMillis }
        val scopedRecExp = recurringExpenses.filter { matches(it.companyId) }
        val scopedSettlements = settlements.filter { matches(it.companyId) }.sortedByDescending { it.settledAtMillis }
        val scopedDeletedDebts = deletedDebts.filter { matches(it.companyId) }.sortedByDescending { it.deletedAtMillis }
        val scopedInventory = inventory.filter { matches(it.companyId) }
        val scopedSales = sales.filter { matches(it.companyId) }.sortedByDescending { it.soldAtMillis }
        val scopedMovements = movements.filter { matches(it.companyId) }.sortedByDescending { it.occurredAtMillis }
        val scopedTeam = team.filter { matches(it.companyId) }
        val allScopedTasks = tasks.filter { matches(it.companyId) }
        val scopedActivationReqs = allScopedTasks.mapNotNull { ActivationRequest.fromFieldTaskOrNull(it) }
        val scopedTasks = allScopedTasks.filter { ActivationRequest.fromFieldTaskOrNull(it) == null }

        val portal = portals.firstOrNull { activeComp != null && (it.companyId == activeComp.id || it.id == activeComp.id) }
            ?: PortalSettings(userId = userId, companyId = activeComp?.id.orEmpty())

        val opening = if (prefs.allCompaniesCombined) companies.sumOf { it.cashboxOpeningBalance }
        else activeComp?.cashboxOpeningBalance ?: 0.0

        val kpis = computeKpis(prefs, opening, scopedPackages, scopedSubscribers, scopedDeletedDebts, scopedTxs, scopedInventory, scopedDevices, scopedTeam)

        latestUnscopedSubscribers = subscribers
        latestUnscopedDevices = networkDevices
        nocEngine.resyncWithErp(subscribers, networkDevices)
        if (persistentNocRepo != null && activeComp != null && _nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT) {
            viewModelScope.launch {
                persistentNocRepo.syncLinkedErpDevices(activeComp.id, scopedDevices, scopedSubscribers)
                lanMonitor?.evaluateNetworkPath(
                    LanReachabilityMonitor.extractTargetsFromIps(
                        scopedDevices.map { it.ipAddress } + latestUnscopedLiveNoc.nodes.filter { it.companyId == activeComp.id }.map { it.ipAddress },
                        latestUnscopedLiveNoc.tunnels.filter { it.companyId == activeComp.id }.flatMap { it.allowedPrivateSubnets }
                    )
                )
            }
        }
        val scopedNoc = scopeNocSnapshot(activeRawNocSnapshot(), prefs, activeComp, subscribers, networkDevices)

        _uiState.update { prev ->
            prev.copy(
                isLoading = false,
                isGuestMode = isGuestMode,
                userAccount = account,
                registeredDevices = devices,
                companies = companies,
                activeCompany = activeComp,
                prefs = prefs,
                rolePermissions = buildRolePermissions(prefs.activePageRole),
                packages = scopedPackages,
                subscribers = scopedSubscribers,
                cards = scopedCards,
                networkDevices = scopedDevices,
                portalSettings = portal,
                notifications = scopedNotifs,
                messageLogs = scopedLogs,
                transactions = scopedTxs,
                recurringExpenses = scopedRecExp,
                settlements = scopedSettlements,
                deletedDebts = scopedDeletedDebts,
                inventoryItems = scopedInventory,
                sales = scopedSales,
                stockMovements = scopedMovements,
                teamMembers = scopedTeam,
                fieldTasks = scopedTasks,
                activationRequests = scopedActivationReqs,
                kpis = kpis,
                remoteDeviceMappings = _remoteDeviceMappings.value.entries
                    .filter { (_, m) -> matches(m.companyId) }
                    .map { (nodeId, m) -> RemoteDeviceMappingEntry(nodeId, m) }
                    .sortedBy { it.nodeId },
                unreadNotificationsCount = scopedNotifs.count { !it.read },
                noc = scopedNoc
            )
        }
    }

    /**
     * Client-side operational role permission mapping for local UX controls.
     * Note: UI role gates are local convenience controls, not server-enforced authorization.
     * Network device access remains strictly read-only across all roles.
     */
    private fun buildRolePermissions(role: String): RolePermissions = when (role) {
        TeamRole.SUB_MANAGER.name -> RolePermissions(
            activeRole = role,
            canViewFinancials = false,
            canManageFinance = true,
            canSettleCashbox = true,
            canManageTeam = false,
            canDeleteSubscribers = false,
            canManageCompanySettings = false,
            canAddExpenses = true,
            canManageInventory = true,
            canManageSalesAndInventory = true,
            canRenewSubscribers = true,
            canAddSubscribers = true,
            canCollectDebt = true,
            canManageNocTopology = false,
            canRunNetworkProbes = true,
            canManageFieldTasks = true,
            canManageBackups = false
        )
        TeamRole.NETWORK_ENGINEER.name -> RolePermissions(
            activeRole = role,
            canViewFinancials = false,
            canManageFinance = false,
            canSettleCashbox = false,
            canManageTeam = false,
            canDeleteSubscribers = false,
            canManageCompanySettings = false,
            canAddExpenses = false,
            canManageInventory = false,
            canManageSalesAndInventory = false,
            canRenewSubscribers = false,
            canAddSubscribers = false,
            canCollectDebt = false,
            canManageNocTopology = true,
            canRunNetworkProbes = true,
            canManageFieldTasks = true,
            canManageBackups = true
        )
        TeamRole.ACCOUNTANT.name -> RolePermissions(
            activeRole = role,
            canViewFinancials = true,
            canManageFinance = true,
            canSettleCashbox = true,
            canManageTeam = false,
            canDeleteSubscribers = false,
            canManageCompanySettings = false,
            canAddExpenses = true,
            canManageInventory = true,
            canManageSalesAndInventory = true,
            canRenewSubscribers = true,
            canAddSubscribers = false,
            canCollectDebt = true,
            canManageNocTopology = false,
            canRunNetworkProbes = false,
            canManageFieldTasks = false,
            canManageBackups = true
        )
        TeamRole.FIELD_TECHNICIAN.name -> RolePermissions(
            activeRole = role,
            canViewFinancials = false,
            canManageFinance = false,
            canSettleCashbox = false,
            canManageTeam = false,
            canDeleteSubscribers = false,
            canManageCompanySettings = false,
            canAddExpenses = false,
            canManageInventory = false,
            canManageSalesAndInventory = false,
            canRenewSubscribers = false,
            canAddSubscribers = false,
            canCollectDebt = false,
            canManageNocTopology = false,
            canRunNetworkProbes = true,
            canManageFieldTasks = true,
            canManageBackups = false
        )
        TeamRole.SALES_SUPPORT.name -> RolePermissions(
            activeRole = role,
            canViewFinancials = false,
            canManageFinance = false,
            canSettleCashbox = false,
            canManageTeam = false,
            canDeleteSubscribers = false,
            canManageCompanySettings = false,
            canAddExpenses = false,
            canManageInventory = false,
            canManageSalesAndInventory = true,
            canRenewSubscribers = true,
            canAddSubscribers = true,
            canCollectDebt = true,
            canManageNocTopology = false,
            canRunNetworkProbes = false,
            canManageFieldTasks = true,
            canManageBackups = false
        )
        TeamRole.EMPLOYEE.name -> RolePermissions(
            activeRole = role,
            canViewFinancials = false,
            canManageFinance = false,
            canSettleCashbox = false,
            canManageTeam = false,
            canDeleteSubscribers = false,
            canManageCompanySettings = false,
            canAddExpenses = false,
            canManageInventory = false,
            canManageSalesAndInventory = false,
            canRenewSubscribers = true,
            canAddSubscribers = true,
            canCollectDebt = true,
            canManageNocTopology = false,
            canRunNetworkProbes = true,
            canManageFieldTasks = true,
            canManageBackups = false
        )
        else -> RolePermissions(activeRole = TeamRole.OWNER.name)
    }

    private inline fun requirePerm(allowed: Boolean, actionLabel: String, block: () -> Unit) {
        if (!allowed) {
            _uiState.update {
                it.copy(errorMessage = "صلاحية الدور الحالي (${it.rolePermissions.activeRole}) لا تسمح بـ: $actionLabel")
            }
            return
        }
        block()
    }

    private fun computeKpis(
        prefs: UserUiPreferences,
        openingBalance: Double,
        packages: List<ServicePackage>,
        subscribers: List<Subscriber>,
        deletedDebts: List<DeletedSubscriberDebt>,
        transactions: List<FinancialTransaction>,
        inventory: List<InventoryItem>,
        devices: List<NetworkDevice>,
        team: List<TeamMember>
    ): DashboardKpis {
        val now = System.currentTimeMillis()
        val activeTxs = transactions.filter { !it.cancelled }
        val salesTypes = setOf(TransactionType.ACTIVATION.name, TransactionType.RENEWAL.name, TransactionType.EXTENSION.name, TransactionType.SALE.name)
        val revenueTxs = activeTxs.filter { it.type in salesTypes }
        val cashRev = revenueTxs.sumOf { it.amount }
        val pkgCost = revenueTxs.sumOf { it.costAmount }
        val expenses = activeTxs.filter { it.type == TransactionType.EXPENSE.name || it.type == TransactionType.RECURRING_EXPENSE.name }.sumOf { it.amount }

        val debtPayCash = activeTxs.filter { it.type == TransactionType.DEBT_PAY.name }.sumOf { it.amount }
        val creditCash = activeTxs.filter { it.type == TransactionType.CREDIT_ADD.name }.sumOf { it.amount }
        val subDebts = subscribers.sumOf { it.debtAmount }
        val delDebts = deletedDebts.sumOf { it.remainingDebt }
        val managers = team.filter { it.role == TeamRole.SUB_MANAGER.name }
        val mgrDebts = managers.sumOf { it.debt }
        val mgrBal = managers.sumOf { it.balance }
        val mgrPts = managers.sumOf { it.points }

        val totalSales = revenueTxs.sumOf { tx -> if (tx.costAmount > 0.0 || tx.profitAmount != 0.0) tx.costAmount + tx.profitAmount else tx.amount }
        val deferredRev = (totalSales - cashRev).coerceAtLeast(0.0)
        val netProfit = totalSales - expenses - pkgCost

        val todayRev = revenueTxs.filter { it.occurredAtMillis >= now - 86_400_000L }.sumOf { it.amount }
        val yesterdayRev = revenueTxs.filter { it.occurredAtMillis in (now - 2L * 86_400_000L)..(now - 86_400_000L) }.sumOf { it.amount }
        val weekRev = revenueTxs.filter { it.occurredAtMillis >= now - 7L * 86_400_000L }.sumOf { it.amount }
        val monthRev = revenueTxs.filter { it.occurredAtMillis >= now - 30L * 86_400_000L }.sumOf { it.amount }
        val actCount = activeTxs.count { it.type == TransactionType.ACTIVATION.name || it.type == TransactionType.RENEWAL.name }
        val extCount = activeTxs.count { it.type == TransactionType.EXTENSION.name }

        val unsettled = activeTxs.filter { !it.settled }
        val unsettledIn = unsettled.filter { it.type in salesTypes || it.type == TransactionType.DEBT_PAY.name || it.type == TransactionType.CREDIT_ADD.name }.sumOf { it.amount }
        val unsettledOut = unsettled.filter { it.type == TransactionType.EXPENSE.name || it.type == TransactionType.RECURRING_EXPENSE.name || it.type == TransactionType.PURCHASE.name || it.type == TransactionType.CARD_ORDER.name }.sumOf { it.amount }

        val pkgStats = packages.map { pkg ->
            val subs = subscribers.filter { it.packageId == pkg.id }
            val estRev = subs.sumOf { it.effectiveRenewalPrice(pkg.sellingPrice) }
            val relTxs = revenueTxs.filter { it.title.contains(pkg.name) }
            PackageDistributionStat(
                pkg = pkg, subscriberCount = subs.size, estimatedRevenue = estRev,
                estimatedProfit = estRev - subs.size * pkg.purchaseCost,
                realizedRevenue = relTxs.sumOf { it.amount }, realizedProfit = relTxs.sumOf { it.profitAmount }
            )
        }

        val alerts = devices.count { d ->
            !d.online || d.signalDbm < prefs.signalAlertThresholdDbm || d.ccqPercent < prefs.ccqAlertThresholdPct ||
                d.opticalRxDbm < prefs.opticalRxAlertDbm || d.temperatureC > prefs.tempAlertThresholdC || !d.alertMessage.isNullOrBlank()
        }

        return DashboardKpis(
            totalSubscribers = subscribers.size,
            activeCount = subscribers.count { it.status == SubscriberStatus.ACTIVE.name },
            expiringCount = subscribers.count { it.status == SubscriberStatus.EXPIRING.name },
            expiredCount = subscribers.count { it.status == SubscriberStatus.EXPIRED.name },
            onlineCount = subscribers.count { it.online },
            withoutInternetCount = subscribers.count { it.withoutInternet },
            neglectedCount = subscribers.count { it.neglected },
            disabledSuspendedCount = subscribers.count { it.status == SubscriberStatus.DISABLED.name || it.status == SubscriberStatus.SUSPENDED.name },
            freeTrialCount = subscribers.count { it.isFreeTrial },
            debtorsCount = subscribers.count { it.debtAmount > 0.0 },
            totalSubscriberDebt = subDebts,
            totalDeletedDebt = delDebts,
            totalManagerDebt = mgrDebts,
            managerBalanceTotal = mgrBal,
            managerPointsTotal = mgrPts,
            totalCredits = subscribers.sumOf { it.creditBalance },
            todayRevenue = todayRev,
            yesterdayRevenue = yesterdayRev,
            weekRevenue = weekRev,
            monthRevenue = monthRev,
            activationsCount = actCount,
            extensionsCount = extCount,
            totalSalesRevenue = totalSales,
            cashCollectedRevenue = cashRev + debtPayCash + creditCash,
            deferredRevenue = deferredRev,
            packagesCostTotal = pkgCost,
            expensesTotal = expenses,
            netProfit = netProfit,
            openingCashbox = openingBalance,
            expectedCashboxBalance = openingBalance + unsettledIn - unsettledOut,
            inventoryStockValue = inventory.sumOf { it.stockValue },
            onlineDevicesCount = devices.count { it.online },
            offlineDevicesCount = devices.count { !it.online },
            alertDevicesCount = alerts,
            packageDistribution = pkgStats
        )
    }

    private fun reportError(t: Throwable) { _uiState.update { it.copy(errorMessage = t.localizedMessage ?: "حدث خطأ غير متوقع") } }
    private fun notifySuccess(msg: String) { _uiState.update { it.copy(snackbarMessage = msg) } }
    fun clearMessages() { _uiState.update { it.copy(snackbarMessage = null, errorMessage = null) } }
    fun setSubscriberFilter(filter: SubscriberFilter) { _uiState.update { it.copy(selectedSubscriberFilter = filter) } }

    /** Phase 7C.2-E.3-C.1: external jump (More hub / dashboard / global search /
     * free-users) — sets the filter AND resets the screen's local list state via
     * [MainErpUiState.subscriberListResetKey], guaranteeing both entry points
     * render the same company-scoped list. In-screen chips use [setSubscriberFilter]. */
    fun jumpToSubscribersFilter(filter: SubscriberFilter) {
        _uiState.update { it.copy(selectedSubscriberFilter = filter, subscriberListResetKey = it.subscriberListResetKey + 1) }
    }

    fun selectCompany(companyId: String, combined: Boolean) = viewModelScope.launch { prefsRepo.updateActiveCompany(companyId, combined) }
    fun selectPageRole(role: String) = viewModelScope.launch {
        prefsRepo.updateActivePageRole(role)
        notifySuccess("تم التبديل إلى صلاحية: $role")
    }

    fun activateCode(code: String, extraSeats: Long = 0L) = viewModelScope.launch {
        if (guestStore != null) {
            guestStore.activateCode(code, extraSeats)
            notifySuccess("تم تفعيل الاشتراك والمقاعد")
        } else {
            erpRepo.activateSubscriptionCode(code, extraSeats)
                .onSuccess { notifySuccess("تم تفعيل الاشتراك والمقاعد بنجاح") }
                .onFailure(::reportError)
        }
    }

    fun removeDevice(deviceId: String) = viewModelScope.launch {
        if (guestStore != null) {
            guestStore.removeDevice(deviceId)
            notifySuccess("تم إزالة الجهاز")
        } else {
            erpRepo.removeRegisteredDevice(deviceId)
                .onSuccess { notifySuccess("تم إزالة الجهاز") }
                .onFailure(::reportError)
        }
    }

    fun saveCompany(company: Company) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageCompanySettings, "إدارة الشركات") {
            if (guestStore != null) {
                val id = guestStore.saveCompany(company)
                prefsRepo.updateActiveCompany(id, false)
                notifySuccess("تم حفظ بيانات الشركة")
            } else {
                erpRepo.saveCompany(company)
                    .onSuccess { id -> prefsRepo.updateActiveCompany(id, false); notifySuccess("تم حفظ بيانات الشركة") }
                    .onFailure(::reportError)
            }
        }
    }

    fun regenerateAgentCode(company: Company) = saveCompany(company.copy(agentCode = "ISP-${UUID.randomUUID().toString().take(6).uppercase()}"))

    fun deleteCompany(companyId: String) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageCompanySettings, "حذف الشركة") {
            if (guestStore != null) {
                guestStore.deleteCompany(companyId)
                notifySuccess("تم حذف الشركة")
            } else {
                erpRepo.deleteCompany(companyId).onSuccess { notifySuccess("تم حذف الشركة") }.onFailure(::reportError)
            }
        }
    }

    fun seedSampleWorkspace() = viewModelScope.launch {
        if (guestStore != null) {
            notifySuccess("البيانات النموذجية مهيأة مسبقاً في وضع الضيف")
        } else {
            finRepo.seedSampleIspWorkspace()
                .onSuccess { compId -> prefsRepo.updateActiveCompany(compId, false); notifySuccess("تم تهيئة بيانات الشركة النموذجية بنجاح") }
                .onFailure(::reportError)
        }
    }

    fun savePackage(pkg: ServicePackage) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageCompanySettings, "إدارة الباقات") {
            if (guestStore != null) {
                guestStore.savePackage(pkg); notifySuccess("تم حفظ الباقة")
            } else {
                erpRepo.savePackage(pkg).onSuccess { notifySuccess("تم حفظ الباقة بنجاح") }.onFailure(::reportError)
            }
        }
    }

    fun deletePackage(packageId: String) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageCompanySettings, "حذف الباقة") {
            if (guestStore != null) {
                guestStore.deletePackage(packageId); notifySuccess("تم حذف الباقة")
            } else {
                erpRepo.deletePackage(packageId).onSuccess { notifySuccess("تم حذف الباقة") }.onFailure(::reportError)
            }
        }
    }

    fun purchaseCardBatch(companyId: String, pkg: ServicePackage, series: String, qty: Int) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageSalesAndInventory || _uiState.value.rolePermissions.canManageInventory, "شراء الكارتات") {
            if (guestStore != null) {
                guestStore.purchaseCards(companyId, pkg, series, qty, currentActor()); notifySuccess("تم توليد $qty كارت بنجاح")
            } else {
                erpRepo.purchaseCardBatch(companyId, pkg, series, qty, currentActor()).onSuccess { notifySuccess("تم شراء وتوليد $qty كارت") }.onFailure(::reportError)
            }
        }
    }

    fun transferCardsToManager(cardIds: List<String>, managerId: String, managerName: String) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageSalesAndInventory || _uiState.value.rolePermissions.canManageInventory, "تحويل الكارتات") {
            if (guestStore != null) {
                guestStore.transferCards(cardIds, managerId, managerName); notifySuccess("تم تحويل الكارتات إلى $managerName")
            } else {
                erpRepo.transferCardsToManager(cardIds, managerId, managerName).onSuccess { notifySuccess("تم تحويل الكارتات إلى $managerName") }.onFailure(::reportError)
            }
        }
    }

    fun saveSubscriber(subscriber: Subscriber, paymentMode: PaymentMode? = null, paidAmount: Double = 0.0, purchaseCost: Double = 0.0) = viewModelScope.launch {
        val rp = _uiState.value.rolePermissions
        val allowed = if (subscriber.id.isBlank()) rp.canAddSubscribers else (rp.canAddSubscribers || rp.canRenewSubscribers)
        requirePerm(allowed, "حفظ بيانات المشترك") {
            if (guestStore != null) {
                guestStore.saveSubscriber(subscriber, paymentMode, paidAmount, purchaseCost, currentActor()); notifySuccess("تم حفظ بيانات المشترك")
            } else {
                erpRepo.saveSubscriber(subscriber, paymentMode, paidAmount, purchaseCost, currentActor()).onSuccess { notifySuccess("تم حفظ بيانات المشترك") }.onFailure(::reportError)
            }
        }
    }

    fun renewSubscriber(subscriber: Subscriber, pkg: ServicePackage, paymentMode: PaymentMode, paidAmount: Double, startAfterExpiry: Boolean, cardId: String? = null) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canRenewSubscribers, "تجديد الاشتراك") {
            if (guestStore != null) {
                guestStore.renewSubscriber(subscriber, pkg, paymentMode, paidAmount, startAfterExpiry, cardId, currentActor()); notifySuccess("تم تجديد اشتراك ${subscriber.fullName}")
            } else {
                erpRepo.renewSubscriber(subscriber, pkg, paymentMode, paidAmount, startAfterExpiry, cardId, currentActor()).onSuccess { notifySuccess("تم تجديد اشتراك ${subscriber.fullName}") }.onFailure(::reportError)
            }
        }
    }

    fun extendSubscriber(subscriber: Subscriber, days: Long, fee: Double) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canRenewSubscribers, "تمديد الاشتراك") {
            if (guestStore != null) {
                guestStore.extendSubscriber(subscriber, days, fee, currentActor()); notifySuccess("تم التمديد ($days يوم)")
            } else {
                erpRepo.extendSubscriber(subscriber, days, fee, currentActor()).onSuccess { notifySuccess("تم التمديد ($days يوم)") }.onFailure(::reportError)
            }
        }
    }

    fun payOrAddDebtOrCredit(subscriber: Subscriber, amount: Double, isAddDebt: Boolean = false, isAddCredit: Boolean = false, notes: String? = null) = viewModelScope.launch {
        val rp = _uiState.value.rolePermissions
        requirePerm(rp.canCollectDebt || rp.canManageFinance, "تحديث الحساب المالي للمشترك") {
            if (guestStore != null) {
                guestStore.payOrDebtOrCredit(subscriber, amount, isAddDebt, isAddCredit, currentActor(), notes); notifySuccess("تم تحديث الرصيد المالي")
            } else {
                erpRepo.paySubscriberDebtOrAddCredit(subscriber, amount, isAddDebt, isAddCredit, currentActor(), notes).onSuccess { notifySuccess("تم تحديث الحساب المالي") }.onFailure(::reportError)
            }
        }
    }

    fun updateSubscriberPricingOrStatus(subscriberId: String, status: SubscriberStatus? = null, online: Boolean? = null, fixedPrice: Double? = null, discount: Double? = null, lat: Double? = null, lng: Double? = null) = viewModelScope.launch {
        val rp = _uiState.value.rolePermissions
        requirePerm(rp.canAddSubscribers || rp.canRenewSubscribers, "تعديل حالة/تسعير المشترك") {
            if (guestStore != null) {
                guestStore.updateSubscriberStatusOrPricing(subscriberId, status, online, fixedPrice, discount, lat, lng); notifySuccess("تم التحديث")
            } else {
                erpRepo.updateSubscriberStatusOrPricing(subscriberId, status, online, fixedPrice, discount, lat, lng).onSuccess { notifySuccess("تم التحديث") }.onFailure(::reportError)
            }
        }
    }

    fun deleteSubscriber(subscriber: Subscriber, transferDebt: Boolean) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canDeleteSubscribers, "حذف المشترك") {
            if (guestStore != null) {
                guestStore.deleteSubscriber(subscriber, transferDebt).onSuccess { notifySuccess("تم حذف المشترك") }.onFailure(::reportError)
            } else {
                erpRepo.deleteSubscriber(subscriber, transferDebt).onSuccess { notifySuccess("تم حذف المشترك") }.onFailure(::reportError)
            }
        }
    }

    fun bulkUpdateSubscribersStatus(subscribers: List<Subscriber>, status: SubscriberStatus, online: Boolean? = null) = viewModelScope.launch {
        val rp = _uiState.value.rolePermissions
        requirePerm(rp.canAddSubscribers || rp.canRenewSubscribers, "التحديث الجماعي للمشتركين") {
            subscribers.forEach { s ->
                if (guestStore != null) guestStore.updateSubscriberStatusOrPricing(s.id, status, online, null, null, null, null)
                else erpRepo.updateSubscriberStatusOrPricing(s.id, status = status, online = online)
            }
            notifySuccess("تم تحديث ${subscribers.size} مشترك")
        }
    }

    fun bulkRenewSubscribers(subscribers: List<Subscriber>, pkg: ServicePackage, mode: PaymentMode) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canRenewSubscribers, "التجديد الجماعي") {
            subscribers.forEach { s ->
                val eff = s.effectiveRenewalPrice(pkg.sellingPrice)
                if (guestStore != null) guestStore.renewSubscriber(s, pkg, mode, eff, false, null, currentActor())
                else erpRepo.renewSubscriber(s, pkg, mode, eff, false, null, currentActor())
            }
            notifySuccess("تم تجديد ${subscribers.size} مشترك")
        }
    }

    fun bulkPaySubscribersDebt(subscribers: List<Subscriber>) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canCollectDebt || _uiState.value.rolePermissions.canManageFinance, "التسديد الجماعي") {
            subscribers.filter { it.debtAmount > 0.0 }.forEach { s ->
                if (guestStore != null) guestStore.payOrDebtOrCredit(s, s.debtAmount, false, false, currentActor(), "تسديد جماعي")
                else erpRepo.paySubscriberDebtOrAddCredit(s, s.debtAmount, false, false, currentActor(), "تسديد جماعي")
            }
            notifySuccess("تم تسديد ديون المشتركين المحددين")
        }
    }

    fun bulkDeleteSubscribers(subscribers: List<Subscriber>, transferDebt: Boolean) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canDeleteSubscribers, "الحذف الجماعي") {
            subscribers.forEach { s ->
                if (guestStore != null) guestStore.deleteSubscriber(s, transferDebt)
                else erpRepo.deleteSubscriber(s, transferDebt)
            }
            notifySuccess("تم تنفيذ الحذف الجماعي")
        }
    }

    fun saveNetworkDevice(device: NetworkDevice) = viewModelScope.launch {
        if (guestStore != null) {
            guestStore.saveDevice(device); notifySuccess("تم حفظ الجهاز")
        } else {
            erpRepo.saveNetworkDevice(device).onSuccess { notifySuccess("تم حفظ الجهاز") }.onFailure(::reportError)
        }
    }

    fun deleteNetworkDevice(deviceId: String) = viewModelScope.launch {
        if (guestStore != null) {
            guestStore.deleteDevice(deviceId); notifySuccess("تم حذف الجهاز")
        } else {
            erpRepo.deleteNetworkDevice(deviceId).onSuccess { notifySuccess("تم حذف الجهاز") }.onFailure(::reportError)
        }
    }

    fun probeNetworkDevice(device: NetworkDevice) = viewModelScope.launch {
        _uiState.update { it.copy(probingDeviceId = device.id) }
        val result = NetworkProbeHelper.probeHost(device.ipAddress)
        _uiState.update { it.copy(probingDeviceId = null, probeResults = it.probeResults + (device.id to result.detail)) }
        val updated = device.copy(online = result.reachable, lastCheckedText = if (result.reachable) "${result.latencyMs}ms" else "تعذر الوصول")
        if (guestStore != null) guestStore.saveDevice(updated) else erpRepo.saveNetworkDevice(updated)
        notifySuccess(result.detail)
    }

    fun addExpense(companyId: String, title: String, amount: Double, notes: String? = null) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canAddExpenses, "إضافة مصروف") {
            if (guestStore != null) {
                guestStore.addExpense(companyId, title, amount, currentActor(), notes); notifySuccess("تم تسجيل المصروف")
            } else {
                finRepo.addExpense(companyId, title, amount, currentActor(), notes).onSuccess { notifySuccess("تم تسجيل المصروف") }.onFailure(::reportError)
            }
        }
    }

    fun cancelTransaction(txId: String, cancelOnly: Boolean = true) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageFinance, "إلغاء حركة مالية") {
            if (guestStore != null) {
                guestStore.cancelTx(txId, cancelOnly); notifySuccess("تم تحديث الحركة")
            } else {
                finRepo.cancelOrDeleteTransaction(txId, cancelOnly).onSuccess { notifySuccess("تم تحديث الحركة") }.onFailure(::reportError)
            }
        }
    }

    fun payDeletedDebt(debt: DeletedSubscriberDebt, amount: Double) = viewModelScope.launch {
        val rp = _uiState.value.rolePermissions
        requirePerm(rp.canCollectDebt || rp.canManageFinance, "تحصيل دين محذوف") {
            if (guestStore != null) {
                guestStore.payDeletedDebt(debt, amount, currentActor()); notifySuccess("تم تحصيل الدفعة")
            } else {
                finRepo.payDeletedSubscriberDebt(debt, amount, currentActor()).onSuccess { notifySuccess("تم تحصيل الدفعة") }.onFailure(::reportError)
            }
        }
    }

    fun saveRecurringExpense(expense: RecurringExpense) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canAddExpenses, "إدارة المصاريف الثابتة") {
            if (guestStore != null) {
                guestStore.saveRecurring(expense); notifySuccess("تم حفظ المصروف الثابت")
            } else {
                finRepo.saveRecurringExpense(expense).onSuccess { notifySuccess("تم حفظ المصروف الثابت") }.onFailure(::reportError)
            }
        }
    }

    fun processRecurringExpense(expense: RecurringExpense, recordNow: Boolean, skipNext: Boolean, togglePause: Boolean) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canAddExpenses, "تنفيذ مصروف ثابت") {
            if (guestStore != null) {
                guestStore.processRecurring(expense, recordNow, skipNext, togglePause, currentActor()); notifySuccess("تم التنفيذ")
            } else {
                finRepo.processRecurringExpenseAction(expense, recordNow, skipNext, togglePause, currentActor()).onSuccess { notifySuccess("تم التنفيذ") }.onFailure(::reportError)
            }
        }
    }

    fun createSettlement(companyId: String, actualReceived: Double, notes: String?) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canSettleCashbox, "تسوية الصندوق") {
            val kpis = _uiState.value.kpis
            val unsettledIds = _uiState.value.transactions.filter { !it.cancelled && !it.settled && (companyId.isBlank() || it.companyId == companyId) }.map { it.id }
            if (guestStore != null) {
                guestStore.createSettlement(companyId, kpis.openingCashbox, kpis.expectedCashboxBalance, actualReceived, unsettledIds, currentActor(), notes)
                notifySuccess("تم إتمام تسوية الصندوق")
            } else {
                finRepo.createCashboxSettlement(companyId, kpis.openingCashbox, kpis.expectedCashboxBalance, actualReceived, unsettledIds, currentActor(), notes)
                    .onSuccess { notifySuccess("تم إتمام تسوية الصندوق") }
                    .onFailure(::reportError)
            }
        }
    }

    fun cancelSettlement(settlement: SettlementRecord) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canSettleCashbox, "إلغاء التسوية") {
            if (guestStore != null) {
                guestStore.cancelSettlement(settlement); notifySuccess("تم إلغاء التسوية")
            } else {
                val linkedIds = _uiState.value.transactions.filter { it.settlementId == settlement.id }.map { it.id }
                finRepo.cancelSettlement(settlement, linkedIds).onSuccess { notifySuccess("تم إلغاء التسوية") }.onFailure(::reportError)
            }
        }
    }

    fun saveInventoryItem(item: InventoryItem) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageInventory, "إدارة المخزون") {
            if (guestStore != null) {
                guestStore.saveInventory(item); notifySuccess("تم حفظ المادة")
            } else {
                finRepo.saveInventoryItem(item).onSuccess { notifySuccess("تم حفظ المادة") }.onFailure(::reportError)
            }
        }
    }

    fun applyStockOp(item: InventoryItem, type: MovementType, qty: Long, cost: Double, refund: Double, notes: String?) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageInventory, "حركة المخزون") {
            if (guestStore != null) {
                guestStore.applyStockOp(item, type, qty, cost, refund, notes, currentActor()).onSuccess { notifySuccess("تم تسجيل حركة المخزون") }.onFailure(::reportError)
            } else {
                finRepo.applyInventoryStockOperation(item, type, qty, cost, refund, notes, currentActor()).onSuccess { notifySuccess("تم تسجيل حركة المخزون") }.onFailure(::reportError)
            }
        }
    }

    fun completePosSale(companyId: String, cart: List<PosCartLine>, subscriber: Subscriber?, walkInName: String, paymentType: String, paidAmount: Double) = viewModelScope.launch {
        val rp = _uiState.value.rolePermissions
        requirePerm(rp.canManageSalesAndInventory || rp.canManageInventory, "إصدار فاتورة بيع") {
            if (guestStore != null) {
                guestStore.completeSale(companyId, cart, subscriber, walkInName, paymentType, paidAmount, currentActor()).onSuccess { notifySuccess("تم إصدار فاتورة البيع") }.onFailure(::reportError)
            } else {
                finRepo.completePosSale(companyId, cart, subscriber, walkInName, paymentType, paidAmount, currentActor()).onSuccess { notifySuccess("تم إصدار فاتورة البيع") }.onFailure(::reportError)
            }
        }
    }

    fun cancelSale(sale: SaleRecord, refundToCredit: Boolean) = viewModelScope.launch {
        val rp = _uiState.value.rolePermissions
        requirePerm(rp.canManageSalesAndInventory || rp.canManageInventory || rp.canManageFinance, "إلغاء فاتورة البيع") {
            if (guestStore != null) {
                guestStore.cancelSale(sale, refundToCredit); notifySuccess("تم إلغاء الفاتورة")
            } else {
                val sub = _uiState.value.subscribers.firstOrNull { it.id == sale.subscriberId }
                finRepo.cancelSale(sale, sub, refundToCredit).onSuccess { notifySuccess("تم إلغاء الفاتورة") }.onFailure(::reportError)
            }
        }
    }

    fun saveTeamMember(member: TeamMember) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageTeam, "إدارة فريق العمل") {
            if (guestStore != null) {
                guestStore.saveTeam(member); notifySuccess("تم حفظ بيانات ${member.name}")
            } else {
                finRepo.saveTeamMember(member).onSuccess { notifySuccess("تم حفظ بيانات ${member.name}") }.onFailure(::reportError)
            }
        }
    }

    fun performTeamAction(member: TeamMember, actionType: String, amount: Double, pointsDelta: Long = 0L) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageTeam || _uiState.value.rolePermissions.canManageFinance, "حركة مالية للفريق") {
            if (guestStore != null) {
                guestStore.teamAction(member, actionType, amount, pointsDelta, currentActor()); notifySuccess("تم تنفيذ الحركة")
            } else {
                finRepo.performTeamFinancialAction(member, actionType, amount, pointsDelta, currentActor()).onSuccess { notifySuccess("تم تنفيذ الحركة") }.onFailure(::reportError)
            }
        }
    }

    fun deleteTeamMember(memberId: String) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageTeam, "حذف عضو فريق") {
            if (guestStore != null) {
                guestStore.deleteTeam(memberId); notifySuccess("تم حذف العضو")
            } else {
                finRepo.deleteTeamMember(memberId).onSuccess { notifySuccess("تم حذف العضو") }.onFailure(::reportError)
            }
        }
    }

    fun saveFieldTask(task: FieldTask) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageFieldTasks, "إدارة المهام الميدانية") {
            if (guestStore != null) {
                guestStore.saveTask(task)
                syncIncidentOnTaskUpdate(task)
                notifySuccess("تم حفظ المهمة")
            } else {
                finRepo.saveFieldTask(task)
                    .onSuccess {
                        syncIncidentOnTaskUpdate(task)
                        notifySuccess("تم حفظ المهمة")
                    }
                    .onFailure(::reportError)
            }
        }
    }

    private suspend fun syncIncidentOnTaskUpdate(task: FieldTask) {
        if (task.status != TaskStatus.COMPLETED.name) return
        val cid = task.companyId.ifBlank { activeCompanyIdForNoc() }
        val linkedIncident = _uiState.value.noc.incidentLinks.firstOrNull {
            it.taskId == task.id && it.status != "COMPLETED"
        }
        if (linkedIncident != null) {
            val updatedLink = linkedIncident.copy(status = "COMPLETED")
            if (_nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT && persistentNocRepo != null) {
                persistentNocRepo.saveIncidentLink(updatedLink)
                if (linkedIncident.outageId.isNotBlank()) {
                    persistentNocRepo.resolveOutage(cid, linkedIncident.outageId)
                }
                _uiState.value.noc.alertRecords.filter {
                    it.linkedTaskId == task.id || it.linkedOutageId == linkedIncident.outageId
                }.forEach { alert ->
                    persistentNocRepo.resolveAlert(cid, alert.id, currentActor())
                }
            } else {
                nocEngine.saveIncidentLink(updatedLink)
                if (linkedIncident.outageId.isNotBlank()) {
                    nocEngine.resolveOutage(linkedIncident.outageId)
                }
            }
        } else if (persistentNocRepo != null && _nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT) {
            _uiState.value.noc.alertRecords.filter { it.linkedTaskId == task.id }.forEach { alert ->
                persistentNocRepo.resolveAlert(cid, alert.id, currentActor())
            }
        }
        if (linkedIncident != null || !task.subscriberId.isNullOrBlank()) {
            val title = if (!task.subscriberName.isNullOrBlank()) {
                "اكتملت صيانة المشترك: ${task.subscriberName}"
            } else {
                "اكتمل إصلاح عطل الشبكة"
            }
            val body = "أنجز الفني ${task.assigneeName ?: currentActor()} المهمة: ${task.title}"
            if (guestStore != null) {
                guestStore.addNotification(cid, NotificationCategory.DEVICE_ALERT, title, body)
            } else {
                erpRepo.addNotification(cid, NotificationCategory.DEVICE_ALERT, title, body)
            }
        }
    }

    fun savePortalSettings(settings: PortalSettings) = viewModelScope.launch {
        if (guestStore != null) {
            guestStore.savePortal(settings); notifySuccess("تم حفظ إعدادات البوابة")
        } else {
            erpRepo.savePortalSettings(settings).onSuccess { notifySuccess("تم حفظ إعدادات البوابة") }.onFailure(::reportError)
        }
    }

    fun logMessage(companyId: String, channel: MessageChannel, recipientName: String, recipientPhone: String, templateName: String, previewText: String, notifTitle: String? = null, notifCat: NotificationCategory = NotificationCategory.SYSTEM) = viewModelScope.launch {
        if (guestStore != null) {
            guestStore.logMessage(companyId, channel, recipientName, recipientPhone, templateName, previewText, notifTitle, notifCat)
        } else {
            erpRepo.logMessageAndNotify(companyId, channel, recipientName, recipientPhone, templateName, previewText, notifTitle, notifCat).onFailure(::reportError)
        }
    }

    fun markNotificationRead(id: String, markAll: Boolean = false) = viewModelScope.launch {
        if (guestStore != null) {
            guestStore.markRead(id, markAll)
        } else {
            val allIds = if (markAll) _uiState.value.notifications.filter { !it.read }.map { it.id } else emptyList()
            erpRepo.markNotificationRead(id, allIds)
        }
    }

    fun updateThemeMode(mode: ThemeMode) = viewModelScope.launch { prefsRepo.updateThemeMode(mode) }
    fun updateDesignStyle(style: DesignStyle) = viewModelScope.launch { prefsRepo.updateDesignStyle(style) }
    fun updateDisplayScale(scale: DisplayScale) = viewModelScope.launch { prefsRepo.updateDisplayScale(scale) }
    fun updateLanguage(lang: AppLanguage) = viewModelScope.launch { prefsRepo.updateLanguage(lang) }
    fun updateFontFamily(font: AppFontFamily) = viewModelScope.launch { prefsRepo.updateFontFamily(font) }
    fun updatePrinterSettings(type: PrinterType, paper: PaperSize, name: String, direct: Boolean, preventDup: Boolean) = viewModelScope.launch {
        prefsRepo.updatePrinterSettings(type, paper, name, direct, preventDup); notifySuccess("تم حفظ إعدادات الطابعة")
    }
    fun updateBiometricLock(enabled: Boolean) = viewModelScope.launch { prefsRepo.updateBiometricLock(enabled) }
    fun updateThresholds(signalDbm: Int, ccqPct: Int, opticalDbm: Double, tempC: Double) = viewModelScope.launch {
        prefsRepo.updateAlertThresholds(signalDbm, ccqPct, opticalDbm, tempC); notifySuccess("تم حفظ العتبات")
    }
    fun toggleDesktopSidebar() = viewModelScope.launch { prefsRepo.toggleDesktopSidebar() }
    fun updateFeatureStoriesVisible(visible: Boolean) = viewModelScope.launch { prefsRepo.updateFeatureStoriesVisible(visible) }
    fun updateCustomActorName(name: String) = viewModelScope.launch {
        prefsRepo.updateCustomActorName(name)
        notifySuccess("تم تحديث اسم المدير في السجلات")
    }
    fun updatePrivacyHideProfits(hide: Boolean) = viewModelScope.launch { prefsRepo.updatePrivacyHideProfits(hide) }
    fun updatePrintTemplate(header: String, footer: String, showDebt: Boolean, showUsername: Boolean) = viewModelScope.launch {
        prefsRepo.updatePrintTemplate(header, footer, showDebt, showUsername)
        notifySuccess("تم حفظ قالب الطباعة")
    }
    // Phase 7B.4: ordered subscriber-device (CPE/ONT) credential profiles.
    // Secrets are encrypted via Keystore in the repository; UI never receives plaintext back.
    fun nocSaveCpeCredentialProfile(
        id: String,
        family: com.example.noc.model.CpeCredentialFamily,
        username: String,
        secret: String,
        label: String = "",
        apiEnabled: Boolean = true,
        apiPort: Int = 8728,
        apiUseTls: Boolean = false
    ) = viewModelScope.launch {
        val repo = persistentNocRepo ?: return@launch
        repo.saveCpeCredentialProfile(
            id = id, companyId = activeCompanyIdForNoc(), family = family,
            username = username, plaintextSecret = secret, label = label,
            apiEnabled = apiEnabled, apiPort = apiPort, apiUseTls = apiUseTls
        )
        notifySuccess("تم حفظ بيانات الدخول مشفّرة")
    }
    fun nocDeleteCpeCredentialProfile(id: String) = viewModelScope.launch {
        persistentNocRepo?.deleteCpeCredentialProfile(id, activeCompanyIdForNoc())
        notifySuccess("تم حذف ملف الاعتماد")
    }
    fun nocReorderCpeCredentialProfiles(family: com.example.noc.model.CpeCredentialFamily, orderedIds: List<String>) = viewModelScope.launch {
        persistentNocRepo?.reorderCpeCredentialProfiles(activeCompanyIdForNoc(), family, orderedIds)
    }
    // Phase 7B.5: explicit, approved, one-shot CPE/ONT info fetch.
    // Routing: Devices/SubscriberDetail (NetworkDevice) and Tower Monitoring (NocNode)
    // both funnel into CpeDeviceInfoService -> credential resolver -> CpeDeviceDrivers
    // over the shared RoutingDeviceTransport (relay disabled = fail-closed).
    fun nocFetchCpeForDevice(deviceId: String, profileId: String, approved: Boolean) {
        val device = _uiState.value.networkDevices.firstOrNull { it.id == deviceId } ?: return
        runCpeFetch(
            com.example.noc.engine.CpeFetchTarget(device.companyId, device.name, device.ipAddress, device.vendor, device.model),
            profileId, approved
        )
    }
    fun nocFetchCpeForNode(nodeId: String, profileId: String, approved: Boolean) {
        val node = _uiState.value.noc.nodes.firstOrNull { it.id == nodeId } ?: return
        runCpeFetch(
            com.example.noc.engine.CpeFetchTarget(node.companyId, node.name, node.ipAddress, node.vendor, node.firmwareVersion),
            profileId, approved
        )
    }
    private fun runCpeFetch(target: com.example.noc.engine.CpeFetchTarget, profileId: String, approved: Boolean) {
        val repo = persistentNocRepo ?: return
        _uiState.update {
            it.copy(cpeFetch = com.example.noc.engine.CpeFetchResult(status = com.example.noc.engine.CpeFetchStatus.RUNNING, deviceLabel = target.label, hostLine = target.host))
        }
        viewModelScope.launch {
            val result = com.example.noc.engine.CpeDeviceInfoService.fetch(repo, routingTransport, target, activeCompanyIdForNoc(), profileId, approved)
            _uiState.update { it.copy(cpeFetch = result) }
        }
    }
    fun nocClearCpeFetch() = _uiState.update { it.copy(cpeFetch = com.example.noc.engine.CpeFetchResult()) }
    fun clearSavedAccountOverrides() = viewModelScope.launch {
        prefsRepo.clearSavedAccountOverrides()
        notifySuccess("تم مسح الحسابات المحفوظة والتفضيلات المحلية")
    }

    fun probeAllDevices() = viewModelScope.launch {
        val devs = _uiState.value.networkDevices
        val semaphore = Semaphore(4)
        coroutineScope {
            devs.map { d ->
                async {
                    semaphore.withPermit {
                        _uiState.update { it.copy(probingDeviceId = d.id) }
                        val result = NetworkProbeHelper.probeHost(d.ipAddress)
                        _uiState.update { it.copy(probeResults = it.probeResults + (d.id to result.detail)) }
                        val updated = d.copy(online = result.reachable, lastCheckedText = if (result.reachable) "${result.latencyMs}ms" else "تعذر الوصول")
                        if (guestStore != null) guestStore.saveDevice(updated) else erpRepo.saveNetworkDevice(updated)
                    }
                }
            }.awaitAll()
        }
        val cid = _uiState.value.activeCompany?.id
        if (cid != null && persistentNocRepo != null && _nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT) {
            persistentNocRepo.syncLinkedErpDevices(cid, _uiState.value.networkDevices, _uiState.value.subscribers)
        }
        _uiState.update { it.copy(probingDeviceId = null) }
        notifySuccess("اكتمل فحص جميع الأجهزة (${devs.size})")
    }

    fun createActivationRequest(req: ActivationRequest) = saveFieldTask(req.toFieldTask(userId))

    fun approveActivationRequest(req: ActivationRequest) = viewModelScope.launch {
        val pkg = _uiState.value.packages.firstOrNull { it.id == req.packageId } ?: _uiState.value.packages.firstOrNull()
        val now = System.currentTimeMillis()
        val days = pkg?.durationDays ?: 30L
        val sub = Subscriber(
            companyId = req.companyId,
            fullName = req.subscriberName,
            username = req.username.ifBlank { req.subscriberName.take(8) },
            phone = req.phone,
            packageId = pkg?.id ?: req.packageId,
            packageName = pkg?.name ?: req.packageName,
            status = SubscriberStatus.ACTIVE.name,
            online = true,
            packagePrice = pkg?.sellingPrice ?: 0.0,
            remainingDays = days,
            expiryDateMillis = now + days * 86_400_000L,
            managerName = req.requestedBy,
            notes = req.notes.ifBlank { null }
        )
        val updatedReq = req.copy(status = "APPROVED").toFieldTask(userId)
        if (guestStore != null) {
            guestStore.saveTask(updatedReq)
            guestStore.saveSubscriber(sub, PaymentMode.CASH, pkg?.sellingPrice ?: 0.0, pkg?.purchaseCost ?: 0.0, currentActor())
        } else {
            finRepo.saveFieldTask(updatedReq)
            erpRepo.saveSubscriber(sub, PaymentMode.CASH, pkg?.sellingPrice ?: 0.0, pkg?.purchaseCost ?: 0.0, currentActor())
        }
        notifySuccess("تمت الموافقة وتفعيل ${req.subscriberName}")
    }

    fun rejectActivationRequest(req: ActivationRequest) = viewModelScope.launch {
        val updatedReq = req.copy(status = "REJECTED").toFieldTask(userId)
        if (guestStore != null) guestStore.saveTask(updatedReq) else finRepo.saveFieldTask(updatedReq)
        notifySuccess("تم رفض طلب التفعيل")
    }

    fun resetUiDefaults() = viewModelScope.launch {
        prefsRepo.updateThemeMode(ThemeMode.DARK)
        prefsRepo.updateDesignStyle(DesignStyle.MODERN)
        prefsRepo.updateDisplayScale(DisplayScale.NORMAL)
        prefsRepo.updateLanguage(AppLanguage.AR)
        prefsRepo.updateFontFamily(AppFontFamily.CAIRO)
        notifySuccess("تمت استعادة الإعدادات الافتراضية")
    }

    fun buildJsonBackup(): String {
        val st = _uiState.value
        val scopedCompanies = if (!st.prefs.allCompaniesCombined && st.activeCompany != null) {
            listOf(st.activeCompany)
        } else {
            st.companies
        }
        return finRepo.buildBackupJson(scopedCompanies, st.packages, st.subscribers, st.inventoryItems, st.transactions)
    }

    // --- NOC (Network Operations Center) Actions ---

    fun nocSetWorkspaceMode(mode: NocWorkspaceMode) {
        if (mode == NocWorkspaceMode.LIVE_PERSISTENT && persistentNocRepo == null) {
            notifySuccess("التخزين المحلي Room غير متوفر في هذه الجلسة؛ يتم استخدام وضع المحاكاة")
            return
        }
        _nocWorkspaceMode.value = mode
        notifySuccess(
            if (mode == NocWorkspaceMode.LIVE_PERSISTENT) "تم التبديل إلى الشبكة الفعلية المحفوظة (Room)"
            else "تم التبديل إلى وضع المحاكاة التجريبية المعزول"
        )
    }

    fun nocRefreshLanReachability() = viewModelScope.launch {
        val monitor = lanMonitor ?: return@launch
        val snap = monitor.evaluateNetworkPath(computeTargetSubnets(_uiState.value))
        notifySuccess("حالة المسار: ${snap.mode.name}")
    }

    fun nocRunBoundedSweep() = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canRunNetworkProbes, "تشغيل فحص الشبكة") {
            val cid = activeCompanyIdForNoc()
            val coordinator = probeCoordinator
            if (_nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT && coordinator != null) {
                val res = coordinator.runBoundedSweep(
                    companyId = cid,
                    nodes = _uiState.value.noc.nodes,
                    credentials = _uiState.value.noc.credentialProfiles,
                    subscribers = _uiState.value.subscribers
                )
                res.onSuccess { online ->
                    notifySuccess("اكتمل الفحص المتزامن لـ ${_uiState.value.noc.nodes.size} عقد (متصل: $online)")
                }.onFailure(::reportError)
            } else {
                val nodes = _uiState.value.noc.nodes
                nodes.forEach { n -> nocEngine.probeNodeLan(n) }
                notifySuccess("تم فحص عقد المحاكاة (${nodes.size})")
            }
        }
    }

    fun nocCancelSweep() {
        val cancelled = probeCoordinator?.cancelActiveSweep() == true
        notifySuccess(if (cancelled) "تم إرسال أمر إيقاف الفحص الجاري" else "لا يوجد فحص جارٍ حالياً")
    }

    fun nocSaveRegion(region: NocRegion) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageNocTopology, "تعديل طوبولوجيا الشبكة") {
            val repo = persistentNocRepo
            if (repo != null && _nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT) {
                repo.saveRegion(region.copy(companyId = region.companyId.ifBlank { activeCompanyIdForNoc() }))
                notifySuccess("تم حفظ المنطقة: ${region.name}")
            } else notifySuccess("تحرير المناطق متاح في الوضع الفعلي (Room)")
        }
    }

    fun nocDeleteRegion(id: String) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageNocTopology, "حذف منطقة الشبكة") {
            persistentNocRepo?.deleteRegion(id, activeCompanyIdForNoc())
            notifySuccess("تم حذف المنطقة")
        }
    }

    fun nocSavePop(pop: NocPop) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageNocTopology, "حفظ نقطة POP") {
            val repo = persistentNocRepo
            if (repo != null && _nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT) {
                repo.savePop(pop.copy(companyId = pop.companyId.ifBlank { activeCompanyIdForNoc() }))
                notifySuccess("تم حفظ نقطة التوزيع: ${pop.name}")
            }
        }
    }

    fun nocDeletePop(id: String) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageNocTopology, "حذف نقطة POP") {
            persistentNocRepo?.deletePop(id, activeCompanyIdForNoc())
            notifySuccess("تم حذف POP")
        }
    }

    fun nocSaveSite(site: NocSite) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageNocTopology, "حفظ البرج") {
            val cid = site.companyId.ifBlank { activeCompanyIdForNoc() }
            val repo = persistentNocRepo
            if (repo != null && _nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT) {
                repo.saveSite(site.copy(companyId = cid))
                notifySuccess("تم حفظ البرج: ${site.name}")
            } else {
                nocEngine.addSite(cid, site.name, site.code, site.area)
                notifySuccess("تمت إضافة البرج لوضع المحاكاة: ${site.name}")
            }
        }
    }

    fun nocDeleteSite(id: String) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageNocTopology, "حذف البرج") {
            persistentNocRepo?.deleteSite(id, activeCompanyIdForNoc())
            notifySuccess("تم حذف البرج")
        }
    }

    fun nocSaveSector(sector: NocSector) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageNocTopology, "حفظ السكتور") {
            val cid = sector.companyId.ifBlank { activeCompanyIdForNoc() }
            val repo = persistentNocRepo
            if (repo != null && _nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT) {
                repo.saveSector(sector.copy(companyId = cid))
                notifySuccess("تم حفظ السكتور: ${sector.name}")
            } else {
                nocEngine.addSector(cid, sector.siteId, sector.name, sector.technology, sector.azimuthDeg, sector.frequencyMhz)
                notifySuccess("تمت إضافة السكتور: ${sector.name}")
            }
        }
    }

    fun nocDeleteSector(id: String) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageNocTopology, "حذف السكتور") {
            persistentNocRepo?.deleteSector(id, activeCompanyIdForNoc())
            notifySuccess("تم حذف السكتور")
        }
    }

    fun nocSaveDirectionalLink(link: NocDirectionalLink) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageNocTopology, "حفظ الرابط الاتجاهي") {
            val cid = link.companyId.ifBlank { activeCompanyIdForNoc() }
            persistentNocRepo?.saveLink(link.copy(companyId = cid))
            notifySuccess("تم حفظ الرابط الاتجاهي: ${link.label}")
        }
    }

    fun nocDeleteDirectionalLink(id: String) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageNocTopology, "حذف الرابط") {
            persistentNocRepo?.deleteLink(id, activeCompanyIdForNoc())
            notifySuccess("تم حذف الرابط")
        }
    }

    fun nocSaveNode(node: NocNode) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageNocTopology, "حفظ عقدة الجهاز") {
            val cid = node.companyId.ifBlank { activeCompanyIdForNoc() }
            val repo = persistentNocRepo
            if (repo != null && _nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT) {
                repo.saveNode(node.copy(companyId = cid), _uiState.value.subscribers)
                notifySuccess("تم حفظ العقدة والتبعية: ${node.name}")
            } else {
                notifySuccess("حفظ وتعديل العقد متاح في الوضع الفعلي (Room)")
            }
        }
    }

    fun nocDeleteNode(id: String) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageNocTopology, "حذف العقدة") {
            persistentNocRepo?.deleteNode(id, activeCompanyIdForNoc(), _uiState.value.subscribers)
            notifySuccess("تم حذف العقدة")
        }
    }

    fun nocSaveSubscriberBinding(binding: NocSubscriberBinding) = viewModelScope.launch {
        val cid = binding.companyId.ifBlank { activeCompanyIdForNoc() }
        val clean = binding.copy(companyId = cid)
        val repo = persistentNocRepo
        if (repo != null && _nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT) {
            repo.saveSubscriberBinding(clean)
            if (!clean.distributionBoxId.isNullOrBlank() && clean.boxPortNumber != null) {
                val existingPort = _uiState.value.noc.boxPorts.firstOrNull {
                    it.boxId == clean.distributionBoxId && it.portNumber == clean.boxPortNumber
                }
                repo.saveBoxPort(
                    (existingPort ?: com.example.noc.model.DistributionBoxPort(
                        id = "bp_${clean.distributionBoxId}_${clean.boxPortNumber}",
                        companyId = cid,
                        boxId = clean.distributionBoxId,
                        portNumber = clean.boxPortNumber
                    )).copy(
                        status = BoxPortStatus.ASSIGNED,
                        onuId = clean.onuId ?: existingPort?.onuId,
                        subscriberId = clean.subscriberId
                    )
                )
            }
            repo.recomputeCompanyRca(cid, _uiState.value.subscribers)
        }
        notifySuccess("تم ربط المشترك بالبرج والسكتر وخط الألياف بنجاح")
    }

    fun nocDeleteSubscriberBinding(subscriberId: String) = viewModelScope.launch {
        persistentNocRepo?.deleteSubscriberBinding(subscriberId, activeCompanyIdForNoc())
        notifySuccess("تم فك ارتباط المشترك")
    }

    fun nocSaveCredentialProfile(
        id: String,
        label: String,
        host: String,
        port: Int,
        protocol: ManagementProtocol,
        username: String,
        secret: String,
        snmpPrivProtocol: String,
        sshHostKeyPin: String = ""
    ) = viewModelScope.launch {
        val repo = persistentNocRepo ?: return@launch
        val cid = activeCompanyIdForNoc()
        try {
            repo.saveCredentialProfile(
                id = id,
                companyId = cid,
                label = label,
                host = host,
                port = port,
                protocol = protocol,
                username = username,
                plaintextSecret = secret,
                snmpPrivProtocol = snmpPrivProtocol,
                readOnlyEnforced = true,
                sshHostKeyPin = sshHostKeyPin
            )
        } catch (_: IllegalArgumentException) {
            _uiState.update { it.copy(snackbarMessage = "تعذّر الحفظ. تحقق من نطاق الحساب وأعد إدخال بيانات القراءة فقط") }
            return@launch
        }
        notifySuccess("تم تشفير وحفظ بيانات الوصول عبر AndroidKeyStore")
    }

    fun nocDeleteCredentialProfile(id: String) = viewModelScope.launch {
        persistentNocRepo?.deleteCredential(id, activeCompanyIdForNoc())
        notifySuccess("تم حذف ملف الاعتماد")
    }

    fun nocToggleNodeOutage(nodeId: String) {
        if (_nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT && persistentNocRepo != null) {
            val target = _uiState.value.noc.nodes.firstOrNull { it.id == nodeId } ?: return
            viewModelScope.launch {
                val toggled = target.copy(
                    rawReachable = !target.rawReachable,
                    state = if (target.rawReachable) NocNodeState.OFFLINE else NocNodeState.ONLINE
                )
                persistentNocRepo.saveNode(toggled, _uiState.value.subscribers)
                notifySuccess("تم تحديث حالة العقدة وإعادة تقييم RCA")
            }
        } else {
            nocEngine.toggleNodeOutage(nodeId)
            notifySuccess("تم تحديث حالة العقدة وتشغيل تحليل السبب الجذري RCA")
        }
    }

    fun nocToggleSitePowerOutage(siteId: String) {
        if (_nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT && persistentNocRepo != null) {
            val site = _uiState.value.noc.sites.firstOrNull { it.id == siteId } ?: return
            viewModelScope.launch {
                val next = if (!site.gridPowerOn && site.upsBatteryPct <= 0) {
                    site.copy(gridPowerOn = true, upsBatteryPct = 95, upsRuntimeMin = 160)
                } else {
                    site.copy(gridPowerOn = false, upsBatteryPct = 0, upsRuntimeMin = 0)
                }
                persistentNocRepo.saveSite(next)
                persistentNocRepo.recomputeCompanyRca(site.companyId, _uiState.value.subscribers)
                notifySuccess("تم تحديث حالة الطاقة/UPS للبرج")
            }
        } else {
            nocEngine.toggleSitePowerOutage(siteId)
            notifySuccess("تم تحديث حالة الطاقة/UPS للبرج")
        }
    }

    fun nocToggleTunnelDisconnect(siteId: String) {
        nocEngine.toggleTunnelDisconnect(siteId)
        notifySuccess("تم تحديث حالة نفق WireGuard / الوكيل")
    }

    fun nocSimulateCounterReset(sessionId: String) {
        notifySuccess(nocEngine.simulateCounterReset(sessionId))
    }

    fun nocSimulateDuplicateInterim(sessionId: String) {
        notifySuccess(nocEngine.simulateDuplicateInterim(sessionId))
    }

    fun nocSimulateStaleSession(sessionId: String) {
        notifySuccess(nocEngine.simulateStaleSession(sessionId))
    }

    fun nocAcknowledgeOutage(outageId: String) {
        if (_nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT && persistentNocRepo != null) {
            viewModelScope.launch {
                persistentNocRepo.acknowledgeOutage(activeCompanyIdForNoc(), outageId, currentActor())
            }
        } else {
            nocEngine.acknowledgeOutage(outageId, currentActor())
        }
        notifySuccess("تم استلام تنبيه العطل")
    }

    fun nocResolveOutage(outageId: String) {
        if (_nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT && persistentNocRepo != null) {
            viewModelScope.launch {
                persistentNocRepo.resolveOutage(activeCompanyIdForNoc(), outageId)
            }
        } else {
            nocEngine.resolveOutage(outageId)
        }
        notifySuccess("تم إغلاق العطل وإعادة التحقق")
    }

    fun nocCreateTicketFromOutage(outage: NocOutage, assignee: TeamMember?) {
        val cid = _uiState.value.activeCompany?.id ?: outage.companyId.ifBlank { activeCompanyIdForNoc() }
        val generatedTaskId = "noc_tsk_${UUID.randomUUID().toString().take(8)}"
        val task = FieldTask(
            id = generatedTaskId,
            userId = userId,
            companyId = cid,
            title = "صيانة NOC (${outage.targetType.labelAr}): ${outage.rootNodeName}",
            taskType = com.example.data.model.TaskType.MAINTENANCE.name,
            priority = if (outage.severity == com.example.noc.model.OutageSeverity.CRITICAL)
                com.example.data.model.TaskPriority.URGENT.name else com.example.data.model.TaskPriority.HIGH.name,
            status = com.example.data.model.TaskStatus.NEW.name,
            description = "${outage.probableCause} (المتأثرون: ${outage.affectedSubscribersCount} مشترك · ${outage.confidenceLevel.labelAr})",
            assigneeId = assignee?.id,
            assigneeName = assignee?.name
        )
        viewModelScope.launch {
            val persistedTaskId = if (guestStore != null) {
                guestStore.saveTask(task)
            } else {
                finRepo.saveFieldTask(task).getOrNull() ?: generatedTaskId
            }

            val notifTitle = "تنبيه عطل NOC: ${outage.rootNodeName}"
            val notifBody = "${outage.title} — المعيّن: ${assignee?.name ?: "غير معيّن"} · المتأثرون: ${outage.affectedSubscribersCount}"
            val notifId = if (guestStore != null) {
                guestStore.addNotification(cid, NotificationCategory.DEVICE_ALERT, notifTitle, notifBody)
            } else {
                erpRepo.addNotification(cid, NotificationCategory.DEVICE_ALERT, notifTitle, notifBody).getOrNull()
            }

            val incidentRecord = IncidentLinkRecord(
                id = "inc_${UUID.randomUUID().toString().take(8)}",
                companyId = cid,
                outageId = outage.id,
                taskId = persistedTaskId,
                assigneeId = assignee?.id,
                assigneeName = assignee?.name,
                notificationId = notifId,
                status = "DISPATCHED"
            )
            if (_nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT && persistentNocRepo != null) {
                persistentNocRepo.saveIncidentLink(incidentRecord)
                persistentNocRepo.linkOutageTask(cid, outage.id, persistedTaskId, notifId)
            } else {
                nocEngine.saveIncidentLink(incidentRecord)
                nocEngine.linkOutageTask(outage.id, persistedTaskId)
            }
            notifySuccess("تم إنشاء تذكرة الصيانة، تعيين الفني، وإصدار تنبيه العطل")
        }
    }

    /**
     * Unified End-to-End Subscriber Incident Workflow:
     * Creates a linked NocOutage + FieldTask + AppNotification + IncidentLinkRecord
     * directly from a subscriber workspace so NOC, Field, Notifications, and History stay synchronized.
     */
    fun nocCreateSubscriberIncident(
        subscriber: Subscriber,
        summary: String,
        assignee: TeamMember?,
        severity: OutageSeverity = OutageSeverity.WARNING
    ) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageFieldTasks, "إنشاء بلاغ عطل للمشترك") {
            val cid = subscriber.companyId.ifBlank { activeCompanyIdForNoc() }
            val assoc = _uiState.value.noc.subscriberAssociations.firstOrNull { it.subscriberId == subscriber.id }
            val siteId = assoc?.siteId ?: "site_sub_${subscriber.id.take(6)}"
            val siteName = assoc?.siteName ?: subscriber.sector ?: subscriber.area ?: "Subscriber Link"
            val rootNodeId = assoc?.cpeNodeId ?: assoc?.oltId ?: subscriber.id
            val rootNodeName = assoc?.cpeDeviceName ?: assoc?.oltName ?: subscriber.fullName
            val outageId = "out_sub_${UUID.randomUUID().toString().take(8)}"
            val taskId = "tsk_sub_${UUID.randomUUID().toString().take(8)}"
            val now = System.currentTimeMillis()
            val cleanSummary = summary.trim().ifBlank { "عطل اتصال لدى المشترك ${subscriber.fullName}" }

            val task = FieldTask(
                id = taskId,
                userId = userId,
                companyId = cid,
                title = "متابعة عطل: ${subscriber.fullName}",
                taskType = com.example.data.model.TaskType.MAINTENANCE.name,
                priority = if (severity == OutageSeverity.CRITICAL) com.example.data.model.TaskPriority.URGENT.name
                else com.example.data.model.TaskPriority.HIGH.name,
                status = TaskStatus.NEW.name,
                description = cleanSummary,
                subscriberId = subscriber.id,
                subscriberName = subscriber.fullName,
                assigneeId = assignee?.id,
                assigneeName = assignee?.name
            )
            val persistedTaskId = if (guestStore != null) {
                guestStore.saveTask(task)
            } else {
                finRepo.saveFieldTask(task).getOrNull() ?: taskId
            }

            val notifTitle = "بلاغ عطل مشترك: ${subscriber.fullName}"
            val notifBody = "$cleanSummary — الفني: ${assignee?.name ?: "غير معيّن"}"
            val notifId = if (guestStore != null) {
                guestStore.addNotification(cid, NotificationCategory.DEVICE_ALERT, notifTitle, notifBody)
            } else {
                erpRepo.addNotification(cid, NotificationCategory.DEVICE_ALERT, notifTitle, notifBody).getOrNull()
            }

            val outage = NocOutage(
                id = outageId,
                companyId = cid,
                siteId = siteId,
                siteName = siteName,
                sectorId = assoc?.sectorId,
                rootNodeId = rootNodeId,
                rootNodeName = rootNodeName,
                title = "بلاغ مشترك: ${subscriber.fullName} (${subscriber.username})",
                severity = severity,
                status = OutageStatus.OPEN,
                probableCause = cleanSummary,
                confidencePct = if (assoc?.status == com.example.noc.model.SubscriberAssociationStatus.VERIFIED) 85 else 55,
                affectedNodeIds = listOfNotNull(assoc?.cpeNodeId, assoc?.oltId),
                affectedSectorIds = listOfNotNull(assoc?.sectorId),
                affectedSubscribersCount = 1,
                startedAtMillis = now,
                linkedTaskId = persistedTaskId,
                targetType = if (assoc?.onuId != null) OutageTargetType.PON_PORT else OutageTargetType.NODE,
                targetId = rootNodeId,
                confidenceLevel = if (assoc?.status == com.example.noc.model.SubscriberAssociationStatus.VERIFIED)
                    OutageConfidenceLevel.MODERATE else OutageConfidenceLevel.INSUFFICIENT_EVIDENCE,
                measurementSufficiencyNote = assoc?.reasonsAr?.joinToString(" · ").orEmpty(),
                notificationIds = listOfNotNull(notifId)
            )
            val incident = IncidentLinkRecord(
                id = "inc_${UUID.randomUUID().toString().take(8)}",
                companyId = cid,
                outageId = outageId,
                taskId = persistedTaskId,
                assigneeId = assignee?.id,
                assigneeName = assignee?.name,
                notificationId = notifId,
                createdAtMillis = now,
                status = "DISPATCHED"
            )
            if (_nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT && persistentNocRepo != null) {
                persistentNocRepo.saveOutage(outage)
                persistentNocRepo.saveIncidentLink(incident)
            } else {
                nocEngine.saveOutage(outage)
                nocEngine.saveIncidentLink(incident)
            }
            notifySuccess("تم فتح بلاغ العطل وتعيين الفني وربطه بمركز NOC")
        }
    }

    fun nocAddSite(name: String, code: String, area: String) {
        val cid = activeCompanyIdForNoc()
        if (_nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT && persistentNocRepo != null) {
            viewModelScope.launch {
                persistentNocRepo.saveSite(
                    NocSite(
                        id = "site_${UUID.randomUUID().toString().take(8)}",
                        companyId = cid,
                        name = name.trim(),
                        code = code.trim().uppercase(),
                        area = area.trim(),
                        agentStatus = com.example.noc.model.TunnelStatus.UNCONFIGURED,
                        telemetrySource = TelemetrySource.LAN_ICMP_TCP,
                        freshness = DataFreshness.UNKNOWN
                    )
                )
            }
        } else {
            nocEngine.addSite(cid, name, code, area)
        }
        notifySuccess("تمت إضافة البرج / الموقع: $name")
    }

    fun nocAddSector(siteId: String, name: String, tech: SectorTechnology, azimuth: Int, freqMhz: Int) {
        val cid = activeCompanyIdForNoc()
        if (_nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT && persistentNocRepo != null) {
            viewModelScope.launch {
                persistentNocRepo.saveSector(
                    NocSector(
                        id = "sec_${UUID.randomUUID().toString().take(8)}",
                        companyId = cid,
                        siteId = siteId,
                        name = name.trim(),
                        technology = tech,
                        azimuthDeg = azimuth,
                        frequencyMhz = freqMhz,
                        telemetrySource = TelemetrySource.LAN_ICMP_TCP,
                        freshness = DataFreshness.UNKNOWN
                    )
                )
            }
        } else {
            nocEngine.addSector(cid, siteId, name, tech, azimuth, freqMhz)
        }
        notifySuccess("تمت إضافة السكتور / المنفذ: $name")
    }

    fun nocProbeNodeLan(node: NocNode) = viewModelScope.launch {
        if (_nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT && probeCoordinator != null) {
            val matchingCred = _uiState.value.noc.credentialProfiles.firstOrNull {
                it.host.equals(node.ipAddress, ignoreCase = true)
            }
            val outcome = probeCoordinator.probeSingleNodeAndPersist(
                node = node,
                credential = matchingCred,
                secretOverride = null,
                subscribers = _uiState.value.subscribers
            )
            _liveProbeLog.value = "${node.name}: ${outcome.summary}"
            notifySuccess("${node.name}: ${outcome.summary}")
        } else {
            val msg = nocEngine.probeNodeLan(node)
            _liveProbeLog.value = "${node.name}: $msg"
            notifySuccess("${node.name}: $msg")
        }
    }

    fun nocProbeMikroTikReadOnly(
        host: String,
        port: Int,
        useHttps: Boolean,
        username: String,
        password: String
    ) = nocCollectMikroTikBundle(
        host = host,
        port = port,
        protocol = ManagementProtocol.ROUTEROS_REST,
        username = username,
        secret = password,
        bindNodeId = null
    )

    private var routerSampling = false

    fun nocCollectMikroTikBundle(
        host: String,
        port: Int,
        protocol: ManagementProtocol,
        username: String,
        secret: String,
        bindNodeId: String? = null,
        profileId: String? = null
    ) = viewModelScope.launch {
        if (routerSampling || !_uiState.value.rolePermissions.canRunNetworkProbes) return@launch
        val cid = _uiState.value.activeCompany?.id ?: run {
            _liveProbeLog.value = "اختر شركة واحدة أولاً"
            return@launch
        }
        if (profileId != null && _nocWorkspaceMode.value != NocWorkspaceMode.LIVE_PERSISTENT) {
            _liveProbeLog.value = "فعّل الوضع الحي أولاً · Select Live mode"
            return@launch
        }
        routerSampling = true
        try {
            val count = if (profileId == null) 1 else 3
            repeat(count) { index ->
                if (index > 0) kotlinx.coroutines.delay(3000)
                if (_uiState.value.activeCompany?.id != cid || !_uiState.value.rolePermissions.canRunNetworkProbes ||
                    (profileId != null && _nocWorkspaceMode.value != NocWorkspaceMode.LIVE_PERSISTENT)) return@launch
                _liveProbeLog.value = "MikroTik · ${index + 1}/$count …"
                val matchedCred = _uiState.value.noc.credentialProfiles.singleOrNull {
                    (profileId == null || it.id == profileId) && ProductionReadOnlyGuard.matchesProfile(it, cid, host, protocol, port) &&
                        it.username == username.trim()
                }
                if (profileId != null && matchedCred == null) {
                    _liveProbeLog.value = "ملف القراءة غير متاح"
                    return@launch
                }
                val effectiveSecret = secret.ifBlank {
                    if (matchedCred != null && persistentNocRepo != null) {
                        persistentNocRepo.resolveDecryptedSecret(matchedCred)
                    } else ""
                }
                val handle = com.example.noc.contracts.RouterOsCredentialHandle(
                    host = host.trim(),
                    port = port,
                    protocolKind = when (protocol) {
                        ManagementProtocol.ROUTEROS_API_PLAIN -> MikroTikProtocolKind.BINARY_API_8728
                        ManagementProtocol.ROUTEROS_API_TLS -> MikroTikProtocolKind.BINARY_API_TLS_8729
                        else -> MikroTikProtocolKind.REST_V7_HTTPS
                    },
                    username = username.trim(),
                    useReadOnlyEnforced = true
                )
                val outcome = when (handle.protocolKind) {
                    MikroTikProtocolKind.REST_V7_HTTPS -> MikroTikRestTransportChannel().collectFullTelemetry(handle, effectiveSecret)
                    MikroTikProtocolKind.BINARY_API_8728 -> MikroTikBinaryApiChannel(MikroTikProtocolKind.BINARY_API_8728).collectFullTelemetry(handle, effectiveSecret)
                    MikroTikProtocolKind.BINARY_API_TLS_8729 -> MikroTikBinaryApiChannel(MikroTikProtocolKind.BINARY_API_TLS_8729).collectFullTelemetry(handle, effectiveSecret)
                    MikroTikProtocolKind.SNMP -> CompanyApiOutcome.Unconfigured("استخدم جامع SNMP لأهداف SNMP")
                }
                when (outcome) {
                    is CompanyApiOutcome.Success -> {
                        if (_uiState.value.activeCompany?.id != cid) return@launch
                        val b = outcome.data
                        val summary = buildString {
                            appendLine("MikroTik · ${index + 1}/$count")
                            b.interfaces.filter { it.type != "pppoe-in" }.take(8).forEach { iface ->
                                appendLine("${iface.name} · ${if (iface.running) "UP" else "DOWN"} · RX ${iface.rxBytes.takeIf { it >= 0 } ?: "—"} B · TX ${iface.txBytes.takeIf { it >= 0 } ?: "—"} B")
                            }
                            appendLine("✓ ${b.identity.identityName} (${b.identity.boardName}) | RouterOS ${b.identity.routerOsVersion}")
                            appendLine("CPU: ${b.identity.cpuLoadPct}% · Uptime: ${b.identity.uptimeText} · Latency: ${b.latencyMs}ms")
                            appendLine("Interfaces: ${b.interfaces.size} (UP: ${b.interfaces.count { it.running }}) · Active PPPoE: ${if ("active sessions unavailable" in b.unsupportedFeatures) "—" else b.activeSessions.size} · Wireless: ${b.wirelessStations.size}")
                            if (b.unsupportedFeatures.isNotEmpty()) {
                                appendLine("UNSUPPORTED: ${b.unsupportedFeatures.joinToString(", ")}")
                            }
                        }.trim()
                        _liveProbeLog.value = summary
                        val repo = persistentNocRepo
                        if (repo != null && _nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT) {
                            val targetNode = _uiState.value.noc.nodes.singleOrNull {
                                it.companyId == cid && it.ipAddress.equals(host.trim(), true) && (bindNodeId == null || it.id == bindNodeId)
                            }
                            val now = System.currentTimeMillis()
                            val nodeToUpdate = targetNode?.copy(
                                firmwareVersion = b.identity.routerOsVersion,
                                rawReachable = true,
                                state = NocNodeState.ONLINE,
                                cpuPct = b.identity.cpuLoadPct,
                                latencyMs = b.latencyMs.coerceAtLeast(1L),
                                telemetrySource = TelemetrySource.ROUTEROS_API_RO,
                                freshness = DataFreshness.MEASURED,
                                lastPollMillis = now
                            )
                            val mappedSessions = b.activeSessions.map { s ->
                                s.copy(
                                    companyId = cid,
                                    nasNodeId = targetNode?.id ?: host.trim(),
                                    siteId = targetNode?.siteId.orEmpty(),
                                    sectorId = targetNode?.sectorId
                                )
                            }
                            val rates = repo.recordRouterSnapshot(cid, targetNode?.id ?: host.trim(),
                                mappedSessions, b, _uiState.value.subscribers, now)
                            _liveProbeLog.value = "$summary\nPPP rates · $rates"
                            repo.recordMeasuredTelemetry(
                                companyId = cid,
                                updatedNodes = listOfNotNull(nodeToUpdate),
                                points = if (nodeToUpdate != null) listOf(
                                    TelemetryPoint(
                                        timestampMillis = now,
                                        nodeId = nodeToUpdate.id,
                                        rxMbps = nodeToUpdate.rxMbps,
                                        txMbps = nodeToUpdate.txMbps,
                                        latencyMs = nodeToUpdate.latencyMs,
                                        packetLossPct = 0.0,
                                        signalDbm = nodeToUpdate.signalDbm,
                                        temperatureC = nodeToUpdate.temperatureC,
                                        quality = TelemetryQuality.VALID,
                                        source = TelemetrySource.ROUTEROS_API_RO,
                                        freshness = DataFreshness.MEASURED
                                    )
                                ) else emptyList(),
                                companySubscribers = _uiState.value.subscribers
                            )
                        }
                        if (index == count - 1 && "active sessions unavailable" !in b.unsupportedFeatures) notifySuccess("تم جمع قياسات RouterOS بنجاح (${b.activeSessions.size} جلسة PPPoE)")
                    }
                    is CompanyApiOutcome.Unauthorized -> {
                        _liveProbeLog.value = "✕ مرفوض (${outcome.code}): ${outcome.message}"
                        notifySuccess(outcome.message)
                    }
                    is CompanyApiOutcome.Unconfigured -> {
                        _liveProbeLog.value = "! غير مهيأ: ${outcome.reason}"
                        notifySuccess(outcome.reason)
                    }
                    is CompanyApiOutcome.TransportFailure -> {
                        _liveProbeLog.value = "✕ تعذر النقل: ${outcome.cause}"
                        notifySuccess(outcome.cause)
                    }
                }
                if (outcome !is CompanyApiOutcome.Success || "active sessions unavailable" in outcome.data.unsupportedFeatures) return@launch
            }
        } finally {
            routerSampling = false
        }
    }

    fun nocProbeSnmpTarget(
        host: String,
        port: Int,
        version: SnmpVersion,
        communityOrUser: String,
        authPassword: String,
        useAesPriv: Boolean,
        vendorName: String,
        bindNodeId: String? = null
    ) = viewModelScope.launch {
        val snmp = RealSnmpClient()
        if (version == SnmpVersion.V3_AUTH_PRIV) {
            snmp.registerV3Config(
                communityOrUser.trim().ifBlank { "noc_readonly" },
                SnmpV3AuthConfig(
                    username = communityOrUser.trim().ifBlank { "noc_readonly" },
                    authPassword = authPassword,
                    privPassword = if (useAesPriv) authPassword else "",
                    useSha256 = useAesPriv,
                    useAesPriv = useAesPriv
                )
            )
        }
        val target = SnmpTargetSpec(
            host = host.trim(),
            port = port,
            version = version,
            securityProfileRef = communityOrUser.trim().ifBlank { if (version == SnmpVersion.V2C) "public" else "noc_readonly" }
        )
        when (val out = snmp.probeVendorMetrics(target, vendorName)) {
            is CompanyApiOutcome.Success -> {
                val m = out.data
                val msg = buildString {
                    appendLine("✓ SNMP (${version.name}) ${m.sysName ?: host} · ${m.latencyMs}ms")
                    if (!m.sysDescr.isNullOrBlank()) appendLine("SysDescr: ${m.sysDescr.take(80)}")
                    if (m.temperatureC != null) appendLine("Temp: ${m.temperatureC}°C")
                    if (m.voltageV != null) appendLine("Voltage: ${m.voltageV}V")
                    if (m.wirelessSignalDbm != null) appendLine("Signal: ${m.wirelessSignalDbm}dBm · CCQ: ${m.wirelessCcqPct ?: 0}%")
                    if (m.unsupportedOids.isNotEmpty()) appendLine("UNSUPPORTED OIDs: ${m.unsupportedOids.joinToString(", ")}")
                }.trim()
                _liveProbeLog.value = msg
                val cid = activeCompanyIdForNoc()
                val repo = persistentNocRepo
                if (repo != null && _nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT) {
                    val targetNode = _uiState.value.noc.nodes.singleOrNull {
                        it.companyId == cid && it.ipAddress.equals(host.trim(), true) && (bindNodeId == null || it.id == bindNodeId)
                    }
                    if (targetNode != null) {
                        val now = System.currentTimeMillis()
                        val updated = targetNode.copy(
                            rawReachable = true,
                            state = NocNodeState.ONLINE,
                            temperatureC = m.temperatureC ?: targetNode.temperatureC,
                            signalDbm = m.wirelessSignalDbm ?: targetNode.signalDbm,
                            ccqPercent = m.wirelessCcqPct ?: targetNode.ccqPercent,
                            latencyMs = m.latencyMs.coerceAtLeast(1L),
                            telemetrySource = if (version == SnmpVersion.V2C) TelemetrySource.SNMPV2C_POLL else TelemetrySource.SNMPV3_POLL,
                            freshness = DataFreshness.MEASURED,
                            lastPollMillis = now
                        )
                        repo.recordMeasuredTelemetry(
                            companyId = cid,
                            updatedNodes = listOf(updated),
                            points = listOf(
                                TelemetryPoint(
                                    timestampMillis = now,
                                    nodeId = updated.id,
                                    rxMbps = updated.rxMbps,
                                    txMbps = updated.txMbps,
                                    latencyMs = updated.latencyMs,
                                    packetLossPct = 0.0,
                                    signalDbm = updated.signalDbm,
                                    temperatureC = updated.temperatureC,
                                    quality = TelemetryQuality.VALID,
                                    source = updated.telemetrySource,
                                    freshness = DataFreshness.MEASURED
                                )
                            ),
                            companySubscribers = _uiState.value.subscribers
                        )
                    }
                }
                notifySuccess("تمت قراءة SNMP بنجاح (${m.latencyMs}ms)")
            }
            is CompanyApiOutcome.Unauthorized -> {
                _liveProbeLog.value = "✕ SNMP محظور (${out.code}): ${out.message}"
                notifySuccess(out.message)
            }
            is CompanyApiOutcome.Unconfigured -> {
                _liveProbeLog.value = "! SNMP غير مهيأ: ${out.reason}"
                notifySuccess(out.reason)
            }
            is CompanyApiOutcome.TransportFailure -> {
                _liveProbeLog.value = "✕ SNMP فشل النقل: ${out.cause}"
                notifySuccess(out.cause)
            }
        }
    }

    fun nocResetSyntheticDemo() {
        nocEngine.resetSyntheticDemo()
        _liveProbeLog.value = null
        notifySuccess("تمت استعادة بيانات المحاكاة القياسية لمركز الشبكة")
    }

    // --- Phase 4: Fiber OLT / PON / ODN / Tower Builder Actions ---

    fun nocSaveOlt(olt: OltDevice) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageNocTopology, "حفظ جهاز OLT") {
            val cid = olt.companyId.ifBlank { activeCompanyIdForNoc() }
            val caps = FiberOltDriverRegistry.capabilityMatrixFor(olt.vendor)
            val clean = olt.copy(
                companyId = cid,
                capabilities = caps,
                freshness = if (!caps.isOltSupported) DataFreshness.UNSUPPORTED else olt.freshness
            )
            val repo = persistentNocRepo
            if (repo != null && _nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT) {
                repo.saveOlt(clean, _uiState.value.subscribers)
                notifySuccess(
                    if (caps.isOltSupported) "تم حفظ OLT (${clean.vendor.labelAr})"
                    else "تم الحفظ مع وسم UNSUPPORTED لجهاز ${clean.vendor.labelAr}"
                )
            } else {
                notifySuccess("حفظ OLT الدائم متاح في الوضع الفعلي (Room)")
            }
        }
    }

    fun nocDeleteOlt(id: String) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageNocTopology, "حذف جهاز OLT") {
            persistentNocRepo?.deleteOlt(id, activeCompanyIdForNoc(), _uiState.value.subscribers)
            notifySuccess("تم حذف جهاز OLT")
        }
    }

    fun nocProbeOltReadOnly(
        olt: OltDevice,
        overrideCommunityOrUser: String? = null,
        overrideSecret: String? = null,
        snmpVersionOverride: SnmpVersion? = null
    ) = viewModelScope.launch {
        val cred = _uiState.value.noc.credentialProfiles.firstOrNull {
            it.id == olt.credentialProfileId || it.host.equals(olt.host, ignoreCase = true)
        }
        val exec = NocPhase4Delegate.executeReadOnlyOltProbe(
            olt = olt,
            credProfile = cred,
            persistentRepo = persistentNocRepo,
            existingPorts = _uiState.value.noc.ponPorts,
            existingOnus = _uiState.value.noc.onus,
            overrideCommunityOrUser = overrideCommunityOrUser,
            overrideSecret = overrideSecret,
            snmpVersionOverride = snmpVersionOverride,
            transport = routingTransport
        )
        _liveProbeLog.value = exec.formattedLog
        val repo = persistentNocRepo
        if (repo != null && _nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT) {
            repo.saveOlt(exec.updatedOlt, _uiState.value.subscribers)
            if (exec.mergedPonPorts.isNotEmpty()) {
                repo.savePonPorts(exec.mergedPonPorts, _uiState.value.subscribers)
            }
            if (exec.mergedOnus.isNotEmpty() || exec.newOpticalSamples.isNotEmpty()) {
                repo.saveOnusAndOpticalSamples(
                    companyId = exec.updatedOlt.companyId,
                    onus = exec.mergedOnus,
                    samples = exec.newOpticalSamples,
                    companySubscribers = _uiState.value.subscribers
                )
            }
        }
        notifySuccess(exec.report.diagnosticSummary)
    }

    fun nocSavePonPort(port: PonPort) = viewModelScope.launch {
        val cid = port.companyId.ifBlank { activeCompanyIdForNoc() }
        if (_nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT && persistentNocRepo != null) {
            persistentNocRepo.savePonPort(port.copy(companyId = cid), _uiState.value.subscribers)
            notifySuccess("تم حفظ منفذ PON ${port.slotPortLabel}")
        }
    }

    fun nocTogglePonPortFault(port: PonPort) {
        if (_nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT && persistentNocRepo != null) {
            viewModelScope.launch {
                persistentNocRepo.savePonPort(port.copy(operUp = !port.operUp), _uiState.value.subscribers)
                notifySuccess("تم تحديث حالة منفذ PON وإعادة تحليل الأعطال")
            }
        } else {
            nocEngine.togglePonPortFault(port.id)
            notifySuccess("تم تحديث حالة منفذ PON في المحاكاة")
        }
    }

    fun nocSaveSplitter(splitter: FiberSplitter) = viewModelScope.launch {
        val cid = splitter.companyId.ifBlank { activeCompanyIdForNoc() }
        if (_nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT && persistentNocRepo != null) {
            persistentNocRepo.saveSplitter(splitter.copy(companyId = cid))
            notifySuccess("تم حفظ السبلتر: ${splitter.name}")
        }
    }

    fun nocDeleteSplitter(id: String) = viewModelScope.launch {
        persistentNocRepo?.deleteSplitter(id, activeCompanyIdForNoc())
        notifySuccess("تم حذف السبلتر")
    }

    fun nocSaveDistributionBox(box: DistributionBox) = viewModelScope.launch {
        val cid = box.companyId.ifBlank { activeCompanyIdForNoc() }
        val clean = box.copy(companyId = cid)
        val repo = persistentNocRepo
        if (repo != null && _nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT) {
            val isNewBox = _uiState.value.noc.boxPorts.none { it.boxId == clean.id }
            repo.saveDistributionBox(clean, _uiState.value.subscribers)
            if (isNewBox) {
                repo.saveBoxPorts(NocPhase4Delegate.buildDefaultBoxPorts(clean))
            }
            notifySuccess("تم حفظ صندوق التوزيع: ${clean.name}")
        }
    }

    fun nocToggleDistributionBoxFault(box: DistributionBox) {
        if (_nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT && persistentNocRepo != null) {
            viewModelScope.launch {
                val nextStatus = if (box.operStatus == DistributionBoxStatus.FAULT) DistributionBoxStatus.OK else DistributionBoxStatus.FAULT
                persistentNocRepo.saveDistributionBox(box.copy(operStatus = nextStatus), _uiState.value.subscribers)
                notifySuccess("تم تحديث حالة صندوق التوزيع وإعادة تحليل RCA")
            }
        } else {
            nocEngine.toggleDistributionBoxFault(box.id)
            notifySuccess("تم تحديث حالة الصندوق وإعادة حساب المتأثرين")
        }
    }

    fun nocDeleteDistributionBox(id: String) = viewModelScope.launch {
        persistentNocRepo?.deleteDistributionBox(id, activeCompanyIdForNoc(), _uiState.value.subscribers)
        notifySuccess("تم حذف صندوق التوزيع")
    }

    fun nocSaveBoxPort(port: DistributionBoxPort) = viewModelScope.launch {
        val cid = port.companyId.ifBlank { activeCompanyIdForNoc() }
        if (_nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT && persistentNocRepo != null) {
            persistentNocRepo.saveBoxPort(port.copy(companyId = cid))
            notifySuccess("تم تحديث منفذ الصندوق #${port.portNumber}")
        }
    }

    fun nocSaveOnu(onu: OnuDevice, recordSample: Boolean = true) = viewModelScope.launch {
        val cid = onu.companyId.ifBlank { activeCompanyIdForNoc() }
        val clean = onu.copy(companyId = cid)
        if (_nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT && persistentNocRepo != null) {
            val samples = if (recordSample) listOf(
                OpticalReadingSample(
                    id = "opt_${clean.id}_${System.currentTimeMillis()}",
                    companyId = cid,
                    oltId = clean.oltId,
                    ponPortId = clean.ponPortId,
                    onuId = clean.id,
                    rxPowerDbm = clean.rxPowerDbm,
                    txPowerDbm = clean.txPowerDbm,
                    oltRxDbm = clean.oltRxDbm,
                    temperatureC = clean.temperatureC,
                    voltageV = clean.voltageV,
                    source = TelemetrySource.MANUAL_ENTRY,
                    freshness = clean.freshness
                )
            ) else emptyList()
            persistentNocRepo.saveOnusAndOpticalSamples(cid, listOf(clean), samples, _uiState.value.subscribers)
            notifySuccess("تم حفظ ONT: ${clean.serialNumber}")
        }
    }

    fun nocDeleteOnu(id: String) = viewModelScope.launch {
        persistentNocRepo?.deleteOnu(id, activeCompanyIdForNoc(), _uiState.value.subscribers)
        notifySuccess("تم حذف ONT")
    }

    fun nocSaveTowerLevel(level: TowerLevel) = viewModelScope.launch {
        val cid = level.companyId.ifBlank { activeCompanyIdForNoc() }
        if (_nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT && persistentNocRepo != null) {
            persistentNocRepo.saveTowerLevel(level.copy(companyId = cid))
            notifySuccess("تم حفظ طابق البرج: ${level.label}")
        }
    }

    fun nocDeleteTowerLevel(id: String) = viewModelScope.launch {
        persistentNocRepo?.deleteTowerLevel(id, activeCompanyIdForNoc())
        notifySuccess("تم حذف طابق البرج")
    }

    fun nocSaveTowerPlacement(placement: TowerDevicePlacement) = viewModelScope.launch {
        val cid = placement.companyId.ifBlank { activeCompanyIdForNoc() }
        if (_nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT && persistentNocRepo != null) {
            persistentNocRepo.saveTowerPlacement(placement.copy(companyId = cid))
            notifySuccess("تم حفظ تموضع الجهاز: ${placement.deviceName}")
        }
    }

    fun nocDeleteTowerPlacement(id: String) = viewModelScope.launch {
        persistentNocRepo?.deleteTowerPlacement(id, activeCompanyIdForNoc())
        notifySuccess("تم حذف تموضع الجهاز")
    }

    // Phase 7B.3: safe read-only diagnostics (allowlisted target + manual approval + rate limit enforced in runner)
    private val safeDiagnosticRunner = com.example.noc.engine.SafeDiagnosticRunner(transport = routingTransport)

    suspend fun nocRunSafeDiagnostic(
        target: com.example.noc.engine.SafeDiagnosticRunner.Target,
        approved: Boolean,
        allowlistHosts: Set<String> = emptySet()
    ): com.example.noc.engine.SafeDiagnosticRunner.Report {
        safeDiagnosticRunner.setAllowlist(allowlistHosts)
        return safeDiagnosticRunner.run(target, approved)
    }

    // Phase 7B.3: automatic tower arrangement from site devices (idempotent: skips placed nodes)
    fun nocAutoArrangeTower(siteId: String) = viewModelScope.launch {
        val repo = persistentNocRepo ?: return@launch
        if (_nocWorkspaceMode.value != NocWorkspaceMode.LIVE_PERSISTENT) return@launch
        val cid = activeCompanyIdForNoc()
        val snap = repo.observeLiveSnapshot().first()
        var levels = snap.towerLevels.filter { it.siteId == siteId }
        if (levels.isEmpty()) {
            val created = listOf(
                com.example.noc.model.TowerLevel("lvl_${java.util.UUID.randomUUID().toString().take(8)}", cid, siteId, 3, "Links", 30.0),
                com.example.noc.model.TowerLevel("lvl_${java.util.UUID.randomUUID().toString().take(8)}", cid, siteId, 2, "Sectors", 20.0),
                com.example.noc.model.TowerLevel("lvl_${java.util.UUID.randomUUID().toString().take(8)}", cid, siteId, 1, "Cabinet", 5.0)
            )
            created.forEach { repo.saveTowerLevel(it) }
            levels = created
        }
        val placed = snap.towerPlacements.filter { it.siteId == siteId }.mapNotNull { it.nodeId }.toSet()
        val placements = com.example.noc.engine.TowerAutoArrange.arrange(cid, siteId, snap.nodes, snap.sectors, levels, placed)
        placements.forEach { repo.saveTowerPlacement(it) }
        notifySuccess("تم ترتيب ${placements.size} جهاز على البرج تلقائياً")
    }

    // --- Phase 5: Persistent Monitoring, Alert Lifecycle, Preventive Maintenance & Backups ---

    fun nocSaveMonitoringProfile(profile: MonitoringProfile) = viewModelScope.launch {
        val rp = _uiState.value.rolePermissions
        requirePerm(rp.canManageNocTopology || rp.canRunNetworkProbes, "حفظ ملف المراقبة") {
            val repo = persistentNocRepo ?: return@requirePerm
            val cid = profile.companyId.ifBlank { activeCompanyIdForNoc() }
            val clean = profile.copy(companyId = cid, updatedAtMillis = System.currentTimeMillis())
            repo.saveMonitoringProfile(clean)
            appContext?.let { MonitoringWorkScheduler.syncScheduleForProfile(it, clean) }
            notifySuccess("تم حفظ ملف المراقبة: ${profile.name}")
        }
    }

    fun nocDeleteMonitoringProfile(id: String) = viewModelScope.launch {
        val rp = _uiState.value.rolePermissions
        requirePerm(rp.canManageNocTopology || rp.canRunNetworkProbes, "حذف ملف المراقبة") {
            val cid = activeCompanyIdForNoc()
            persistentNocRepo?.deleteMonitoringProfile(id, cid)
            appContext?.let { ctx ->
                val remaining = _uiState.value.noc.monitoringProfiles.filter { it.id != id && it.companyId == cid && it.active }
                val activeLocal = remaining.firstOrNull {
                    it.cadenceSource == com.example.noc.model.MonitoringCadenceSource.USER_CONFIGURED_LOCAL &&
                        (it.userConfiguredIntervalMinutes ?: 0) >= 15
                }
                if (activeLocal != null) MonitoringWorkScheduler.syncScheduleForProfile(ctx, activeLocal)
                else MonitoringWorkScheduler.cancelSchedule(ctx, cid)
            }
            notifySuccess("تم حذف ملف المراقبة")
        }
    }

    fun nocRunProfiledSweep(profile: MonitoringProfile?) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canRunNetworkProbes, "تشغيل فحص الشبكة") {
            val coordinator = probeCoordinator
            val cid = activeCompanyIdForNoc()
            if (_nocWorkspaceMode.value == NocWorkspaceMode.LIVE_PERSISTENT && coordinator != null) {
                val snap = _uiState.value.noc
                coordinator.runProfiledSweep(
                    companyId = cid,
                    profile = profile,
                    nodes = snap.nodes,
                    olts = snap.olts,
                    existingPorts = snap.ponPorts,
                    existingOnus = snap.onus,
                    credentials = snap.credentialProfiles,
                    subscribers = _uiState.value.subscribers
                ).onSuccess { run ->
                    _liveProbeLog.value = "[${run.profileName}] ${run.state.labelEn}: ${run.reachableCount}/${run.targetsProbed} (${run.durationMs}ms)"
                    notifySuccess("اكتمل فحص ${run.profileName}: ${run.reachableCount}/${run.targetsProbed} متصل")
                }.onFailure { err ->
                    if (err !is CancellationException) reportError(err)
                }
            } else {
                nocRunBoundedSweep()
            }
        }
    }

    fun nocSyncAlerts() = viewModelScope.launch {
        val repo = persistentNocRepo ?: return@launch
        val cid = activeCompanyIdForNoc()
        repo.syncCompanyAlerts(cid, _uiState.value.subscribers)
        notifySuccess("تم تحديث ومزامنة دورة التنبيهات")
    }

    fun nocAcknowledgeAlert(alertId: String) = viewModelScope.launch {
        persistentNocRepo?.acknowledgeAlert(activeCompanyIdForNoc(), alertId, currentActor())
        notifySuccess("تم استلام التنبيه")
    }

    fun nocEscalateAlertWithTask(alert: AlertRecord, assignee: TeamMember?) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageFieldTasks, "تصعيد تنبيه لفريق الصيانة") {
            val repo = persistentNocRepo ?: return@requirePerm
            val cid = activeCompanyIdForNoc()
            val generatedTaskId = "alrt_tsk_${UUID.randomUUID().toString().take(8)}"
            val task = FieldTask(
                id = generatedTaskId,
                userId = userId,
                companyId = cid,
                title = "تصعيد تنبيه NOC: ${alert.targetName}",
                taskType = com.example.data.model.TaskType.MAINTENANCE.name,
                priority = com.example.data.model.TaskPriority.URGENT.name,
                status = TaskStatus.NEW.name,
                description = "${alert.summary} (تكرار: ${alert.occurrenceCount})",
                assigneeId = assignee?.id,
                assigneeName = assignee?.name
            )
            val persistedTaskId = if (guestStore != null) {
                guestStore.saveTask(task)
            } else {
                finRepo.saveFieldTask(task).getOrNull() ?: generatedTaskId
            }
            val notifTitle = "تصعيد تنبيه: ${alert.targetName}"
            val notifBody = "${alert.summary} — الفني: ${assignee?.name ?: "غير معيّن"}"
            if (guestStore != null) {
                guestStore.addNotification(cid, NotificationCategory.DEVICE_ALERT, notifTitle, notifBody)
            } else {
                erpRepo.addNotification(cid, NotificationCategory.DEVICE_ALERT, notifTitle, notifBody)
            }
            repo.escalateAlert(
                companyId = cid,
                alertId = alert.id,
                actor = currentActor(),
                linkedTaskId = persistedTaskId,
                assigneeId = assignee?.id,
                assigneeName = assignee?.name
            )
            notifySuccess("تم تصعيد التنبيه وإنشاء تذكرة الصيانة")
        }
    }

    fun nocResolveAlert(alertId: String) = viewModelScope.launch {
        persistentNocRepo?.resolveAlert(activeCompanyIdForNoc(), alertId, currentActor())
        notifySuccess("تم إغلاق التنبيه")
    }

    fun nocSaveMaintenanceWindow(window: MaintenanceWindow) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageNocTopology, "إدارة نوافذ الصيانة") {
            val repo = persistentNocRepo ?: return@requirePerm
            repo.saveMaintenanceWindow(window.copy(companyId = window.companyId.ifBlank { activeCompanyIdForNoc() }))
            repo.syncCompanyAlerts(activeCompanyIdForNoc(), _uiState.value.subscribers)
            notifySuccess("تم حفظ نافذة الصيانة: ${window.title}")
        }
    }

    fun nocDeleteMaintenanceWindow(id: String) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageNocTopology, "حذف نافذة الصيانة") {
            persistentNocRepo?.deleteMaintenanceWindow(id, activeCompanyIdForNoc())
            persistentNocRepo?.syncCompanyAlerts(activeCompanyIdForNoc(), _uiState.value.subscribers)
            notifySuccess("تم حذف نافذة الصيانة")
        }
    }

    fun nocSavePreventiveSchedule(schedule: PreventiveMaintenanceSchedule) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageFieldTasks, "إدارة الصيانة الوقائية") {
            val repo = persistentNocRepo ?: return@requirePerm
            repo.savePreventiveSchedule(schedule.copy(companyId = schedule.companyId.ifBlank { activeCompanyIdForNoc() }))
            notifySuccess("تم حفظ جدول الصيانة الوقائية")
        }
    }

    fun nocDeletePreventiveSchedule(id: String) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageFieldTasks, "حذف الصيانة الوقائية") {
            persistentNocRepo?.deletePreventiveSchedule(id, activeCompanyIdForNoc())
            notifySuccess("تم حذف جدول الصيانة الوقائية")
        }
    }

    fun nocTriggerPreventiveTask(schedule: PreventiveMaintenanceSchedule) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageFieldTasks, "توليد مهمة صيانة وقائية") {
            val cid = activeCompanyIdForNoc()
            val now = System.currentTimeMillis()
            val task = FieldTask(
                id = "pm_tsk_${UUID.randomUUID().toString().take(8)}",
                userId = userId,
                companyId = cid,
                title = "صيانة وقائية: ${schedule.title} (${schedule.targetName})",
                taskType = com.example.data.model.TaskType.MAINTENANCE.name,
                priority = com.example.data.model.TaskPriority.MEDIUM.name,
                status = TaskStatus.NEW.name,
                description = schedule.healthTriggerNote.ifBlank { "صيانة دورية كل ${schedule.cadenceDays} يوم" },
                assigneeId = schedule.assignedMemberId,
                assigneeName = schedule.assignedMemberName
            )
            val persistedId = if (guestStore != null) {
                guestStore.saveTask(task)
            } else {
                finRepo.saveFieldTask(task).getOrNull() ?: task.id
            }
            val nextDue = now + schedule.cadenceDays.coerceAtLeast(1) * 86_400_000L
            persistentNocRepo?.savePreventiveSchedule(
                schedule.copy(
                    lastExecutedMillis = now,
                    nextDueMillis = nextDue,
                    lastGeneratedTaskId = persistedId
                )
            )
            notifySuccess("تم توليد مهمة صيانة وقائية وتحديث الموعد القادم")
        }
    }

    fun nocRecordInspection(record: DeviceInspectionRecord) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageFieldTasks, "تسجيل فحص جهاز") {
            val repo = persistentNocRepo ?: return@requirePerm
            val cid = record.companyId.ifBlank { activeCompanyIdForNoc() }
            val clean = record.copy(companyId = cid, inspectorName = record.inspectorName.ifBlank { currentActor() })
            repo.recordDeviceInspection(clean)
            if (clean.overallResult == InspectionResult.FAIL) {
                val title = "فشل فحص ميداني: ${clean.targetName}"
                val body = "${clean.checklistSummary} (${clean.inspectorName})"
                if (guestStore != null) {
                    guestStore.addNotification(cid, NotificationCategory.DEVICE_ALERT, title, body)
                } else {
                    erpRepo.addNotification(cid, NotificationCategory.DEVICE_ALERT, title, body)
                }
            }
            notifySuccess("تم تسجيل فحص الجهاز: ${record.targetName}")
        }
    }

    fun nocExportCompanyBackupJson(): String {
        if (!_uiState.value.rolePermissions.canManageBackups) {
            _uiState.update { it.copy(errorMessage = "الدور الحالي لا يملك صلاحية تصدير النسخ الاحتياطية") }
            return ""
        }
        return NocBackupRestoreEngine.exportCompanyBackupJson(
            companyId = activeCompanyIdForNoc(),
            snapshot = _uiState.value.noc
        )
    }

    fun nocValidateAndRestoreBackupJson(rawJson: String, applyRestore: Boolean) = viewModelScope.launch {
        requirePerm(_uiState.value.rolePermissions.canManageBackups, "استيراد النسخة الاحتياطية") {
            val cid = activeCompanyIdForNoc()
            val (report, payload) = NocBackupRestoreEngine.validateBackupJson(rawJson, expectedCompanyId = cid)
            _lastBackupValidation.value = report
            _uiState.update { it.copy(noc = it.noc.copy(lastBackupValidation = report)) }
            if (!report.isValid || payload == null) {
                notifySuccess("فشل التحقق من النسخة الاحتياطية: ${report.errors.firstOrNull() ?: "بيانات غير صالحة"}")
                return@requirePerm
            }
            if (applyRestore) {
                val repo = persistentNocRepo
                if (repo == null) {
                    notifySuccess("الاستعادة متاحة في الوضع الفعلي (Room) فقط")
                    return@requirePerm
                }
                val restoredCount = repo.restoreCompanyBackupPayload(payload)
                repo.recomputeCompanyRca(cid, _uiState.value.subscribers)
                notifySuccess("تمت الاستعادة الآمنة لـ $restoredCount عنصر للشركة مع حماية بيانات الاعتماد")
            } else {
                notifySuccess("النسخة الاحتياطية صالحة (${report.entityCounts.values.sum()} سجل، خالية من الأسرار)")
            }
        }
    }

    private fun activeCompanyIdForNoc(): String =
        _uiState.value.activeCompany?.id ?: _uiState.value.companies.firstOrNull()?.id ?: "comp_noor"

    private fun currentActor(): String =
        _uiState.value.prefs.customActorName.ifBlank {
            _uiState.value.userAccount?.displayName?.ifBlank { "المدير" } ?: "المدير"
        }

    companion object {
        fun factory(
            userId: String,
            isGuestMode: Boolean,
            erpRepo: ErpRepository,
            finRepo: FinanceAndInventoryRepository,
            prefsRepo: AppPreferencesRepository,
            persistentNocRepo: PersistentNocRepository? = null,
            lanMonitor: LanReachabilityMonitor? = null,
            appContext: Context? = null
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return MainErpViewModel(
                    userId = userId,
                    isGuestMode = isGuestMode,
                    erpRepo = erpRepo,
                    finRepo = finRepo,
                    prefsRepo = prefsRepo,
                    persistentNocRepo = persistentNocRepo,
                    lanMonitor = lanMonitor,
                    appContext = appContext
                ) as T
            }
        }
    }
}
