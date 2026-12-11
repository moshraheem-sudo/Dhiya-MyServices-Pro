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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.ShoppingCartCheckout
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.utils.formatDateTime
import com.example.core.utils.formatIqd
import com.example.core.utils.tr
import com.example.data.model.InventoryItem
import com.example.data.model.MovementType
import com.example.data.model.Subscriber
import com.example.data.repository.PosCartLine
import com.example.ui.components.CompactButton
import com.example.ui.components.CompactOutlinedButton
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.ErpCard
import com.example.ui.components.ErpTopBar
import com.example.ui.components.NumberTextField
import com.example.ui.components.StatusPill
import com.example.ui.components.TinyButtonPadding
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CoralDanger
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSecondary
import com.example.viewmodel.MainErpUiState
import com.example.viewmodel.MainErpViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SalesAndInventoryScreen(
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    onBack: () -> Unit
) {
    var tab by remember { mutableIntStateOf(0) } // 0 POS Sale, 1 Catalog & Stock, 2 Damaged & Faulty, 3 Sales History & Reports
    val cart = remember { mutableStateListOf<PosCartLine>() }
    var selectedSubscriber by remember { mutableStateOf<Subscriber?>(null) }
    var walkInName by remember { mutableStateOf("") }
    var paymentType by remember { mutableStateOf("CASH") } // CASH, DEBT, PARTIAL
    var paidInput by remember { mutableStateOf("") }
    var outOfStockOnly by remember { mutableStateOf(false) }
    var salesPayFilter by remember { mutableStateOf("ALL") } // ALL, CASH, DEBT, PARTIAL
    var editingItem by remember { mutableStateOf<InventoryItem?>(null) }
    var showAddItemDialog by remember { mutableStateOf(false) }
    var stockOpItem by remember { mutableStateOf<InventoryItem?>(null) }

    Scaffold(
        topBar = {
            ErpTopBar(
                title = tr("المبيعات والمخزون (POS)", "Sales & Inventory"),
                onBack = onBack,
                actions = {
                    if (state.rolePermissions.canManageInventory) {
                        CompactButton(
                            text = tr("مادة", "Item"),
                            icon = Icons.Filled.Add,
                            onClick = { editingItem = null; showAddItemDialog = true },
                            modifier = Modifier.testTag("add_inventory_btn")
                        )
                    }
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            ScrollableTabRow(selectedTabIndex = tab, edgePadding = 12.dp) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text(tr("نقطة البيع", "POS Sale")) })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text(tr("المواد والمخزون", "Stock")) })
                Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text(tr("التالف والمعطل", "Damaged/Faulty")) })
                Tab(selected = tab == 3, onClick = { tab = 3 }, text = { Text(tr("الفواتير والتقارير", "Sales & Reports")) })
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (tab) {
                    0 -> {
                        // POS Cart Checkout
                        item {
                            val total = cart.sumOf { it.item.sellingPrice * it.quantity }
                            ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = EmeraldSecondary) {
                                Text(tr("سلة المبيعات (${cart.size})", "POS Cart (${cart.size})"), fontWeight = FontWeight.Bold)
                                Spacer(modifier = Modifier.height(6.dp))
                                cart.forEach { line ->
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text("${line.item.name} × ${line.quantity}", modifier = Modifier.weight(1f))
                                        Text(formatIqd(line.item.sellingPrice * line.quantity), color = EmeraldSecondary)
                                        TextButton(
                                            onClick = { cart.remove(line) },
                                            contentPadding = TinyButtonPadding,
                                            modifier = Modifier.defaultMinSize(minWidth = 32.dp, minHeight = 32.dp)
                                        ) { Text("×") }
                                    }
                                }
                                Text(tr("الإجمالي: ${formatIqd(total)}", "Total: ${formatIqd(total)}"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Spacer(modifier = Modifier.height(6.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    listOf("CASH" to "نقدي", "DEBT" to "آجل", "PARTIAL" to "جزئي").forEach { (k, lbl) ->
                                        FilterChip(
                                            selected = paymentType == k,
                                            onClick = { paymentType = k },
                                            label = { Text(lbl, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                                        )
                                    }
                                }
                                if (paymentType == "PARTIAL") {
                                    NumberTextField(value = paidInput, onValueChange = { paidInput = it }, label = tr("المدفوع نقداً", "Cash Paid"))
                                }
                                if (paymentType != "CASH") {
                                    Text(tr("اختر مشتركاً للبيع الآجل:", "Select Subscriber:"), style = MaterialTheme.typography.labelMedium)
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        state.subscribers.take(4).forEach { s ->
                                            FilterChip(
                                                selected = selectedSubscriber?.id == s.id,
                                                onClick = { selectedSubscriber = s },
                                                label = { Text(s.fullName.take(14), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                                            )
                                        }
                                    }
                                } else {
                                    OutlinedTextField(value = walkInName, onValueChange = { walkInName = it }, label = { Text(tr("اسم الزبون (اختياري)", "Customer Name")) }, modifier = Modifier.fillMaxWidth())
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                val canSell = state.rolePermissions.canManageSalesAndInventory || state.rolePermissions.canManageInventory
                                Button(
                                    enabled = canSell && cart.isNotEmpty() && (paymentType == "CASH" || selectedSubscriber != null),
                                    onClick = {
                                        val compId = state.activeCompany?.id ?: state.companies.firstOrNull()?.id.orEmpty()
                                        viewModel.completePosSale(compId, cart.toList(), selectedSubscriber, walkInName, paymentType, paidInput.toDoubleOrNull() ?: 0.0)
                                        cart.clear()
                                    },
                                    modifier = Modifier.fillMaxWidth().testTag("pos_complete_sale_btn")
                                ) {
                                    Icon(Icons.Filled.ShoppingCartCheckout, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(tr("إتمام الفاتورة", "Complete Sale"))
                                }
                            }
                        }

                        items(state.inventoryItems.filter { it.quantity > 0 }, key = { "pos_${it.id}" }) { item ->
                            ErpCard(modifier = Modifier.fillMaxWidth()) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(item.name, fontWeight = FontWeight.Bold)
                                        Text("${formatIqd(item.sellingPrice)} · المتاح: ${item.quantity} ${item.unit}", style = MaterialTheme.typography.bodySmall)
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    CompactButton(
                                        text = tr("+ سلة", "+ Cart"),
                                        onClick = {
                                            val existing = cart.indexOfFirst { it.item.id == item.id }
                                            if (existing >= 0) {
                                                val old = cart[existing]
                                                if (old.quantity < item.quantity) cart[existing] = old.copy(quantity = old.quantity + 1)
                                            } else {
                                                cart.add(PosCartLine(item, 1L))
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }

                    1 -> {
                        val stockList = if (outOfStockOnly) state.inventoryItems.filter { it.quantity <= 0L } else state.inventoryItems
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilterChip(
                                    selected = !outOfStockOnly,
                                    onClick = { outOfStockOnly = false },
                                    label = { Text(tr("كل المواد (${state.inventoryItems.size})", "All"), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                                )
                                FilterChip(
                                    selected = outOfStockOnly,
                                    onClick = { outOfStockOnly = true },
                                    label = { Text(tr("النافدة (${state.inventoryItems.count { it.quantity <= 0L }})", "Out of Stock"), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                                )
                            }
                        }
                        if (stockList.isEmpty()) {
                            item {
                                EmptyStatePanel(
                                    icon = Icons.Filled.Inventory2,
                                    title = if (outOfStockOnly) tr("لا توجد مواد نافدة", "No Out-of-Stock Items") else tr("المخزون فارغ", "Empty Inventory"),
                                    description = tr("أضف مواد مثل الراوترات والكابلات مع تتبع متوسط الكلفة المرجح.", "Add routers and cables with weighted avg cost."),
                                    actionText = if (state.rolePermissions.canManageInventory) tr("إضافة مادة", "Add Item") else null,
                                    onAction = { editingItem = null; showAddItemDialog = true }
                                )
                            }
                        } else {
                            items(stockList, key = { it.id }) { item ->
                                ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = if (item.quantity <= 0L) CoralDanger else CyanPrimary) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("${item.name} (${item.sku})", fontWeight = FontWeight.Bold)
                                            Text("متاح: ${item.quantity} | متوسط الكلفة: ${formatIqd(item.averageCost)} | البيع: ${formatIqd(item.sellingPrice)}", style = MaterialTheme.typography.bodySmall)
                                            Text(tr("قيمة المخزون: ${formatIqd(item.stockValue)} · ربح الوحدة: ${formatIqd(item.unitProfit)}", "Value: ${formatIqd(item.stockValue)}"), style = MaterialTheme.typography.labelSmall, color = EmeraldSecondary)
                                        }
                                        if (state.rolePermissions.canManageInventory) {
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Column(
                                                horizontalAlignment = Alignment.End,
                                                verticalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                CompactOutlinedButton(text = tr("حركة/جرد", "Adjust"), onClick = { stockOpItem = item })
                                                TextButton(
                                                    onClick = { editingItem = item; showAddItemDialog = true },
                                                    contentPadding = TinyButtonPadding,
                                                    modifier = Modifier.defaultMinSize(minWidth = 1.dp, minHeight = 32.dp)
                                                ) {
                                                    Text(tr("تعديل", "Edit"), style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    2 -> {
                        val issues = state.inventoryItems.filter { it.damagedQuantity > 0 || it.faultyQuantity > 0 }
                        if (issues.isEmpty()) {
                            item {
                                EmptyStatePanel(
                                    icon = Icons.Filled.Inventory2,
                                    title = tr("لا توجد مواد تالفة أو معطلة", "No Damaged or Faulty Stock"),
                                    description = tr("يتم تسجيل المواد التالفة أو المعطلة من شاشة حركة وجرد المخزون.", "Damaged or faulty items recorded via Stock Adjustments appear here.")
                                )
                            }
                        } else {
                            items(issues, key = { "df_${it.id}" }) { item ->
                                ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = CoralDanger) {
                                    Text(item.name, fontWeight = FontWeight.Bold)
                                    Text(tr("تالف: ${item.damagedQuantity} · معطل: ${item.faultyQuantity}", "Damaged: ${item.damagedQuantity} · Faulty: ${item.faultyQuantity}"), color = CoralDanger)
                                    if (state.rolePermissions.canManageInventory) {
                                        Spacer(modifier = Modifier.height(6.dp))
                                        FlowRow(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            if (item.faultyQuantity > 0) {
                                                CompactOutlinedButton(
                                                    text = tr("إصلاح +1", "Repair 1"),
                                                    onClick = { viewModel.applyStockOp(item, MovementType.REPAIRED, 1L, item.averageCost, 0.0, "إصلاح") }
                                                )
                                            }
                                            CompactOutlinedButton(
                                                text = tr("شطب 1", "Write-off 1"),
                                                onClick = { viewModel.applyStockOp(item, MovementType.WRITEOFF, 1L, item.averageCost, 0.0, "شطب") }
                                            )
                                            CompactOutlinedButton(
                                                text = tr("إرجاع للمورد", "Return"),
                                                onClick = { viewModel.applyStockOp(item, MovementType.SUPPLIER_RETURN, 1L, item.averageCost, item.averageCost, "إرجاع للمورد") }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        val filteredSales = if (salesPayFilter == "ALL") state.sales else state.sales.filter { it.paymentType == salesPayFilter }
                        item {
                            ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = CyanPrimary) {
                                Text(tr("تقارير المخزون والمبيعات", "Inventory & Sales Summary"), fontWeight = FontWeight.Bold)
                                Text(tr("قيمة المخزون الإجمالية: ${formatIqd(state.kpis.inventoryStockValue)}", "Stock Value: ${formatIqd(state.kpis.inventoryStockValue)}"))
                                Text(tr("عدد حركات المخزون المسجلة: ${state.stockMovements.size}", "Total Stock Movements: ${state.stockMovements.size}"))
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf("ALL" to tr("الكل", "All"), "CASH" to tr("نقدي", "Cash"), "DEBT" to tr("آجل", "Debt"), "PARTIAL" to tr("جزئي", "Partial")).forEach { (k, lbl) ->
                                        FilterChip(
                                            selected = salesPayFilter == k,
                                            onClick = { salesPayFilter = k },
                                            label = { Text(lbl, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                                        )
                                    }
                                }
                            }
                        }
                        if (filteredSales.isEmpty()) {
                            item {
                                EmptyStatePanel(
                                    icon = Icons.Filled.ShoppingCartCheckout,
                                    title = tr("لا توجد فواتير مبيعات مطابقة", "No Matching Sales"),
                                    description = tr("أصدر فاتورة من تبويب نقطة البيع أو غيّر مرشح الدفع.", "Complete a POS sale or change the payment filter.")
                                )
                            }
                        } else {
                            items(filteredSales, key = { it.id }) { sale ->
                                val canCancelSale = state.rolePermissions.canManageSalesAndInventory ||
                                    state.rolePermissions.canManageInventory ||
                                    state.rolePermissions.canManageFinance
                                ErpCard(modifier = Modifier.fillMaxWidth()) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("${sale.customerName} (${sale.paymentType})", fontWeight = FontWeight.Bold)
                                            Text(sale.itemsSummary, style = MaterialTheme.typography.bodySmall)
                                            Text("${formatDateTime(sale.soldAtMillis)} · الربح: ${formatIqd(sale.profitAmount)}", style = MaterialTheme.typography.labelSmall, color = EmeraldSecondary)
                                        }
                                        Column(horizontalAlignment = Alignment.End) {
                                            Text(formatIqd(sale.totalAmount), fontWeight = FontWeight.Bold)
                                            if (!sale.cancelled && canCancelSale) {
                                                TextButton(
                                                    onClick = { viewModel.cancelSale(sale, refundToCredit = sale.subscriberId != null) },
                                                    colors = ButtonDefaults.textButtonColors(contentColor = CoralDanger),
                                                    contentPadding = TinyButtonPadding,
                                                    modifier = Modifier.defaultMinSize(minWidth = 1.dp, minHeight = 30.dp)
                                                ) { Text(tr("إلغاء", "Cancel"), style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false) }
                                            } else if (sale.cancelled) {
                                                StatusPill(text = tr("ملغاة", "Cancelled"), color = AmberWarning)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddItemDialog) {
        var name by remember(editingItem) { mutableStateOf(editingItem?.name.orEmpty()) }
        var sku by remember(editingItem) { mutableStateOf(editingItem?.sku.orEmpty()) }
        var qty by remember(editingItem) { mutableStateOf((editingItem?.quantity ?: 10L).toString()) }
        var cost by remember(editingItem) { mutableStateOf((editingItem?.unitCost ?: 35000.0).toLong().toString()) }
        var price by remember(editingItem) { mutableStateOf((editingItem?.sellingPrice ?: 50000.0).toLong().toString()) }
        AlertDialog(
            onDismissRequest = { showAddItemDialog = false },
            title = { Text(if (editingItem == null) tr("إضافة مادة جديدة", "Add Inventory Item") else tr("تعديل المادة", "Edit Item")) },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(tr("اسم المادة", "Name")) }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = sku, onValueChange = { sku = it }, label = { Text("SKU") }, modifier = Modifier.fillMaxWidth())
                    NumberTextField(value = qty, onValueChange = { qty = it }, label = tr("الكمية", "Qty"), allowDecimal = false)
                    NumberTextField(value = cost, onValueChange = { cost = it }, label = tr("كلفة الوحدة", "Unit Cost"))
                    NumberTextField(value = price, onValueChange = { price = it }, label = tr("سعر البيع", "Selling Price"))
                }
            },
            confirmButton = {
                Button(enabled = name.isNotBlank(), onClick = {
                    val compId = editingItem?.companyId?.ifBlank { null } ?: state.activeCompany?.id ?: state.companies.firstOrNull()?.id.orEmpty()
                    viewModel.saveInventoryItem(
                        (editingItem ?: InventoryItem()).copy(
                            companyId = compId,
                            name = name.trim(),
                            sku = sku.trim(),
                            quantity = qty.toLongOrNull() ?: 0L,
                            unitCost = cost.toDoubleOrNull() ?: 0.0,
                            sellingPrice = price.toDoubleOrNull() ?: 0.0
                        )
                    )
                    showAddItemDialog = false
                }) { Text(tr("حفظ", "Save")) }
            },
            dismissButton = { TextButton(onClick = { showAddItemDialog = false }) { Text(tr("إلغاء", "Cancel")) } }
        )
    }

    stockOpItem?.let { item ->
        var opType by remember { mutableStateOf(MovementType.PURCHASE) }
        var qty by remember { mutableStateOf("1") }
        var unitCost by remember { mutableStateOf(item.unitCost.toLong().toString()) }
        var notes by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { stockOpItem = null },
            title = { Text(tr("حركة مخزون: ${item.name}", "Adjust Stock: ${item.name}")) },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(MovementType.PURCHASE, MovementType.SURPLUS, MovementType.SHORTAGE, MovementType.DAMAGED, MovementType.FAULTY).forEach { m ->
                            FilterChip(
                                selected = opType == m,
                                onClick = { opType = m },
                                label = { Text(m.labelAr, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                            )
                        }
                    }
                    NumberTextField(value = qty, onValueChange = { qty = it }, label = tr("الكمية", "Quantity"), allowDecimal = false)
                    if (opType == MovementType.PURCHASE) {
                        NumberTextField(value = unitCost, onValueChange = { unitCost = it }, label = tr("سعر الشراء الجديد", "New Unit Cost"))
                    }
                    OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text(tr("ملاحظات", "Notes")) }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.applyStockOp(item, opType, qty.toLongOrNull() ?: 1L, unitCost.toDoubleOrNull() ?: item.unitCost, 0.0, notes.ifBlank { null })
                    stockOpItem = null
                }) { Text(tr("تنفيذ", "Apply")) }
            },
            dismissButton = { TextButton(onClick = { stockOpItem = null }) { Text(tr("إلغاء", "Cancel")) } }
        )
    }
}
