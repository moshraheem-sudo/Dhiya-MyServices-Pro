package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import com.example.R
import com.example.core.auth.GoogleSignInButton
import com.example.core.auth.attemptAutoSignIn
import com.example.core.preferences.ThemeMode
import com.example.core.utils.tr
import com.example.data.model.TeamRole
import com.example.ui.components.CompactButtonPadding
import com.example.ui.components.ErpCard
import com.example.ui.components.PrivacyPolicyDialog
import com.example.ui.components.StatusPill
import com.example.ui.components.TinyButtonPadding
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSecondary

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AuthScreen(
    currentThemeMode: ThemeMode = ThemeMode.DARK,
    onChangeThemeMode: (ThemeMode) -> Unit = {},
    onAuthenticated: () -> Unit,
    onEnterGuestMode: () -> Unit = {},
    onEnterEmployeeMode: (role: String, staffName: String) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    var authError by remember { mutableStateOf<String?>(null) }
    var showPrivacy by remember { mutableStateOf(false) }
    var showEmployeeLogin by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        attemptAutoSignIn(
            context = context,
            credentialManager = credentialManager,
            onAuthSuccess = onAuthenticated,
            onUnauthenticated = {},
            scope = scope
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        MaterialTheme.colorScheme.background,
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                        MaterialTheme.colorScheme.background
                    )
                )
            )
            .safeDrawingPadding(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top 3-way Theme Mode Switcher (Dark / Light / Auto) matching original Login header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val themeBtns = listOf(
                            Triple(ThemeMode.DARK, Icons.Filled.DarkMode, "داكن"),
                            Triple(ThemeMode.LIGHT, Icons.Filled.LightMode, "فاتح"),
                            Triple(ThemeMode.SYSTEM, Icons.Filled.BrightnessAuto, "تلقائي")
                        )
                        themeBtns.forEach { (mode, icon, desc) ->
                            val selected = currentThemeMode == mode
                            IconButton(
                                onClick = { onChangeThemeMode(mode) },
                                modifier = Modifier.size(36.dp).testTag("auth_theme_${mode.name}")
                            ) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = desc,
                                    tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
                StatusPill(
                    text = tr("تجربة مجانية 14 يوماً", "14-Day Free Trial"),
                    color = EmeraldSecondary
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Image(
                painter = painterResource(id = R.drawable.isp_hero_banner_1796972828572),
                contentDescription = stringResource(id = R.string.app_name),
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(172.dp)
                    .clip(RoundedCornerShape(24.dp))
            )

            Spacer(modifier = Modifier.height(18.dp))

            Text(
                text = stringResource(id = R.string.app_name),
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = tr(
                    "إدارة مشتركينك وشبكتك بسهولة — منظومة ERP متكاملة",
                    "Comprehensive ISP & FTTH Enterprise Management Platform"
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(16.dp))

            ErpCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    FeatureRow(
                        icon = Icons.Filled.Router,
                        text = tr(
                            "إدارة المشتركين والباقات والأجهزة اللاسلكية والفايبر ONU/OLT",
                            "Subscribers, packages, Wireless & Fiber ONU/OLT telemetry"
                        )
                    )
                    FeatureRow(
                        icon = Icons.Filled.AccountBalanceWallet,
                        text = tr(
                            "النظام المالي، الديون، تسوية الصندوق، نقطة البيع والمخزون",
                            "Finance, debts ledger, cashbox settlements, POS & inventory"
                        )
                    )
                    FeatureRow(
                        icon = Icons.Filled.AutoAwesome,
                        text = tr(
                            "بوابة المشترك، أرشيف الوصولات PDF/POS، والمساعد الذكي",
                            "Subscriber portal, PDF/POS receipts & built-in AI assistant"
                        )
                    )
                    FeatureRow(
                        icon = Icons.Filled.VerifiedUser,
                        text = tr(
                            "دخول المالك، المدير الفرعي، الموظف، أو وضع الضيف للمطور",
                            "Owner, Sub-Manager, Employee & Guest Developer preview"
                        )
                    )
                }
            }

            if (!authError.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(12.dp))
                Surface(
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = authError.orEmpty(),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            GoogleSignInButton(
                label = tr("الدخول بحساب Google", "Continue with Google"),
                onAuthSuccess = onAuthenticated,
                onAuthError = { authError = it }
            )

            Spacer(modifier = Modifier.height(10.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = onEnterGuestMode,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minWidth = 1.dp, minHeight = 42.dp)
                        .testTag("guest_mode_button"),
                    contentPadding = CompactButtonPadding
                ) {
                    Text(
                        text = tr("دخول كضيف", "Guest Mode"),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(
                    onClick = { showEmployeeLogin = true },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minWidth = 1.dp, minHeight = 42.dp)
                        .testTag("employee_login_button"),
                    contentPadding = CompactButtonPadding
                ) {
                    Icon(Icons.Filled.Badge, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = tr("دخول موظف", "Staff Access"),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = tr(
                    "أوّل دخول بحساب Google يبدأ تجربة مجانيّة لمدّة 14 يوماً — ووضع الضيف يتيح معاينة فورية للمحاكي",
                    "First Google login starts a 14-day free trial; Guest mode previews locally on emulator"
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            FlowRow(
                horizontalArrangement = Arrangement.Center,
                verticalArrangement = Arrangement.Center
            ) {
                TextButton(
                    onClick = { showPrivacy = true },
                    contentPadding = TinyButtonPadding,
                    modifier = Modifier.defaultMinSize(minWidth = 1.dp, minHeight = 32.dp)
                ) {
                    Text(tr("سياسة الخصوصيّة", "Privacy Policy"), style = MaterialTheme.typography.labelMedium, color = CyanPrimary, maxLines = 1, softWrap = false)
                }
                Text(
                    " · v${com.example.BuildConfig.VERSION_NAME} • جميع الحقوق محفوظة",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.CenterVertically).padding(horizontal = 4.dp),
                    maxLines = 1
                )
            }
        }
    }

    if (showPrivacy) {
        PrivacyPolicyDialog { showPrivacy = false }
    }

    if (showEmployeeLogin) {
        var staffName by remember { mutableStateOf("كرار العلي") }
        var accessPin by remember { mutableStateOf("2026") }
        var selectedRole by remember { mutableStateOf(TeamRole.EMPLOYEE.name) }

        AlertDialog(
            onDismissRequest = { showEmployeeLogin = false },
            title = { Text(tr("دخول موظف / مدير فرعي", "Staff / Sub-Manager Access"), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        tr(
                            "أدخل اسم الموظف وكود الصلاحية لفتح جلسة عمل مقيدة حسب الدور المحدد:",
                            "Enter staff name and workspace access code for role-scoped operations:"
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = staffName,
                        onValueChange = { staffName = it },
                        label = { Text(tr("اسم الموظف / المدير", "Staff Name")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = accessPin,
                        onValueChange = { accessPin = it },
                        label = { Text(tr("رمز الصلاحية / الوكيل", "Access Code / PIN")) },
                        singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        TeamRole.entries.filter { it != TeamRole.OWNER }.forEach { r ->
                            FilterChip(
                                selected = selectedRole == r.name,
                                onClick = { selectedRole = r.name },
                                label = { Text(r.labelAr, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                            )
                        }
                    }
                    Text(
                        tr(
                            "تُطبق قيود الدور محلياً على شاشات هذا الجهاز (Client-Side UX) ولا تحل محل تفويض الخادم.",
                            "Role permissions apply locally in this client UI (not server-enforced)."
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = staffName.isNotBlank() && accessPin.isNotBlank(),
                    onClick = {
                        showEmployeeLogin = false
                        onEnterEmployeeMode(selectedRole, staffName.trim())
                    }
                ) { Text(tr("دخول", "Sign In")) }
            },
            dismissButton = { TextButton(onClick = { showEmployeeLogin = false }) { Text(tr("إلغاء", "Cancel")) } }
        )
    }
}

@Composable
private fun FeatureRow(
    icon: ImageVector,
    text: String
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}
