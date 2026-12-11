package com.example.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.utils.tr
import com.example.noc.engine.CpeDeviceInfoService
import com.example.noc.engine.CpeFetchStatus
import com.example.viewmodel.MainErpUiState

/**
 * Phase 7B.5 — explicit one-shot CPE/ONT info fetch dialog, shared by
 * Devices, Subscriber Detail and Tower Monitoring. The operator picks ONE
 * saved credential profile and approves the exact target; the fetch then
 * makes a single read-only attempt. Outcomes are shown distinctly:
 * success / authentication failure / timeout / unreachable / unsupported.
 * Secrets are never displayed here.
 */
@Composable
fun CpeFetchDialog(
    state: MainErpUiState,
    companyId: String,
    label: String,
    host: String,
    vendorLabel: String,
    modelLabel: String = "",
    onFetch: (profileId: String, approved: Boolean) -> Unit,
    onClearResult: () -> Unit,
    onDismiss: () -> Unit,
    onOpenCpeCredentials: (() -> Unit)? = null
) {
    val family = CpeDeviceInfoService.familyForVendor(vendorLabel, modelLabel)
    val archer = CpeDeviceInfoService.isArcherDevice(vendorLabel, modelLabel)
    val profiles = remember(state.noc.cpeCredentialProfiles, companyId, family) {
        if (family == null) emptyList()
        else state.noc.cpeCredentialProfiles
            .filter { it.companyId == companyId && it.family == family }
            .sortedBy { it.sortOrder }
    }
    var selectedId by remember(label, profiles.firstOrNull()?.id) {
        mutableStateOf(profiles.firstOrNull()?.id ?: "")
    }
    val result = state.cpeFetch.takeIf { it.deviceLabel == label }
    val running = result?.status == CpeFetchStatus.RUNNING

    AlertDialog(
        onDismissRequest = { if (!running) { onClearResult(); onDismiss() } },
        modifier = Modifier.testTag("cpe_fetch_dialog"),
        title = { Text(tr("جلب معلومات الجهاز (قراءة فقط)", "Fetch Device Info (Read-only)"), fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            ) {
                Text("$label · $host", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                if (family != null) {
                    Text(
                        tr(family.labelAr, family.labelEn),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(8.dp))

                when {
                    archer -> Text(
                        tr(
                            "أجهزة TP-Link Archer تدخل بتشفير RSA ولا يدعمها التطبيق حالياً — لن تتم أي محاولة اتصال.",
                            "TP-Link Archer devices use RSA-encrypted login and are not supported yet — no connection will be attempted."
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    family == null -> Text(
                        tr(
                            "لا يوجد قارئ ويب CPE لهذا النوع من الأجهزة.",
                            "No CPE web reader exists for this device type."
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    profiles.isEmpty() -> {
                        Text(
                            tr(
                                "لا توجد ملفات اعتماد محفوظة لهذه العائلة في هذه الشركة. أضف واحداً أولاً من شاشة بيانات دخول الأجهزة.",
                                "No saved credential profiles for this family in this company. Add one first in the Device Login Credentials screen."
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    else -> {
                        Text(
                            tr(
                                "اختر ملف اعتماد واحداً محفوظاً. ستتم محاولة اتصال واحدة فقط بالهدف المعتمد أدناه — بلا أي تجريب تلقائي.",
                                "Select one saved credential profile. Exactly one connection attempt will be made to the approved target below — no automatic trying."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(6.dp))
                        profiles.forEachIndexed { index, profile ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
                            ) {
                                RadioButton(
                                    selected = selectedId == profile.id,
                                    onClick = { selectedId = profile.id },
                                    enabled = !running,
                                    modifier = Modifier.testTag("cpe_fetch_profile_$index")
                                )
                                Column {
                                    Text(
                                        profile.username.ifBlank { tr("كلمة مرور فقط", "Password only") } +
                                            if (profile.hasStoredSecret) tr(" · كلمة محفوظة", " · password saved") else "",
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    if (profile.family.supportsApiConnection) {
                                        Text(
                                            tr("API: منفذ ${profile.apiPort}", "API port: ${profile.apiPort}"),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (result != null && result.status != CpeFetchStatus.IDLE) {
                    Spacer(Modifier.height(10.dp))
                    Column(Modifier.fillMaxWidth()) {
                        when (result.status) {
                            CpeFetchStatus.RUNNING -> Text(tr("جارٍ الاتصال بالجهاز…", "Connecting to device…"))
                            CpeFetchStatus.SUCCESS -> {
                                Text(
                                    result.summary.ifBlank { tr("تم الجلب بنجاح", "Fetched successfully") },
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                result.rxDbm?.let {
                                    Text(tr("RX بصري: $it dBm", "Optical RX: $it dBm"), style = MaterialTheme.typography.bodySmall)
                                }
                                result.signalDbm?.let {
                                    Text(tr("الإشارة: $it dBm", "Signal: $it dBm"), style = MaterialTheme.typography.bodySmall)
                                }
                                result.fields.forEach { (k, v) ->
                                    Text("$k: $v", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            CpeFetchStatus.AUTH_FAILED -> Text(
                                tr(
                                    "فشل المصادقة: رفض الجهاز بيانات الدخول. هذا ليس فقدان حزم — تحقق من ملف الاعتماد ثم حاول يدوياً.",
                                    "Authentication failed: the device rejected the credentials. This is not packet loss — verify the profile, then retry manually."
                                ),
                                color = MaterialTheme.colorScheme.error
                            )
                            CpeFetchStatus.TIMED_OUT -> Text(
                                tr(
                                    "انتهت المهلة: لم يستجب الجهاز في الوقت المحدد. هذا ليس فقدان حزم مقاساً.",
                                    "Timed out: the device did not answer in time. This is not measured packet loss."
                                ),
                                color = MaterialTheme.colorScheme.error
                            )
                            CpeFetchStatus.UNREACHABLE -> Text(
                                tr(
                                    "غير قابل للوصول عبر المسار الحالي (${result.message}).",
                                    "Unreachable on the current route (${result.message})."
                                ),
                                color = MaterialTheme.colorScheme.error
                            )
                            else -> Text(
                                result.message.ifBlank { result.status.name },
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (!archer && family != null && profiles.isNotEmpty()) {
                TextButton(
                    onClick = { onFetch(selectedId, true) },
                    enabled = !running && selectedId.isNotBlank(),
                    modifier = Modifier.testTag("cpe_fetch_approve_btn")
                ) {
                    Text(
                        if (running) tr("جارٍ الجلب…", "Fetching…")
                        else tr("اتصال واحد بالهدف المعتمد", "One approved connection")
                    )
                }
            }
            if (profiles.isEmpty() && family != null && !archer && onOpenCpeCredentials != null) {
                TextButton(
                    onClick = onOpenCpeCredentials,
                    modifier = Modifier.testTag("cpe_fetch_open_creds_btn")
                ) { Text(tr("فتح بيانات الدخول", "Open credentials")) }
            }
        },
        dismissButton = {
            TextButton(
                onClick = { onClearResult(); onDismiss() },
                enabled = !running,
                modifier = Modifier.testTag("cpe_fetch_close_btn")
            ) { Text(tr("إغلاق", "Close")) }
        }
    )
}

