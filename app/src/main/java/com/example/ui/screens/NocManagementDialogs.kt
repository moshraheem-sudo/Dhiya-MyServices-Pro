package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.core.utils.tr
import com.example.data.model.DeviceVendor
import com.example.data.model.NetworkDevice
import com.example.data.model.Subscriber
import com.example.noc.model.DataFreshness
import com.example.noc.model.DeviceCredentialProfile
import com.example.noc.model.DirectionalLinkType
import com.example.noc.model.DistributionBox
import com.example.noc.model.ManagementProtocol
import com.example.noc.model.NocDirectionalLink
import com.example.noc.model.NocNode
import com.example.noc.model.NocNodeRole
import com.example.noc.model.NocPop
import com.example.noc.model.NocRegion
import com.example.noc.model.NocSector
import com.example.noc.model.NocSite
import com.example.noc.model.NocSubscriberBinding
import com.example.noc.model.OnuDevice
import com.example.noc.model.PonPort
import com.example.noc.model.SectorTechnology
import com.example.noc.model.TelemetrySource
import com.example.noc.model.TunnelStatus
import com.example.ui.components.NumberTextField
import java.util.UUID

@Composable
fun AddEditRegionDialog(
    companyId: String,
    initial: NocRegion?,
    onDismiss: () -> Unit,
    onSave: (NocRegion) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var code by remember { mutableStateOf(initial?.code ?: "REG-01") }
    var notes by remember { mutableStateOf(initial?.notes.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) tr("إضافة منطقة جديدة", "Add Region") else tr("تعديل المنطقة", "Edit Region"), fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(tr("اسم المنطقة", "Region Name")) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = code, onValueChange = { code = it }, label = { Text(tr("رمز المنطقة", "Region Code")) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text(tr("ملاحظات", "Notes")) }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(enabled = name.isNotBlank(), onClick = {
                onSave(
                    NocRegion(
                        id = initial?.id ?: "reg_${UUID.randomUUID().toString().take(8)}",
                        companyId = initial?.companyId ?: companyId,
                        name = name.trim(),
                        code = code.trim().uppercase(),
                        notes = notes.trim()
                    )
                )
            }) { Text(tr("حفظ", "Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("إلغاء", "Cancel")) } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddEditPopDialog(
    companyId: String,
    regions: List<NocRegion>,
    initial: NocPop?,
    onDismiss: () -> Unit,
    onSave: (NocPop) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var code by remember { mutableStateOf(initial?.code ?: "POP-01") }
    var address by remember { mutableStateOf(initial?.address.orEmpty()) }
    var selectedRegionId by remember { mutableStateOf(initial?.regionId ?: regions.firstOrNull()?.id) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) tr("إضافة نقطة توزيع POP", "Add POP") else tr("تعديل POP", "Edit POP"), fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(tr("اسم POP", "POP Name")) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = code, onValueChange = { code = it }, label = { Text(tr("الرمز", "Code")) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = address, onValueChange = { address = it }, label = { Text(tr("العنوان", "Address")) }, modifier = Modifier.fillMaxWidth())
                if (regions.isNotEmpty()) {
                    Text(tr("المنطقة التابعة:", "Region:"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        regions.forEach { reg ->
                            FilterChip(
                                selected = selectedRegionId == reg.id,
                                onClick = { selectedRegionId = reg.id },
                                label = { Text(reg.name, maxLines = 1, softWrap = false) }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(enabled = name.isNotBlank(), onClick = {
                onSave(
                    NocPop(
                        id = initial?.id ?: "pop_${UUID.randomUUID().toString().take(8)}",
                        companyId = initial?.companyId ?: companyId,
                        regionId = selectedRegionId,
                        name = name.trim(),
                        code = code.trim().uppercase(),
                        address = address.trim()
                    )
                )
            }) { Text(tr("حفظ", "Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("إلغاء", "Cancel")) } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddEditSiteDialog(
    companyId: String,
    regions: List<NocRegion>,
    pops: List<NocPop>,
    initial: NocSite?,
    onDismiss: () -> Unit,
    onSave: (NocSite) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var code by remember { mutableStateOf(initial?.code ?: "TWR-01") }
    var area by remember { mutableStateOf(initial?.area.orEmpty()) }
    var regionId by remember { mutableStateOf(initial?.regionId ?: regions.firstOrNull()?.id) }
    var popId by remember { mutableStateOf(initial?.popId ?: pops.firstOrNull()?.id) }
    var upsSupported by remember { mutableStateOf(initial?.upsSupported ?: true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) tr("إضافة برج / موقع جديد", "Add Tower / Site") else tr("تعديل البرج", "Edit Tower"), fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(tr("اسم البرج أو الموقع", "Site Name")) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = code, onValueChange = { code = it }, label = { Text(tr("الرمز التعريفي", "Site Code")) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = area, onValueChange = { area = it }, label = { Text(tr("المنطقة / الحي", "Area")) }, modifier = Modifier.fillMaxWidth())
                if (regions.isNotEmpty()) {
                    Text(tr("المنطقة الجغرافية:", "Region:"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = regionId == null, onClick = { regionId = null }, label = { Text(tr("بدون", "None")) })
                        regions.forEach { r ->
                            FilterChip(selected = regionId == r.id, onClick = { regionId = r.id }, label = { Text(r.name, maxLines = 1, softWrap = false) })
                        }
                    }
                }
                if (pops.isNotEmpty()) {
                    Text(tr("نقطة POP:", "POP:"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = popId == null, onClick = { popId = null }, label = { Text(tr("بدون", "None")) })
                        pops.forEach { p ->
                            FilterChip(selected = popId == p.id, onClick = { popId = p.id }, label = { Text(p.name, maxLines = 1, softWrap = false) })
                        }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("يدعم بطارية UPS", "Supports UPS Battery"), style = MaterialTheme.typography.bodySmall)
                    Switch(checked = upsSupported, onCheckedChange = { upsSupported = it })
                }
            }
        },
        confirmButton = {
            Button(enabled = name.isNotBlank(), onClick = {
                onSave(
                    (initial ?: NocSite(
                        id = "site_${UUID.randomUUID().toString().take(8)}",
                        companyId = companyId,
                        name = name.trim(),
                        code = code.trim().uppercase(),
                        area = area.trim(),
                        agentStatus = TunnelStatus.UNCONFIGURED,
                        telemetrySource = TelemetrySource.LAN_ICMP_TCP,
                        freshness = DataFreshness.UNKNOWN
                    )).copy(
                        companyId = initial?.companyId ?: companyId,
                        name = name.trim(),
                        code = code.trim().uppercase(),
                        area = area.trim(),
                        upsSupported = upsSupported,
                        regionId = regionId,
                        popId = popId
                    )
                )
            }) { Text(tr("حفظ", "Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("إلغاء", "Cancel")) } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddEditSectorDialog(
    companyId: String,
    sites: List<NocSite>,
    nodes: List<NocNode>,
    initial: NocSector?,
    onDismiss: () -> Unit,
    onSave: (NocSector) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var siteId by remember { mutableStateOf(initial?.siteId ?: sites.firstOrNull()?.id.orEmpty()) }
    var uplinkNodeId by remember { mutableStateOf(initial?.uplinkNodeId) }
    var tech by remember { mutableStateOf(initial?.technology ?: SectorTechnology.WIRELESS_SECTOR) }
    var azimuth by remember { mutableStateOf((initial?.azimuthDeg ?: 90).toString()) }
    var freq by remember { mutableStateOf((initial?.frequencyMhz ?: 5540).toString()) }
    var capacity by remember { mutableStateOf((initial?.capacitySubscribers ?: 60).toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) tr("إضافة سكتور / منفذ PON", "Add Sector / PON") else tr("تعديل السكتور", "Edit Sector"), fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.heightIn(max = 430.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(tr("اسم السكتور / المنفذ", "Sector / Port Name")) }, modifier = Modifier.fillMaxWidth())
                if (sites.isNotEmpty()) {
                    Text(tr("البرج:", "Site:"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        sites.forEach { s ->
                            FilterChip(selected = siteId == s.id, onClick = { siteId = s.id }, label = { Text(s.code, maxLines = 1, softWrap = false) })
                        }
                    }
                }
                Text(tr("التقنية:", "Technology:"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SectorTechnology.entries.forEach { t ->
                        FilterChip(selected = tech == t, onClick = { tech = t }, label = { Text(t.labelAr, maxLines = 1, softWrap = false) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberTextField(value = azimuth, onValueChange = { azimuth = it }, label = tr("الاتجاه °", "Azimuth"), allowDecimal = false, modifier = Modifier.weight(1f))
                    NumberTextField(value = freq, onValueChange = { freq = it }, label = tr("التردد MHz", "Freq MHz"), allowDecimal = false, modifier = Modifier.weight(1f))
                }
                NumberTextField(value = capacity, onValueChange = { capacity = it }, label = tr("سعة المشتركين", "Subscriber Capacity"), allowDecimal = false)
                if (nodes.isNotEmpty()) {
                    Text(tr("عقدة الرفع (AP / OLT):", "Uplink Node:"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = uplinkNodeId == null, onClick = { uplinkNodeId = null }, label = { Text(tr("تلقائي", "Auto")) })
                        nodes.forEach { n ->
                            FilterChip(selected = uplinkNodeId == n.id, onClick = { uplinkNodeId = n.id }, label = { Text(n.name, maxLines = 1, softWrap = false) })
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(enabled = name.isNotBlank() && siteId.isNotBlank(), onClick = {
                onSave(
                    NocSector(
                        id = initial?.id ?: "sec_${UUID.randomUUID().toString().take(8)}",
                        companyId = initial?.companyId ?: companyId,
                        siteId = siteId,
                        name = name.trim(),
                        technology = tech,
                        azimuthDeg = azimuth.toIntOrNull() ?: 0,
                        frequencyMhz = freq.toIntOrNull() ?: 5500,
                        uplinkNodeId = uplinkNodeId,
                        capacitySubscribers = capacity.toIntOrNull() ?: 60,
                        telemetrySource = initial?.telemetrySource ?: TelemetrySource.LAN_ICMP_TCP,
                        freshness = initial?.freshness ?: DataFreshness.UNKNOWN
                    )
                )
            }) { Text(tr("حفظ", "Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("إلغاء", "Cancel")) } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddEditDirectionalLinkDialog(
    companyId: String,
    sites: List<NocSite>,
    nodes: List<NocNode>,
    initial: NocDirectionalLink?,
    onDismiss: () -> Unit,
    onSave: (NocDirectionalLink) -> Unit
) {
    var fromSiteId by remember { mutableStateOf(initial?.fromSiteId ?: sites.firstOrNull()?.id.orEmpty()) }
    var toSiteId by remember { mutableStateOf(initial?.toSiteId ?: sites.getOrNull(1)?.id ?: sites.firstOrNull()?.id.orEmpty()) }
    var fromNodeId by remember { mutableStateOf(initial?.fromNodeId) }
    var toNodeId by remember { mutableStateOf(initial?.toNodeId) }
    var label by remember { mutableStateOf(initial?.label ?: "PtP Backhaul") }
    var linkType by remember { mutableStateOf(initial?.linkType ?: DirectionalLinkType.WIRELESS_BACKHAUL) }
    var azimuth by remember { mutableStateOf((initial?.azimuthDeg ?: 90).toString()) }
    var distance by remember { mutableStateOf((initial?.distanceMeters ?: 1200).toString()) }
    var capacity by remember { mutableStateOf((initial?.capacityMbps ?: 1000).toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) tr("إضافة رابط اتجاهي بين الأبراج", "Add Directional Tower Link") else tr("تعديل الرابط", "Edit Link"), fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = label, onValueChange = { label = it }, label = { Text(tr("وصف الرابط", "Link Label")) }, modifier = Modifier.fillMaxWidth())
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    DirectionalLinkType.entries.forEach { t ->
                        FilterChip(selected = linkType == t, onClick = { linkType = t }, label = { Text(t.labelAr, maxLines = 1, softWrap = false) })
                    }
                }
                Text(tr("من برج:", "From Tower:"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    sites.forEach { s -> FilterChip(selected = fromSiteId == s.id, onClick = { fromSiteId = s.id }, label = { Text(s.code, maxLines = 1, softWrap = false) }) }
                }
                Text(tr("إلى برج:", "To Tower:"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    sites.forEach { s -> FilterChip(selected = toSiteId == s.id, onClick = { toSiteId = s.id }, label = { Text(s.code, maxLines = 1, softWrap = false) }) }
                }
                if (nodes.isNotEmpty()) {
                    Text(tr("العقد المربوطة (اختياري):", "Linked Nodes:"), style = MaterialTheme.typography.labelSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        nodes.take(6).forEach { n ->
                            FilterChip(selected = fromNodeId == n.id, onClick = { fromNodeId = if (fromNodeId == n.id) null else n.id }, label = { Text("← ${n.name}", maxLines = 1, softWrap = false) })
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        nodes.take(6).forEach { n ->
                            FilterChip(selected = toNodeId == n.id, onClick = { toNodeId = if (toNodeId == n.id) null else n.id }, label = { Text("→ ${n.name}", maxLines = 1, softWrap = false) })
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NumberTextField(value = azimuth, onValueChange = { azimuth = it }, label = tr("اتجاه °", "Azimuth"), allowDecimal = false, modifier = Modifier.weight(1f))
                    NumberTextField(value = distance, onValueChange = { distance = it }, label = tr("المسافة م", "Dist (m)"), allowDecimal = false, modifier = Modifier.weight(1f))
                    NumberTextField(value = capacity, onValueChange = { capacity = it }, label = "Mbps", allowDecimal = false, modifier = Modifier.weight(1f))
                }
            }
        },
        confirmButton = {
            Button(enabled = fromSiteId.isNotBlank() && toSiteId.isNotBlank(), onClick = {
                onSave(
                    NocDirectionalLink(
                        id = initial?.id ?: "lnk_${UUID.randomUUID().toString().take(8)}",
                        companyId = initial?.companyId ?: companyId,
                        fromSiteId = fromSiteId,
                        toSiteId = toSiteId,
                        fromNodeId = fromNodeId,
                        toNodeId = toNodeId,
                        label = label.trim().ifBlank { "Backhaul Link" },
                        linkType = linkType,
                        azimuthDeg = azimuth.toIntOrNull() ?: 0,
                        distanceMeters = distance.toIntOrNull() ?: 0,
                        capacityMbps = capacity.toIntOrNull() ?: 1000,
                        freshness = initial?.freshness ?: DataFreshness.UNKNOWN
                    )
                )
            }) { Text(tr("حفظ", "Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("إلغاء", "Cancel")) } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddEditNocNodeDialog(
    companyId: String,
    sites: List<NocSite>,
    sectors: List<NocSector>,
    existingNodes: List<NocNode>,
    erpDevices: List<NetworkDevice>,
    initial: NocNode?,
    onDismiss: () -> Unit,
    onSave: (NocNode) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var ip by remember { mutableStateOf(initial?.ipAddress ?: "192.168.88.1") }
    var firmware by remember { mutableStateOf(initial?.firmwareVersion ?: "7.15") }
    var vendor by remember { mutableStateOf(initial?.vendor ?: DeviceVendor.MIKROTIK.name) }
    var role by remember { mutableStateOf(initial?.role ?: NocNodeRole.TOWER_ROUTER) }
    var protocol by remember { mutableStateOf(initial?.managementProtocol ?: ManagementProtocol.ROUTEROS_REST) }
    var siteId by remember { mutableStateOf(initial?.siteId ?: sites.firstOrNull()?.id.orEmpty()) }
    var sectorId by remember { mutableStateOf(initial?.sectorId) }
    var parentNodeId by remember { mutableStateOf(initial?.parentNodeId) }
    var linkedDevId by remember { mutableStateOf(initial?.linkedNetworkDeviceId) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) tr("إضافة عقدة / جهاز NOC", "Add NOC Node") else tr("تعديل العقدة والتبعية", "Edit Node & Dependency"), fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(tr("اسم العقدة", "Node Name")) }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = ip, onValueChange = { ip = it }, label = { Text("IP Address") }, modifier = Modifier.weight(1.4f))
                    OutlinedTextField(value = firmware, onValueChange = { firmware = it }, label = { Text("Firmware") }, modifier = Modifier.weight(1f))
                }
                Text(tr("الدور في الشبكة:", "Role:"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    NocNodeRole.entries.forEach { r ->
                        FilterChip(selected = role == r, onClick = { role = r }, label = { Text(r.labelAr, maxLines = 1, softWrap = false) })
                    }
                }
                Text(tr("البروتوكول (قراءة فقط):", "Protocol (Read-Only):"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ManagementProtocol.entries.forEach { p ->
                        FilterChip(selected = protocol == p, onClick = { protocol = p }, label = { Text(p.labelEn, maxLines = 1, softWrap = false) })
                    }
                }
                Text(tr("الشركة المصنعة:", "Vendor:"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    DeviceVendor.entries.take(7).forEach { v ->
                        FilterChip(selected = vendor == v.name, onClick = { vendor = v.name }, label = { Text(v.labelAr, maxLines = 1, softWrap = false) })
                    }
                }
                if (sites.isNotEmpty()) {
                    Text(tr("الموقع / البرج:", "Site:"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        sites.forEach { s ->
                            FilterChip(selected = siteId == s.id, onClick = { siteId = s.id }, label = { Text(s.code, maxLines = 1, softWrap = false) })
                        }
                    }
                }
                val siteSectors = sectors.filter { it.siteId == siteId }
                if (siteSectors.isNotEmpty()) {
                    Text(tr("السكتر / المنفذ:", "Sector:"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = sectorId == null, onClick = { sectorId = null }, label = { Text(tr("بدون", "None")) })
                        siteSectors.forEach { sec ->
                            FilterChip(selected = sectorId == sec.id, onClick = { sectorId = sec.id }, label = { Text(sec.name, maxLines = 1, softWrap = false) })
                        }
                    }
                }
                Text(tr("يتبع لعقدة الأب (Parent Dependency):", "Parent Upstream Node:"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = parentNodeId == null, onClick = { parentNodeId = null }, label = { Text(tr("عقدة رئيسية (Root)", "Root")) })
                    existingNodes.filter { it.id != initial?.id }.forEach { p ->
                        FilterChip(selected = parentNodeId == p.id, onClick = { parentNodeId = p.id }, label = { Text(p.name, maxLines = 1, softWrap = false) })
                    }
                }
                if (erpDevices.isNotEmpty()) {
                    Text(tr("ربط مع جهاز ERP:", "Link ERP Device:"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = linkedDevId == null, onClick = { linkedDevId = null }, label = { Text(tr("غير مربوط", "Unlinked")) })
                        erpDevices.take(8).forEach { d ->
                            FilterChip(selected = linkedDevId == d.id, onClick = { linkedDevId = d.id }, label = { Text(d.name, maxLines = 1, softWrap = false) })
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(enabled = name.isNotBlank() && siteId.isNotBlank(), onClick = {
                onSave(
                    (initial ?: NocNode(
                        id = "node_${UUID.randomUUID().toString().take(8)}",
                        companyId = companyId,
                        siteId = siteId,
                        name = name.trim(),
                        role = role,
                        vendor = vendor,
                        firmwareVersion = firmware.trim(),
                        ipAddress = ip.trim(),
                        managementProtocol = protocol,
                        telemetrySource = TelemetrySource.LAN_ICMP_TCP,
                        freshness = DataFreshness.UNKNOWN,
                        lastPollMillis = 0L
                    )).copy(
                        companyId = initial?.companyId ?: companyId,
                        siteId = siteId,
                        sectorId = sectorId,
                        parentNodeId = parentNodeId,
                        linkedNetworkDeviceId = linkedDevId,
                        name = name.trim(),
                        role = role,
                        vendor = vendor,
                        firmwareVersion = firmware.trim(),
                        ipAddress = ip.trim(),
                        managementProtocol = protocol
                    )
                )
            }) { Text(tr("حفظ", "Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("إلغاء", "Cancel")) } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SubscriberNocBindingDialog(
    companyId: String,
    subscriber: Subscriber,
    sites: List<NocSite>,
    sectors: List<NocSector>,
    nodes: List<NocNode>,
    existing: NocSubscriberBinding?,
    ponPorts: List<PonPort> = emptyList(),
    boxes: List<DistributionBox> = emptyList(),
    onus: List<OnuDevice> = emptyList(),
    onDismiss: () -> Unit,
    onSave: (NocSubscriberBinding) -> Unit
) {
    var siteId by remember { mutableStateOf(existing?.siteId ?: sites.firstOrNull()?.id) }
    var sectorId by remember { mutableStateOf(existing?.sectorId) }
    var nodeId by remember { mutableStateOf(existing?.nodeId) }
    var ontMac by remember { mutableStateOf(existing?.ontSerialOrMac ?: subscriber.macAddress.orEmpty()) }
    var ponPortId by remember { mutableStateOf(existing?.ponPortId) }
    var boxId by remember { mutableStateOf(existing?.distributionBoxId) }
    var boxPort by remember { mutableStateOf(existing?.boxPortNumber?.toString().orEmpty()) }
    var onuId by remember { mutableStateOf(existing?.onuId) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("ربط المشترك بالبرج والسكتر والفايبر", "Bind Subscriber to Tower / FTTH"), fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${subscriber.fullName} (@${subscriber.username})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(value = ontMac, onValueChange = { ontMac = it }, label = { Text("ONT Serial / CPE MAC") }, modifier = Modifier.fillMaxWidth())
                if (sites.isNotEmpty()) {
                    Text(tr("البرج:", "Tower / Site:"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = siteId == null, onClick = { siteId = null; sectorId = null }, label = { Text(tr("بدون برج", "None")) })
                        sites.forEach { s ->
                            FilterChip(selected = siteId == s.id, onClick = { siteId = s.id; sectorId = null }, label = { Text(s.name, maxLines = 1, softWrap = false) })
                        }
                    }
                }
                val availSectors = sectors.filter { siteId == null || it.siteId == siteId }
                if (availSectors.isNotEmpty()) {
                    Text(tr("السكتر اللاسلكي:", "Wireless Sector:"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = sectorId == null, onClick = { sectorId = null }, label = { Text(tr("بدون", "None")) })
                        availSectors.forEach { sec ->
                            FilterChip(selected = sectorId == sec.id, onClick = { sectorId = sec.id }, label = { Text(sec.name, maxLines = 1, softWrap = false) })
                        }
                    }
                }
                if (nodes.isNotEmpty()) {
                    Text(tr("العقدة / NAS / CPE:", "Node / NAS / CPE:"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = nodeId == null, onClick = { nodeId = null }, label = { Text(tr("بدون", "None")) })
                        nodes.filter { siteId == null || it.siteId == siteId }.forEach { n ->
                            FilterChip(selected = nodeId == n.id, onClick = { nodeId = n.id }, label = { Text(n.name, maxLines = 1, softWrap = false) })
                        }
                    }
                }
                if (ponPorts.isNotEmpty() || boxes.isNotEmpty() || onus.isNotEmpty()) {
                    Text(tr("ربط الألياف FTTH (اختياري):", "FTTH Fiber Binding (Optional):"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    if (ponPorts.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(selected = ponPortId == null, onClick = { ponPortId = null }, label = { Text(tr("بدون PON", "No PON")) })
                            ponPorts.forEach { p ->
                                FilterChip(selected = ponPortId == p.id, onClick = { ponPortId = p.id }, label = { Text("PON ${p.slotPortLabel}", maxLines = 1, softWrap = false) })
                            }
                        }
                    }
                    if (boxes.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(selected = boxId == null, onClick = { boxId = null; boxPort = "" }, label = { Text(tr("بدون Box", "No Box")) })
                            boxes.forEach { b ->
                                FilterChip(selected = boxId == b.id, onClick = { boxId = b.id }, label = { Text(b.code.ifBlank { b.name }, maxLines = 1, softWrap = false) })
                            }
                        }
                        if (boxId != null) {
                            NumberTextField(value = boxPort, onValueChange = { boxPort = it }, label = tr("رقم منفذ الصندوق (Box Port #)", "Box Port Number"), allowDecimal = false, modifier = Modifier.fillMaxWidth())
                        }
                    }
                    if (onus.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(selected = onuId == null, onClick = { onuId = null }, label = { Text(tr("بدون ONT", "No ONT")) })
                            onus.forEach { o ->
                                FilterChip(selected = onuId == o.id, onClick = {
                                    onuId = o.id
                                    if (ontMac.isBlank()) ontMac = o.serialNumber
                                    if (ponPortId == null) ponPortId = o.ponPortId
                                    if (boxId == null) boxId = o.boxId
                                    if (boxPort.isBlank() && o.boxPortNumber != null) boxPort = o.boxPortNumber.toString()
                                }, label = { Text(o.serialNumber, maxLines = 1, softWrap = false) })
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                onSave(
                    NocSubscriberBinding(
                        id = existing?.id ?: "bind_${subscriber.id}",
                        companyId = companyId,
                        subscriberId = subscriber.id,
                        siteId = siteId,
                        sectorId = sectorId,
                        nodeId = nodeId,
                        networkDeviceId = existing?.networkDeviceId,
                        ontSerialOrMac = ontMac.trim(),
                        lastMeasuredRxMbps = existing?.lastMeasuredRxMbps ?: 0.0,
                        lastMeasuredTxMbps = existing?.lastMeasuredTxMbps ?: 0.0,
                        lastMeasuredAtMillis = existing?.lastMeasuredAtMillis ?: 0L,
                        freshness = existing?.freshness ?: DataFreshness.UNKNOWN,
                        ponPortId = ponPortId,
                        distributionBoxId = boxId,
                        boxPortNumber = if (boxId != null) boxPort.toIntOrNull() else null,
                        onuId = onuId,
                        pppoeSessionId = existing?.pppoeSessionId,
                        pppoeUsername = existing?.pppoeUsername
                    )
                )
            }) { Text(tr("حفظ الربط", "Save Binding")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("إلغاء", "Cancel")) } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddCredentialProfileDialog(
    initial: DeviceCredentialProfile?,
    onDismiss: () -> Unit,
    onSave: (id: String, label: String, host: String, port: Int, proto: ManagementProtocol, user: String, secret: String, snmpPriv: String, sshPin: String) -> Unit
) {
    var label by remember { mutableStateOf(initial?.label.orEmpty()) }
    var host by remember { mutableStateOf(initial?.host.orEmpty()) }
    var protocol by remember { mutableStateOf(initial?.protocol ?: ManagementProtocol.ROUTEROS_REST) }
    var port by remember(protocol) {
        mutableStateOf(
            initial?.takeIf { it.protocol == protocol }?.port?.toString() ?: when (protocol) {
                ManagementProtocol.ROUTEROS_REST -> "443"
                ManagementProtocol.ROUTEROS_API_PLAIN -> "8728"
                ManagementProtocol.ROUTEROS_API_TLS -> "8729"
                ManagementProtocol.SNMPV2C, ManagementProtocol.SNMPV3 -> "161"
                ManagementProtocol.SSH -> "22"
                else -> "443"
            }
        )
    }
    val community = protocol == ManagementProtocol.SNMPV2C
    var username by remember(protocol) { mutableStateOf(if (community) "SNMPv2c" else
        initial?.takeIf { it.protocol == protocol }?.username.orEmpty()) }
    var secret by remember(host, port, protocol, username) { mutableStateOf("") }
    var useAes by remember { mutableStateOf(initial?.snmpPrivProtocol == "AES") }
    var sshPin by remember { mutableStateOf(initial?.sshHostKeyPin.orEmpty()) }
    val mayReuse = initial != null && initial.hasStoredSecret && initial.readOnlyEnforced &&
        initial.host.equals(host.trim(), true) && initial.port == port.toIntOrNull() &&
        initial.protocol == protocol && initial.username == username.trim() && initial.sshHostKeyPin == sshPin
    val validation = com.example.noc.config.DeviceConfigValidation.validateCredentialInput(
        host = host, port = port.toIntOrNull() ?: -1, protocol = protocol, username = username,
        secretPresent = secret.isNotBlank(), snmpPrivProtocol = if (useAes) "AES" else "NONE",
        sshHostKeyPin = sshPin, existingSecretStored = mayReuse
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("حفظ ملف اعتماد مشفر (Keystore)", "Save Encrypted Credential"), fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.heightIn(max = 450.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    tr("يتم تشفير كلمة السر/المجتمع محلياً عبر AndroidKeyStore AES-GCM وبوضع القراءة فقط.", "Secrets are encrypted via AndroidKeyStore AES-GCM in strict Read-Only mode."),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(value = label, onValueChange = { label = it }, label = { Text(tr("اسم التعريف", "Profile Label")) }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = host, onValueChange = { host = it }, label = { Text("IP / Host") }, modifier = Modifier.weight(1.8f))
                    NumberTextField(value = port, onValueChange = { port = it }, label = tr("المنفذ", "Port"), allowDecimal = false, modifier = Modifier.weight(1f))
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        ManagementProtocol.ROUTEROS_REST,
                        ManagementProtocol.ROUTEROS_API_PLAIN,
                        ManagementProtocol.ROUTEROS_API_TLS,
                        ManagementProtocol.SNMPV3,
                        ManagementProtocol.SNMPV2C,
                        ManagementProtocol.SSH
                    ).forEach { p ->
                        FilterChip(selected = protocol == p, onClick = { protocol = p }, label = { Text(p.labelEn, maxLines = 1, softWrap = false) })
                    }
                }
                if (!community) OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text(if (protocol == ManagementProtocol.SNMPV2C) tr("اسم المجتمع (RO)", "RO Community") else tr("اسم المستخدم (RO)", "RO Username")) },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = secret,
                    onValueChange = { secret = it },
                    label = { Text(if (mayReuse) tr("كلمة سر جديدة (اتركه فارغاً للإبقاء)", "New Secret (optional)") else if (community) tr("مجتمع القراءة فقط", "Read-only community") else tr("كلمة المرور / Passphrase", "Secret / Passphrase")) },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                if (protocol == ManagementProtocol.SSH) {
                    OutlinedTextField(
                        value = sshPin, onValueChange = { sshPin = it },
                        label = { Text(tr("بصمة مضيف SSH (SHA256…)", "SSH Host-Key Pin (SHA256…)")) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        tr("سجّل البصمة خارجياً أولاً (ssh-keygen -lf). بدونها يرفض التطبيق اتصال SSH.", "Record the fingerprint out-of-band first (ssh-keygen -lf). Without it SSH is refused."),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                validation.errors.firstOrNull()?.let { e ->
                    Text(e.messageAr, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                }
                if (protocol == ManagementProtocol.SNMPV3) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("تشفير الخصوصية AES-128", "SNMPv3 AES-128 Privacy"), style = MaterialTheme.typography.bodySmall)
                        Switch(checked = useAes, onCheckedChange = { useAes = it })
                    }
                }
            }
        },
        confirmButton = {
            Button(enabled = validation.isValid && (!community || mayReuse || secret.isNotBlank()), onClick = {
                onSave(
                    initial?.id.orEmpty(),
                    label.trim().ifBlank { "${protocol.labelEn} @ $host" },
                    host.trim(),
                    port.toIntOrNull() ?: 443,
                    protocol,
                    username.trim(),
                    secret,
                    if (useAes) "AES" else "NONE",
                    sshPin.trim()
                )
            }) { Text(tr("تشفير وحفظ", "Encrypt & Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("إلغاء", "Cancel")) } }
    )
}

/**
 * Phase 7B.3 — isolated SAFE read-only diagnostic dialog.
 * Enforces (via SafeDiagnosticRunner): explicit approval, allowlist
 * (loopback/private auto; public/hostname only exact allowlist),
 * per-host rate limit, timeouts, sanitized output. SSH never authenticates here.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SafeDiagnosticsDialog(
    onDismiss: () -> Unit,
    onRun: suspend (com.example.noc.engine.SafeDiagnosticRunner.Target, Boolean, Set<String>) -> com.example.noc.engine.SafeDiagnosticRunner.Report
) {
    var host by remember { mutableStateOf("192.168.88.1") }
    var protocol by remember { mutableStateOf(ManagementProtocol.ROUTEROS_API_PLAIN) }
    var port by remember(protocol) {
        mutableStateOf(
            when (protocol) {
                ManagementProtocol.ROUTEROS_API_PLAIN -> "8728"
                ManagementProtocol.ROUTEROS_API_TLS -> "8729"
                ManagementProtocol.SNMPV2C, ManagementProtocol.SNMPV3 -> "161"
                ManagementProtocol.SSH -> "22"
                else -> "443"
            }
        )
    }
    var username by remember { mutableStateOf("") }
    var secret by remember(host, port, protocol, username) { mutableStateOf("") }
    var allowlist by remember { mutableStateOf("") }
    var approved by remember(host, port, protocol, username, secret, allowlist) { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<com.example.noc.engine.SafeDiagnosticRunner.Report?>(null) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("تشخيص آمن للقراءة فقط", "Safe Read-Only Diagnostic")) },
        text = {
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    tr("اتصال واحد مقصود لهدف مسموح فقط. لا تعديل إطلاقاً. SSH = فحص TCP فقط دون دخول.", "One deliberate connection to an allowed target. No changes ever. SSH = TCP check only, no login."),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(value = host, onValueChange = { host = it }, label = { Text(tr("IP / المضيف", "IP / Host")) }, modifier = Modifier.fillMaxWidth())
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(
                        ManagementProtocol.ROUTEROS_API_PLAIN, ManagementProtocol.ROUTEROS_API_TLS,
                        ManagementProtocol.ROUTEROS_REST, ManagementProtocol.SNMPV2C,
                        ManagementProtocol.SNMPV3, ManagementProtocol.SSH
                    ).forEach { p ->
                        FilterChip(selected = protocol == p, onClick = { protocol = p }, label = { Text(p.labelEn, maxLines = 1, softWrap = false) })
                    }
                }
                OutlinedTextField(value = port, onValueChange = { port = it.filter { c -> c.isDigit() } }, label = { Text(tr("المنفذ", "Port")) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = username, onValueChange = { username = it }, visualTransformation = if (protocol == ManagementProtocol.SNMPV2C) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                    label = { Text(tr("المستخدم / SNMP Community", "Username / SNMP Community")) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = secret, onValueChange = { secret = it }, label = { Text(tr("كلمة المرور (لا تُحفظ هنا)", "Password (not stored here)")) }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = allowlist, onValueChange = { allowlist = it }, label = { Text(tr("قائمة سماح إضافية (افصل بفاصلة)", "Extra allowlist (comma-separated)")) }, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = approved, onCheckedChange = { approved = it })
                    Text(tr("أوافق وأتحمّل مسؤولية هذا الفحص اليدوي الواحد", "I approve and take responsibility for this single manual check"), style = MaterialTheme.typography.labelMedium)
                }
                report?.let { r ->
                    Text(r.render(), style = MaterialTheme.typography.labelSmall, modifier = Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            Button(
                enabled = approved && host.isNotBlank() && !running,
                onClick = {
                    running = true
                    val target = com.example.noc.engine.SafeDiagnosticRunner.Target(
                        host = host.trim(), port = port.toIntOrNull() ?: 8728, protocol = protocol,
                        username = username.trim(), secret = secret
                    )
                    val hosts = allowlist.split(',', ' ').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
                    scope.launch {
                        report = onRun(target, approved, hosts)
                        running = false
                    }
                }
            ) { Text(tr("تشغيل التشخيص", "Run Diagnostic")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("إغلاق", "Close")) } }
    )
}
