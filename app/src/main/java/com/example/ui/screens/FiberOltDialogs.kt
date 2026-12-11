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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.utils.tr
import com.example.data.model.DeviceVendor
import com.example.data.model.Subscriber
import com.example.noc.adapters.FiberOltDriverRegistry
import com.example.noc.model.DataFreshness
import com.example.noc.model.DistributionBox
import com.example.noc.model.DistributionBoxStatus
import com.example.noc.model.FiberSplitter
import com.example.noc.model.ManagementProtocol
import com.example.noc.model.NocSite
import com.example.noc.model.OltDevice
import com.example.noc.model.OnuDevice
import com.example.noc.model.OnuOperStatus
import com.example.noc.model.PonPort
import com.example.noc.model.PonTechnology
import com.example.ui.components.NumberTextField
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CoralDanger
import com.example.ui.theme.EmeraldSecondary
import java.util.UUID

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddEditOltDialog(
    companyId: String,
    sites: List<NocSite>,
    initial: OltDevice?,
    onDismiss: () -> Unit,
    onSave: (OltDevice) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var vendor by remember { mutableStateOf(initial?.vendor ?: DeviceVendor.HUAWEI) }
    var model by remember { mutableStateOf(initial?.model.orEmpty()) }
    var host by remember { mutableStateOf(initial?.host ?: "10.250.0.20") }
    var port by remember { mutableStateOf((initial?.port ?: 161).toString()) }
    var protocol by remember { mutableStateOf(initial?.protocol ?: ManagementProtocol.SNMPV2C) }
    var siteId by remember { mutableStateOf(initial?.siteId ?: sites.firstOrNull()?.id) }
    val previewCaps = remember(vendor) { FiberOltDriverRegistry.capabilityMatrixFor(vendor) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (initial == null) tr("إضافة جهاز OLT فايبر", "Add Fiber OLT")
                else tr("تعديل جهاز OLT", "Edit Fiber OLT"),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(tr("اسم OLT", "OLT Name")) },
                    modifier = Modifier.fillMaxWidth().testTag("olt_name_input")
                )
                Text(tr("الشركة المصنعة:", "Vendor Driver:"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FiberOltDriverRegistry.supportedOltVendors.forEach { v ->
                        FilterChip(
                            selected = vendor == v,
                            onClick = { vendor = v },
                            label = { Text(v.labelAr, maxLines = 1, softWrap = false) }
                        )
                    }
                }
                Text(
                    text = previewCaps.driverSummary,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (!previewCaps.isOltSupported) CoralDanger else if (previewCaps.isPartialSupport) AmberWarning else EmeraldSecondary
                )
                OutlinedTextField(value = model, onValueChange = { model = it }, label = { Text(tr("الطراز (مثل MA5608T / C320 / V1600D)", "Model")) }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = host, onValueChange = { host = it }, label = { Text("IP (LAN/WG)") }, modifier = Modifier.weight(1.7f))
                    NumberTextField(value = port, onValueChange = { port = it }, label = "SNMP Port", allowDecimal = false, modifier = Modifier.weight(1f))
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(ManagementProtocol.SNMPV2C, ManagementProtocol.SNMPV3).forEach { p ->
                        FilterChip(selected = protocol == p, onClick = { protocol = p }, label = { Text(p.labelEn, maxLines = 1, softWrap = false) })
                    }
                }
                if (sites.isNotEmpty()) {
                    Text(tr("الموقع / البرج:", "Site / POP:"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        sites.forEach { s ->
                            FilterChip(selected = siteId == s.id, onClick = { siteId = s.id }, label = { Text(s.code, maxLines = 1, softWrap = false) })
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = name.isNotBlank() && host.isNotBlank(),
                onClick = {
                    onSave(
                        (initial ?: OltDevice(
                            id = "olt_${UUID.randomUUID().toString().take(8)}",
                            companyId = companyId,
                            name = name.trim(),
                            vendor = vendor,
                            host = host.trim(),
                            freshness = if (previewCaps.isOltSupported) DataFreshness.UNKNOWN else DataFreshness.UNSUPPORTED
                        )).copy(
                            companyId = initial?.companyId ?: companyId,
                            siteId = siteId,
                            name = name.trim(),
                            vendor = vendor,
                            model = model.trim(),
                            host = host.trim(),
                            port = port.toIntOrNull() ?: 161,
                            protocol = protocol,
                            capabilities = previewCaps
                        )
                    )
                },
                modifier = Modifier.testTag("save_olt_confirm_btn")
            ) { Text(tr("حفظ", "Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("إلغاء", "Cancel")) } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddEditPonPortDialog(
    companyId: String,
    olts: List<OltDevice>,
    initial: PonPort?,
    onDismiss: () -> Unit,
    onSave: (PonPort) -> Unit
) {
    var oltId by remember { mutableStateOf(initial?.oltId ?: olts.firstOrNull()?.id.orEmpty()) }
    var slotPort by remember { mutableStateOf(initial?.slotPortLabel ?: "0/1/1") }
    var tech by remember { mutableStateOf(initial?.technology ?: PonTechnology.GPON) }
    var txDbm by remember { mutableStateOf((initial?.txPowerDbm ?: 3.4).toString()) }
    var tempC by remember { mutableStateOf((initial?.temperatureC ?: 41.0).toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) tr("إضافة منفذ PON", "Add PON Port") else tr("تعديل منفذ PON", "Edit PON Port"), fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (olts.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        olts.forEach { o ->
                            FilterChip(selected = oltId == o.id, onClick = { oltId = o.id }, label = { Text(o.name, maxLines = 1, softWrap = false) })
                        }
                    }
                }
                OutlinedTextField(value = slotPort, onValueChange = { slotPort = it }, label = { Text("Frame/Slot/Port (0/1/1)") }, modifier = Modifier.fillMaxWidth())
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    PonTechnology.entries.forEach { t ->
                        FilterChip(selected = tech == t, onClick = { tech = t }, label = { Text(t.labelEn, maxLines = 1, softWrap = false) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberTextField(value = txDbm, onValueChange = { txDbm = it }, label = "TX dBm", modifier = Modifier.weight(1f))
                    NumberTextField(value = tempC, onValueChange = { tempC = it }, label = "Temp °C", modifier = Modifier.weight(1f))
                }
            }
        },
        confirmButton = {
            Button(enabled = oltId.isNotBlank() && slotPort.isNotBlank(), onClick = {
                val parts = slotPort.split('/').mapNotNull { it.toIntOrNull() }
                onSave(
                    (initial ?: PonPort(
                        id = "pon_${UUID.randomUUID().toString().take(8)}",
                        companyId = companyId,
                        oltId = oltId,
                        slotPortLabel = slotPort.trim()
                    )).copy(
                        companyId = initial?.companyId ?: companyId,
                        oltId = oltId,
                        slotPortLabel = slotPort.trim(),
                        frame = parts.getOrElse(0) { 0 },
                        slot = parts.getOrElse(1) { 1 },
                        port = parts.getOrElse(2) { 1 },
                        technology = tech,
                        txPowerDbm = txDbm.toDoubleOrNull() ?: 3.4,
                        temperatureC = tempC.toDoubleOrNull() ?: 41.0
                    )
                )
            }) { Text(tr("حفظ", "Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("إلغاء", "Cancel")) } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddEditSplitterDialog(
    companyId: String,
    ponPorts: List<PonPort>,
    initial: FiberSplitter?,
    onDismiss: () -> Unit,
    onSave: (FiberSplitter) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var ponPortId by remember { mutableStateOf(initial?.ponPortId ?: ponPorts.firstOrNull()?.id.orEmpty()) }
    var ratio by remember { mutableStateOf(initial?.splitRatio ?: "1:8") }
    var level by remember { mutableStateOf((initial?.level ?: 1).toString()) }
    var loss by remember { mutableStateOf((initial?.insertionLossDb ?: 10.5).toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("إضافة / تعديل سبلتر ضوئي", "Fiber Splitter"), fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(tr("اسم السبلتر", "Splitter Name")) }, modifier = Modifier.fillMaxWidth())
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ponPorts.forEach { p ->
                        FilterChip(selected = ponPortId == p.id, onClick = { ponPortId = p.id }, label = { Text("PON ${p.slotPortLabel}", maxLines = 1, softWrap = false) })
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("1:4", "1:8", "1:16", "1:32").forEach { r ->
                        FilterChip(selected = ratio == r, onClick = { ratio = r }, label = { Text(r) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberTextField(value = level, onValueChange = { level = it }, label = tr("المستوى", "Level 1/2"), allowDecimal = false, modifier = Modifier.weight(1f))
                    NumberTextField(value = loss, onValueChange = { loss = it }, label = "Loss (dB)", modifier = Modifier.weight(1f))
                }
            }
        },
        confirmButton = {
            Button(enabled = name.isNotBlank() && ponPortId.isNotBlank(), onClick = {
                val selectedPon = ponPorts.firstOrNull { it.id == ponPortId }
                onSave(
                    (initial ?: FiberSplitter(
                        id = "spl_${UUID.randomUUID().toString().take(8)}",
                        companyId = companyId,
                        oltId = selectedPon?.oltId.orEmpty(),
                        ponPortId = ponPortId,
                        name = name.trim()
                    )).copy(
                        oltId = selectedPon?.oltId ?: initial?.oltId.orEmpty(),
                        ponPortId = ponPortId,
                        name = name.trim(),
                        splitRatio = ratio,
                        level = level.toIntOrNull() ?: 1,
                        insertionLossDb = loss.toDoubleOrNull() ?: 10.5
                    )
                )
            }) { Text(tr("حفظ", "Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("إلغاء", "Cancel")) } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddEditDistributionBoxDialog(
    companyId: String,
    ponPorts: List<PonPort>,
    splitters: List<FiberSplitter>,
    initial: DistributionBox?,
    onDismiss: () -> Unit,
    onSave: (DistributionBox) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var code by remember { mutableStateOf(initial?.code ?: "NAP-01") }
    var area by remember { mutableStateOf(initial?.area.orEmpty()) }
    var ponPortId by remember { mutableStateOf(initial?.ponPortId ?: ponPorts.firstOrNull()?.id.orEmpty()) }
    var splitterId by remember { mutableStateOf(initial?.splitterId) }
    var capacity by remember { mutableStateOf((initial?.capacityPorts ?: 8).toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("إضافة / تعديل صندوق توزيع (NAP/Box)", "Distribution Box"), fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(tr("اسم الصندوق", "Box Name")) }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = code, onValueChange = { code = it }, label = { Text(tr("الرمز", "Code")) }, modifier = Modifier.weight(1f))
                    NumberTextField(value = capacity, onValueChange = { capacity = it }, label = tr("عدد المنافذ", "Ports"), allowDecimal = false, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(value = area, onValueChange = { area = it }, label = { Text(tr("المنطقة / الشارع", "Area")) }, modifier = Modifier.fillMaxWidth())
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ponPorts.forEach { p ->
                        FilterChip(selected = ponPortId == p.id, onClick = { ponPortId = p.id }, label = { Text("PON ${p.slotPortLabel}", maxLines = 1, softWrap = false) })
                    }
                }
                val matchSplitters = splitters.filter { it.ponPortId == ponPortId }
                if (matchSplitters.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        matchSplitters.forEach { s ->
                            FilterChip(selected = splitterId == s.id, onClick = { splitterId = s.id }, label = { Text(s.name, maxLines = 1, softWrap = false) })
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(enabled = name.isNotBlank() && ponPortId.isNotBlank(), onClick = {
                onSave(
                    (initial ?: DistributionBox(
                        id = "box_${UUID.randomUUID().toString().take(8)}",
                        companyId = companyId,
                        ponPortId = ponPortId,
                        name = name.trim()
                    )).copy(
                        ponPortId = ponPortId,
                        splitterId = splitterId,
                        name = name.trim(),
                        code = code.trim().uppercase(),
                        area = area.trim(),
                        capacityPorts = capacity.toIntOrNull()?.coerceIn(2, 32) ?: 8
                    )
                )
            }) { Text(tr("حفظ", "Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("إلغاء", "Cancel")) } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddEditOnuDialog(
    companyId: String,
    olts: List<OltDevice>,
    ponPorts: List<PonPort>,
    boxes: List<DistributionBox>,
    subscribers: List<Subscriber>,
    initial: OnuDevice?,
    onDismiss: () -> Unit,
    onSave: (OnuDevice) -> Unit
) {
    var serial by remember { mutableStateOf(initial?.serialNumber.orEmpty()) }
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var oltId by remember { mutableStateOf(initial?.oltId ?: olts.firstOrNull()?.id.orEmpty()) }
    var ponPortId by remember { mutableStateOf(initial?.ponPortId ?: ponPorts.firstOrNull { it.oltId == oltId }?.id.orEmpty()) }
    var boxId by remember { mutableStateOf(initial?.boxId) }
    var boxPort by remember { mutableStateOf((initial?.boxPortNumber ?: 1).toString()) }
    var subscriberId by remember { mutableStateOf(initial?.subscriberId) }
    var rxDbm by remember { mutableStateOf((initial?.rxPowerDbm ?: -19.5).toString()) }
    var distance by remember { mutableStateOf((initial?.distanceMeters ?: 450).toString()) }
    var status by remember { mutableStateOf(initial?.status ?: OnuOperStatus.ONLINE) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("تسجيل / تعديل جهاز ONT / ONU", "Register / Edit ONT"), fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = serial, onValueChange = { serial = it }, label = { Text("ONT Serial / SN") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(tr("الوصف", "Label")) }, modifier = Modifier.fillMaxWidth())
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ponPorts.forEach { p ->
                        FilterChip(selected = ponPortId == p.id, onClick = { ponPortId = p.id; oltId = p.oltId }, label = { Text(p.slotPortLabel, maxLines = 1, softWrap = false) })
                    }
                }
                if (boxes.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        boxes.forEach { b ->
                            FilterChip(selected = boxId == b.id, onClick = { boxId = b.id }, label = { Text(b.code.ifBlank { b.name }, maxLines = 1, softWrap = false) })
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberTextField(value = rxDbm, onValueChange = { rxDbm = it }, label = "RX (dBm)", modifier = Modifier.weight(1f))
                    NumberTextField(value = distance, onValueChange = { distance = it }, label = tr("المسافة م", "Dist (m)"), allowDecimal = false, modifier = Modifier.weight(1f))
                    NumberTextField(value = boxPort, onValueChange = { boxPort = it }, label = tr("منفذ Box", "Box Port"), allowDecimal = false, modifier = Modifier.weight(1f))
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(OnuOperStatus.ONLINE, OnuOperStatus.LOS, OnuOperStatus.DYING_GASP, OnuOperStatus.OFFLINE).forEach { st ->
                        FilterChip(selected = status == st, onClick = { status = st }, label = { Text(st.labelAr, maxLines = 1, softWrap = false) })
                    }
                }
                if (subscribers.isNotEmpty()) {
                    Text(tr("ربط بمشترك:", "Assign Subscriber:"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = subscriberId == null, onClick = { subscriberId = null }, label = { Text(tr("بدون", "None")) })
                        subscribers.take(8).forEach { sub ->
                            FilterChip(selected = subscriberId == sub.id, onClick = { subscriberId = sub.id }, label = { Text(sub.fullName, maxLines = 1, softWrap = false) })
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(enabled = serial.isNotBlank() && oltId.isNotBlank(), onClick = {
                val vendor = olts.firstOrNull { it.id == oltId }?.vendor ?: DeviceVendor.HUAWEI
                onSave(
                    (initial ?: OnuDevice(
                        id = "onu_${UUID.randomUUID().toString().take(8)}",
                        companyId = companyId,
                        oltId = oltId,
                        ponPortId = ponPortId,
                        serialNumber = serial.trim().uppercase(),
                        vendor = vendor,
                        freshness = DataFreshness.MEASURED
                    )).copy(
                        oltId = oltId,
                        ponPortId = ponPortId,
                        boxId = boxId,
                        boxPortNumber = if (boxId != null) boxPort.toIntOrNull() else null,
                        subscriberId = subscriberId,
                        serialNumber = serial.trim().uppercase(),
                        name = name.trim().ifBlank { serial.trim().uppercase() },
                        status = status,
                        rxPowerDbm = rxDbm.toDoubleOrNull() ?: -19.5,
                        distanceMeters = distance.toIntOrNull() ?: 450,
                        freshness = DataFreshness.MEASURED,
                        lastPollMillis = System.currentTimeMillis()
                    )
                )
            }) { Text(tr("حفظ", "Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("إلغاء", "Cancel")) } }
    )
}
