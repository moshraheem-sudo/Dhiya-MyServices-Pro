package com.example.core.utils

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

data class ProbeResult(
    val reachable: Boolean,
    val latencyMs: Long,
    val detail: String
)

object NetworkProbeHelper {

    suspend fun probeHost(ipAddress: String, timeoutMs: Int = 1800): ProbeResult =
        withContext(Dispatchers.IO) {
            if (ipAddress.isBlank()) {
                return@withContext ProbeResult(false, 0, "لا يوجد عنوان IP محدد للجهاز")
            }
            val start = System.currentTimeMillis()
            try {
                // First try TCP connect on common router/ONU management ports (80, 443, 8291, 22)
                for (port in listOf(80, 443, 8291, 22)) {
                    try {
                        Socket().use { socket ->
                            socket.connect(InetSocketAddress(ipAddress.trim(), port), 900)
                            val elapsed = System.currentTimeMillis() - start
                            return@withContext ProbeResult(true, elapsed, "متصل عبر المنفذ $port (${elapsed}ms)")
                        }
                    } catch (_: Exception) {
                        // try next port
                    }
                }
                val reachable = InetAddress.getByName(ipAddress.trim()).isReachable(timeoutMs)
                val elapsed = System.currentTimeMillis() - start
                if (reachable) {
                    ProbeResult(true, elapsed, "استجابة ICMP/LAN ناجحة (${elapsed}ms)")
                } else {
                    ProbeResult(false, elapsed, "تعذر الوصول — تأكد من الاتصال بنفس الشبكة أو VPN")
                }
            } catch (e: Exception) {
                ProbeResult(false, 0, "خطأ فحص الشبكة: ${e.localizedMessage ?: "غير متصل"}")
            }
        }

    fun dialPhone(context: Context, phone: String) {
        if (phone.isBlank()) return
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${phone.trim()}"))
        context.startActivity(intent)
    }

    fun openWhatsApp(context: Context, phone: String, message: String) {
        val cleaned = phone.replace(Regex("[^0-9+]"), "")
        val encoded = Uri.encode(message)
        val uri = if (cleaned.isNotBlank()) {
            Uri.parse("https://wa.me/$cleaned?text=$encoded")
        } else {
            Uri.parse("https://wa.me/?text=$encoded")
        }
        val intent = Intent(Intent.ACTION_VIEW, uri)
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, message)
            }
            context.startActivity(Intent.createChooser(shareIntent, "إرسال الرسالة"))
        }
    }

    fun openTelegram(context: Context, handleOrText: String) {
        val uri = if (handleOrText.startsWith("@") || !handleOrText.contains(" ")) {
            Uri.parse("https://t.me/${handleOrText.removePrefix("@")}")
        } else {
            Uri.parse("https://t.me/share/url?url=${Uri.encode(handleOrText)}")
        }
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: Exception) {
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, handleOrText)
            }
            context.startActivity(Intent.createChooser(shareIntent, "مشاركة عبر تلغرام"))
        }
    }

    fun openLocationInMaps(context: Context, lat: Double, lng: Double, label: String) {
        val uri = Uri.parse("geo:$lat,$lng?q=$lat,$lng(${Uri.encode(label)})")
        val intent = Intent(Intent.ACTION_VIEW, uri)
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            val webUri = Uri.parse("https://maps.google.com/?q=$lat,$lng")
            context.startActivity(Intent(Intent.ACTION_VIEW, webUri))
        }
    }
}
