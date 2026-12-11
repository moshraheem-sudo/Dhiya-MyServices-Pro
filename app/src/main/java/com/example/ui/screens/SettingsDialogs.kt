package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.utils.tr
import com.example.ui.components.CompactOutlinedButton
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSecondary

@Composable
fun ActorNameDialog(
    currentName: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var value by remember(currentName) { mutableStateOf(currentName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Badge, contentDescription = null, tint = CyanPrimary)
                Spacer(modifier = Modifier.width(6.dp))
                Text(tr("اسم المدير في السجلات", "Actor Name in Logs"), fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    tr(
                        "يظهر هذا الاسم في سجل الحركات المالية والوصولات المطبوعة بدلاً من الاسم الافتراضي.",
                        "Shown on financial logs and printed receipts instead of the default name."
                    ),
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    label = { Text(tr("الاسم الظاهر بالسجلات", "Display Actor Name")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSave(value); onDismiss() }) { Text(tr("حفظ", "Save")) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("إلغاء", "Cancel")) }
        }
    )
}

@Composable
fun CpeCredentialsDialog(
    tpLink: String,
    ubiquiti: String,
    onu: String,
    onSave: (String, String, String) -> Unit,
    onDismiss: () -> Unit
) {
    var tp by remember(tpLink) { mutableStateOf(tpLink) }
    var ub by remember(ubiquiti) { mutableStateOf(ubiquiti) }
    var on by remember(onu) { mutableStateOf(onu) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Router, contentDescription = null, tint = EmeraldSecondary)
                Spacer(modifier = Modifier.width(6.dp))
                Text(tr("بيانات دخول CPE الافتراضية", "Default CPE Credentials"), fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(value = tp, onValueChange = { tp = it }, label = { Text("TP-Link / Router") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = ub, onValueChange = { ub = it }, label = { Text("Ubiquiti / Mimosa") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = on, onValueChange = { on = it }, label = { Text("Fiber ONU / OLT") }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(onClick = { onSave(tp, ub, on); onDismiss() }) { Text(tr("حفظ", "Save")) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("إلغاء", "Cancel")) }
        }
    )
}

@Composable
fun PrintTemplateEditorDialog(
    headerTitle: String,
    footerMessage: String,
    showDebt: Boolean,
    showUsername: Boolean,
    onSave: (String, String, Boolean, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var header by remember(headerTitle) { mutableStateOf(headerTitle) }
    var footer by remember(footerMessage) { mutableStateOf(footerMessage) }
    var debtFlag by remember(showDebt) { mutableStateOf(showDebt) }
    var userFlag by remember(showUsername) { mutableStateOf(showUsername) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Print, contentDescription = null, tint = CyanPrimary)
                Spacer(modifier = Modifier.width(6.dp))
                Text(tr("تخصيص قوالب الطباعة", "Print Template Editor"), fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = header,
                    onValueChange = { header = it },
                    label = { Text(tr("ترويسة الوصل (اسم المكتب/الشركة)", "Receipt Header Title")) },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = footer,
                    onValueChange = { footer = it },
                    label = { Text(tr("تذييل الوصل", "Receipt Footer Message")) },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("إظهار رصيد الدين في الوصل", "Show Debt on Receipt"), modifier = Modifier.weight(1f))
                    Spacer(modifier = Modifier.width(8.dp))
                    Switch(checked = debtFlag, onCheckedChange = { debtFlag = it })
                }
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("إظهار اسم المستخدم (Username)", "Show Username on Receipt"), modifier = Modifier.weight(1f))
                    Spacer(modifier = Modifier.width(8.dp))
                    Switch(checked = userFlag, onCheckedChange = { userFlag = it })
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(header, footer, debtFlag, userFlag); onDismiss() }) { Text(tr("حفظ القالب", "Save Template")) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("إلغاء", "Cancel")) }
        }
    )
}

@Composable
fun AppPermissionsDialog(
    onOpenSystemSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Security, contentDescription = null, tint = EmeraldSecondary)
                Spacer(modifier = Modifier.width(6.dp))
                Text(tr("صلاحيات التطبيق", "App Permissions"), fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(tr("• الشبكة المحلية والإنترنت: فحص MikroTik / ONU والمزامنة السحابية", "• Network & Internet: Device probing and cloud sync"), style = MaterialTheme.typography.bodySmall)
                Text(tr("• الميكروفون (اختياري): البحث الصوتي عن المشتركين والأجهزة", "• Microphone (Optional): Voice search for subscribers & devices"), style = MaterialTheme.typography.bodySmall)
                Text(tr("• البلوتوث والطباعة: طباعة وصولات POS الحرارية", "• Bluetooth & Print: Thermal POS receipt printing"), style = MaterialTheme.typography.bodySmall)
                Text(tr("• الإشعارات: تنبيهات انتهاء الباقات وانقطاع الأجهزة", "• Notifications: Expiry and outage alerts"), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            CompactOutlinedButton(
                text = tr("إعدادات النظام", "System Settings"),
                onClick = {
                    onOpenSystemSettings()
                    onDismiss()
                }
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("إغلاق", "Close")) }
        }
    )
}
