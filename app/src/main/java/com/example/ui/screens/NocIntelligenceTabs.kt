package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.NetworkPing
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.utils.formatDateTime
import com.example.core.utils.tr
import com.example.noc.engine.AccountingAndCounterEngine
import com.example.noc.model.HealthGrade
import com.example.noc.model.MonitoringCadenceSource
import com.example.noc.model.MonitoringProfile
import com.example.noc.model.MonitoringRunState
import com.example.ui.components.CompactButton
import com.example.ui.components.CompactOutlinedButton
import com.example.ui.components.ErpCard
import com.example.ui.components.NumberTextField
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CoralDanger
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSecondary
import com.example.ui.theme.VioletTertiary
import com.example.viewmodel.MainErpUiState
import com.example.viewmodel.MainErpViewModel
import java.util.UUID

@OptIn(ExperimentalLayoutApi::class)
fun LazyListScope.nocMonitoringProfilesTab(
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    companyId: String
) {
    val profiles = state.noc.monitoringProfiles
    val runs = state.noc.monitoringRuns

    item {
        ErpCard(modifier = Modifier.fillMaxWidth().testTag("re09_scheduler_notice"), accentColor = AmberWarning) {
            Text(
                tr("سياسة الجدولة (RE-09 مقيّد بالأدلة)", "Scheduler Policy (RE-09 Evidence Contract)"),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = AmberWarning
            )
            Text(
                tr(
                    "توقيت الجدولة الخلفية الأصلي في التطبيق قيد التحقق الهندسي العكسي (RE-09 = null). يمكنك تشغيل الفحص يدوياً بالملفات المحفوظة دون اختراع توقيت غير مؤكد.",
                    "Original background scheduler cadence awaits RE-09 Blutter verification (null). Profiles execute on-demand with real bounded concurrency, timeouts, and retries."
                ),
                style = MaterialTheme.typography.bodySmall
            )
        }
    }

    item {
        var profName by remember { mutableStateOf("Standard NOC Profile") }
        var timeoutMs by remember { mutableStateOf("2500") }
        var retries by remember { mutableStateOf("2") }
        var maxConc by remember { mutableStateOf("4") }
        var latWarn by remember { mutableStateOf("80") }
        var optWarn by remember { mutableStateOf("-25.0") }
        var includeMikrotik by remember { mutableStateOf(true) }
        var includeOlts by remember { mutableStateOf(true) }
        var enableLocalSchedule by remember { mutableStateOf(false) }
        var localIntervalMin by remember { mutableStateOf("15") }

        ErpCard(modifier = Modifier.fillMaxWidth().testTag("monitoring_profile_editor"), accentColor = CyanPrimary) {
            Text(tr("إعداد ملف مراقبة دائم (Room)", "Configure Persistent Monitoring Profile"), fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedTextField(
                value = profName,
                onValueChange = { profName = it },
                label = { Text(tr("اسم الملف", "Profile Name")) },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberTextField(value = timeoutMs, onValueChange = { timeoutMs = it }, label = "Timeout ms", allowDecimal = false, modifier = Modifier.weight(1f))
                NumberTextField(value = retries, onValueChange = { retries = it }, label = "Retries", allowDecimal = false, modifier = Modifier.weight(1f))
                NumberTextField(value = maxConc, onValueChange = { maxConc = it }, label = "Concurrency", allowDecimal = false, modifier = Modifier.weight(1f))
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberTextField(value = latWarn, onValueChange = { latWarn = it }, label = "Latency Warn ms", allowDecimal = false, modifier = Modifier.weight(1f))
                OutlinedTextField(value = optWarn, onValueChange = { optWarn = it }, label = { Text("Optical dBm") }, modifier = Modifier.weight(1f))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = includeMikrotik, onCheckedChange = { includeMikrotik = it })
                Text("MikroTik / LAN", style = MaterialTheme.typography.bodySmall)
                Checkbox(checked = includeOlts, onCheckedChange = { includeOlts = it })
                Text("OLT SNMP", style = MaterialTheme.typography.bodySmall)
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Checkbox(
                    checked = enableLocalSchedule,
                    onCheckedChange = { enableLocalSchedule = it },
                    modifier = Modifier.testTag("monitoring_local_schedule_checkbox")
                )
                Text(
                    tr("جدولة Android WorkManager المحلية (ليست RE-09، >= 15 د)", "Local WorkManager Schedule (Not RE-09, >=15m)"),
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.weight(1f)
                )
            }
            if (enableLocalSchedule) {
                NumberTextField(
                    value = localIntervalMin,
                    onValueChange = { localIntervalMin = it },
                    label = tr("الفاصل بالدقائق (15-1440)", "Interval Minutes (15-1440)"),
                    allowDecimal = false,
                    modifier = Modifier.fillMaxWidth().testTag("monitoring_local_interval_input")
                )
                Spacer(modifier = Modifier.height(6.dp))
            }
            val canSave = state.rolePermissions.canManageNocTopology || state.rolePermissions.canRunNetworkProbes
            CompactButton(
                text = tr("حفظ ملف المراقبة", "Save Monitoring Profile"),
                icon = Icons.Filled.Save,
                enabled = canSave,
                onClick = {
                    val parsedInterval = if (enableLocalSchedule) {
                        (localIntervalMin.toIntOrNull() ?: 15).coerceIn(15, 1440)
                    } else null
                    viewModel.nocSaveMonitoringProfile(
                        MonitoringProfile(
                            id = "mp_${UUID.randomUUID().toString().take(8)}",
                            companyId = companyId,
                            name = profName.trim().ifBlank { "NOC Profile" },
                            timeoutMs = (timeoutMs.toIntOrNull() ?: 2500).coerceIn(300, 15000),
                            retryAttempts = (retries.toIntOrNull() ?: 2).coerceIn(1, 4),
                            maxConcurrency = (maxConc.toIntOrNull() ?: 4).coerceIn(1, 8),
                            includeMikrotik = includeMikrotik,
                            includeOlts = includeOlts,
                            cadenceSource = if (enableLocalSchedule) MonitoringCadenceSource.USER_CONFIGURED_LOCAL else MonitoringCadenceSource.MANUAL_ON_DEMAND,
                            userConfiguredIntervalMinutes = parsedInterval,
                            latencyWarnMs = (latWarn.toLongOrNull() ?: 80L).coerceAtLeast(10L),
                            opticalWarnDbm = optWarn.toDoubleOrNull() ?: -25.0
                        )
                    )
                },
                modifier = Modifier.fillMaxWidth().testTag("save_monitoring_profile_btn")
            )
            if (state.noc.isProbeSweepRunning) {
                Spacer(modifier = Modifier.height(6.dp))
                CompactOutlinedButton(
                    text = tr("إيقاف الفحص الجاري", "Cancel Active Sweep"),
                    onClick = { viewModel.nocCancelSweep() },
                    contentColor = CoralDanger,
                    modifier = Modifier.fillMaxWidth().testTag("cancel_active_sweep_btn")
                )
            }
        }
    }

    item { SectionHeader(tr("الملفات المحفوظة (${profiles.size})", "Saved Profiles (${profiles.size})")) }
    items(profiles, key = { it.id }) { prof ->
        ErpCard(modifier = Modifier.fillMaxWidth().testTag("profile_card_${prof.id}"), accentColor = EmeraldSecondary) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(prof.name, fontWeight = FontWeight.Bold)
                    Text(
                        "Timeout ${prof.timeoutMs}ms · Retries ${prof.retryAttempts} · Concurrency ${prof.maxConcurrency} · Lat >=${prof.latencyWarnMs}ms · Opt <${prof.opticalWarnDbm}dBm",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(prof.cadenceSource.labelAr, style = MaterialTheme.typography.labelSmall, color = AmberWarning)
                }
                IconButton(onClick = { viewModel.nocDeleteMonitoringProfile(prof.id) }) {
                    Icon(Icons.Filled.Delete, contentDescription = tr("حذف", "Delete"), tint = CoralDanger)
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            CompactButton(
                text = tr("تشغيل فحص وفق هذا الملف", "Run Profiled Sweep"),
                icon = Icons.Filled.NetworkPing,
                onClick = { viewModel.nocRunProfiledSweep(prof) },
                modifier = Modifier.fillMaxWidth().testTag("run_profile_${prof.id}")
            )
        }
    }

    item { SectionHeader(tr("سجل تشغيلات المراقبة (${runs.size})", "Persistent Monitoring Runs (${runs.size})")) }
    items(runs.take(15), key = { it.id }) { run ->
        val runCol = when (run.state) {
            MonitoringRunState.COMPLETED -> EmeraldSecondary
            MonitoringRunState.PARTIAL -> AmberWarning
            MonitoringRunState.CANCELLED -> VioletTertiary
            MonitoringRunState.FAILED -> CoralDanger
            MonitoringRunState.RUNNING -> CyanPrimary
        }
        ErpCard(modifier = Modifier.fillMaxWidth().testTag("monitoring_run_${run.id}"), accentColor = runCol) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(run.profileName, fontWeight = FontWeight.Bold)
                    Text(formatDateTime(run.startedAtMillis), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                StatusPill(text = run.state.labelEn, color = runCol)
            }
            Text(
                tr(
                    "الهدف: ${run.targetsProbed} | متصل: ${run.reachableCount} | فشل: ${run.failedCount} | غير مدعوم: ${run.unsupportedCount} | المدة: ${run.durationMs}ms",
                    "Targets: ${run.targetsProbed} · OK: ${run.reachableCount} · Fail: ${run.failedCount} · Unsupported: ${run.unsupportedCount} · ${run.durationMs}ms"
                ),
                style = MaterialTheme.typography.bodySmall
            )
            if (run.summaryLog.isNotBlank()) {
                Text(run.summaryLog, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
fun LazyListScope.nocHistoricalAnalyticsTab(state: MainErpUiState) {
    val dash = state.noc.historicalAnalytics

    item {
        ErpCard(
            modifier = Modifier.fillMaxWidth().testTag("analytics_coverage_card"),
            accentColor = if (dash.measurementCoveragePct >= 70) EmeraldSecondary else AmberWarning
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(tr("التحليلات التاريخية وتغطية القياس", "Historical Analytics & Coverage"), fontWeight = FontWeight.Bold)
                StatusPill(
                    text = "${dash.measurementCoveragePct}% Coverage",
                    color = if (dash.measurementCoveragePct >= 70) EmeraldSecondary else AmberWarning
                )
            }
            if (dash.incompleteReasons.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    tr("أبعاد ناقصة القياس (لا يتم تلفيقها):", "Incomplete Measurement Coverage:"),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = AmberWarning
                )
                dash.incompleteReasons.forEach { reason ->
                    Text("• $reason", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }

    data class AnalyticsRowSpec(val titleAr: String, val titleEn: String, val metricAr: String, val metricEn: String, val note: String)

    val cards = listOf(
        AnalyticsRowSpec(
            "1. توفر الشبكة Availability",
            "1. Network Availability",
            dash.availabilityPct?.let { "${"%.1f".format(it)}%" } ?: "غير متاح",
            dash.availabilityPct?.let { "${"%.1f".format(it)}%" } ?: "Unavailable",
            dash.availabilityCoverageNote
        ),
        AnalyticsRowSpec(
            "2. استغلال الترافيك Traffic",
            "2. Traffic Utilization",
            if (dash.trafficAvgRxMbps != null) "↓${"%.1f".format(dash.trafficAvgRxMbps)} / ↑${"%.1f".format(dash.trafficAvgTxMbps ?: 0.0)} Mbps"
            else "↓ ${AccountingAndCounterEngine.formatBytesCompact(dash.totalSessionDownloadBytes)}",
            if (dash.trafficAvgRxMbps != null) "↓${"%.1f".format(dash.trafficAvgRxMbps)} / ↑${"%.1f".format(dash.trafficAvgTxMbps ?: 0.0)} Mbps"
            else "↓ ${AccountingAndCounterEngine.formatBytesCompact(dash.totalSessionDownloadBytes)}",
            dash.trafficCoverageNote
        ),
        AnalyticsRowSpec(
            "3. اتجاه الإشارة البصرية Optical",
            "3. Optical Signal Trends",
            dash.opticalAvgRxDbm?.let { "Avg ${"%.1f".format(it)} dBm (Min ${"%.1f".format(dash.opticalWorstRxDbm ?: it)})" } ?: "لا توجد عينات",
            dash.opticalAvgRxDbm?.let { "Avg ${"%.1f".format(it)} dBm (Min ${"%.1f".format(dash.opticalWorstRxDbm ?: it)})" } ?: "No Samples",
            dash.opticalCoverageNote
        ),
        AnalyticsRowSpec(
            "4. ارتباط المشتركين Subscribers",
            "4. Subscriber Connectivity",
            dash.subscriberConnectivityPct?.let { "$it% (${dash.subscriberVerifiedCount}/${dash.subscriberTotalCount})" } ?: "0/${dash.subscriberTotalCount}",
            dash.subscriberConnectivityPct?.let { "$it% (${dash.subscriberVerifiedCount}/${dash.subscriberTotalCount})" } ?: "0/${dash.subscriberTotalCount}",
            dash.subscriberCoverageNote
        ),
        AnalyticsRowSpec(
            "5. أعطال الأجهزة Outages",
            "5. Device Outages",
            "${dash.deviceOutageCount} (${dash.activeOutageCount} نشط)",
            "${dash.deviceOutageCount} (${dash.activeOutageCount} active)",
            dash.outageCoverageNote
        ),
        AnalyticsRowSpec(
            "6. تكرار الحوادث Frequency",
            "6. Incident Frequency",
            dash.incidentFrequencyPerWeek?.let { "${"%.1f".format(it)} / أسبوع (${dash.incidentTotalCount})" } ?: "0",
            dash.incidentFrequencyPerWeek?.let { "${"%.1f".format(it)} / week (${dash.incidentTotalCount})" } ?: "0",
            dash.incidentCoverageNote
        ),
        AnalyticsRowSpec(
            "7. زمن التعافي Recovery",
            "7. Recovery Duration",
            dash.avgRecoveryDurationMinutes?.let { "$it دقيقة (${dash.resolvedIncidentCount} مُغلق)" } ?: "غير متاح",
            dash.avgRecoveryDurationMinutes?.let { "$it min (${dash.resolvedIncidentCount} closed)" } ?: "Unavailable",
            dash.recoveryCoverageNote
        ),
        AnalyticsRowSpec(
            "8. استهلاك السعة Capacity",
            "8. Capacity Utilization",
            dash.capacityPeakPct?.let { "Peak $it% (${dash.capacityOverloadedCount} >=80%)" } ?: "غير محدد",
            dash.capacityPeakPct?.let { "Peak $it% (${dash.capacityOverloadedCount} >=80%)" } ?: "Unmeasured",
            dash.capacityCoverageNote
        )
    )

    items(cards.size) { idx ->
        val row = cards[idx]
        ErpCard(modifier = Modifier.fillMaxWidth().testTag("analytics_dim_${idx + 1}"), accentColor = CyanPrimary, contentPadding = PaddingValues(12.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(tr(row.titleAr, row.titleEn), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text(tr(row.metricAr, row.metricEn), fontWeight = FontWeight.Bold, color = CyanPrimary)
            }
            Text(row.note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
fun LazyListScope.nocBackupRestoreTab(
    state: MainErpUiState,
    viewModel: MainErpViewModel
) {
    item {
        var backupJsonText by remember { mutableStateOf("") }
        val validation = state.noc.lastBackupValidation

        ErpCard(modifier = Modifier.fillMaxWidth().testTag("backup_security_card"), accentColor = EmeraldSecondary) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Security, contentDescription = null, tint = EmeraldSecondary)
                Column(modifier = Modifier.weight(1f)) {
                    Text(tr("حماية البيانات والنسخ الاحتياطي المعزول", "Company-Scoped Backup & Safe Restore"), fontWeight = FontWeight.Bold)
                    Text(
                        tr(
                            "تُستثنى كلمات المرور وبيانات اعتماد الأجهزة ومفاتيح AndroidKeyStore تلقائياً من جميع التصديريات مع تحقق SHA-256.",
                            "Device credentials, encrypted secrets, and AndroidKeyStore keys are strictly excluded from all exports and enforced by SHA-256 verification."
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CompactButton(
                    text = tr("تصدير نسخة JSON", "Export Company JSON"),
                    icon = Icons.Filled.Save,
                    onClick = { backupJsonText = viewModel.nocExportCompanyBackupJson() },
                    modifier = Modifier.testTag("export_noc_backup_btn")
                )
                CompactOutlinedButton(
                    text = tr("فحص التحقق", "Validate JSON"),
                    icon = Icons.Filled.VerifiedUser,
                    onClick = { viewModel.nocValidateAndRestoreBackupJson(backupJsonText, applyRestore = false) },
                    modifier = Modifier.testTag("validate_noc_backup_btn")
                )
                CompactOutlinedButton(
                    text = tr("استعادة آمنة", "Safe Restore"),
                    icon = Icons.Filled.Restore,
                    onClick = { viewModel.nocValidateAndRestoreBackupJson(backupJsonText, applyRestore = true) },
                    contentColor = AmberWarning,
                    modifier = Modifier.testTag("restore_noc_backup_btn")
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = backupJsonText,
                onValueChange = { backupJsonText = it },
                label = { Text(tr("محتوى النسخة الاحتياطية JSON", "Backup JSON Payload")) },
                minLines = 5,
                maxLines = 10,
                textStyle = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier.fillMaxWidth().testTag("backup_json_input")
            )
            if (validation != null) {
                Spacer(modifier = Modifier.height(8.dp))
                val vCol = if (validation.isValid) EmeraldSecondary else CoralDanger
                StatusPill(
                    text = if (validation.isValid) {
                        "Valid v${validation.schemaVersion} · Secrets Excluded=${validation.credentialsExcludedVerified}"
                    } else {
                        "Invalid: ${validation.errors.firstOrNull() ?: "Error"}"
                    },
                    color = vCol
                )
                if (validation.sha256.isNotBlank()) {
                    Text("SHA-256: ${validation.sha256.take(24)}...", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                }
                validation.warnings.forEach { w ->
                    Text("• $w", style = MaterialTheme.typography.labelSmall, color = AmberWarning)
                }
                validation.errors.forEach { e ->
                    Text("• $e", style = MaterialTheme.typography.labelSmall, color = CoralDanger)
                }
            }
        }
    }
}
