package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.AddBusiness
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.CreditScore
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import com.example.noc.contracts.TransportMode
import com.example.noc.model.NocNodeState
import com.example.noc.model.NocWorkspaceMode
import com.example.noc.model.OutageStatus
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.preferences.AppLanguage
import com.example.core.utils.formatIqd
import com.example.core.utils.formatIqdCompact
import com.example.core.utils.formatRelativeTime
import com.example.core.utils.tr
import com.example.ui.components.CompactButton
import com.example.ui.components.CompactOutlinedButton
import com.example.ui.components.ErpCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.TinyButtonPadding
import com.example.ui.components.rememberVoiceSearchLauncher
import com.example.ui.navigation.AppRoutes
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CoralDanger
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSecondary
import com.example.ui.theme.VioletTertiary
import com.example.viewmodel.MainErpUiState
import com.example.viewmodel.MainErpViewModel
import com.example.viewmodel.SubscriberFilter
import java.util.Calendar

private data class DonutSliceSpec(
    val labelAr: String,
    val labelEn: String,
    val count: Int,
    val color: Color,
    val filter: SubscriberFilter
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DashboardScreen(
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    onNavigate: (String) -> Unit,
    onJumpToSubscribersFilter: (SubscriberFilter) -> Unit,
    onOpenGlobalSearch: (String) -> Unit = {},
    onOpenFeatureStories: () -> Unit = {},
    onExitGuestMode: () -> Unit = {}
) {
    var switcherOpen by remember { mutableStateOf(false) }
    var analyticsTab by remember { mutableIntStateOf(0) } // 0 Revenue, 1 Package distribution
    var revPeriod by remember { mutableIntStateOf(0) } // 0 Daily, 1 Weekly, 2 Monthly
    var pkgTimeframe by remember { mutableIntStateOf(0) } // 0 Today, 1 Yesterday, 2 Week, 3 Month

    val launchVoice = rememberVoiceSearchLauncher { spoken -> onOpenGlobalSearch(spoken) }
    val kpis = state.kpis
    val totalSub = kpis.totalSubscribers.coerceAtLeast(1)
    val isArabic = state.prefs.language == AppLanguage.AR
    val hideNumbers = state.prefs.privacyHideProfits || !state.rolePermissions.canViewFinancials
    val actorName = state.prefs.customActorName.ifBlank {
        state.userAccount?.displayName?.ifBlank { null } ?: if (isArabic) "المدير العام" else "Admin"
    }

    val greeting = remember(isArabic) {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        if (hour < 12) {
            if (isArabic) "صباح الخير" else "Good Morning"
        } else {
            if (isArabic) "مساء الخير" else "Good Evening"
        }
    }

    fun maskMoney(value: Double, compact: Boolean = false): String {
        if (hideNumbers) return "••••••"
        return if (compact) formatIqdCompact(value) else formatIqd(value)
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("dashboard_screen"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (state.isGuestMode) {
            item {
                ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = AmberWarning, contentPadding = PaddingValues(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                tr("وضع الضيف / المطور", "Guest / Developer Mode"),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = AmberWarning,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                tr("معاينة محلية كاملة دون حساب Google", "Previewing locally with full ERP controls"),
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        CompactOutlinedButton(
                            text = tr("دخول Google", "Google"),
                            onClick = onExitGuestMode,
                            modifier = Modifier.testTag("dashboard_switch_google_btn")
                        )
                    }
                }
            }
        }

        // 1. Greeting, Company Switcher & Action Bar (Settings, Notifications, Voice Mic, Global Search, AI/Stories)
        item {
            ErpCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "$greeting، $actorName",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            IconButton(
                                onClick = { onOpenGlobalSearch("") },
                                modifier = Modifier.size(34.dp).testTag("dashboard_global_search_btn")
                            ) {
                                Icon(Icons.Filled.Search, contentDescription = tr("بحث شامل", "Global Search"), modifier = Modifier.size(18.dp))
                            }
                            IconButton(
                                onClick = launchVoice,
                                modifier = Modifier.size(34.dp).testTag("dashboard_voice_search_btn")
                            ) {
                                Icon(Icons.Filled.Mic, contentDescription = tr("بحث صوتي", "Voice Search"), tint = EmeraldSecondary, modifier = Modifier.size(18.dp))
                            }
                            IconButton(
                                onClick = { onNavigate(AppRoutes.AI_ASSISTANT) },
                                modifier = Modifier.size(34.dp).testTag("dashboard_ai_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.AutoAwesome,
                                    contentDescription = tr("المساعد الذكي", "Smart AI"),
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(
                                onClick = { onNavigate(AppRoutes.NOTIFICATIONS) },
                                modifier = Modifier.size(34.dp).testTag("dashboard_notifications_button")
                            ) {
                                BadgedBox(
                                    badge = {
                                        if (state.unreadNotificationsCount > 0) {
                                            Badge { Text("${state.unreadNotificationsCount}") }
                                        }
                                    }
                                ) {
                                    Icon(Icons.Filled.Notifications, contentDescription = tr("الإشعارات", "Notifications"), modifier = Modifier.size(18.dp))
                                }
                            }
                            IconButton(
                                onClick = { onNavigate(AppRoutes.SETTINGS) },
                                modifier = Modifier.size(34.dp).testTag("dashboard_settings_button")
                            ) {
                                Icon(Icons.Filled.Settings, contentDescription = tr("الإعدادات", "Settings"), modifier = Modifier.size(18.dp))
                            }
                        }
                    }

                    Box(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { switcherOpen = true }
                                .testTag("company_switcher_button"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (state.prefs.allCompaniesCombined) {
                                    tr("جميع الشركات مجتمعة", "All Companies Combined")
                                } else {
                                    state.activeCompany?.name ?: tr("إنشاء أو تحديد شركة", "Select / Create Company")
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.Filled.SwapHoriz,
                                contentDescription = tr("تبديل الشركة", "Switch company"),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        DropdownMenu(
                            expanded = switcherOpen,
                            onDismissRequest = { switcherOpen = false }
                        ) {
                            state.companies.forEach { comp ->
                                DropdownMenuItem(
                                    text = { Text(comp.name) },
                                    onClick = {
                                        viewModel.selectCompany(comp.id, false)
                                        switcherOpen = false
                                    }
                                )
                            }
                            if (state.companies.size > 1) {
                                DropdownMenuItem(
                                    text = { Text(tr("جميع الشركات مجتمعة", "All Companies Combined"), fontWeight = FontWeight.Bold) },
                                    onClick = {
                                        viewModel.selectCompany("", true)
                                        switcherOpen = false
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(tr("إدارة الشركات والحساب", "Manage Companies & Account")) },
                                onClick = {
                                    switcherOpen = false
                                    onNavigate(AppRoutes.COMPANIES_ACCOUNT)
                                }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StatusPill(
                            text = if (state.activeCompany?.whatsappConnected == true) {
                                tr("واتساب متصل", "WhatsApp On")
                            } else {
                                tr("واتساب غير مربوط", "WhatsApp Off")
                            },
                            color = if (state.activeCompany?.whatsappConnected == true) EmeraldSecondary else AmberWarning
                        )
                        StatusPill(
                            text = state.rolePermissions.activeRole,
                            color = VioletTertiary
                        )
                        if (state.prefs.featureStoriesVisible) {
                            Surface(
                                onClick = onOpenFeatureStories,
                                shape = RoundedCornerShape(50),
                                color = CyanPrimary.copy(alpha = 0.16f),
                                border = BorderStroke(1.dp, CyanPrimary.copy(alpha = 0.4f)),
                                modifier = Modifier.testTag("dashboard_feature_stories_chip")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(12.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(tr("قصص الميزات", "Stories"), style = MaterialTheme.typography.labelSmall, color = CyanPrimary, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Empty Workspace Hero CTA when user has no companies yet
        if (state.companies.isEmpty() && !state.isLoading) {
            item {
                ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = CyanPrimary) {
                    Image(
                        painter = painterResource(id = R.drawable.isp_hero_banner_1796972828572),
                        contentDescription = tr("شركة جديدة", "New ISP Workspace"),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(120.dp)
                            .clip(RoundedCornerShape(14.dp))
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = tr("مرحباً بك في MyServices Pro", "Welcome to MyServices Pro"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = tr(
                            "لا توجد شركة مضافة بعد. أنشئ شركتك الأولى أو حمّل مساحة عمل نموذجية لاستكشاف كافة الأقسام.",
                            "No company configured yet. Create your company manually or load a sample ISP workspace."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CompactButton(
                            text = tr("إضافة شركة", "Add Company"),
                            icon = Icons.Filled.AddBusiness,
                            onClick = { onNavigate(AppRoutes.COMPANIES_ACCOUNT) },
                            modifier = Modifier.weight(1f).testTag("create_first_company_button")
                        )
                        CompactOutlinedButton(
                            text = tr("بيانات نموذجية", "Sample Data"),
                            icon = Icons.Filled.Bolt,
                            onClick = { viewModel.seedSampleWorkspace() },
                            modifier = Modifier.weight(1f).testTag("seed_sample_workspace_button")
                        )
                    }
                }
            }
        }

        // 2. Interactive Circular Donut Ring Chart Card + Clickable Status Breakdown
        item {
            SectionHeader(
                title = tr("نظرة عامة على المشتركين", "Subscribers Overview"),
                actionLabel = tr("الكل", "View All"),
                onActionClick = { onJumpToSubscribersFilter(SubscriberFilter.ALL) }
            )
        }

        item {
            val slices = listOf(
                DonutSliceSpec("نشط", "Active", kpis.activeCount, EmeraldSecondary, SubscriberFilter.ACTIVE),
                DonutSliceSpec("متصل الآن", "Online", kpis.onlineCount, CyanPrimary, SubscriberFilter.ONLINE),
                DonutSliceSpec("قارب الانتهاء", "Expiring", kpis.expiringCount, AmberWarning, SubscriberFilter.EXPIRING),
                DonutSliceSpec("منتهي", "Expired", kpis.expiredCount, CoralDanger, SubscriberFilter.EXPIRED),
                DonutSliceSpec("بدون نت", "No Net", kpis.withoutInternetCount, Color(0xFFFF7043), SubscriberFilter.WITHOUT_INTERNET),
                DonutSliceSpec("مهمل", "Neglected", kpis.neglectedCount, VioletTertiary, SubscriberFilter.NEGLECTED),
                DonutSliceSpec("معطّل / موقوف", "Disabled", kpis.disabledSuspendedCount, Color(0xFF78909C), SubscriberFilter.DISABLED)
            )
            val sliceSum = slices.sumOf { it.count }.coerceAtLeast(1)

            ErpCard(modifier = Modifier.fillMaxWidth().testTag("dashboard_donut_card"), accentColor = CyanPrimary) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(112.dp)
                            .clickable { onJumpToSubscribersFilter(SubscriberFilter.ALL) }
                            .testTag("kpi_total"),
                        contentAlignment = Alignment.Center
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize().padding(6.dp)) {
                            val stroke = Stroke(width = 16.dp.toPx(), cap = StrokeCap.Butt)
                            var startAngle = -90f
                            val nonZero = slices.filter { it.count > 0 }
                            if (nonZero.isEmpty()) {
                                drawArc(
                                    color = Color.Gray.copy(alpha = 0.25f),
                                    startAngle = 0f,
                                    sweepAngle = 360f,
                                    useCenter = false,
                                    style = stroke
                                )
                            } else {
                                nonZero.forEach { sl ->
                                    val sweep = (sl.count.toFloat() / sliceSum) * 360f
                                    drawArc(
                                        color = sl.color,
                                        startAngle = startAngle,
                                        sweepAngle = (sweep - 2f).coerceAtLeast(1f),
                                        useCenter = false,
                                        style = stroke
                                    )
                                    startAngle += sweep
                                }
                            }
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "${kpis.totalSubscribers}",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = tr("مشترك", "Subs"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        slices.forEach { slice ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { onJumpToSubscribersFilter(slice.filter) }
                                    .padding(horizontal = 4.dp, vertical = 3.dp)
                                    .testTag("donut_row_${slice.filter.name.lowercase()}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(slice.color)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (isArabic) slice.labelAr else slice.labelEn,
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "${slice.count}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = slice.color,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. Side-by-Side: Balance & Points + Debtors Cards
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ErpCard(
                    modifier = Modifier.weight(1f).testTag("kpi_balance_points"),
                    accentColor = CyanPrimary,
                    onClick = { onNavigate(AppRoutes.TEAM_FIELD) },
                    contentPadding = PaddingValues(11.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.AccountBalanceWallet, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            tr("الرصيد + النقاط", "Balance & Pts"),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = maskMoney(kpis.managerBalanceTotal, compact = true),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = CyanPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = tr("${kpis.managerPointsTotal} نقطة · تفعيل ${kpis.activationsCount}", "${kpis.managerPointsTotal} pts · ${kpis.activationsCount} act"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                ErpCard(
                    modifier = Modifier.weight(1f).testTag("kpi_debtors_card"),
                    accentColor = if (kpis.debtorsCount > 0) CoralDanger else EmeraldSecondary,
                    onClick = { onJumpToSubscribersFilter(SubscriberFilter.WITH_DEBT) },
                    contentPadding = PaddingValues(11.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.CreditScore, contentDescription = null, tint = AmberWarning, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            tr("المدينون (${kpis.debtorsCount})", "Debtors (${kpis.debtorsCount})"),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = formatIqdCompact(kpis.totalSubscriberDebt),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = if (kpis.totalSubscriberDebt > 0) CoralDanger else EmeraldSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = tr("عرض قائمة الديون", "Tap to view debtors"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // 3b. NOC Network Health & Reachability Summary Card
        item {
            val noc = state.noc
            val openOutages = noc.outages.count { it.status != OutageStatus.RESOLVED }
            val onlineNodes = noc.nodes.count { it.state == NocNodeState.ONLINE }
            val reachMode = noc.reachability.mode
            val reachColor = when (reachMode) {
                TransportMode.DIRECT_LAN -> EmeraldSecondary
                TransportMode.VPN_TUNNEL -> CyanPrimary
                TransportMode.OUTSIDE_NETWORK_UNROUTED -> AmberWarning
                TransportMode.WEB_RELAY -> VioletTertiary
                TransportMode.UNKNOWN -> CoralDanger
            }
            val reachLabel = when (reachMode) {
                TransportMode.DIRECT_LAN -> tr("LAN مباشر", "Direct LAN")
                TransportMode.VPN_TUNNEL -> tr("نفق VPN", "VPN Tunnel")
                TransportMode.OUTSIDE_NETWORK_UNROUTED -> tr("خارج الشبكة", "Outside LAN")
                TransportMode.WEB_RELAY -> tr("وسيط ويب", "Web Relay")
                TransportMode.UNKNOWN -> tr("مسار غير محدد", "Unknown Path")
            }
            ErpCard(
                modifier = Modifier.fillMaxWidth().testTag("dashboard_noc_summary_card"),
                accentColor = if (openOutages > 0) CoralDanger else CyanPrimary,
                onClick = { onNavigate(AppRoutes.NOC) },
                contentPadding = PaddingValues(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.CellTower, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            tr("صحة الشبكة والأبراج (NOC)", "NOC Network Health"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        StatusPill(
                            text = if (noc.workspaceMode == NocWorkspaceMode.LIVE_PERSISTENT) tr("فعلي", "Live") else tr("محاكاة", "Demo"),
                            color = if (noc.workspaceMode == NocWorkspaceMode.LIVE_PERSISTENT) EmeraldSecondary else AmberWarning
                        )
                        StatusPill(text = reachLabel, color = reachColor)
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = tr(
                        "أبراج: ${noc.sites.size} · روابط: ${noc.directionalLinks.size} · عقد: $onlineNodes/${noc.nodes.size} · جلسات: ${noc.sessions.size} · أعطال: $openOutages",
                        "Towers: ${noc.sites.size} · Links: ${noc.directionalLinks.size} · Nodes: $onlineNodes/${noc.nodes.size} · Sessions: ${noc.sessions.size} · Outages: $openOutages"
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // 4. Segmented Analytics Card (الإيرادات | توزيع الباقات)
        item {
            val settledCount = state.settlements.count { !it.cancelled }
            ErpCard(modifier = Modifier.fillMaxWidth().testTag("dashboard_analytics_card")) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.TrendingUp, contentDescription = null, tint = EmeraldSecondary, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            tr("التحليلات المالية", "Financial Analytics"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (state.rolePermissions.canViewFinancials) {
                            IconButton(
                                onClick = { viewModel.updatePrivacyHideProfits(!state.prefs.privacyHideProfits) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = if (state.prefs.privacyHideProfits) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = tr("إخفاء الأرباح", "Toggle Privacy"),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        TextButton(
                            onClick = { onNavigate(AppRoutes.REPORTS) },
                            contentPadding = TinyButtonPadding,
                            modifier = Modifier.defaultMinSize(minWidth = 1.dp, minHeight = 32.dp)
                        ) {
                            Text(tr("التقرير الكامل", "Full Report"), style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                        }
                    }
                }

                TabRow(selectedTabIndex = analyticsTab) {
                    Tab(selected = analyticsTab == 0, onClick = { analyticsTab = 0 }, text = { Text(tr("الإيرادات", "Revenue"), maxLines = 1, softWrap = false) })
                    Tab(selected = analyticsTab == 1, onClick = { analyticsTab = 1 }, text = { Text(tr("توزيع الباقات", "Packages"), maxLines = 1, softWrap = false) })
                }

                Spacer(modifier = Modifier.height(8.dp))

                if (analyticsTab == 0) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            0 to tr("يومي", "Daily"),
                            1 to tr("أسبوعي", "Weekly"),
                            2 to tr("شهري", "Monthly")
                        ).forEach { (idx, label) ->
                            FilterChip(selected = revPeriod == idx, onClick = { revPeriod = idx }, label = { Text(label, maxLines = 1, softWrap = false) })
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    val periodRevenue = when (revPeriod) {
                        0 -> kpis.todayRevenue
                        1 -> kpis.weekRevenue
                        else -> kpis.monthRevenue
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = tr("بعد التسوية #$settledCount", "Post-Settlement #$settledCount"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = maskMoney(periodRevenue),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.ExtraBold,
                                color = EmeraldSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = tr("الصندوق: ${maskMoney(kpis.expectedCashboxBalance, true)}", "Cashbox: ${maskMoney(kpis.expectedCashboxBalance, true)}"),
                                style = MaterialTheme.typography.labelMedium,
                                color = CyanPrimary,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false
                            )
                            Text(
                                text = tr("صافي الربح: ${maskMoney(kpis.netProfit, true)}", "Net: ${maskMoney(kpis.netProfit, true)}"),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (kpis.netProfit >= 0) EmeraldSecondary else CoralDanger,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = AmberWarning.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth().clickable { onJumpToSubscribersFilter(SubscriberFilter.WITH_DEBT) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = tr(
                                    "+ ${maskMoney(kpis.deferredRevenue)} آجل (دين) — يدخل الإيرادات عند التسديد",
                                    "+ ${maskMoney(kpis.deferredRevenue)} deferred debt — counted upon payment"
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = AmberWarning
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(tr("أمس: ${maskMoney(kpis.yesterdayRevenue, true)}", "Yesterday: ${maskMoney(kpis.yesterdayRevenue, true)}"), style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                        Text(tr("المصاريف: ${maskMoney(kpis.expensesTotal, true)}", "Expenses: ${maskMoney(kpis.expensesTotal, true)}"), style = MaterialTheme.typography.labelSmall, color = CoralDanger, maxLines = 1, softWrap = false)
                        Text(tr("المخزون: ${maskMoney(kpis.inventoryStockValue, true)}", "Stock: ${maskMoney(kpis.inventoryStockValue, true)}"), style = MaterialTheme.typography.labelSmall, color = CyanPrimary, maxLines = 1, softWrap = false)
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            0 to tr("اليوم", "Today"),
                            1 to tr("أمس", "Yesterday"),
                            2 to tr("الأسبوع", "Week"),
                            3 to tr("الشهر", "Month")
                        ).forEach { (idx, label) ->
                            FilterChip(selected = pkgTimeframe == idx, onClick = { pkgTimeframe = idx }, label = { Text(label, maxLines = 1, softWrap = false) })
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    if (kpis.packageDistribution.isEmpty()) {
                        Text(tr("لا توجد باقات مسجلة بعد.", "No packages configured."), style = MaterialTheme.typography.bodySmall)
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            kpis.packageDistribution.forEach { stat ->
                                val share = (stat.subscriberCount.toFloat() / totalSub).coerceIn(0f, 1f)
                                Column {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text("${stat.pkg.name} (${stat.subscriberCount})", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            tr("ربح: ${maskMoney(stat.estimatedProfit, true)}", "Profit: ${maskMoney(stat.estimatedProfit, true)}"),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = EmeraldSecondary,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    LinearProgressIndicator(
                                        progress = { share },
                                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50))
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 5. Recent Activity Feed (Relative time + type + actor pill)
        item {
            SectionHeader(
                title = tr("آخر النشاطات والحركات", "Recent Activity"),
                actionLabel = tr("أرشيف الوصولات", "Receipts"),
                onActionClick = { onNavigate(AppRoutes.RECEIPT_ARCHIVE) }
            )
        }

        if (state.transactions.isEmpty()) {
            item {
                ErpCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = tr("لا توجد حركات مالية مسجلة بعد.", "No recent transactions yet."),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            items(state.transactions.take(6), key = { it.id }) { tx ->
                val rel = formatRelativeTime(tx.occurredAtMillis, isArabic)
                ErpCard(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(11.dp),
                    onClick = { onNavigate(AppRoutes.RECEIPT_ARCHIVE) }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Filled.Receipt, contentDescription = tx.title, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = tx.subscriberName?.ifBlank { null } ?: tx.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                StatusPill(text = tx.type, color = CyanPrimary)
                                Text(rel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.CenterVertically), maxLines = 1)
                                StatusPill(text = tr("الموظف: ${tx.actorName}", "By: ${tx.actorName}"), color = VioletTertiary)
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = maskMoney(tx.amount, compact = true),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (tx.cancelled) MaterialTheme.colorScheme.onSurfaceVariant else EmeraldSecondary,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}
