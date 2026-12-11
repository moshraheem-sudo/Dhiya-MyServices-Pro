package com.example.viewmodel

import com.example.core.preferences.UserUiPreferences
import com.example.data.model.Company
import com.example.data.model.NetworkDevice
import com.example.data.model.Subscriber
import com.example.noc.engine.NetworkIntelligenceEngine
import com.example.noc.model.NocSnapshot
import com.example.noc.model.NocWorkspaceMode

/**
 * Modular Phase 5 helper for MainErpViewModel:
 * - Company-scopes all Phase 5 tables (profiles, runs, alerts, timeline, maintenance windows,
 *   preventive schedules, and device inspections)
 * - Computes evidence-based NetworkHealthSummary & 8-dimension HistoricalAnalyticsDashboard
 *   from real measured/cached data without fabricating missing metrics.
 */
object NocPhase5Delegate {

    fun scopeAndEnrichSnapshot(
        raw: NocSnapshot,
        prefs: UserUiPreferences,
        activeComp: Company?,
        subscribers: List<Subscriber>,
        networkDevices: List<NetworkDevice>,
        lastBackupValidation: com.example.noc.model.NocBackupValidationReport?
    ): NocSnapshot {
        val phase4Scoped = NocPhase4Delegate.scopePhase4Snapshot(
            raw = raw,
            prefs = prefs,
            activeComp = activeComp,
            subscribers = subscribers,
            networkDevices = networkDevices
        )
        val isDemo = raw.workspaceMode == NocWorkspaceMode.SYNTHETIC_DEMO
        fun matchCompany(cid: String): Boolean =
            prefs.allCompaniesCombined || activeComp == null || cid == activeComp.id ||
                (isDemo && raw.sites.none { it.companyId == activeComp.id } && cid == "comp_noor")

        val profiles = raw.monitoringProfiles.filter { matchCompany(it.companyId) }
        val runs = raw.monitoringRuns.filter { matchCompany(it.companyId) }
        val alerts = raw.alertRecords.filter { matchCompany(it.companyId) }
        val timeline = raw.alertTimeline.filter { matchCompany(it.companyId) }
        val windows = raw.maintenanceWindows.filter { matchCompany(it.companyId) }
        val schedules = raw.preventiveSchedules.filter { matchCompany(it.companyId) }
        val inspections = raw.deviceInspections.filter { matchCompany(it.companyId) }

        val activeProfile = profiles.firstOrNull { it.active }
        val preEnriched = phase4Scoped.copy(
            monitoringProfiles = profiles,
            monitoringRuns = runs,
            alertRecords = alerts,
            alertTimeline = timeline,
            maintenanceWindows = windows,
            preventiveSchedules = schedules,
            deviceInspections = inspections,
            lastBackupValidation = lastBackupValidation
        )

        val healthSummary = NetworkIntelligenceEngine.assessNetworkHealth(preEnriched, activeProfile)
        val analytics = NetworkIntelligenceEngine.computeHistoricalAnalytics(preEnriched)

        return preEnriched.copy(
            healthSummary = healthSummary,
            historicalAnalytics = analytics
        )
    }
}
