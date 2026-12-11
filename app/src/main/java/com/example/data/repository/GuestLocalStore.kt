package com.example.data.repository

import android.os.Build
import com.example.core.utils.todayKey
import com.example.data.model.AppNotification
import com.example.data.model.CardStatus
import com.example.data.model.Company
import com.example.data.model.DeletedSubscriberDebt
import com.example.data.model.DeviceCategory
import com.example.data.model.DeviceVendor
import com.example.data.model.ExpenseCategory
import com.example.data.model.FieldTask
import com.example.data.model.FinancialTransaction
import com.example.data.model.InventoryItem
import com.example.data.model.MessageChannel
import com.example.data.model.MessageLog
import com.example.data.model.MovementType
import com.example.data.model.NetworkDevice
import com.example.data.model.NotificationCategory
import com.example.data.model.PaymentMode
import com.example.data.model.PortalSettings
import com.example.data.model.ProviderType
import com.example.data.model.RecurrenceFrequency
import com.example.data.model.RecurringExpense
import com.example.data.model.RegisteredDevice
import com.example.data.model.SaleRecord
import com.example.data.model.ScratchCard
import com.example.data.model.ServicePackage
import com.example.data.model.SettlementRecord
import com.example.data.model.StockMovement
import com.example.data.model.Subscriber
import com.example.data.model.SubscriberStatus
import com.example.data.model.SubscriptionStatus
import com.example.data.model.TaskPriority
import com.example.data.model.TaskStatus
import com.example.data.model.TaskType
import com.example.data.model.TeamMember
import com.example.data.model.TeamRole
import com.example.data.model.TransactionType
import com.example.data.model.UserAccount
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

data class GuestSnapshot(
    val account: UserAccount,
    val devices: List<RegisteredDevice>,
    val companies: List<Company>,
    val packages: List<ServicePackage>,
    val subscribers: List<Subscriber>,
    val cards: List<ScratchCard>,
    val networkDevices: List<NetworkDevice>,
    val portalSettings: List<PortalSettings>,
    val notifications: List<AppNotification>,
    val messageLogs: List<MessageLog>,
    val transactions: List<FinancialTransaction>,
    val recurringExpenses: List<RecurringExpense>,
    val settlements: List<SettlementRecord>,
    val deletedDebts: List<DeletedSubscriberDebt>,
    val inventoryItems: List<InventoryItem>,
    val sales: List<SaleRecord>,
    val stockMovements: List<StockMovement>,
    val teamMembers: List<TeamMember>,
    val fieldTasks: List<FieldTask>
)

/**
 * Full in-memory ERP state store for Guest / Developer Emulator preview mode.
 * Requires zero Google Auth or Firebase network setup while keeping all 18 ERP modules interactive.
 */
class GuestLocalStore {
    private val uid = "guest_developer"
    val state = MutableStateFlow(createInitialSeed())

    private fun newId(): String = UUID.randomUUID().toString().take(12)

    private fun createInitialSeed(): GuestSnapshot {
        val now = System.currentTimeMillis()
        val comp1 = "comp_noor"
        val comp2 = "comp_dijla"
        val pkg1 = "pkg_eco"
        val pkg2 = "pkg_plus"
        val pkg3 = "pkg_biz"
        val mgr1 = "team_karrar"
        val emp1 = "team_hussein"
        val sub1 = "sub_ali"
        val sub2 = "sub_mustafa"
        val sub3 = "sub_sara"
        val sub4 = "sub_zainab"
        val item1 = "inv_router"
        val item2 = "inv_lhg"

        return GuestSnapshot(
            account = UserAccount(
                id = uid,
                userId = uid,
                displayName = "ضيف مطور (المحاكي)",
                email = "guest-dev@myservices.local",
                planType = "PRO_PREVIEW",
                trialDaysLeft = 30L,
                subscriptionStatus = SubscriptionStatus.ACTIVE.name,
                extraSeats = 5L,
                aiDailyCount = 0L,
                aiLastResetDay = todayKey(),
                aiConsentAccepted = true
            ),
            devices = listOf(
                RegisteredDevice(
                    id = "dev_emu",
                    userId = uid,
                    deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".take(80),
                    model = Build.MODEL,
                    currentDevice = true,
                    lastActiveText = "الآن (جلسة ضيف)"
                )
            ),
            companies = listOf(
                Company(
                    id = comp1, userId = uid, name = "شركة النور للإنترنت والألياف",
                    providerType = ProviderType.SAS4.name, subscriptionStatus = SubscriptionStatus.ACTIVE.name,
                    agentCode = "NOOR-2026", portalEnabled = true, whatsappConnected = true,
                    cashboxOpeningBalance = 250000.0, networkName = "Al-Noor Fiber Net",
                    portalBio = "أسرع خدمة إنترنت ألياف ضوئية FTTH بدعم فني 24/7",
                    supportPhone = "07701234567", whatsappNumber = "+9647701234567", telegramHandle = "@alnoor_isp"
                ),
                Company(
                    id = comp2, userId = uid, name = "أبراج دجلة اللاسلكية",
                    providerType = ProviderType.MIKROTIK.name, subscriptionStatus = SubscriptionStatus.ACTIVE.name,
                    agentCode = "DIJLA-99", portalEnabled = true, whatsappConnected = false,
                    cashboxOpeningBalance = 120000.0, networkName = "Dijla Wireless",
                    supportPhone = "07801112233"
                )
            ),
            packages = listOf(
                ServicePackage(id = pkg1, userId = uid, companyId = comp1, name = "Economic 35Mbps", providerType = ProviderType.SAS4.name, speedMbps = 35L, durationDays = 30L, purchaseCost = 15000.0, sellingPrice = 30000.0, subManagerPrice = 22000.0, portalVisible = true, sortOrder = 1L, portalDescription = "باقة منزلية مستقرة"),
                ServicePackage(id = pkg2, userId = uid, companyId = comp1, name = "Fiber Plus 75Mbps", providerType = ProviderType.SAS4.name, speedMbps = 75L, durationDays = 30L, purchaseCost = 22000.0, sellingPrice = 45000.0, subManagerPrice = 34000.0, portalVisible = true, sortOrder = 2L, portalDescription = "مثالية للألعاب والبث 4K"),
                ServicePackage(id = pkg3, userId = uid, companyId = comp1, name = "Business Pro 150Mbps", providerType = ProviderType.NATIONAL_FTTH.name, speedMbps = 150L, durationDays = 30L, purchaseCost = 38000.0, sellingPrice = 75000.0, subManagerPrice = 58000.0, portalVisible = true, sortOrder = 3L, portalDescription = "سرعة فائقة للشركات"),
                ServicePackage(id = "pkg_w30", userId = uid, companyId = comp2, name = "Wireless 30M", providerType = ProviderType.MIKROTIK.name, speedMbps = 30L, durationDays = 30L, purchaseCost = 14000.0, sellingPrice = 28000.0, subManagerPrice = 20000.0, portalVisible = true, sortOrder = 1L)
            ),
            teamMembers = listOf(
                TeamMember(id = mgr1, userId = uid, companyId = comp1, name = "كرار العلي", role = TeamRole.SUB_MANAGER.name, phone = "07712223344", active = true, balance = 320000.0, debt = 45000.0, points = 120L, cashLimit = 2000000.0, debtLimit = 500000.0, canManageSubscribers = true, canRenew = true, canCollectDebt = true, canViewReports = true, telegramHandle = "@karrar_mgr"),
                TeamMember(id = emp1, userId = uid, companyId = comp1, name = "حسين الفني", role = TeamRole.EMPLOYEE.name, phone = "07809998877", active = true, balance = 0.0, debt = 50000.0, points = 40L, cashLimit = 500000.0, debtLimit = 150000.0, restrictionsEnabled = true, canManageSubscribers = true, canRenew = true, canCollectDebt = true, salaryAmount = 650000.0, supervisorName = "كرار العلي")
            ),
            subscribers = listOf(
                Subscriber(id = sub1, userId = uid, companyId = comp1, fullName = "علي حسين الجبوري", username = "ali_ftth", phone = "07705551122", packageId = pkg2, packageName = "Fiber Plus 75Mbps", status = SubscriberStatus.ACTIVE.name, online = true, telegramLinked = true, creditBalance = 15000.0, packagePrice = 45000.0, remainingDays = 22L, expiryDateMillis = now + 22L * 86_400_000L, downloadGb = 184.5, uploadGb = 41.2, managerId = mgr1, managerName = "كرار العلي", area = "حي الجامعة", ipAddress = "10.20.4.15", macAddress = "A4:2B:8C:11:90:FE", sessionDurationText = "14س 22د", lastSeenText = "متصل الآن", deviceModel = "Huawei HG8245H", sector = "OLT-East-01", ponPort = "PON 0/1/3", latitude = 33.3152, longitude = 44.3661),
                Subscriber(id = sub2, userId = uid, companyId = comp1, fullName = "مصطفى كريم السعدي", username = "mustafa_net", phone = "07803334455", packageId = pkg1, packageName = "Economic 35Mbps", status = SubscriberStatus.EXPIRING.name, online = true, debtAmount = 30000.0, packagePrice = 30000.0, remainingDays = 2L, expiryDateMillis = now + 2L * 86_400_000L, downloadGb = 96.0, uploadGb = 18.4, managerId = mgr1, managerName = "كرار العلي", area = "حي الخضراء", ipAddress = "10.20.4.42", macAddress = "C8:3A:35:44:21:0B", sessionDurationText = "4س 10د", lastSeenText = "متصل الآن", deviceModel = "Ubiquiti LiteBeam M5", sector = "Tower-North-S2"),
                Subscriber(id = sub3, userId = uid, companyId = comp1, fullName = "سارة محمد العبيدي", username = "sara_pro", phone = "07718889900", packageId = pkg3, packageName = "Business Pro 150Mbps", status = SubscriberStatus.EXPIRED.name, online = false, debtAmount = 75000.0, fixedPrice = 70000.0, packagePrice = 75000.0, remainingDays = 0L, expiryDateMillis = now - 2L * 86_400_000L, downloadGb = 412.8, uploadGb = 92.1, area = "المنصور", ipAddress = "10.20.8.19", macAddress = "D4:6E:0E:77:12:CA", lastSeenText = "منذ يومين", deviceModel = "ZTE F660", sector = "OLT-West-02", ponPort = "PON 0/2/1"),
                Subscriber(id = sub4, userId = uid, companyId = comp1, fullName = "زينب طارق الموسوي", username = "zainab_home", phone = "07724445566", packageId = pkg1, packageName = "Economic 35Mbps", status = SubscriberStatus.ACTIVE.name, online = true, withoutInternet = true, packagePrice = 30000.0, remainingDays = 15L, expiryDateMillis = now + 15L * 86_400_000L, downloadGb = 44.2, uploadGb = 9.0, area = "الكرادة", ipAddress = "10.20.5.88", macAddress = "50:C7:BF:22:31:99", sessionDurationText = "1س 05د", lastSeenText = "متصل الآن", deviceModel = "TP-Link Archer C6"),
                Subscriber(id = "sub_trial1", userId = uid, companyId = comp1, fullName = "أحمد سلام التجريبي", username = "ahmed_free7", phone = "07731112233", packageId = pkg1, packageName = "تجريبي 7 أيام", status = SubscriberStatus.ACTIVE.name, online = true, packagePrice = 0.0, remainingDays = 5L, expiryDateMillis = now + 5L * 86_400_000L, downloadGb = 12.4, uploadGb = 2.1, area = "زيونة", ipAddress = "10.20.6.11", lastSeenText = "متصل الآن", notes = "[FREE_TRIAL] حساب تجريبي 7 أيام"),
                Subscriber(id = "sub_hasan", userId = uid, companyId = comp2, fullName = "حسن فاضل الدليمي", username = "hasan_w", phone = "07817778899", packageId = "pkg_w30", packageName = "Wireless 30M", status = SubscriberStatus.ACTIVE.name, online = true, packagePrice = 28000.0, remainingDays = 19L, expiryDateMillis = now + 19L * 86_400_000L, downloadGb = 62.0, uploadGb = 12.0, area = "الأعظمية", ipAddress = "172.16.10.12", macAddress = "00:15:6D:33:44:55", deviceModel = "MikroTik LHG5")
            ),
            networkDevices = listOf(
                NetworkDevice(id = "dev_olt1", userId = uid, companyId = comp1, name = "OLT Huawei MA5608T - Main", vendor = DeviceVendor.HUAWEI.name, category = DeviceCategory.FIBER_OLT.name, ipAddress = "192.168.88.10", macAddress = "48:FD:8E:11:22:33", online = true, signalDbm = -45L, ccqPercent = 99L, lanSpeedMbps = 1000L, opticalRxDbm = -16.4, temperatureC = 44.5, sector = "Core-Room", ponPort = "All-PON", lanStatus = "Up 1Gbps", lastCheckedText = "منذ 5 دقائق"),
                NetworkDevice(id = "dev_cpe2", userId = uid, companyId = comp1, name = "LiteBeam-Mustafa-S2", vendor = DeviceVendor.UBIQUITI.name, category = DeviceCategory.WIRELESS.name, ipAddress = "10.20.4.42", macAddress = "C8:3A:35:44:21:0B", online = true, signalDbm = -79L, ccqPercent = 68L, lanSpeedMbps = 100L, opticalRxDbm = -20.0, temperatureC = 48.0, subscriberId = sub2, subscriberName = "مصطفى كريم السعدي", sector = "Tower-North-S2", lanStatus = "100Mbps Full", lastCheckedText = "منذ 10 دقائق", alertMessage = "إشارة ضعيفة (-79 dBm) وجودة ربط منخفضة (68%)")
            ),
            inventoryItems = listOf(
                InventoryItem(id = item1, userId = uid, companyId = comp1, name = "راوتر TP-Link Archer C6", sku = "TPL-C6", unit = "قطعة", sellingPrice = 55000.0, unitCost = 40000.0, averageCost = 40000.0, quantity = 12L, damagedQuantity = 0L, faultyQuantity = 1L),
                InventoryItem(id = item2, userId = uid, companyId = comp1, name = "جهاز MikroTik LHG 5", sku = "MT-LHG5", unit = "قطعة", sellingPrice = 95000.0, unitCost = 74000.0, averageCost = 74000.0, quantity = 6L, damagedQuantity = 1L, faultyQuantity = 0L)
            ),
            cards = listOf(
                ScratchCard(id = "crd1", userId = uid, companyId = comp1, series = "NR-2026", serialNumber = "NR-100045", pinCode = "84920144", packageId = pkg1, packageName = "Economic 35Mbps", cost = 15000.0, status = CardStatus.UNUSED.name),
                ScratchCard(id = "crd2", userId = uid, companyId = comp1, series = "NR-2026", serialNumber = "NR-100046", pinCode = "55209183", packageId = pkg2, packageName = "Fiber Plus 75Mbps", cost = 22000.0, status = CardStatus.UNUSED.name, assignedManagerId = mgr1, assignedManagerName = "كرار العلي")
            ),
            recurringExpenses = listOf(
                RecurringExpense(id = "rec1", userId = uid, companyId = comp1, title = "إيجار موقع البرج الرئيسي", category = ExpenseCategory.RENT.name, amount = 300000.0, frequency = RecurrenceFrequency.MONTHLY.name, autoAdd = false, paused = false, nextDueMillis = now + 3L * 86_400_000L)
            ),
            fieldTasks = listOf(
                FieldTask(id = "tsk1", userId = uid, companyId = comp1, title = "فحص توجيه نانو مصطفى كريم", taskType = TaskType.MAINTENANCE.name, priority = TaskPriority.HIGH.name, status = TaskStatus.NEW.name, description = "انخفاض CCQ إلى 68% ويحتاج إعادة توجيه", subscriberId = sub2, subscriberName = "مصطفى كريم السعدي", assigneeId = emp1, assigneeName = "حسين الفني"),
                FieldTask(id = "act_req_1", userId = uid, companyId = comp1, title = "طلب تفعيل: مرتضى جاسم الخفاجي", taskType = TaskType.INSTALLATION.name, priority = TaskPriority.HIGH.name, status = TaskStatus.NEW.name, description = "[ACT_REQ]|murtada_ftth|07719990011|$pkg2|Fiber Plus 75Mbps|تركيب جديد حي القادسية", subscriberName = "مرتضى جاسم الخفاجي", assigneeName = "كرار العلي"),
                FieldTask(id = "act_req_2", userId = uid, companyId = comp1, title = "طلب تفعيل: نور الهدى صادق", taskType = TaskType.INSTALLATION.name, priority = TaskPriority.MEDIUM.name, status = TaskStatus.NEW.name, description = "[ACT_REQ]|noor_huda|07812224433|$pkg1|Economic 35Mbps|طلب من بوابة المشترك", subscriberName = "نور الهدى صادق", assigneeName = "بوابة المشترك")
            ),
            transactions = listOf(
                FinancialTransaction(id = "tx1", userId = uid, companyId = comp1, type = TransactionType.RENEWAL.name, paymentMode = PaymentMode.CASH.name, title = "تجديد اشتراك: علي حسين الجبوري (Fiber Plus 75Mbps)", amount = 45000.0, costAmount = 22000.0, profitAmount = 23000.0, actorName = "كرار العلي", subscriberId = sub1, subscriberName = "علي حسين الجبوري", occurredAtMillis = now - 3_600_000L),
                FinancialTransaction(id = "tx2", userId = uid, companyId = comp1, type = TransactionType.ACTIVATION.name, paymentMode = PaymentMode.CASH.name, title = "تفعيل اشتراك: زينب طارق الموسوي (Economic 35Mbps)", amount = 30000.0, costAmount = 15000.0, profitAmount = 15000.0, actorName = "المدير", subscriberId = sub4, subscriberName = "زينب طارق الموسوي", occurredAtMillis = now - 7_200_000L)
            ),
            notifications = listOf(
                AppNotification(id = "not1", userId = uid, companyId = comp1, category = NotificationCategory.EXPIRING_SOON.name, title = "اشتراك قارب على الانتهاء", body = "اشتراك مصطفى كريم السعدي ينتهي خلال يومين.", read = false),
                AppNotification(id = "not2", userId = uid, companyId = comp1, category = NotificationCategory.DEVICE_ALERT.name, title = "تنبيه إشارة ضعيفة", body = "جهاز LiteBeam-Mustafa-S2 يسجل إشارة -79 dBm وجودة 68%.", read = false)
            ),
            portalSettings = listOf(
                PortalSettings(id = comp1, userId = uid, companyId = comp1, lastSubscriberLoginText = "ali_ftth · قبل 12 دقيقة")
            ),
            messageLogs = emptyList(),
            settlements = emptyList(),
            deletedDebts = emptyList(),
            sales = emptyList(),
            stockMovements = emptyList()
        )
    }

    fun acceptAiConsent() = state.update { it.copy(account = it.account.copy(aiConsentAccepted = true)) }

    fun incrementAiDailyCount() = state.update { snap ->
        val today = todayKey()
        val base = if (snap.account.aiLastResetDay == today) snap.account.aiDailyCount else 0L
        snap.copy(account = snap.account.copy(aiLastResetDay = today, aiDailyCount = base + 1L))
    }

    fun activateCode(code: String, seats: Long) {
        state.update {
            it.copy(
                account = it.account.copy(
                    planType = "PRO",
                    trialDaysLeft = 365L,
                    extraSeats = it.account.extraSeats + seats,
                    activationCode = code
                )
            )
        }
    }

    fun removeDevice(deviceId: String) = state.update { it.copy(devices = it.devices.filterNot { d -> d.id == deviceId }) }

    fun saveCompany(company: Company): String {
        val id = company.id.ifBlank { newId() }
        val saved = company.copy(
            id = id,
            userId = uid,
            agentCode = company.agentCode.ifBlank { "ISP-${newId().take(5).uppercase()}" }
        )
        state.update { snap ->
            val exists = snap.companies.any { it.id == id }
            val nextCompanies = if (exists) snap.companies.map { if (it.id == id) saved else it } else snap.companies + saved
            val nextPortals = if (snap.portalSettings.any { it.companyId == id }) snap.portalSettings
            else snap.portalSettings + PortalSettings(id = id, userId = uid, companyId = id)
            snap.copy(companies = nextCompanies, portalSettings = nextPortals)
        }
        return id
    }

    fun deleteCompany(id: String) = state.update { it.copy(companies = it.companies.filterNot { c -> c.id == id }) }

    fun savePackage(pkg: ServicePackage) {
        val id = pkg.id.ifBlank { newId() }
        val saved = pkg.copy(id = id, userId = uid)
        state.update { snap ->
            val exists = snap.packages.any { it.id == id }
            snap.copy(packages = if (exists) snap.packages.map { if (it.id == id) saved else it } else snap.packages + saved)
        }
    }

    fun deletePackage(id: String) = state.update { it.copy(packages = it.packages.filterNot { p -> p.id == id }) }

    fun saveSubscriber(sub: Subscriber, paymentMode: PaymentMode?, paidAmount: Double, purchaseCost: Double, actor: String) {
        val id = sub.id.ifBlank { newId() }
        val saved = sub.copy(id = id, userId = uid)
        state.update { snap ->
            val exists = snap.subscribers.any { it.id == id }
            val isNew = sub.id.isBlank() || !exists
            val nextSubs = if (!exists) snap.subscribers + saved else snap.subscribers.map { if (it.id == id) saved else it }
            val nextTxs = if (isNew && paymentMode != null && sub.packagePrice > 0.0) {
                val eff = saved.effectiveRenewalPrice(saved.packagePrice)
                val tx = FinancialTransaction(
                    id = newId(), userId = uid, companyId = saved.companyId,
                    type = TransactionType.ACTIVATION.name, paymentMode = paymentMode.name,
                    title = "تفعيل اشتراك: ${saved.fullName} (${saved.packageName})",
                    amount = paidAmount, costAmount = purchaseCost, profitAmount = eff - purchaseCost,
                    actorName = actor, subscriberId = id, subscriberName = saved.fullName
                )
                listOf(tx) + snap.transactions
            } else snap.transactions
            snap.copy(subscribers = nextSubs, transactions = nextTxs)
        }
    }

    fun renewSubscriber(sub: Subscriber, pkg: ServicePackage, mode: PaymentMode, paid: Double, afterExpiry: Boolean, cardId: String?, actor: String) {
        val eff = sub.effectiveRenewalPrice(pkg.sellingPrice)
        var actualPaid = paid.coerceAtLeast(0.0)
        var newCredit = sub.creditBalance
        var addedDebt = 0.0
        when (mode) {
            PaymentMode.CASH -> actualPaid = eff
            PaymentMode.CREDIT -> { actualPaid = 0.0; addedDebt = eff }
            PaymentMode.PARTIAL -> { actualPaid = paid.coerceIn(0.0, eff); addedDebt = (eff - actualPaid).coerceAtLeast(0.0) }
            PaymentMode.BALANCE -> {
                val used = eff.coerceAtMost(sub.creditBalance)
                newCredit = (sub.creditBalance - used).coerceAtLeast(0.0)
                addedDebt = (eff - used).coerceAtLeast(0.0)
                actualPaid = used
            }
            PaymentMode.CARD -> actualPaid = eff
        }
        val now = System.currentTimeMillis()
        val base = if (afterExpiry && sub.expiryDateMillis > now) sub.expiryDateMillis else now
        val newExp = base + pkg.durationDays * 86_400_000L
        val updated = sub.copy(
            packageId = pkg.id, packageName = pkg.name, packagePrice = pkg.sellingPrice,
            status = SubscriberStatus.ACTIVE.name, online = true, withoutInternet = false,
            debtAmount = sub.debtAmount + addedDebt, creditBalance = newCredit,
            expiryDateMillis = newExp, remainingDays = ((newExp - now) / 86_400_000L).coerceAtLeast(0L)
        )
        val tx = FinancialTransaction(
            id = newId(), userId = uid, companyId = sub.companyId,
            type = TransactionType.RENEWAL.name, paymentMode = mode.name,
            title = "تجديد اشتراك: ${sub.fullName} (${pkg.name})",
            amount = actualPaid, costAmount = pkg.purchaseCost, profitAmount = eff - pkg.purchaseCost,
            actorName = actor, subscriberId = sub.id, subscriberName = sub.fullName
        )
        state.update { snap ->
            snap.copy(
                subscribers = snap.subscribers.map { if (it.id == sub.id) updated else it },
                cards = if (!cardId.isNullOrBlank()) snap.cards.map {
                    if (it.id == cardId) it.copy(status = CardStatus.USED.name, usedBySubscriberId = sub.id, usedBySubscriberName = sub.fullName) else it
                } else snap.cards,
                transactions = listOf(tx) + snap.transactions
            )
        }
    }

    fun extendSubscriber(sub: Subscriber, days: Long, fee: Double, actor: String) {
        val now = System.currentTimeMillis()
        val newExp = maxOf(sub.expiryDateMillis, now) + days * 86_400_000L
        val updated = sub.copy(
            status = SubscriberStatus.ACTIVE.name, expiryDateMillis = newExp,
            remainingDays = ((newExp - now) / 86_400_000L).coerceAtLeast(0L)
        )
        val tx = FinancialTransaction(
            id = newId(), userId = uid, companyId = sub.companyId,
            type = TransactionType.EXTENSION.name, paymentMode = PaymentMode.CASH.name,
            title = "تمديد اشتراك $days يوم: ${sub.fullName}",
            amount = fee, profitAmount = fee, actorName = actor, subscriberId = sub.id, subscriberName = sub.fullName
        )
        state.update { it.copy(subscribers = it.subscribers.map { s -> if (s.id == sub.id) updated else s }, transactions = listOf(tx) + it.transactions) }
    }

    fun payOrDebtOrCredit(sub: Subscriber, amount: Double, isAddDebt: Boolean, isAddCredit: Boolean, actor: String, notes: String?) {
        var newDebt = sub.debtAmount
        var newCredit = sub.creditBalance
        val type: TransactionType
        val title: String
        when {
            isAddDebt -> { newDebt += amount; type = TransactionType.DEBT_ADD; title = "إضافة دين على: ${sub.fullName}" }
            isAddCredit -> { newCredit += amount; type = TransactionType.CREDIT_ADD; title = "إضافة رصيد: ${sub.fullName}" }
            else -> {
                val paidDebt = amount.coerceAtMost(newDebt)
                newDebt = (newDebt - paidDebt).coerceAtLeast(0.0)
                newCredit += (amount - paidDebt).coerceAtLeast(0.0)
                type = TransactionType.DEBT_PAY
                title = "تسديد دين: ${sub.fullName}"
            }
        }
        val tx = FinancialTransaction(
            id = newId(), userId = uid, companyId = sub.companyId, type = type.name,
            paymentMode = if (isAddDebt) PaymentMode.CREDIT.name else PaymentMode.CASH.name,
            title = title, amount = amount, actorName = actor, subscriberId = sub.id, subscriberName = sub.fullName, notes = notes
        )
        state.update { snap ->
            snap.copy(
                subscribers = snap.subscribers.map { if (it.id == sub.id) it.copy(debtAmount = newDebt, creditBalance = newCredit) else it },
                transactions = listOf(tx) + snap.transactions
            )
        }
    }

    fun updateSubscriberStatusOrPricing(subId: String, status: SubscriberStatus?, online: Boolean?, fixedPrice: Double?, discount: Double?, lat: Double?, lng: Double?) {
        state.update { snap ->
            snap.copy(
                subscribers = snap.subscribers.map { s ->
                    if (s.id != subId) s else s.copy(
                        status = status?.name ?: s.status,
                        online = online ?: s.online,
                        fixedPrice = fixedPrice ?: s.fixedPrice,
                        discountAmount = if (fixedPrice != null && fixedPrice > 0.0) 0.0 else (discount ?: s.discountAmount),
                        latitude = lat ?: s.latitude,
                        longitude = lng ?: s.longitude
                    )
                }
            )
        }
    }

    fun deleteSubscriber(sub: Subscriber, transferDebt: Boolean): Result<Unit> {
        if (sub.debtAmount > 0.0 && !transferDebt) {
            return Result.failure(IllegalStateException("لا يمكن حذف المشترك وعليه دين (${sub.debtAmount}). قم بتسديده أو ترحيله لسجل المحذوفين."))
        }
        state.update { snap ->
            val nextArchived = if (sub.debtAmount > 0.0) {
                snap.deletedDebts + DeletedSubscriberDebt(
                    id = newId(), userId = uid, companyId = sub.companyId,
                    subscriberName = sub.fullName, username = sub.username, phone = sub.phone,
                    remainingDebt = sub.debtAmount, notes = "ترحيل تلقائي عند الحذف"
                )
            } else snap.deletedDebts
            snap.copy(subscribers = snap.subscribers.filterNot { it.id == sub.id }, deletedDebts = nextArchived)
        }
        return Result.success(Unit)
    }

    fun purchaseCards(companyId: String, pkg: ServicePackage, series: String, qty: Int, actor: String) {
        val generated = (0 until qty).map { i ->
            ScratchCard(
                id = newId(), userId = uid, companyId = companyId, series = series,
                serialNumber = "${series.uppercase()}-${(1000 + i)}", pinCode = (10000000..99999999).random().toString(),
                packageId = pkg.id, packageName = pkg.name, cost = pkg.purchaseCost, status = CardStatus.UNUSED.name
            )
        }
        val tx = FinancialTransaction(
            id = newId(), userId = uid, companyId = companyId, type = TransactionType.CARD_ORDER.name,
            paymentMode = PaymentMode.CASH.name, title = "شراء $qty كارت (${pkg.name})",
            amount = pkg.purchaseCost * qty, costAmount = pkg.purchaseCost * qty, actorName = actor
        )
        state.update { it.copy(cards = generated + it.cards, transactions = listOf(tx) + it.transactions) }
    }

    fun transferCards(cardIds: List<String>, mgrId: String, mgrName: String) {
        state.update { snap ->
            snap.copy(cards = snap.cards.map { if (it.id in cardIds) it.copy(assignedManagerId = mgrId, assignedManagerName = mgrName) else it })
        }
    }

    fun saveDevice(device: NetworkDevice) {
        val id = device.id.ifBlank { newId() }
        val saved = device.copy(id = id, userId = uid)
        state.update { snap ->
            val exists = snap.networkDevices.any { it.id == id }
            snap.copy(networkDevices = if (exists) snap.networkDevices.map { if (it.id == id) saved else it } else snap.networkDevices + saved)
        }
    }

    fun deleteDevice(id: String) = state.update { it.copy(networkDevices = it.networkDevices.filterNot { d -> d.id == id }) }

    fun addExpense(companyId: String, title: String, amount: Double, actor: String, notes: String?) {
        val tx = FinancialTransaction(
            id = newId(), userId = uid, companyId = companyId, type = TransactionType.EXPENSE.name,
            paymentMode = PaymentMode.CASH.name, title = title, amount = amount, profitAmount = -amount, actorName = actor, notes = notes
        )
        state.update { it.copy(transactions = listOf(tx) + it.transactions) }
    }

    fun cancelTx(txId: String, cancelOnly: Boolean) = state.update { snap ->
        snap.copy(
            transactions = if (cancelOnly) snap.transactions.map { if (it.id == txId) it.copy(cancelled = true) else it }
            else snap.transactions.filterNot { it.id == txId }
        )
    }

    fun payDeletedDebt(debt: DeletedSubscriberDebt, paid: Double, actor: String) {
        val tx = FinancialTransaction(
            id = newId(), userId = uid, companyId = debt.companyId, type = TransactionType.DEBT_PAY.name,
            paymentMode = PaymentMode.CASH.name, title = "تسديد دين مشترك محذوف: ${debt.subscriberName}",
            amount = paid, actorName = actor, subscriberName = debt.subscriberName
        )
        state.update { snap ->
            snap.copy(
                deletedDebts = snap.deletedDebts.map { if (it.id == debt.id) it.copy(remainingDebt = (it.remainingDebt - paid).coerceAtLeast(0.0)) else it },
                transactions = listOf(tx) + snap.transactions
            )
        }
    }

    fun saveRecurring(exp: RecurringExpense) {
        val id = exp.id.ifBlank { newId() }
        val saved = exp.copy(id = id, userId = uid)
        state.update { snap ->
            val exists = snap.recurringExpenses.any { it.id == id }
            snap.copy(recurringExpenses = if (exists) snap.recurringExpenses.map { if (it.id == id) saved else it } else snap.recurringExpenses + saved)
        }
    }

    fun processRecurring(exp: RecurringExpense, recordNow: Boolean, skip: Boolean, togglePause: Boolean, actor: String) {
        val months = enumValues<RecurrenceFrequency>().firstOrNull { it.name == exp.frequency }?.months ?: 1
        val nextDue = if (recordNow || skip) exp.nextDueMillis + months * 30L * 86_400_000L else exp.nextDueMillis
        val paused = if (togglePause) !exp.paused else exp.paused
        state.update { snap ->
            val nextTxs = if (recordNow) {
                listOf(
                    FinancialTransaction(
                        id = newId(), userId = uid, companyId = exp.companyId, type = TransactionType.RECURRING_EXPENSE.name,
                        paymentMode = PaymentMode.CASH.name, title = "مصروف ثابت: ${exp.title}", amount = exp.amount, profitAmount = -exp.amount, actorName = actor
                    )
                ) + snap.transactions
            } else snap.transactions
            snap.copy(
                recurringExpenses = snap.recurringExpenses.map { if (it.id == exp.id) it.copy(nextDueMillis = nextDue, paused = paused) else it },
                transactions = nextTxs
            )
        }
    }

    fun createSettlement(companyId: String, opening: Double, expected: Double, actual: Double, unsettledIds: List<String>, actor: String, notes: String?) {
        val sid = newId()
        val stl = SettlementRecord(
            id = sid, userId = uid, companyId = companyId, openingBalance = opening, carriedBalance = actual,
            expectedAmount = expected, actualReceived = actual, differenceAmount = actual - expected, actorName = actor, notes = notes
        )
        state.update { snap ->
            snap.copy(
                settlements = listOf(stl) + snap.settlements,
                transactions = snap.transactions.map { if (it.id in unsettledIds) it.copy(settled = true, settlementId = sid) else it },
                companies = snap.companies.map { if (it.id == companyId) it.copy(cashboxOpeningBalance = actual) else it }
            )
        }
    }

    fun cancelSettlement(stl: SettlementRecord) {
        state.update { snap ->
            snap.copy(
                settlements = snap.settlements.map { if (it.id == stl.id) it.copy(cancelled = true) else it },
                transactions = snap.transactions.map { if (it.settlementId == stl.id) it.copy(settled = false) else it }
            )
        }
    }

    fun saveInventory(item: InventoryItem) {
        val id = item.id.ifBlank { newId() }
        state.update { snap ->
            val exists = snap.inventoryItems.any { it.id == id }
            val saved = item.copy(id = id, userId = uid, averageCost = if (!exists) item.unitCost else item.averageCost)
            snap.copy(
                inventoryItems = if (!exists) snap.inventoryItems + saved else snap.inventoryItems.map { if (it.id == id) saved else it }
            )
        }
    }

    fun applyStockOp(item: InventoryItem, type: MovementType, qty: Long, unitCost: Double, refund: Double, notes: String?, actor: String): Result<Unit> {
        var newQty = item.quantity
        var newDamaged = item.damagedQuantity
        var newFaulty = item.faultyQuantity
        var newAvg = item.averageCost
        var delta = 0L
        when (type) {
            MovementType.PURCHASE -> {
                val totalVal = item.quantity * item.averageCost + qty * unitCost
                newQty += qty
                newAvg = if (newQty > 0L) totalVal / newQty else unitCost
                delta = qty
            }
            MovementType.SURPLUS -> { newQty += qty; delta = qty }
            MovementType.SHORTAGE -> {
                if (item.quantity < qty) return Result.failure(IllegalArgumentException("الكمية غير كافية"))
                newQty -= qty; delta = -qty
            }
            MovementType.DAMAGED -> {
                if (item.quantity < qty) return Result.failure(IllegalArgumentException("الكمية غير كافية"))
                newQty -= qty; newDamaged += qty; delta = -qty
            }
            MovementType.FAULTY -> {
                if (item.quantity < qty) return Result.failure(IllegalArgumentException("الكمية غير كافية"))
                newQty -= qty; newFaulty += qty; delta = -qty
            }
            MovementType.REPAIRED -> {
                if (item.faultyQuantity < qty) return Result.failure(IllegalArgumentException("لا توجد كمية معطلة كافية"))
                newFaulty -= qty; newQty += qty; delta = qty
            }
            MovementType.WRITEOFF -> {
                val fromF = qty.coerceAtMost(item.faultyQuantity)
                val fromD = (qty - fromF).coerceAtMost(item.damagedQuantity)
                if (fromF + fromD < qty) return Result.failure(IllegalArgumentException("تتجاوز التالف والمعطل"))
                newFaulty -= fromF; newDamaged -= fromD; delta = -qty
            }
            MovementType.SUPPLIER_RETURN -> {
                val fromF = qty.coerceAtMost(item.faultyQuantity)
                val fromS = (qty - fromF).coerceAtMost(item.quantity)
                if (fromF + fromS < qty) return Result.failure(IllegalArgumentException("الكمية غير كافية"))
                newFaulty -= fromF; newQty -= fromS; delta = -qty
            }
            else -> Unit
        }
        val move = StockMovement(id = newId(), userId = uid, companyId = item.companyId, itemId = item.id, itemName = item.name, movementType = type.name, quantityDelta = delta, unitCost = unitCost, refundAmount = refund, notes = notes)
        val purchaseTx = if (type == MovementType.PURCHASE) FinancialTransaction(id = newId(), userId = uid, companyId = item.companyId, type = TransactionType.PURCHASE.name, paymentMode = PaymentMode.CASH.name, title = "شراء مخزون: ${item.name} × $qty", amount = qty * unitCost, costAmount = qty * unitCost, actorName = actor) else null
        state.update { snap ->
            snap.copy(
                inventoryItems = snap.inventoryItems.map { if (it.id == item.id) it.copy(quantity = newQty, damagedQuantity = newDamaged, faultyQuantity = newFaulty, averageCost = newAvg, unitCost = unitCost) else it },
                stockMovements = listOf(move) + snap.stockMovements,
                transactions = if (purchaseTx != null) listOf(purchaseTx) + snap.transactions else snap.transactions
            )
        }
        return Result.success(Unit)
    }

    fun completeSale(companyId: String, cart: List<PosCartLine>, sub: Subscriber?, walkInName: String, paymentType: String, paidInput: Double, actor: String): Result<Unit> {
        val total = cart.sumOf { it.item.sellingPrice * it.quantity }
        val cost = cart.sumOf { it.item.averageCost * it.quantity }
        val paid = when (paymentType) {
            "CASH" -> total
            "DEBT" -> 0.0
            else -> paidInput.coerceIn(0.0, total)
        }
        val debtAdd = (total - paid).coerceAtLeast(0.0)
        if (debtAdd > 0 && sub == null) return Result.failure(IllegalArgumentException("البيع بالدين يتطلب مشتركاً"))
        val customerName = sub?.fullName ?: walkInName.ifBlank { "زبون عابر" }
        val summary = cart.joinToString(" | ") { "${it.item.name} ×${it.quantity}" }
        val sale = SaleRecord(id = newId(), userId = uid, companyId = companyId, customerType = if (sub != null) "SUBSCRIBER" else "WALK_IN", customerName = customerName, paymentType = paymentType, totalAmount = total, paidAmount = paid, totalCost = cost, profitAmount = total - cost, itemsSummary = summary, subscriberId = sub?.id)
        val tx = FinancialTransaction(id = newId(), userId = uid, companyId = companyId, type = TransactionType.SALE.name, paymentMode = if (paymentType == "CASH") PaymentMode.CASH.name else PaymentMode.CREDIT.name, title = "بيع مواد ($customerName): $summary", amount = paid, costAmount = cost, profitAmount = total - cost, actorName = actor, subscriberId = sub?.id, subscriberName = customerName)
        state.update { snap ->
            snap.copy(
                sales = listOf(sale) + snap.sales,
                inventoryItems = snap.inventoryItems.map { inv ->
                    val line = cart.firstOrNull { it.item.id == inv.id }
                    if (line != null) inv.copy(quantity = (inv.quantity - line.quantity).coerceAtLeast(0L)) else inv
                },
                subscribers = if (sub != null && debtAdd > 0) snap.subscribers.map { if (it.id == sub.id) it.copy(debtAmount = it.debtAmount + debtAdd) else it } else snap.subscribers,
                transactions = listOf(tx) + snap.transactions
            )
        }
        return Result.success(Unit)
    }

    fun cancelSale(sale: SaleRecord, refundToCredit: Boolean) {
        state.update { snap ->
            val debtPortion = (sale.totalAmount - sale.paidAmount).coerceAtLeast(0.0)
            snap.copy(
                sales = snap.sales.map { if (it.id == sale.id) it.copy(cancelled = true) else it },
                subscribers = if (sale.subscriberId != null) snap.subscribers.map { s ->
                    if (s.id != sale.subscriberId) s else s.copy(
                        debtAmount = (s.debtAmount - debtPortion).coerceAtLeast(0.0),
                        creditBalance = if (refundToCredit) s.creditBalance + sale.paidAmount else s.creditBalance
                    )
                } else snap.subscribers
            )
        }
    }

    fun saveTeam(member: TeamMember) {
        val id = member.id.ifBlank { newId() }
        val saved = member.copy(id = id, userId = uid)
        state.update { snap ->
            val exists = snap.teamMembers.any { it.id == id }
            snap.copy(teamMembers = if (exists) snap.teamMembers.map { if (it.id == id) saved else it } else snap.teamMembers + saved)
        }
    }

    fun teamAction(member: TeamMember, actionType: String, amount: Double, pointsDelta: Long, actor: String) {
        var bal = member.balance; var debt = member.debt; var pts = member.points; var title = ""
        when (actionType) {
            "RECHARGE" -> { bal += amount; title = "شحن رصيد: ${member.name}" }
            "WITHDRAW" -> { bal -= amount; title = "سحب رصيد: ${member.name}" }
            "ADD_POINTS" -> { pts += pointsDelta; title = "إضافة نقاط: ${member.name}" }
            "PAY_DEBT" -> { debt = (debt - amount).coerceAtLeast(0.0); title = "تسديد دين: ${member.name}" }
            "ADVANCE", "LOAN" -> { debt += amount; title = "سلفة/قرض: ${member.name}" }
            "SALARY_DEDUCT" -> { debt = (debt - amount).coerceAtLeast(0.0); title = "استقطاع راتب: ${member.name}" }
            "BONUS" -> { bal += amount; title = "مكافأة موظف: ${member.name}" }
            "DEDUCTION" -> { debt += amount; title = "خصم إداري: ${member.name}" }
        }
        val tx = FinancialTransaction(id = newId(), userId = uid, companyId = member.companyId, type = TransactionType.EMPLOYEE_TX.name, paymentMode = PaymentMode.CASH.name, title = title, amount = amount, actorName = actor, employeeId = member.id)
        state.update { snap ->
            snap.copy(
                teamMembers = snap.teamMembers.map { if (it.id == member.id) it.copy(balance = bal, debt = debt, points = pts) else it },
                transactions = listOf(tx) + snap.transactions
            )
        }
    }

    fun deleteTeam(id: String) = state.update { it.copy(teamMembers = it.teamMembers.filterNot { m -> m.id == id }) }

    fun saveTask(task: FieldTask): String {
        val id = task.id.ifBlank { newId() }
        val saved = task.copy(id = id, userId = uid)
        state.update { snap ->
            val exists = snap.fieldTasks.any { it.id == id }
            snap.copy(fieldTasks = if (exists) snap.fieldTasks.map { if (it.id == id) saved else it } else listOf(saved) + snap.fieldTasks)
        }
        return id
    }

    fun addNotification(
        companyId: String,
        category: NotificationCategory,
        title: String,
        body: String
    ): String {
        val id = newId()
        val notif = AppNotification(
            id = id,
            userId = uid,
            companyId = companyId,
            category = category.name,
            title = title,
            body = body.take(240),
            read = false
        )
        state.update { snap ->
            snap.copy(notifications = listOf(notif) + snap.notifications)
        }
        return id
    }

    fun savePortal(settings: PortalSettings) {
        val id = settings.id.ifBlank { settings.companyId }
        val saved = settings.copy(id = id, userId = uid)
        state.update { snap ->
            val exists = snap.portalSettings.any { it.companyId == saved.companyId }
            snap.copy(portalSettings = if (exists) snap.portalSettings.map { if (it.companyId == saved.companyId) saved else it } else snap.portalSettings + saved)
        }
    }

    fun logMessage(companyId: String, channel: MessageChannel, name: String, phone: String, templateName: String, text: String, notifTitle: String?, notifCat: NotificationCategory) {
        val log = MessageLog(id = newId(), userId = uid, companyId = companyId, channel = channel.name, recipientName = name, recipientPhone = phone, templateName = templateName, previewText = text)
        val notif = if (!notifTitle.isNullOrBlank()) AppNotification(id = newId(), userId = uid, companyId = companyId, category = notifCat.name, title = notifTitle, body = text.take(200)) else null
        state.update { snap ->
            snap.copy(
                messageLogs = listOf(log) + snap.messageLogs,
                notifications = if (notif != null) listOf(notif) + snap.notifications else snap.notifications
            )
        }
    }

    fun markRead(id: String, markAll: Boolean) = state.update { snap ->
        snap.copy(notifications = snap.notifications.map { if (markAll || it.id == id) it.copy(read = true) else it })
    }
}
