package com.example.data.repository

import android.content.Context
import com.example.R
import com.example.core.firebase.OperationType
import com.example.core.firebase.handleFirestoreError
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
import com.example.data.model.MovementType
import com.example.data.model.NetworkDevice
import com.example.data.model.NotificationCategory
import com.example.data.model.PaymentMode
import com.example.data.model.PortalSettings
import com.example.data.model.ProviderType
import com.example.data.model.RecurrenceFrequency
import com.example.data.model.RecurringExpense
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
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject

data class PosCartLine(
    val item: InventoryItem,
    val quantity: Long
)

class FinanceAndInventoryRepository(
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

    fun observeTransactions(uid: String): Flow<List<FinancialTransaction>> = observeSubcollection(uid, "transactions")
    fun observeRecurringExpenses(uid: String): Flow<List<RecurringExpense>> = observeSubcollection(uid, "recurringExpenses")
    fun observeSettlements(uid: String): Flow<List<SettlementRecord>> = observeSubcollection(uid, "settlements")
    fun observeDeletedDebts(uid: String): Flow<List<DeletedSubscriberDebt>> = observeSubcollection(uid, "deletedDebts")
    fun observeInventoryItems(uid: String): Flow<List<InventoryItem>> = observeSubcollection(uid, "inventoryItems")
    fun observeSales(uid: String): Flow<List<SaleRecord>> = observeSubcollection(uid, "sales")
    fun observeStockMovements(uid: String): Flow<List<StockMovement>> = observeSubcollection(uid, "stockMovements")
    fun observeTeamMembers(uid: String): Flow<List<TeamMember>> = observeSubcollection(uid, "teamMembers")
    fun observeFieldTasks(uid: String): Flow<List<FieldTask>> = observeSubcollection(uid, "fieldTasks")

    suspend fun addExpense(
        companyId: String,
        title: String,
        amount: Double,
        actorName: String,
        notes: String? = null
    ): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            require(title.isNotBlank() && amount > 0.0) { "العنوان والمبلغ مطلوبان" }
            path = "users/$uid/transactions"
            val tx = FinancialTransaction(
                userId = uid,
                companyId = companyId,
                type = TransactionType.EXPENSE.name,
                paymentMode = PaymentMode.CASH.name,
                title = title.trim(),
                amount = amount,
                costAmount = 0.0,
                profitAmount = -amount,
                actorName = actorName,
                notes = notes
            )
            userDoc(uid).collection("transactions").document().set(tx.toCreateMap()).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun cancelOrDeleteTransaction(txId: String, cancelOnly: Boolean = true): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            path = "users/$uid/transactions/$txId"
            val ref = userDoc(uid).collection("transactions").document(txId)
            if (cancelOnly) {
                ref.update(mapOf("cancelled" to true, "updatedAt" to FieldValue.serverTimestamp())).await()
            } else {
                ref.delete().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun payDeletedSubscriberDebt(debt: DeletedSubscriberDebt, paidAmount: Double, actorName: String): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            require(paidAmount > 0.0) { "المبلغ يجب أن يكون أكبر من صفر" }
            path = "users/$uid/deletedDebts/${debt.id}"
            val remaining = (debt.remainingDebt - paidAmount).coerceAtLeast(0.0)
            userDoc(uid).collection("deletedDebts").document(debt.id).update(
                mapOf("remainingDebt" to remaining, "updatedAt" to FieldValue.serverTimestamp())
            ).await()
            val tx = FinancialTransaction(
                userId = uid,
                companyId = debt.companyId,
                type = TransactionType.DEBT_PAY.name,
                paymentMode = PaymentMode.CASH.name,
                title = "تسديد دين مشترك محذوف: ${debt.subscriberName}",
                amount = paidAmount,
                costAmount = 0.0,
                profitAmount = 0.0,
                actorName = actorName,
                subscriberName = debt.subscriberName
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

    suspend fun saveRecurringExpense(expense: RecurringExpense): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            require(expense.title.isNotBlank() && expense.amount > 0.0) { "بيانات المصروف الثابت مطلوبة" }
            val col = userDoc(uid).collection("recurringExpenses")
            val id = expense.id.ifBlank { col.document().id }
            path = "users/$uid/recurringExpenses/$id"
            if (expense.id.isBlank()) {
                col.document(id).set(expense.copy(userId = uid).toCreateMap()).await()
            } else {
                val updates = mapOf(
                    "title" to expense.title.take(120),
                    "category" to expense.category,
                    "amount" to expense.amount,
                    "frequency" to expense.frequency,
                    "autoAdd" to expense.autoAdd,
                    "paused" to expense.paused,
                    "nextDueMillis" to expense.nextDueMillis,
                    "notes" to expense.notes?.take(300),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null } as Map<String, Any>
                col.document(id).update(updates).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun processRecurringExpenseAction(
        expense: RecurringExpense,
        recordTransactionNow: Boolean,
        skipNextDue: Boolean,
        togglePause: Boolean,
        actorName: String = "المدير"
    ): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            path = "users/$uid/recurringExpenses/${expense.id}"
            val freqMonths = enumValues<RecurrenceFrequency>().firstOrNull { it.name == expense.frequency }?.months ?: 1
            val nextMillis = expense.nextDueMillis + freqMonths * 30L * 86_400_000L
            val updates = mutableMapOf<String, Any>("updatedAt" to FieldValue.serverTimestamp())
            if (togglePause) {
                updates["paused"] = !expense.paused
            }
            if (recordTransactionNow || skipNextDue) {
                updates["nextDueMillis"] = nextMillis
            }
            userDoc(uid).collection("recurringExpenses").document(expense.id).update(updates).await()
            if (recordTransactionNow) {
                val tx = FinancialTransaction(
                    userId = uid,
                    companyId = expense.companyId,
                    type = TransactionType.RECURRING_EXPENSE.name,
                    paymentMode = PaymentMode.CASH.name,
                    title = "مصروف ثابت: ${expense.title}",
                    amount = expense.amount,
                    costAmount = 0.0,
                    profitAmount = -expense.amount,
                    actorName = actorName
                )
                userDoc(uid).collection("transactions").document().set(tx.toCreateMap()).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun createCashboxSettlement(
        companyId: String,
        openingBalance: Double,
        expectedAmount: Double,
        actualReceived: Double,
        unsettledTxIds: List<String>,
        actorName: String,
        notes: String?
    ): Result<String> {
        var path = "users"
        return try {
            val uid = requireUserId()
            val col = userDoc(uid).collection("settlements")
            val settlementId = col.document().id
            path = "users/$uid/settlements/$settlementId"
            val difference = actualReceived - expectedAmount
            val carried = actualReceived
            val settlement = SettlementRecord(
                userId = uid,
                companyId = companyId,
                openingBalance = openingBalance,
                carriedBalance = carried,
                expectedAmount = expectedAmount,
                actualReceived = actualReceived,
                differenceAmount = difference,
                actorName = actorName.ifBlank { "المدير" },
                cancelled = false,
                settledAtMillis = System.currentTimeMillis(),
                notes = notes
            )
            val batch = db.batch()
            batch.set(col.document(settlementId), settlement.toCreateMap())
            unsettledTxIds.take(400).forEach { txId ->
                batch.update(
                    userDoc(uid).collection("transactions").document(txId),
                    mapOf(
                        "settled" to true,
                        "settlementId" to settlementId,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            batch.update(
                userDoc(uid).collection("companies").document(companyId),
                mapOf(
                    "cashboxOpeningBalance" to carried,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            batch.commit().await()
            Result.success(settlementId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun cancelSettlement(settlement: SettlementRecord, linkedTxIds: List<String>): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            path = "users/$uid/settlements/${settlement.id}"
            val batch = db.batch()
            batch.update(
                userDoc(uid).collection("settlements").document(settlement.id),
                mapOf("cancelled" to true, "updatedAt" to FieldValue.serverTimestamp())
            )
            linkedTxIds.take(400).forEach { txId ->
                batch.update(
                    userDoc(uid).collection("transactions").document(txId),
                    mapOf("settled" to false, "updatedAt" to FieldValue.serverTimestamp())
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

    suspend fun saveInventoryItem(item: InventoryItem): Result<String> {
        var path = "users"
        return try {
            val uid = requireUserId()
            require(item.name.isNotBlank()) { "اسم المادة مطلوب" }
            val col = userDoc(uid).collection("inventoryItems")
            val isNew = item.id.isBlank()
            val id = if (isNew) col.document().id else item.id
            path = "users/$uid/inventoryItems/$id"
            if (isNew) {
                col.document(id).set(item.copy(userId = uid, averageCost = item.unitCost).toCreateMap()).await()
                if (item.quantity > 0L) {
                    val move = StockMovement(
                        userId = uid,
                        companyId = item.companyId,
                        itemId = id,
                        itemName = item.name,
                        movementType = MovementType.PURCHASE.name,
                        quantityDelta = item.quantity,
                        unitCost = item.unitCost,
                        notes = "رصيد افتتاحي"
                    )
                    userDoc(uid).collection("stockMovements").document().set(move.toCreateMap()).await()
                }
            } else {
                col.document(id).update(
                    mapOf(
                        "name" to item.name.take(120),
                        "sku" to item.sku.take(60),
                        "unit" to item.unit.take(40),
                        "sellingPrice" to item.sellingPrice.coerceAtLeast(0.0),
                        "unitCost" to item.unitCost.coerceAtLeast(0.0),
                        "averageCost" to item.averageCost.coerceAtLeast(0.0),
                        "quantity" to item.quantity.coerceAtLeast(0L),
                        "damagedQuantity" to item.damagedQuantity.coerceAtLeast(0L),
                        "faultyQuantity" to item.faultyQuantity.coerceAtLeast(0L),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun applyInventoryStockOperation(
        item: InventoryItem,
        movementType: MovementType,
        qty: Long,
        unitCost: Double = item.unitCost,
        refundAmount: Double = 0.0,
        notes: String? = null,
        actorName: String = "المدير"
    ): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            require(qty > 0L) { "الكمية يجب أن تكون أكبر من صفر" }
            path = "users/$uid/inventoryItems/${item.id}"
            var newQty = item.quantity
            var newDamaged = item.damagedQuantity
            var newFaulty = item.faultyQuantity
            var newAvgCost = item.averageCost
            var delta = 0L

            when (movementType) {
                MovementType.PURCHASE -> {
                    val totalExistingVal = item.quantity * item.averageCost
                    val incomingVal = qty * unitCost
                    newQty = item.quantity + qty
                    newAvgCost = if (newQty > 0L) (totalExistingVal + incomingVal) / newQty else unitCost
                    delta = qty
                }
                MovementType.SURPLUS -> {
                    newQty = item.quantity + qty
                    delta = qty
                }
                MovementType.SHORTAGE -> {
                    require(item.quantity >= qty) { "الكمية المتوفرة غير كافية لتسجيل العجز" }
                    newQty = item.quantity - qty
                    delta = -qty
                }
                MovementType.DAMAGED -> {
                    require(item.quantity >= qty) { "الكمية المتوفرة غير كافية" }
                    newQty = item.quantity - qty
                    newDamaged = item.damagedQuantity + qty
                    delta = -qty
                }
                MovementType.FAULTY -> {
                    require(item.quantity >= qty) { "الكمية المتوفرة غير كافية" }
                    newQty = item.quantity - qty
                    newFaulty = item.faultyQuantity + qty
                    delta = -qty
                }
                MovementType.REPAIRED -> {
                    require(item.faultyQuantity >= qty) { "لا توجد كمية معطلة كافية للإصلاح" }
                    newFaulty = item.faultyQuantity - qty
                    newQty = item.quantity + qty
                    delta = qty
                }
                MovementType.WRITEOFF -> {
                    val fromFaulty = qty.coerceAtMost(item.faultyQuantity)
                    val fromDamaged = (qty - fromFaulty).coerceAtMost(item.damagedQuantity)
                    require(fromFaulty + fromDamaged == qty) { "الكمية المطلوب شطبها تتجاوز التالف والمعطل" }
                    newFaulty -= fromFaulty
                    newDamaged -= fromDamaged
                    delta = -qty
                }
                MovementType.SUPPLIER_RETURN -> {
                    val fromFaulty = qty.coerceAtMost(item.faultyQuantity)
                    val fromStock = (qty - fromFaulty).coerceAtMost(item.quantity)
                    require(fromFaulty + fromStock == qty) { "الكمية غير كافية للإرجاع" }
                    newFaulty -= fromFaulty
                    newQty -= fromStock
                    delta = -qty
                }
                else -> Unit
            }

            val batch = db.batch()
            batch.update(
                userDoc(uid).collection("inventoryItems").document(item.id),
                mapOf(
                    "quantity" to newQty,
                    "damagedQuantity" to newDamaged,
                    "faultyQuantity" to newFaulty,
                    "averageCost" to newAvgCost,
                    "unitCost" to unitCost.coerceAtLeast(0.0),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
            val move = StockMovement(
                userId = uid,
                companyId = item.companyId,
                itemId = item.id,
                itemName = item.name,
                movementType = movementType.name,
                quantityDelta = delta,
                unitCost = unitCost,
                refundAmount = refundAmount,
                notes = notes
            )
            batch.set(userDoc(uid).collection("stockMovements").document(), move.toCreateMap())

            if (movementType == MovementType.PURCHASE) {
                val tx = FinancialTransaction(
                    userId = uid,
                    companyId = item.companyId,
                    type = TransactionType.PURCHASE.name,
                    paymentMode = PaymentMode.CASH.name,
                    title = "شراء مخزون: ${item.name} × $qty",
                    amount = qty * unitCost,
                    costAmount = qty * unitCost,
                    profitAmount = 0.0,
                    actorName = actorName
                )
                batch.set(userDoc(uid).collection("transactions").document(), tx.toCreateMap())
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

    suspend fun completePosSale(
        companyId: String,
        cart: List<PosCartLine>,
        subscriber: Subscriber?,
        walkInName: String,
        paymentType: String, // CASH, DEBT, PARTIAL
        paidAmountInput: Double,
        actorName: String
    ): Result<String> {
        var path = "users"
        return try {
            val uid = requireUserId()
            require(cart.isNotEmpty()) { "السلة فارغة" }
            cart.forEach { line ->
                require(line.quantity > 0L && line.item.quantity >= line.quantity) {
                    "الكمية المتوفرة من ${line.item.name} غير كافية (المتاح: ${line.item.quantity})"
                }
            }
            val totalAmount = cart.sumOf { it.item.sellingPrice * it.quantity }
            val totalCost = cart.sumOf { it.item.averageCost * it.quantity }
            val profit = totalAmount - totalCost
            val paid = when (paymentType) {
                "CASH" -> totalAmount
                "DEBT" -> 0.0
                else -> paidAmountInput.coerceIn(0.0, totalAmount)
            }
            val addedDebt = (totalAmount - paid).coerceAtLeast(0.0)
            if (addedDebt > 0.0) {
                require(subscriber != null) { "البيع بالدين يتطلب اختيار مشترك مسجل" }
            }

            val saleCol = userDoc(uid).collection("sales")
            val saleId = saleCol.document().id
            path = "users/$uid/sales/$saleId"

            val summary = cart.joinToString(" | ") { "${it.item.name} ×${it.quantity}" }
            val customerName = subscriber?.fullName ?: walkInName.ifBlank { "زبون عابر" }
            val sale = SaleRecord(
                userId = uid,
                companyId = companyId,
                customerType = if (subscriber != null) "SUBSCRIBER" else "WALK_IN",
                customerName = customerName,
                paymentType = paymentType,
                totalAmount = totalAmount,
                paidAmount = paid,
                totalCost = totalCost,
                profitAmount = profit,
                itemsSummary = summary,
                cancelled = false,
                soldAtMillis = System.currentTimeMillis(),
                subscriberId = subscriber?.id
            )

            val batch = db.batch()
            batch.set(saleCol.document(saleId), sale.toCreateMap())
            cart.forEach { line ->
                batch.update(
                    userDoc(uid).collection("inventoryItems").document(line.item.id),
                    mapOf(
                        "quantity" to (line.item.quantity - line.quantity).coerceAtLeast(0L),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                val move = StockMovement(
                    userId = uid,
                    companyId = companyId,
                    itemId = line.item.id,
                    itemName = line.item.name,
                    movementType = MovementType.SALE.name,
                    quantityDelta = -line.quantity,
                    unitCost = line.item.averageCost,
                    notes = "فاتورة بيع: $customerName"
                )
                batch.set(userDoc(uid).collection("stockMovements").document(), move.toCreateMap())
            }
            if (subscriber != null && addedDebt > 0.0) {
                batch.update(
                    userDoc(uid).collection("subscribers").document(subscriber.id),
                    mapOf(
                        "debtAmount" to subscriber.debtAmount + addedDebt,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            val tx = FinancialTransaction(
                userId = uid,
                companyId = companyId,
                type = TransactionType.SALE.name,
                paymentMode = if (paymentType == "CASH") PaymentMode.CASH.name else if (paymentType == "DEBT") PaymentMode.CREDIT.name else PaymentMode.PARTIAL.name,
                title = "بيع مواد ($customerName): $summary".take(160),
                amount = paid,
                costAmount = totalCost,
                profitAmount = profit,
                actorName = actorName,
                subscriberId = subscriber?.id,
                subscriberName = customerName
            )
            batch.set(userDoc(uid).collection("transactions").document(), tx.toCreateMap())
            batch.commit().await()
            Result.success(saleId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun cancelSale(
        sale: SaleRecord,
        subscriber: Subscriber?,
        refundToCreditBalance: Boolean
    ): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            require(!sale.cancelled) { "الفاتورة ملغاة مسبقاً" }
            path = "users/$uid/sales/${sale.id}"
            val batch = db.batch()
            batch.update(
                userDoc(uid).collection("sales").document(sale.id),
                mapOf("cancelled" to true, "notes" to "تم إلغاء الفاتورة", "updatedAt" to FieldValue.serverTimestamp())
            )
            if (subscriber != null) {
                val debtPortion = (sale.totalAmount - sale.paidAmount).coerceAtLeast(0.0)
                val newDebt = (subscriber.debtAmount - debtPortion).coerceAtLeast(0.0)
                val newCredit = if (refundToCreditBalance) {
                    subscriber.creditBalance + sale.paidAmount
                } else {
                    subscriber.creditBalance
                }
                batch.update(
                    userDoc(uid).collection("subscribers").document(subscriber.id),
                    mapOf(
                        "debtAmount" to newDebt,
                        "creditBalance" to newCredit,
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

    suspend fun saveTeamMember(member: TeamMember): Result<String> {
        var path = "users"
        return try {
            val uid = requireUserId()
            require(member.name.isNotBlank()) { "اسم العضو مطلوب" }
            val col = userDoc(uid).collection("teamMembers")
            val id = member.id.ifBlank { col.document().id }
            path = "users/$uid/teamMembers/$id"
            if (member.id.isBlank()) {
                col.document(id).set(member.copy(userId = uid).toCreateMap()).await()
            } else {
                val updates = mapOf(
                    "name" to member.name.take(100),
                    "role" to member.role,
                    "phone" to member.phone.take(40),
                    "active" to member.active,
                    "balance" to member.balance,
                    "debt" to member.debt.coerceAtLeast(0.0),
                    "points" to member.points.coerceAtLeast(0L),
                    "cashLimit" to member.cashLimit.coerceAtLeast(0.0),
                    "debtLimit" to member.debtLimit.coerceAtLeast(0.0),
                    "restrictionsEnabled" to member.restrictionsEnabled,
                    "canManageSubscribers" to member.canManageSubscribers,
                    "canRenew" to member.canRenew,
                    "canCollectDebt" to member.canCollectDebt,
                    "canDeleteSubscriber" to member.canDeleteSubscriber,
                    "canViewReports" to member.canViewReports,
                    "canSettleCashbox" to member.canSettleCashbox,
                    "salaryAmount" to member.salaryAmount.coerceAtLeast(0.0),
                    "supervisorName" to member.supervisorName?.take(100),
                    "telegramHandle" to member.telegramHandle?.take(80),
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

    suspend fun performTeamFinancialAction(
        member: TeamMember,
        actionType: String, // RECHARGE, WITHDRAW, ADD_POINTS, PAY_DEBT, ADVANCE, LOAN, SALARY_DEDUCT
        amount: Double,
        pointsDelta: Long = 0L,
        actorName: String = "المدير"
    ): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            path = "users/$uid/teamMembers/${member.id}"
            var newBal = member.balance
            var newDebt = member.debt
            var newPoints = member.points
            var title = ""

            when (actionType) {
                "RECHARGE" -> {
                    newBal += amount
                    title = "شحن رصيد للمدير ${member.name}"
                }
                "WITHDRAW" -> {
                    newBal = (newBal - amount)
                    title = "سحب رصيد من ${member.name}"
                }
                "ADD_POINTS" -> {
                    newPoints += pointsDelta
                    title = "إضافة $pointsDelta نقطة لـ ${member.name}"
                }
                "PAY_DEBT" -> {
                    newDebt = (newDebt - amount).coerceAtLeast(0.0)
                    title = "تسديد دين فريق: ${member.name}"
                }
                "ADVANCE" -> {
                    newDebt += amount
                    title = "سلفة موظف: ${member.name}"
                }
                "LOAN" -> {
                    newDebt += amount
                    title = "قرض موظف: ${member.name}"
                }
                "SALARY_DEDUCT" -> {
                    newDebt = (newDebt - amount).coerceAtLeast(0.0)
                    title = "استقطاع من الراتب: ${member.name}"
                }
                "BONUS" -> {
                    newBal += amount
                    title = "مكافأة موظف: ${member.name}"
                }
                "DEDUCTION" -> {
                    newDebt += amount
                    title = "خصم إداري: ${member.name}"
                }
            }

            userDoc(uid).collection("teamMembers").document(member.id).update(
                mapOf(
                    "balance" to newBal,
                    "debt" to newDebt,
                    "points" to newPoints.coerceAtLeast(0L),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            val tx = FinancialTransaction(
                userId = uid,
                companyId = member.companyId,
                type = TransactionType.EMPLOYEE_TX.name,
                paymentMode = PaymentMode.CASH.name,
                title = title,
                amount = amount.coerceAtLeast(0.0),
                costAmount = 0.0,
                profitAmount = 0.0,
                actorName = actorName,
                employeeId = member.id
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

    suspend fun deleteTeamMember(memberId: String): Result<Unit> {
        var path = "users"
        return try {
            val uid = requireUserId()
            path = "users/$uid/teamMembers/$memberId"
            userDoc(uid).collection("teamMembers").document(memberId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun saveFieldTask(task: FieldTask): Result<String> {
        var path = "users"
        return try {
            val uid = requireUserId()
            require(task.title.isNotBlank()) { "عنوان المهمة مطلوب" }
            val col = userDoc(uid).collection("fieldTasks")
            val id = task.id.ifBlank { col.document().id }
            path = "users/$uid/fieldTasks/$id"
            val docRef = col.document(id)
            if (task.id.isBlank() || !docRef.get().await().exists()) {
                docRef.set(task.copy(id = id, userId = uid).toCreateMap()).await()
            } else {
                val updates = mapOf(
                    "title" to task.title.take(160),
                    "taskType" to task.taskType,
                    "priority" to task.priority,
                    "status" to task.status,
                    "description" to task.description?.take(500),
                    "subscriberId" to task.subscriberId?.take(128),
                    "subscriberName" to task.subscriberName?.take(120),
                    "assigneeId" to task.assigneeId?.take(128),
                    "assigneeName" to task.assigneeName?.take(100),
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

    /**
     * Optional user-triggered sample ISP workspace initialization so the operator can
     * immediately explore and test all 18 ERP modules with coherent Iraqi ISP data.
     */
    suspend fun seedSampleIspWorkspace(): Result<String> {
        var path = "users"
        return try {
            val uid = requireUserId()
            path = "users/$uid/companies"
            val now = System.currentTimeMillis()
            val compId = userDoc(uid).collection("companies").document().id
            val batch = db.batch()

            val company = Company(
                userId = uid,
                name = "شركة النور للإنترنت والألياف",
                providerType = ProviderType.SAS4.name,
                subscriptionStatus = SubscriptionStatus.ACTIVE.name,
                agentCode = "NOOR-2026",
                portalEnabled = true,
                whatsappConnected = true,
                cashboxOpeningBalance = 250000.0,
                networkName = "Al-Noor Fiber Net",
                portalBio = "أسرع خدمة إنترنت ألياف ضوئية FTTH في المنطقة بدعم فني 24/7",
                supportPhone = "07701234567",
                whatsappNumber = "+9647701234567",
                telegramHandle = "@alnoor_isp"
            )
            batch.set(userDoc(uid).collection("companies").document(compId), company.toCreateMap())
            batch.set(
                userDoc(uid).collection("portalSettings").document(compId),
                PortalSettings(userId = uid, companyId = compId, lastSubscriberLoginText = "ali_ftth · قبل 12 دقيقة").toCreateMap()
            )

            // Packages
            val pkg1Id = userDoc(uid).collection("packages").document().id
            val pkg2Id = userDoc(uid).collection("packages").document().id
            val pkg3Id = userDoc(uid).collection("packages").document().id
            batch.set(
                userDoc(uid).collection("packages").document(pkg1Id),
                ServicePackage(
                    userId = uid, companyId = compId, name = "Economic 35Mbps",
                    providerType = ProviderType.SAS4.name, speedMbps = 35L, durationDays = 30L,
                    purchaseCost = 15000.0, sellingPrice = 30000.0, subManagerPrice = 22000.0,
                    portalVisible = true, sortOrder = 1L, portalDescription = "باقة منزلية اقتصادية مستقرة"
                ).toCreateMap()
            )
            batch.set(
                userDoc(uid).collection("packages").document(pkg2Id),
                ServicePackage(
                    userId = uid, companyId = compId, name = "Fiber Plus 75Mbps",
                    providerType = ProviderType.SAS4.name, speedMbps = 75L, durationDays = 30L,
                    purchaseCost = 22000.0, sellingPrice = 45000.0, subManagerPrice = 34000.0,
                    portalVisible = true, sortOrder = 2L, portalDescription = "مثالية للألعاب والبث 4K"
                ).toCreateMap()
            )
            batch.set(
                userDoc(uid).collection("packages").document(pkg3Id),
                ServicePackage(
                    userId = uid, companyId = compId, name = "Business Pro 150Mbps",
                    providerType = ProviderType.NATIONAL_FTTH.name, speedMbps = 150L, durationDays = 30L,
                    purchaseCost = 38000.0, sellingPrice = 75000.0, subManagerPrice = 58000.0,
                    portalVisible = true, sortOrder = 3L, portalDescription = "باقة الشركات بسرعة عالية واستقرار تام"
                ).toCreateMap()
            )

            // Team Members
            val mgrId = userDoc(uid).collection("teamMembers").document().id
            val empId = userDoc(uid).collection("teamMembers").document().id
            batch.set(
                userDoc(uid).collection("teamMembers").document(mgrId),
                TeamMember(
                    userId = uid, companyId = compId, name = "كرار العلي",
                    role = TeamRole.SUB_MANAGER.name, phone = "07712223344", active = true,
                    balance = 320000.0, debt = 45000.0, points = 120L,
                    cashLimit = 2000000.0, debtLimit = 500000.0, restrictionsEnabled = false,
                    canManageSubscribers = true, canRenew = true, canCollectDebt = true,
                    canDeleteSubscriber = false, canViewReports = true, canSettleCashbox = false,
                    salaryAmount = 0.0, telegramHandle = "@karrar_mgr"
                ).toCreateMap()
            )
            batch.set(
                userDoc(uid).collection("teamMembers").document(empId),
                TeamMember(
                    userId = uid, companyId = compId, name = "حسين الفني",
                    role = TeamRole.EMPLOYEE.name, phone = "07809998877", active = true,
                    balance = 0.0, debt = 50000.0, points = 40L,
                    cashLimit = 500000.0, debtLimit = 150000.0, restrictionsEnabled = true,
                    canManageSubscribers = true, canRenew = true, canCollectDebt = true,
                    canDeleteSubscriber = false, canViewReports = false, canSettleCashbox = false,
                    salaryAmount = 650000.0, supervisorName = "كرار العلي"
                ).toCreateMap()
            )

            // Subscribers
            val sub1Id = userDoc(uid).collection("subscribers").document().id
            val sub2Id = userDoc(uid).collection("subscribers").document().id
            val sub3Id = userDoc(uid).collection("subscribers").document().id
            val sub4Id = userDoc(uid).collection("subscribers").document().id
            batch.set(
                userDoc(uid).collection("subscribers").document(sub1Id),
                Subscriber(
                    userId = uid, companyId = compId, fullName = "علي حسين الجبوري", username = "ali_ftth",
                    phone = "07705551122", packageId = pkg2Id, packageName = "Fiber Plus 75Mbps",
                    status = SubscriberStatus.ACTIVE.name, online = true, telegramLinked = true,
                    debtAmount = 0.0, creditBalance = 15000.0, packagePrice = 45000.0,
                    remainingDays = 22L, expiryDateMillis = now + 22L * 86_400_000L,
                    downloadGb = 184.5, uploadGb = 41.2, managerId = mgrId, managerName = "كرار العلي",
                    area = "حي الجامعة", ipAddress = "10.20.4.15", macAddress = "A4:2B:8C:11:90:FE",
                    sessionDurationText = "14س 22د", lastSeenText = "متصل الآن",
                    deviceModel = "Huawei HG8245H", sector = "OLT-East-01", ponPort = "PON 0/1/3",
                    latitude = 33.3152, longitude = 44.3661
                ).toCreateMap()
            )
            batch.set(
                userDoc(uid).collection("subscribers").document(sub2Id),
                Subscriber(
                    userId = uid, companyId = compId, fullName = "مصطفى كريم السعدي", username = "mustafa_net",
                    phone = "07803334455", packageId = pkg1Id, packageName = "Economic 35Mbps",
                    status = SubscriberStatus.EXPIRING.name, online = true,
                    debtAmount = 30000.0, packagePrice = 30000.0,
                    remainingDays = 2L, expiryDateMillis = now + 2L * 86_400_000L,
                    downloadGb = 96.0, uploadGb = 18.4, managerId = mgrId, managerName = "كرار العلي",
                    area = "حي الخضراء", ipAddress = "10.20.4.42", macAddress = "C8:3A:35:44:21:0B",
                    sessionDurationText = "4س 10د", lastSeenText = "متصل الآن",
                    deviceModel = "Ubiquiti LiteBeam M5", sector = "Tower-North-S2"
                ).toCreateMap()
            )
            batch.set(
                userDoc(uid).collection("subscribers").document(sub3Id),
                Subscriber(
                    userId = uid, companyId = compId, fullName = "سارة محمد العبيدي", username = "sara_pro",
                    phone = "07718889900", packageId = pkg3Id, packageName = "Business Pro 150Mbps",
                    status = SubscriberStatus.EXPIRED.name, online = false,
                    debtAmount = 75000.0, fixedPrice = 70000.0, packagePrice = 75000.0,
                    remainingDays = 0L, expiryDateMillis = now - 2L * 86_400_000L,
                    downloadGb = 412.8, uploadGb = 92.1, area = "المنصور",
                    ipAddress = "10.20.8.19", macAddress = "D4:6E:0E:77:12:CA",
                    lastSeenText = "منذ يومين", deviceModel = "ZTE F660", sector = "OLT-West-02", ponPort = "PON 0/2/1"
                ).toCreateMap()
            )
            batch.set(
                userDoc(uid).collection("subscribers").document(sub4Id),
                Subscriber(
                    userId = uid, companyId = compId, fullName = "زينب طارق الموسوي", username = "zainab_home",
                    phone = "07724445566", packageId = pkg1Id, packageName = "Economic 35Mbps",
                    status = SubscriberStatus.ACTIVE.name, online = true, withoutInternet = true,
                    debtAmount = 0.0, packagePrice = 30000.0,
                    remainingDays = 15L, expiryDateMillis = now + 15L * 86_400_000L,
                    downloadGb = 44.2, uploadGb = 9.0, area = "الكرادة",
                    ipAddress = "10.20.5.88", macAddress = "50:C7:BF:22:31:99",
                    sessionDurationText = "1س 05د", lastSeenText = "متصل الآن",
                    deviceModel = "TP-Link Archer C6"
                ).toCreateMap()
            )

            // Network Devices
            batch.set(
                userDoc(uid).collection("networkDevices").document(),
                NetworkDevice(
                    userId = uid, companyId = compId, name = "OLT Huawei MA5608T - Main",
                    vendor = DeviceVendor.HUAWEI.name, category = DeviceCategory.FIBER_OLT.name,
                    ipAddress = "192.168.88.10", macAddress = "48:FD:8E:11:22:33",
                    online = true, signalDbm = -45L, ccqPercent = 99L, lanSpeedMbps = 1000L,
                    opticalRxDbm = -16.4, temperatureC = 44.5, sector = "Core-Room", ponPort = "All-PON",
                    lanStatus = "Up 1Gbps", lastCheckedText = "منذ 5 دقائق"
                ).toCreateMap()
            )
            batch.set(
                userDoc(uid).collection("networkDevices").document(),
                NetworkDevice(
                    userId = uid, companyId = compId, name = "LiteBeam-Mustafa-S2",
                    vendor = DeviceVendor.UBIQUITI.name, category = DeviceCategory.WIRELESS.name,
                    ipAddress = "10.20.4.42", macAddress = "C8:3A:35:44:21:0B",
                    online = true, signalDbm = -79L, ccqPercent = 68L, lanSpeedMbps = 100L,
                    opticalRxDbm = -20.0, temperatureC = 48.0, subscriberId = sub2Id,
                    subscriberName = "مصطفى كريم السعدي", sector = "Tower-North-S2",
                    lanStatus = "100Mbps Full", lastCheckedText = "منذ 10 دقائق",
                    alertMessage = "إشارة ضعيفة (-79 dBm) وجودة ربط منخفضة (68%)"
                ).toCreateMap()
            )

            // Inventory
            batch.set(
                userDoc(uid).collection("inventoryItems").document(),
                InventoryItem(
                    userId = uid, companyId = compId, name = "راوتر TP-Link Archer C6", sku = "TPL-C6",
                    unit = "قطعة", sellingPrice = 55000.0, unitCost = 40000.0, averageCost = 40000.0,
                    quantity = 12L, damagedQuantity = 0L, faultyQuantity = 1L
                ).toCreateMap()
            )
            batch.set(
                userDoc(uid).collection("inventoryItems").document(),
                InventoryItem(
                    userId = uid, companyId = compId, name = "جهاز MikroTik LHG 5", sku = "MT-LHG5",
                    unit = "قطعة", sellingPrice = 95000.0, unitCost = 74000.0, averageCost = 74000.0,
                    quantity = 6L, damagedQuantity = 1L, faultyQuantity = 0L
                ).toCreateMap()
            )

            // Cards
            batch.set(
                userDoc(uid).collection("cards").document(),
                ScratchCard(
                    userId = uid, companyId = compId, series = "NR-2026", serialNumber = "NR-100045",
                    pinCode = "84920144", packageId = pkg1Id, packageName = "Economic 35Mbps",
                    cost = 15000.0, status = CardStatus.UNUSED.name
                ).toCreateMap()
            )
            batch.set(
                userDoc(uid).collection("cards").document(),
                ScratchCard(
                    userId = uid, companyId = compId, series = "NR-2026", serialNumber = "NR-100046",
                    pinCode = "55209183", packageId = pkg2Id, packageName = "Fiber Plus 75Mbps",
                    cost = 22000.0, status = CardStatus.UNUSED.name,
                    assignedManagerId = mgrId, assignedManagerName = "كرار العلي"
                ).toCreateMap()
            )

            // Recurring Expense
            batch.set(
                userDoc(uid).collection("recurringExpenses").document(),
                RecurringExpense(
                    userId = uid, companyId = compId, title = "إيجار موقع البرج الرئيسي",
                    category = ExpenseCategory.RENT.name, amount = 300000.0,
                    frequency = RecurrenceFrequency.MONTHLY.name, autoAdd = false, paused = false,
                    nextDueMillis = now + 3L * 86_400_000L
                ).toCreateMap()
            )

            // Field Task
            batch.set(
                userDoc(uid).collection("fieldTasks").document(),
                FieldTask(
                    userId = uid, companyId = compId, title = "فحص توجيه نانو مصطفى كريم",
                    taskType = TaskType.MAINTENANCE.name, priority = TaskPriority.HIGH.name,
                    status = TaskStatus.NEW.name, description = "انخفاض CCQ إلى 68% ويحتاج إعادة توجيه",
                    subscriberId = sub2Id, subscriberName = "مصطفى كريم السعدي",
                    assigneeId = empId, assigneeName = "حسين الفني"
                ).toCreateMap()
            )

            // Transactions & Notifications
            batch.set(
                userDoc(uid).collection("transactions").document(),
                FinancialTransaction(
                    userId = uid, companyId = compId, type = TransactionType.RENEWAL.name,
                    paymentMode = PaymentMode.CASH.name, title = "تجديد اشتراك: علي حسين الجبوري",
                    amount = 45000.0, costAmount = 22000.0, profitAmount = 23000.0,
                    actorName = "كرار العلي", subscriberId = sub1Id, subscriberName = "علي حسين الجبوري"
                ).toCreateMap()
            )
            batch.set(
                userDoc(uid).collection("notifications").document(),
                AppNotification(
                    userId = uid, companyId = compId, category = NotificationCategory.EXPIRING_SOON.name,
                    title = "اشتراك قارب على الانتهاء",
                    body = "اشتراك مصطفى كريم السعدي ينتهي خلال يومين.",
                    read = false
                ).toCreateMap()
            )
            batch.set(
                userDoc(uid).collection("notifications").document(),
                AppNotification(
                    userId = uid, companyId = compId, category = NotificationCategory.DEVICE_ALERT.name,
                    title = "تنبيه إشارة ضعيفة",
                    body = "جهاز LiteBeam-Mustafa-S2 يسجل إشارة -79 dBm وجودة 68%.",
                    read = false
                ).toCreateMap()
            )

            batch.commit().await()
            Result.success(compId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    fun buildBackupJson(
        companies: List<Company>,
        packages: List<ServicePackage>,
        subscribers: List<Subscriber>,
        inventory: List<InventoryItem>,
        transactions: List<FinancialTransaction>
    ): String {
        val root = JSONObject()
        root.put("app", "MyServices Pro")
        root.put("exportedAtMillis", System.currentTimeMillis())
        root.put("companies", JSONArray().apply {
            companies.forEach { c ->
                put(JSONObject().apply {
                    put("name", c.name)
                    put("providerType", c.providerType)
                    put("agentCode", c.agentCode)
                    put("cashboxOpeningBalance", c.cashboxOpeningBalance)
                })
            }
        })
        root.put("packages", JSONArray().apply {
            packages.forEach { p ->
                put(JSONObject().apply {
                    put("name", p.name)
                    put("speedMbps", p.speedMbps)
                    put("sellingPrice", p.sellingPrice)
                    put("purchaseCost", p.purchaseCost)
                })
            }
        })
        root.put("subscribers", JSONArray().apply {
            subscribers.forEach { s ->
                put(JSONObject().apply {
                    put("fullName", s.fullName)
                    put("username", s.username)
                    put("phone", s.phone)
                    put("packageName", s.packageName)
                    put("debtAmount", s.debtAmount)
                    put("creditBalance", s.creditBalance)
                })
            }
        })
        root.put("inventoryItems", JSONArray().apply {
            inventory.forEach { i ->
                put(JSONObject().apply {
                    put("name", i.name)
                    put("sku", i.sku)
                    put("quantity", i.quantity)
                    put("sellingPrice", i.sellingPrice)
                })
            }
        })
        root.put("transactionsCount", transactions.size)
        return root.toString(2)
    }
}
