package com.example.noc.engine

import com.example.core.security.ProductionReadOnlyGuard
import com.example.core.utils.NetworkProbeHelper
import com.example.core.utils.ProbeResult
import com.example.data.model.Subscriber
import com.example.noc.adapters.MikroTikBinaryApiChannel
import com.example.noc.adapters.MikroTikRestTransportChannel
import com.example.noc.adapters.MikroTikTelemetryBundle
import com.example.noc.adapters.RealSnmpClient
import com.example.noc.contracts.AlertSuppressionPolicy
import com.example.noc.contracts.CompanyApiOutcome
import com.example.noc.contracts.DeviceReadingUploadPayload
import com.example.noc.contracts.MikroTikProtocolKind
import com.example.noc.contracts.ProbeSchedulerContract
import com.example.noc.contracts.RouterOsCredentialHandle
import com.example.noc.contracts.SnmpTargetSpec
import com.example.noc.contracts.SnmpVersion
import com.example.noc.contracts.SpecProvenance
import com.example.noc.contracts.SweepScheduleConfig
import com.example.noc.model.DataFreshness
import com.example.noc.model.DeviceCredentialProfile
import com.example.noc.model.ManagementProtocol
import com.example.noc.model.NocNode
import com.example.noc.model.NocNodeState
import com.example.noc.model.PppoeSession
import com.example.noc.model.TelemetryPoint
import com.example.noc.model.TelemetryQuality
import com.example.noc.model.TelemetrySource
import com.example.noc.repository.PersistentNocRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

import com.example.noc.adapters.FiberOltDriverRegistry
import com.example.noc.transport.ConnectivityState
import com.example.noc.transport.DeviceTransport
import com.example.noc.transport.OutageAssessment
import com.example.noc.transport.ProbeOutcome
import com.example.noc.transport.TransportKind
import com.example.noc.adapters.SnmpV3AuthConfig
import com.example.noc.model.MonitoringProfile
import com.example.noc.model.MonitoringRunRecord
import com.example.noc.model.MonitoringRunState
import com.example.noc.model.OltDevice
import com.example.noc.model.OnuDevice
import com.example.noc.model.OpticalReadingSample
import com.example.noc.model.PonPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

data class ProbeRetryPolicy(
    val maxAttempts: Int = 2,
    val initialBackoffMs: Long = 120L,
    val failureThresholdBeforeOffline: Int = 2,
    val timeoutMs: Int = 2500
)

data class NodeProbeOutcome(
    val node: NocNode,
    val point: TelemetryPoint,
    val collectedSessions: List<PppoeSession> = emptyList(),
    val summary: String,
    /** Phase 7B: transport-layer verdict. DEGRADED+suspected != confirmed outage. */
    val assessment: OutageAssessment? = null,
    val transportKind: TransportKind? = null,
    val routerBundle: MikroTikTelemetryBundle? = null
)

/**
 * Bounded concurrent LAN / RouterOS / SNMP / OLT probe coordinator with configurable MonitoringProfile,
 * timeout protection, retry backoff, persistent MonitoringRunRecord history, and alert sync.
 * Keeps unconfirmed RE-09 original background cadence unassigned (null, AWAITING_RE_SPEC).
 */
class LiveNetworkProbeCoordinator(
    private val persistentRepo: PersistentNocRepository,
    /** Phase 7B/7B.1: when non-null, protocol traffic flows over this transport:
     *  RouterOS binary API via its socket, SNMP via its UDP exchange, SSH via its socket
     *  (not merely a preflight gate). Null preserves legacy direct clients. */
    private val transport: DeviceTransport? = null,
    private val routeVerified: () -> Boolean = { false },
    private val restClient: MikroTikRestTransportChannel = MikroTikRestTransportChannel(transport = transport),
    private val binaryPlainClient: MikroTikBinaryApiChannel = MikroTikBinaryApiChannel(
        MikroTikProtocolKind.BINARY_API_8728,
        socketConnector = transport?.let { com.example.noc.transport.TransportSockets.tcpConnector(it) }
            ?: com.example.noc.adapters.MikroTikChannelsDefaultSocket
    ),
    private val binaryTlsClient: MikroTikBinaryApiChannel = MikroTikBinaryApiChannel(
        MikroTikProtocolKind.BINARY_API_TLS_8729,
        socketConnector = transport?.let { com.example.noc.transport.TransportSockets.tcpConnector(it) }
            ?: com.example.noc.adapters.MikroTikChannelsDefaultSocket
    ),
    private val snmpClient: RealSnmpClient = transport?.let {
        RealSnmpClient(udpExchange = com.example.noc.transport.TransportSockets.udpExchange(it))
    } ?: RealSnmpClient(),
    private val retryPolicy: ProbeRetryPolicy = ProbeRetryPolicy(),
    /** Phase 7C.2-E.3-A: broker-mediated typed remote operations. Providers
     *  (not instances) so the ViewModel can wire its hot-swapped relay
     *  client/settings after construction without changing sweep code. Null
     *  client or no mapping preserves the existing direct-LAN paths exactly.
     *  Declared before [lanProber] so existing trailing-lambda callers keep
     *  binding to lanProber unchanged. */
    private val remoteOperationClientProvider: () -> com.example.noc.transport.RemoteOperationClient? = { null },
    private val remoteMappingsProvider: () -> Map<String, RemoteDeviceMapping> = { emptyMap() },
    private val lanProber: suspend (String) -> ProbeResult = { host -> NetworkProbeHelper.probeHost(host) }
) : ProbeSchedulerContract {

    /** Returns null when vendor path may proceed; non-null outcome when transport blocks (suspected, never OFFLINE). */
    private suspend fun transportGate(host: String, port: Int): ProbeOutcome? {
        val t = transport ?: return null
        val out = t.tcpConnect(host.trim(), port, timeoutMs = retryPolicy.timeoutMs)
        return if (out.state == ConnectivityState.MEASURED) null else out
    }

    private fun deniedProfile(node: NocNode) = suspectedOutcome(
        node, ProbeOutcome.Failed(ConnectivityState.AUTH_FAILED, "Read-only profile required", 0),
        System.currentTimeMillis()
    )

    private fun suspectedOutcome(node: NocNode, gate: ProbeOutcome, now: Long): NodeProbeOutcome {
        val nextFailures = node.consecutiveFailures + 1
        val assessment = OutageAssessment.assess(gate.state, nextFailures, routeVerified())
        // Phase 7B.5: measured packet loss is never synthesized here. Gate outcomes
        // (UNREACHABLE = inferred connectivity failure, TIMEOUT, AUTH_FAILED,
        // UNSUPPORTED) keep the last MEASURED loss value, marked MISSING_INTERIM,
        // with consecutiveFailures incremented; RCA keeps the node DEGRADED via the
        // consecutive-failure rule. The distinct gate state remains in the summary
        // and OutageAssessment.state.
        val updated = node.copy(
            state = NocNodeState.DEGRADED,
            packetLossPct = node.packetLossPct,
            freshness = if (node.lastPollMillis > 0L) DataFreshness.STALE else DataFreshness.UNKNOWN,
            telemetryQuality = TelemetryQuality.MISSING_INTERIM,
            consecutiveFailures = nextFailures
        )
        val pt = TelemetryPoint(
            timestampMillis = now, nodeId = node.id, rxMbps = updated.rxMbps, txMbps = updated.txMbps,
            latencyMs = updated.latencyMs, packetLossPct = updated.packetLossPct, signalDbm = updated.signalDbm,
            temperatureC = updated.temperatureC, quality = TelemetryQuality.MISSING_INTERIM,
            source = updated.telemetrySource, freshness = updated.freshness
        )
        return NodeProbeOutcome(updated, pt, summary = "Transport ${gate.state.name}: ${assessment.summaryEn}", assessment = assessment, transportKind = transport?.kind)
    }

    override val scheduleConfig: SweepScheduleConfig = SweepScheduleConfig(
        daytimeIntervalMinutes = null,
        nighttimeIntervalMinutes = null,
        liveDetailRefreshSeconds = null,
        maxConcurrentProbes = 4,
        provenance = SpecProvenance.AWAITING_RE_SPEC
    )

    override val suppressionPolicy: AlertSuppressionPolicy = AlertSuppressionPolicy(
        cooldownWindowMinutes = null,
        enforceSingleOpenMaintenanceTicketPerNode = false,
        provenance = SpecProvenance.AWAITING_RE_SPEC
    )

    private val _isSweepRunning = MutableStateFlow(false)
    override val isSweepRunning: StateFlow<Boolean> = _isSweepRunning.asStateFlow()

    private val sweepMutex = Mutex()
    @Volatile
    private var activeSweepJob: Job? = null
    private var observedNodeId: String? = null

    fun cancelActiveSweep(): Boolean {
        val job = activeSweepJob ?: return false
        job.cancel()
        return true
    }

    override suspend fun triggerCoordinatorSweep(companyId: String): Result<Int> {
        val snap = persistentRepo.observeLiveSnapshot().first()
        val companyNodes = snap.nodes.filter { it.companyId == companyId }
        val activeProfile = snap.monitoringProfiles.firstOrNull { it.companyId == companyId && it.active }
        if (companyNodes.isEmpty() && snap.olts.none { it.companyId == companyId }) return Result.success(0)
        return runProfiledSweep(
            companyId = companyId,
            profile = activeProfile,
            nodes = companyNodes,
            olts = snap.olts.filter { it.companyId == companyId },
            existingPorts = snap.ponPorts.filter { it.companyId == companyId },
            existingOnus = snap.onus.filter { it.companyId == companyId },
            credentials = snap.credentialProfiles.filter { it.companyId == companyId },
            subscribers = emptyList()
        ).map { it.reachableCount }
    }

    suspend fun runBoundedSweep(
        companyId: String,
        nodes: List<NocNode>,
        credentials: List<DeviceCredentialProfile>,
        subscribers: List<Subscriber>
    ): Result<Int> {
        return runProfiledSweep(
            companyId = companyId,
            profile = null,
            nodes = nodes,
            olts = emptyList(),
            existingPorts = emptyList(),
            existingOnus = emptyList(),
            credentials = credentials,
            subscribers = subscribers
        ).map { it.reachableCount }
    }

    suspend fun runProfiledSweep(
        companyId: String,
        profile: MonitoringProfile?,
        nodes: List<NocNode>,
        olts: List<OltDevice>,
        existingPorts: List<PonPort>,
        existingOnus: List<OnuDevice>,
        credentials: List<DeviceCredentialProfile>,
        subscribers: List<Subscriber>
    ): Result<MonitoringRunRecord> {
        val effectiveNodes = nodes.filter {
            it.companyId == companyId && (profile?.includeMikrotik != false || !it.vendor.contains("mikrotik", true))
        }
        val effectiveOlts = if (profile?.includeOlts == false) emptyList() else olts.filter { it.companyId == companyId }
        val startedAt = System.currentTimeMillis()
        val runId = "run_${UUID.randomUUID().toString().take(8)}"
        val profileName = profile?.name ?: "Default Bounded Sweep"
        val profileId = profile?.id ?: "default"

        val maxConc = (profile?.maxConcurrency ?: scheduleConfig.maxConcurrentProbes).coerceIn(1, 8)
        val effectivePolicy = ProbeRetryPolicy(
            maxAttempts = (profile?.retryAttempts ?: retryPolicy.maxAttempts).coerceIn(1, 4),
            initialBackoffMs = (profile?.retryBackoffMs ?: retryPolicy.initialBackoffMs).coerceIn(20L, 2000L),
            failureThresholdBeforeOffline = retryPolicy.failureThresholdBeforeOffline,
            timeoutMs = (profile?.timeoutMs ?: retryPolicy.timeoutMs).coerceIn(300, 15000)
        )

        if (effectiveNodes.isEmpty() && effectiveOlts.isEmpty()) {
            val emptyRun = MonitoringRunRecord(
                id = runId, companyId = companyId, profileId = profileId, profileName = profileName,
                state = MonitoringRunState.COMPLETED, targetsProbed = 0, reachableCount = 0,
                failedCount = 0, unsupportedCount = 0, durationMs = 0L,
                summaryLog = "No eligible targets in company $companyId", startedAtMillis = startedAt, finishedAtMillis = startedAt
            )
            persistentRepo.saveMonitoringRun(emptyRun)
            return Result.success(emptyRun)
        }

        if (!sweepMutex.tryLock()) {
            return Result.failure(IllegalStateException("A monitoring sweep is already in progress"))
        }
        activeSweepJob = currentCoroutineContext()[Job]
        _isSweepRunning.value = true
        persistentRepo.saveMonitoringRun(
            MonitoringRunRecord(
                id = runId, companyId = companyId, profileId = profileId, profileName = profileName,
                state = MonitoringRunState.RUNNING, targetsProbed = effectiveNodes.size + effectiveOlts.size,
                reachableCount = 0, failedCount = 0, unsupportedCount = 0, durationMs = 0L,
                summaryLog = "Running bounded probes (concurrency=$maxConc, timeout=${effectivePolicy.timeoutMs}ms, retries=${effectivePolicy.maxAttempts})",
                startedAtMillis = startedAt
            )
        )

        return try {
            val semaphore = Semaphore(maxConc)
            val nodeOutcomes = coroutineScope {
                effectiveNodes.map { node ->
                    async {
                        semaphore.withPermit {
                            val matchingCred = credentials.singleOrNull {
                                ProductionReadOnlyGuard.matchesProfile(it, companyId, node.ipAddress, node.managementProtocol) &&
                                    node.companyId == companyId && node.readOnlyEnforced
                            }
                            val secret = matchingCred?.let { persistentRepo.resolveDecryptedSecret(it) }.orEmpty()
                            probeSingleNodeWithRetry(node, matchingCred, secret, effectivePolicy)
                        }
                    }
                }.awaitAll()
            }

            if (nodeOutcomes.isNotEmpty()) {
                nodeOutcomes.forEach { result ->
                    result.routerBundle?.let { bundle ->
                        persistentRepo.recordRouterSnapshot(companyId, result.node.id, result.collectedSessions,
                            bundle, subscribers, result.node.lastPollMillis)
                    }
                }
                persistentRepo.recordMeasuredTelemetry(
                    companyId = companyId,
                    updatedNodes = nodeOutcomes.map { it.node },
                    points = nodeOutcomes.map { it.point },
                    measuredSessions = nodeOutcomes.filter { it.routerBundle == null }.flatMap { it.collectedSessions },
                    companySubscribers = subscribers
                )
            }

            var oltReachable = 0
            var oltFailed = 0
            var oltUnsupported = 0
            val oltLogs = mutableListOf<String>()

            if (effectiveOlts.isNotEmpty()) {
                coroutineScope {
                    effectiveOlts.map { olt ->
                        async {
                            semaphore.withPermit {
                                val driver = FiberOltDriverRegistry.createDriver(olt.vendor, snmpClient)
                                if (!olt.capabilities.isOltSupported) {
                                    oltUnsupported++
                                    oltLogs += "${olt.name}: UNSUPPORTED (${olt.vendor.labelAr})"
                                } else {
                                    val cred = credentials.singleOrNull {
                                        (olt.credentialProfileId.isNullOrBlank() || it.id == olt.credentialProfileId) &&
                                            olt.companyId == companyId && ProductionReadOnlyGuard.matchesProfile(
                                                it, companyId, olt.host, olt.protocol, olt.port)
                                    }
                                    if (cred == null || cred.protocol !in setOf(ManagementProtocol.SNMPV2C, ManagementProtocol.SNMPV3)) {
                                        oltFailed++
                                        oltLogs += "Missing or ambiguous read-only OLT profile"
                                        return@withPermit
                                    }
                                    val secret = persistentRepo.resolveDecryptedSecret(cred)
                                    val ver = if (olt.protocol == ManagementProtocol.SNMPV3) SnmpVersion.V3_AUTH_PRIV else SnmpVersion.V2C
                                    val secRef = if (ver == SnmpVersion.V2C) secret.ifBlank {
                                        cred.username.takeUnless { it == "SNMPv2c" }.orEmpty()
                                    } else cred.id
                                    if (secRef.isBlank() || (ver == SnmpVersion.V3_AUTH_PRIV && secret.isBlank())) {
                                        oltFailed++
                                        return@withPermit
                                    }
                                    if (ver == SnmpVersion.V3_AUTH_PRIV) {
                                        snmpClient.registerV3Config(
                                            secRef,
                                            SnmpV3AuthConfig(cred.username, secret, secret, useSha256 = true, useAesPriv = true)
                                        )
                                    }
                                    val target = SnmpTargetSpec(olt.host, olt.port, ver, secRef)
                                    val report = withTimeoutOrNull(effectivePolicy.timeoutMs.toLong()) {
                                        driver.probeFullSnapshot(olt, targetOverride = target)
                                    }
                                    if (report == null) {
                                        oltFailed++
                                        oltLogs += "${olt.name}: Timeout after ${effectivePolicy.timeoutMs}ms"
                                    } else {
                                        val now = System.currentTimeMillis()
                                        val (mergedOlt, mergedPorts, mergedOnus) = FiberOltDriverRegistry.mergeProbeIntoOltState(
                                            olt, report,
                                            existingPorts.filter { it.oltId == olt.id },
                                            existingOnus.filter { it.oltId == olt.id },
                                            now
                                        )
                                        persistentRepo.saveOlt(mergedOlt, subscribers)
                                        if (mergedPorts.isNotEmpty()) persistentRepo.savePonPorts(mergedPorts, subscribers)
                                        val samples = mergedOnus.mapNotNull { u ->
                                            if (u.freshness != DataFreshness.MEASURED) null
                                            else OpticalReadingSample(
                                                id = "opt_${u.id}_${now}", companyId = companyId, oltId = olt.id,
                                                ponPortId = u.ponPortId, onuId = u.id, timestampMillis = now,
                                                rxPowerDbm = u.rxPowerDbm, txPowerDbm = u.txPowerDbm,
                                                oltRxDbm = u.oltRxDbm, temperatureC = u.temperatureC, voltageV = u.voltageV,
                                                source = if (ver == SnmpVersion.V3_AUTH_PRIV) TelemetrySource.SNMPV3_POLL else TelemetrySource.SNMPV2C_POLL,
                                                freshness = DataFreshness.MEASURED
                                            )
                                        }
                                        persistentRepo.saveOnusAndOpticalSamples(companyId, mergedOnus, samples, subscribers)
                                        if (report.freshness == DataFreshness.MEASURED) oltReachable++ else oltFailed++
                                        oltLogs += "${olt.name}: ${report.freshness.name}"
                                    }
                                }
                            }
                        }
                    }.awaitAll()
                }
            }

            persistentRepo.syncCompanyAlerts(companyId, subscribers, profile)

            val finishedAt = System.currentTimeMillis()
            val reachTotal = nodeOutcomes.count { it.node.rawReachable } + oltReachable
            val failTotal = nodeOutcomes.count { !it.node.rawReachable } + oltFailed
            val totalTargets = nodeOutcomes.size + effectiveOlts.size
            val runState = when {
                reachTotal == 0 && failTotal > 0 -> MonitoringRunState.FAILED
                failTotal > 0 || oltUnsupported > 0 -> MonitoringRunState.PARTIAL
                else -> MonitoringRunState.COMPLETED
            }
            val finalRecord = MonitoringRunRecord(
                id = runId,
                companyId = companyId,
                profileId = profileId,
                profileName = profileName,
                state = runState,
                targetsProbed = totalTargets,
                reachableCount = reachTotal,
                failedCount = failTotal,
                unsupportedCount = oltUnsupported,
                durationMs = (finishedAt - startedAt).coerceAtLeast(1L),
                summaryLog = (nodeOutcomes.map { "${it.node.name}: ${it.summary}" } + oltLogs).joinToString(" | ").take(600),
                startedAtMillis = startedAt,
                finishedAtMillis = finishedAt
            )
            persistentRepo.saveMonitoringRun(finalRecord)
            Result.success(finalRecord)
        } catch (ce: CancellationException) {
            val finishedAt = System.currentTimeMillis()
            withContext(NonCancellable) {
                persistentRepo.saveMonitoringRun(
                    MonitoringRunRecord(
                        id = runId, companyId = companyId, profileId = profileId, profileName = profileName,
                        state = MonitoringRunState.CANCELLED, targetsProbed = effectiveNodes.size + effectiveOlts.size,
                        reachableCount = 0, failedCount = 0, unsupportedCount = 0,
                        durationMs = (finishedAt - startedAt).coerceAtLeast(1L),
                        summaryLog = "Sweep cancelled by operator or lifecycle event",
                        startedAtMillis = startedAt, finishedAtMillis = finishedAt
                    )
                )
            }
            throw ce
        } catch (t: Throwable) {
            val finishedAt = System.currentTimeMillis()
            persistentRepo.saveMonitoringRun(
                MonitoringRunRecord(
                    id = runId, companyId = companyId, profileId = profileId, profileName = profileName,
                    state = MonitoringRunState.FAILED, targetsProbed = effectiveNodes.size + effectiveOlts.size,
                    reachableCount = 0, failedCount = effectiveNodes.size + effectiveOlts.size, unsupportedCount = 0,
                    durationMs = (finishedAt - startedAt).coerceAtLeast(1L),
                    summaryLog = "Sweep error: ${t.message ?: "unknown"}",
                    startedAtMillis = startedAt, finishedAtMillis = finishedAt
                )
            )
            Result.failure(t)
        } finally {
            activeSweepJob = null
            _isSweepRunning.value = false
            if (sweepMutex.isLocked) sweepMutex.unlock()
        }
    }

    suspend fun probeSingleNodeAndPersist(
        node: NocNode,
        credential: DeviceCredentialProfile?,
        secretOverride: String?,
        subscribers: List<Subscriber>
    ): NodeProbeOutcome {
        if (credential != null && !ProductionReadOnlyGuard.matchesProfile(
                credential, node.companyId, node.ipAddress, node.managementProtocol)) {
            return deniedProfile(node)
        }
        if (!node.readOnlyEnforced) return deniedProfile(node)
        val resolvedSecret = secretOverride ?: credential?.let { persistentRepo.resolveDecryptedSecret(it) }.orEmpty()
        val outcome = probeSingleNodeWithRetry(node, credential, resolvedSecret, retryPolicy)
        outcome.routerBundle?.let {
            persistentRepo.recordRouterSnapshot(node.companyId, node.id, outcome.collectedSessions,
                it, subscribers, outcome.node.lastPollMillis)
        }
        persistentRepo.recordMeasuredTelemetry(
            companyId = node.companyId,
            updatedNodes = listOf(outcome.node),
            points = listOf(outcome.point),
            measuredSessions = if (outcome.routerBundle == null) outcome.collectedSessions else emptyList(),
            companySubscribers = subscribers,
            replaceNasSessionsForNodeId = if (outcome.routerBundle == null && outcome.collectedSessions.isNotEmpty()) node.id else null
        )
        persistentRepo.syncCompanyAlerts(node.companyId, subscribers)
        return outcome
    }

    suspend fun probeSingleNodeWithRetry(
        node: NocNode,
        credential: DeviceCredentialProfile?,
        secret: String,
        policy: ProbeRetryPolicy = retryPolicy
    ): NodeProbeOutcome {
        var attempt = 0
        var lastOutcome: NodeProbeOutcome? = null
        while (attempt < policy.maxAttempts.coerceAtLeast(1)) {
            val res = withTimeoutOrNull(policy.timeoutMs.toLong()) {
                attemptProbeOnce(node, credential, secret)
            } ?: timeoutOutcome(node, policy.timeoutMs, policy.failureThresholdBeforeOffline)
            lastOutcome = res
            val probeSucceeded = res.point.packetLossPct < 100.0 && res.node.state == NocNodeState.ONLINE
            if (probeSucceeded) return res
            attempt++
            if (attempt < policy.maxAttempts) {
                delay(policy.initialBackoffMs * attempt)
            }
        }
        return lastOutcome ?: timeoutOutcome(node, policy.timeoutMs, policy.failureThresholdBeforeOffline)
    }

    private fun timeoutOutcome(node: NocNode, timeoutMs: Int, failureThreshold: Int): NodeProbeOutcome {
        val now = System.currentTimeMillis()
        val nextFailures = node.consecutiveFailures + 1
        val isOfflineNow = nextFailures >= failureThreshold.coerceAtLeast(1)
        val updated = node.copy(
            rawReachable = !isOfflineNow && node.rawReachable,
            state = if (isOfflineNow) NocNodeState.OFFLINE else NocNodeState.DEGRADED,
            telemetryQuality = TelemetryQuality.MISSING_INTERIM,
            // Phase 7B.5: a probe timeout is not measured 100% loss; keep last measured.
            packetLossPct = node.packetLossPct,
            freshness = if (node.lastPollMillis > 0L) DataFreshness.STALE else DataFreshness.UNKNOWN,
            consecutiveFailures = nextFailures
        )
        val pt = TelemetryPoint(
            timestampMillis = now, nodeId = node.id, rxMbps = updated.rxMbps, txMbps = updated.txMbps,
            latencyMs = updated.latencyMs, packetLossPct = updated.packetLossPct, signalDbm = updated.signalDbm,
            temperatureC = updated.temperatureC, quality = TelemetryQuality.MISSING_INTERIM,
            source = updated.telemetrySource, freshness = updated.freshness
        )
        return NodeProbeOutcome(updated, pt, summary = "Probe timeout (${timeoutMs}ms)")
    }

    private suspend fun attemptProbeOnce(
        node: NocNode,
        credential: DeviceCredentialProfile?,
        secret: String
    ): NodeProbeOutcome {
        val now = System.currentTimeMillis()
        if (!node.readOnlyEnforced) return deniedProfile(node)
        // Phase 7C.2-E.3-A: an explicitly mapped node that is NOT on the
        // verified direct LAN is polled through the authorized typed remote
        // operation path. Its result (success or failure) is final for this
        // attempt — never fall back to raw relay channels, LAN probing via
        // the routing transport, or any other protocol path. Direct LAN
        // takes precedence whenever the route is verified.
        remoteMappingFor(node)?.let { mapping ->
            return attemptRemoteProbeOnce(node, mapping, now)
        }
        if (credential != null && !ProductionReadOnlyGuard.matchesProfile(
                credential, node.companyId, node.ipAddress, node.managementProtocol)) return deniedProfile(node)
        val proto = node.managementProtocol

        when (proto) {
            ManagementProtocol.SSH -> {
                // Phase 7B.3: SSH read-only probe through the selected transport.
                // Fail-closed: requires credential + secret + pinned host-key fingerprint.
                if (credential != null && secret.isNotBlank()) {
                    val host = credential.host.ifBlank { node.ipAddress }
                    // Fail-closed BEFORE any traffic: no pin, no connection attempt at all.
                    if (credential.sshHostKeyPin.isBlank()) {
                        val assessment = OutageAssessment.assess(ConnectivityState.AUTH_FAILED, node.consecutiveFailures + 1, routeVerified())
                        // Phase 7B.4: missing pin is an auth/config failure, not packet loss;
                        // keep last measured loss + MISSING_INTERIM (RCA keeps DEGRADED via failure count).
                        val updated = node.copy(state = NocNodeState.DEGRADED, consecutiveFailures = node.consecutiveFailures + 1, telemetryQuality = TelemetryQuality.MISSING_INTERIM)
                        val pt = TelemetryPoint(
                            timestampMillis = now, nodeId = node.id,
                            rxMbps = updated.rxMbps, txMbps = updated.txMbps,
                            latencyMs = updated.latencyMs, packetLossPct = updated.packetLossPct,
                            signalDbm = updated.signalDbm, temperatureC = updated.temperatureC,
                            quality = TelemetryQuality.MISSING_INTERIM, source = updated.telemetrySource,
                            freshness = if (node.lastPollMillis > 0L) DataFreshness.STALE else DataFreshness.UNKNOWN
                        )
                        return NodeProbeOutcome(
                            node = updated,
                            point = pt,
                            summary = "SSH host-key pin missing for $host — pin out-of-band first. ${assessment.summaryEn}",
                            assessment = assessment,
                            transportKind = transport?.kind
                        )
                    }
                    transportGate(host, credential.port)?.let { gate ->
                        return suspectedOutcome(node, gate, now)
                    }
                    val executor = com.example.noc.transport.JSchReadOnlySshExecutor.fromTransport(
                        transport ?: com.example.noc.transport.DirectDeviceTransport(),
                        pinnedFingerprints = mapOf(host.trim() to credential.sshHostKeyPin.trim())
                    )
                    val command = when {
                        node.vendor.contains("ubiquiti", true) -> "mca-status"
                        node.vendor.contains("mikrotik", true) -> "/system resource print"
                        else -> "/interface print"
                    }
                    val out = executor.executeWithSecret(host, credential.port, credential.username, secret, command)
                    if (out is ProbeOutcome.UdpReplied) {
                        val firstLine = out.bytes.toString(Charsets.UTF_8).lineSequence().firstOrNull()?.take(160).orEmpty()
                        val updatedNode = node.copy(
                            rawReachable = true,
                            state = NocNodeState.ONLINE,
                            telemetrySource = TelemetrySource.SSH_RO,
                            telemetryQuality = TelemetryQuality.VALID,
                            latencyMs = out.latencyMs.coerceAtLeast(1L),
                            lastPollMillis = now,
                            freshness = DataFreshness.MEASURED,
                            consecutiveFailures = 0,
                            snmpProfileSummary = "SSH RO: $firstLine"
                        )
                        val pt = TelemetryPoint(
                            timestampMillis = now, nodeId = node.id,
                            rxMbps = updatedNode.rxMbps, txMbps = updatedNode.txMbps,
                            latencyMs = updatedNode.latencyMs, packetLossPct = updatedNode.packetLossPct,
                            signalDbm = updatedNode.signalDbm, temperatureC = updatedNode.temperatureC,
                            quality = TelemetryQuality.VALID, source = TelemetrySource.SSH_RO,
                            freshness = DataFreshness.MEASURED
                        )
                        return NodeProbeOutcome(updatedNode, pt, summary = "SSH RO OK: $firstLine", transportKind = transport?.kind)
                    }
                    // SSH failure falls through to LAN ICMP/TCP reachability below.
                }
            }

            ManagementProtocol.ROUTEROS_REST,
            ManagementProtocol.ROUTEROS_API_PLAIN,
            ManagementProtocol.ROUTEROS_API_TLS -> {
                if (credential != null && secret.isNotBlank()) {
                    transportGate(credential.host.ifBlank { node.ipAddress }, credential.port)?.let { gate ->
                        return suspectedOutcome(node, gate, now)
                    }
                    val outcome = executeRouterOsBundle(
                        host = credential.host.ifBlank { node.ipAddress },
                        port = credential.port,
                        protocol = proto,
                        username = credential.username,
                        secret = secret
                    )
                    if (outcome is CompanyApiOutcome.Success) {
                        val b = outcome.data
                        val primarySig = b.wirelessStations.firstOrNull()?.signalStrengthDbm ?: node.signalDbm
                        val primaryCcq = b.wirelessStations.firstOrNull()?.txCcqPct ?: node.ccqPercent
                        val mappedSessions = b.activeSessions.map { s ->
                            s.copy(
                                companyId = node.companyId,
                                nasNodeId = node.id,
                                siteId = node.siteId,
                                sectorId = node.sectorId
                            )
                        }
                        val updatedNode = node.copy(
                            firmwareVersion = b.identity.routerOsVersion,
                            rawReachable = true,
                            state = NocNodeState.ONLINE,
                            telemetrySource = TelemetrySource.ROUTEROS_API_RO,
                            telemetryQuality = TelemetryQuality.VALID,
                            cpuPct = b.identity.cpuLoadPct,
                            memoryPct = computeMemPct(b),
                            latencyMs = b.latencyMs.coerceAtLeast(1L),
                            signalDbm = primarySig,
                            ccqPercent = primaryCcq,
                            lastPollMillis = now,
                            freshness = DataFreshness.MEASURED,
                            consecutiveFailures = 0,
                            snmpProfileSummary = "${b.identity.identityName} (${b.identity.boardName})"
                        )
                        val pt = TelemetryPoint(
                            timestampMillis = now,
                            nodeId = node.id,
                            rxMbps = updatedNode.rxMbps,
                            txMbps = updatedNode.txMbps,
                            latencyMs = updatedNode.latencyMs,
                            packetLossPct = 0.0,
                            signalDbm = updatedNode.signalDbm,
                            temperatureC = updatedNode.temperatureC,
                            quality = TelemetryQuality.VALID,
                            source = TelemetrySource.ROUTEROS_API_RO,
                            freshness = DataFreshness.MEASURED
                        )
                        return NodeProbeOutcome(
                            node = updatedNode,
                            point = pt,
                            routerBundle = b,
                            collectedSessions = mappedSessions,
                            summary = "RouterOS ${b.identity.identityName}: CPU ${b.identity.cpuLoadPct}%, ${b.interfaces.size} interfaces, ${mappedSessions.size} PPPoE"
                        )
                    }
                }
            }

            ManagementProtocol.SNMPV2C,
            ManagementProtocol.SNMPV3 -> {
                if (credential == null || (proto == ManagementProtocol.SNMPV3 && secret.isBlank()))
                    return deniedProfile(node)
                val target = SnmpTargetSpec(
                    host = credential.host,
                    port = credential.port,
                    version = if (proto == ManagementProtocol.SNMPV2C) SnmpVersion.V2C else SnmpVersion.V3_AUTH_PRIV,
                    securityProfileRef = if (proto == ManagementProtocol.SNMPV2C) {
                        secret.ifBlank { credential.username.takeUnless { it == "SNMPv2c" }.orEmpty() }
                    } else {
                        credential.id
                    }
                )
                if (proto == ManagementProtocol.SNMPV3) {
                    snmpClient.registerV3Config(
                        credential.id,
                        com.example.noc.adapters.SnmpV3AuthConfig(
                            username = credential.username,
                            authPassword = secret,
                            privPassword = if (credential.snmpPrivProtocol == "AES") secret else "",
                            useSha256 = credential.snmpPrivProtocol == "AES",
                            useAesPriv = credential.snmpPrivProtocol == "AES"
                        )
                    )
                }
                transportGate(target.host, target.port)?.let { gate -> return suspectedOutcome(node, gate, now) }
                when (val snmpOut = snmpClient.probeVendorMetrics(target, node.vendor)) {
                    is CompanyApiOutcome.Success -> {
                        val m = snmpOut.data
                        val updatedNode = node.copy(
                            rawReachable = true,
                            state = NocNodeState.ONLINE,
                            telemetrySource = if (proto == ManagementProtocol.SNMPV2C) TelemetrySource.SNMPV2C_POLL else TelemetrySource.SNMPV3_POLL,
                            telemetryQuality = TelemetryQuality.VALID,
                            temperatureC = m.temperatureC ?: node.temperatureC,
                            signalDbm = m.wirelessSignalDbm ?: node.signalDbm,
                            ccqPercent = m.wirelessCcqPct ?: node.ccqPercent,
                            latencyMs = m.latencyMs.coerceAtLeast(1L),
                            uptimeSeconds = (m.uptimeTicks ?: (node.uptimeSeconds * 100L)) / 100L,
                            lastPollMillis = now,
                            freshness = DataFreshness.MEASURED,
                            consecutiveFailures = 0,
                            snmpProfileSummary = buildString {
                                append(m.sysName ?: node.name)
                                if (m.voltageV != null) append(" · ${m.voltageV}V")
                                if (m.unsupportedOids.isNotEmpty()) append(" · UNSUPPORTED(${m.unsupportedOids.size})")
                            }
                        )
                        val pt = TelemetryPoint(
                            timestampMillis = now,
                            nodeId = node.id,
                            rxMbps = updatedNode.rxMbps,
                            txMbps = updatedNode.txMbps,
                            latencyMs = updatedNode.latencyMs,
                            packetLossPct = 0.0,
                            signalDbm = updatedNode.signalDbm,
                            temperatureC = updatedNode.temperatureC,
                            quality = TelemetryQuality.VALID,
                            source = updatedNode.telemetrySource,
                            freshness = DataFreshness.MEASURED
                        )
                        return NodeProbeOutcome(
                            node = updatedNode,
                            point = pt,
                            summary = "SNMP OK (${m.latencyMs}ms): ${m.sysName ?: node.ipAddress}"
                        )
                    }
                    else -> Unit // fall through to LAN ICMP/TCP probe
                }
            }

            ManagementProtocol.ICMP_TCP,
            ManagementProtocol.AGENT_RELAY -> Unit
        }

        // Fallback / Direct ICMP-TCP Reachability Probe (Phase 7B: via transport when configured)
        val probe = if (transport != null) {
            var r: ProbeResult? = null
            for (p in listOf(80, 443, 8291, 22)) {
                val o = transport.tcpConnect(node.ipAddress.trim(), p, timeoutMs = 900)
                if (o.state == ConnectivityState.MEASURED) { r = ProbeResult(true, o.latencyMs, "transport ${transport.kind} tcp:$p (${o.latencyMs}ms)"); break }
            }
            r ?: ProbeResult(false, 0, "transport ${transport.kind}: unreachable/timeout on management ports (suspected, not confirmed outage)")
        } else lanProber(node.ipAddress)
        val nextFailures = if (probe.reachable) 0 else node.consecutiveFailures + 1
        val isOfflineNow = !probe.reachable && nextFailures >= retryPolicy.failureThresholdBeforeOffline
        val nextState = when {
            probe.reachable -> NocNodeState.ONLINE
            isOfflineNow -> NocNodeState.OFFLINE
            else -> NocNodeState.DEGRADED // transient single-failure grace
        }
        val freshness = if (probe.reachable) DataFreshness.MEASURED else if (node.lastPollMillis > 0L) DataFreshness.STALE else DataFreshness.UNKNOWN
        val updatedNode = node.copy(
            rawReachable = !isOfflineNow && (probe.reachable || node.rawReachable),
            state = nextState,
            telemetrySource = TelemetrySource.LAN_ICMP_TCP,
            telemetryQuality = if (probe.reachable) TelemetryQuality.VALID else TelemetryQuality.MISSING_INTERIM,
            latencyMs = if (probe.reachable) probe.latencyMs.coerceAtLeast(1L) else node.latencyMs,
            packetLossPct = if (probe.reachable) 0.0 else 100.0,
            lastPollMillis = if (probe.reachable) now else node.lastPollMillis,
            freshness = freshness,
            consecutiveFailures = nextFailures
        )
        val pt = TelemetryPoint(
            timestampMillis = now,
            nodeId = node.id,
            rxMbps = updatedNode.rxMbps,
            txMbps = updatedNode.txMbps,
            latencyMs = updatedNode.latencyMs,
            packetLossPct = updatedNode.packetLossPct,
            signalDbm = updatedNode.signalDbm,
            temperatureC = updatedNode.temperatureC,
            quality = updatedNode.telemetryQuality,
            source = TelemetrySource.LAN_ICMP_TCP,
            freshness = freshness
        )
        return NodeProbeOutcome(node = updatedNode, point = pt, summary = probe.detail)
    }

    /** Explicit remote mapping for [node], or null when the existing LAN
     *  paths apply (no mapping, no client, or route verified direct-LAN). */
    private fun remoteMappingFor(node: NocNode): RemoteDeviceMapping? {
        if (routeVerified()) return null
        if (remoteOperationClientProvider() == null) return null
        return remoteMappingsProvider()[node.id]
    }

    private suspend fun attemptRemoteProbeOnce(
        node: NocNode,
        mapping: RemoteDeviceMapping,
        now: Long
    ): NodeProbeOutcome {
        // Fail closed on scope mismatch: a mapping for another company/site
        // must never dispatch (and must not fall back to any other path).
        if (mapping.companyId != node.companyId || mapping.siteId != node.siteId) {
            return remoteFailureOutcome(
                node,
                "scope-mismatch (mapping ${mapping.companyId}/${mapping.siteId} != node ${node.companyId}/${node.siteId})",
                now,
                retryPolicy.failureThresholdBeforeOffline
            )
        }
        val client = remoteOperationClientProvider()
            ?: return remoteFailureOutcome(node, "unconfigured:remote client unavailable", now, retryPolicy.failureThresholdBeforeOffline)
        val safeId = node.id.map { if (it.isLetterOrDigit() || it == '-' || it == '_' || it == '.') it else '-' }.joinToString("").take(80)
        val outcome = client.execute(
            com.example.noc.transport.RemoteOperationRequest(
                deviceId = mapping.remoteDeviceId,
                params = mapping.params,
                companyId = node.companyId,
                siteId = node.siteId,
                gatewayId = mapping.gatewayId,
                timeoutMs = retryPolicy.timeoutMs.toLong().coerceIn(1_000L, 60_000L),
                requestId = "remote-$safeId-$now"
            )
        )
        // E.3-B.1: a content-free success map (e.g. vendor/httpStatus only
        // from a failed device page the gateway did not reject) is not a
        // measurement — fail closed, preserve last valid values/timestamps.
        if (outcome is com.example.noc.transport.RemoteOperationOutcome.Success &&
            !isGenuineReading(outcome.reading)
        ) {
            persistRemoteOntReading(node, mapping, null, "empty-reading", now)
            return remoteFailureOutcome(node, "empty-reading", now, retryPolicy.failureThresholdBeforeOffline)
        }
        return when (outcome) {
            is com.example.noc.transport.RemoteOperationOutcome.Success -> {
                persistRemoteOntReading(node, mapping, outcome.reading, null, now)
                val updated = applyRemoteReading(node, outcome.reading, now, outcome.durationMs)
                val pt = TelemetryPoint(
                    timestampMillis = now,
                    nodeId = node.id,
                    rxMbps = updated.rxMbps,
                    txMbps = updated.txMbps,
                    latencyMs = updated.latencyMs,
                    packetLossPct = updated.packetLossPct,
                    signalDbm = updated.signalDbm,
                    temperatureC = updated.temperatureC,
                    quality = TelemetryQuality.VALID,
                    source = TelemetrySource.REMOTE_GATEWAY_RO,
                    freshness = DataFreshness.MEASURED
                )
                NodeProbeOutcome(
                    node = updated,
                    point = pt,
                    summary = "Remote gateway OK (${outcome.durationMs}ms, operation=${outcome.operation}): ${updated.snmpProfileSummary}",
                    transportKind = null
                )
            }
            else -> {
                persistRemoteOntReading(node, mapping, null, remoteOutcomeSummary(outcome), now)
                remoteFailureOutcome(
                    node,
                    remoteOutcomeSummary(outcome),
                    now,
                    retryPolicy.failureThresholdBeforeOffline
                )
            }
        }
    }

    /**
     * Phase 7C.2-E.3-B: persist a genuine remote ONT optical reading onto the
     * explicitly mapped ONU (company-verified) so subscriber analytics read
     * the same record/chart series as LAN OLT polls. A reading without an
     * Rx value produces no sample (never fabricated); failures keep the
     * last genuine Rx and record the error in lastDownReason with STALE
     * freshness. No mapping/ONU mismatch = no optical write at all.
     */
    private suspend fun persistRemoteOntReading(
        node: NocNode,
        mapping: RemoteDeviceMapping,
        reading: Map<String, String>?,
        failureSummary: String?,
        now: Long
    ) {
        val onuId = mapping.onuId ?: return
        if (mapping.params !is com.example.noc.transport.RemoteOperationParams.OntOptical) return
        val onu = persistentRepo.observeLiveSnapshot().first().onus
            .firstOrNull { it.id == onuId && it.companyId == node.companyId } ?: return
        if (failureSummary != null) {
            persistentRepo.saveOnusAndOpticalSamples(
                companyId = node.companyId,
                onus = listOf(
                    onu.copy(
                        freshness = DataFreshness.STALE,
                        lastDownReason = "Remote gateway probe failed: $failureSummary"
                    )
                ),
                samples = emptyList()
            )
            return
        }
        val rx = reading?.let {
            it["rxDbm"] ?: it["rxPower"] ?: it["rxPwr"] ?: it["opticalRxDbm"]
        }?.trim()?.toDoubleOrNull() ?: return
        fun readingDouble(vararg keys: String): Double? =
            keys.firstNotNullOfOrNull { reading?.get(it)?.trim()?.toDoubleOrNull() }
        val updatedOnu = onu.copy(
            rxPowerDbm = rx,
            txPowerDbm = readingDouble("txDbm", "txPower", "txPwr") ?: onu.txPowerDbm,
            temperatureC = readingDouble("temperature", "temperatureC") ?: onu.temperatureC,
            voltageV = readingDouble("voltage", "voltageV") ?: onu.voltageV,
            status = com.example.noc.model.OnuOperStatus.ONLINE,
            lastDownReason = null,
            freshness = DataFreshness.MEASURED,
            lastPollMillis = now
        )
        val sample = com.example.noc.model.OpticalReadingSample(
            id = "opt_remote_${onu.id}_$now",
            companyId = node.companyId,
            oltId = onu.oltId,
            ponPortId = onu.ponPortId,
            onuId = onu.id,
            timestampMillis = now,
            rxPowerDbm = rx,
            txPowerDbm = readingDouble("txDbm", "txPower", "txPwr") ?: 0.0,
            oltRxDbm = readingDouble("oltRxDbm", "oltRx"),
            temperatureC = readingDouble("temperature", "temperatureC") ?: 0.0,
            voltageV = readingDouble("voltage", "voltageV") ?: 0.0,
            source = TelemetrySource.REMOTE_GATEWAY_RO,
            freshness = DataFreshness.MEASURED
        )
        persistentRepo.saveOnusAndOpticalSamples(
            companyId = node.companyId,
            onus = listOf(updatedOnu),
            samples = listOf(sample)
        )
    }

    suspend fun executeRouterOsBundle(
        host: String,
        port: Int,
        protocol: ManagementProtocol,
        username: String,
        secret: String
    ): CompanyApiOutcome<MikroTikTelemetryBundle> {
        val kind = when (protocol) {
            ManagementProtocol.ROUTEROS_API_PLAIN -> MikroTikProtocolKind.BINARY_API_8728
            ManagementProtocol.ROUTEROS_API_TLS -> MikroTikProtocolKind.BINARY_API_TLS_8729
            else -> MikroTikProtocolKind.REST_V7_HTTPS
        }
        val handle = RouterOsCredentialHandle(
            host = host.trim(),
            port = port,
            protocolKind = kind,
            username = username.trim(),
            useReadOnlyEnforced = true
        )
        return when (kind) {
            MikroTikProtocolKind.REST_V7_HTTPS -> restClient.collectFullTelemetry(handle, secret)
            MikroTikProtocolKind.BINARY_API_8728 -> binaryPlainClient.collectFullTelemetry(handle, secret)
            MikroTikProtocolKind.BINARY_API_TLS_8729 -> binaryTlsClient.collectFullTelemetry(handle, secret)
            MikroTikProtocolKind.SNMP -> CompanyApiOutcome.Unconfigured("Use RealSnmpClient for SNMP targets")
        }
    }

    override fun startLiveDeviceObserver(deviceId: String) {
        observedNodeId = deviceId
    }

    override fun stopLiveDeviceObserver(deviceId: String) {
        if (observedNodeId == deviceId) observedNodeId = null
    }

    override suspend fun uploadReadingsBatch(readings: List<DeviceReadingUploadPayload>): CompanyApiOutcome<Int> {
        // RE-01 / RE-09: Remote private upload endpoint awaits Blutter reverse-engineering confirmation.
        return CompanyApiOutcome.Unconfigured("Remote readings upload awaits RE-01 / RE-09 specification.")
    }

    private fun computeMemPct(b: MikroTikTelemetryBundle): Int {
        if (b.totalMemoryBytes <= 0L) return 0
        val used = (b.totalMemoryBytes - b.identity.freeMemoryBytes).coerceAtLeast(0L)
        return ((used * 100L) / b.totalMemoryBytes).toInt().coerceIn(0, 100)
    }
}
