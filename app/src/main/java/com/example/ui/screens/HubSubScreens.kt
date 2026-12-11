package com.example.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.HowToReg
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.utils.ExportPrintHelper
import com.example.core.utils.formatDate
import com.example.core.utils.formatDateTime
import com.example.core.utils.formatIqd
import com.example.core.utils.tr
import com.example.data.model.ActivationRequest
import com.example.data.model.TransactionType
import com.example.ui.components.CompactButton
import com.example.ui.components.CompactOutlinedButton
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.ErpCard
import com.example.ui.components.ErpTopBar
import com.example.ui.components.SearchInputField
import com.example.ui.components.StatusPill
import com.example.ui.components.rememberVoiceSearchLauncher
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CoralDanger
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSecondary
import com.example.viewmodel.MainErpUiState
import com.example.viewmodel.MainErpViewModel
import com.example.viewmodel.SubscriberFilter

@Composable
fun ActivationRequestsScreen(
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    onBack: () -> Unit
) {
    var statusFilter by remember { mutableStateOf("PENDING") } // ALL, PENDING, APPROVED, REJECTED
    var showNewReqDialog by remember { mutableStateOf(false) }

    val filtered = remember(state.activationRequests, statusFilter) {
        state.activationRequests.filter { statusFilter == "ALL" || it.status == statusFilter }
    }

    Scaffold(
        topBar = {
            ErpTopBar(
                title = tr("طلبات التفعيل (${state.activationRequests.count { it.status == "PENDING" }})", "Activation Requests"),
                onBack = onBack,
                actions = {
                    IconButton(onClick = { showNewReqDialog = true }, modifier = Modifier.testTag("add_activation_request_btn")) {
                        Icon(Icons.Filled.Add, contentDescription = tr("طلب جديد", "New Request"))
                    }
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).testTag("activation_requests_screen")) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf("PENDING" to tr("معلقة", "Pending"), "APPROVED" to tr("موافق عليها", "Approved"), "REJECTED" to tr("مرفوضة", "Rejected"), "ALL" to tr("الكل", "All")).forEach { (k, lbl) ->
                    FilterChip(
                        selected = statusFilter == k,
                        onClick = { statusFilter = k },
                        label = { Text(lbl, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                    )
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (filtered.isEmpty()) {
                    item {
                        EmptyStatePanel(
                            icon = Icons.Filled.HowToReg,
                            title = tr("لا توجد طلبات تفعيل", "No Activation Requests"),
                            description = tr("طلبات التفعيل من المدراء الفرعيين أو بوابة المشترك تظهر هنا للموافقة الفورية.", "Activation requests from sub-managers or subscriber portal appear here."),
                            actionText = tr("إضافة طلب تجريبي", "Create Request"),
                            onAction = { showNewReqDialog = true }
                        )
                    }
                } else {
                    items(filtered, key = { it.id }) { req ->
                        val pillColor = when (req.status) {
                            "APPROVED" -> EmeraldSecondary
                            "REJECTED" -> CoralDanger
                            else -> AmberWarning
                        }
                        ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = pillColor) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(req.subscriberName, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                                    Text("${req.username} · ${req.phone}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(tr("الباقة: ${req.packageName} · بواسطة: ${req.requestedBy}", "Pkg: ${req.packageName} · By: ${req.requestedBy}"), style = MaterialTheme.typography.labelMedium, color = CyanPrimary)
                                    if (req.notes.isNotBlank()) {
                                        Text(req.notes, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                StatusPill(text = when (req.status) { "APPROVED" -> "مفعّل"; "REJECTED" -> "مرفوض"; else -> "معلق" }, color = pillColor)
                            }
                            if (req.status == "PENDING") {
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    CompactButton(
                                        text = tr("موافقة وتفعيل", "Approve & Activate"),
                                        icon = Icons.Filled.Check,
                                        containerColor = EmeraldSecondary,
                                        onClick = { viewModel.approveActivationRequest(req) },
                                        modifier = Modifier.weight(1f)
                                    )
                                    CompactOutlinedButton(
                                        text = tr("رفض", "Reject"),
                                        icon = Icons.Filled.Close,
                                        contentColor = CoralDanger,
                                        onClick = { viewModel.rejectActivationRequest(req) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNewReqDialog) {
        var name by remember { mutableStateOf("") }
        var username by remember { mutableStateOf("") }
        var phone by remember { mutableStateOf("") }
        var notes by remember { mutableStateOf("") }
        val pkg = state.packages.firstOrNull()
        AlertDialog(
            onDismissRequest = { showNewReqDialog = false },
            title = { Text(tr("طلب تفعيل اشتراك", "New Activation Request"), fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(tr("الاسم الكامل", "Full Name")) }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = username, onValueChange = { username = it }, label = { Text(tr("اسم المستخدم", "Username")) }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = phone, onValueChange = { phone = it }, label = { Text(tr("الهاتف", "Phone")) }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text(tr("ملاحظات", "Notes")) }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(
                    enabled = name.isNotBlank(),
                    onClick = {
                        viewModel.createActivationRequest(
                            ActivationRequest(
                                companyId = state.activeCompany?.id.orEmpty(),
                                subscriberName = name.trim(),
                                username = username.trim(),
                                phone = phone.trim(),
                                packageId = pkg?.id.orEmpty(),
                                packageName = pkg?.name ?: "Economic 35Mbps",
                                requestedBy = state.prefs.customActorName.ifBlank { state.userAccount?.displayName ?: "المدير" },
                                notes = notes.trim()
                            )
                        )
                        showNewReqDialog = false
                    }
                ) { Text(tr("إرسال الطلب", "Submit")) }
            },
            dismissButton = { TextButton(onClick = { showNewReqDialog = false }) { Text(tr("إلغاء", "Cancel")) } }
        )
    }
}

@Composable
fun ReceiptArchiveScreen(
    state: MainErpUiState,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    val launchVoice = rememberVoiceSearchLauncher { query = it }
    var posPreview by remember { mutableStateOf<String?>(null) }

    val receiptTypes = remember {
        setOf(
            TransactionType.ACTIVATION.name,
            TransactionType.RENEWAL.name,
            TransactionType.EXTENSION.name,
            TransactionType.DEBT_PAY.name,
            TransactionType.CREDIT_ADD.name,
            TransactionType.SALE.name
        )
    }
    val receipts = remember(state.transactions, query) {
        val q = query.trim().lowercase()
        state.transactions.filter {
            it.type in receiptTypes && (q.isEmpty() || it.title.lowercase().contains(q) || it.actorName.lowercase().contains(q) || it.subscriberName.orEmpty().lowercase().contains(q))
        }
    }

    Scaffold(
        topBar = { ErpTopBar(title = tr("أرشيف الوصولات (${receipts.size})", "Receipt Archive"), onBack = onBack) }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).testTag("receipt_archive_screen")) {
            SearchInputField(
                query = query,
                onQueryChange = { query = it },
                placeholder = tr("ابحث باسم المشترك أو رقم الوصل...", "Search subscriber or receipt..."),
                testTag = "receipt_archive_search",
                onVoiceClick = launchVoice,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (receipts.isEmpty()) {
                    item {
                        EmptyStatePanel(
                            icon = Icons.Filled.ReceiptLong,
                            title = tr("لا توجد وصولات مطابقة", "No Matching Receipts"),
                            description = tr("تظهر جميع وصولات التفعيل والتجديد وتسديد الديون والمبيعات هنا.", "All activation, renewal, debt payment, and POS receipts appear here.")
                        )
                    }
                } else {
                    items(receipts, key = { it.id }) { tx ->
                        val headerTitle = state.prefs.printHeaderTitle.ifBlank { state.activeCompany?.name ?: "MyServices Pro" }
                        val receiptFooter = state.prefs.printFooterMessage.ifBlank { "شكراً لاشتراككم معنا" }
                        ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = if (tx.cancelled) CoralDanger else EmeraldSecondary) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(tx.title, fontWeight = FontWeight.Bold)
                                    Text("${tx.actorName} · ${formatDateTime(tx.occurredAtMillis)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(formatIqd(tx.amount), fontWeight = FontWeight.Bold, color = if (tx.cancelled) CoralDanger else EmeraldSecondary)
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CompactOutlinedButton(
                                    text = tr("معاينة POS", "POS Preview"),
                                    onClick = {
                                        val lines = listOf(
                                            "النوع" to tx.type,
                                            "المبلغ" to formatIqd(tx.amount),
                                            "المشترك" to (tx.subscriberName ?: "—"),
                                            "الموظف" to tx.actorName,
                                            "التاريخ" to formatDateTime(tx.occurredAtMillis)
                                        )
                                        posPreview = ExportPrintHelper.buildThermalReceiptPreview(headerTitle, "وصل رسمي #${tx.id.take(6)}", lines, receiptFooter, state.prefs.paperSize)
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                                CompactButton(
                                    text = tr("طباعة", "Print"),
                                    icon = Icons.Filled.Print,
                                    onClick = {
                                        val pdf = ExportPrintHelper.generateDocumentPdf(
                                            context, "receipt_${tx.id.take(8)}", headerTitle,
                                            "وصل #${tx.id.take(6)}",
                                            listOf("البيان" to tx.title, "المبلغ" to formatIqd(tx.amount), "المنفذ" to tx.actorName, "التاريخ" to formatDateTime(tx.occurredAtMillis)),
                                            receiptFooter, state.prefs.paperSize
                                        )
                                        ExportPrintHelper.printPdfFile(context, "وصل ${tx.id.take(6)}", pdf)
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    posPreview?.let { text ->
        AlertDialog(
            onDismissRequest = { posPreview = null },
            title = { Text(tr("معاينة الوصل الحراري", "Thermal Receipt Preview"), fontWeight = FontWeight.Bold) },
            text = {
                Column(modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    Text(text, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { Button(onClick = { posPreview = null }) { Text(tr("إغلاق", "Close")) } }
        )
    }
}

@Composable
fun FreeUsersScreen(
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    onJumpToSubscribers: (SubscriberFilter) -> Unit,
    onBack: () -> Unit
) {
    val freeUsers = remember(state.subscribers) { state.subscribers.filter { it.isFreeTrial } }
    Scaffold(
        topBar = { ErpTopBar(title = tr("اليوزرات الفري (${freeUsers.size})", "Free & Trial Users"), onBack = onBack) }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).testTag("free_users_screen"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (freeUsers.isEmpty()) {
                item {
                    EmptyStatePanel(
                        icon = Icons.Filled.CardGiftcard,
                        title = tr("لا توجد يوزرات مجانية أو تجريبية", "No Free Trial Users"),
                        description = tr("الحسابات ذات السعر الصفري أو التجريبية تظهر هنا لمتابعة تحويلها لاشتراك مدفوع.", "0-IQD or trial accounts appear here to convert into paid plans."),
                        actionText = tr("عرض كل المشتركين", "Open Subscribers"),
                        onAction = { onJumpToSubscribers(SubscriberFilter.ALL) }
                    )
                }
            } else {
                items(freeUsers, key = { it.id }) { sub ->
                    ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = EmeraldSecondary) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(sub.fullName, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                                Text("${sub.username} · ${sub.phone} · ${sub.packageName}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(tr("متبقي ${sub.remainingDays} يوم · ينتهي: ${formatDate(sub.expiryDateMillis)}", "${sub.remainingDays}d left"), style = MaterialTheme.typography.labelSmall, color = CyanPrimary)
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            StatusPill(text = tr("مجاني", "FREE"), color = EmeraldSecondary)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        CompactButton(
                            text = tr("ترقية إلى اشتراك مدفوع", "Upgrade to Paid Plan"),
                            onClick = {
                                val paidPkg = state.packages.firstOrNull { it.sellingPrice > 0.0 }
                                if (paidPkg != null) {
                                    viewModel.renewSubscriber(sub, paidPkg, com.example.data.model.PaymentMode.CASH, paidPkg.sellingPrice, false)
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}
