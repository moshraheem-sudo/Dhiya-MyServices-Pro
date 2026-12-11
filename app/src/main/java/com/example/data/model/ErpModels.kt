package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class ProviderType(val labelAr: String, val labelEn: String) {
    LOCAL("محلي / سحابي", "Local / Cloud"),
    SAS4("SAS4", "SAS4"),
    EARTHLINK("Earthlink", "Earthlink"),
    NATIONAL_FTTH("المشروع الوطني FTTH", "National FTTH"),
    FIBERX("FiberX", "FiberX"),
    MIKROTIK("MikroTik", "MikroTik")
}

enum class SubscriptionStatus(val labelAr: String, val labelEn: String) {
    ACTIVE("نشط", "Active"),
    EXPIRING("قارب الانتهاء", "Expiring"),
    EXPIRED("منتهي", "Expired")
}

enum class SubscriberStatus(val labelAr: String, val labelEn: String) {
    ACTIVE("نشط", "Active"),
    EXPIRING("قريب الانتهاء", "Expiring Soon"),
    EXPIRED("منتهي", "Expired"),
    DISABLED("معطّل", "Disabled"),
    SUSPENDED("موقوف", "Suspended"),
    INACTIVE("غير مفعّل", "Inactive")
}

enum class CardStatus(val labelAr: String, val labelEn: String) {
    UNUSED("غير مستعمل", "Unused"),
    USED("مستعمل", "Used"),
    EXPIRED("منتهي", "Expired"),
    PENDING("معلق", "Pending")
}

enum class DeviceVendor(val labelAr: String) {
    MIKROTIK("MikroTik"),
    UBIQUITI("Ubiquiti"),
    TPLINK("TP-Link"),
    TENDA("Tenda"),
    MIMOSA("Mimosa"),
    CISCO("Cisco"),
    HUAWEI("Huawei"),
    ZTE("ZTE"),
    BDCOM("BDCOM"),
    CDATA("C-Data"),
    HSGQ("HSGQ"),
    VSOL("V-SOL"),
    NSC_RTV("NSC RTV"),
    OTHER("أخرى")
}

enum class DeviceCategory(val labelAr: String, val labelEn: String) {
    WIRELESS("لاسلكي", "Wireless"),
    FIBER_ONU("فايبر ONU/ONT", "Fiber ONU/ONT"),
    FIBER_OLT("فايبر OLT", "Fiber OLT")
}

enum class TransactionType(val labelAr: String, val labelEn: String) {
    ACTIVATION("تفعيل اشتراك", "Activation"),
    RENEWAL("تجديد اشتراك", "Renewal"),
    EXTENSION("تمديد اشتراك", "Extension"),
    DEBT_ADD("إضافة دين", "Add Debt"),
    DEBT_PAY("تسديد دين", "Pay Debt"),
    CREDIT_ADD("إضافة رصيد", "Add Credit"),
    EXPENSE("مصروف", "Expense"),
    RECURRING_EXPENSE("مصروف ثابت", "Recurring Expense"),
    EMPLOYEE_TX("حركة موظف", "Employee Tx"),
    SALE("بيع مواد", "Material Sale"),
    PURCHASE("شراء مخزون", "Stock Purchase"),
    CARD_ORDER("طلب كارتات", "Card Order"),
    SETTLEMENT("تسوية صندوق", "Settlement")
}

enum class PaymentMode(val labelAr: String, val labelEn: String) {
    CASH("نقدي", "Cash"),
    CREDIT("آجل / بالدين", "Credit / Debt"),
    PARTIAL("نقدي جزئي", "Partial"),
    BALANCE("بالرصيد", "Balance"),
    CARD("بالكارت", "Card")
}

enum class ExpenseCategory(val labelAr: String, val labelEn: String) {
    RENT("إيجارات", "Rent"),
    GENERATOR("مولدة", "Generator"),
    SALARIES("رواتب", "Salaries"),
    OTHER("أخرى", "Other")
}

enum class RecurrenceFrequency(val labelAr: String, val labelEn: String, val months: Int) {
    MONTHLY("شهري", "Monthly", 1),
    BIMONTHLY("كل شهرين", "Bi-monthly", 2),
    QUARTERLY("ربع سنوي", "Quarterly", 3),
    SEMIANNUAL("نصف سنوي", "Semi-annual", 6),
    ANNUAL("سنوي", "Annual", 12)
}

enum class MovementType(val labelAr: String, val labelEn: String) {
    PURCHASE("شراء وإدخال", "Purchase"),
    SALE("بيع", "Sale"),
    SHORTAGE("عجز جرد", "Shortage"),
    SURPLUS("زيادة جرد", "Surplus"),
    DAMAGED("تالف", "Damaged"),
    FAULTY("معطّل", "Faulty"),
    REPAIRED("إصلاح وإعادة للمخزون", "Repaired"),
    WRITEOFF("شطب", "Write-off"),
    SUPPLIER_RETURN("إرجاع للمورد", "Supplier Return"),
    CANCEL_SALE("إلغاء بيع", "Cancel Sale")
}

enum class TeamRole(val labelAr: String, val labelEn: String) {
    OWNER("صاحب الشركة", "Company Admin"),
    SUB_MANAGER("مدير فرعي", "Sub-Manager"),
    NETWORK_ENGINEER("مهندس شبكات", "Network Engineer"),
    ACCOUNTANT("محاسب", "Accountant"),
    FIELD_TECHNICIAN("فني ميداني", "Field Technician"),
    SALES_SUPPORT("مبيعات ودعم", "Sales & Support"),
    EMPLOYEE("موظف", "Employee")
}

enum class TaskType(val labelAr: String, val labelEn: String) {
    INSTALLATION("تنصيب", "Installation"),
    MAINTENANCE("صيانة", "Maintenance"),
    TICKET("تذكرة دعم", "Support Ticket"),
    COLLECTION("تحصيل", "Collection")
}

enum class TaskPriority(val labelAr: String, val labelEn: String) {
    LOW("منخفضة", "Low"),
    MEDIUM("متوسطة", "Medium"),
    HIGH("عالية", "High"),
    URGENT("عاجلة", "Urgent")
}

enum class TaskStatus(val labelAr: String, val labelEn: String) {
    NEW("جديدة", "New"),
    IN_PROGRESS("قيد التنفيذ", "In Progress"),
    COMPLETED("مكتملة", "Completed"),
    CANCELLED("ملغاة", "Cancelled")
}

enum class NotificationCategory(val labelAr: String, val labelEn: String) {
    EXPIRED_TODAY("انتهت اليوم", "Expired Today"),
    EXPIRING_SOON("قريبة الانتهاء", "Expiring Soon"),
    MANAGER_DEBT("تنبيه دين مدير", "Manager Debt"),
    DEVICE_ALERT("تنبيه جهاز", "Device Alert"),
    SYSTEM("النظام", "System")
}

enum class MessageChannel(val labelAr: String, val labelEn: String) {
    WHATSAPP("واتساب", "WhatsApp"),
    TELEGRAM("تلغرام", "Telegram"),
    SMS("رسالة نصية", "SMS")
}

@Keep
@IgnoreExtraProperties
data class UserAccount(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val email: String = "",
    val planType: String = "TRIAL",
    val trialDaysLeft: Long = 14L,
    val subscriptionStatus: String = SubscriptionStatus.ACTIVE.name,
    val extraSeats: Long = 2L,
    val aiDailyCount: Long = 0L,
    val aiLastResetDay: String = "",
    val aiConsentAccepted: Boolean = false,
    val activationCode: String? = null,
    val biometricEnabled: Boolean? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "userId" to userId,
        "displayName" to displayName.take(100),
        "email" to email.take(150),
        "planType" to planType,
        "trialDaysLeft" to trialDaysLeft.coerceAtLeast(0L),
        "subscriptionStatus" to subscriptionStatus,
        "extraSeats" to extraSeats.coerceAtLeast(0L),
        "aiDailyCount" to aiDailyCount.coerceAtLeast(0L),
        "aiLastResetDay" to aiLastResetDay.take(20),
        "aiConsentAccepted" to aiConsentAccepted,
        "activationCode" to activationCode?.take(64),
        "biometricEnabled" to biometricEnabled,
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}

@Keep
@IgnoreExtraProperties
data class RegisteredDevice(
    @DocumentId val id: String = "",
    val userId: String = "",
    val deviceName: String = "",
    val model: String = "",
    val currentDevice: Boolean = true,
    val lastActiveText: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "userId" to userId,
        "deviceName" to deviceName.take(100),
        "model" to model.take(100),
        "currentDevice" to currentDevice,
        "lastActiveText" to lastActiveText.take(60),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    )
}

@Keep
@IgnoreExtraProperties
data class Company(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val providerType: String = ProviderType.LOCAL.name,
    val subscriptionStatus: String = SubscriptionStatus.ACTIVE.name,
    val agentCode: String = "",
    val portalEnabled: Boolean = true,
    val whatsappConnected: Boolean = false,
    val cashboxOpeningBalance: Double = 0.0,
    val networkName: String? = null,
    val portalBio: String? = null,
    val supportPhone: String? = null,
    val whatsappNumber: String? = null,
    val facebookUrl: String? = null,
    val instagramHandle: String? = null,
    val telegramHandle: String? = null,
    val providerEndpoint: String? = null,
    val providerUsername: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "userId" to userId,
        "name" to name.take(100),
        "providerType" to providerType,
        "subscriptionStatus" to subscriptionStatus,
        "agentCode" to agentCode.take(32),
        "portalEnabled" to portalEnabled,
        "whatsappConnected" to whatsappConnected,
        "cashboxOpeningBalance" to cashboxOpeningBalance,
        "networkName" to networkName?.take(100),
        "portalBio" to portalBio?.take(500),
        "supportPhone" to supportPhone?.take(40),
        "whatsappNumber" to whatsappNumber?.take(40),
        "facebookUrl" to facebookUrl?.take(200),
        "instagramHandle" to instagramHandle?.take(100),
        "telegramHandle" to telegramHandle?.take(100),
        "providerEndpoint" to providerEndpoint?.take(200),
        "providerUsername" to providerUsername?.take(100),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}

@Keep
@IgnoreExtraProperties
data class ServicePackage(
    @DocumentId val id: String = "",
    val userId: String = "",
    val companyId: String = "",
    val name: String = "",
    val providerType: String = ProviderType.LOCAL.name,
    val speedMbps: Long = 20L,
    val durationDays: Long = 30L,
    val purchaseCost: Double = 0.0,
    val sellingPrice: Double = 0.0,
    val subManagerPrice: Double = 0.0,
    val portalVisible: Boolean = true,
    val sortOrder: Long = 1L,
    val portalDescription: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val profitPerUnit: Double get() = sellingPrice - purchaseCost

    fun toCreateMap(): Map<String, Any> = mapOf(
        "userId" to userId,
        "companyId" to companyId,
        "name" to name.take(100),
        "providerType" to providerType.take(40),
        "speedMbps" to speedMbps.coerceAtLeast(0L),
        "durationDays" to durationDays.coerceAtLeast(1L),
        "purchaseCost" to purchaseCost.coerceAtLeast(0.0),
        "sellingPrice" to sellingPrice.coerceAtLeast(0.0),
        "subManagerPrice" to subManagerPrice.coerceAtLeast(0.0),
        "portalVisible" to portalVisible,
        "sortOrder" to sortOrder,
        "portalDescription" to portalDescription?.take(300),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}

@Keep
@IgnoreExtraProperties
data class Subscriber(
    @DocumentId val id: String = "",
    val userId: String = "",
    val companyId: String = "",
    val fullName: String = "",
    val username: String = "",
    val phone: String = "",
    val packageId: String = "",
    val packageName: String = "",
    val status: String = SubscriberStatus.ACTIVE.name,
    val online: Boolean = false,
    val withoutInternet: Boolean = false,
    val neglected: Boolean = false,
    val telegramLinked: Boolean = false,
    val debtAmount: Double = 0.0,
    val creditBalance: Double = 0.0,
    val fixedPrice: Double = 0.0,
    val discountAmount: Double = 0.0,
    val packagePrice: Double = 0.0,
    val remainingDays: Long = 0L,
    val expiryDateMillis: Long = 0L,
    val downloadGb: Double = 0.0,
    val uploadGb: Double = 0.0,
    val nickname: String? = null,
    /** LOCAL-ONLY legacy field (Phase 7A): never serialized to Firestore, backups, or exports. Prefer no password storage. */
    @Deprecated("Local-only; excluded from Firestore serialization since Phase 7A")
    val password: String? = null,
    val managerId: String? = null,
    val managerName: String? = null,
    val area: String? = null,
    val ipAddress: String? = null,
    val macAddress: String? = null,
    val sessionDurationText: String? = null,
    val lastSeenText: String? = null,
    val deviceModel: String? = null,
    val sector: String? = null,
    val ponPort: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val notes: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    /** Fixed price overrides discount per Section 13 business rules. */
    fun effectiveRenewalPrice(baseSellingPrice: Double): Double =
        if (fixedPrice > 0.0) fixedPrice else (baseSellingPrice - discountAmount).coerceAtLeast(0.0)

    val isFreeTrial: Boolean
        get() = packagePrice == 0.0 || notes?.contains("[FREE_TRIAL]") == true

    fun toCreateMap(): Map<String, Any> = mapOf(
        "userId" to userId,
        "companyId" to companyId,
        "fullName" to fullName.take(120),
        "username" to username.take(80),
        "phone" to phone.take(40),
        "packageId" to packageId.take(128),
        "packageName" to packageName.take(100),
        "status" to status,
        "online" to online,
        "withoutInternet" to withoutInternet,
        "neglected" to neglected,
        "telegramLinked" to telegramLinked,
        "debtAmount" to debtAmount.coerceAtLeast(0.0),
        "creditBalance" to creditBalance.coerceAtLeast(0.0),
        "fixedPrice" to fixedPrice.coerceAtLeast(0.0),
        "discountAmount" to discountAmount.coerceAtLeast(0.0),
        "packagePrice" to packagePrice.coerceAtLeast(0.0),
        "remainingDays" to remainingDays,
        "expiryDateMillis" to expiryDateMillis,
        "downloadGb" to downloadGb.coerceAtLeast(0.0),
        "uploadGb" to uploadGb.coerceAtLeast(0.0),
        "nickname" to nickname?.take(80),
        // Phase 7A: subscriber password intentionally omitted from Firestore writes.
        "managerId" to managerId?.take(128),
        "managerName" to managerName?.take(100),
        "area" to area?.take(100),
        "ipAddress" to ipAddress?.take(64),
        "macAddress" to macAddress?.take(64),
        "sessionDurationText" to sessionDurationText?.take(60),
        "lastSeenText" to lastSeenText?.take(60),
        "deviceModel" to deviceModel?.take(100),
        "sector" to sector?.take(80),
        "ponPort" to ponPort?.take(80),
        "latitude" to latitude,
        "longitude" to longitude,
        "notes" to notes?.take(500),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}

@Keep
@IgnoreExtraProperties
data class ScratchCard(
    @DocumentId val id: String = "",
    val userId: String = "",
    val companyId: String = "",
    val series: String = "",
    val serialNumber: String = "",
    val pinCode: String = "",
    val packageId: String = "",
    val packageName: String = "",
    val cost: Double = 0.0,
    val status: String = CardStatus.UNUSED.name,
    val assignedManagerId: String? = null,
    val assignedManagerName: String? = null,
    val usedBySubscriberId: String? = null,
    val usedBySubscriberName: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "userId" to userId,
        "companyId" to companyId,
        "series" to series.take(60),
        "serialNumber" to serialNumber.take(80),
        "pinCode" to pinCode.take(80),
        "packageId" to packageId.take(128),
        "packageName" to packageName.take(100),
        "cost" to cost.coerceAtLeast(0.0),
        "status" to status,
        "assignedManagerId" to assignedManagerId?.take(128),
        "assignedManagerName" to assignedManagerName?.take(100),
        "usedBySubscriberId" to usedBySubscriberId?.take(128),
        "usedBySubscriberName" to usedBySubscriberName?.take(120),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}

@Keep
@IgnoreExtraProperties
data class NetworkDevice(
    @DocumentId val id: String = "",
    val userId: String = "",
    val companyId: String = "",
    val name: String = "",
    val vendor: String = DeviceVendor.MIKROTIK.name,
    /** Phase 7B.3 (recovered original form): model, region link, management protocol (additive). */
    val model: String = "",
    val region: String? = null,
    val managementProtocol: String? = null,
    val category: String = DeviceCategory.WIRELESS.name,
    val ipAddress: String = "",
    val macAddress: String = "",
    val online: Boolean = true,
    val signalDbm: Long = -58L,
    val ccqPercent: Long = 96L,
    val lanSpeedMbps: Long = 1000L,
    val opticalRxDbm: Double = -18.5,
    val temperatureC: Double = 42.0,
    val subscriberId: String? = null,
    val subscriberName: String? = null,
    val sector: String? = null,
    val ponPort: String? = null,
    val lanStatus: String? = null,
    val lastCheckedText: String? = null,
    val alertMessage: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "userId" to userId,
        "companyId" to companyId,
        "name" to name.take(100),
        "vendor" to vendor,
        "category" to category,
        "ipAddress" to ipAddress.take(64),
        "macAddress" to macAddress.take(64),
        "online" to online,
        "signalDbm" to signalDbm,
        "ccqPercent" to ccqPercent,
        "lanSpeedMbps" to lanSpeedMbps,
        "opticalRxDbm" to opticalRxDbm,
        "temperatureC" to temperatureC,
        "subscriberId" to subscriberId?.take(128),
        "subscriberName" to subscriberName?.take(120),
        "sector" to sector?.take(80),
        "ponPort" to ponPort?.take(80),
        "lanStatus" to lanStatus?.take(40),
        "lastCheckedText" to lastCheckedText?.take(60),
        "alertMessage" to alertMessage?.take(200),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}

@Keep
@IgnoreExtraProperties
data class FinancialTransaction(
    @DocumentId val id: String = "",
    val userId: String = "",
    val companyId: String = "",
    val type: String = TransactionType.RENEWAL.name,
    val paymentMode: String = PaymentMode.CASH.name,
    val title: String = "",
    val amount: Double = 0.0,
    val costAmount: Double = 0.0,
    val profitAmount: Double = 0.0,
    val actorName: String = "",
    val settled: Boolean = false,
    val cancelled: Boolean = false,
    val occurredAtMillis: Long = System.currentTimeMillis(),
    val subscriberId: String? = null,
    val subscriberName: String? = null,
    val managerId: String? = null,
    val employeeId: String? = null,
    val settlementId: String? = null,
    val notes: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "userId" to userId,
        "companyId" to companyId,
        "type" to type,
        "paymentMode" to paymentMode,
        "title" to title.take(160),
        "amount" to amount.coerceAtLeast(0.0),
        "costAmount" to costAmount.coerceAtLeast(0.0),
        "profitAmount" to profitAmount,
        "actorName" to actorName.take(100),
        "settled" to settled,
        "cancelled" to cancelled,
        "occurredAtMillis" to occurredAtMillis,
        "subscriberId" to subscriberId?.take(128),
        "subscriberName" to subscriberName?.take(120),
        "managerId" to managerId?.take(128),
        "employeeId" to employeeId?.take(128),
        "settlementId" to settlementId?.take(128),
        "notes" to notes?.take(400),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}

@Keep
@IgnoreExtraProperties
data class RecurringExpense(
    @DocumentId val id: String = "",
    val userId: String = "",
    val companyId: String = "",
    val title: String = "",
    val category: String = ExpenseCategory.RENT.name,
    val amount: Double = 0.0,
    val frequency: String = RecurrenceFrequency.MONTHLY.name,
    val autoAdd: Boolean = false,
    val paused: Boolean = false,
    val nextDueMillis: Long = System.currentTimeMillis(),
    val notes: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "userId" to userId,
        "companyId" to companyId,
        "title" to title.take(120),
        "category" to category,
        "amount" to amount.coerceAtLeast(0.0),
        "frequency" to frequency,
        "autoAdd" to autoAdd,
        "paused" to paused,
        "nextDueMillis" to nextDueMillis,
        "notes" to notes?.take(300),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}

@Keep
@IgnoreExtraProperties
data class SettlementRecord(
    @DocumentId val id: String = "",
    val userId: String = "",
    val companyId: String = "",
    val openingBalance: Double = 0.0,
    val carriedBalance: Double = 0.0,
    val expectedAmount: Double = 0.0,
    val actualReceived: Double = 0.0,
    val differenceAmount: Double = 0.0,
    val actorName: String = "",
    val cancelled: Boolean = false,
    val settledAtMillis: Long = System.currentTimeMillis(),
    val notes: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "userId" to userId,
        "companyId" to companyId,
        "openingBalance" to openingBalance,
        "carriedBalance" to carriedBalance,
        "expectedAmount" to expectedAmount,
        "actualReceived" to actualReceived,
        "differenceAmount" to differenceAmount,
        "actorName" to actorName.take(100),
        "cancelled" to cancelled,
        "settledAtMillis" to settledAtMillis,
        "notes" to notes?.take(400),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}

@Keep
@IgnoreExtraProperties
data class DeletedSubscriberDebt(
    @DocumentId val id: String = "",
    val userId: String = "",
    val companyId: String = "",
    val subscriberName: String = "",
    val username: String = "",
    val phone: String = "",
    val remainingDebt: Double = 0.0,
    val deletedAtMillis: Long = System.currentTimeMillis(),
    val notes: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "userId" to userId,
        "companyId" to companyId,
        "subscriberName" to subscriberName.take(120),
        "username" to username.take(80),
        "phone" to phone.take(40),
        "remainingDebt" to remainingDebt.coerceAtLeast(0.0),
        "deletedAtMillis" to deletedAtMillis,
        "notes" to notes?.take(300),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}

@Keep
@IgnoreExtraProperties
data class InventoryItem(
    @DocumentId val id: String = "",
    val userId: String = "",
    val companyId: String = "",
    val name: String = "",
    val sku: String = "",
    val unit: String = "قطعة",
    val sellingPrice: Double = 0.0,
    val unitCost: Double = 0.0,
    val averageCost: Double = 0.0,
    val quantity: Long = 0L,
    val damagedQuantity: Long = 0L,
    val faultyQuantity: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val unitProfit: Double get() = sellingPrice - averageCost
    val stockValue: Double get() = quantity * averageCost

    fun toCreateMap(): Map<String, Any> = mapOf(
        "userId" to userId,
        "companyId" to companyId,
        "name" to name.take(120),
        "sku" to sku.take(60),
        "unit" to unit.take(40),
        "sellingPrice" to sellingPrice.coerceAtLeast(0.0),
        "unitCost" to unitCost.coerceAtLeast(0.0),
        "averageCost" to averageCost.coerceAtLeast(0.0),
        "quantity" to quantity.coerceAtLeast(0L),
        "damagedQuantity" to damagedQuantity.coerceAtLeast(0L),
        "faultyQuantity" to faultyQuantity.coerceAtLeast(0L),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    )
}

@Keep
@IgnoreExtraProperties
data class SaleRecord(
    @DocumentId val id: String = "",
    val userId: String = "",
    val companyId: String = "",
    val customerType: String = "WALK_IN",
    val customerName: String = "",
    val paymentType: String = "CASH",
    val totalAmount: Double = 0.0,
    val paidAmount: Double = 0.0,
    val totalCost: Double = 0.0,
    val profitAmount: Double = 0.0,
    val itemsSummary: String = "",
    val cancelled: Boolean = false,
    val soldAtMillis: Long = System.currentTimeMillis(),
    val subscriberId: String? = null,
    val notes: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "userId" to userId,
        "companyId" to companyId,
        "customerType" to customerType,
        "customerName" to customerName.take(120),
        "paymentType" to paymentType,
        "totalAmount" to totalAmount.coerceAtLeast(0.0),
        "paidAmount" to paidAmount.coerceAtLeast(0.0),
        "totalCost" to totalCost.coerceAtLeast(0.0),
        "profitAmount" to profitAmount,
        "itemsSummary" to itemsSummary.take(500),
        "cancelled" to cancelled,
        "soldAtMillis" to soldAtMillis,
        "subscriberId" to subscriberId?.take(128),
        "notes" to notes?.take(300),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}

@Keep
@IgnoreExtraProperties
data class StockMovement(
    @DocumentId val id: String = "",
    val userId: String = "",
    val companyId: String = "",
    val itemId: String = "",
    val itemName: String = "",
    val movementType: String = MovementType.PURCHASE.name,
    val quantityDelta: Long = 0L,
    val unitCost: Double = 0.0,
    val refundAmount: Double = 0.0,
    val occurredAtMillis: Long = System.currentTimeMillis(),
    val notes: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "userId" to userId,
        "companyId" to companyId,
        "itemId" to itemId.take(128),
        "itemName" to itemName.take(120),
        "movementType" to movementType,
        "quantityDelta" to quantityDelta,
        "unitCost" to unitCost.coerceAtLeast(0.0),
        "refundAmount" to refundAmount.coerceAtLeast(0.0),
        "occurredAtMillis" to occurredAtMillis,
        "notes" to notes?.take(300),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}

@Keep
@IgnoreExtraProperties
data class TeamMember(
    @DocumentId val id: String = "",
    val userId: String = "",
    val companyId: String = "",
    val name: String = "",
    val role: String = TeamRole.EMPLOYEE.name,
    val phone: String = "",
    val active: Boolean = true,
    val balance: Double = 0.0,
    val debt: Double = 0.0,
    val points: Long = 0L,
    val cashLimit: Double = 500000.0,
    val debtLimit: Double = 200000.0,
    val restrictionsEnabled: Boolean = false,
    val canManageSubscribers: Boolean = true,
    val canRenew: Boolean = true,
    val canCollectDebt: Boolean = true,
    val canDeleteSubscriber: Boolean = false,
    val canViewReports: Boolean = false,
    val canSettleCashbox: Boolean = false,
    val salaryAmount: Double = 0.0,
    val supervisorName: String? = null,
    val telegramHandle: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "userId" to userId,
        "companyId" to companyId,
        "name" to name.take(100),
        "role" to role,
        "phone" to phone.take(40),
        "active" to active,
        "balance" to balance,
        "debt" to debt.coerceAtLeast(0.0),
        "points" to points.coerceAtLeast(0L),
        "cashLimit" to cashLimit.coerceAtLeast(0.0),
        "debtLimit" to debtLimit.coerceAtLeast(0.0),
        "restrictionsEnabled" to restrictionsEnabled,
        "canManageSubscribers" to canManageSubscribers,
        "canRenew" to canRenew,
        "canCollectDebt" to canCollectDebt,
        "canDeleteSubscriber" to canDeleteSubscriber,
        "canViewReports" to canViewReports,
        "canSettleCashbox" to canSettleCashbox,
        "salaryAmount" to salaryAmount.coerceAtLeast(0.0),
        "supervisorName" to supervisorName?.take(100),
        "telegramHandle" to telegramHandle?.take(80),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}

@Keep
@IgnoreExtraProperties
data class FieldTask(
    @DocumentId val id: String = "",
    val userId: String = "",
    val companyId: String = "",
    val title: String = "",
    val taskType: String = TaskType.MAINTENANCE.name,
    val priority: String = TaskPriority.MEDIUM.name,
    val status: String = TaskStatus.NEW.name,
    val description: String? = null,
    val subscriberId: String? = null,
    val subscriberName: String? = null,
    val assigneeId: String? = null,
    val assigneeName: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "userId" to userId,
        "companyId" to companyId,
        "title" to title.take(160),
        "taskType" to taskType,
        "priority" to priority,
        "status" to status,
        "description" to description?.take(500),
        "subscriberId" to subscriberId?.take(128),
        "subscriberName" to subscriberName?.take(120),
        "assigneeId" to assigneeId?.take(128),
        "assigneeName" to assigneeName?.take(100),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}

@Keep
@IgnoreExtraProperties
data class AppNotification(
    @DocumentId val id: String = "",
    val userId: String = "",
    val companyId: String = "",
    val category: String = NotificationCategory.SYSTEM.name,
    val title: String = "",
    val body: String = "",
    val read: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "userId" to userId,
        "companyId" to companyId,
        "category" to category,
        "title" to title.take(140),
        "body" to body.take(500),
        "read" to read,
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    )
}

@Keep
@IgnoreExtraProperties
data class MessageLog(
    @DocumentId val id: String = "",
    val userId: String = "",
    val companyId: String = "",
    val channel: String = MessageChannel.WHATSAPP.name,
    val recipientName: String = "",
    val recipientPhone: String = "",
    val templateName: String = "",
    val previewText: String = "",
    val status: String = "SENT",
    val sentAtMillis: Long = System.currentTimeMillis(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "userId" to userId,
        "companyId" to companyId,
        "channel" to channel,
        "recipientName" to recipientName.take(120),
        "recipientPhone" to recipientPhone.take(40),
        "templateName" to templateName.take(80),
        "previewText" to previewText.take(600),
        "status" to status,
        "sentAtMillis" to sentAtMillis,
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    )
}

@Keep
@IgnoreExtraProperties
data class PortalSettings(
    @DocumentId val id: String = "",
    val userId: String = "",
    val companyId: String = "",
    val showSubscriptionStatus: Boolean = true,
    val showConnectionInfo: Boolean = true,
    val showUsageStats: Boolean = true,
    val showFinancialLedger: Boolean = true,
    val showDeviceWifiInfo: Boolean = true,
    val allowQrLogin: Boolean = true,
    val qrExpiryHours: Long = 24L,
    val autoScheduleEnabled: Boolean = true,
    val reminderDaysBefore: Long = 3L,
    val reminderHour: Long = 10L,
    val dndEnabled: Boolean = false,
    val welcomeTemplate: String? = "أهلاً بك {name} في شبكة {network}، اشتراكك فعال على باقة {package}.",
    val renewalTemplate: String? = "تم تجديد اشتراكك يا {name} على باقة {package} بنجاح. تاريخ الانتهاء الجديد: {expiry}.",
    val expiryTemplate: String? = "تنبيه: اشتراكك يا {name} على باقة {package} قارب على الانتهاء بتاريخ {expiry}.",
    val debtTemplate: String? = "تذكير ودي: المبلغ المستحق على حسابك يا {name} هو {debt}.",
    val lastSubscriberLoginText: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toCreateMap(): Map<String, Any> = mapOf(
        "userId" to userId,
        "companyId" to companyId,
        "showSubscriptionStatus" to showSubscriptionStatus,
        "showConnectionInfo" to showConnectionInfo,
        "showUsageStats" to showUsageStats,
        "showFinancialLedger" to showFinancialLedger,
        "showDeviceWifiInfo" to showDeviceWifiInfo,
        "allowQrLogin" to allowQrLogin,
        "qrExpiryHours" to qrExpiryHours.coerceAtLeast(1L),
        "autoScheduleEnabled" to autoScheduleEnabled,
        "reminderDaysBefore" to reminderDaysBefore.coerceAtLeast(1L),
        "reminderHour" to reminderHour.coerceAtLeast(0L),
        "dndEnabled" to dndEnabled,
        "welcomeTemplate" to welcomeTemplate?.take(500),
        "renewalTemplate" to renewalTemplate?.take(500),
        "expiryTemplate" to expiryTemplate?.take(500),
        "debtTemplate" to debtTemplate?.take(500),
        "lastSubscriberLoginText" to lastSubscriberLoginText?.take(200),
        "createdAt" to FieldValue.serverTimestamp(),
        "updatedAt" to FieldValue.serverTimestamp()
    ).filterValues { it != null } as Map<String, Any>
}

data class ActivationRequest(
    val id: String = "",
    val companyId: String = "",
    val subscriberName: String = "",
    val username: String = "",
    val phone: String = "",
    val packageId: String = "",
    val packageName: String = "",
    val requestedBy: String = "",
    val status: String = "PENDING", // PENDING, APPROVED, REJECTED
    val notes: String = ""
) {
    fun toFieldTask(userId: String): FieldTask {
        val taskStatus = when (status) {
            "APPROVED" -> TaskStatus.COMPLETED.name
            "REJECTED" -> TaskStatus.CANCELLED.name
            else -> TaskStatus.NEW.name
        }
        val payload = listOf("[ACT_REQ]", username, phone, packageId, packageName, notes)
            .joinToString("|") { it.replace("|", "/") }
            .take(500)
        return FieldTask(
            id = id,
            userId = userId,
            companyId = companyId,
            title = "طلب تفعيل: $subscriberName",
            taskType = TaskType.INSTALLATION.name,
            priority = TaskPriority.HIGH.name,
            status = taskStatus,
            description = payload,
            subscriberName = subscriberName,
            assigneeName = requestedBy
        )
    }

    companion object {
        fun fromFieldTaskOrNull(task: FieldTask): ActivationRequest? {
            val desc = task.description ?: return null
            if (!desc.startsWith("[ACT_REQ]|")) return null
            val parts = desc.split("|")
            val status = when (task.status) {
                TaskStatus.COMPLETED.name -> "APPROVED"
                TaskStatus.CANCELLED.name -> "REJECTED"
                else -> "PENDING"
            }
            return ActivationRequest(
                id = task.id,
                companyId = task.companyId,
                subscriberName = task.subscriberName ?: task.title.removePrefix("طلب تفعيل: "),
                username = parts.getOrNull(1).orEmpty(),
                phone = parts.getOrNull(2).orEmpty(),
                packageId = parts.getOrNull(3).orEmpty(),
                packageName = parts.getOrNull(4).orEmpty(),
                requestedBy = task.assigneeName ?: "البوابة / المدير الفرعي",
                status = status,
                notes = parts.getOrNull(5).orEmpty()
            )
        }
    }
}
