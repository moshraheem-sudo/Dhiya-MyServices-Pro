package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MoreTime
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.PowerOff
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.core.preferences.AppLanguage
import com.example.core.utils.NetworkProbeHelper
import com.example.core.utils.formatDate
import com.example.core.utils.formatDateTime
import com.example.core.utils.formatIqd
import com.example.core.utils.tr
import com.example.core.utils.trSync
import com.example.data.model.MessageChannel
import com.example.data.model.Subscriber
import com.example.noc.engine.AccountingAndCounterEngine
import com.example.noc.model.PppoeSession
import com.example.noc.model.PppoeSessionStatus
import com.example.noc.model.SubscriberAssociationStatus
import com.example.ui.components.CompactButton
import com.example.ui.components.CompactOutlinedButton
import com.example.ui.components.ErpCard
import com.example.ui.components.StatusPill
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CoralDanger
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSecondary
import com.example.ui.theme.VioletTertiary
import com.example.viewmodel.MainErpUiState
import com.example.viewmodel.MainErpViewModel

/**
 * Phase 7D.1 — reference subscriber-detail sections shared by the detail
 * sheet ([SubscriberDetailContent]) and the full workspace screen
 * ([SubscriberWorkspaceScreen]) so both surfaces present the same layout:
 * green summary card, debt card, five quick actions (extend / edit /
 * disable / disconnect / more), expandable connection information
 * (session duration, upload/download, session IP) and device information
 * (refresh / configuration / actual reachability).
 *
 * Subscription status, live connection status, PPPoE session status and
 * device reachability are rendered as independent pills/rows and never
 * derived from one another.
 */

/** One overflow-menu entry of the quick-actions "More" action. */
internal data class SubscriberMoreAction(
    val label: String,
    val icon: ImageVector? = null,
    val enabled: Boolean = true,
    val onClick: () -> Unit
)

/** Label/value row whose value wraps instead of truncating (long names, IPs, IDs). */
@Composable
internal fun ReferenceKeyValueRow(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.38f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = valueColor,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(0.62f)
        )
    }
}

/** Compact "2d 3h" / "4h 12m" / "9m 40s" rendering of a PPPoE uptime counter. */
internal fun formatSessionDuration(totalSeconds: Long): String {
    val clamped = totalSeconds.coerceAtLeast(0L)
    val days = clamped / 86_400L
    val hours = (clamped % 86_400L) / 3_600L
    val minutes = (clamped % 3_600L) / 60L
    val seconds = clamped % 60L
    return when {
        days > 0L -> "${days}d ${hours}h"
        hours > 0L -> "${hours}h ${minutes}m"
        minutes > 0L -> "${minutes}m ${seconds}s"
        else -> "${seconds}s"
    }
}

/** Plain-text subscriber summary used by the toolbar copy action on both surfaces. */
internal fun subscriberClipboardText(subscriber: Subscriber, language: AppLanguage): String = listOf(
    trSync(language, "الاسم", "Name") + ": ${subscriber.fullName}",
    trSync(language, "الحساب", "Username") + ": ${subscriber.username}",
    trSync(language, "الهاتف", "Phone") + ": ${subscriber.phone}",
    trSync(language, "الباقة", "Package") + ": ${subscriber.packageName}",
    trSync(language, "الانتهاء", "Expiry") + ": ${formatDate(subscriber.expiryDateMillis)} (${subscriber.remainingDays} ${trSync(language, "يوم", "days")})",
    trSync(language, "الدين", "Debt") + ": ${formatIqd(subscriber.debtAmount)}",
    trSync(language, "الرصيد الدائن", "Credit") + ": ${formatIqd(subscriber.creditBalance)}",
    trSync(language, "المسؤول", "Manager") + ": ${subscriber.managerName?.ifBlank { null } ?: "—"}"
).joinToString("\n")

internal fun copySubscriberSummary(context: Context, subscriber: Subscriber, language: AppLanguage) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("subscriber", subscriberClipboardText(subscriber, language)))
    Toast.makeText(context, trSync(language, "تم نسخ ملخص المشترك", "Copied subscriber summary"), Toast.LENGTH_SHORT).show()
}

/** Sends the configured WhatsApp debt/expiry reminder template (same logic as the sheet's WhatsApp action). */
internal fun sendSubscriberDebtReminder(
    context: Context,
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    subscriber: Subscriber
) {
    val compName = state.activeCompany?.networkName ?: state.activeCompany?.name ?: "MyServices Pro"
    val tpl = if (subscriber.debtAmount > 0.0) state.portalSettings.debtTemplate
    else if (subscriber.remainingDays <= 3L) state.portalSettings.expiryTemplate
    else state.portalSettings.renewalTemplate
    val msg = (tpl ?: "مرحباً {name}، اشتراكك في {network} - {package} ينتهي في {expiry}. الدين: {debt}")
        .replace("{name}", subscriber.fullName)
        .replace("{network}", compName)
        .replace("{package}", subscriber.packageName)
        .replace("{expiry}", formatDate(subscriber.expiryDateMillis))
        .replace("{debt}", formatIqd(subscriber.debtAmount))
    NetworkProbeHelper.openWhatsApp(context, subscriber.phone, msg)
    viewModel.logMessage(subscriber.companyId, MessageChannel.WHATSAPP, subscriber.fullName, subscriber.phone, "تذكير بالدين/الاشتراك", msg)
}

/**
 * Green subscriber summary card: account identity, independent status
 * pills (subscription / connection / association), package, remaining
 * time, expiry, debt, phone and manager.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SubscriberSummaryCard(
    subscriber: Subscriber,
    assocStatus: SubscriberAssociationStatus?,
    modifier: Modifier = Modifier
) {
    ErpCard(modifier = modifier.fillMaxWidth(), accentColor = EmeraldSecondary) {
        Text(
            text = subscriber.fullName,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "${subscriber.username} · ${subscriber.phone}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            StatusPill(text = subscriber.status, color = subscriberStatusColor(subscriber.status))
            StatusPill(
                text = if (subscriber.online) tr("متصل الآن", "Online") else tr("منقطع", "Offline"),
                color = if (subscriber.online) EmeraldSecondary else AmberWarning
            )
            if (assocStatus != null) {
                StatusPill(
                    text = tr("الارتباط: ${assocStatus.labelAr}", "Assoc: ${assocStatus.labelEn}"),
                    color = associationStatusColor(assocStatus)
                )
            }
            if (subscriber.fixedPrice > 0) {
                StatusPill(
                    text = tr("سعر ثابت: ${formatIqd(subscriber.fixedPrice)}", "Fixed: ${formatIqd(subscriber.fixedPrice)}"),
                    color = CyanPrimary
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        ReferenceKeyValueRow(tr("الباقة", "Package"), subscriber.packageName)
        ReferenceKeyValueRow(
            tr("الوقت المتبقي", "Remaining"),
            "${subscriber.remainingDays} ${tr("يوم", "days")}"
        )
        ReferenceKeyValueRow(tr("تاريخ الانتهاء", "Expiry"), formatDate(subscriber.expiryDateMillis))
        ReferenceKeyValueRow(
            tr("الدين", "Debt"),
            formatIqd(subscriber.debtAmount),
            valueColor = if (subscriber.debtAmount > 0.0) CoralDanger else MaterialTheme.colorScheme.onSurface
        )
        ReferenceKeyValueRow(tr("الهاتف", "Phone"), subscriber.phone.ifBlank { "—" })
        ReferenceKeyValueRow(
            tr("المسؤول", "Manager"),
            subscriber.managerName?.ifBlank { null } ?: "—"
        )
    }
}

/**
 * Debt card: prominent debt/credit amounts with payment, reminder and
 * add-debt actions. Payment actions obey the caller's finance permission;
 * the reminder is a communication action like Call/WhatsApp.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SubscriberDebtCard(
    subscriber: Subscriber,
    canManageDebt: Boolean,
    onPay: () -> Unit,
    onReminder: () -> Unit,
    onAddDebt: () -> Unit,
    modifier: Modifier = Modifier,
    payTag: String? = null,
    reminderTag: String? = null,
    addTag: String? = null
) {
    val hasDebt = subscriber.debtAmount > 0.0
    ErpCard(
        modifier = modifier.fillMaxWidth(),
        accentColor = if (hasDebt) CoralDanger else EmeraldSecondary
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(tr("الديون والرصيد", "Debt & Credit"), fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = formatIqd(subscriber.debtAmount),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (hasDebt) CoralDanger else EmeraldSecondary
                )
                Text(
                    text = "${tr("الرصيد الدائن", "Credit balance")}: ${formatIqd(subscriber.creditBalance)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            CompactButton(
                text = tr("تسديد الدين", "Pay Debt"),
                icon = Icons.Filled.Payments,
                onClick = onPay,
                enabled = canManageDebt,
                modifier = payTag?.let { Modifier.testTag(it) } ?: Modifier
            )
            CompactOutlinedButton(
                text = tr("تذكير", "Reminder"),
                icon = Icons.Filled.Send,
                onClick = onReminder,
                modifier = reminderTag?.let { Modifier.testTag(it) } ?: Modifier
            )
            CompactOutlinedButton(
                text = tr("إضافة دين", "Add Debt"),
                icon = Icons.Filled.Add,
                onClick = onAddDebt,
                enabled = canManageDebt,
                modifier = addTag?.let { Modifier.testTag(it) } ?: Modifier
            )
        }
    }
}

/**
 * Five reference quick actions: Extend, Edit, Disable/Enable,
 * Disconnect and More (overflow menu supplied by the caller).
 * Every action is independent: Disconnect only forces the live session
 * offline and never touches subscription status.
 */
@Composable
internal fun SubscriberQuickActionsRow(
    extendEnabled: Boolean,
    onExtend: () -> Unit,
    onEdit: () -> Unit,
    suspended: Boolean,
    toggleEnabled: Boolean,
    onToggleSuspend: () -> Unit,
    online: Boolean,
    disconnectEnabled: Boolean,
    onDisconnect: () -> Unit,
    moreActions: List<SubscriberMoreAction>,
    modifier: Modifier = Modifier,
    extendTag: String? = null,
    editTag: String? = null,
    toggleTag: String? = null,
    disconnectTag: String? = null,
    moreTag: String? = null
) {
    var moreExpanded by remember { mutableStateOf(false) }
    Column(modifier = modifier.fillMaxWidth()) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.Top
    ) {
        QuickActionItem(
            label = tr("تمديد", "Extend"),
            icon = Icons.Filled.MoreTime,
            enabled = extendEnabled,
            onClick = onExtend,
            tag = extendTag,
            modifier = Modifier.weight(1f)
        )
        QuickActionItem(
            label = tr("تعديل", "Edit"),
            icon = Icons.Filled.Edit,
            enabled = true,
            onClick = onEdit,
            tag = editTag,
            modifier = Modifier.weight(1f)
        )
        QuickActionItem(
            label = if (suspended) tr("تفعيل", "Enable") else tr("إيقاف", "Disable"),
            icon = if (suspended) Icons.Filled.PowerSettingsNew else Icons.Filled.Block,
            enabled = toggleEnabled,
            onClick = onToggleSuspend,
            tag = toggleTag,
            modifier = Modifier.weight(1f)
        )
        QuickActionItem(
            label = tr("قطع محلي", "Disconnect (local)"),
            icon = Icons.Filled.PowerOff,
            enabled = disconnectEnabled,
            onClick = onDisconnect,
            tag = disconnectTag,
            modifier = Modifier.weight(1f)
        )
        Box(modifier = Modifier.weight(1f)) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth()
            ) {
                IconButton(
                    onClick = { moreExpanded = true },
                    modifier = moreTag?.let { Modifier.size(44.dp).testTag(it) } ?: Modifier.size(44.dp)
                ) {
                    Icon(
                        Icons.Filled.MoreHoriz,
                        contentDescription = tr("المزيد", "More"),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                Text(
                    text = tr("المزيد", "More"),
                    style = MaterialTheme.typography.labelSmall,
                    textAlign = TextAlign.Center
                )
            }
            DropdownMenu(expanded = moreExpanded, onDismissRequest = { moreExpanded = false }) {
                moreActions.forEach { action ->
                    DropdownMenuItem(
                        text = { Text(action.label) },
                        leadingIcon = action.icon?.let { ic -> { Icon(ic, contentDescription = null) } },
                        enabled = action.enabled,
                        onClick = {
                            moreExpanded = false
                            action.onClick()
                        }
                    )
                }
            }
        }
    }
    // Phase 7D.2 honesty: Disconnect only flips the local online flag.
    Text(
        text = tr(
            "قطع الاتصال يغيّر الحالة المحلية فقط ولا ينهي الجلسة لدى المزود.",
            "Disconnect changes the local flag only; it does not terminate the provider session."
        ),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp)
    )
    }
}

@Composable
private fun QuickActionItem(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    onClick: () -> Unit,
    tag: String?,
    modifier: Modifier = Modifier
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.fillMaxWidth()
    ) {
        IconButton(
            onClick = onClick,
            enabled = enabled,
            modifier = tag?.let { Modifier.size(44.dp).testTag(it) } ?: Modifier.size(44.dp)
        ) {
            Icon(
                icon,
                contentDescription = label,
                tint = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            textAlign = TextAlign.Center,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * Expandable connection information: session duration, upload/download
 * totals and session IP (plus MAC/NAS when a PPPoE session exists).
 * The header pill shows the measured session status independently of
 * subscription status and of the subscriber's online flag.
 */
@Composable
internal fun SubscriberConnectionInfoCard(
    subscriber: Subscriber,
    session: PppoeSession?,
    modifier: Modifier = Modifier,
    initiallyExpanded: Boolean = true
) {
    var expanded by remember(subscriber.id, session?.sessionId) { mutableStateOf(initiallyExpanded) }
    ErpCard(modifier = modifier.fillMaxWidth(), accentColor = CyanPrimary) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                Icons.Filled.Wifi,
                contentDescription = null,
                tint = CyanPrimary,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = tr("معلومات الاتصال", "Connection Information"),
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            if (session != null) {
                val statusColor = when (session.status) {
                    PppoeSessionStatus.ACTIVE -> EmeraldSecondary
                    PppoeSessionStatus.STALE -> VioletTertiary
                    PppoeSessionStatus.EXPIRED_BLOCKED -> CoralDanger
                    PppoeSessionStatus.CLOSED -> AmberWarning
                    PppoeSessionStatus.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                StatusPill(
                    text = tr(session.status.labelAr, session.status.labelEn),
                    color = statusColor
                )
            } else {
                StatusPill(
                    text = if (subscriber.online) tr("متصل الآن", "Online") else tr("منقطع", "Offline"),
                    color = if (subscriber.online) EmeraldSecondary else AmberWarning
                )
            }
            Icon(
                if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                contentDescription = tr("طي/فتح", "Expand/Collapse"),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        AnimatedVisibility(visible = expanded) {
            Column(modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                ReferenceKeyValueRow(
                    tr("مدة الجلسة", "Session Duration"),
                    if (session != null) formatSessionDuration(session.uptimeSeconds)
                    else subscriber.sessionDurationText?.ifBlank { null } ?: "—"
                )
                ReferenceKeyValueRow(
                    tr("التحميل", "Download"),
                    if (session != null) AccountingAndCounterEngine.formatBytesCompact(session.totalDownloadBytes)
                    else "${subscriber.downloadGb} GB"
                )
                ReferenceKeyValueRow(
                    tr("الرفع", "Upload"),
                    if (session != null) AccountingAndCounterEngine.formatBytesCompact(session.totalUploadBytes)
                    else "${subscriber.uploadGb} GB"
                )
                ReferenceKeyValueRow(
                    tr("عنوان IP للجلسة", "Session IP"),
                    session?.framedIpAddress?.ifBlank { null } ?: subscriber.ipAddress ?: "—"
                )
                ReferenceKeyValueRow(
                    "MAC",
                    session?.callingStationMac?.ifBlank { null } ?: subscriber.macAddress ?: "—"
                )
                if (session != null && session.nasIpAddress.isNotBlank()) {
                    ReferenceKeyValueRow("NAS", session.nasIpAddress)
                }
                if (session != null) {
                    ReferenceKeyValueRow(
                        tr("آخر تحديث للجلسة", "Last Session Update"),
                        formatDateTime(session.lastInterimMillis)
                    )
                }
            }
        }
    }
}

/**
 * Device information: linked CPE/device identity, sector and signal,
 * with Refresh (actual probe, caller-supplied), Configuration (binding
 * editor) and an actual-reachability pill that is independent of the
 * subscriber's subscription and session status. [fetchAction] lets the
 * sheet embed its permission-gated read-only CPE fetch button.
 */
@Composable
internal fun SubscriberDeviceInfoCard(
    deviceName: String?,
    deviceModel: String?,
    ipAddress: String?,
    sectorName: String?,
    reachable: Boolean?,
    signalText: String?,
    onRefresh: (() -> Unit)?,
    onConfigure: () -> Unit,
    modifier: Modifier = Modifier,
    configureTag: String? = null,
    refreshTag: String? = null,
    fetchAction: (@Composable () -> Unit)? = null
) {
    ErpCard(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                Icons.Filled.Router,
                contentDescription = null,
                tint = EmeraldSecondary,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = tr("معلومات الجهاز", "Device Information"),
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            val (reachText, reachColor) = when (reachable) {
                true -> tr("قابل للوصول", "Reachable") to EmeraldSecondary
                false -> tr("غير قابل للوصول", "Unreachable") to CoralDanger
                null -> tr("غير معروف", "Unknown") to MaterialTheme.colorScheme.onSurfaceVariant
            }
            StatusPill(text = reachText, color = reachColor)
        }
        Spacer(modifier = Modifier.height(4.dp))
        val deviceLabel = listOfNotNull(
            deviceName?.ifBlank { null },
            deviceModel?.ifBlank { null }
        ).joinToString(" · ")
        if (deviceLabel.isNotBlank()) {
            ReferenceKeyValueRow(tr("الجهاز", "Device"), deviceLabel)
        }
        if (!ipAddress.isNullOrBlank()) {
            ReferenceKeyValueRow("IP", ipAddress)
        }
        if (!sectorName.isNullOrBlank()) {
            ReferenceKeyValueRow(tr("السكتر", "Sector"), sectorName)
        }
        if (!signalText.isNullOrBlank()) {
            ReferenceKeyValueRow(tr("الإشارة", "Signal"), signalText)
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CompactOutlinedButton(
                text = tr("تحديث", "Refresh"),
                icon = Icons.Filled.Refresh,
                onClick = { onRefresh?.invoke() },
                enabled = onRefresh != null,
                modifier = Modifier.weight(1f).then(refreshTag?.let { Modifier.testTag(it) } ?: Modifier)
            )
            CompactOutlinedButton(
                text = tr("الإعدادات", "Configuration"),
                icon = Icons.Filled.Tune,
                onClick = onConfigure,
                modifier = Modifier.weight(1f).then(configureTag?.let { Modifier.testTag(it) } ?: Modifier)
            )
        }
        if (fetchAction != null) {
            Spacer(modifier = Modifier.height(6.dp))
            fetchAction()
        }
    }
}
