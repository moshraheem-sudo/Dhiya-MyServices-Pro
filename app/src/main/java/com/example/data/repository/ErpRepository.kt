package com.example.data.repository

import android.content.Context
import android.os.Build
import com.example.R
import com.example.core.firebase.OperationType
import com.example.core.firebase.handleFirestoreError
import com.example.core.utils.todayKey
import com.example.data.model.AppNotification
import com.example.data.model.CardStatus
import com.example.data.model.Company
import com.example.data.model.DeletedSubscriberDebt
import com.example.data.model.FinancialTransaction
import com.example.data.model.MessageChannel
import com.example.data.model.MessageLog
import com.example.data.model.NetworkDevice
import com.example.data.model.NotificationCategory
import com.example.data.model.PaymentMode
import com.example.data.model.PortalSettings
import com.example.data.model.ProviderType
import com.example.data.model.RegisteredDevice
import com.example.data.model.ScratchCard
import com.example.data.model.ServicePackage
import com.example.data.model.Subscriber
import com.example.data.model.SubscriberStatus
import com.example.data.model.SubscriptionStatus
import com.example.data.model.TransactionType
import com.example.data.model.UserAccount
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.UUID

class ErpRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")

    private fun userDoc(uid: String) = db.collection("users").document(uid)

    private inline fun <reified T> observeSubcollection(
        uid: String,
        subcollection: String
    ): Flow<List<T>> = flow {
        val path = "users/$uid/$subcollection"
        emitAll(
            userDoc(uid).collection(subcollection)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(T::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val ex = firestoreError ?: (error as? Exception)
                    if (ex != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(ex, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeUserAccount(uid: String): Flow<UserAccount?> = flow {
        val path = "users/$uid"
        emitAll(
            userDoc(uid).snapshots()
                .map { snap ->
                    if (snap.exists()) snap.toObject(UserAccount::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    else null
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val ex = firestoreError ?: (error as? Exception)
                    if (ex != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(ex, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    fun observeDevices(uid: String): Flow<List<RegisteredDevice>> = observeSubcollection(uid, "devices")
    fun observeCompanies(uid: String): Flow<List<Company>> = observeSubcollection(uid, "companies")
    fun observePackages(uid: String): Flow<List<ServicePackage>> = observeSubcollection(uid, "packages")
    fun observeSubscribers(uid: String): Flow<List<Subscriber>> = observeSubcollection(uid, "subscribers")
    fun observeCards(uid: String): Flow<List<ScratchCard>> = observeSubcollection(uid, "cards")
    fun observeNetworkDevices(uid: String): Flow<List<NetworkDevice>> = observeSubcollection(uid, "networkDevices")
    fun observeNotifications(uid: String): Flow<List<AppNotification>> = observeSubcollection(uid, "notifications")
    fun observeMessageLogs(uid: String): Flow<List<MessageLog>> = observeSubcollection(uid, "messageLogs")
    fun observePortalSettings(uid: String): Flow<List<PortalSettings>> = observeSubcollection(uid, "portalSettings")

    suspend fun ensureUserAndDeviceInitialized(): Result<Unit> {
        var path = "users"
        return try {
            val user = auth.currentUser ?: error("Not authenticated")
            val uid = user.uid
            path = "users/$uid"
            val doc = userDoc(uid).get().await()
            if (!doc.exists()) {
                val account = UserAccount(
                    userId = uid,
                    displayName = user.displayName?.takeIf { it.isNotBlank() } ?: "مدير النظام",
                    email = user.email?.takeIf { it.isNotBlank() } ?: "$uid@myservices.app",
                    planType = "TRIAL",
                    trialDaysLeft = 14L,
                    subscriptionStatus = SubscriptionStatus.ACTIVE.name,
                    extraSeats = 2L,
                    aiDailyCount = 0L,
                    aiLastResetDay = todayKey(),
                    aiConsentAccepted = false
                )
                userDoc(uid).set(account.toCreateMap()).await()
            }
            val deviceId = "dev_${Build.MODEL.replace(Regex("[^a-zA-Z0-9_]"), "_").take(32)}"
            val devRef = userDoc(uid).collection("devices").document(deviceId)
            val devSnap = devRef.get().await()
            if (!devSnap.exists()) {
                val dev = RegisteredDevice(
                    userId = uid,
                    deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".take(100),
                    model = Build.MODEL.take(100),
                    currentDevice = true,
                    lastActiveText = "الآن"
                )
                devRef.set(dev.toCreateMap()).await()
            } else {
                devRef.update(
                    mapOf(
                        "currentDevice" to true,
                        "lastActiveText" to "الآن",
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun activateSubscriptionCode(code: String, extraSeatsToAdd: Long = 0L): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            require(code.isNotBlank()) { "رمز التفعيل مطلوب" }
            path = "users/$uid"
            val snap = userDoc(uid).get().await()
            val currentSeats = snap.getLong("extraSeats") ?: 2L
            userDoc(uid).update(
                mapOf(
                    "planType" to "PRO",
                    "subscriptionStatus" to SubscriptionStatus.ACTIVE.name,
                    "trialDaysLeft" to 365L,
                    "extraSeats" to (currentSeats + extraSeatsToAdd).coerceAtLeast(0L),
                    "activationCode" to code.trim().take(64),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateAiUsageAndConsent(
        consentAccepted: Boolean? = null,
        incrementDailyCount: Boolean = false
    ): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            path = "users/$uid"
            val snap = userDoc(uid).get().await()
            val today = todayKey()
            val storedDay = snap.getString("aiLastResetDay").orEmpty()
            val currentCount = if (storedDay == today) (snap.getLong("aiDailyCount") ?: 0L) else 0L
            val updates = mutableMapOf<String, Any>(
                "aiLastResetDay" to today,
                "aiDailyCount" to (if (incrementDailyCount) currentCount + 1L else currentCount),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (consentAccepted != null) {
                updates["aiConsentAccepted"] = consentAccepted
            }
            userDoc(uid).update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun removeRegisteredDevice(deviceId: String): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            path = "users/$uid/devices/$deviceId"
            userDoc(uid).collection("devices").document(deviceId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun saveCompany(company: Company): Result<String> {
        var path = "users"
        return try {
            val uid = requireUserId()
            require(company.name.isNotBlank()) { "اسم الشركة مطلوب" }
            val col = userDoc(uid).collection("companies")
            val id = company.id.ifBlank { col.document().id }
            path = "users/$uid/companies/$id"
            val docRef = col.document(id)
            if (company.id.isBlank()) {
                val code = company.agentCode.ifBlank {
                    "ISP-${UUID.randomUUID().toString().take(5).uppercase()}"
                }
                val newComp = company.copy(userId = uid, agentCode = code)
                docRef.set(newComp.toCreateMap()).await()
                val portal = PortalSettings(userId = uid, companyId = id)
                userDoc(uid).collection("portalSettings").document(id).set(portal.toCreateMap()).await()
            } else {
                val updates = mapOf(
                    "name" to company.name.take(100),
                    "providerType" to company.providerType,
                    "subscriptionStatus" to company.subscriptionStatus,
                    "agentCode" to company.agentCode.take(32),
                    "portalEnabled" to company.portalEnabled,
                    "whatsappConnected" to company.whatsappConnected,
                    "cashboxOpeningBalance" to company.cashboxOpeningBalance,
                    "networkName" to company.networkName?.take(100),
                    "portalBio" to company.portalBio?.take(500),
                    "supportPhone" to company.supportPhone?.take(40),
                    "whatsappNumber" to company.whatsappNumber?.take(40),
                    "facebookUrl" to company.facebookUrl?.take(200),
                    "instagramHandle" to company.instagramHandle?.take(100),
                    "telegramHandle" to company.telegramHandle?.take(100),
                    "providerEndpoint" to company.providerEndpoint?.take(200),
                    "providerUsername" to company.providerUsername?.take(100),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null } as Map<String, Any>
                docRef.update(updates).await()
            }
            Result.success(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteCompany(companyId: String): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            path = "users/$uid/companies/$companyId"
            userDoc(uid).collection("companies").document(companyId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun savePackage(pkg: ServicePackage): Result<String> {
        var path = "users"
        return try {
            val uid = requireUserId()
            require(pkg.name.isNotBlank() && pkg.companyId.isNotBlank()) { "بيانات الباقة غير مكتملة" }
            val col = userDoc(uid).collection("packages")
            val id = pkg.id.ifBlank { col.document().id }
            path = "users/$uid/packages/$id"
            if (pkg.id.isBlank()) {
                col.document(id).set(pkg.copy(userId = uid).toCreateMap()).await()
            } else {
                val updates = mapOf(
                    "companyId" to pkg.companyId,
                    "name" to pkg.name.take(100),
                    "providerType" to pkg.providerType.take(40),
                    "speedMbps" to pkg.speedMbps.coerceAtLeast(0L),
                    "durationDays" to pkg.durationDays.coerceAtLeast(1L),
                    "purchaseCost" to pkg.purchaseCost.coerceAtLeast(0.0),
                    "sellingPrice" to pkg.sellingPrice.coerceAtLeast(0.0),
                    "subManagerPrice" to pkg.subManagerPrice.coerceAtLeast(0.0),
                    "portalVisible" to pkg.portalVisible,
                    "sortOrder" to pkg.sortOrder,
                    "portalDescription" to pkg.portalDescription?.take(300),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null } as Map<String, Any>
                col.document(id).update(updates).await()
            }
            Result.success(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun deletePackage(packageId: String): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            path = "users/$uid/packages/$packageId"
            userDoc(uid).collection("packages").document(packageId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun saveSubscriber(
        subscriber: Subscriber,
        activationPaymentMode: PaymentMode? = null,
        paidAmount: Double = 0.0,
        purchaseCost: Double = 0.0,
        actorName: String = "المدير"
    ): Result<String> {
        var path = "users"
        return try {
            val uid = requireUserId()
            require(subscriber.fullName.isNotBlank() && subscriber.username.isNotBlank()) {
                "الاسم واسم المستخدم مطلوبان"
            }
            val col = userDoc(uid).collection("subscribers")
            val isNew = subscriber.id.isBlank()
            val id = if (isNew) col.document().id else subscriber.id
            path = "users/$uid/subscribers/$id"
            if (isNew) {
                col.document(id).set(subscriber.copy(userId = uid).toCreateMap()).await()
                if (activationPaymentMode != null && subscriber.packagePrice > 0.0) {
                    val effectivePrice = subscriber.effectiveRenewalPrice(subscriber.packagePrice)
                    val deferred = (effectivePrice - paidAmount).coerceAtLeast(0.0)
                    val tx = FinancialTransaction(
                        userId = uid,
                        companyId = subscriber.companyId,
                        type = TransactionType.ACTIVATION.name,
                        paymentMode = activationPaymentMode.name,
                        title = "تفعيل اشتراك: ${subscriber.fullName} (${subscriber.packageName})",
                        amount = paidAmount,
                        costAmount = purchaseCost,
                        profitAmount = effectivePrice - purchaseCost,
                        actorName = actorName,
                        subscriberId = id,
                        subscriberName = subscriber.fullName,
                        notes = if (deferred > 0) "مبلغ مؤجل مضاف للدين: $deferred" else null
                    )
                    userDoc(uid).collection("transactions").document().set(tx.toCreateMap()).await()
                }
            } else {
                val updates = mapOf(
                    "companyId" to subscriber.companyId,
                    "fullName" to subscriber.fullName.take(120),
                    "username" to subscriber.username.take(80),
                    "phone" to subscriber.phone.take(40),
                    "packageId" to subscriber.packageId.take(128),
                    "packageName" to subscriber.packageName.take(100),
                    "status" to subscriber.status,
                    "online" to subscriber.online,
                    "withoutInternet" to subscriber.withoutInternet,
                    "neglected" to subscriber.neglected,
                    "telegramLinked" to subscriber.telegramLinked,
                    "debtAmount" to subscriber.debtAmount.coerceAtLeast(0.0),
                    "creditBalance" to subscriber.creditBalance.coerceAtLeast(0.0),
                    "fixedPrice" to subscriber.fixedPrice.coerceAtLeast(0.0),
                    "discountAmount" to subscriber.discountAmount.coerceAtLeast(0.0),
                    "packagePrice" to subscriber.packagePrice.coerceAtLeast(0.0),
                    "remainingDays" to subscriber.remainingDays,
                    "expiryDateMillis" to subscriber.expiryDateMillis,
                    "downloadGb" to subscriber.downloadGb.coerceAtLeast(0.0),
                    "uploadGb" to subscriber.uploadGb.coerceAtLeast(0.0),
                    "nickname" to subscriber.nickname?.take(80),
                    // Phase 7A: password never written to Firestore (local-only legacy field).
                    "managerId" to subscriber.managerId?.take(128),
                    "managerName" to subscriber.managerName?.take(100),
                    "area" to subscriber.area?.take(100),
                    "ipAddress" to subscriber.ipAddress?.take(64),
                    "macAddress" to subscriber.macAddress?.take(64),
                    "sessionDurationText" to subscriber.sessionDurationText?.take(60),
                    "lastSeenText" to subscriber.lastSeenText?.take(60),
                    "deviceModel" to subscriber.deviceModel?.take(100),
                    "sector" to subscriber.sector?.take(80),
                    "ponPort" to subscriber.ponPort?.take(80),
                    "latitude" to subscriber.latitude,
                    "longitude" to subscriber.longitude,
                    "notes" to subscriber.notes?.take(500),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null } as Map<String, Any>
                col.document(id).update(updates).await()
            }
            Result.success(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun renewSubscriber(
        subscriber: Subscriber,
        pkg: ServicePackage,
        paymentMode: PaymentMode,
        paidAmount: Double,
        startAfterCurrentExpiry: Boolean,
        cardIdToUse: String? = null,
        actorName: String = "المدير"
    ): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            path = "users/$uid/subscribers/${subscriber.id}"
            val effectivePrice = subscriber.effectiveRenewalPrice(pkg.sellingPrice)
            var actualPaid = paidAmount.coerceAtLeast(0.0)
            var newCredit = subscriber.creditBalance
            var addedDebt = 0.0

            when (paymentMode) {
                PaymentMode.CASH -> actualPaid = effectivePrice
                PaymentMode.CREDIT -> {
                    actualPaid = 0.0
                    addedDebt = effectivePrice
                }
                PaymentMode.PARTIAL -> {
                    actualPaid = paidAmount.coerceIn(0.0, effectivePrice)
                    addedDebt = (effectivePrice - actualPaid).coerceAtLeast(0.0)
                }
                PaymentMode.BALANCE -> {
                    val usedFromBalance = effectivePrice.coerceAtMost(subscriber.creditBalance)
                    newCredit = (subscriber.creditBalance - usedFromBalance).coerceAtLeast(0.0)
                    addedDebt = (effectivePrice - usedFromBalance).coerceAtLeast(0.0)
                    actualPaid = usedFromBalance
                }
                PaymentMode.CARD -> {
                    require(!cardIdToUse.isNullOrBlank()) { "يرجى اختيار كارت شحن صالح" }
                    actualPaid = effectivePrice
                }
            }

            val now = System.currentTimeMillis()
            val baseMillis = if (startAfterCurrentExpiry && subscriber.expiryDateMillis > now) {
                subscriber.expiryDateMillis
            } else {
                now
            }
            val newExpiry = baseMillis + pkg.durationDays * 86_400_000L
            val newRemaining = ((newExpiry - now) / 86_400_000L).coerceAtLeast(0L)

            userDoc(uid).collection("subscribers").document(subscriber.id).update(
                mapOf(
                    "packageId" to pkg.id,
                    "packageName" to pkg.name,
                    "packagePrice" to pkg.sellingPrice,
                    "status" to SubscriberStatus.ACTIVE.name,
                    "online" to true,
                    "withoutInternet" to false,
                    "debtAmount" to (subscriber.debtAmount + addedDebt).coerceAtLeast(0.0),
                    "creditBalance" to newCredit,
                    "expiryDateMillis" to newExpiry,
                    "remainingDays" to newRemaining,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            if (!cardIdToUse.isNullOrBlank()) {
                userDoc(uid).collection("cards").document(cardIdToUse).update(
                    mapOf(
                        "status" to CardStatus.USED.name,
                        "usedBySubscriberId" to subscriber.id,
                        "usedBySubscriberName" to subscriber.fullName,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }

            val tx = FinancialTransaction(
                userId = uid,
                companyId = subscriber.companyId,
                type = TransactionType.RENEWAL.name,
                paymentMode = paymentMode.name,
                title = "تجديد اشتراك: ${subscriber.fullName} (${pkg.name})",
                amount = actualPaid,
                costAmount = pkg.purchaseCost,
                profitAmount = effectivePrice - pkg.purchaseCost,
                actorName = actorName,
                subscriberId = subscriber.id,
                subscriberName = subscriber.fullName,
                notes = if (addedDebt > 0) "متبقي بالدين: $addedDebt" else null
            )
            userDoc(uid).collection("transactions").document().set(tx.toCreateMap()).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun extendSubscriber(
        subscriber: Subscriber,
        extraDays: Long,
        feeAmount: Double = 0.0,
        actorName: String = "المدير"
    ): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            require(extraDays > 0L) { "عدد أيام التمديد يجب أن يكون أكبر من صفر" }
            path = "users/$uid/subscribers/${subscriber.id}"
            val now = System.currentTimeMillis()
            val base = maxOf(subscriber.expiryDateMillis, now)
            val newExpiry = base + extraDays * 86_400_000L
            val newRemaining = ((newExpiry - now) / 86_400_000L).coerceAtLeast(0L)
            userDoc(uid).collection("subscribers").document(subscriber.id).update(
                mapOf(
                    "status" to SubscriberStatus.ACTIVE.name,
                    "expiryDateMillis" to newExpiry,
                    "remainingDays" to newRemaining,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            val tx = FinancialTransaction(
                userId = uid,
                companyId = subscriber.companyId,
                type = TransactionType.EXTENSION.name,
                paymentMode = PaymentMode.CASH.name,
                title = "تمديد اشتراك $extraDays يوم: ${subscriber.fullName}",
                amount = feeAmount.coerceAtLeast(0.0),
                costAmount = 0.0,
                profitAmount = feeAmount.coerceAtLeast(0.0),
                actorName = actorName,
                subscriberId = subscriber.id,
                subscriberName = subscriber.fullName
            )
            userDoc(uid).collection("transactions").document().set(tx.toCreateMap()).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun paySubscriberDebtOrAddCredit(
        subscriber: Subscriber,
        amount: Double,
        isAddDebt: Boolean = false,
        isAddCredit: Boolean = false,
        actorName: String = "المدير",
        notes: String? = null
    ): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            require(amount > 0.0) { "المبلغ يجب أن يكون أكبر من صفر" }
            path = "users/$uid/subscribers/${subscriber.id}"
            val newDebt: Double
            val newCredit: Double
            val txType: TransactionType
            val title: String
            when {
                isAddDebt -> {
                    newDebt = subscriber.debtAmount + amount
                    newCredit = subscriber.creditBalance
                    txType = TransactionType.DEBT_ADD
                    title = "إضافة دين على: ${subscriber.fullName}"
                }
                isAddCredit -> {
                    newDebt = subscriber.debtAmount
                    newCredit = subscriber.creditBalance + amount
                    txType = TransactionType.CREDIT_ADD
                    title = "إضافة رصيد دائن: ${subscriber.fullName}"
                }
                else -> {
                    val paidTowardDebt = amount.coerceAtMost(subscriber.debtAmount)
                    val surplus = (amount - paidTowardDebt).coerceAtLeast(0.0)
                    newDebt = (subscriber.debtAmount - paidTowardDebt).coerceAtLeast(0.0)
                    newCredit = subscriber.creditBalance + surplus
                    txType = TransactionType.DEBT_PAY
                    title = "تسديد دين: ${subscriber.fullName}"
                }
            }
            userDoc(uid).collection("subscribers").document(subscriber.id).update(
                mapOf(
                    "debtAmount" to newDebt,
                    "creditBalance" to newCredit,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            val tx = FinancialTransaction(
                userId = uid,
                companyId = subscriber.companyId,
                type = txType.name,
                paymentMode = if (isAddDebt) PaymentMode.CREDIT.name else PaymentMode.CASH.name,
                title = title,
                amount = amount,
                costAmount = 0.0,
                profitAmount = 0.0,
                actorName = actorName,
                subscriberId = subscriber.id,
                subscriberName = subscriber.fullName,
                notes = notes
            )
            userDoc(uid).collection("transactions").document().set(tx.toCreateMap()).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateSubscriberStatusOrPricing(
        subscriberId: String,
        status: SubscriberStatus? = null,
        online: Boolean? = null,
        fixedPrice: Double? = null,
        discountAmount: Double? = null,
        latitude: Double? = null,
        longitude: Double? = null
    ): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            path = "users/$uid/subscribers/$subscriberId"
            val updates = mutableMapOf<String, Any>("updatedAt" to FieldValue.serverTimestamp())
            status?.let { updates["status"] = it.name }
            online?.let { updates["online"] = it }
            fixedPrice?.let {
                updates["fixedPrice"] = it.coerceAtLeast(0.0)
                if (it > 0.0) updates["discountAmount"] = 0.0 // Fixed price overrides discount
            }
            discountAmount?.let { updates["discountAmount"] = it.coerceAtLeast(0.0) }
            latitude?.let { updates["latitude"] = it }
            longitude?.let { updates["longitude"] = it }
            userDoc(uid).collection("subscribers").document(subscriberId).update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    /**
     * Enforces Section 7 business rule: cannot delete subscriber with active debt
     * unless explicitly transferred to DeletedSubscriberDebt ledger.
     */
    suspend fun deleteSubscriber(subscriber: Subscriber, transferDebtToArchive: Boolean): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            path = "users/$uid/subscribers/${subscriber.id}"
            if (subscriber.debtAmount > 0.0 && !transferDebtToArchive) {
                return Result.failure(
                    IllegalStateException("لا يمكن حذف المشترك وعليه دين (${subscriber.debtAmount}). قم بتسديد الدين أو ترحيله إلى ديون المحذوفين.")
                )
            }
            if (subscriber.debtAmount > 0.0 && transferDebtToArchive) {
                val archiveDebt = DeletedSubscriberDebt(
                    userId = uid,
                    companyId = subscriber.companyId,
                    subscriberName = subscriber.fullName,
                    username = subscriber.username,
                    phone = subscriber.phone,
                    remainingDebt = subscriber.debtAmount,
                    deletedAtMillis = System.currentTimeMillis(),
                    notes = "ترحيل تلقائي عند حذف المشترك"
                )
                userDoc(uid).collection("deletedDebts").document().set(archiveDebt.toCreateMap()).await()
            }
            userDoc(uid).collection("subscribers").document(subscriber.id).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun purchaseCardBatch(
        companyId: String,
        pkg: ServicePackage,
        series: String,
        quantity: Int,
        actorName: String = "المدير"
    ): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            require(quantity in 1..50) { "الكمية المسموحة في الدفعة الواحدة بين 1 و 50" }
            path = "users/$uid/cards"
            val batch = db.batch()
            val cardsCol = userDoc(uid).collection("cards")
            repeat(quantity) { idx ->
                val serial = "${series.uppercase()}-${System.currentTimeMillis().toString().takeLast(5)}-${100 + idx}"
                val pin = (10000000..99999999).random().toString()
                val card = ScratchCard(
                    userId = uid,
                    companyId = companyId,
                    series = series,
                    serialNumber = serial,
                    pinCode = pin,
                    packageId = pkg.id,
                    packageName = pkg.name,
                    cost = pkg.purchaseCost,
                    status = CardStatus.UNUSED.name
                )
                batch.set(cardsCol.document(), card.toCreateMap())
            }
            val totalCost = pkg.purchaseCost * quantity
            val tx = FinancialTransaction(
                userId = uid,
                companyId = companyId,
                type = TransactionType.CARD_ORDER.name,
                paymentMode = PaymentMode.CASH.name,
                title = "شراء $quantity كارت (${pkg.name})",
                amount = totalCost,
                costAmount = totalCost,
                profitAmount = 0.0,
                actorName = actorName
            )
            batch.set(userDoc(uid).collection("transactions").document(), tx.toCreateMap())
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun transferCardsToManager(
        cardIds: List<String>,
        managerId: String,
        managerName: String
    ): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            path = "users/$uid/cards"
            val batch = db.batch()
            cardIds.forEach { id ->
                val ref = userDoc(uid).collection("cards").document(id)
                batch.update(
                    ref,
                    mapOf(
                        "assignedManagerId" to managerId,
                        "assignedManagerName" to managerName,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun saveNetworkDevice(device: NetworkDevice): Result<String> {
        var path = "users"
        return try {
            val uid = requireUserId()
            require(device.name.isNotBlank()) { "اسم الجهاز مطلوب" }
            val col = userDoc(uid).collection("networkDevices")
            val id = device.id.ifBlank { col.document().id }
            path = "users/$uid/networkDevices/$id"
            if (device.id.isBlank()) {
                col.document(id).set(device.copy(userId = uid).toCreateMap()).await()
            } else {
                val updates = mapOf(
                    "companyId" to device.companyId,
                    "name" to device.name.take(100),
                    "vendor" to device.vendor,
                    "category" to device.category,
                    "ipAddress" to device.ipAddress.take(64),
                    "macAddress" to device.macAddress.take(64),
                    "online" to device.online,
                    "signalDbm" to device.signalDbm,
                    "ccqPercent" to device.ccqPercent,
                    "lanSpeedMbps" to device.lanSpeedMbps,
                    "opticalRxDbm" to device.opticalRxDbm,
                    "temperatureC" to device.temperatureC,
                    "subscriberId" to device.subscriberId?.take(128),
                    "subscriberName" to device.subscriberName?.take(120),
                    "sector" to device.sector?.take(80),
                    "ponPort" to device.ponPort?.take(80),
                    "lanStatus" to device.lanStatus?.take(40),
                    "lastCheckedText" to device.lastCheckedText?.take(60),
                    "alertMessage" to device.alertMessage?.take(200),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null } as Map<String, Any>
                col.document(id).update(updates).await()
            }
            Result.success(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteNetworkDevice(deviceId: String): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            path = "users/$uid/networkDevices/$deviceId"
            userDoc(uid).collection("networkDevices").document(deviceId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun savePortalSettings(settings: PortalSettings): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            val id = settings.id.ifBlank { settings.companyId }
            path = "users/$uid/portalSettings/$id"
            val docRef = userDoc(uid).collection("portalSettings").document(id)
            val snap = docRef.get().await()
            if (!snap.exists()) {
                docRef.set(settings.copy(userId = uid).toCreateMap()).await()
            } else {
                val updates = mapOf(
                    "showSubscriptionStatus" to settings.showSubscriptionStatus,
                    "showConnectionInfo" to settings.showConnectionInfo,
                    "showUsageStats" to settings.showUsageStats,
                    "showFinancialLedger" to settings.showFinancialLedger,
                    "showDeviceWifiInfo" to settings.showDeviceWifiInfo,
                    "allowQrLogin" to settings.allowQrLogin,
                    "qrExpiryHours" to settings.qrExpiryHours.coerceAtLeast(1L),
                    "autoScheduleEnabled" to settings.autoScheduleEnabled,
                    "reminderDaysBefore" to settings.reminderDaysBefore.coerceAtLeast(1L),
                    "reminderHour" to settings.reminderHour.coerceAtLeast(0L),
                    "dndEnabled" to settings.dndEnabled,
                    "welcomeTemplate" to settings.welcomeTemplate?.take(500),
                    "renewalTemplate" to settings.renewalTemplate?.take(500),
                    "expiryTemplate" to settings.expiryTemplate?.take(500),
                    "debtTemplate" to settings.debtTemplate?.take(500),
                    "lastSubscriberLoginText" to settings.lastSubscriberLoginText?.take(200),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null } as Map<String, Any>
                docRef.update(updates).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun logMessageAndNotify(
        companyId: String,
        channel: MessageChannel,
        recipientName: String,
        recipientPhone: String,
        templateName: String,
        previewText: String,
        notificationTitle: String? = null,
        notificationCategory: NotificationCategory = NotificationCategory.SYSTEM
    ): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            path = "users/$uid/messageLogs"
            val log = MessageLog(
                userId = uid,
                companyId = companyId,
                channel = channel.name,
                recipientName = recipientName,
                recipientPhone = recipientPhone,
                templateName = templateName,
                previewText = previewText,
                status = "SENT",
                sentAtMillis = System.currentTimeMillis()
            )
            userDoc(uid).collection("messageLogs").document().set(log.toCreateMap()).await()
            if (!notificationTitle.isNullOrBlank()) {
                val notif = AppNotification(
                    userId = uid,
                    companyId = companyId,
                    category = notificationCategory.name,
                    title = notificationTitle,
                    body = previewText.take(200),
                    read = false
                )
                userDoc(uid).collection("notifications").document().set(notif.toCreateMap()).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun addNotification(
        companyId: String,
        category: NotificationCategory,
        title: String,
        body: String
    ): Result<String> {
        var path = "users"
        return try {
            val uid = requireUserId()
            val ref = userDoc(uid).collection("notifications").document()
            path = "users/$uid/notifications/${ref.id}"
            val notif = AppNotification(
                id = ref.id,
                userId = uid,
                companyId = companyId,
                category = category.name,
                title = title.take(160),
                body = body.take(240),
                read = false
            )
            ref.set(notif.toCreateMap()).await()
            Result.success(ref.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun markNotificationRead(notifId: String, allIds: List<String> = emptyList()): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            path = "users/$uid/notifications"
            if (allIds.isNotEmpty()) {
                val batch = db.batch()
                allIds.forEach { id ->
                    batch.update(
                        userDoc(uid).collection("notifications").document(id),
                        mapOf("read" to true, "updatedAt" to FieldValue.serverTimestamp())
                    )
                }
                batch.commit().await()
            } else {
                userDoc(uid).collection("notifications").document(notifId).update(
                    mapOf("read" to true, "updatedAt" to FieldValue.serverTimestamp())
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }
}
