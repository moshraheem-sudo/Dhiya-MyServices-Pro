package com.example.viewmodel

import com.example.core.preferences.UserUiPreferences
import com.example.data.model.AppNotification
import com.example.data.model.Company
import com.example.data.model.DeletedSubscriberDebt
import com.example.data.model.FieldTask
import com.example.data.model.FinancialTransaction
import com.example.data.model.InventoryItem
import com.example.data.model.MessageLog
import com.example.data.model.NetworkDevice
import com.example.data.model.PortalSettings
import com.example.data.model.RecurringExpense
import com.example.data.model.RegisteredDevice
import com.example.data.model.SaleRecord
import com.example.data.model.ScratchCard
import com.example.data.model.ServicePackage
import com.example.data.model.SettlementRecord
import com.example.data.model.StockMovement
import com.example.data.model.Subscriber
import com.example.data.model.TeamMember
import com.example.data.model.UserAccount
import com.example.noc.engine.RemoteDeviceMapping
import com.example.noc.model.NocSnapshot
import com.example.noc.model.OutageStatus
import com.example.noc.model.PppoeSessionStatus

/** Phase 7C.2-E.3-C.2: one explicit node -> remote device mapping row. */
data class RemoteDeviceMappingEntry(
    val nodeId: String,
    val mapping: RemoteDeviceMapping
)

enum class SubscriberFilter(val labelAr: String, val labelEn: String) {
    ALL("الكل", "All"),
    ACTIVE("نشط", "Active"),
    EXPIRING("قارب الانتهاء", "Expiring Soon"),
    EXPIRED("منتهي", "Expired"),
    ONLINE("متصل", "Online"),
    OFFLINE("غير متصل", "Offline"),
    WITHOUT_INTERNET("بدون إنترنت", "No Internet"),
    WITH_DEBT("عليه دين", "Has Debt"),
    WITH_CREDIT("رصيد دائن", "Has Credit"),
    NEGLECTED("مهمل", "Neglected"),
    DISABLED("معطّل", "Disabled"),
    SUSPENDED("موقوف", "Suspended"),
    INACTIVE("غير مفعّل", "Inactive"),
    TELEGRAM_LINKED("مرتبط تلغرام", "Telegram"),
    FREE_TRIAL("يوزرات فري", "Free Trial")
}

enum class SubscriberSort(val labelAr: String, val labelEn: String) {
    EXPIRY_DATE("تاريخ الانتهاء", "Expiry Date"),
    REMAINING_DAYS("الأيام المتبقية", "Remaining Days"),
    NAME("الاسم", "Name"),
    USERNAME("اسم المستخدم", "Username"),
    PACKAGE("الباقة", "Package"),
    PHONE("الهاتف", "Phone"),
    DEBT("مبلغ الدين", "Debt Amount"),
    USAGE("الاستهلاك", "Data Usage"),
    PRICE("السعر", "Price")
}

enum class ReportTimeRange(val labelAr: String, val labelEn: String, val days: Long?) {
    TODAY("اليوم", "Today", 1L),
    YESTERDAY("أمس", "Yesterday", 2L),
    LAST_7("آخر 7 أيام", "Last 7 Days", 7L),
    THIS_WEEK("هذا الأسبوع", "This Week", 7L),
    THIS_MONTH("هذا الشهر", "This Month", 30L),
    LAST_30("آخر 30 يوم", "Last 30 Days", 30L),
    LAST_3_MONTHS("آخر 3 أشهر", "Last 3 Months", 90L),
    LAST_6_MONTHS("آخر 6 أشهر", "Last 6 Months", 180L),
    THIS_YEAR("هذه السنة", "This Year", 365L),
    ALL_TIME("كل الفترات", "All Time", null),
    CUSTOM("فترة مخصصة", "Custom Range", null)
}

data class RolePermissions(
    val activeRole: String = "OWNER",
    val canViewFinancials: Boolean = true,
    val canManageFinance: Boolean = true,
    val canSettleCashbox: Boolean = true,
    val canManageTeam: Boolean = true,
    val canDeleteSubscribers: Boolean = true,
    val canManageCompanySettings: Boolean = true,
    val canAddExpenses: Boolean = true,
    val canManageInventory: Boolean = true,
    val canManageSalesAndInventory: Boolean = true,
    val canRenewSubscribers: Boolean = true,
    val canAddSubscribers: Boolean = true,
    val canCollectDebt: Boolean = true,
    val canManageNocTopology: Boolean = true,
    val canRunNetworkProbes: Boolean = true,
    val canManageFieldTasks: Boolean = true,
    val canManageBackups: Boolean = true,
    val readOnlyNetworkEnforced: Boolean = true,
    val isClientSideOnly: Boolean = true
)

data class PackageDistributionStat(
    val pkg: ServicePackage,
    val subscriberCount: Int,
    val estimatedRevenue: Double,
    val estimatedProfit: Double,
    val realizedRevenue: Double,
    val realizedProfit: Double
)

data class DashboardKpis(
    val totalSubscribers: Int = 0,
    val activeCount: Int = 0,
    val expiringCount: Int = 0,
    val expiredCount: Int = 0,
    val onlineCount: Int = 0,
    val withoutInternetCount: Int = 0,
    val neglectedCount: Int = 0,
    val disabledSuspendedCount: Int = 0,
    val freeTrialCount: Int = 0,
    val debtorsCount: Int = 0,
    val totalSubscriberDebt: Double = 0.0,
    val totalDeletedDebt: Double = 0.0,
    val totalManagerDebt: Double = 0.0,
    val managerBalanceTotal: Double = 0.0,
    val managerPointsTotal: Long = 0L,
    val totalCredits: Double = 0.0,
    val todayRevenue: Double = 0.0,
    val yesterdayRevenue: Double = 0.0,
    val weekRevenue: Double = 0.0,
    val monthRevenue: Double = 0.0,
    val activationsCount: Int = 0,
    val extensionsCount: Int = 0,
    val totalSalesRevenue: Double = 0.0,
    val cashCollectedRevenue: Double = 0.0,
    val deferredRevenue: Double = 0.0,
    val packagesCostTotal: Double = 0.0,
    val expensesTotal: Double = 0.0,
    val netProfit: Double = 0.0,
    val openingCashbox: Double = 0.0,
    val expectedCashboxBalance: Double = 0.0,
    val inventoryStockValue: Double = 0.0,
    val onlineDevicesCount: Int = 0,
    val offlineDevicesCount: Int = 0,
    val alertDevicesCount: Int = 0,
    val packageDistribution: List<PackageDistributionStat> = emptyList()
)

data class MainErpUiState(
    val isLoading: Boolean = true,
    val isGuestMode: Boolean = false,
    val userAccount: UserAccount? = null,
    val registeredDevices: List<RegisteredDevice> = emptyList(),
    val companies: List<Company> = emptyList(),
    val activeCompany: Company? = null,
    val prefs: UserUiPreferences = UserUiPreferences(),
    val rolePermissions: RolePermissions = RolePermissions(),
    val packages: List<ServicePackage> = emptyList(),
    val subscribers: List<Subscriber> = emptyList(),
    val cards: List<ScratchCard> = emptyList(),
    val networkDevices: List<NetworkDevice> = emptyList(),
    val portalSettings: PortalSettings = PortalSettings(),
    val notifications: List<AppNotification> = emptyList(),
    val messageLogs: List<MessageLog> = emptyList(),
    val transactions: List<FinancialTransaction> = emptyList(),
    val recurringExpenses: List<RecurringExpense> = emptyList(),
    val settlements: List<SettlementRecord> = emptyList(),
    val deletedDebts: List<DeletedSubscriberDebt> = emptyList(),
    val inventoryItems: List<InventoryItem> = emptyList(),
    val sales: List<SaleRecord> = emptyList(),
    val stockMovements: List<StockMovement> = emptyList(),
    val teamMembers: List<TeamMember> = emptyList(),
    val fieldTasks: List<FieldTask> = emptyList(),
    val activationRequests: List<com.example.data.model.ActivationRequest> = emptyList(),
    val kpis: DashboardKpis = DashboardKpis(),
    val unreadNotificationsCount: Int = 0,
    val selectedSubscriberFilter: SubscriberFilter = SubscriberFilter.ALL,
    /** Phase 7C.2-E.3-C.2: explicit remote device mappings in scope for the
     *  active company (empty by default; never auto-derived). */
    val remoteDeviceMappings: List<RemoteDeviceMappingEntry> = emptyList(),
    /** Phase 7C.2-E.3-C.1: bumped by external jumps (hub/dashboard/search) so the
     * subscribers screen resets its local search/package/manager/page state and
     * can never show a stale filtered-empty list for the scoped company. */
    val subscriberListResetKey: Int = 0,
    val snackbarMessage: String? = null,
    val errorMessage: String? = null,
    val probeResults: Map<String, String> = emptyMap(),
    val probingDeviceId: String? = null,
    val noc: NocSnapshot = NocSnapshot(),
    /** Phase 7B.5: result of the explicit one-shot CPE/ONT device-info fetch (never contains secrets). */
    val cpeFetch: com.example.noc.engine.CpeFetchResult = com.example.noc.engine.CpeFetchResult(),
    /** Phase 7C.1: operator relay heartbeat status (never contains the gateway token). */
    val relayConnState: com.example.noc.transport.RelayConnState = com.example.noc.transport.RelayConnState.UNSUPPORTED,
    val relayLastHeartbeatMs: Long = 0L,
    val relayTokenExpiresAtMs: Long = 0L,
    val relayConsecutiveFailures: Int = 0
) {
    fun buildAiCompanyContext(): String {
        val compName = if (prefs.allCompaniesCombined) {
            "جميع الشركات (${companies.size})"
        } else {
            activeCompany?.name ?: "لم يتم تحديد شركة"
        }
        val activeSessions = noc.sessions.count { it.status == PppoeSessionStatus.ACTIVE }
        val openOutages = noc.outages.count { it.status != OutageStatus.RESOLVED }
        return buildString {
            appendLine("الشركة النشطة: $compName | الدور النشط: ${rolePermissions.activeRole}")
            appendLine("إجمالي المشتركين: ${kpis.totalSubscribers} (نشط: ${kpis.activeCount}, قارب الانتهاء: ${kpis.expiringCount}, منتهي: ${kpis.expiredCount}, متصل الآن: ${kpis.onlineCount})")
            appendLine("ديون المشتركين: ${kpis.totalSubscriberDebt.toLong()} د.ع (${kpis.debtorsCount} مدين) | ديون المحذوفين: ${kpis.totalDeletedDebt.toLong()} د.ع | ديون المدراء: ${kpis.totalManagerDebt.toLong()} د.ع")
            appendLine("إجمالي المبيعات: ${kpis.totalSalesRevenue.toLong()} د.ع | النقدي: ${kpis.cashCollectedRevenue.toLong()} د.ع | المصاريف: ${kpis.expensesTotal.toLong()} د.ع | كلفة الباقات: ${kpis.packagesCostTotal.toLong()} د.ع | صافي الربح: ${kpis.netProfit.toLong()} د.ع")
            appendLine("الأجهزة: متصل ${kpis.onlineDevicesCount} / منقطع ${kpis.offlineDevicesCount} / تنبيهات ${kpis.alertDevicesCount}")
            appendLine("مركز الشبكة NOC: مواقع ${noc.sites.size} | سكترات ${noc.sectors.size} | جلسات PPPoE نشطة $activeSessions | أعطال مفتوحة $openOutages")
            appendLine("قيمة المخزون: ${kpis.inventoryStockValue.toLong()} د.ع | المهام الميدانية المفتوحة: ${fieldTasks.count { it.status == "NEW" || it.status == "IN_PROGRESS" }}")
        }
    }
}
