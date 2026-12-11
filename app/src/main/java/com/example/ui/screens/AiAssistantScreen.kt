package com.example.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.SupportAgent
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.utils.NetworkProbeHelper
import com.example.core.utils.todayKey
import com.example.core.utils.tr
import com.example.ui.components.CompactOutlinedButton
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.ErpCard
import com.example.ui.components.ErpTopBar
import com.example.ui.components.StatusPill
import com.example.ui.navigation.AppRoutes
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSecondary
import com.example.ui.theme.VioletTertiary
import com.example.viewmodel.AiAssistantViewModel
import com.example.viewmodel.AiUiState
import com.example.viewmodel.MainErpUiState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiAssistantScreen(
    state: MainErpUiState,
    aiViewModel: AiAssistantViewModel,
    pendingErrorToExplain: String?,
    onClearPendingError: () -> Unit,
    onNavigate: (String) -> Unit = {},
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val aiState by aiViewModel.aiState.collectAsStateWithLifecycle()
    val messages by aiViewModel.messages.collectAsStateWithLifecycle()
    var promptInput by remember { mutableStateOf("") }
    val consentAccepted = state.userAccount?.aiConsentAccepted ?: state.isGuestMode
    val usedToday = if (state.userAccount?.aiLastResetDay == todayKey()) state.userAccount.aiDailyCount else 0L
    val remainingToday = (25L - usedToday).coerceAtLeast(0L)

    LaunchedEffect(pendingErrorToExplain, consentAccepted) {
        if (!pendingErrorToExplain.isNullOrBlank() && consentAccepted) {
            aiViewModel.explainError(pendingErrorToExplain, state.buildAiCompanyContext(), state.userAccount)
            onClearPendingError()
        }
    }

    Scaffold(
        topBar = {
            ErpTopBar(
                title = tr("المساعد الذكي (Gemini AI)", "Smart AI Assistant"),
                subtitle = tr("باقي لك اليوم: $remainingToday / 25 سؤال", "Remaining today: $remainingToday / 25"),
                onBack = onBack,
                actions = {
                    if (messages.isNotEmpty()) {
                        IconButton(onClick = { aiViewModel.clearChat() }) {
                            Icon(Icons.Filled.DeleteSweep, contentDescription = tr("مسح المحادثة", "Clear Chat"))
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).testTag("ai_assistant_screen")) {
            val quickPrompts = listOf(
                tr("حلل أرباح وديون الشركة الحالية", "Analyze current revenue and debts"),
                tr("ما الأجهزة التي فيها ضعف إشارة؟", "Which devices have weak signal?"),
                tr("كيف أسوي الصندوق اليوم؟", "How do I settle the cashbox?"),
                tr("اكتب رسالة تذكير ودية للمشتركين", "Draft a polite debt reminder")
            )
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(quickPrompts) { qp ->
                    AssistChip(
                        onClick = {
                            if (consentAccepted) {
                                aiViewModel.sendQuestion(qp, state.buildAiCompanyContext(), state.userAccount)
                            }
                        },
                        label = { Text(qp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                    )
                }
            }

            if (aiState is AiUiState.Error) {
                ErpCard(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    accentColor = MaterialTheme.colorScheme.error
                ) {
                    Text((aiState as AiUiState.Error).message, color = MaterialTheme.colorScheme.error)
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (messages.isEmpty()) {
                    item {
                        EmptyStatePanel(
                            icon = Icons.Filled.AutoAwesome,
                            title = tr("مرحباً بك في المساعد الذكي", "Welcome to Smart AI"),
                            description = tr(
                                "اسأل عن أداء الشبكة، حساب صافي الربح، حل مشاكل الإشارة والفايبر، أو شرح أي خطأ بالنظام.",
                                "Ask about network health, net profit, signal diagnostics, or error troubleshooting."
                            )
                        )
                    }
                } else {
                    items(messages, key = { it.id }) { msg ->
                        ErpCard(
                            modifier = Modifier.fillMaxWidth(),
                            accentColor = if (msg.isUser) CyanPrimary else VioletTertiary
                        ) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                StatusPill(
                                    text = if (msg.isUser) tr("أنت", "You") else tr("المساعد الذكي", "AI Assistant"),
                                    color = if (msg.isUser) CyanPrimary else VioletTertiary
                                )
                                if (msg.isStreaming) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = msg.text.ifBlank { tr("جاري التفكير...", "Thinking...") },
                                style = MaterialTheme.typography.bodyMedium
                            )
                            if (!msg.isUser && !msg.isStreaming && msg.text.isNotBlank()) {
                                Spacer(modifier = Modifier.height(8.dp))
                                // Quick in-response navigation chips
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf(
                                        Triple(tr("شركاتي", "Companies"), AppRoutes.COMPANIES_ACCOUNT, CyanPrimary),
                                        Triple(tr("المشتركون", "Subscribers"), AppRoutes.SUBSCRIBERS, EmeraldSecondary),
                                        Triple(tr("المالية", "Finance"), AppRoutes.FINANCE, AmberWarningColor),
                                        Triple(tr("الأجهزة", "Devices"), AppRoutes.DEVICES, VioletTertiary),
                                        Triple(tr("الإعدادات", "Settings"), AppRoutes.SETTINGS, CyanPrimary)
                                    ).forEach { (label, route, _) ->
                                        AssistChip(
                                            onClick = { onNavigate(route) },
                                            label = { Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false) }
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                // Support escalations + Feedback actions
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        CompactOutlinedButton(
                                            text = tr("تلغرام الدعم", "Telegram"),
                                            icon = Icons.Filled.SupportAgent,
                                            onClick = { NetworkProbeHelper.openTelegram(context, "@myservices_support") }
                                        )
                                        CompactOutlinedButton(
                                            text = tr("واتساب الدعم", "WhatsApp"),
                                            onClick = { NetworkProbeHelper.openWhatsApp(context, "07700000000", "استفسار من المساعد الذكي: ${msg.text.take(80)}") }
                                        )
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        IconButton(onClick = { clipboard.setText(AnnotatedString(msg.text)) }, modifier = Modifier.size(36.dp)) {
                                            Icon(Icons.Filled.ContentCopy, contentDescription = tr("نسخ", "Copy"), modifier = Modifier.size(18.dp))
                                        }
                                        IconButton(onClick = { aiViewModel.setMessageFeedback(msg.id, 1) }, modifier = Modifier.size(36.dp)) {
                                            Icon(
                                                Icons.Filled.ThumbUp,
                                                contentDescription = tr("مفيد", "Useful"),
                                                tint = if (msg.feedback == 1) EmeraldSecondary else MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                        IconButton(onClick = { aiViewModel.setMessageFeedback(msg.id, -1) }, modifier = Modifier.size(36.dp)) {
                                            Icon(
                                                Icons.Filled.ThumbDown,
                                                contentDescription = tr("غير مفيد", "Not useful"),
                                                tint = if (msg.feedback == -1) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Input Row + Disclaimer Footer
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = promptInput,
                        onValueChange = { promptInput = it },
                        placeholder = { Text(tr("اكتب سؤالك للمساعد الذكي...", "Ask AI assistant...")) },
                        modifier = Modifier.weight(1f).testTag("ai_prompt_input"),
                        maxLines = 3
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        enabled = consentAccepted && promptInput.isNotBlank() && aiState !is AiUiState.Loading && aiState !is AiUiState.Streaming,
                        onClick = {
                            aiViewModel.sendQuestion(promptInput, state.buildAiCompanyContext(), state.userAccount)
                            promptInput = ""
                        },
                        contentPadding = PaddingValues(horizontal = 14.dp),
                        modifier = Modifier.height(48.dp).testTag("ai_send_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = tr("إرسال", "Send"), modifier = Modifier.size(18.dp))
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = tr("أجوبة ذكاء اصطناعي وقد تخطئ — تأكّد قبل أيّ عمليّة ماليّة", "AI answers may make mistakes — verify before financial actions"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    if (!consentAccepted && state.userAccount != null) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(tr("موافقة استخدام المساعد الذكي", "Smart AI Consent"), fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    tr(
                        "للمساعدة في التحليل الذكي وشرح الأخطاء، سيتم إرسال ملخص إحصائيات الشركة النشطة وسؤالك إلى نموذج Gemini عبر Firebase AI Logic بشكل آمن دون مشاركة كلمات مرور المشتركين.",
                        "Your question and aggregated company KPIs are securely processed via Firebase AI Logic (Gemini). Subscriber passwords are never shared."
                    )
                )
            },
            confirmButton = {
                Button(onClick = { aiViewModel.acceptConsent() }, modifier = Modifier.testTag("ai_accept_consent_btn")) {
                    Text(tr("أوافق وأبدأ", "Accept & Continue"))
                }
            },
            dismissButton = {
                TextButton(onClick = onBack) { Text(tr("لاحقاً", "Later")) }
            }
        )
    }
}

private val AmberWarningColor = com.example.ui.theme.AmberWarning
