package com.example.ui.screens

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
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AddBusiness
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import com.example.core.auth.signOut
import com.example.core.utils.tr
import com.example.data.model.Company
import com.example.data.model.ProviderType
import com.example.data.model.TeamRole
import com.example.ui.components.CompactButton
import com.example.ui.components.CompactButtonPadding
import com.example.ui.components.ErpCard
import com.example.ui.components.ErpTopBar
import com.example.ui.components.NumberTextField
import com.example.ui.components.StatusPill
import com.example.ui.theme.CoralDanger
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSecondary
import com.example.ui.theme.VioletTertiary
import com.example.viewmodel.MainErpUiState
import com.example.viewmodel.MainErpViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AccountAndCompaniesScreen(
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    onBack: () -> Unit,
    onExitGuestMode: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    var showAddCompany by remember { mutableStateOf(false) }
    var showSupportDialog by remember { mutableStateOf(false) }
    var showDeleteAccountDialog by remember { mutableStateOf(false) }
    var activationCode by remember { mutableStateOf("") }
    var extraSeats by remember { mutableStateOf("1") }

    Scaffold(
        topBar = {
            ErpTopBar(
                title = tr("الحساب والشركات", "Account & Companies"),
                onBack = onBack,
                actions = {
                    CompactButton(
                        text = tr("شركة", "Company"),
                        icon = Icons.Filled.AddBusiness,
                        enabled = state.rolePermissions.canManageCompanySettings,
                        onClick = { showAddCompany = true },
                        modifier = Modifier.testTag("add_company_btn")
                    )
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Account & Plan
            item {
                val acc = state.userAccount
                ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = CyanPrimary) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(acc?.displayName ?: tr("الحساب", "Account"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(acc?.email.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        StatusPill(text = "${acc?.planType ?: "TRIAL"} · ${acc?.trialDaysLeft ?: 14}ي", color = EmeraldSecondary)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    val maxDevices = (acc?.extraSeats ?: 2L) + 1L
                    Text(
                        tr(
                            "الأجهزة المستخدمة: ${state.registeredDevices.size} / $maxDevices (مقاعد إضافية: ${acc?.extraSeats ?: 2})",
                            "Used Devices: ${state.registeredDevices.size} / $maxDevices"
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = activationCode,
                            onValueChange = { activationCode = it },
                            label = { Text(tr("كود التفعيل", "Activation Code")) },
                            modifier = Modifier.weight(1.5f)
                        )
                        NumberTextField(
                            value = extraSeats,
                            onValueChange = { extraSeats = it },
                            label = tr("مقاعد", "Seats"),
                            allowDecimal = false,
                            modifier = Modifier.weight(0.7f)
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(
                        enabled = activationCode.isNotBlank(),
                        onClick = {
                            viewModel.activateCode(activationCode, extraSeats.toLongOrNull() ?: 0L)
                            activationCode = ""
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Filled.Verified, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(tr("تفعيل الاشتراك والمقاعد", "Activate Subscription"))
                    }
                }
            }

            // 2. Role / Pages Switcher
            item {
                ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = VioletTertiary) {
                    Text(tr("مبدل الصفحات والصلاحيات (Role Switcher)", "Pages & Role Permissions"), fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = tr(
                            "ملاحظة أمنية: تبديل الدور هنا يضبط صلاحيات الواجهة محلياً على هذا الجهاز (Client-Side UX) وليس تفويضاً مفروضاً من الخادم، وتبقى أوامر أجهزة الشبكة قراءة فقط دائماً.",
                            "Security notice: Role switching enforces client-side UI/workflow controls on this device only (not server-side authorization). Network probes stay strictly Read-Only."
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        TeamRole.entries.forEach { r ->
                            FilterChip(
                                selected = state.rolePermissions.activeRole == r.name,
                                onClick = { viewModel.selectPageRole(r.name) },
                                label = { Text(r.labelAr, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                            )
                        }
                    }
                }
            }

            // 3. Companies List
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = tr("الشركات (${state.companies.size})", "Companies (${state.companies.size})"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (state.companies.size > 1) {
                        Spacer(modifier = Modifier.width(8.dp))
                        FilterChip(
                            selected = state.prefs.allCompaniesCombined,
                            onClick = { viewModel.selectCompany("", !state.prefs.allCompaniesCombined) },
                            label = { Text(tr("عرض الكل", "Combined"), maxLines = 1, softWrap = false) }
                        )
                    }
                }
            }
            items(state.companies, key = { it.id }) { comp ->
                val isSelected = !state.prefs.allCompaniesCombined && state.activeCompany?.id == comp.id
                ErpCard(
                    modifier = Modifier.fillMaxWidth(),
                    accentColor = if (isSelected) EmeraldSecondary else null,
                    onClick = { viewModel.selectCompany(comp.id, false) }
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(comp.name, fontWeight = FontWeight.Bold)
                            Text("${comp.providerType} · كود الوكيل: ${comp.agentCode}", style = MaterialTheme.typography.bodySmall)
                        }
                        if (isSelected) StatusPill(text = tr("نشطة", "Active"), color = EmeraldSecondary)
                        if (state.rolePermissions.canManageCompanySettings) {
                            IconButton(onClick = { viewModel.deleteCompany(comp.id) }) {
                                Icon(Icons.Filled.Delete, contentDescription = tr("حذف الشركة", "Delete"), tint = CoralDanger)
                            }
                        }
                    }
                }
            }

            // 4. Registered Devices ("أجهزتي")
            item {
                Text(tr("الأجهزة المسجلة (${state.registeredDevices.size})", "Registered Devices"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            items(state.registeredDevices, key = { it.id }) { dev ->
                ErpCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Devices, contentDescription = null, tint = CyanPrimary)
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(dev.deviceName, fontWeight = FontWeight.Bold)
                            Text("${dev.model} · ${dev.lastActiveText}", style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton(onClick = { viewModel.removeDevice(dev.id) }) {
                            Icon(Icons.Filled.Delete, contentDescription = tr("إزالة الجهاز", "Remove"), tint = CoralDanger)
                        }
                    }
                }
            }

            // 5. Support, Sign Out / Guest Exit & Delete Account
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { showSupportDialog = true },
                        contentPadding = CompactButtonPadding,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 40.dp).testTag("support_help_btn")
                    ) {
                        Text(tr("الدعم الفني والمساعدة", "Support & Help"), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        onClick = {
                            if (state.isGuestMode) onExitGuestMode()
                            else signOut(credentialManager, scope)
                        },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = CoralDanger),
                        contentPadding = CompactButtonPadding,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 40.dp).testTag("sign_out_btn")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (state.isGuestMode) tr("خروج الضيف / دخول Google", "Exit Guest / Google Sign-In")
                            else tr("تسجيل الخروج", "Sign Out"),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    TextButton(
                        onClick = { showDeleteAccountDialog = true },
                        colors = ButtonDefaults.textButtonColors(contentColor = CoralDanger),
                        contentPadding = CompactButtonPadding,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 36.dp).testTag("delete_account_btn")
                    ) {
                        Text(tr("حذف الحساب والبيانات", "Delete Account & Data"), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }

    if (showAddCompany) {
        var name by remember { mutableStateOf("") }
        var network by remember { mutableStateOf("") }
        var provider by remember { mutableStateOf(ProviderType.LOCAL) }
        var opening by remember { mutableStateOf("0") }
        AlertDialog(
            onDismissRequest = { showAddCompany = false },
            title = { Text(tr("إضافة شركة جديدة", "Add Company"), fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(tr("اسم الشركة *", "Company Name *")) }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = network, onValueChange = { network = it }, label = { Text(tr("اسم الشبكة في البوابة", "Network Name")) }, modifier = Modifier.fillMaxWidth())
                    NumberTextField(value = opening, onValueChange = { opening = it }, label = tr("رصيد الصندوق الافتتاحي", "Opening Balance"))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(ProviderType.LOCAL, ProviderType.SAS4, ProviderType.EARTHLINK).forEach { p ->
                            FilterChip(
                                selected = provider == p,
                                onClick = { provider = p },
                                label = { Text(p.labelAr, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(enabled = name.isNotBlank(), onClick = {
                    viewModel.saveCompany(
                        Company(
                            name = name.trim(),
                            networkName = network.ifBlank { name.trim() },
                            providerType = provider.name,
                            cashboxOpeningBalance = opening.toDoubleOrNull() ?: 0.0
                        )
                    )
                    showAddCompany = false
                }) { Text(tr("إنشاء", "Create")) }
            },
            dismissButton = { TextButton(onClick = { showAddCompany = false }) { Text(tr("إلغاء", "Cancel")) } }
        )
    }

    if (showSupportDialog) {
        AlertDialog(
            onDismissRequest = { showSupportDialog = false },
            title = { Text(tr("الدعم الفني والمساعدة", "Technical Support & Help"), fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    tr(
                        "MyServices Pro ERP v${com.example.BuildConfig.VERSION_NAME}\n\n• لإدارة الشبكات اللاسلكية والألياف الضوئية والمحاسبة المتكاملة.\n• لفحص أجهزة MikroTik/Ubiquiti تأكد من الاتصال بالشبكة المحلية أو VPN (قراءة فقط).\n• للنسخ الاحتياطي، صدّر ملف JSON دورياً من الإعدادات (خالي من كلمات المرور والمفاتيح).",
                        "MyServices Pro ERP v${com.example.BuildConfig.VERSION_NAME}\n• Manage Wireless/FTTH subscribers, finance ledger & inventory.\n• Use same LAN or VPN for local read-only device probing."
                    )
                )
            },
            confirmButton = { Button(onClick = { showSupportDialog = false }) { Text(tr("حسناً", "OK")) } }
        )
    }

    if (showDeleteAccountDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteAccountDialog = false },
            title = { Text(tr("تأكيد حذف الحساب", "Confirm Account Deletion"), fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    if (state.isGuestMode) tr("سيتم مسح جلسة المعاينة المؤقتة والعودة لشاشة الدخول.", "Exit guest preview session and return to sign-in screen.")
                    else tr("سيتم تسجيل خروجك وحذف شركاتك النشطة من هذا الحساب. يُنصح بتصدير نسخة JSON أولاً.", "This signs you out and removes active workspace data. Export JSON backup first.")
                )
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = CoralDanger),
                    onClick = {
                        showDeleteAccountDialog = false
                        if (state.isGuestMode) {
                            onExitGuestMode()
                        } else {
                            state.companies.forEach { viewModel.deleteCompany(it.id) }
                            signOut(credentialManager, scope)
                        }
                    }
                ) { Text(tr("تأكيد الحذف", "Confirm")) }
            },
            dismissButton = { TextButton(onClick = { showDeleteAccountDialog = false }) { Text(tr("إلغاء", "Cancel")) } }
        )
    }
}
