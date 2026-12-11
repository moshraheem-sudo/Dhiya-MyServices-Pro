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
import androidx.compose.foundation.layout.heightIn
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
import com.example.ui.components.NumberTextField
import com.example.ui.components.TinyButtonPadding
import com.example.viewmodel.MainErpUiState
import com.example.viewmodel.MainErpViewModel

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
    var selectedPkg by remember {
        mutableStateOf(state.packages.firstOrNull { it.id == initial?.packageId } ?: state.packages.firstOrNull())
    }
    var paymentMode by remember { mutableStateOf(PaymentMode.CASH) }
    var paidInput by remember(selectedPkg) { mutableStateOf((selectedPkg?.sellingPrice ?: 0.0).toLong().toString()) }
    var pkgExpanded by remember { mutableStateOf(false) }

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
                modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CompactOutlinedButton(
                    text = tr("استيراد من جهات الاتصال", "Pick from Contacts"),
                    icon = Icons.Filled.Contacts,
                    onClick = {
                        val intent = Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)
                        contactLauncher.launch(intent)
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(value = fullName, onValueChange = { fullName = it }, label = { Text(tr("الاسم الكامل *", "Full Name *")) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = nickname, onValueChange = { nickname = it }, label = { Text(tr("الكنية / اللقب", "Nickname")) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = username, onValueChange = { username = it }, label = { Text(tr("اسم المستخدم PPPoE *", "Username *")) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text(tr("كلمة المرور (محلية فقط - لا تُرفع للسحابة)", "Password (local only - never uploaded)")) }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = phone, onValueChange = { phone = it }, label = { Text(tr("رقم الهاتف", "Phone")) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = area, onValueChange = { area = it }, label = { Text(tr("المنطقة / السكتر", "Area / Sector")) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = deviceModel, onValueChange = { deviceModel = it }, label = { Text(tr("جهاز المشترك", "CPE / Router Model")) }, modifier = Modifier.fillMaxWidth())

                if (state.packages.isNotEmpty()) {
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
                }

                NumberTextField(value = fixedPrice, onValueChange = { fixedPrice = it }, label = tr("سعر ثابت (يلغي الخصم)", "Fixed Price (overrides discount)"))
                NumberTextField(value = discount, onValueChange = { discount = it }, label = tr("الخصم الدائم (د.ع)", "Permanent Discount"))

                if (initial == null && selectedPkg != null) {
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
        },
        confirmButton = {
            Button(
                enabled = fullName.isNotBlank() && username.isNotBlank(),
                onClick = {
                    val companyId = initial?.companyId?.ifBlank { null }
                        ?: state.activeCompany?.id
                        ?: state.companies.firstOrNull()?.id.orEmpty()
                    val pkg = selectedPkg
                    val fx = fixedPrice.toDoubleOrNull() ?: 0.0
                    val disc = if (fx > 0.0) 0.0 else (discount.toDoubleOrNull() ?: 0.0)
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
            ) { Text(tr("حفظ", "Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("إلغاء", "Cancel")) } }
    )
}
