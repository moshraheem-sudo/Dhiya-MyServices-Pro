package com.example.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.utils.todayKey
import com.example.data.model.UserAccount
import com.example.data.repository.ErpRepository
import com.example.data.repository.GuestLocalStore
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.UUID

private const val AI_TAG = "AiAssistantViewModel"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val DAILY_QUOTA_LIMIT = 25L

private val TRANSIENT_HTTP_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_PHRASES = listOf(
    "unavailable", "overloaded", "high demand", "resource exhausted",
    "resource_exhausted", "quota", "rate limit", "too many requests", "deadline exceeded"
)

data class AiChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val isUser: Boolean,
    val text: String,
    val isStreaming: Boolean = false,
    val feedback: Int = 0,
    val createdAtMillis: Long = System.currentTimeMillis()
)

sealed interface AiUiState {
    data object Idle : AiUiState
    data object Loading : AiUiState
    data class Streaming(val partialText: String) : AiUiState
    data class Success(val lastResponse: String) : AiUiState
    data class Error(val message: String) : AiUiState
}

class AiAssistantViewModel(
    private val erpRepo: ErpRepository,
    private val guestStore: GuestLocalStore? = null
) : ViewModel() {

    private val systemPrompt = content {
        text(
            """
            أنت "المساعد الذكي" المدمج في منظومة MyServices Pro لإدارة شركات ومزودي خدمات الإنترنت (ISP / FTTH / Wireless ERP).
            مهامك:
            1. الإجابة باللغة العربية الواضحة والعملية (أو بالإنجليزية إذا طلب المستخدم ذلك).
            2. مساعدة مدير الشبكة في تحليل الأرباح، الديون، تسوية الصندوق، تجديد المشتركين، كشف أعطال الإشارة والفايبر (Signal dBm / CCQ / Optical RX / Temp)، وإدارة المخزون والفريق الميداني.
            3. شرح أي رسالة خطأ من المزودين أو النظام بلغة مبسطة مع خطوات حل محددة.
            4. إرشاد المستخدم لأماكن الميزات داخل التطبيق.
            استند إلى الأرقام الفعلية المرفقة في سياق الشركة.
            """.trimIndent()
        )
    }

    private fun createModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig { thinkingLevel = level }
            },
            systemInstruction = systemPrompt
        )

    private val primaryModel by lazy { createModel("gemini-4-hydrogen", ThinkingLevel.LOW) }
    private val fallbackModel by lazy { createModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL) }

    private val _aiState = MutableStateFlow<AiUiState>(AiUiState.Idle)
    val aiState: StateFlow<AiUiState> = _aiState.asStateFlow()

    private val _messages = MutableStateFlow<List<AiChatMessage>>(emptyList())
    val messages: StateFlow<List<AiChatMessage>> = _messages.asStateFlow()

    private val history = mutableListOf<Content>()

    private fun isTransientFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val msg = e.message.orEmpty().lowercase()
            if ("app check" in msg || NON_TRANSIENT_HTTP_REGEX.containsMatchIn(msg)) return false
            return TRANSIENT_HTTP_REGEX.containsMatchIn(msg) || TRANSIENT_PHRASES.any { it in msg }
        }
        return false
    }

    private suspend fun <T> runWithFallback(block: suspend (GenerativeModel) -> T): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(AI_TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; failing over", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientFailure(e)) throw e
            Log.w(AI_TAG, "Primary model transient error; failing over", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    fun acceptConsent() {
        if (guestStore != null) {
            guestStore.acceptAiConsent()
        } else {
            viewModelScope.launch {
                erpRepo.updateAiUsageAndConsent(consentAccepted = true, incrementDailyCount = false)
            }
        }
    }

    fun sendQuestion(question: String, companyContext: String, account: UserAccount?) {
        val trimmed = question.trim()
        if (trimmed.isBlank()) return

        val today = todayKey()
        val usedToday = if (account?.aiLastResetDay == today) account.aiDailyCount else 0L
        if (usedToday >= DAILY_QUOTA_LIMIT) {
            _aiState.value = AiUiState.Error("تم الوصول للحد اليومي ($DAILY_QUOTA_LIMIT سؤال يومياً). يتجدد الرصيد غداً.")
            return
        }

        val userMsg = AiChatMessage(isUser = true, text = trimmed)
        val assistantMsgId = UUID.randomUUID().toString()
        _messages.update { it + userMsg + AiChatMessage(id = assistantMsgId, isUser = false, text = "", isStreaming = true) }
        _aiState.value = AiUiState.Loading

        val enrichedPrompt = """
            [سياق الشركة الحالي]
            $companyContext
            
            [سؤال المستخدم]
            $trimmed
        """.trimIndent()

        viewModelScope.launch {
            try {
                val replyText = runWithFallback { model ->
                    val chat = model.startChat(history = history.toList())
                    val buffer = StringBuilder()
                    chat.sendMessageStream(enrichedPrompt).collect { chunk ->
                        val delta = chunk.text
                        if (!delta.isNullOrEmpty()) {
                            buffer.append(delta)
                            val partial = buffer.toString()
                            _aiState.value = AiUiState.Streaming(partial)
                            _messages.update { list ->
                                list.map { m -> if (m.id == assistantMsgId) m.copy(text = partial, isStreaming = true) else m }
                            }
                        }
                    }
                    buffer.toString()
                }

                if (replyText.isNotBlank()) {
                    history.add(content("user") { text(trimmed) })
                    history.add(content("model") { text(replyText) })
                    _messages.update { list -> list.map { m -> if (m.id == assistantMsgId) m.copy(text = replyText, isStreaming = false) else m } }
                    _aiState.value = AiUiState.Success(replyText)
                    if (guestStore != null) guestStore.incrementAiDailyCount()
                    else erpRepo.updateAiUsageAndConsent(incrementDailyCount = true)
                } else {
                    _messages.update { list -> list.filterNot { it.id == assistantMsgId } }
                    _aiState.value = AiUiState.Error("لم يرجع النموذج أي استجابة، يرجى المحاولة مرة أخرى.")
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(AI_TAG, "AI timed out after fallback", e)
                _messages.update { list -> list.filterNot { it.id == assistantMsgId && it.text.isBlank() } }
                _aiState.value = AiUiState.Error("انتهت مهلة الاتصال بالمساعد الذكي. يرجى المحاولة لاحقاً.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(AI_TAG, "AI generation failed", e)
                _messages.update { list -> list.filterNot { it.id == assistantMsgId && it.text.isBlank() } }
                _aiState.value = AiUiState.Error(e.localizedMessage ?: "تعذر الاتصال بالمساعد الذكي.")
            }
        }
    }

    fun explainError(errorDetails: String, companyContext: String, account: UserAccount?) {
        val prompt = "اشرح لي سبب هذه المشكلة وكيف أصلحها خطوة بخطوة داخل نظام إدارة الشبكة:\n$errorDetails"
        sendQuestion(prompt, companyContext, account)
    }

    fun setMessageFeedback(messageId: String, rating: Int) {
        _messages.update { list -> list.map { if (it.id == messageId) it.copy(feedback = rating) else it } }
    }

    fun clearChat() {
        history.clear()
        _messages.value = emptyList()
        _aiState.value = AiUiState.Idle
    }

    companion object {
        fun factory(repo: ErpRepository, guestStore: GuestLocalStore? = null): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return AiAssistantViewModel(repo, guestStore) as T
                }
            }
    }
}
