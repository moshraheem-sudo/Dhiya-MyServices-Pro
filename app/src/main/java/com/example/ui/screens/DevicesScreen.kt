package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NetworkPing
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.utils.NetworkProbeHelper
import com.example.core.utils.tr
import com.example.data.model.DeviceCategory
import com.example.data.model.DeviceVendor
import com.example.data.model.MessageChannel
import com.example.data.model.NetworkDevice
import com.example.data.model.NotificationCategory
import com.example.ui.components.CompactButton
import com.example.ui.components.CompactOutlinedButton
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.ErpCard
import com.example.ui.components.NumberTextField
import com.example.ui.components.SearchInputField
import com.example.ui.components.StatusPill
import com.example.ui.components.VpnOutOfNetworkBanner
import com.example.ui.components.rememberVoiceSearchLauncher
import androidx.compose.material.icons.filled.Refresh
import com.example.noc.contracts.TransportMode
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CoralDanger
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSecondary
import com.example.ui.theme.VioletTertiary
import com.example.viewmodel.MainErpUiState
import com.example.viewmodel.MainErpViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DevicesScreen(
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    onOpenNoc: () -> Unit = {},
    onOpenFiber: () -> Unit = {}
) {
    val context = LocalContext.current
    var searchQuery by remember { mutableStateOf("") }
    var filterTab by remember { mutableStateOf("ALL") } // ALL, ONLINE, OFFLINE, ALERTS, WIRELESS, FIBER
    var selectedVendor by remember { mutableStateOf<DeviceVendor?>(null) }
    var editingDevice by remember { mutableStateOf<NetworkDevice?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }
    var vpnDevice by remember { mutableStateOf<NetworkDevice?>(null) }
    var vpnBannerDismissed by remember { mutableStateOf(false) }
    var manualVpnBannerOverride by remember { mutableStateOf(false) }
    var moreMenuOpen by remember { mutableStateOf(false) }
    var showCpeDialog by remember { mutableStateOf(false) }
    var showThresholdsInfo by remember { mutableStateOf(false) }
    val reach = state.noc.reachability
    val showDynamicVpnBanner = manualVpnBannerOverride ||
        (reach.mode == TransportMode.OUTSIDE_NETWORK_UNROUTED && !vpnBannerDismissed)

    val launchVoice = rememberVoiceSearchLauncher { spoken -> searchQuery = spoken }

    val filtered = remember(state.networkDevices, searchQuery, filterTab, selectedVendor, state.prefs) {
        val q = searchQuery.trim().lowercase()
        state.networkDevices.filter { dev ->
            val hasAlert = !dev.online ||
                dev.signalDbm < state.prefs.signalAlertThresholdDbm ||
                dev.ccqPercent < state.prefs.ccqAlertThresholdPct ||
                dev.opticalRxDbm < state.prefs.opticalRxAlertDbm ||
                dev.temperatureC > state.prefs.tempAlertThresholdC ||
                !dev.alertMessage.isNullOrBlank()
            val tabMatch = when (filterTab) {
                "ONLINE" -> dev.online
                "OFFLINE" -> !dev.online
                "ALERTS" -> hasAlert
                "WIRELESS" -> dev.category == DeviceCategory.WIRELESS.name
                "FIBER" -> dev.category != DeviceCategory.WIRELESS.name
                else -> true
            }
            val vendorMatch = selectedVendor == null || dev.vendor == selectedVendor!!.name
            val searchMatch = q.isEmpty() ||
                dev.name.lowercase().contains(q) ||
                dev.ipAddress.lowercase().contains(q) ||
                dev.macAddress.lowercase().contains(q) ||
                dev.vendor.lowercase().contains(q)
            tabMatch && vendorMatch && searchMatch
        }
    }

    val tabs = listOf(
        "ALL" to tr("الكل", "All"),
        "ONLINE" to tr("متصل", "Online"),
        "OFFLINE" to tr("منقطع", "Offline"),
        "ALERTS" to tr("تنبيهات", "Alerts"),
        "WIRELESS" to tr("لاسلكي", "Wireless"),
        "FIBER" to tr("فايبر ONU/OLT", "Fiber")
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("devices_screen"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = tr("الشبكة والأجهزة (${filtered.size})", "Network & Devices (${filtered.size})"),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        IconButton(onClick = { filterTab = if (filterTab == "ALERTS") "ALL" else "ALERTS" }, modifier = Modifier.size(34.dp)) {
                            Icon(
                                Icons.Filled.NotificationsActive,
                                contentDescription = tr("فلترة التنبيهات", "Filter Alerts"),
                                tint = if (filterTab == "ALERTS") AmberWarning else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(onClick = {
                            if (reach.mode == TransportMode.OUTSIDE_NETWORK_UNROUTED) {
                                vpnBannerDismissed = !vpnBannerDismissed
                            } else {
                                manualVpnBannerOverride = !manualVpnBannerOverride
                            }
                            viewModel.nocRefreshLanReachability()
                        }, modifier = Modifier.size(34.dp)) {
                            Icon(
                                Icons.Filled.Shield,
                                contentDescription = tr("تنبيه VPN", "Toggle VPN Banner"),
                                tint = when {
                                    showDynamicVpnBanner -> AmberWarning
                                    reach.mode == TransportMode.DIRECT_LAN || reach.mode == TransportMode.VPN_TUNNEL -> EmeraldSecondary
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Box {
                            IconButton(onClick = { moreMenuOpen = true }, modifier = Modifier.size(34.dp).testTag("devices_more_menu_btn")) {
                                Icon(Icons.Filled.MoreVert, contentDescription = tr("خيارات إضافية", "More Options"), modifier = Modifier.size(18.dp))
                            }
                            DropdownMenu(expanded = moreMenuOpen, onDismissRequest = { moreMenuOpen = false }) {
                                DropdownMenuItem(
                                    text = { Text(tr("فحص جميع الأجهزة", "Probe All Devices")) },
                                    onClick = {
                                        moreMenuOpen = false
                                        viewModel.probeAllDevices()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(tr("بيانات دخول CPE الافتراضية", "Default CPE Credentials")) },
                                    onClick = {
                                        moreMenuOpen = false
                                        showCpeDialog = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(tr("إعدادات عتبات التنبيه", "Alert Thresholds")) },
                                    onClick = {
                                        moreMenuOpen = false
                                        showThresholdsInfo = true
                                    }
                                )
                            }
                        }
                        CompactButton(
                            text = tr("جهاز", "Add"),
                            icon = Icons.Filled.Add,
                            onClick = { editingDevice = null; showAddDialog = true },
                            modifier = Modifier.testTag("add_device_button")
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        tr(
                            "متصل: ${state.kpis.onlineDevicesCount} · منقطع: ${state.kpis.offlineDevicesCount} · تنبيهات: ${state.kpis.alertDevicesCount}",
                            "Online: ${state.kpis.onlineDevicesCount} · Offline: ${state.kpis.offlineDevicesCount} · Alerts: ${state.kpis.alertDevicesCount}"
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    val pathColor = when (reach.mode) {
                        TransportMode.DIRECT_LAN -> EmeraldSecondary
                        TransportMode.VPN_TUNNEL -> CyanPrimary
                        TransportMode.OUTSIDE_NETWORK_UNROUTED -> AmberWarning
                        TransportMode.WEB_RELAY -> VioletTertiary
                        TransportMode.UNKNOWN -> CoralDanger
                    }
                    StatusPill(text = reach.mode.name, color = pathColor)
                }
            }
        }

        if (showDynamicVpnBanner) {
            item {
                VpnOutOfNetworkBanner(onDismiss = {
                    vpnBannerDismissed = true
                    manualVpnBannerOverride = false
                })
            }
        }

        item {
            val openOutages = state.noc.outages.count { it.status != com.example.noc.model.OutageStatus.RESOLVED }
            ErpCard(
                modifier = Modifier.fillMaxWidth().testTag("devices_open_noc_card"),
                accentColor = CyanPrimary,
                onClick = onOpenNoc
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            tr("مركز عمليات الشبكة NOC والأبراج", "Network Operations Center (NOC)"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            tr(
                                "${state.noc.sites.size} أبراج · ${state.noc.sessions.size} جلسة PPPoE · أعطال مفتوحة: $openOutages",
                                "${state.noc.sites.size} towers · ${state.noc.sessions.size} PPPoE · Outages: $openOutages"
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.End) {
                        CompactButton(
                            text = tr("فتح NOC", "Open NOC"),
                            icon = Icons.Filled.CellTower,
                            onClick = onOpenNoc,
                            modifier = Modifier.testTag("devices_open_noc_btn")
                        )
                        CompactOutlinedButton(
                            text = tr("الألياف OLT", "Fiber OLT"),
                            icon = Icons.Filled.Lan,
                            onClick = onOpenFiber,
                            modifier = Modifier.testTag("devices_open_fiber_btn")
                        )
                    }
                }
            }
        }

        item {
            SearchInputField(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                placeholder = tr("بحث باسم الجهاز، IP، أو MAC...", "Search device, IP, or MAC..."),
                testTag = "devices_search_input",
                onVoiceClick = launchVoice
            )
        }

        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(tabs) { (key, label) ->
                    FilterChip(selected = filterTab == key, onClick = { filterTab = key }, label = { Text(label, maxLines = 1, softWrap = false) })
                }
            }
        }

        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item {
                    FilterChip(selected = selectedVendor == null, onClick = { selectedVendor = null }, label = { Text(tr("كل الشركات المصنعة", "All Vendors"), maxLines = 1, softWrap = false) })
                }
                items(DeviceVendor.entries) { vendor ->
                    FilterChip(selected = selectedVendor == vendor, onClick = { selectedVendor = vendor }, label = { Text(vendor.labelAr, maxLines = 1, softWrap = false) })
                }
            }
        }

        if (filtered.isEmpty()) {
            item {
                EmptyStatePanel(
                    icon = Icons.Filled.Router,
                    title = tr("لا توجد أجهزة شبكة", "No Network Devices"),
                    description = tr("أضف راوترات MikroTik أو Ubiquiti أو أجهزة ONU/OLT للمراقبة وفحص الوصول المحلي.", "Add MikroTik, Ubiquiti, or Fiber ONU/OLT devices."),
                    actionText = tr("إضافة جهاز", "Add Device"),
                    onAction = { editingDevice = null; showAddDialog = true }
                )
            }
        } else {
            items(filtered, key = { it.id }) { dev ->
                val isProbing = state.probingDeviceId == dev.id
                val probeNote = state.probeResults[dev.id]
                val linkedNocNode = state.noc.nodes.firstOrNull {
                    it.linkedNetworkDeviceId == dev.id || it.ipAddress == dev.ipAddress
                }
                val isAlert = !dev.online || dev.signalDbm < state.prefs.signalAlertThresholdDbm || dev.ccqPercent < state.prefs.ccqAlertThresholdPct
                val accent = if (!dev.online) CoralDanger else if (isAlert) AmberWarning else EmeraldSecondary

                ErpCard(modifier = Modifier.fillMaxWidth(), accentColor = accent) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(dev.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${dev.vendor} · ${dev.ipAddress} · ${dev.macAddress}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            StatusPill(text = if (dev.online) tr("متصل", "Online") else tr("منقطع", "Offline"), color = accent)
                            if (linkedNocNode != null) {
                                DataFreshnessBadge(linkedNocNode.freshness)
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (dev.category == DeviceCategory.WIRELESS.name) {
                            Text("Signal: ${dev.signalDbm} dBm", style = MaterialTheme.typography.labelSmall, color = if (dev.signalDbm < state.prefs.signalAlertThresholdDbm) CoralDanger else EmeraldSecondary, maxLines = 1, softWrap = false)
                            Text("CCQ: ${dev.ccqPercent}%", style = MaterialTheme.typography.labelSmall, color = if (dev.ccqPercent < state.prefs.ccqAlertThresholdPct) AmberWarning else CyanPrimary, maxLines = 1, softWrap = false)
                            Text("LAN: ${dev.lanSpeedMbps} Mbps", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                        } else {
                            Text("Optical RX: ${dev.opticalRxDbm} dBm", style = MaterialTheme.typography.labelSmall, color = if (dev.opticalRxDbm < state.prefs.opticalRxAlertDbm) CoralDanger else EmeraldSecondary, maxLines = 1, softWrap = false)
                            Text("Temp: ${dev.temperatureC}°C", style = MaterialTheme.typography.labelSmall, color = if (dev.temperatureC > state.prefs.tempAlertThresholdC) CoralDanger else CyanPrimary, maxLines = 1, softWrap = false)
                            Text(dev.ponPort ?: "PON", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                        }
                    }
                    if (!dev.alertMessage.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(dev.alertMessage, style = MaterialTheme.typography.bodySmall, color = AmberWarning)
                    }
                    if (!probeNote.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(probeNote, style = MaterialTheme.typography.bodySmall, color = CyanPrimary)
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CompactOutlinedButton(
                            text = if (isProbing) tr("فحص...", "Ping...") else tr("فحص", "Probe"),
                            icon = if (isProbing) null else Icons.Filled.NetworkPing,
                            enabled = !isProbing,
                            onClick = { viewModel.probeNetworkDevice(dev) },
                            modifier = Modifier.weight(1f)
                        )
                        if (!dev.subscriberId.isNullOrBlank()) {
                            CompactOutlinedButton(
                                text = tr("تنبيه", "Alert"),
                                icon = Icons.Filled.Send,
                                onClick = {
                                    val sub = state.subscribers.firstOrNull { it.id == dev.subscriberId }
                                    val alertText = "تنبيه فني لجهاز ${dev.name}: إشارة ${dev.signalDbm} dBm / حالة ${if (dev.online) "متصل" else "منقطع"}."
                                    if (sub != null) {
                                        NetworkProbeHelper.openWhatsApp(context, sub.phone, alertText)
                                        viewModel.logMessage(dev.companyId, MessageChannel.WHATSAPP, sub.fullName, sub.phone, "تنبيه جهاز", alertText, "تنبيه جهاز ${dev.name}", NotificationCategory.DEVICE_ALERT)
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        IconButton(onClick = { vpnDevice = dev }, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Filled.VpnLock, contentDescription = tr("إعدادات الوصول و VPN", "Access & VPN"), tint = CyanPrimary, modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = { editingDevice = dev; showAddDialog = true }, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Filled.Edit, contentDescription = tr("تعديل الجهاز", "Edit Device"), modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = { viewModel.deleteNetworkDevice(dev.id) }, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Filled.Delete, contentDescription = tr("حذف الجهاز", "Delete Device"), tint = CoralDanger, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        AddEditNetworkDeviceDialog(editingDevice, state, viewModel) { showAddDialog = false }
    }

    if (showCpeDialog) {
        var tpLink by remember(state.prefs.cpeTpLinkCreds) { mutableStateOf(state.prefs.cpeTpLinkCreds) }
        var ubiquiti by remember(state.prefs.cpeUbiquitiCreds) { mutableStateOf(state.prefs.cpeUbiquitiCreds) }
        var onu by remember(state.prefs.cpeOnuCreds) { mutableStateOf(state.prefs.cpeOnuCreds) }
        AlertDialog(
            onDismissRequest = { showCpeDialog = false },
            title = { Text(tr("بيانات دخول أجهزة CPE الافتراضية", "Default CPE Credentials"), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = tpLink, onValueChange = { tpLink = it }, label = { Text("TP-Link / Router") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = ubiquiti, onValueChange = { ubiquiti = it }, label = { Text("Ubiquiti / Mimosa") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = onu, onValueChange = { onu = it }, label = { Text("Fiber ONU / OLT") }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.updateCpeCredentials(tpLink, ubiquiti, onu)
                    showCpeDialog = false
                }) { Text(tr("حفظ", "Save")) }
            },
            dismissButton = { TextButton(onClick = { showCpeDialog = false }) { Text(tr("إلغاء", "Cancel")) } }
        )
    }

    if (showThresholdsInfo) {
        var sigDbm by remember(state.prefs) { mutableStateOf(state.prefs.signalAlertThresholdDbm.toString()) }
        var ccqPct by remember(state.prefs) { mutableStateOf(state.prefs.ccqAlertThresholdPct.toString()) }
        var optDbm by remember(state.prefs) { mutableStateOf(state.prefs.opticalRxAlertDbm.toString()) }
        var tempC by remember(state.prefs) { mutableStateOf(state.prefs.tempAlertThresholdC.toString()) }
        AlertDialog(
            onDismissRequest = { showThresholdsInfo = false },
            title = { Text(tr("إعدادات عتبات التنبيه", "Alert Thresholds"), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberTextField(value = sigDbm, onValueChange = { sigDbm = it }, label = "Signal Threshold (dBm)", allowDecimal = false)
                    NumberTextField(value = ccqPct, onValueChange = { ccqPct = it }, label = "CCQ Threshold (%)", allowDecimal = false)
                    NumberTextField(value = optDbm, onValueChange = { optDbm = it }, label = "Optical RX Threshold (dBm)")
                    NumberTextField(value = tempC, onValueChange = { tempC = it }, label = "Temperature Threshold (°C)")
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.updateThresholds(
                        sigDbm.toIntOrNull() ?: -75,
                        ccqPct.toIntOrNull() ?: 75,
                        optDbm.toDoubleOrNull() ?: -26.0,
                        tempC.toDoubleOrNull() ?: 65.0
                    )
                    showThresholdsInfo = false
                }) { Text(tr("حفظ العتبات", "Save")) }
            },
            dismissButton = { TextButton(onClick = { showThresholdsInfo = false }) { Text(tr("إغلاق", "Close")) } }
        )
    }

    vpnDevice?.let { dev ->
        var noteText by remember(dev) { mutableStateOf(dev.alertMessage.orEmpty()) }
        AlertDialog(
            onDismissRequest = { vpnDevice = null },
            title = { Text(tr("إعدادات الوصول و VPN: ${dev.name}", "Access & VPN Settings"), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        tr(
                            "• المنافذ المفحوصة: WinBox 8291، HTTP 80، HTTPS 443، SSH 22\n• إذا كان العنوان داخلي (${dev.ipAddress}) تأكد من ربط VPN WireGuard/L2TP أو الاتصال بنفس الشبكة.",
                            "Checked ports: 8291, 80, 443, 22. Connect via VPN or same LAN for private IP (${dev.ipAddress})."
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = noteText,
                        onValueChange = { noteText = it },
                        label = { Text(tr("ملاحظة الوصول / تنبيه مخصص", "Access / VPN Note")) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.saveNetworkDevice(dev.copy(alertMessage = noteText.ifBlank { null }))
                    vpnDevice = null
                }) { Text(tr("حفظ", "Save")) }
            },
            dismissButton = { TextButton(onClick = { vpnDevice = null }) { Text(tr("إغلاق", "Close")) } }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun AddEditNetworkDeviceDialog(
    initial: NetworkDevice?,
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var ip by remember { mutableStateOf(initial?.ipAddress ?: "192.168.88.1") }
    var mac by remember { mutableStateOf(initial?.macAddress.orEmpty()) }
    var sector by remember { mutableStateOf(initial?.sector.orEmpty()) }
    var vendor by remember { mutableStateOf(enumValues<DeviceVendor>().firstOrNull { it.name == initial?.vendor } ?: DeviceVendor.MIKROTIK) }
    var category by remember { mutableStateOf(enumValues<DeviceCategory>().firstOrNull { it.name == initial?.category } ?: DeviceCategory.WIRELESS) }
    var signal by remember { mutableStateOf((initial?.signalDbm ?: -60L).toString()) }
    var ccq by remember { mutableStateOf((initial?.ccqPercent ?: 95L).toString()) }
    var opticalRx by remember { mutableStateOf((initial?.opticalRxDbm ?: -19.0).toString()) }
    var vendorMenu by remember { mutableStateOf(false) }
    var model by remember { mutableStateOf(initial?.model.orEmpty()) }
    var region by remember { mutableStateOf(initial?.region.orEmpty()) }
    var protocol by remember { mutableStateOf(initial?.managementProtocol) }
    val deviceValidation = com.example.noc.config.DeviceConfigValidation.validateNodeInput(name, ip, vendor.name)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) tr("إضافة جهاز شبكة", "Add Network Device") else tr("تعديل الجهاز", "Edit Device"), fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(tr("اسم الجهاز", "Device Name")) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = ip, onValueChange = { ip = it }, label = { Text("IP Address") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = mac, onValueChange = { mac = it }, label = { Text("MAC Address") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = sector, onValueChange = { sector = it }, label = { Text(tr("السكتر / المنفذ", "Sector / PON")) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = model, onValueChange = { model = it }, label = { Text(tr("الموديل (اختياري)", "Model (optional)")) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = region, onValueChange = { region = it }, label = { Text(tr("المنطقة (اختياري)", "Region (optional)")) }, modifier = Modifier.fillMaxWidth())
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(selected = protocol == null, onClick = { protocol = null }, label = { Text(tr("ICMP فقط", "ICMP only"), maxLines = 1, softWrap = false) })
                    com.example.noc.model.ManagementProtocol.entries.forEach { p ->
                        if (p == com.example.noc.model.ManagementProtocol.ICMP_TCP || p == com.example.noc.model.ManagementProtocol.AGENT_RELAY) return@forEach
                        FilterChip(selected = protocol == p.name, onClick = { protocol = p.name }, label = { Text(p.labelEn, maxLines = 1, softWrap = false) })
                    }
                }
                deviceValidation.errors.firstOrNull()?.let { e ->
                    Text(e.messageAr, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                }

                ExposedDropdownMenuBox(expanded = vendorMenu, onExpandedChange = { vendorMenu = !vendorMenu }) {
                    OutlinedTextField(
                        value = vendor.labelAr,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text(tr("الشركة المصنعة", "Vendor")) },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = vendorMenu) },
                        modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth()
                    )
                    ExposedDropdownMenu(expanded = vendorMenu, onDismissRequest = { vendorMenu = false }) {
                        DeviceVendor.entries.forEach { v ->
                            DropdownMenuItem(text = { Text(v.labelAr) }, onClick = { vendor = v; vendorMenu = false })
                        }
                    }
                }

                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    DeviceCategory.entries.forEach { cat ->
                        FilterChip(selected = category == cat, onClick = { category = cat }, label = { Text(cat.labelAr, maxLines = 1, softWrap = false) })
                    }
                }
                if (category == DeviceCategory.WIRELESS) {
                    NumberTextField(value = signal, onValueChange = { signal = it }, label = "Signal (dBm)", allowDecimal = false)
                    NumberTextField(value = ccq, onValueChange = { ccq = it }, label = "CCQ (%)", allowDecimal = false)
                } else {
                    NumberTextField(value = opticalRx, onValueChange = { opticalRx = it }, label = "Optical RX (dBm)")
                }
            }
        },
        confirmButton = {
            Button(
                enabled = deviceValidation.isValid,
                onClick = {
                    val companyId = initial?.companyId?.ifBlank { null } ?: state.activeCompany?.id ?: state.companies.firstOrNull()?.id.orEmpty()
                    viewModel.saveNetworkDevice(
                        (initial ?: NetworkDevice()).copy(
                            companyId = companyId,
                            name = name.trim(),
                            vendor = vendor.name,
                            model = model.trim(),
                            region = region.trim().ifBlank { null },
                            managementProtocol = protocol,
                            category = category.name,
                            ipAddress = ip.trim(),
                            macAddress = mac.trim(),
                            sector = sector.ifBlank { null },
                            online = initial?.online ?: true,
                            signalDbm = signal.toLongOrNull() ?: -60L,
                            ccqPercent = ccq.toLongOrNull() ?: 95L,
                            opticalRxDbm = opticalRx.toDoubleOrNull() ?: -19.0
                        )
                    )
                    onDismiss()
                }
            ) { Text(tr("حفظ", "Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("إلغاء", "Cancel")) } }
    )
}
