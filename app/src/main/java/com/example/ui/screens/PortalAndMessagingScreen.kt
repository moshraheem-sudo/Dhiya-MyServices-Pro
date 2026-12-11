package com.example.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Preview
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.utils.QrCodeCanvas
import com.example.core.utils.formatDateTime
import com.example.core.utils.formatIqd
import com.example.core.utils.tr
import com.example.data.model.NotificationCategory
import com.example.ui.components.CompactButton
import com.example.ui.components.CompactButtonPadding
import com.example.ui.components.CompactOutlinedButton
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.ErpCard
import com.example.ui.components.ErpTopBar
import com.example.ui.components.StatusPill
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSecondary
import com.example.viewmodel.MainErpUiState
import com.example.viewmodel.MainErpViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PortalAndMessagingScreen(
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    onBack: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var tab by remember { mutableIntStateOf(0) } // 0 Portal & QR, 1 Templates & Schedule, 2 Message Log
    var showPreviewModal by remember { mutableStateOf(false) }

    val company = state.activeCompany
    var settings by remember(state.portalSettings) { mutableStateOf(state.portalSettings) }
    var networkName by remember(company) { mutableStateOf(company?.networkName.orEmpty()) }
    var portalBio by remember(company) { mutableStateOf(company?.portalBio.orEmpty()) }
    var supportPhone by remember(company) { mutableStateOf(company?.supportPhone.orEmpty()) }
    var whatsappNum by remember(company) { mutableStateOf(company?.whatsappNumber.orEmpty()) }
    var whatsappConnected by remember(company) { mutableStateOf(company?.whatsappConnected ?: false) }
    var telegramHandle by remember(company) { mutableStateOf(company?.telegramHandle.orEmpty()) }
    var facebookUrl by remember(company) { mutableStateOf(company?.facebookUrl.orEmpty()) }
    var instagramHandle by remember(company) { mutableStateOf(company?.instagramHandle.orEmpty()) }
    var portalEnabled by remember(company) { mutableStateOf(company?.portalEnabled ?: true) }
    var qrHours by remember(state.portalSettings) { mutableStateOf(state.portalSettings.qrExpiryHours.toString()) }
    var welcomeTpl by remember(state.portalSettings) { mutableStateOf(state.portalSettings.welcomeTemplate.orEmpty()) }
    var renewalTpl by remember(state.portalSettings) { mutableStateOf(state.portalSettings.renewalTemplate.orEmpty()) }
    var expiryTpl by remember(state.portalSettings) { mutableStateOf(state.portalSettings.expiryTemplate.orEmpty()) }
    var debtTpl by remember(state.portalSettings) { mutableStateOf(state.portalSettings.debtTemplate.orEmpty()) }

    Scaffold(
        topBar = {
            ErpTopBar(
                title = tr("البوابة والرسائل", "Portal & Messaging"),
                onBack = onBack,
                actions = {
                    CompactButton(
                        text = tr("معاينة", "Preview"),
                        icon = Icons.Filled.Preview,
                        onClick = { showPreviewModal = true }
                    )
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text(tr("البوابة و QR", "Portal & QR")) })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text(tr("القوالب والجدولة", "Templates")) })
                Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text(tr("السجل (${state.messageLogs.size})", "Log")) })
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (tab) {
                    0 -> {
                        val agentCode = company?.agentCode?.ifBlank { "MYSP-01" } ?: "MYSP-01"
                        val portalUrl = "https://portal.myservicespro.app/join/$agentCode"
                        item {
                            ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = CyanPrimary) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                                    Text(tr("كود الوكيل وبوابة الدخول السريع QR", "Agent Code & Portal QR Login"), fontWeight = FontWeight.Bold)
                                    Spacer(modifier = Modifier.height(10.dp))
                                    QrCodeCanvas(payload = portalUrl, size = 180.dp)
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Text(agentCode, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, color = CyanPrimary)
                                    Spacer(modifier = Modifier.height(8.dp))
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        CompactOutlinedButton(
                                            text = tr("نسخ الكود", "Copy"),
                                            icon = Icons.Filled.ContentCopy,
                                            onClick = { clipboard.setText(AnnotatedString(agentCode)) }
                                        )
                                        if (company != null) {
                                            CompactOutlinedButton(
                                                text = tr("تجديد الكود", "Regenerate"),
                                                icon = Icons.Filled.Refresh,
                                                onClick = { viewModel.regenerateAgentCode(company) }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        item {
                            ErpCard(modifier = Modifier.fillMaxWidth()) {
                                Text(tr("صلاحيات وخصوصية البوابة", "Portal Visibility & Privacy"), fontWeight = FontWeight.Bold)
                                ToggleRow(tr("تفعيل البوابة للمشتركين", "Portal Enabled"), portalEnabled) { portalEnabled = it }
                                ToggleRow(tr("عرض حالة الاشتراك", "Subscription Status"), settings.showSubscriptionStatus) {
                                    settings = settings.copy(showSubscriptionStatus = it)
                                }
                                ToggleRow(tr("عرض معلومات الاتصال والـ IP", "Connection Info"), settings.showConnectionInfo) {
                                    settings = settings.copy(showConnectionInfo = it)
                                }
                                ToggleRow(tr("عرض استهلاك البيانات", "Usage Stats"), settings.showUsageStats) {
                                    settings = settings.copy(showUsageStats = it)
                                }
                                ToggleRow(tr("عرض الديون والفواتير", "Financial Ledger"), settings.showFinancialLedger) {
                                    settings = settings.copy(showFinancialLedger = it)
                                }
                                ToggleRow(tr("معلومات جهاز التوجيه والـ WiFi", "Device & WiFi Info"), settings.showDeviceWifiInfo) {
                                    settings = settings.copy(showDeviceWifiInfo = it)
                                }
                                ToggleRow(tr("الدخول عبر QR", "Allow QR Login"), settings.allowQrLogin) {
                                    settings = settings.copy(allowQrLogin = it)
                                }
                                com.example.ui.components.NumberTextField(value = qrHours, onValueChange = { qrHours = it }, label = tr("صلاحية كود QR (ساعات)", "QR Expiry (Hours)"), allowDecimal = false)
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(tr("تخصيص واجهة الشركة والدعم", "Company Portal Branding"), fontWeight = FontWeight.Bold)
                                Spacer(modifier = Modifier.height(4.dp))
                                OutlinedTextField(value = networkName, onValueChange = { networkName = it }, label = { Text(tr("اسم الشبكة", "Network Name")) }, modifier = Modifier.fillMaxWidth())
                                Spacer(modifier = Modifier.height(4.dp))
                                OutlinedTextField(value = portalBio, onValueChange = { portalBio = it }, label = { Text(tr("النبذة التعريفية", "Portal Bio")) }, modifier = Modifier.fillMaxWidth())
                                Spacer(modifier = Modifier.height(4.dp))
                                OutlinedTextField(value = supportPhone, onValueChange = { supportPhone = it }, label = { Text(tr("هاتف الدعم الفني", "Support Phone")) }, modifier = Modifier.fillMaxWidth())
                                Spacer(modifier = Modifier.height(4.dp))
                                OutlinedTextField(value = whatsappNum, onValueChange = { whatsappNum = it }, label = { Text(tr("رقم واتساب", "WhatsApp Number")) }, modifier = Modifier.fillMaxWidth())
                                ToggleRow(tr("ربط واتساب نشط", "WhatsApp Connected"), whatsappConnected) { whatsappConnected = it }
                                OutlinedTextField(value = telegramHandle, onValueChange = { telegramHandle = it }, label = { Text("Telegram") }, modifier = Modifier.fillMaxWidth())
                                Spacer(modifier = Modifier.height(4.dp))
                                OutlinedTextField(value = facebookUrl, onValueChange = { facebookUrl = it }, label = { Text("Facebook URL") }, modifier = Modifier.fillMaxWidth())
                                Spacer(modifier = Modifier.height(4.dp))
                                OutlinedTextField(value = instagramHandle, onValueChange = { instagramHandle = it }, label = { Text("Instagram") }, modifier = Modifier.fillMaxWidth())
                                Spacer(modifier = Modifier.height(8.dp))
                                Button(
                                    onClick = {
                                        viewModel.savePortalSettings(settings.copy(qrExpiryHours = qrHours.toLongOrNull() ?: 24L))
                                        if (company != null) {
                                            viewModel.saveCompany(
                                                company.copy(
                                                    portalEnabled = portalEnabled,
                                                    whatsappConnected = whatsappConnected,
                                                    networkName = networkName.ifBlank { null },
                                                    portalBio = portalBio.ifBlank { null },
                                                    supportPhone = supportPhone.ifBlank { null },
                                                    whatsappNumber = whatsappNum.ifBlank { null },
                                                    telegramHandle = telegramHandle.ifBlank { null },
                                                    facebookUrl = facebookUrl.ifBlank { null },
                                                    instagramHandle = instagramHandle.ifBlank { null }
                                                )
                                            )
                                        }
                                    },
                                    contentPadding = CompactButtonPadding,
                                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 42.dp)
                                ) {
                                    Text(tr("حفظ إعدادات البوابة والشركة", "Save Portal & Branding"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }

                        if (state.packages.isNotEmpty()) {
                            item {
                                ErpCard(modifier = Modifier.fillMaxWidth()) {
                                    Text(tr("إظهار الباقات في البوابة", "Portal Package Visibility"), fontWeight = FontWeight.Bold)
                                    state.packages.forEach { pkg ->
                                        ToggleRow("${pkg.name} (${formatIqd(pkg.sellingPrice)})", pkg.portalVisible) { vis ->
                                            viewModel.savePackage(pkg.copy(portalVisible = vis))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    1 -> {
                        item {
                            ErpCard(modifier = Modifier.fillMaxWidth()) {
                                Text(tr("قوالب الرسائل التلقائية (واتساب وتلغرام)", "Auto-Message Templates"), fontWeight = FontWeight.Bold)
                                Text(tr("المتغيرات المتاحة: {name}, {network}, {package}, {expiry}, {debt}", "Vars: {name}, {network}, {package}, {expiry}, {debt}"), style = MaterialTheme.typography.labelSmall, color = CyanPrimary)
                                Spacer(modifier = Modifier.height(8.dp))
                                OutlinedTextField(value = welcomeTpl, onValueChange = { welcomeTpl = it }, label = { Text(tr("قالب الترحيب", "Welcome Template")) }, modifier = Modifier.fillMaxWidth())
                                Spacer(modifier = Modifier.height(6.dp))
                                OutlinedTextField(value = renewalTpl, onValueChange = { renewalTpl = it }, label = { Text(tr("قالب التجديد", "Renewal Template")) }, modifier = Modifier.fillMaxWidth())
                                Spacer(modifier = Modifier.height(6.dp))
                                OutlinedTextField(value = expiryTpl, onValueChange = { expiryTpl = it }, label = { Text(tr("قالب تنبيه الانتهاء", "Expiry Template")) }, modifier = Modifier.fillMaxWidth())
                                Spacer(modifier = Modifier.height(6.dp))
                                OutlinedTextField(value = debtTpl, onValueChange = { debtTpl = it }, label = { Text(tr("قالب تذكير الدين", "Debt Template")) }, modifier = Modifier.fillMaxWidth())
                                Spacer(modifier = Modifier.height(8.dp))
                                ToggleRow(tr("جدولة الإرسال التلقائي", "Auto Scheduler Enabled"), settings.autoScheduleEnabled) {
                                    settings = settings.copy(autoScheduleEnabled = it)
                                }
                                ToggleRow(tr("وضع عدم الإزعاج (DND)", "Do Not Disturb (DND)"), settings.dndEnabled) {
                                    settings = settings.copy(dndEnabled = it)
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                Button(
                                    onClick = {
                                        viewModel.savePortalSettings(
                                            settings.copy(
                                                welcomeTemplate = welcomeTpl,
                                                renewalTemplate = renewalTpl,
                                                expiryTemplate = expiryTpl,
                                                debtTemplate = debtTpl
                                            )
                                        )
                                    },
                                    contentPadding = CompactButtonPadding,
                                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 42.dp)
                                ) {
                                    Text(tr("حفظ القوالب والجدولة", "Save Templates"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }

                    else -> {
                        items(state.messageLogs, key = { it.id }) { log ->
                            ErpCard(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        "${log.recipientName} (${log.channel})",
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    StatusPill(text = log.status, color = EmeraldSecondary)
                                }
                                Text(log.previewText, style = MaterialTheme.typography.bodySmall)
                                Text("${log.templateName} · ${formatDateTime(log.sentAtMillis)}", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showPreviewModal) {
        val sampleSub = state.subscribers.firstOrNull()
        AlertDialog(
            onDismissRequest = { showPreviewModal = false },
            title = { Text(tr("معاينة بوابة المشترك", "Subscriber Portal Preview"), fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(company?.networkName ?: company?.name ?: "MyServices Pro Network", style = MaterialTheme.typography.titleMedium, color = CyanPrimary)
                    if (!company?.portalBio.isNullOrBlank()) Text(company?.portalBio.orEmpty(), style = MaterialTheme.typography.bodySmall)
                    if (sampleSub != null && settings.showSubscriptionStatus) {
                        ErpCard(modifier = Modifier.fillMaxWidth()) {
                            Text(sampleSub.fullName, fontWeight = FontWeight.Bold)
                            Text("${sampleSub.packageName} · متبقي ${sampleSub.remainingDays} يوم")
                            if (settings.showUsageStats) {
                                Text("↓ ${sampleSub.downloadGb} GB · ↑ ${sampleSub.uploadGb} GB", color = EmeraldSecondary)
                            }
                            if (settings.showFinancialLedger) {
                                Text("الدين: ${formatIqd(sampleSub.debtAmount)}", color = AmberWarning)
                            }
                        }
                    }
                    Text(tr("الباقات المتاحة (${state.packages.count { it.portalVisible }}):", "Available Packages:"), fontWeight = FontWeight.Bold)
                    state.packages.filter { it.portalVisible }.forEach { pkg ->
                        Text("• ${pkg.name} - ${pkg.speedMbps} Mbps - ${formatIqd(pkg.sellingPrice)}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = { Button(onClick = { showPreviewModal = false }) { Text(tr("إغلاق", "Close")) } }
        )
    }
}

@Composable
fun NotificationsScreen(
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    onBack: () -> Unit
) {
    var filterCat by remember { mutableStateOf<NotificationCategory?>(null) }
    val filtered = remember(state.notifications, filterCat) {
        if (filterCat == null) state.notifications else state.notifications.filter { it.category == filterCat!!.name }
    }

    Scaffold(
        topBar = {
            ErpTopBar(
                title = tr("مركز الإشعارات", "Notification Center"),
                onBack = onBack,
                actions = {
                    CompactButton(
                        text = tr("قراءة الكل", "Read All"),
                        icon = Icons.Filled.DoneAll,
                        onClick = { viewModel.markNotificationRead("", markAll = true) }
                    )
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(tr("عدم الإزعاج (DND)", "Do Not Disturb"))
                Switch(
                    checked = state.portalSettings.dndEnabled,
                    onCheckedChange = { viewModel.savePortalSettings(state.portalSettings.copy(dndEnabled = it)) }
                )
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = filterCat == null,
                            onClick = { filterCat = null },
                            label = { Text(tr("الكل", "All"), maxLines = 1, softWrap = false) }
                        )
                        FilterChip(
                            selected = filterCat == NotificationCategory.EXPIRING_SOON,
                            onClick = { filterCat = NotificationCategory.EXPIRING_SOON },
                            label = { Text(tr("انتهاء", "Expiring"), maxLines = 1, softWrap = false) }
                        )
                        FilterChip(
                            selected = filterCat == NotificationCategory.DEVICE_ALERT,
                            onClick = { filterCat = NotificationCategory.DEVICE_ALERT },
                            label = { Text(tr("أجهزة", "Devices"), maxLines = 1, softWrap = false) }
                        )
                    }
                }
                if (filtered.isEmpty()) {
                    item {
                        EmptyStatePanel(
                            icon = Icons.Filled.Notifications,
                            title = tr("لا توجد إشعارات", "No Notifications"),
                            description = tr("ستظهر هنا تنبيهات الاشتراكات المنتهية وأعطال الأجهزة وديون المدراء.", "Subscription and device alerts appear here.")
                        )
                    }
                } else {
                    items(filtered, key = { it.id }) { n ->
                        ErpCard(
                            modifier = Modifier.fillMaxWidth(),
                            accentColor = if (!n.read) CyanPrimary else null,
                            onClick = { if (!n.read) viewModel.markNotificationRead(n.id) }
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(n.title, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                if (!n.read) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    StatusPill(text = tr("جديد", "New"), color = CyanPrimary)
                                }
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(n.body, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onToggle: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Spacer(modifier = Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onToggle)
    }
}
