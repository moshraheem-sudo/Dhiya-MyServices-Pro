package com.example.core.utils

import androidx.compose.runtime.Composable
import com.example.core.preferences.AppLanguage
import com.example.ui.theme.LocalAppLanguage
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToLong

@Composable
fun tr(ar: String, en: String): String =
    if (LocalAppLanguage.current == AppLanguage.AR) ar else en

fun trSync(language: AppLanguage, ar: String, en: String): String =
    if (language == AppLanguage.AR) ar else en

fun formatIqd(amount: Double): String {
    val formatter = NumberFormat.getNumberInstance(Locale.US)
    return "${formatter.format(amount.roundToLong())} د.ع"
}

fun formatIqdCompact(amount: Double): String {
    val rounded = amount.roundToLong()
    return when {
        kotlin.math.abs(rounded) >= 1_000_000 -> String.format(Locale.US, "%.2fM د.ع", rounded / 1_000_000.0)
        kotlin.math.abs(rounded) >= 1_000 -> String.format(Locale.US, "%.1fK د.ع", rounded / 1_000.0)
        else -> "$rounded د.ع"
    }
}

fun formatDate(millis: Long): String {
    if (millis <= 0L) return "—"
    val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    return sdf.format(Date(millis))
}

fun formatDateTime(millis: Long): String {
    if (millis <= 0L) return "—"
    val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
    return sdf.format(Date(millis))
}

fun todayKey(): String {
    val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    return sdf.format(Date())
}

fun formatRelativeTime(occurredAtMillis: Long, isArabic: Boolean = true): String {
    if (occurredAtMillis <= 0L) return if (isArabic) "الآن" else "Just now"
    val diffMs = (System.currentTimeMillis() - occurredAtMillis).coerceAtLeast(0L)
    val mins = diffMs / 60_000L
    val hours = diffMs / 3_600_000L
    val days = diffMs / 86_400_000L
    return when {
        mins < 1L -> if (isArabic) "الآن" else "Just now"
        mins < 60L -> if (isArabic) "قبل $mins د" else "${mins}m ago"
        hours < 24L -> if (isArabic) "قبل $hours س" else "${hours}h ago"
        else -> if (isArabic) "قبل $days ي" else "${days}d ago"
    }
}

inline fun <reified T : Enum<T>> safeEnum(raw: String?, default: T): T {
    if (raw.isNullOrBlank()) return default
    return enumValues<T>().firstOrNull { it.name == raw } ?: default
}
