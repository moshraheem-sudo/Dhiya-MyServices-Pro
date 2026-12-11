package com.example.ui.screens

import android.content.Intent
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.utils.formatIqd
import com.example.core.utils.tr
import com.example.data.model.PaymentMode
import com.example.data.model.Subscriber
import com.example.data.model.SubscriberStatus
import com.example.ui.components.CompactOutlinedButton
import com.example.ui.components.ErpCard
import com.example.ui.components.NumberTextField
import com.example.ui.components.TinyButtonPadding
import com.example.viewmodel.MainErpUiState
import com.example.viewmodel.MainErpViewModel

@Composable
private fun EditorSectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(bottom = 6.dp)
    )
}

/**
 * Phase 7D.2: subscriber editor organized into personal information,
 * account & credentials, subscription/pricing, tower/sector/device
 * associations, location and notes. All existing fields, validation
 * (full name + username required) and the VM save path are preserved.
 *
 * Integrity boundaries:
 * - Ordinary profile fields save directly through the existing VM gate
 *   (`canAddSubscribers` for create, `canAddSubscribers || canRenewSubscribers` for edit).
 * - Balances (debt/credit) are READ-ONLY here; they change only through
 *   the finance actions (audited `FinancialTransaction` with actor).
 * - Pricing fields (package/fixed price/discount) require the pricing
 *   permission in edit mode and an explicit confirmation when changed;
 *   without the permission they render as read-only values.
 * - Tower/sector/CPE binding is displayed read-only; it is managed by
 *   the workspace binding flow, not by free-text edits here.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AddEditSubscriberDialog(
    initial: Subscriber?,
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var fullName by remember { mutableStateOf(initial?.fullName.orEmpty()) }
    var nickname by remember { mutableStateOf(initial?.nickname.orEmpty()) }
    var username by remember { mutableStateOf(initial?.username.orEmpty()) }
    var password by remember { mutableStateOf(initial?.password.orEmpty()) }
    var phone by remember { mutableStateOf(initial?.phone.orEmpty()) }
    var area by remember { mutableStateOf(initial?.area.orEmpty()) }
    var deviceModel by remember { mutableStateOf(initial?.deviceModel.orEmpty()) }
    var fixedPrice by remember { mutableStateOf(if ((initial?.fixedPrice ?: 0.0) > 0) initial!!.fixedPrice.toLong().toString() else "") }
    var discount by remember { mutableStateOf(if ((initial?.discountAmount ?: 0.0) > 0) initial!!.discountAmount.toLong().toString() else "") }
    var latitude by remember { mutableStateOf(initial?.latitude?.toString().orEmpty()) }
    var longitude by remember { mutableStateOf(initial?.longitude?.toString().orEmpty()) }
    var notes by remember { mutableStateOf(initial?.notes.orEmpty()) }
    var selectedPkg by remember {
        mutableStateOf(state.packages.firstOrNull { it.id == initial?.packageId } ?: state.packages.firstOrNull())
    }
    var paymentMode by remember { mutableStateOf(PaymentMode.CASH) }
    var paidInput by remember(selectedPkg) { mutableStateOf((selectedPkg?.sellingPrice ?: 0.0).toLong().toString()) }
    var pkgExpanded by remember { mutableStateOf(false) }
    var showPricingConfirm by remember { mutableStateOf(false) }

    val pricingEnabled = state.rolePermissions.canAddSubscribers || state.rolePermissions.canRenewSubscribers
    val showPricingFields = initial == null || pricingEnabled

    // Read-only current associations (managed via workspace binding flow).
    val assocBinding = initial?.let { sub -> state.noc.subscriberBindings.firstOrNull { it.subscriberId == sub.id } }
    val assocSession = initial?.let { sub ->
        state.noc.sessions.firstOrNull { it.subscriberId == sub.id || it.username.equals(sub.username, ignoreCase = true) }
    }
    val assocSiteName = state.noc.sites.firstOrNull { it.id == (assocBinding?.siteId ?: assocSession?.siteId) }?.name
    val assocSectorName = state.noc.sectors.firstOrNull { it.id == (assocBinding?.sectorId ?: assocSession?.sectorId) }?.name
    val assocDevice = initial?.let { sub -> state.networkDevices.firstOrNull { it.subscriberId == sub.id } }

    fun currentFixedPrice(): Double = fixedPrice.toDoubleOrNull() ?: 0.0
    fun currentDiscount(): Double = if (currentFixedPrice() > 0.0) 0.0 else (discount.toDoubleOrNull() ?: 0.0)

    fun performSave() {
        val companyId = initial?.companyId?.ifBlank { null }
            ?: state.activeCompany?.id
            ?: state.companies.firstOrNull()?.id.orEmpty()
        val pkg = selectedPkg
        val fx = currentFixedPrice()
        val disc = currentDiscount()
        val pkgPrice = pkg?.sellingPrice ?: (initial?.packagePrice ?: 0.0)
        val now = System.currentTimeMillis()
        val durDays = pkg?.durationDays ?: 30L
        val effective = if (fx > 0.0) fx else (pkgPrice - disc).coerceAtLeast(0.0)
        val paid = when (paymentMode) {
            PaymentMode.CASH -> effective
            PaymentMode.CREDIT -> 0.0
            else -> (paidInput.toDoubleOrNull() ?: 0.0).coerceIn(0.0, effective)
        }
        val initialDebt = if (initial == null) (effective - paid).coerceAtLeast(0.0) else initial.debtAmount

        val sub = (initial ?: Subscriber()).copy(
            companyId = companyId,
            fullName = fullName.trim(),
            nickname = nickname.ifBlank { null },
            username = username.trim(),
            password = password.ifBlank { null },
            phone = phone.trim(),
            area = area.ifBlank { null },
            deviceModel = deviceModel.ifBlank { null },
            latitude = latitude.toDoubleOrNull() ?: initial?.latitude,
            longitude = longitude.toDoubleOrNull() ?: initial?.longitude,
            notes = notes.ifBlank { null },
            packageId = pkg?.id ?: initial?.packageId.orEmpty(),
            packageName = pkg?.name ?: initial?.packageName.orEmpty(),
            packagePrice = pkgPrice,
            fixedPrice = fx,
            discountAmount = disc,
            debtAmount = initialDebt,
            status = initial?.status ?: SubscriberStatus.ACTIVE.name,
            online = initial?.online ?: true,
            remainingDays = initial?.remainingDays ?: durDays,
            expiryDateMillis = initial?.expiryDateMillis ?: (now + durDays * 86_400_000L)
        )
        viewModel.saveSubscriber(
            subscriber = sub,
            paymentMode = if (initial == null) paymentMode else null,
            paidAmount = paid,
            purchaseCost = pkg?.purchaseCost ?: 0.0
        )
        onDismiss()
    }

    val contactLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data ?: return@rememberLauncherForActivityResult
        try {
            context.contentResolver.query(
                uri,
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val cName = cursor.getString(0).orEmpty()
                    val cPhone = cursor.getString(1).orEmpty()
                    if (fullName.isBlank()) fullName = cName
                    if (cPhone.isNotBlank()) phone = cPhone
                }
            }
        } catch (_: Exception) {
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (initial == null) tr("إضافة مشترك جديد", "Add New Subscriber")
                else tr("تعديل بيانات المشترك", "Edit Subscriber"),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // 1. Personal information
                ErpCard(modifier = Modifier.fillMaxWidth().testTag("subscriber_editor_personal_section")) {
                    EditorSectionTitle(tr("المعلومات الشخصية", "Personal Information"))
                    CompactOutlinedButton(
                        text = tr("استيراد من جهات الاتصال", "Pick from Contacts"),
                        icon = Icons.Filled.Contacts,
                        onClick = {
                            val intent = Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)
                            contactLauncher.launch(intent)
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(value = fullName, onValueChange = { fullName = it }, label = { Text(tr("الاسم الكامل *", "Full Name *")) }, modifier = Modifier.fillMaxWidth())
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(value = nickname, onValueChange = { nickname = it }, label = { Text(tr("الكنية / اللقب", "Nickname")) }, modifier = Modifier.fillMaxWidth())
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(value = phone, onValueChange = { phone = it }, label = { Text(tr("رقم الهاتف", "Phone")) }, modifier = Modifier.fillMaxWidth())
                }

                // 2. Account & credential references (password stays local-only, never uploaded)
                ErpCard(modifier = Modifier.fillMaxWidth().testTag("subscriber_editor_account_section")) {
                    EditorSectionTitle(tr("الحساب وبيانات الدخول", "Account & Credentials"))
                    OutlinedTextField(value = username, onValueChange = { username = it }, label = { Text(tr("اسم المستخدم PPPoE *", "Username *")) }, modifier = Modifier.fillMaxWidth())
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text(tr("كلمة المرور (محلية فقط - لا تُرفع للسحابة)", "Password (local only - never uploaded)")) }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                    if (initial != null) {
                        Spacer(modifier = Modifier.height(6.dp))
                        ReferenceKeyValueRow(tr("الحالة", "Status"), initial.status)
                        ReferenceKeyValueRow(tr("الدين (للاطلاع)", "Debt (view only)"), formatIqd(initial.debtAmount))
                        ReferenceKeyValueRow(tr("الرصيد الدائن (للاطلاع)", "Credit (view only)"), formatIqd(initial.creditBalance))
                        Text(
                            text = tr(
                                "الأرصدة المالية تُدار من إجراءات المالية في شاشة التفاصيل.",
                                "Balances are managed via the Finance actions on the details screen."
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }

                // 3. Subscription & pricing (permission-gated + confirmed on change in edit mode)
                ErpCard(modifier = Modifier.fillMaxWidth().testTag("subscriber_editor_pricing_section")) {
                    EditorSectionTitle(tr("الاشتراك والتسعير", "Subscription & Pricing"))
                    if (state.packages.isNotEmpty() && showPricingFields) {
                        ExposedDropdownMenuBox(expanded = pkgExpanded, onExpandedChange = { pkgExpanded = !pkgExpanded }) {
                            OutlinedTextField(
                                value = selectedPkg?.let { "${it.name} (${formatIqd(it.sellingPrice)})" }.orEmpty(),
                                onValueChange = {},
                                readOnly = true,
                                label = { Text(tr("الباقة", "Package")) },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = pkgExpanded) },
                                modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth()
                            )
                            ExposedDropdownMenu(expanded = pkgExpanded, onDismissRequest = { pkgExpanded = false }) {
                                state.packages.forEach { p ->
                                    DropdownMenuItem(
                                        text = { Text("${p.name} - ${formatIqd(p.sellingPrice)}") },
                                        onClick = {
                                            selectedPkg = p
                                            paidInput = p.sellingPrice.toLong().toString()
                                            pkgExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    } else if (initial != null) {
                        ReferenceKeyValueRow(tr("الباقة", "Package"), initial.packageName.ifBlank { "—" })
                    }

                    if (showPricingFields) {
                        NumberTextField(
                            value = fixedPrice,
                            onValueChange = { fixedPrice = it },
                            label = tr("سعر ثابت (يلغي الخصم)", "Fixed Price (overrides discount)"),
                            modifier = Modifier.testTag("subscriber_editor_fixed_price_field")
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        NumberTextField(
                            value = discount,
                            onValueChange = { discount = it },
                            label = tr("الخصم الدائم (د.ع)", "Permanent Discount"),
                            modifier = Modifier.testTag("subscriber_editor_discount_field")
                        )
                    } else {
                        ReferenceKeyValueRow(
                            tr("سعر ثابت", "Fixed Price"),
                            if (initial.fixedPrice > 0) formatIqd(initial.fixedPrice) else "—"
                        )
                        ReferenceKeyValueRow(
                            tr("الخصم الدائم", "Permanent Discount"),
                            if (initial.discountAmount > 0) formatIqd(initial.discountAmount) else "—"
                        )
                        Text(
                            text = tr(
                                "تعديل التسعير يتطلب صلاحية الإضافة/التجديد.",
                                "Pricing changes require the add/renew permission."
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }

                    if (initial == null && selectedPkg != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(tr("تفعيل أولي:", "Initial Activation:"), fontWeight = FontWeight.SemiBold)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            listOf(PaymentMode.CASH, PaymentMode.CREDIT, PaymentMode.PARTIAL).forEach { m ->
                                TextButton(
                                    onClick = { paymentMode = m },
                                    contentPadding = TinyButtonPadding,
                                    modifier = Modifier.defaultMinSize(minWidth = 1.dp, minHeight = 32.dp)
                                ) {
                                    Text(
                                        text = m.labelAr,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = if (paymentMode == m) FontWeight.Bold else FontWeight.Normal,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        if (paymentMode == PaymentMode.PARTIAL) {
                            NumberTextField(value = paidInput, onValueChange = { paidInput = it }, label = tr("المدفوع نقداً", "Cash Paid"))
                        }
                    }
                }

                // 4. Tower / sector / device associations (binding itself is managed in the workspace)
                ErpCard(modifier = Modifier.fillMaxWidth().testTag("subscriber_editor_associations_section")) {
                    EditorSectionTitle(tr("ارتباط البرج والسكتر والجهاز", "Tower · Sector · Device"))
                    OutlinedTextField(value = area, onValueChange = { area = it }, label = { Text(tr("المنطقة / السكتر", "Area / Sector")) }, modifier = Modifier.fillMaxWidth())
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(value = deviceModel, onValueChange = { deviceModel = it }, label = { Text(tr("جهاز المشترك", "CPE / Router Model")) }, modifier = Modifier.fillMaxWidth())
                    if (initial != null && (assocSiteName != null || assocSectorName != null || assocDevice != null)) {
                        Spacer(modifier = Modifier.height(6.dp))
                        if (assocSiteName != null) ReferenceKeyValueRow(tr("البرج", "Tower"), assocSiteName)
                        if (assocSectorName != null) ReferenceKeyValueRow(tr("السكتر المرتبط", "Bound Sector"), assocSectorName)
                        if (assocDevice != null) {
                            ReferenceKeyValueRow(
                                tr("الجهاز المرتبط", "Linked Device"),
                                listOfNotNull(assocDevice.name.ifBlank { null }, assocDevice.ipAddress.ifBlank { null }).joinToString(" · ")
                            )
                        }
                        Text(
                            text = tr(
                                "الارتباطات الشبكية تُدار من ربط المشترك في مساحة العمل.",
                                "Network bindings are managed via Subscriber Binding in the workspace."
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }

                // 5. Location
                ErpCard(modifier = Modifier.fillMaxWidth().testTag("subscriber_editor_location_section")) {
                    EditorSectionTitle(tr("الموقع", "Location"))
                    NumberTextField(
                        value = latitude,
                        onValueChange = { latitude = it },
                        label = tr("خط العرض", "Latitude"),
                        modifier = Modifier.testTag("subscriber_editor_latitude_field")
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    NumberTextField(
                        value = longitude,
                        onValueChange = { longitude = it },
                        label = tr("خط الطول", "Longitude"),
                        modifier = Modifier.testTag("subscriber_editor_longitude_field")
                    )
                }

                // 6. Notes
                ErpCard(modifier = Modifier.fillMaxWidth().testTag("subscriber_editor_notes_section")) {
                    EditorSectionTitle(tr("ملاحظات", "Notes"))
                    OutlinedTextField(
                        value = notes,
                        onValueChange = { notes = it },
                        label = { Text(tr("ملاحظات المشترك", "Subscriber Notes")) },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = fullName.isNotBlank() && username.isNotBlank(),
                onClick = {
                    val pricingChanged = initial != null && pricingEnabled && showPricingFields && (
                        currentFixedPrice() != initial.fixedPrice ||
                            currentDiscount() != initial.discountAmount ||
                            (selectedPkg?.id ?: initial.packageId) != initial.packageId
                        )
                    if (pricingChanged) {
                        showPricingConfirm = true
                    } else {
                        performSave()
                    }
                }
            ) { Text(tr("حفظ", "Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("إلغاء", "Cancel")) } }
    )

    // Phase 7D.2: pricing changes in edit mode require explicit confirmation.
    if (showPricingConfirm) {
        val fx = currentFixedPrice()
        val disc = currentDiscount()
        AlertDialog(
            onDismissRequest = { showPricingConfirm = false },
            title = { Text(tr("تأكيد تغيير التسعير", "Confirm Pricing Change")) },
            text = {
                Column {
                    Text(tr("سيتم حفظ بيانات المشترك مع التسعير الجديد:", "The subscriber will be saved with the new pricing:"))
                    Spacer(modifier = Modifier.height(6.dp))
                    ReferenceKeyValueRow(tr("الباقة", "Package"), selectedPkg?.name ?: initial?.packageName.orEmpty())
                    ReferenceKeyValueRow(
                        tr("السعر الثابت", "Fixed Price"),
                        if (fx > 0) formatIqd(fx) else "—"
                    )
                    ReferenceKeyValueRow(
                        tr("الخصم الدائم", "Permanent Discount"),
                        if (fx > 0.0) tr("ملغي (سعر ثابت)", "Overridden (fixed price)") else formatIqd(disc)
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showPricingConfirm = false
                        performSave()
                    },
                    modifier = Modifier.testTag("subscriber_editor_pricing_confirm_btn")
                ) { Text(tr("تأكيد الحفظ", "Confirm Save")) }
            },
            dismissButton = { TextButton(onClick = { showPricingConfirm = false }) { Text(tr("إلغاء", "Cancel")) } }
        )
    }
}
