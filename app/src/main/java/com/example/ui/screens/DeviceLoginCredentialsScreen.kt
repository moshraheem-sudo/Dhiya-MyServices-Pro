package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Cable
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SettingsEthernet
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.core.utils.tr
import com.example.noc.model.CpeCredentialFamily
import com.example.noc.model.CpeCredentialProfile
import com.example.viewmodel.MainErpUiState
import com.example.ui.components.CompactButton
import com.example.ui.components.ErpCard
import com.example.ui.components.ErpTopBar
import com.example.viewmodel.MainErpViewModel

/**
 * Phase 7B.4 — Settings -> Data & Devices -> Device Login Credentials.
 * Matches the original functional structure: five families, ordered profiles
 * per family (add/edit/delete/reorder), password visibility toggles, one
 * secure Save action. Secrets are Keystore-encrypted in Room; the UI only
 * ever shows "saved" state for existing profiles (blank = keep stored secret).
 * No default/hardcoded passwords are shipped.
 */
private class CpeDraft(
    val id: String,
    username: String,
    secret: String,
    val hasStoredSecret: Boolean,
    apiEnabled: Boolean,
    apiPort: Int,
    apiUseTls: Boolean
) {
    var username by mutableStateOf(username)
    var secret by mutableStateOf(secret)
    var visible by mutableStateOf(false)
    var apiEnabled by mutableStateOf(apiEnabled)
    var apiPort by mutableStateOf(apiPort.toString())
    var apiUseTls by mutableStateOf(apiUseTls)
}

private fun familyIcon(family: CpeCredentialFamily): ImageVector = when (family) {
    CpeCredentialFamily.ONT_HUAWEI_ZTE -> Icons.Filled.Cable
    CpeCredentialFamily.UBIQUITI -> Icons.Filled.Wifi
    CpeCredentialFamily.TPLINK_LEGACY -> Icons.Filled.Router
    CpeCredentialFamily.TPLINK_ARCHER_TENDA -> Icons.Filled.Lan
    CpeCredentialFamily.MIKROTIK_CPE -> Icons.Filled.SettingsEthernet
}

@Composable
private fun familyHint(family: CpeCredentialFamily): Pair<String, String> = when (family) {
    CpeCredentialFamily.ONT_HUAWEI_ZTE -> tr(
        "لأونات الألياف Huawei و ZTE. اكتب يوزر وكلمة مرور أجهزتك؛ إن تركت القيم فارغة يُستعمل الافتراضي، وتُجرَّب الاعتمادات بالترتيب عند الاختيار اليدوي.",
        "For Huawei/ZTE fiber ONTs. Enter your devices' username & password; empty uses the device default. Profiles are tried only when you explicitly select one."
    ) to ""
    CpeCredentialFamily.UBIQUITI -> tr(
        "لأجهزة Ubiquiti (UBNT). اكتب يوزر وكلمة مرور أجهزتك؛ إن تركت القيم فارغة يُستعمل الافتراضي.",
        "For Ubiquiti (UBNT) devices. Enter your devices' username & password; empty uses the device default."
    ) to ""
    CpeCredentialFamily.TPLINK_LEGACY -> tr(
        "لأجهزة TP-Link (CPE) وراوتراته القديمة. اكتب يوزر وكلمة مرور أجهزتك. ملاحظة: بعض الأجهزة تقفل صفحتها بعد محاولات خاطئة متكررة — لا تجرّب إلا باختيارك اليدوي.",
        "For legacy TP-Link (CPE) routers. Enter your devices' username & password. Note: some devices lock their page after repeated wrong attempts — connect only by your manual selection."
    ) to ""
    CpeCredentialFamily.TPLINK_ARCHER_TENDA -> tr(
        "للراوترات التي تدخل بكلمة مرور فقط بلا يوزر: TP-Link الحديثة (Archer وأخواتها) و Tenda. اكتب كلمة مرور صفحة الراوتر نفسه (لا كلمة مرور الواي فاي).",
        "For password-only routers (no username): modern TP-Link (Archer family) and Tenda. Enter the router page password itself (not the Wi-Fi password)."
    ) to ""
    CpeCredentialFamily.MIKROTIK_CPE -> tr(
        "لنانوات وراوترات MikroTik المنزلية (SXT · LHG · LDF · hAP…). اكتب يوزر وكلمة مرور أجهزتك، وفعّل اتصال API إن أردت — يُقرأ بخدمة الـAPI فقط، ولا نجرّب شيئاً من عندنا.",
        "For MikroTik nanos & home routers (SXT · LHG · LDF · hAP…). Enter your devices' username & password and optionally enable the API connection — read via the API service only; nothing is guessed."
    ) to ""
}

@Composable
fun DeviceLoginCredentialsScreen(
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    onBack: () -> Unit
) {
    val companyId = state.activeCompany?.id ?: state.noc.cpeCredentialProfiles.firstOrNull()?.companyId ?: ""
    val profilesByFamily = state.noc.cpeCredentialProfiles
        .filter { it.companyId == companyId }
        .groupBy { it.family }

    val draftsByFamily = remember(state.noc.cpeCredentialProfiles) {
        CpeCredentialFamily.entries.associateWith { fam ->
            val list = profilesByFamily[fam].orEmpty().sortedBy { it.sortOrder }
                .map { p: CpeCredentialProfile ->
                    CpeDraft(p.id, p.username, "", p.hasStoredSecret, p.apiEnabled, p.apiPort, p.apiUseTls)
                }
            mutableStateOf(list.ifEmpty { listOf(CpeDraft("", "", "", false, true, 8728, false)) })
        }
    }

    Scaffold(
        topBar = {
            ErpTopBar(
                title = tr("بيانات دخول الأجهزة CPE / ONT", "CPE / ONT Device Login Credentials"),
                onBack = onBack
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize().padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(12.dp)
                .testTag("cpe_credentials_screen"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ErpCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    tr(
                        "هذه بيانات الدخول تُستعمل عند جلب معلومات الأجهزة من كل المشتركين عند اختيارك اليدوي لملف اعتماد وهدف محدد. تُحفظ كلمات المرور مشفّرة ولا تُعرض أبداً. لا توجد قيم افتراضية مخزّنة في التطبيق.",
                        "These credentials are used only when you explicitly select a profile and target for fetching subscriber-device info. Passwords are stored encrypted and never displayed. The app ships no stored default values."
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            CpeCredentialFamily.entries.forEach { family ->
                val draftsState = draftsByFamily.getValue(family)
                val drafts = draftsState.value
                ErpCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(familyIcon(family), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.size(6.dp))
                        Text(
                            tr(family.labelAr, family.labelEn),
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        familyHint(family).first,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))

                    drafts.forEachIndexed { index, draft ->
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (drafts.size > 1 || draft.id.isNotBlank()) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        tr("اعتماد ${index + 1}", "Profile ${index + 1}"),
                                        style = MaterialTheme.typography.labelMedium,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = {
                                            if (index > 0) {
                                                val next = drafts.toMutableList().also { val t = it[index - 1]; it[index - 1] = it[index]; it[index] = t }
                                                draftsState.value = next
                                                viewModel.nocReorderCpeCredentialProfiles(family, next.mapNotNull { it.id.takeIf { id -> id.isNotBlank() } })
                                            }
                                        },
                                        modifier = Modifier.size(32.dp).testTag("cpe_move_up_${family.name}_$index")
                                    ) { Icon(Icons.Filled.ArrowUpward, contentDescription = tr("قدّم", "Move up"), modifier = Modifier.size(18.dp)) }
                                    IconButton(
                                        onClick = {
                                            if (index < drafts.lastIndex) {
                                                val next = drafts.toMutableList().also { val t = it[index + 1]; it[index + 1] = it[index]; it[index] = t }
                                                draftsState.value = next
                                                viewModel.nocReorderCpeCredentialProfiles(family, next.mapNotNull { it.id.takeIf { id -> id.isNotBlank() } })
                                            }
                                        },
                                        modifier = Modifier.size(32.dp).testTag("cpe_move_down_${family.name}_$index")
                                    ) { Icon(Icons.Filled.ArrowDownward, contentDescription = tr("أخّر", "Move down"), modifier = Modifier.size(18.dp)) }
                                    IconButton(
                                        onClick = {
                                            if (draft.id.isNotBlank()) viewModel.nocDeleteCpeCredentialProfile(draft.id)
                                            val next = drafts.toMutableList().also { it.removeAt(index) }
                                            draftsState.value = next.ifEmpty {
                                                listOf(CpeDraft("", "", "", false, true, 8728, false))
                                            }
                                        },
                                        modifier = Modifier.size(32.dp).testTag("cpe_delete_${family.name}_$index")
                                    ) {
                                        Icon(Icons.Filled.Delete, contentDescription = tr("حذف", "Delete"), tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                            if (!family.isPasswordOnly) {
                                OutlinedTextField(
                                    value = draft.username,
                                    onValueChange = { draft.username = it },
                                    label = { Text(tr("اسم المستخدم", "Username")) },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true
                                )
                            }
                            OutlinedTextField(
                                value = draft.secret,
                                onValueChange = { draft.secret = it },
                                label = {
                                    Text(
                                        if (draft.hasStoredSecret && draft.secret.isEmpty())
                                            tr("كلمة المرور (محفوظة — اتركها فارغة للإبقاء)", "Password (saved — leave empty to keep)")
                                        else tr("كلمة المرور", "Password")
                                    )
                                },
                                visualTransformation = if (draft.visible) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    IconButton(onClick = { draft.visible = !draft.visible }) {
                                        Icon(
                                            if (draft.visible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                            contentDescription = tr("إظهار/إخفاء", "Show/Hide")
                                        )
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )
                            if (family.supportsApiConnection) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(tr("اتصال API مفعّل", "API connection enabled"), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                                    Switch(checked = draft.apiEnabled, onCheckedChange = { draft.apiEnabled = it })
                                }
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(
                                        value = draft.apiPort,
                                        onValueChange = { draft.apiPort = it.filter { c -> c.isDigit() }.take(5) },
                                        label = { Text(tr("منفذ API", "API Port")) },
                                        modifier = Modifier.weight(1f),
                                        singleLine = true
                                    )
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(tr("TLS", "TLS"), style = MaterialTheme.typography.bodySmall)
                                        Switch(checked = draft.apiUseTls, onCheckedChange = { draft.apiUseTls = it })
                                    }
                                }
                            }
                            Spacer(Modifier.height(2.dp))
                        }
                    }

                    TextButton(
                        onClick = {
                            draftsState.value = drafts + CpeDraft("", "", "", false, true, 8728, false)
                        },
                        modifier = Modifier.testTag("cpe_add_${family.name}")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(4.dp))
                        Text(tr("إضافة اعتماد آخر", "Add another profile"))
                    }
                }
            }

            CompactButton(
                text = tr("حفظ بيانات الدخول", "Save Credentials"),
                icon = Icons.Filled.Save,
                onClick = {
                    CpeCredentialFamily.entries.forEach { family ->
                        draftsByFamily.getValue(family).value.forEachIndexed { index, draft ->
                            val needsUser = family.needsUsername && draft.username.isNotBlank()
                            val hasSecret = draft.hasStoredSecret || draft.secret.isNotBlank()
                            val hasAny = needsUser || draft.secret.isNotBlank() || (family.isPasswordOnly && hasSecret) || draft.id.isNotBlank()
                            if (hasAny && (needsUser || family.isPasswordOnly || draft.id.isNotBlank())) {
                                viewModel.nocSaveCpeCredentialProfile(
                                    id = draft.id,
                                    family = family,
                                    username = draft.username,
                                    secret = draft.secret,
                                    apiEnabled = draft.apiEnabled,
                                    apiPort = draft.apiPort.toIntOrNull() ?: 8728,
                                    apiUseTls = draft.apiUseTls
                                )
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().testTag("cpe_save_btn")
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}
