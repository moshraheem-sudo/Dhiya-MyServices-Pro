package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.HowToReg
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PointOfSale
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.utils.formatIqdCompact
import com.example.core.utils.tr
import com.example.ui.components.ErpCard
import com.example.ui.components.SearchInputField
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.rememberVoiceSearchLauncher
import com.example.ui.navigation.AppRoutes
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CoralDanger
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSecondary
import com.example.ui.theme.VioletTertiary
import com.example.viewmodel.MainErpUiState
import com.example.viewmodel.SubscriberFilter

@Composable
fun MoreHubScreen(
    state: MainErpUiState,
    onNavigate: (String) -> Unit,
    onJumpToSubscribersFilter: (SubscriberFilter) -> Unit = {},
    onOpenVoiceGlobalSearch: (String) -> Unit = {}
) {
    var searchQuery by remember { mutableStateOf("") }
    val q = searchQuery.trim().lowercase()
    fun matches(vararg keys: String) = q.isEmpty() || keys.any { it.lowercase().contains(q) }
    val launchVoice = rememberVoiceSearchLauncher { spoken -> onOpenVoiceGlobalSearch(spoken) }
    val pendingActivationCount = state.activationRequests.count { it.status == "PENDING" }

    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("more_hub_screen"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = tr("قوائم أخرى", "More Modules"),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${state.activeCompany?.providerEndpoint ?: state.activeCompany?.name ?: tr("بدون شركة", "No Company")} · ${state.rolePermissions.activeRole}",
                        style = MaterialTheme.typography.labelMedium,
                        color = EmeraldSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    IconButton(onClick = launchVoice, modifier = Modifier.size(38.dp).testTag("more_voice_btn")) {
                        Icon(Icons.Filled.Mic, contentDescription = tr("بحث صوتي", "Voice Search"), tint = EmeraldSecondary, modifier = Modifier.size(20.dp))
                    }
                    IconButton(onClick = { onNavigate(AppRoutes.NOTIFICATIONS) }, modifier = Modifier.size(38.dp).testTag("more_notifications_btn")) {
                        BadgedBox(
                            badge = {
                                if (state.unreadNotificationsCount > 0) {
                                    Badge { Text("${state.unreadNotificationsCount}") }
                                }
                            }
                        ) {
                            Icon(Icons.Filled.Notifications, contentDescription = tr("الإشعارات", "Notifications"), modifier = Modifier.size(20.dp))
                        }
                    }
                    IconButton(onClick = { onNavigate(AppRoutes.SETTINGS) }, modifier = Modifier.size(38.dp).testTag("more_settings_btn")) {
                        Icon(Icons.Filled.Settings, contentDescription = tr("الإعدادات", "Settings"), modifier = Modifier.size(20.dp))
                    }
                }
            }
        }

        item {
            SearchInputField(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                placeholder = tr("ابحث عن قسم (تقارير، وصولات، طلبات تفعيل...)", "Search section..."),
                testTag = "more_hub_search_input",
                onVoiceClick = launchVoice
            )
        }

        // Section 1: Finance & Reports
        val showFinanceGroup = matches("تقارير", "مالية", "مصاريف", "تسوية", "وصولات", "مبيعات", "مخزون", "report", "finance", "receipt", "sale", "inventory")
        if (showFinanceGroup) {
            item {
                SectionHeader(title = tr("المال والتقارير", "Finance & Reports"))
            }
            if (matches("تقارير", "report", "print")) item {
                HubItemCard(
                    title = tr("التقارير والطباعة والتصدير", "Reports & Export"),
                    subtitle = tr("تقارير مالية، جلسات IP/MAC، فواتير PDF/POS و Excel CSV", "Financial, IP/MAC, PDF & CSV"),
                    icon = Icons.Filled.Assessment,
                    tint = CyanPrimary,
                    testTag = "hub_reports",
                    onClick = { onNavigate(AppRoutes.REPORTS) }
                )
            }
            if (matches("مالية", "مصاريف", "تسوية", "ديون", "finance", "expense", "settlement")) item {
                HubItemCard(
                    title = tr("المالية والمصاريف وتسوية الحساب", "Finance, Expenses & Settlement"),
                    subtitle = if (state.rolePermissions.canViewFinancials) {
                        tr("الصندوق: ${formatIqdCompact(state.kpis.expectedCashboxBalance)} · الربح: ${formatIqdCompact(state.kpis.netProfit)}", "Cashbox & Profit Ledger")
                    } else {
                        tr("تسوية الصندوق والمصاريف", "Cashbox Settlement & Expenses")
                    },
                    icon = Icons.Filled.AccountBalance,
                    tint = EmeraldSecondary,
                    testTag = "hub_finance",
                    onClick = { onNavigate(AppRoutes.FINANCE) }
                )
            }
            if (matches("وصولات", "أرشيف", "وصل", "receipt", "archive")) item {
                HubItemCard(
                    title = tr("أرشيف الوصولات", "Receipt Archive"),
                    subtitle = tr("${state.transactions.count { !it.cancelled }} وصل محفوظ · طباعة POS 58/80mm", "${state.transactions.count { !it.cancelled }} receipts · POS print"),
                    icon = Icons.Filled.ReceiptLong,
                    tint = CyanPrimary,
                    testTag = "hub_receipt_archive",
                    onClick = { onNavigate(AppRoutes.RECEIPT_ARCHIVE) }
                )
            }
            if (matches("مبيعات", "مخزون", "pos", "sale", "inventory")) item {
                HubItemCard(
                    title = tr("المبيعات والمخزون (POS)", "Sales & Inventory"),
                    subtitle = tr("${state.inventoryItems.size} مادة · ${state.sales.size} فاتورة بيع", "${state.inventoryItems.size} items · ${state.sales.size} sales"),
                    icon = Icons.Filled.PointOfSale,
                    tint = AmberWarning,
                    testTag = "hub_inventory",
                    onClick = { onNavigate(AppRoutes.SALES_INVENTORY) }
                )
            }
        }

        // Section 2: Subscribers & Services
        val showSubsGroup = matches("طلبات", "تفعيل", "فري", "يوزر", "مدراء", "موظفون", "مهام", "مشترك", "activation", "free", "team", "task", "subscriber")
        if (showSubsGroup) {
            item {
                SectionHeader(title = tr("المشتركون والخدمات", "Subscribers & Services"))
            }
            if (matches("طلبات", "تفعيل", "activation", "request")) item {
                HubItemCard(
                    title = tr("طلبات التفعيل", "Activation Requests"),
                    subtitle = tr("مراجعة والموافقة على طلبات التفعيل الجديدة", "Review and approve new subscriber activations"),
                    icon = Icons.Filled.HowToReg,
                    tint = AmberWarning,
                    badge = if (pendingActivationCount > 0) "$pendingActivationCount" else null,
                    testTag = "hub_activation_requests",
                    onClick = { onNavigate(AppRoutes.ACTIVATION_REQUESTS) }
                )
            }
            if (matches("فري", "يوزر", "تجريبي", "free", "trial")) item {
                HubItemCard(
                    title = tr("اليوزرات الفري", "Free Trial Users"),
                    subtitle = tr("متابعة الحسابات المجانية وتحويلها إلى باقات مدفوعة", "Manage trial users and convert to paid plans"),
                    icon = Icons.Filled.CardGiftcard,
                    tint = EmeraldSecondary,
                    badge = if (state.kpis.freeTrialCount > 0) "${state.kpis.freeTrialCount}" else null,
                    testTag = "hub_free_users",
                    onClick = { onNavigate(AppRoutes.FREE_USERS) }
                )
            }
            if (matches("مدراء", "موظفون", "مهام", "صيانة", "team", "staff", "task")) item {
                HubItemCard(
                    title = tr("المدراء والموظفون والمهام", "Team, Staff & Field Tasks"),
                    subtitle = tr("${state.teamMembers.size} عضو · ${state.fieldTasks.size} مهمة ميدانية", "${state.teamMembers.size} members · ${state.fieldTasks.size} tasks"),
                    icon = Icons.Filled.Groups,
                    tint = VioletTertiary,
                    testTag = "hub_team",
                    onClick = { onNavigate(AppRoutes.TEAM_FIELD) }
                )
            }
            if (matches("مركز", "شبكة", "أبراج", "طوبولوجيا", "noc", "tower", "radius", "pppoe", "wireguard", "snmp")) item {
                val openOutages = state.noc.outages.count { it.status != com.example.noc.model.OutageStatus.RESOLVED }
                HubItemCard(
                    title = tr("مركز عمليات الشبكة (NOC)", "Network Operations Center (NOC)"),
                    subtitle = tr(
                        "${state.noc.sites.size} أبراج · ${state.noc.sessions.size} جلسة PPPoE · WireGuard & RCA",
                        "${state.noc.sites.size} sites · ${state.noc.sessions.size} PPPoE · WireGuard & RCA"
                    ),
                    icon = Icons.Filled.CellTower,
                    tint = CyanPrimary,
                    badge = if (openOutages > 0) "$openOutages" else null,
                    testTag = "hub_noc",
                    onClick = { onNavigate(AppRoutes.NOC) }
                )
            }
            if (matches("ذكاء", "مراقبة", "تنبيهات", "تحليلات", "نسخ", "health", "alert", "monitor", "analytics", "backup")) item {
                val activeAlerts = state.noc.alertRecords.count { it.state != com.example.noc.model.AlertLifecycleState.RESOLVED }
                HubItemCard(
                    title = tr("ذكاء العمليات والمراقبة الآلية", "NOC Operations Intelligence"),
                    subtitle = tr(
                        "الصحة والسعة · التنبيهات · المراقبة · التحليلات · النسخ الاحتياطي",
                        "Health & Capacity · Alerts · Profiles · Analytics · Backup"
                    ),
                    icon = Icons.Filled.Hub,
                    tint = EmeraldSecondary,
                    badge = if (activeAlerts > 0) "$activeAlerts" else null,
                    testTag = "hub_noc_intelligence",
                    onClick = { onNavigate(AppRoutes.NOC_INTELLIGENCE) }
                )
            }
            if (matches("ألياف", "فايبر", "fiber", "olt", "pon", "ont", "odn")) item {
                HubItemCard(
                    title = tr("إدارة الألياف الضوئية (FTTH / ODN)", "Fiber OLT & ODN Management"),
                    subtitle = tr(
                        "${state.noc.olts.size} OLT · ${state.noc.ponPorts.size} PON · ${state.noc.onus.size} ONT",
                        "${state.noc.olts.size} OLTs · ${state.noc.ponPorts.size} PONs · ${state.noc.onus.size} ONTs"
                    ),
                    icon = Icons.Filled.Lan,
                    tint = CyanPrimary,
                    testTag = "hub_fiber_management",
                    onClick = { onNavigate(AppRoutes.FIBER_MANAGEMENT) }
                )
            }
            if (matches("بناء", "برج", "معمارية", "طوابق", "tower", "builder", "placement")) item {
                HubItemCard(
                    title = tr("معمارية وبناء الأبراج", "Tower Architecture & Builder"),
                    subtitle = tr(
                        "${state.noc.towerLevels.size} طابق · ${state.noc.towerPlacements.size} جهاز متموضع",
                        "${state.noc.towerLevels.size} levels · ${state.noc.towerPlacements.size} placements"
                    ),
                    icon = Icons.Filled.Router,
                    tint = VioletTertiary,
                    testTag = "hub_tower_builder",
                    onClick = { onNavigate(AppRoutes.TOWER_BUILDER) }
                )
            }
            if (matches("مشترك", "subscriber")) item {
                HubItemCard(
                    title = tr("قائمة المشتركين الكاملة", "All Subscribers List"),
                    // Phase 7C.2-E.3-C.1: same scoped source the subscribers screen renders
                    // (state.subscribers is company-scoped in applySnapshotToUiState).
                    subtitle = tr("${state.subscribers.size} مشترك مسجل", "${state.subscribers.size} subscribers"),
                    icon = Icons.Filled.People,
                    tint = CyanPrimary,
                    testTag = "hub_all_subscribers",
                    onClick = { onJumpToSubscribersFilter(SubscriberFilter.ALL) }
                )
            }
        }

        // Section 3: Pricing & Packages
        if (matches("باقات", "أسعار", "كارت", "package", "price", "card")) {
            item {
                SectionHeader(title = tr("الأسعار والباقات", "Pricing & Packages"))
            }
            item {
                HubItemCard(
                    title = tr("الباقات والتسعير والكارتات", "Packages, Pricing & Cards"),
                    subtitle = tr("${state.packages.size} باقة · ${state.cards.size} كارت شحن", "${state.packages.size} packages · ${state.cards.size} cards"),
                    icon = Icons.Filled.ConfirmationNumber,
                    tint = CyanPrimary,
                    testTag = "hub_packages",
                    onClick = { onNavigate(AppRoutes.PACKAGES_CARDS) }
                )
            }
        }

        // Section 4: Portal, AI & Settings
        val showSystemGroup = matches("بوابة", "رسائل", "ذكاء", "شركات", "إعدادات", "إشعارات", "portal", "ai", "company", "setting", "notif")
        if (showSystemGroup) {
            item {
                SectionHeader(title = tr("البوابة والذكاء والإعدادات", "Portal, AI & Settings"))
            }
            if (matches("بوابة", "رسائل", "qr", "portal", "message")) item {
                HubItemCard(
                    title = tr("بوابة المشترك و QR والرسائل", "Subscriber Portal & Messaging"),
                    subtitle = tr("كود الوكيل ${state.activeCompany?.agentCode ?: "—"} · قوالب واتساب وتلغرام", "Agent code, QR & templates"),
                    icon = Icons.Filled.QrCode2,
                    tint = EmeraldSecondary,
                    testTag = "hub_portal",
                    onClick = { onNavigate(AppRoutes.PORTAL_MESSAGING) }
                )
            }
            if (matches("إشعارات", "تنبيه", "notif")) item {
                HubItemCard(
                    title = tr("مركز الإشعارات والتنبيهات", "Notification Center"),
                    subtitle = tr("غير مقروء: ${state.unreadNotificationsCount}", "Unread: ${state.unreadNotificationsCount}"),
                    icon = Icons.Filled.Notifications,
                    tint = CoralDanger,
                    badge = if (state.unreadNotificationsCount > 0) "${state.unreadNotificationsCount}" else null,
                    testTag = "hub_notifications",
                    onClick = { onNavigate(AppRoutes.NOTIFICATIONS) }
                )
            }
            if (matches("ذكاء", "مساعد", "ai", "gemini")) item {
                HubItemCard(
                    title = tr("المساعد الذكي (Gemini AI)", "Smart AI Assistant"),
                    subtitle = tr("تحليل فوري للأرباح والأعطال وشرح الأخطاء", "Live ERP analytics & error explainer"),
                    icon = Icons.Filled.AutoAwesome,
                    tint = VioletTertiary,
                    testTag = "hub_ai",
                    onClick = { onNavigate(AppRoutes.AI_ASSISTANT) }
                )
            }
            if (matches("شركات", "حساب", "أجهزة", "company", "account")) item {
                HubItemCard(
                    title = tr("الشركات والاشتراك والأجهزة", "Companies, Plan & Devices"),
                    subtitle = tr("${state.companies.size} شركة · الخطة: ${state.userAccount?.planType ?: "TRIAL"}", "${state.companies.size} companies · ${state.userAccount?.planType ?: "TRIAL"}"),
                    icon = Icons.Filled.Business,
                    tint = CyanPrimary,
                    testTag = "hub_companies",
                    onClick = { onNavigate(AppRoutes.COMPANIES_ACCOUNT) }
                )
            }
            if (matches("إعدادات", "مظهر", "طابعة", "setting", "theme", "print")) item {
                HubItemCard(
                    title = tr("الإعدادات والمظهر والمزودون", "Settings, Theme & Integrations"),
                    subtitle = tr("المظهر، الخطوط العربية، القفل، قوالب الطباعة، SAS4/FTTH", "Appearance, Fonts, Print Templates & Providers"),
                    icon = Icons.Filled.Settings,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    testTag = "hub_settings",
                    onClick = { onNavigate(AppRoutes.SETTINGS) }
                )
            }
        }
    }
}

@Composable
private fun HubItemCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    tint: Color,
    badge: String? = null,
    testTag: String,
    onClick: () -> Unit
) {
    ErpCard(
        modifier = Modifier.fillMaxWidth().testTag(testTag),
        accentColor = tint,
        onClick = onClick,
        contentPadding = PaddingValues(11.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(tint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = title, tint = tint, modifier = Modifier.size(20.dp))
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (!badge.isNullOrBlank()) {
                Spacer(modifier = Modifier.width(6.dp))
                StatusPill(text = badge, color = tint)
            }
            Spacer(modifier = Modifier.width(4.dp))
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        }
    }
}
