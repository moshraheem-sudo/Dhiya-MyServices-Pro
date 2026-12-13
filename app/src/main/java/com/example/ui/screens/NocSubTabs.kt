package com.example.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.utils.tr
import com.example.data.model.DeviceVendor
import com.example.noc.adapters.FirmwareCapabilityDetector
import com.example.noc.contracts.ArchitectureReadinessRegistry
import com.example.noc.contracts.SnmpVersion
import com.example.noc.contracts.TransportMode
import com.example.noc.engine.AccountingAndCounterEngine
import com.example.noc.model.DeviceCredentialProfile
import com.example.noc.model.ManagementProtocol
import com.example.noc.model.PppoeSession
import com.example.noc.model.PppoeSessionStatus
import com.example.noc.model.TelemetryPoint
import com.example.noc.model.TunnelStatus
import com.example.ui.components.CompactButton
import com.example.ui.components.CompactOutlinedButton
import com.example.ui.components.ErpCard
import com.example.ui.components.NumberTextField
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CoralDanger
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSecondary
import com.example.ui.theme.VioletTertiary
import com.example.viewmodel.MainErpUiState
import com.example.viewmodel.MainErpViewModel

@Composable
fun TelemetrySparkline(
    points: List<TelemetryPoint>,
    lineColor: Color,
    modifier: Modifier = Modifier
) {
    if (points.size < 2) return
    val values = points.map { it.rxMbps.toFloat() }
    val minV = values.minOrNull() ?: 0f
    val maxV = (values.maxOrNull() ?: 1f).let { if (it <= minV) minV + 1f else it }

    Canvas(modifier = modifier.fillMaxWidth().height(42.dp)) {
        val stepX = size.width / (values.size - 1).coerceAtLeast(1)
        val path = Path()
        values.forEachIndexed { idx, v ->
            val x = idx * stepX
            val norm = (v - minV) / (maxV - minV)
            val y = size.height - (norm * (size.height - 8f) + 4f)
            if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path = path, color = lineColor, style = Stroke(width = 4f, cap = StrokeCap.Round))
        val lastX = (values.size - 1) * stepX
        val lastNorm = (values.last() - minV) / (maxV - minV)
        val lastY = size.height - (lastNorm * (size.height - 8f) + 4f)
        drawCircle(color = lineColor, radius = 6f, center = Offset(lastX, lastY))
    }
}

@OptIn(ExperimentalLayoutApi::class)
fun LazyListScope.nocSessionsTabContent(
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    sessionFilter: PppoeSessionStatus?,
    onSelectFilter: (PppoeSessionStatus?) -> Unit
) {
    val sessions = state.noc.sessions
    val filtered = if (sessionFilter == null) sessions else sessions.filter { it.status == sessionFilter }

    item {
        ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = CyanPrimary) {
            SectionHeader(title = tr("جلسات PPPoE وحماية عدادات RADIUS", "PPPoE Sessions & Accounting Safeguards"))
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                tr("تُظهر كل جلسة مصدر القياس وحالته (مقاس، مخزّن، قديم، محاكاة، غير معروف) مع منع تكرار حزم RADIUS ومعالجة تصفير العداد.", "Shows exact freshness (Measured, Cached, Stale, Simulated) plus duplicate/reset counter protection."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = sessionFilter == null, onClick = { onSelectFilter(null) }, label = { Text(tr("الكل (${sessions.size})", "All (${sessions.size})"), maxLines = 1, softWrap = false) })
                PppoeSessionStatus.entries.filter { it != PppoeSessionStatus.CLOSED }.forEach { st ->
                    val cnt = sessions.count { it.status == st }
                    FilterChip(selected = sessionFilter == st, onClick = { onSelectFilter(st) }, label = { Text("${st.labelAr} ($cnt)", maxLines = 1, softWrap = false) })
                }
            }
        }
    }

    items(filtered, key = { it.sessionId }) { sess ->
        SessionCard(session = sess, viewModel = viewModel, isSynthetic = state.noc.syntheticBannerEnabled)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SessionCard(
    session: PppoeSession,
    viewModel: MainErpViewModel,
    isSynthetic: Boolean
) {
    val stColor = when (session.status) {
        PppoeSessionStatus.ACTIVE -> EmeraldSecondary
        PppoeSessionStatus.STALE -> AmberWarning
        PppoeSessionStatus.EXPIRED_BLOCKED -> CoralDanger
        PppoeSessionStatus.UNKNOWN -> VioletTertiary
        PppoeSessionStatus.CLOSED -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val dlText = AccountingAndCounterEngine.formatBytesCompact(session.totalDownloadBytes)
    val ulText = AccountingAndCounterEngine.formatBytesCompact(session.totalUploadBytes)
    val monthText = AccountingAndCounterEngine.formatBytesCompact(session.monthlyDownloadBytes + session.monthlyUploadBytes)

    ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = stColor) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("${session.subscriberName} (@${session.username})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("IP: ${session.framedIpAddress.ifBlank { "—" }} · MAC: ${session.callingStationMac.ifBlank { "—" }}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                StatusPill(text = session.status.labelAr, color = stColor)
                DataFreshnessBadge(session.freshness)
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("↓ $dlText", style = MaterialTheme.typography.labelSmall, color = CyanPrimary, fontWeight = FontWeight.SemiBold)
            Text("↑ $ulText", style = MaterialTheme.typography.labelSmall, color = EmeraldSecondary, fontWeight = FontWeight.SemiBold)
            Text(tr("شهري: $monthText", "Month: $monthText"), style = MaterialTheme.typography.labelSmall)
            Text("${session.telemetrySource.labelEn} · Seq #${session.lastInterimSeq}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (isSynthetic) {
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CompactOutlinedButton(text = tr("اختبار تصفير", "Counter Reset"), icon = Icons.Filled.RestartAlt, onClick = { viewModel.nocSimulateCounterReset(session.sessionId) })
                CompactOutlinedButton(text = tr("اختبار تكرار", "Dup Packet"), icon = Icons.Filled.Speed, onClick = { viewModel.nocSimulateDuplicateInterim(session.sessionId) })
                CompactOutlinedButton(text = tr("تعليق", "Stale"), onClick = { viewModel.nocSimulateStaleSession(session.sessionId) }, contentColor = AmberWarning)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
fun LazyListScope.nocTunnelsAndAdaptersTabContent(
    state: MainErpUiState,
    viewModel: MainErpViewModel
) {
    item {
        val reach = state.noc.reachability
        val reachColor = when (reach.mode) {
            TransportMode.DIRECT_LAN -> EmeraldSecondary
            TransportMode.VPN_TUNNEL -> CyanPrimary
            TransportMode.OUTSIDE_NETWORK_UNROUTED -> AmberWarning
            TransportMode.WEB_RELAY -> VioletTertiary
            TransportMode.UNKNOWN -> CoralDanger
        }
        ErpCard(modifier = Modifier.fillMaxWidth().testTag("noc_reachability_card"), accentColor = reachColor) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                    Icon(Icons.Filled.Security, contentDescription = null, tint = reachColor, modifier = Modifier.size(20.dp))
                    Column {
                        Text(tr("حالة مسار الشبكة و VPN", "LAN / VPN Reachability"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text("${reach.mode.name} · ${reach.provenance.labelAr}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                CompactOutlinedButton(text = tr("تحديث", "Refresh"), icon = Icons.Filled.Refresh, onClick = { viewModel.nocRefreshLanReachability() })
            }
            Spacer(modifier = Modifier.height(4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                StatusPill(tr(if (reach.isInsideTargetSubnet) "داخل نطاق الشبكة" else "خارج النطاق المحلي", if (reach.isInsideTargetSubnet) "Target Subnet" else "Outside Subnet"), if (reach.isInsideTargetSubnet) EmeraldSecondary else AmberWarning)
                StatusPill(tr(if (reach.activeVpnInterfaceDetected) "VPN نشط" else "بدون VPN", if (reach.activeVpnInterfaceDetected) "VPN Active" else "No VPN"), if (reach.activeVpnInterfaceDetected) CyanPrimary else MaterialTheme.colorScheme.onSurfaceVariant)
                StatusPill(tr("مؤقت RE-02: بانتظار التوثيق", "RE-02 Timer: Awaiting RE"), VioletTertiary)
            }
        }
    }

    item {
        SavedCredentialsSectionCard(
            credentials = state.noc.credentialProfiles,
            canManageTopology = state.rolePermissions.canManageNocTopology,
            viewModel = viewModel
        )
    }

    item { MikroTikMultiProtocolCollectorCard(state = state, viewModel = viewModel) }

    item { SnmpLiveProbeCard(state = state, viewModel = viewModel) }

    items(state.noc.tunnels, key = { it.id }) { tun ->
        val tunColor = when (tun.status) {
            TunnelStatus.CONNECTED -> EmeraldSecondary
            TunnelStatus.DEGRADED -> AmberWarning
            TunnelStatus.DISCONNECTED -> CoralDanger
            TunnelStatus.UNCONFIGURED -> MaterialTheme.colorScheme.onSurfaceVariant
        }
        ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = tunColor) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(tun.siteName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text("${tun.tunnelType.labelAr} · ${tun.endpointLabel}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                StatusPill(text = tun.status.labelAr, color = tunColor)
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text("CIDR: ${tun.tunnelCidr} · ${tun.allowedPrivateSubnets.joinToString(", ")}", style = MaterialTheme.typography.labelSmall)
            Spacer(modifier = Modifier.height(6.dp))
            CompactOutlinedButton(
                text = if (tun.status == TunnelStatus.DISCONNECTED) tr("إعادة وصل النفق", "Reconnect") else tr("اختبار انقطاع الوكيل", "Test Disconnect"),
                icon = Icons.Filled.VpnKey,
                enabled = state.rolePermissions.canManageNocTopology,
                onClick = { viewModel.nocToggleTunnelDisconnect(tun.siteId) },
                contentColor = if (tun.status == TunnelStatus.DISCONNECTED) EmeraldSecondary else AmberWarning
            )
        }
    }

    item { SectionHeader(title = tr("قدرات المحولات واكتشاف النسخ", "Vendor & Firmware Capability Matrix")) }
    items(FirmwareCapabilityDetector.allSupportedVendorProfiles(), key = { "${it.vendor.name}_${it.firmwareFamily}" }) { cap ->
        ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = CyanPrimary) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("${cap.vendor.labelAr} · ${cap.firmwareFamily}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(cap.recommendedProtocol.labelAr, style = MaterialTheme.typography.labelSmall, color = CyanPrimary)
                }
                StatusPill(text = tr("قراءة فقط", "Read-Only"), color = EmeraldSecondary)
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(cap.notesAr, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    item {
        ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = VioletTertiary) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Memory, contentDescription = null, tint = VioletTertiary, modifier = Modifier.size(20.dp))
                Text(tr("سجل جاهزية العقود والهندسة العكسية (RE-01..RE-11)", "Architecture Readiness & RE Gap Registry"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
            Spacer(modifier = Modifier.height(6.dp))
            ArchitectureReadinessRegistry.snapshot().forEachIndexed { idx, sub ->
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(sub.titleAr, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Text(sub.gapSummary, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    StatusPill(text = sub.provenance.labelEn.substringBefore(" "), color = if (sub.isLiveOperational) EmeraldSecondary else AmberWarning)
                }
                if (idx < ArchitectureReadinessRegistry.snapshot().lastIndex) HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f))
            }
        }
    }
}

@Composable
private fun SavedCredentialsSectionCard(
    credentials: List<DeviceCredentialProfile>,
    canManageTopology: Boolean,
    viewModel: MainErpViewModel
) {
    var showAddCred by remember { mutableStateOf(false) }

    ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = CyanPrimary) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                Icon(Icons.Filled.Key, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(18.dp))
                Text(tr("ملفات الاعتماد المشفرة (Keystore)", "Encrypted Router/SNMP Profiles"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
            CompactButton(text = tr("+ حفظ", "+ Add"), icon = Icons.Filled.Add, enabled = canManageTopology, onClick = { showAddCred = true }, modifier = Modifier.testTag("noc_add_cred_btn"))
        }
        if (credentials.isEmpty()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(tr("لا توجد بيانات دخول محفوظة بعد. تحفظ كلمات السر مشفرة بـ AES-GCM داخل AndroidKeyStore وبصلاحية قراءة فقط، ولا تُصدّر أبداً في النسخ الاحتياطي.", "No saved profiles yet. Secrets are encrypted in AndroidKeyStore AES-GCM (Read-Only) and never exported in backups."), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Spacer(modifier = Modifier.height(6.dp))
            credentials.forEach { c ->
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${c.label} (${c.host}:${c.port})", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        Text("${c.protocol.labelEn} · User: ${c.username} · RO", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (canManageTopology) {
                        IconButton(onClick = { viewModel.nocDeleteCredentialProfile(c.id) }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Filled.Delete, contentDescription = tr("حذف", "Delete"), tint = CoralDanger, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
    }

    if (showAddCred) {
        AddCredentialProfileDialog(initial = null, onDismiss = { showAddCred = false }) { id, label, host, port, proto, user, secret, priv, sshPin ->
            viewModel.nocSaveCredentialProfile(id, label, host, port, proto, user, secret, priv, sshPin)
            showAddCred = false
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MikroTikMultiProtocolCollectorCard(state: MainErpUiState, viewModel: MainErpViewModel) {
    var host by remember { mutableStateOf("") }
    var protocol by remember { mutableStateOf(ManagementProtocol.ROUTEROS_REST) }
    var portText by remember(protocol) {
        mutableStateOf(
            when (protocol) {
                ManagementProtocol.ROUTEROS_API_PLAIN -> "8728"
                ManagementProtocol.ROUTEROS_API_TLS -> "8729"
                else -> "443"
            }
        )
    }
    var username by remember { mutableStateOf("") }
    var password by remember(host, protocol, portText, username) { mutableStateOf("") }

    ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = CyanPrimary) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Filled.Router, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(20.dp))
            Text(tr("جامع MikroTik متعدد القنوات (قراءة فقط)", "MikroTik REST & Binary Collector (RO)"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        }
        Text(tr("احفظ حساب قراءة فقط للشركة، ثم اختره في الوضع الحي. تُجمع ثلاث قراءات لرسم سرعة جلسات PPPoE.",
            "Save a company read-only profile, then select it in Live mode. Three samples chart PPPoE rates."),
            style = MaterialTheme.typography.bodySmall)
        state.noc.credentialProfiles.filter {
            it.hasStoredSecret && it.readOnlyEnforced && it.companyId == state.activeCompany?.id &&
                it.protocol in setOf(ManagementProtocol.ROUTEROS_REST, ManagementProtocol.ROUTEROS_API_TLS,
                    ManagementProtocol.ROUTEROS_API_PLAIN)
        }.forEach { profile ->
            CompactButton(
                text = tr("قياس · ", "Sample · ") + profile.label + " · " + profile.protocol.labelEn,
                icon = Icons.Filled.NetworkCheck, enabled = state.rolePermissions.canRunNetworkProbes,
                onClick = { viewModel.nocCollectMikroTikBundle(profile.host, profile.port, profile.protocol,
                    profile.username, "", profileId = profile.id) },
                modifier = Modifier.fillMaxWidth().testTag("router_sample_saved")
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(ManagementProtocol.ROUTEROS_REST, ManagementProtocol.ROUTEROS_API_TLS, ManagementProtocol.ROUTEROS_API_PLAIN).forEach { p ->
                FilterChip(selected = protocol == p, onClick = { protocol = p }, label = { Text(p.labelEn, maxLines = 1, softWrap = false) })
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value = host, onValueChange = { host = it }, label = { Text(tr("IP داخلي / WG", "Router IP")) }, singleLine = true, modifier = Modifier.weight(2f))
            NumberTextField(value = portText, onValueChange = { portText = it }, label = tr("المنفذ", "Port"), allowDecimal = false, modifier = Modifier.weight(1f))
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value = username, onValueChange = { username = it }, label = { Text(tr("مستخدم RO", "RO User")) }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text(tr("كلمة المرور", "Secret")) }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.weight(1f))
        }
        Spacer(modifier = Modifier.height(8.dp))
        CompactButton(
            text = tr("قراءة الموارد والواجهات وجلسات PPPoE", "Collect Resources, Interfaces & PPPoE"),
            icon = Icons.Filled.NetworkCheck,
            enabled = state.rolePermissions.canRunNetworkProbes && host.isNotBlank() && username.isNotBlank() && portText.toIntOrNull() in 1..65535,
            onClick = { viewModel.nocCollectMikroTikBundle(host, portText.toIntOrNull() ?: 443, protocol, username, password) },
            modifier = Modifier.fillMaxWidth().testTag("noc_probe_mikrotik_btn")
        )
        if (!state.noc.routerOsProbeLog.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Box(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)).padding(8.dp)) {
                Text(state.noc.routerOsProbeLog.orEmpty(), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SnmpLiveProbeCard(state: MainErpUiState, viewModel: MainErpViewModel) {
    var host by remember { mutableStateOf("10.250.0.1") }
    var port by remember { mutableStateOf("161") }
    var version by remember { mutableStateOf(SnmpVersion.V3_AUTH_PRIV) }
    var communityOrUser by remember { mutableStateOf("noc_readonly") }
    var authSecret by remember { mutableStateOf("") }
    var useAes by remember { mutableStateOf(true) }
    var vendor by remember { mutableStateOf(DeviceVendor.MIKROTIK) }

    ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = EmeraldSecondary) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Filled.Sensors, contentDescription = null, tint = EmeraldSecondary, modifier = Modifier.size(20.dp))
            Text(tr("فحص SNMPv2c / SNMPv3 واكتشاف القدرات", "Live SNMPv2c / v3 Metric Probe"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(SnmpVersion.V3_AUTH_PRIV, SnmpVersion.V2C).forEach { v ->
                FilterChip(selected = version == v, onClick = { version = v }, label = { Text(v.name, maxLines = 1, softWrap = false) })
            }
            listOf(DeviceVendor.MIKROTIK, DeviceVendor.UBIQUITI, DeviceVendor.HUAWEI).forEach { v ->
                FilterChip(selected = vendor == v, onClick = { vendor = v }, label = { Text(v.labelAr, maxLines = 1, softWrap = false) })
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value = host, onValueChange = { host = it }, label = { Text("IP (LAN/WG)") }, singleLine = true, modifier = Modifier.weight(2f))
            NumberTextField(value = port, onValueChange = { port = it }, label = "UDP", allowDecimal = false, modifier = Modifier.weight(1f))
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = communityOrUser,
                onValueChange = { communityOrUser = it },
                label = { Text(if (version == SnmpVersion.V2C) "Community (RO)" else "USM Username") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            if (version == SnmpVersion.V3_AUTH_PRIV) {
                OutlinedTextField(
                    value = authSecret,
                    onValueChange = { authSecret = it },
                    label = { Text(tr("كلمة المصادقة", "Auth/Priv Pass")) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.weight(1f)
                )
            }
        }
        if (version == SnmpVersion.V3_AUTH_PRIV) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("SHA-256 + AES-128 CFB (RFC 3414)", style = MaterialTheme.typography.labelSmall)
                Switch(checked = useAes, onCheckedChange = { useAes = it })
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        CompactButton(
            text = tr("قراءة مستشعرات SNMP الموثقة", "Query Supported Vendor OIDs"),
            icon = Icons.Filled.Sensors,
            containerColor = EmeraldSecondary,
            enabled = state.rolePermissions.canRunNetworkProbes,
            onClick = { viewModel.nocProbeSnmpTarget(host, port.toIntOrNull() ?: 161, version, communityOrUser, authSecret, useAes, vendor.name) },
            modifier = Modifier.fillMaxWidth().testTag("noc_probe_snmp_btn")
        )
    }
}
