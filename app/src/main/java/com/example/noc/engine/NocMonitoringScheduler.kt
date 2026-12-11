package com.example.noc.engine

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.noc.data.local.NocDatabase
import com.example.noc.model.MonitoringCadenceSource
import com.example.noc.model.MonitoringProfile
import com.example.noc.repository.PersistentNocRepository
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/**
 * Independent, user-configured Android WorkManager worker for this application's own
 * authorized read-only monitoring sweeps.
 *
 * RE-09 Compliance Notice:
 * Does NOT claim to reproduce the unverified original MyServices background scheduler cadence.
 * Executes strictly on user-configured intervals (>= 15 min per Android WorkManager floor)
 * with CONNECTED network and battery-not-low constraints.
 */
class NocMonitoringWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val companyId = inputData.getString(KEY_COMPANY_ID)?.trim().orEmpty()
        if (companyId.isBlank()) return Result.failure()

        val db = NocDatabase.getInstance(applicationContext)
        val repo = PersistentNocRepository(db.nocDao(), db)
        repo.recoverInterruptedRuns(companyId = companyId)

        val snap = repo.observeLiveSnapshot().first()
        val profile = snap.monitoringProfiles.firstOrNull {
            it.companyId == companyId &&
                it.active &&
                it.cadenceSource == MonitoringCadenceSource.USER_CONFIGURED_LOCAL &&
                (it.userConfiguredIntervalMinutes ?: 0) >= 15
        } ?: return Result.success() // Schedule disabled or removed; complete gracefully

        val coordinator = LiveNetworkProbeCoordinator(
            persistentRepo = repo,
            transport = com.example.noc.transport.RoutingDeviceTransport(
                direct = com.example.noc.transport.DirectDeviceTransport(),
                relay = com.example.noc.transport.DisabledRelayTransport(),
                isOnTargetLan = { true } // worker runs on-device; RoutingDeviceTransport still guards private/loopback hosts
            )
        )
        val outcome = coordinator.triggerCoordinatorSweep(profile.companyId)
        return if (outcome.isSuccess) {
            Result.success()
        } else if (runAttemptCount < 2) {
            Result.retry()
        } else {
            Result.failure()
        }
    }

    companion object {
        const val KEY_COMPANY_ID = "company_id"
    }
}

object MonitoringWorkScheduler {
    fun uniqueWorkName(companyId: String): String = "noc_local_monitor_$companyId"

    fun syncScheduleForProfile(context: Context, profile: MonitoringProfile) {
        val interval = profile.userConfiguredIntervalMinutes
        if (!profile.active ||
            profile.cadenceSource != MonitoringCadenceSource.USER_CONFIGURED_LOCAL ||
            interval == null ||
            interval < 15
        ) {
            cancelSchedule(context, profile.companyId)
            return
        }

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .build()

        val request = PeriodicWorkRequestBuilder<NocMonitoringWorker>(
            interval.toLong().coerceAtLeast(15L),
            TimeUnit.MINUTES
        )
            .setConstraints(constraints)
            .setInputData(workDataOf(NocMonitoringWorker.KEY_COMPANY_ID to profile.companyId))
            .addTag("noc_monitoring")
            .build()

        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            uniqueWorkName(profile.companyId),
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }

    fun cancelSchedule(context: Context, companyId: String) {
        if (companyId.isBlank()) return
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(uniqueWorkName(companyId))
    }
}
