package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SupportAgent
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.preferences.AppFontFamily
import androidx.compose.material.icons.filled.Lan
import com.example.core.preferences.AppLanguage
import com.example.core.preferences.DesignStyle
import com.example.core.preferences.DisplayScale
import com.example.core.preferences.PaperSize
import com.example.core.preferences.PrinterType
import com.example.core.preferences.ThemeMode
import com.example.core.utils.ExportPrintHelper
import com.example.core.utils.formatDateTime
import com.example.core.utils.tr
import com.example.data.model.ProviderType
import com.example.integrations.ProviderAdapterRegistry
import com.example.ui.components.CompactButton
import com.example.ui.components.CompactButtonPadding
import com.example.ui.components.CompactOutlinedButton
import com.example.ui.components.ErpCard
import com.example.ui.components.ErpTopBar
import com.example.ui.components.HelpAndSupportDialog
import com.example.ui.components.NumberTextField
import com.example.ui.components.PrivacyPolicyDialog
import com.example.ui.components.SearchInputField
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.theme.CoralDanger
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSecondary
import com.example.ui.theme.VioletTertiary
import com.example.viewmodel.MainErpUiState
import com.example.viewmodel.MainErpViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import java.io.File

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    onOpenFeatureStories: () -> Unit = {},
    onExitGuestMode: () -> Unit = {},
    onOpenCpeCredentials: () -> Unit = {},
    onOpenRemoteMappings: () -> Unit = {},
    onOpenPortalMessaging: () -> Unit = {},
    onOpenNotifications: () -> Unit = {},
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val prefs = state.prefs

    var printerType by remember(prefs) { mutableStateOf(prefs.printerType) }
    var paperSize by remember(prefs) { mutableStateOf(prefs.paperSize) }
    var printerName by remember(prefs) { mutableStateOf(prefs.defaultPrinterName) }
    var directPrint by remember(prefs) { mutableStateOf(prefs.directPrint) }
    var preventDupPrint by remember(prefs) { mutableStateOf(prefs.preventDuplicatePrint) }

    var sigDbm by remember(prefs) { mutableStateOf(prefs.signalAlertThresholdDbm.toString()) }
    var ccqPct by remember(prefs) { mutableStateOf(prefs.ccqAlertThresholdPct.toString()) }
    var optDbm by remember(prefs) { mutableStateOf(prefs.opticalRxAlertDbm.toString()) }
    var tempC by remember(prefs) { mutableStateOf(prefs.tempAlertThresholdC.toString()) }

    val comp = state.activeCompany
    var selectedProvider by remember(comp) {
        mutableStateOf(enumValues<ProviderType>().firstOrNull { it.name == comp?.providerType } ?: ProviderType.LOCAL)
    }
    var endpoint by remember(comp) { mutableStateOf(comp?.providerEndpoint.orEmpty()) }
    var providerUser by remember(comp) { mutableStateOf(comp?.providerUsername.orEmpty()) }
    var providerTestMsg by remember { mutableStateOf<String?>(null) }
    // Phase 7C.1 relay lab settings. Token input is write-only: the stored
    // token is Keystore ciphertext and is never shown back.
    var relayEnabled by remember(prefs.relayEnabled) { mutableStateOf(prefs.relayEnabled) }
    var relayBaseUrl by remember(prefs.relayBaseUrl) { mutableStateOf(prefs.relayBaseUrl) }
    var relayWsUrl by remember(prefs.relayWsUrl) { mutableStateOf(prefs.relayWsUrl) }
    var relayTokenInput by remember { mutableStateOf("") }
    var settingsSearch by remember { mutableStateOf("") }
    val q = settingsSearch.trim().lowercase()
    fun matches(vararg keys: String) = q.isEmpty() || keys.any { it.lowercase().contains(q) }

    var showActorDialog by remember { mutableStateOf(false) }
    var showPrintTemplateDialog by remember { mutableStateOf(false) }
    var showPermissionsDialog by remember { mutableStateOf(false) }
    var showSupportDialog by remember { mutableStateOf(false) }
    var showPrivacyDialog by remember { mutableStateOf(false) }

    val displayName = prefs.customActorName.ifBlank {
        state.userAccount?.displayName?.ifBlank { null } ?: tr("المدير العام", "Admin")
    }

    Scaffold(
        topBar = {
            ErpTopBar(title = tr("الإعدادات", "Settings"), onBack = onBack)
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).testTag("settings_screen"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Profile Header Card
            item {
                ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = CyanPrimary) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(CircleShape)
                                .background(CyanPrimary.copy(alpha = 0.2f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = displayName.take(1).uppercase(),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = CyanPrimary
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(
                                text = comp?.name ?: tr("حساب مطور محلي", "Local Developer Workspace"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        StatusPill(text = state.rolePermissions.activeRole, color = VioletTertiary)
                    }
                }
            }

            item {
                SearchInputField(
                    query = settingsSearch,
                    onQueryChange = { settingsSearch = it },
                    placeholder = tr("البحث داخل الإعدادات (قصص، طباعة، إكسل، مظهر...)", "Search settings..."),
                    testTag = "settings_search_input"
                )
            }

            // 1. My Account Section (حسابي)
            if (matches("حسابي", "قصص", "اسم", "نطاق", "أرباح", "بصمة", "قفل", "account", "story", "actor", "privacy", "biometric")) {
                item { SectionHeader(title = tr("حسابي", "My Account")) }
                item {
                    ErpCard(modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(tr("قصص الميزات", "Feature Stories"), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(tr("بطاقة استكشاف المزايا", "Show discovery highlights"), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            CompactOutlinedButton(text = tr("عرض", "View"), onClick = onOpenFeatureStories)
                            Spacer(modifier = Modifier.width(6.dp))
                            Switch(checked = prefs.featureStoriesVisible, onCheckedChange = { viewModel.updateFeatureStoriesVisible(it) })
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Badge, contentDescription = null, tint = EmeraldSecondary, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(tr("اسم المدير في السجلات", "Actor Name in Logs"), fontWeight = FontWeight.SemiBold)
                                Text(displayName, style = MaterialTheme.typography.bodySmall, color = CyanPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            CompactOutlinedButton(text = tr("تعديل", "Edit"), onClick = { showActorDialog = true })
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.PrivacyTip, contentDescription = null, tint = VioletTertiary, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(tr("نطاق العرض (إخفاء الأرباح)", "Hide Profits Scope"), fontWeight = FontWeight.SemiBold)
                                Text(tr("إخفاء صافي الأرباح وأرصدة الصندوق", "Mask profit & cashbox totals"), style = MaterialTheme.typography.bodySmall)
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Switch(checked = prefs.privacyHideProfits, onCheckedChange = { viewModel.updatePrivacyHideProfits(it) })
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Security, contentDescription = null, tint = EmeraldSecondary, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(tr("قفل التطبيق بالبصمة", "Biometric / Device Lock"), fontWeight = FontWeight.SemiBold)
                                Text(tr("تأمين فتح المنظومة عند الإطلاق", "Require credential on launch"), style = MaterialTheme.typography.bodySmall)
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Switch(checked = prefs.biometricLockEnabled, onCheckedChange = { viewModel.updateBiometricLock(it) })
                        }
                    }
                }
            }

            // 1b. Communications & Notifications (Phase 7B.4 audit: rows existed in original settings)
            if (matches("تواصل", "واتساب", "تلغرام", "قوالب", "جدولة", "إشعارات", "whatsapp", "telegram", "templates", "notifications", "schedule")) {
                item { SectionHeader(title = tr("التواصل والإشعارات", "Communications & Notifications")) }
                item {
                    ErpCard(modifier = Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Chat, contentDescription = null, tint = EmeraldSecondary, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(tr("واتساب وتلغرام", "WhatsApp & Telegram"), fontWeight = FontWeight.SemiBold)
                                Text(tr("القوالب • الجدولة", "Templates • Scheduling"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            CompactOutlinedButton(text = tr("فتح", "Open"), onClick = onOpenPortalMessaging, modifier = Modifier.testTag("open_portal_messaging_btn"))
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Notifications, contentDescription = null, tint = EmeraldSecondary, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(tr("إشعاراتي", "My Notifications"), fontWeight = FontWeight.SemiBold)
                                Text(tr("المال • الأجهزة", "Finance • Devices"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            CompactOutlinedButton(text = tr("فتح", "Open"), onClick = onOpenNotifications, modifier = Modifier.testTag("open_notifications_btn"))
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            tr("القوالب والإرسال المحلي موجودان في شاشة الرسائل؛ الإرسال الخارجي الفعلي يتطلب بوابة المزوّد ولا يُخترع هنا.", "Local templates & messaging live in the Messaging screen; actual external sending requires a provider gateway and is not invented here."),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // 2. Data & Devices Section (البيانات والأجهزة)
            if (matches("بيانات", "إكسل", "اكسل", "csv", "drive", "cpe", "tp-link", "ubiquiti", "onu", "نسخ", "عتبات", "مزود", "backup", "data", "device")) {
                item { SectionHeader(title = tr("البيانات والأجهزة", "Data & Devices")) }
                item {
                    ErpCard(modifier = Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.TableChart, contentDescription = null, tint = EmeraldSecondary, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(tr("نسخة إكسل CSV (Google Drive)", "Excel CSV Backup"), fontWeight = FontWeight.Bold)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CompactOutlinedButton(
                                text = tr("المشتركون CSV", "Subscribers CSV"),
                                enabled = state.rolePermissions.canManageBackups,
                                onClick = {
                                    ExportPrintHelper.exportCsvAndShare(
                                        context,
                                        "subscribers_backup",
                                        listOf("Name", "Username", "Phone", "Package", "Status", "RemainingDays", "Debt"),
                                        state.subscribers.map { s ->
                                            listOf(s.fullName, s.username, s.phone, s.packageName, s.status, s.remainingDays.toString(), s.debtAmount.toString())
                                        }
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            )

                            CompactOutlinedButton(
                                text = tr("الحركات CSV", "Ledger CSV"),
                                enabled = state.rolePermissions.canManageBackups && state.rolePermissions.canViewFinancials,
                                onClick = {
                                    ExportPrintHelper.exportCsvAndShare(
                                        context,
                                        "transactions_backup",
                                        listOf("Title", "Type", "Amount", "Actor", "Date"),
                                        state.transactions.map { tx ->
                                            listOf(tx.title, tx.type, tx.amount.toString(), tx.actorName, formatDateTime(tx.occurredAtMillis))
                                        }
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Router, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(tr("بيانات دخول ONU / Ubiquiti / TP-Link", "ONU / Ubiquiti / TP-Link Login Credentials"), fontWeight = FontWeight.SemiBold)
                                Text(
                                    tr("ملفات اعتماد مرتبة مشفّرة لكل عائلة جهاز — لا تُعرض كلمات المرور", "Ordered encrypted credential profiles per device family — passwords never shown"),
                                    style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            CompactOutlinedButton(
                                text = tr("فتح", "Open"),
                                enabled = state.rolePermissions.canManageNocTopology || state.rolePermissions.canManageCompanySettings,
                                onClick = onOpenCpeCredentials,
                                modifier = Modifier.testTag("open_cpe_credentials_btn")
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Lan, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(tr("ربط الأجهزة البعيدة (عبر البوابة)", "Remote Device Mappings (via Gateway)"), fontWeight = FontWeight.SemiBold)
                                Text(
                                    tr(
                                        "${state.remoteDeviceMappings.size} ربط صريح · فارغ افتراضياً ولا يُشتق تلقائياً",
                                        "${state.remoteDeviceMappings.size} explicit mappings · empty by default, never auto-derived"
                                    ),
                                    style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            CompactOutlinedButton(
                                text = tr("فتح", "Open"),
                                enabled = state.rolePermissions.canManageNocTopology,
                                onClick = onOpenRemoteMappings,
                                modifier = Modifier.testTag("open_remote_mappings_btn")
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        CompactButton(
                            text = tr("تصدير نسخة احتياطية JSON", "Export JSON Backup"),
                            icon = Icons.Filled.Backup,
                            enabled = state.rolePermissions.canManageBackups,
                            onClick = {
                                val json = viewModel.buildJsonBackup()
                                val dir = File(context.cacheDir, "exports").apply { mkdirs() }
                                val file = File(dir, "myservices_pro_backup.json").apply { writeText(json) }
                                ExportPrintHelper.shareFile(context, file, "application/json", "تصدير نسخة احتياطية JSON")
                            },
                            modifier = Modifier.fillMaxWidth().testTag("export_json_backup_btn")
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            tr("النسخة الاحتياطية للشركة النشطة فقط ولا تتضمن أي كلمات مرور أو رموز أمان.", "Backups are scoped to the active company and exclude passwords, tokens, and Keystore material."),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                item {
                    ErpCard(modifier = Modifier.fillMaxWidth()) {
                        Text(tr("عتبات تنبيهات الشبكة", "Network Alert Thresholds"), fontWeight = FontWeight.Bold)
                        Spacer(modifier = Modifier.height(6.dp))
                        NumberTextField(value = sigDbm, onValueChange = { sigDbm = it }, label = "Signal Threshold (dBm)", allowDecimal = false)
                        Spacer(modifier = Modifier.height(4.dp))
                        NumberTextField(value = ccqPct, onValueChange = { ccqPct = it }, label = "CCQ Threshold (%)", allowDecimal = false)
                        Spacer(modifier = Modifier.height(4.dp))
                        NumberTextField(value = optDbm, onValueChange = { optDbm = it }, label = "Optical RX Threshold (dBm)")
                        Spacer(modifier = Modifier.height(4.dp))
                        NumberTextField(value = tempC, onValueChange = { tempC = it }, label = "Temperature Threshold (°C)")
                        Spacer(modifier = Modifier.height(8.dp))
                        CompactButton(
                            text = tr("حفظ العتبات", "Save Thresholds"),
                            enabled = state.rolePermissions.canManageNocTopology || state.rolePermissions.canManageCompanySettings,
                            onClick = {
                                viewModel.updateThresholds(
                                    sigDbm.toIntOrNull() ?: -75,
                                    ccqPct.toIntOrNull() ?: 75,
                                    optDbm.toDoubleOrNull() ?: -26.0,
                                    tempC.toDoubleOrNull() ?: 65.0
                                )
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                item {
                    val adapter = remember(selectedProvider) { ProviderAdapterRegistry.get(selectedProvider) }
                    val caps = remember(adapter) { adapter.capabilities() }
                    ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = EmeraldSecondary) {
                        Text(tr("تكامل مزودي الإنترنت (Unified Adapter)", "ISP Provider Integrations"), fontWeight = FontWeight.Bold)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(ProviderType.entries) { p ->
                                FilterChip(
                                    selected = selectedProvider == p,
                                    onClick = { selectedProvider = p },
                                    label = { Text(p.labelAr, maxLines = 1, softWrap = false) }
                                )
                            }
                        }
                        Text(tr(caps.integrationModeNoteAr, caps.integrationModeNoteEn), style = MaterialTheme.typography.bodySmall, color = CyanPrimary)
                        Spacer(modifier = Modifier.height(6.dp))
                        if (selectedProvider != ProviderType.LOCAL) {
                            OutlinedTextField(value = endpoint, onValueChange = { endpoint = it }, label = { Text(tr("عنوان الخادم / Endpoint", "Server Endpoint")) }, modifier = Modifier.fillMaxWidth())
                            Spacer(modifier = Modifier.height(4.dp))
                            OutlinedTextField(value = providerUser, onValueChange = { providerUser = it }, label = { Text(tr("اسم مستخدم الوكيل", "Provider Username")) }, modifier = Modifier.fillMaxWidth())
                        }
                        if (!providerTestMsg.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            StatusPill(text = providerTestMsg.orEmpty(), color = EmeraldSecondary)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        CompactButton(
                            text = tr("حفظ واختبار الربط", "Save & Verify Provider"),
                            enabled = state.rolePermissions.canManageCompanySettings,
                            onClick = {
                                val res = adapter.verifyConnection(endpoint, providerUser)
                                providerTestMsg = res.getOrElse { it.localizedMessage ?: "فشل التحقق" }
                                if (comp != null && res.isSuccess) {
                                    viewModel.saveCompany(
                                        comp.copy(
                                            providerType = selectedProvider.name,
                                            providerEndpoint = endpoint.ifBlank { null },
                                            providerUsername = providerUser.ifBlank { null }
                                        )
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            // 3. Printing Section (الطباعة وقوالب الطباعة)
            if (matches("طابعة", "طباعة", "قالب", "قوالب", "فاتورة", "وصل", "print", "template", "paper", "pos")) {
                item { SectionHeader(title = tr("الطباعة", "Printing")) }
                item {
                    ErpCard(modifier = Modifier.fillMaxWidth()) {
                        Text(tr("طابعة الوصولات", "Receipt Printer"), fontWeight = FontWeight.Bold)
                        Spacer(modifier = Modifier.height(6.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(PrinterType.entries) { pt ->
                                FilterChip(
                                    selected = printerType == pt,
                                    onClick = { printerType = pt },
                                    label = { Text(tr(pt.labelAr, pt.labelEn), maxLines = 1, softWrap = false) }
                                )
                            }
                        }
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            PaperSize.entries.forEach { ps ->
                                FilterChip(
                                    selected = paperSize == ps,
                                    onClick = { paperSize = ps },
                                    label = { Text(tr(ps.labelAr, ps.labelEn), maxLines = 1, softWrap = false) }
                                )
                            }
                        }
                        OutlinedTextField(value = printerName, onValueChange = { printerName = it }, label = { Text(tr("اسم الطابعة الافتراضية", "Default Printer")) }, modifier = Modifier.fillMaxWidth())
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(tr("طباعة مباشرة ومنع التكرار", "Direct & Prevent Duplicate"), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            Spacer(modifier = Modifier.width(8.dp))
                            Switch(checked = directPrint && preventDupPrint, onCheckedChange = { directPrint = it; preventDupPrint = it })
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CompactButton(
                                text = tr("حفظ الطابعة", "Save"),
                                onClick = { viewModel.updatePrinterSettings(printerType, paperSize, printerName, directPrint, preventDupPrint) },
                                modifier = Modifier.weight(1f)
                            )
                            CompactOutlinedButton(
                                text = tr("اختبار", "Test"),
                                icon = Icons.Filled.Print,
                                onClick = {
                                    val header = prefs.printHeaderTitle.ifBlank { comp?.name ?: "MyServices Pro" }
                                    val pdf = ExportPrintHelper.generateDocumentPdf(
                                        context, "printer_test", header,
                                        printerName, listOf("Paper Size" to paperSize.labelEn, "Type" to printerType.labelEn), prefs.printFooterMessage, paperSize
                                    )
                                    ExportPrintHelper.printPdfFile(context, "اختبار الطباعة", pdf)
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Description, contentDescription = null, tint = EmeraldSecondary, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(tr("قوالب الطباعة", "Print Templates"), fontWeight = FontWeight.SemiBold)
                                Text(
                                    prefs.printHeaderTitle.ifBlank { tr("الترويسة الافتراضية للشركة", "Default Company Header") },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            CompactOutlinedButton(
                                text = tr("تخصيص", "Customize"),
                                onClick = { showPrintTemplateDialog = true },
                                modifier = Modifier.testTag("edit_print_template_btn")
                            )
                        }
                    }
                }
            }

            // 4. Appearance & Language Section (المظهر واللغة)
            if (matches("مظهر", "لون", "خط", "لغة", "حجم", "نمط", "theme", "font", "language", "scale", "style")) {
                item { SectionHeader(title = tr("المظهر واللغة", "Appearance & Language")) }
                item {
                    ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = CyanPrimary) {
                        Text(tr("المظهر:", "Theme Mode:"), style = MaterialTheme.typography.labelMedium)
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            ThemeMode.entries.forEach { m ->
                                FilterChip(
                                    selected = prefs.themeMode == m,
                                    onClick = { viewModel.updateThemeMode(m) },
                                    label = { Text(tr(m.labelAr, m.labelEn), maxLines = 1, softWrap = false) }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(tr("نمط التصميم:", "Design Style:"), style = MaterialTheme.typography.labelMedium)
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            DesignStyle.entries.forEach { s ->
                                FilterChip(
                                    selected = prefs.designStyle == s,
                                    onClick = { viewModel.updateDesignStyle(s) },
                                    label = { Text(tr(s.labelAr, s.labelEn), maxLines = 1, softWrap = false) }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(tr("حجم العرض:", "Display Scale:"), style = MaterialTheme.typography.labelMedium)
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            DisplayScale.entries.forEach { sc ->
                                FilterChip(
                                    selected = prefs.displayScale == sc,
                                    onClick = { viewModel.updateDisplayScale(sc) },
                                    label = { Text(tr(sc.labelAr, sc.labelEn), maxLines = 1, softWrap = false) }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(tr("اللغة واتجاه الواجهة:", "Language & RTL/LTR:"), style = MaterialTheme.typography.labelMedium)
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            AppLanguage.entries.forEach { l ->
                                FilterChip(
                                    selected = prefs.language == l,
                                    onClick = { viewModel.updateLanguage(l) },
                                    label = { Text(l.labelAr, maxLines = 1, softWrap = false) }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(tr("الخطّ:", "Font Family:"), style = MaterialTheme.typography.labelMedium)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(AppFontFamily.entries) { f ->
                                FilterChip(
                                    selected = prefs.fontFamily == f,
                                    onClick = { viewModel.updateFontFamily(f) },
                                    label = { Text(f.labelEn, maxLines = 1, softWrap = false) }
                                )
                            }
                        }
                    }
                }
            }

            // 5. Application Section (التطبيق + مسح الحسابات + تسجيل الخروج)
            if (matches("تطبيق", "صلاحيات", "إصدار", "مساعدة", "دعم", "خصوصية", "حسابات", "خروج", "app", "permission", "version", "support", "privacy", "logout")) {
                item { SectionHeader(title = tr("التطبيق", "Application")) }
                item {
                    ErpCard(modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Security, contentDescription = null, tint = EmeraldSecondary, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(tr("صلاحيات التطبيق", "App Permissions"), modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                            Spacer(modifier = Modifier.width(8.dp))
                            CompactOutlinedButton(text = tr("عرض", "View"), onClick = { showPermissionsDialog = true })
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Info, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(tr("الإصدار", "Version"), modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                            Spacer(modifier = Modifier.width(8.dp))
                            StatusPill(text = "v${com.example.BuildConfig.VERSION_NAME}", color = CyanPrimary)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.SupportAgent, contentDescription = null, tint = EmeraldSecondary, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(tr("المساعدة والدعم", "Help & Support"), modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                            Spacer(modifier = Modifier.width(8.dp))
                            CompactOutlinedButton(text = tr("تواصل", "Contact"), onClick = { showSupportDialog = true })
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.PrivacyTip, contentDescription = null, tint = VioletTertiary, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(tr("سياسة الخصوصيّة", "Privacy Policy"), modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                            Spacer(modifier = Modifier.width(8.dp))
                            CompactOutlinedButton(text = tr("قراءة", "Read"), onClick = { showPrivacyDialog = true })
                        }
                    }
                }

                // Phase 7C.1: operator relay (lab). Disabled by default; NOTHING
                // egresses until the owner enables it with their own broker URL+token.
                if (matches("مرحّل", "بوابة", "relay", "gateway", "broker", "websocket")) {
                    item { SectionHeader(title = tr("المرحّل عن بُعد (مختبر)", "Remote Relay (Lab)")) }
                    item {
                        ErpCard(modifier = Modifier.fillMaxWidth()) {
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Router, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(20.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    tr("حالة الاتصال", "Connection status"),
                                    modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold
                                )
                                val relayState = state.relayConnState
                                StatusPill(
                                    text = if (prefs.language == AppLanguage.AR) relayState.labelAr else relayState.labelEn,
                                    color = when (relayState) {
                                        com.example.noc.transport.RelayConnState.CONNECTED -> EmeraldSecondary
                                        com.example.noc.transport.RelayConnState.STALE -> androidx.compose.ui.graphics.Color(0xFFFFC107)
                                        com.example.noc.transport.RelayConnState.UNAUTHORIZED,
                                        com.example.noc.transport.RelayConnState.DISCONNECTED -> CoralDanger
                                        else -> CyanPrimary
                                    },
                                    modifier = Modifier.testTag("remote_relay_state")
                                )
                            }
                            if (state.relayLastHeartbeatMs > 0L) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    tr("آخر نبضة ناجحة", "Last successful heartbeat") + ": " + formatDateTime(state.relayLastHeartbeatMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.testTag("remote_relay_last_heartbeat")
                                )
                            }
                            if (state.relayTokenExpiresAtMs > 0L) {
                                Text(
                                    tr("انتهاء الرمز", "Token expires") + ": " + formatDateTime(state.relayTokenExpiresAtMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.testTag("remote_relay_expires")
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                tr(
                                    "لا يُفعَّل الإنتاج إلا ببوابة المشغّل الخاصة بك. عند التعطيل يبقى الوصول المباشر فقط (LAN) كما كان.",
                                    "Production stays off until you enable YOUR operator gateway. When disabled, direct LAN access only — unchanged."
                                ),
                                style = MaterialTheme.typography.labelSmall
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(tr("تفعيل المرحّل", "Enable relay"), modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                                Switch(
                                    checked = relayEnabled,
                                    onCheckedChange = { relayEnabled = it },
                                    modifier = Modifier.testTag("remote_relay_enable")
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedTextField(
                                value = relayBaseUrl,
                                onValueChange = { relayBaseUrl = it },
                                label = { Text(tr("عنوان البوابة Broker URL", "Broker URL")) },
                                placeholder = { Text("http://127.0.0.1:8765") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("remote_relay_url")
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedTextField(
                                value = relayWsUrl,
                                onValueChange = { relayWsUrl = it },
                                label = { Text(tr("عنوان WebSocket (اختياري)", "WebSocket URL (optional)")) },
                                placeholder = { Text("ws://127.0.0.1:8766/ws") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("remote_relay_ws_url")
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedTextField(
                                value = relayTokenInput,
                                onValueChange = { relayTokenInput = it },
                                label = {
                                    Text(
                                        if (prefs.relayTokenCipher.isNotBlank())
                                            tr("رمز البوابة (محفوظ — اتركه فارغاً للإبقاء)", "Gateway token (saved — leave empty to keep)")
                                        else tr("رمز البوابة", "Gateway token")
                                    )
                                },
                                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("remote_relay_token")
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CompactButton(
                                    text = tr("حفظ", "Save"),
                                    icon = Icons.Filled.Save,
                                    onClick = {
                                        viewModel.updateRelaySettings(relayEnabled, relayBaseUrl, relayWsUrl)
                                        if (relayTokenInput.isNotBlank()) {
                                            viewModel.updateRelayToken(relayTokenInput)
                                            relayTokenInput = ""
                                        }
                                    },
                                    modifier = Modifier.weight(1f).testTag("remote_relay_save")
                                )
                                CompactOutlinedButton(
                                    text = tr("اختبار الاتصال", "Test connection"),
                                    onClick = {
                                        viewModel.updateRelaySettings(relayEnabled, relayBaseUrl, relayWsUrl)
                                        if (relayTokenInput.isNotBlank()) {
                                            viewModel.updateRelayToken(relayTokenInput)
                                            relayTokenInput = ""
                                        }
                                        viewModel.testRelayConnection()
                                    },
                                    modifier = Modifier.weight(1f).testTag("remote_relay_test")
                                )
                            }
                            if (prefs.relayTokenCipher.isNotBlank()) {
                                Spacer(modifier = Modifier.height(6.dp))
                                CompactOutlinedButton(
                                    text = tr("مسح رمز البوابة المحفوظ", "Clear saved gateway token"),
                                    onClick = { viewModel.updateRelayToken("") },
                                    modifier = Modifier.fillMaxWidth().testTag("remote_relay_clear_token")
                                )
                            }
                        }
                    }
                }

                item {
                    OutlinedButton(
                        onClick = {
                            viewModel.clearSavedAccountOverrides()
                            viewModel.resetUiDefaults()
                        },
                        contentPadding = CompactButtonPadding,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 44.dp).testTag("clear_saved_accounts_btn")
                    ) {
                        Icon(Icons.Filled.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(tr("مسح الحسابات المحفوظة", "Clear Saved Accounts"), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    }
                }

                item {
                    Button(
                        onClick = {
                            Firebase.auth.signOut()
                            onExitGuestMode()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = CoralDanger),
                        contentPadding = CompactButtonPadding,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 44.dp).testTag("settings_logout_btn")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(tr("تسجيل الخروج", "Sign Out"), fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }

    if (showActorDialog) {
        ActorNameDialog(
            currentName = prefs.customActorName,
            onSave = { viewModel.updateCustomActorName(it) },
            onDismiss = { showActorDialog = false }
        )
    }

    if (showPrintTemplateDialog) {
        PrintTemplateEditorDialog(
            headerTitle = prefs.printHeaderTitle,
            footerMessage = prefs.printFooterMessage,
            showDebt = prefs.printShowDebtOnReceipt,
            showUsername = prefs.printShowUsernameOnReceipt,
            onSave = { h, f, d, u -> viewModel.updatePrintTemplate(h, f, d, u) },
            onDismiss = { showPrintTemplateDialog = false }
        )
    }

    if (showPermissionsDialog) {
        AppPermissionsDialog(
            onOpenSystemSettings = {
                val intent = Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", context.packageName, null)
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
            },
            onDismiss = { showPermissionsDialog = false }
        )
    }

    if (showSupportDialog) {
        HelpAndSupportDialog { showSupportDialog = false }
    }

    if (showPrivacyDialog) {
        PrivacyPolicyDialog { showPrivacyDialog = false }
    }
}
