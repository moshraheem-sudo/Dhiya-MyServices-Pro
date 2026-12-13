package com.example.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Cable
import androidx.compose.material.icons.filled.CallSplit
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.utils.tr
import com.example.noc.engine.SubscriberAnalyticsEngine
import com.example.noc.model.DataFreshness
import com.example.noc.model.PppoeSession
import com.example.ui.components.ErpCard
import com.example.ui.components.StatusPill
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CoralDanger
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSecondary
import com.example.ui.theme.VioletTertiary
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Phase 7D.3 — subscriber analytics cards (throughput, consumption,
 * wireless history, optical history, topology chain) fed exclusively by
 * [SubscriberAnalyticsEngine] subscriber-scoped resolution. Every card
 * carries an explicit freshness/state pill: Measured / Cached / Stale /
 * Simulated (demo fixtures only) / Unknown (unavailable).
 */

internal fun formatMbps(value: Double): String = String.format(Locale.US, "%.1f Mbps", value.coerceAtLeast(0.0))

@Composable
internal fun AnalyticsFreshnessPill(freshness: DataFreshness) {
    val color = when (freshness) {
        DataFreshness.MEASURED -> EmeraldSecondary
        DataFreshness.CACHED -> CyanPrimary
        DataFreshness.STALE -> AmberWarning
        DataFreshness.SIMULATED -> VioletTertiary
        DataFreshness.UNSUPPORTED -> CoralDanger
        DataFreshness.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    StatusPill(text = tr(freshness.labelAr, freshness.labelEn), color = color)
}

@Composable
private fun AnalyticsCardShell(
    title: String,
    freshness: DataFreshness,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    ErpCard(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(text = title, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            AnalyticsFreshnessPill(freshness)
        }
        Spacer(modifier = Modifier.height(6.dp))
        content()
    }
}

@Composable
private fun AnalyticsEmptyState(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

/** Multi-series line chart. [normalizeEach] scales every series independently (e.g. dBm + ms). */
@Composable
internal fun AnalyticsLineChart(
    series: List<Pair<List<Double>, Color>>,
    modifier: Modifier = Modifier,
    normalizeEach: Boolean = false
) {
    val valid = series.filter { it.first.size >= 2 }
    if (valid.isEmpty()) return
    Canvas(modifier = modifier.fillMaxWidth().height(110.dp)) {
        fun rangeOf(values: List<Double>): Pair<Double, Double> {
            var min = values.minOrNull() ?: 0.0
            var max = values.maxOrNull() ?: 1.0
            if (max <= min) max = min + 1.0
            val pad = (max - min) * 0.08
            return (min - pad) to (max + pad)
        }
        val joint = if (normalizeEach) null else rangeOf(valid.flatMap { it.first })
        valid.forEach { (values, color) ->
            val (minV, maxV) = joint ?: rangeOf(values)
            val stepX = size.width / (values.size - 1).coerceAtLeast(1).toFloat()
            val path = Path()
            values.forEachIndexed { idx, v ->
                val x = idx * stepX
                val norm = ((v - minV) / (maxV - minV)).toFloat().coerceIn(0f, 1f)
                val y = size.height - (norm * (size.height - 10f) + 5f)
                if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path = path, color = color, style = Stroke(width = 3.5f, cap = StrokeCap.Round))
            val lastNorm = ((values.last() - minV) / (maxV - minV)).toFloat().coerceIn(0f, 1f)
            drawCircle(
                color = color,
                radius = 5f,
                center = Offset((values.size - 1) * stepX, size.height - (lastNorm * (size.height - 10f) + 5f))
            )
        }
    }
}

/** Grouped down/up bars per consumption bucket. */
@Composable
internal fun AnalyticsGroupedBars(
    buckets: List<SubscriberAnalyticsEngine.ConsumptionBucket>,
    modifier: Modifier = Modifier
) {
    if (buckets.isEmpty()) return
    Canvas(modifier = modifier.fillMaxWidth().height(110.dp)) {
        val maxGb = buckets.maxOfOrNull { maxOf(it.downloadGb, it.uploadGb) } ?: 1.0
        val safeMax = if (maxGb <= 0.0) 1.0 else maxGb
        val slotW = size.width / buckets.size.toFloat()
        val barW = (slotW * 0.32f).coerceAtLeast(4f)
        buckets.forEachIndexed { idx, bucket ->
            val slotX = idx * slotW
            val downH = (bucket.downloadGb / safeMax).toFloat() * (size.height - 8f)
            val upH = (bucket.uploadGb / safeMax).toFloat() * (size.height - 8f)
            val downX = slotX + slotW * 0.14f
            val upX = downX + barW + slotW * 0.06f
            if (downH > 0f) {
                drawRect(
                    color = EmeraldSecondary,
                    topLeft = Offset(downX, size.height - downH),
                    size = Size(barW, downH)
                )
            }
            if (upH > 0f) {
                drawRect(
                    color = CyanPrimary,
                    topLeft = Offset(upX, size.height - upH),
                    size = Size(barW, upH)
                )
            }
        }
    }
}

@Composable
private fun AnalyticsLegend(items: List<Pair<Color, String>>) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items.forEach { (color, label) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Canvas(modifier = Modifier.size(10.dp)) { drawCircle(color = color, radius = size.minDimension / 2f) }
                Text(text = label, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

/** Live CPE throughput (Mbps) from subscriber-scoped telemetry + binding/session summaries. */
@Composable
internal fun SubscriberThroughputAnalyticsCard(
    data: SubscriberAnalyticsEngine.SubscriberAnalyticsData,
    session: PppoeSession?,
    modifier: Modifier = Modifier
) {
    val points = data.throughputPoints
    val router = session?.takeIf { it.sessionId.startsWith("ros:") }
    AnalyticsCardShell(
        title = tr("السرعة الحية (Mbps)", "Live Throughput (Mbps)"),
        freshness = data.throughputFreshness,
        modifier = modifier
    ) {
        if (router != null) {
            val missing = router.lastQuality == com.example.noc.model.TelemetryQuality.MISSING_INTERIM
            ReferenceKeyValueRow(tr("واجهة الجلسة", "Session interface"),
                if (missing) tr("لا توجد مطابقة مؤكدة", "No verified match") else "<pppoe-${router.username}>")
            if (!missing) {
                val down = com.example.noc.engine.AccountingAndCounterEngine.formatBytesCompact(router.totalDownloadBytes)
                val up = com.example.noc.engine.AccountingAndCounterEngine.formatBytesCompact(router.totalUploadBytes)
                ReferenceKeyValueRow(tr("عداد الواجهة ↓ / ↑", "Interface counters ↓ / ↑"), "$down / $up")
            }
            ReferenceKeyValueRow(tr("آخر قراءة", "Last reading"),
                java.text.DateFormat.getDateTimeInstance().format(java.util.Date(router.lastInterimMillis)))
        }
        if (points.size == 1 && router != null) {
            ReferenceKeyValueRow(tr("الحالي ↓ / ↑", "Current ↓ / ↑"), "${formatMbps(points.last().rxMbps)} / ${formatMbps(points.last().txMbps)}")
        } else if (points.size < 2) {
            AnalyticsEmptyState(tr("لا توجد قياسات سرعة مسجلة لهذا المشترك", "No throughput measurements recorded for this subscriber"))
        } else {
            AnalyticsLineChart(
                series = listOf(
                    points.map { it.rxMbps } to EmeraldSecondary,
                    points.map { it.txMbps } to CyanPrimary
                ),
                modifier = Modifier.testTag("subscriber_throughput_chart")
            )
            AnalyticsLegend(
                listOf(
                    EmeraldSecondary to tr("تنزيل", "Download"),
                    CyanPrimary to tr("رفع", "Upload")
                )
            )
            Spacer(modifier = Modifier.height(4.dp))
            ReferenceKeyValueRow(tr("الحالي ↓ / ↑", "Current ↓ / ↑"), "${formatMbps(points.last().rxMbps)} / ${formatMbps(points.last().txMbps)}")
            ReferenceKeyValueRow(
                tr("الأقصى ↓ / ↑", "Peak ↓ / ↑"),
                "${formatMbps(points.maxOf { it.rxMbps })} / ${formatMbps(points.maxOf { it.txMbps })}"
            )
            ReferenceKeyValueRow(
                tr("المتوسط ↓ / ↑", "Average ↓ / ↑"),
                "${formatMbps(points.map { it.rxMbps }.average())} / ${formatMbps(points.map { it.txMbps }.average())}"
            )
        }
        if (router == null && data.bindingRxMbps != null) {
            ReferenceKeyValueRow(
                tr("آخر قياس مرتبط ↓ / ↑", "Last bound ↓ / ↑"),
                "${formatMbps(data.bindingRxMbps)} / ${formatMbps(data.bindingTxMbps ?: 0.0)}"
            )
        }
        if (router == null && session != null && session.uptimeSeconds > 0L) {
            val avgDown = session.totalDownloadBytes * 8.0 / session.uptimeSeconds / 1_000_000.0
            val avgUp = session.totalUploadBytes * 8.0 / session.uptimeSeconds / 1_000_000.0
            ReferenceKeyValueRow(tr("متوسط الجلسة ↓ / ↑", "Session avg ↓ / ↑"), "${formatMbps(avgDown)} / ${formatMbps(avgUp)}")
        }
    }
}

/** Daily / weekly / monthly consumption (GB) with period switcher. */
@Composable
internal fun SubscriberConsumptionAnalyticsCard(
    data: SubscriberAnalyticsEngine.SubscriberAnalyticsData,
    modifier: Modifier = Modifier
) {
    var period by remember(data.dailyBuckets, data.weeklyBuckets, data.monthlyBuckets) {
        mutableStateOf(SubscriberAnalyticsEngine.BucketPeriod.DAY)
    }
    val buckets = when (period) {
        SubscriberAnalyticsEngine.BucketPeriod.DAY -> data.dailyBuckets
        SubscriberAnalyticsEngine.BucketPeriod.WEEK -> data.weeklyBuckets
        SubscriberAnalyticsEngine.BucketPeriod.MONTH -> data.monthlyBuckets
    }
    AnalyticsCardShell(
        title = tr("الاستهلاك (GB)", "Consumption (GB)"),
        freshness = data.throughputFreshness,
        modifier = modifier
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(
                SubscriberAnalyticsEngine.BucketPeriod.DAY to tr("يومي", "Daily"),
                SubscriberAnalyticsEngine.BucketPeriod.WEEK to tr("أسبوعي", "Weekly"),
                SubscriberAnalyticsEngine.BucketPeriod.MONTH to tr("شهري", "Monthly")
            ).forEach { (p, label) ->
                TextButton(
                    onClick = { period = p },
                    modifier = Modifier.testTag("subscriber_consumption_period_${p.name.lowercase(Locale.US)}")
                ) {
                    Text(
                        text = label,
                        fontWeight = if (period == p) FontWeight.Bold else FontWeight.Normal,
                        color = if (period == p) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        if (buckets.isEmpty()) {
            AnalyticsEmptyState(
                when (period) {
                    SubscriberAnalyticsEngine.BucketPeriod.DAY -> tr("لا توجد بيانات استهلاك يومية مسجلة", "No daily consumption data recorded")
                    SubscriberAnalyticsEngine.BucketPeriod.WEEK -> tr("لا توجد بيانات استهلاك أسبوعية مسجلة", "No weekly consumption data recorded")
                    SubscriberAnalyticsEngine.BucketPeriod.MONTH -> tr("لا توجد بيانات استهلاك شهرية مسجلة", "No monthly consumption data recorded")
                }
            )
        } else {
            AnalyticsGroupedBars(buckets = buckets, modifier = Modifier.testTag("subscriber_consumption_chart"))
            AnalyticsLegend(
                listOf(
                    EmeraldSecondary to tr("تنزيل", "Download"),
                    CyanPrimary to tr("رفع", "Upload")
                )
            )
            Spacer(modifier = Modifier.height(4.dp))
            val fmt = remember { SimpleDateFormat("dd/MM", Locale.US) }
            buckets.forEach { bucket ->
                ReferenceKeyValueRow(
                    label = fmt.format(java.util.Date(bucket.startMillis)),
                    value = "${String.format(Locale.US, "%.2f", bucket.downloadGb)} / ${String.format(Locale.US, "%.2f", bucket.uploadGb)} GB"
                )
            }
            Text(
                text = if (data.consumptionFromSamples)
                    // Phase 7D.4: interval integration between samples is an estimate — label it as such.
                    tr("مقدّر من قياسات جهاز المشترك", "Estimated from CPE measurements")
                else
                    // Phase 7D.4: counters belong to the current session only
                    // (a reconnect starts new accumulators) — say exactly that.
                    tr("من عدادات الجلسة الحالية", "From current-session counters"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
}

/** Wireless signal / latency history (subscriber CPE scoped) + latest CCQ. */
@Composable
internal fun SubscriberWirelessAnalyticsCard(
    data: SubscriberAnalyticsEngine.SubscriberAnalyticsData,
    modifier: Modifier = Modifier
) {
    val points = data.scopedPoints
    AnalyticsCardShell(
        title = tr("الإشارة والزمن التاريخي", "Signal & Latency History"),
        freshness = data.throughputFreshness,
        modifier = modifier
    ) {
        if (points.size < 2) {
            AnalyticsEmptyState(
                if (data.cpeNode == null)
                    tr("لا يوجد جهاز مشترك مرتبط", "No linked CPE found")
                else
                    tr("لا يوجد سجل إشارة مسجل لهذا الجهاز", "No signal history recorded for this CPE")
            )
        } else {
            AnalyticsLineChart(
                series = listOf(
                    points.map { it.signalDbm.toDouble() } to AmberWarning,
                    points.map { it.latencyMs.toDouble() } to VioletTertiary
                ),
                modifier = Modifier.testTag("subscriber_wireless_chart"),
                normalizeEach = true
            )
            AnalyticsLegend(
                listOf(
                    AmberWarning to tr("إشارة (dBm)", "Signal (dBm)"),
                    VioletTertiary to tr("زمن (ms)", "Latency (ms)")
                )
            )
            Spacer(modifier = Modifier.height(4.dp))
        }
        if (data.latestSignalDbm != null) {
            ReferenceKeyValueRow(tr("آخر إشارة", "Latest Signal"), "${data.latestSignalDbm} dBm")
        }
        if (data.latestLatencyMs != null) {
            ReferenceKeyValueRow(tr("آخر زمن", "Latest Latency"), "${data.latestLatencyMs} ms")
        }
        // Phase 7C.2-E.3-B: device reachability and remote gateway state,
        // kept distinct from subscription/session status shown on the sheet.
        if (data.cpeNode != null) {
            ReferenceKeyValueRow(
                tr("وصول الجهاز", "Device Reachability"),
                data.deviceReachability.name
            )
        }
        if (data.remoteLinkState != SubscriberAnalyticsEngine.RemoteLinkState.NOT_REMOTE &&
            data.remoteLinkState != SubscriberAnalyticsEngine.RemoteLinkState.UNKNOWN
        ) {
            ReferenceKeyValueRow(
                tr("حالة البوابة عن بُعد", "Remote Gateway"),
                if (data.remoteLinkState == SubscriberAnalyticsEngine.RemoteLinkState.FAILING)
                    data.remoteFailureDetail ?: tr("فشل الاستطلاع عن بُعد", "Remote poll failing")
                else tr("مُقاس عبر البوابة", "Measured via gateway")
            )
        }
        if (data.latestCcqPercent != null) {
            ReferenceKeyValueRow("CCQ", "${data.latestCcqPercent}%")
            Text(
                text = tr("سجل CCQ غير مسجل — آخر قيمة فقط", "CCQ history is not recorded — latest value only"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}

/** ONT optical RX/TX history for the subscriber's own ONT (invoked only when an ONT is linked). */
@Composable
internal fun SubscriberOpticalAnalyticsCard(
    data: SubscriberAnalyticsEngine.SubscriberAnalyticsData,
    modifier: Modifier = Modifier
) {
    val readings = data.opticalReadings
    AnalyticsCardShell(
        title = tr("القراءات البصرية ONT", "ONT Optical Readings"),
        freshness = data.opticalFreshness,
        modifier = modifier
    ) {
        if (readings.size < 2) {
            AnalyticsEmptyState(tr("لا توجد قراءات بصرية مسجلة لهذا الـ ONT", "No optical readings recorded for this ONT"))
        } else {
            AnalyticsLineChart(
                series = listOf(
                    readings.map { it.rxPowerDbm } to CyanPrimary,
                    readings.map { it.txPowerDbm } to VioletTertiary
                ),
                modifier = Modifier.testTag("subscriber_optical_chart"),
                normalizeEach = true
            )
            AnalyticsLegend(
                listOf(
                    CyanPrimary to "RX dBm",
                    VioletTertiary to "TX dBm"
                )
            )
            Spacer(modifier = Modifier.height(4.dp))
            ReferenceKeyValueRow("RX", "${readings.last().rxPowerDbm} dBm")
            ReferenceKeyValueRow("TX", "${readings.last().txPowerDbm} dBm")
            ReferenceKeyValueRow(tr("أدنى RX", "Min RX"), "${readings.minOf { it.rxPowerDbm }} dBm")
            ReferenceKeyValueRow(tr("متوسط RX", "Avg RX"), "${String.format(Locale.US, "%.1f", readings.map { it.rxPowerDbm }.average())} dBm")
        }
        if (readings.size == 1) {
            ReferenceKeyValueRow("RX", "${readings.first().rxPowerDbm} dBm")
            ReferenceKeyValueRow("TX", "${readings.first().txPowerDbm} dBm")
        }
    }
}

@Composable
private fun topologyKindLabel(kind: SubscriberAnalyticsEngine.TopologySegmentKind): Pair<String, ImageVector> = when (kind) {
    SubscriberAnalyticsEngine.TopologySegmentKind.SUBSCRIBER ->
        tr("المشترك", "Subscriber") to Icons.Filled.Person
    SubscriberAnalyticsEngine.TopologySegmentKind.CPE ->
        tr("جهاز المشترك", "CPE") to Icons.Filled.Router
    SubscriberAnalyticsEngine.TopologySegmentKind.ONT ->
        "ONT" to Icons.Filled.Router
    SubscriberAnalyticsEngine.TopologySegmentKind.DISTRIBUTION_BOX ->
        tr("صندوق توزيع", "Distribution Box") to Icons.Filled.Cable
    SubscriberAnalyticsEngine.TopologySegmentKind.SPLITTER ->
        tr("مقسّم", "Splitter") to Icons.Filled.CallSplit
    SubscriberAnalyticsEngine.TopologySegmentKind.PON_PORT ->
        tr("منفذ PON", "PON Port") to Icons.Filled.Bolt
    SubscriberAnalyticsEngine.TopologySegmentKind.OLT ->
        "OLT" to Icons.Filled.Hub
    SubscriberAnalyticsEngine.TopologySegmentKind.SECTOR ->
        tr("السكتر", "Sector") to Icons.Filled.Sensors
    SubscriberAnalyticsEngine.TopologySegmentKind.TOWER ->
        tr("البرج", "Tower") to Icons.Filled.CellTower
    SubscriberAnalyticsEngine.TopologySegmentKind.ROUTER ->
        tr("الراوتر", "Router") to Icons.Filled.Hub
}

/** Subscriber → CPE/ONT → … → Tower/OLT chain from the resolved company-scoped binding. */
@Composable
internal fun SubscriberTopologyAnalyticsCard(
    data: SubscriberAnalyticsEngine.SubscriberAnalyticsData,
    modifier: Modifier = Modifier
) {
    ErpCard(modifier = modifier.fillMaxWidth()) {
        Text(
            text = tr("مخطط الارتباط", "Topology Chain"),
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            data.topologySegments.forEachIndexed { index, segment ->
                if (index > 0) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 14.dp).size(16.dp)
                    )
                }
                val (label, icon) = topologyKindLabel(segment.kind)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        icon,
                        contentDescription = label,
                        tint = if (segment.name != null) EmeraldSecondary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(26.dp)
                    )
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = segment.name ?: "—",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}
