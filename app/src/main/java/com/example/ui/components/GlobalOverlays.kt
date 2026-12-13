package com.example.ui.components

import android.app.Activity
import android.content.Intent
import android.provider.Settings
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SupportAgent
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.utils.NetworkProbeHelper
import com.example.core.utils.formatIqdCompact
import com.example.core.utils.tr
import com.example.ui.navigation.AppRoutes
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSecondary
import com.example.ui.theme.VioletTertiary
import com.example.viewmodel.MainErpUiState
import com.example.viewmodel.SubscriberFilter

@Composable
fun rememberVoiceSearchLauncher(onResult: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    var fallbackOpen by remember { mutableStateOf(false) }
    var fallbackText by remember { mutableStateOf("") }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!spoken.isNullOrBlank()) onResult(spoken)
        }
    }

    if (fallbackOpen) {
        AlertDialog(
            onDismissRequest = { fallbackOpen = false },
            title = { Text(tr("البحث الصوتي / السريع", "Voice / Quick Input"), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        tr(
                            "لا تتوفر خدمة التعرف الصوتي على هذا الجهاز أو المحاكي، يمكنك كتابة عبارة البحث مباشرة:",
                            "Speech recognizer unavailable on this device/emulator. Enter search phrase directly:"
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = fallbackText,
                        onValueChange = { fallbackText = it },
                        label = { Text(tr("عبارة البحث", "Search phrase")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = fallbackText.isNotBlank(),
                    onClick = {
                        onResult(fallbackText.trim())
                        fallbackText = ""
                        fallbackOpen = false
                    }
                ) { Text(tr("بحث", "Search")) }
            },
            dismissButton = {
                TextButton(onClick = { fallbackOpen = false }) { Text(tr("إلغاء", "Cancel")) }
            }
        )
    }

    return {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-IQ")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "تحدث للبحث عن مشترك أو جهاز...")
        }
        try {
            launcher.launch(intent)
        } catch (_: Exception) {
            fallbackOpen = true
        }
    }
}

@Composable
fun VpnOutOfNetworkBanner(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var showVpnGuide by remember { mutableStateOf(false) }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.5f))
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Filled.Close, contentDescription = tr("إخفاء", "Dismiss"), modifier = Modifier.size(16.dp))
            }
            Spacer(modifier = Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = tr("أنت خارج شبكتك", "Outside Local Network"),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = AmberWarning,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = tr("افحص مشتركينك عبر VPN عند البعد", "Use VPN to probe internal IPs remotely"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            CompactButton(
                text = tr("تشغيل VPN", "VPN"),
                icon = Icons.Filled.Shield,
                containerColor = EmeraldSecondary,
                onClick = {
                    try {
                        context.startActivity(Intent(Settings.ACTION_VPN_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } catch (_: Exception) {
                        showVpnGuide = true
                    }
                },
                modifier = Modifier.testTag("vpn_connect_banner_btn")
            )
        }
    }

    if (showVpnGuide) {
        AlertDialog(
            onDismissRequest = { showVpnGuide = false },
            title = { Text(tr("إعداد اتصال VPN للشبكة", "Network VPN Guide"), fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    tr(
                        "افتح إعدادات الشبكة والإنترنت في جهازك وقم بتفعيل نفق WireGuard / L2TP المرتبط بسيرفر MikroTik أو OLT لتتمكن من فحص الأجهزة واليوزرات عن بُعد.",
                        "Enable your WireGuard / L2TP VPN tunnel in device network settings to probe internal MikroTik/ONU IPs remotely."
                    )
                )
            },
            confirmButton = { Button(onClick = { showVpnGuide = false }) { Text(tr("فهمت", "Got it")) } }
        )
    }
}

@Composable
fun GlobalSearchDialog(
    state: MainErpUiState,
    initialQuery: String = "",
    onDismiss: () -> Unit,
    onNavigate: (String) -> Unit,
    onOpenSubscriberFilter: (SubscriberFilter) -> Unit
) {
    var query by remember(initialQuery) { mutableStateOf(initialQuery) }
    val launchVoice = rememberVoiceSearchLauncher { query = it }
    val q = query.trim().lowercase()

    val matchedSubs = remember(state.subscribers, q) {
        if (q.isEmpty()) state.subscribers.take(4)
        else state.subscribers.filter {
            it.fullName.lowercase().contains(q) || it.username.lowercase().contains(q) || it.phone.lowercase().contains(q)
        }.take(6)
    }
    val matchedDevices = remember(state.networkDevices, q) {
        if (q.isEmpty()) state.networkDevices.take(3)
        else state.networkDevices.filter {
            it.name.lowercase().contains(q) || it.ipAddress.lowercase().contains(q) || it.macAddress.lowercase().contains(q)
        }.take(5)
    }
    val matchedTxs = remember(state.transactions, q) {
        if (q.isEmpty()) emptyList()
        else state.transactions.filter {
            it.title.lowercase().contains(q) || it.actorName.lowercase().contains(q)
        }.take(4)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("البحث الشامل في المنظومة", "Global ERP Search"), fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp)) {
                SearchInputField(
                    query = query,
                    onQueryChange = { query = it },
                    placeholder = tr("ابحث عن مشترك، جهاز، IP، أو حركة...", "Search subscriber, device, IP, tx..."),
                    testTag = "global_search_input",
                    onVoiceClick = launchVoice
                )
                Spacer(modifier = Modifier.height(10.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (matchedSubs.isNotEmpty()) {
                        item { Text(tr("المشتركون (${matchedSubs.size})", "Subscribers"), style = MaterialTheme.typography.labelLarge, color = CyanPrimary, fontWeight = FontWeight.Bold) }
                        items(matchedSubs, key = { "gs_sub_${it.id}" }) { s ->
                            ErpCard(
                                onClick = {
                                    onDismiss()
                                    onOpenSubscriberFilter(SubscriberFilter.ALL)
                                },
                                contentPadding = PaddingValues(10.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.People, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(s.fullName, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${s.username} · ${s.packageName}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    StatusPill(text = "${s.remainingDays}ي", color = EmeraldSecondary)
                                }
                            }
                        }
                    }
                    if (matchedDevices.isNotEmpty()) {
                        item { Text(tr("الأجهزة (${matchedDevices.size})", "Devices"), style = MaterialTheme.typography.labelLarge, color = EmeraldSecondary, fontWeight = FontWeight.Bold) }
                        items(matchedDevices, key = { "gs_dev_${it.id}" }) { d ->
                            ErpCard(
                                onClick = {
                                    onDismiss()
                                    onNavigate(AppRoutes.DEVICES)
                                },
                                contentPadding = PaddingValues(10.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.Router, contentDescription = null, tint = EmeraldSecondary, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(d.name, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                        Text("${d.ipAddress} · ${d.vendor}", style = MaterialTheme.typography.labelSmall)
                                    }
                                    StatusPill(text = if (d.online) "متصل" else "مفصول", color = if (d.online) EmeraldSecondary else AmberWarning)
                                }
                            }
                        }
                    }
                    if (matchedTxs.isNotEmpty()) {
                        item { Text(tr("الحركات المالية (${matchedTxs.size})", "Transactions"), style = MaterialTheme.typography.labelLarge, color = VioletTertiary, fontWeight = FontWeight.Bold) }
                        items(matchedTxs, key = { "gs_tx_${it.id}" }) { tx ->
                            ErpCard(
                                onClick = {
                                    onDismiss()
                                    onNavigate(AppRoutes.RECEIPT_ARCHIVE)
                                },
                                contentPadding = PaddingValues(10.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.Receipt, contentDescription = null, tint = VioletTertiary, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(tx.title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                        Text(tx.actorName, style = MaterialTheme.typography.labelSmall)
                                    }
                                    Text(formatIqdCompact(tx.amount), style = MaterialTheme.typography.labelMedium, color = EmeraldSecondary, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("إغلاق", "Close")) } }
    )
}

@Composable
fun FeatureStoriesDialog(
    onDismiss: () -> Unit,
    onNavigate: (String) -> Unit
) {
    var index by remember { mutableIntStateOf(0) }
    val stories = listOf(
        Triple("مراقبة حية للشبكة والأجهزة", "تتبّع إشارات MikroTik و Ubiquiti و ONU/OLT وجودة الربط لحظياً مع تنبيهات فورية.", AppRoutes.DEVICES),
        Triple("طلبات التفعيل وأرشيف الوصولات", "وافق على طلبات التفعيل الجديدة بضغطة زر واطبع وصولات POS 58/80mm مع ترويسة شركتك.", AppRoutes.ACTIVATION_REQUESTS),
        Triple("البحث الصوتي والشامل", "استخدم الميكروفون أو أيقونة البحث الشامل للوصول السريع لأي مشترك أو دين أو جهاز.", AppRoutes.SUBSCRIBERS),
        Triple("المساعد الذكي Gemini AI", "اسأل عن الأرباح والديون وأعطال الإشارة واحصل على أزرار انتقال فورية للأقسام.", AppRoutes.AI_ASSISTANT)
    )
    val current = stories[index]

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                LinearProgressIndicator(
                    progress = { (index + 1).toFloat() / stories.size },
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(50))
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = CyanPrimary)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("${tr("قصص الميزات", "Feature Stories")} (${index + 1}/${stories.size})", fontWeight = FontWeight.Bold)
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(current.first, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = CyanPrimary)
                Text(current.second, style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onNavigate(current.third)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(tr("جرّب الميزة الآن", "Try Now"))
                    Spacer(modifier = Modifier.width(6.dp))
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                if (index < stories.lastIndex) index++ else onDismiss()
            }) {
                Text(if (index < stories.lastIndex) tr("التالي", "Next") else tr("إنهاء", "Finish"))
            }
        },
        dismissButton = {
            if (index > 0) {
                TextButton(onClick = { index-- }) { Text(tr("السابق", "Prev")) }
            } else {
                TextButton(onClick = onDismiss) { Text(tr("إغلاق", "Close")) }
            }
        }
    )
}

@Composable
fun PrivacyPolicyDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.VerifiedUser, contentDescription = null, tint = EmeraldSecondary)
                Spacer(modifier = Modifier.width(6.dp))
                Text(tr("سياسة الخصوصيّة", "Privacy Policy"), fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Text(
                tr(
                    "• تبقى بيانات المشتركين والحسابات محمية ومفصولة تماماً لكل شركة وحساب.\n" +
                        "• في وضع الضيف (المعاينة)، تحفظ التعديلات محلياً على الجهاز فقط.\n" +
                        "• عند تفعيل المساعد الذكي، يتم إرسال ملخص المؤشرات فقط دون مشاركة كلمات مرور المشتركين.\n" +
                        "• يمكنك تصدير نسخة احتياطية كاملة أو مسح التفضيلات المحفوظة في أي وقت.",
                    "• Subscriber and financial data are strictly isolated per owner account.\n" +
                        "• Guest developer sessions remain purely local on your device.\n" +
                        "• AI prompts share only aggregate KPIs without subscriber passwords."
                ),
                style = MaterialTheme.typography.bodySmall
            )
        },
        confirmButton = { Button(onClick = onDismiss) { Text(tr("إغلاق", "Close")) } }
    )
}

@Composable
fun HelpAndSupportDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.SupportAgent, contentDescription = null, tint = CyanPrimary)
                Spacer(modifier = Modifier.width(6.dp))
                Text(tr("المساعدة والدعم الفني", "Help & Support"), fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    tr(
                        "تواصل مباشرة مع فريق دعم MyServices Pro v${com.example.BuildConfig.VERSION_NAME} للاستفسار عن ربط السيرفرات (SAS4 / MikroTik / FTTH) أو إدارة الرخص:",
                        "Contact MyServices Pro v${com.example.BuildConfig.VERSION_NAME} support for SAS4, MikroTik, FTTH integration or licensing:"
                    ),
                    style = MaterialTheme.typography.bodySmall
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CompactOutlinedButton(
                        text = tr("تلغرام", "Telegram"),
                        onClick = { NetworkProbeHelper.openTelegram(context, "@myservices_support") },
                        modifier = Modifier.weight(1f)
                    )
                    CompactButton(
                        text = tr("واتساب", "WhatsApp"),
                        containerColor = EmeraldSecondary,
                        onClick = { NetworkProbeHelper.openWhatsApp(context, "07700000000", "مرحباً دعم MyServices Pro") },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("إغلاق", "Close")) } }
    )
}
