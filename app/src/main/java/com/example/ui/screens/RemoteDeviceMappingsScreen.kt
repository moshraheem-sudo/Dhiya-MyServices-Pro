package com.example.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.utils.tr
import com.example.noc.engine.RemoteDeviceMapping
import com.example.noc.transport.RemoteOperationParams
import com.example.ui.components.CompactButton
import com.example.ui.components.CompactOutlinedButton
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.ErpCard
import com.example.ui.components.ErpTopBar
import com.example.viewmodel.MainErpUiState
import com.example.viewmodel.MainErpViewModel

/**
 * Phase 7C.2-E.3-C.2 — explicit remote device mappings (app node -> gateway
 * device), the settings surface for the E.3 remote-operation path.
 *
 * Contract: mappings are configuration a privileged operator enters here;
 * they are never derived from devices or network data and the list is empty
 * by default. A mapping carries identifiers and one closed typed read
 * operation only — no credential field exists. Saves are role-gated
 * (canManageNocTopology), company-isolated, duplicate-checked, and validated
 * by both the typed-params validator and [RemoteDeviceMapping] itself in the
 * ViewModel. Deleting a mapping simply stops remote polling for that node;
 * direct-LAN behavior is untouched.
 */
private data class OpSpec(val wire: String, val labelAr: String, val labelEn: String)

private val OPS = listOf(
    OpSpec("cpe_telemetry_read", "قياسات CPE", "CPE telemetry"),
    OpSpec("ont_optical_read", "قياسات ONT ضوئية", "ONT optical"),
    OpSpec("routeros_read", "RouterOS قراءة", "RouterOS read"),
    OpSpec("routeros_rest_read", "RouterOS REST قراءة", "RouterOS REST read"),
    OpSpec("snmp_get", "SNMP GET", "SNMP GET"),
    OpSpec("snmp_walk", "SNMP Walk", "SNMP Walk"),
    OpSpec("ssh_read", "SSH قراءة مُسمّاة", "SSH named read")
)

private fun paramsSummary(p: RemoteOperationParams): String = when (p) {
    is RemoteOperationParams.RouterOsRead -> "${p.wire} ${p.path}"
    is RemoteOperationParams.RouterOsRestRead -> "${p.wire} ${p.path}"
    is RemoteOperationParams.SnmpGet -> "${p.wire} ${p.oid}"
    is RemoteOperationParams.SnmpWalk -> "${p.wire} ${p.rootOid} ×${p.maxEntries}"
    is RemoteOperationParams.SshRead -> "${p.wire} ${p.readingKey}"
    is RemoteOperationParams.CpeTelemetry -> "${p.wire} ${p.section}"
    RemoteOperationParams.OntOptical -> p.wire
}

@Composable
fun RemoteDeviceMappingsScreen(
    state: MainErpUiState,
    viewModel: MainErpViewModel,
    onBack: () -> Unit
) {
    val canEdit = state.rolePermissions.canManageNocTopology
    val activeCompanyId = state.activeCompany?.id.orEmpty()
    val entries = state.remoteDeviceMappings

    var showForm by remember { mutableStateOf(false) }
    var editingNodeId by remember { mutableStateOf<String?>(null) }
    var formKey by remember { mutableIntStateOf(0) }
    var deleteTarget by remember { mutableStateOf<String?>(null) }

    fun openAdd() {
        editingNodeId = null
        formKey++
        showForm = true
    }

    fun openEdit(nodeId: String) {
        editingNodeId = nodeId
        formKey++
        showForm = true
    }

    Scaffold(
        topBar = {
            ErpTopBar(
                title = tr("ربط الأجهزة البعيدة عبر البوابة", "Remote Device Mappings via Gateway"),
                onBack = onBack
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize().padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(12.dp)
                .testTag("remote_mappings_screen"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ErpCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    tr(
                        "ربط صريح بين عقدة التطبيق وجهاز مُسجّل لدى البوابة لقراءة القياسات عن بُعد عند عدم التواجد على الشبكة المحلية. القائمة فارغة افتراضياً ولا تُشتق أي ربطات تلقائياً. الربط يحمل معرّفات وعملية قراءة مُسمّاة فقط — بلا أي بيانات دخول. السلطة النهائية تبقى لدى البوابة/السيرفر عند كل عملية.",
                        "Explicit link between an app node and a gateway-enrolled device for remote telemetry reads when off the local network. The list is empty by default and nothing is auto-derived. A mapping carries identifiers and one named read operation only — no credentials. The gateway/broker remains the authority for every operation."
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!canEdit) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        tr(
                            "صلاحيتك الحالية للعرض فقط — إضافة/تعديل/حذف الربطات تتطلب صلاحية إدارة طوبولوجيا الشبكة.",
                            "Your current role is view-only — adding/editing/deleting mappings requires network-topology management permission."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }

            if (canEdit) {
                CompactButton(
                    text = tr("إضافة ربط جديد", "Add Mapping"),
                    icon = Icons.Filled.Add,
                    onClick = { openAdd() },
                    modifier = Modifier.testTag("remote_mapping_add_btn")
                )
            }

            if (showForm && canEdit) {
                val existing = editingNodeId?.let { nid ->
                    entries.firstOrNull { it.nodeId == nid }?.mapping
                }
                RemoteMappingForm(
                    key = formKey,
                    state = state,
                    initialNodeId = editingNodeId.orEmpty(),
                    initial = existing,
                    defaultCompanyId = activeCompanyId,
                    onCancel = { showForm = false },
                    onSave = { nodeId, mapping ->
                        val error = viewModel.saveRemoteDeviceMapping(nodeId, mapping)
                        if (error == null) {
                            showForm = false
                            null
                        } else error
                    }
                )
            }

            if (entries.isEmpty()) {
                EmptyStatePanel(
                    icon = Icons.Filled.Lan,
                    title = tr("لا توجد ربطات بعيدة", "No Remote Mappings"),
                    description = tr(
                        "لم يُعرّف أي ربط بعد — المراقبة البعيدة متوقفة والوصول المباشر (LAN) يعمل كالمعتاد. أضف ربطاً صريحاً عند الحاجة.",
                        "No mappings defined yet — remote monitoring is off and direct LAN access works as usual. Add an explicit mapping when needed."
                    ),
                    actionText = if (canEdit) tr("إضافة ربط", "Add Mapping") else null,
                    onAction = if (canEdit) ({ openAdd() }) else null
                )
            } else {
                entries.forEach { entry ->
                    val m = entry.mapping
                    ErpCard(modifier = Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Lan, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.size(6.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    entry.nodeId,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                                Text(
                                    "${m.remoteDeviceId} · ${paramsSummary(m.params)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2
                                )
                                val extra = buildList {
                                    add(m.siteId)
                                    m.gatewayId?.let { add("gw:$it") }
                                    m.onuId?.let { add("onu:$it") }
                                }.joinToString(" · ")
                                if (extra.isNotBlank()) {
                                    Text(
                                        extra,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1
                                    )
                                }
                            }
                            if (canEdit) {
                                IconButton(
                                    onClick = { openEdit(entry.nodeId) },
                                    modifier = Modifier.testTag("remote_mapping_edit_btn")
                                ) {
                                    Icon(Icons.Filled.Edit, contentDescription = tr("تعديل", "Edit"))
                                }
                                IconButton(
                                    onClick = { deleteTarget = entry.nodeId },
                                    modifier = Modifier.testTag("remote_mapping_delete_btn")
                                ) {
                                    Icon(
                                        Icons.Filled.Delete,
                                        contentDescription = tr("حذف", "Delete"),
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    deleteTarget?.let { nodeId ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(tr("حذف الربط؟", "Delete mapping?")) },
            text = {
                Text(
                    tr(
                        "سيتوقف الاستطلاع البعيد لهذه العقدة فقط؛ الوصول المباشر (LAN) لا يتأثر.",
                        "Remote polling for this node will stop; direct LAN access is unaffected."
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteRemoteDeviceMapping(nodeId)
                    deleteTarget = null
                }) { Text(tr("حذف", "Delete")) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text(tr("إلغاء", "Cancel")) }
            }
        )
    }
}

@Composable
private fun RemoteMappingForm(
    key: Int,
    state: MainErpUiState,
    initialNodeId: String,
    initial: RemoteDeviceMapping?,
    defaultCompanyId: String,
    onCancel: () -> Unit,
    onSave: (String, RemoteDeviceMapping) -> String?
) {
    var nodeId by remember(key) { mutableStateOf(initialNodeId) }
    var remoteDeviceId by remember(key) { mutableStateOf(initial?.remoteDeviceId.orEmpty()) }
    var companyId by remember(key) { mutableStateOf(initial?.companyId ?: defaultCompanyId) }
    var siteId by remember(key) { mutableStateOf(initial?.siteId.orEmpty()) }
    var gatewayId by remember(key) { mutableStateOf(initial?.gatewayId.orEmpty()) }
    var onuId by remember(key) { mutableStateOf(initial?.onuId.orEmpty()) }
    var opWire by remember(key) { mutableStateOf(initial?.params?.wire ?: "cpe_telemetry_read") }
    var path by remember(key) { mutableStateOf("/system/resource") }
    var query by remember(key) { mutableStateOf("") }
    var oid by remember(key) { mutableStateOf(".1.3.6.1.2.1.1.3.0") }
    var rootOid by remember(key) { mutableStateOf(".1.3.6.1.2.1.1") }
    var maxEntries by remember(key) { mutableStateOf("100") }
    var readingKey by remember(key) { mutableStateOf("health") }
    var section by remember(key) { mutableStateOf("all") }
    var errorCode by remember(key) { mutableStateOf<String?>(null) }

    // Seed op-specific fields when editing an existing mapping.
    val seeded = remember(key) {
        when (val p = initial?.params) {
            is RemoteOperationParams.RouterOsRead -> { path = p.path; query = p.query.orEmpty() }
            is RemoteOperationParams.RouterOsRestRead -> { path = p.path; query = p.query.orEmpty() }
            is RemoteOperationParams.SnmpGet -> oid = p.oid
            is RemoteOperationParams.SnmpWalk -> { rootOid = p.rootOid; maxEntries = p.maxEntries.toString() }
            is RemoteOperationParams.SshRead -> readingKey = p.readingKey
            is RemoteOperationParams.CpeTelemetry -> section = p.section
            else -> Unit
        }
        true
    }
    @Suppress("UNUSED_EXPRESSION") seeded

    val combined = state.prefs.allCompaniesCombined
    val companyNodes = state.noc.nodes.filter { it.companyId == companyId }
    val companySites = state.noc.sites.filter { it.companyId == companyId }
    val companyOnus = state.noc.onus.filter { it.companyId == companyId }

    @Composable
    fun errorText(code: String): String = when {
        code == "role" -> tr("صلاحية غير كافية لحفظ الربط.", "Your role cannot save mappings.")
        code == "node" -> tr("معرّف العقدة مطلوب.", "Node id is required.")
        code == "company" -> tr("الشركة لا تطابق نطاق العرض الحالي.", "Company does not match the current scope.")
        code == "onu" -> tr("معرّف ONT غير موجود في هذه الشركة.", "ONT id not found in this company.")
        code == "duplicate" -> tr(
            "يوجد ربط آخر لنفس الجهاز والموقع والعملية — عدّل الربط الأصلي بدلاً من التكرار.",
            "Another mapping already covers this device, site, and operation — edit it instead of duplicating."
        )
        code == "notfound" -> tr("الربط غير موجود.", "Mapping not found.")
        code.startsWith("invalid:") -> "${tr("قيم غير صالحة", "Invalid values")}: ${code.removePrefix("invalid:")}"
        else -> code
    }

    ErpCard(modifier = Modifier.fillMaxWidth()) {
        Text(
            if (initial == null) tr("ربط جديد", "New mapping") else tr("تعديل الربط", "Edit mapping"),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(8.dp))

        OutlinedTextField(
            value = nodeId,
            onValueChange = { nodeId = it },
            label = { Text(tr("معرّف عقدة التطبيق (Node ID)", "App node ID")) },
            modifier = Modifier.fillMaxWidth().testTag("remote_mapping_node_id"),
            singleLine = true,
            enabled = initial == null
        )
        if (companyNodes.isNotEmpty()) {
            SuggestionRow(companyNodes.map { it.id }) { nodeId = it }
        }

        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = remoteDeviceId,
            onValueChange = { remoteDeviceId = it },
            label = { Text(tr("معرّف الجهاز لدى البوابة (Remote Device ID)", "Gateway remote device ID")) },
            modifier = Modifier.fillMaxWidth().testTag("remote_mapping_device_id"),
            singleLine = true
        )

        if (combined && state.companies.size > 1) {
            Spacer(Modifier.height(8.dp))
            Text(tr("الشركة", "Company"), style = MaterialTheme.typography.labelMedium)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                state.companies.forEach { c ->
                    FilterChip(
                        selected = companyId == c.id,
                        onClick = { companyId = c.id },
                        label = { Text(c.name, maxLines = 1) }
                    )
                }
            }
        } else {
            Spacer(Modifier.height(4.dp))
            Text(
                "${tr("الشركة", "Company")}: ${state.companies.firstOrNull { it.id == companyId }?.name ?: companyId}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = siteId,
            onValueChange = { siteId = it },
            label = { Text(tr("معرّف الموقع (Site ID)", "Site ID")) },
            modifier = Modifier.fillMaxWidth().testTag("remote_mapping_site_id"),
            singleLine = true
        )
        if (companySites.isNotEmpty()) {
            SuggestionRow(companySites.map { it.id }) { siteId = it }
        }

        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = gatewayId,
            onValueChange = { gatewayId = it },
            label = { Text(tr("معرّف البوابة (اختياري)", "Gateway ID (optional)")) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )

        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = onuId,
            onValueChange = { onuId = it },
            label = { Text(tr("معرّف ONT (اختياري، لقراءات الضوء)", "ONT ID (optional, for optical reads)")) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )
        if (companyOnus.isNotEmpty()) {
            SuggestionRow(companyOnus.map { it.id }) { onuId = it }
        }

        Spacer(Modifier.height(12.dp))
        Text(tr("عملية القراءة المسموحة", "Permitted read operation"), style = MaterialTheme.typography.labelMedium)
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OPS.forEach { op ->
                FilterChip(
                    selected = opWire == op.wire,
                    onClick = { opWire = op.wire },
                    label = { Text(tr(op.labelAr, op.labelEn), maxLines = 1) },
                    modifier = Modifier.testTag("remote_mapping_op_${op.wire}")
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        when (opWire) {
            "routeros_read", "routeros_rest_read" -> {
                OutlinedTextField(
                    value = path, onValueChange = { path = it },
                    label = { Text(tr("المسار (Path)", "Path")) },
                    modifier = Modifier.fillMaxWidth(), singleLine = true
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    label = { Text(tr("الاستعلام (اختياري)", "Query (optional)")) },
                    modifier = Modifier.fillMaxWidth(), singleLine = true
                )
            }
            "snmp_get" -> OutlinedTextField(
                value = oid, onValueChange = { oid = it },
                label = { Text(tr("OID", "OID")) },
                modifier = Modifier.fillMaxWidth(), singleLine = true
            )
            "snmp_walk" -> {
                OutlinedTextField(
                    value = rootOid, onValueChange = { rootOid = it },
                    label = { Text(tr("جذر OID", "Root OID")) },
                    modifier = Modifier.fillMaxWidth(), singleLine = true
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = maxEntries, onValueChange = { maxEntries = it.filter { c -> c.isDigit() } },
                    label = { Text(tr("الحد الأقصى للعناصر (1–1000)", "Max entries (1–1000)")) },
                    modifier = Modifier.fillMaxWidth(), singleLine = true
                )
            }
            "ssh_read" -> OutlinedTextField(
                value = readingKey, onValueChange = { readingKey = it },
                label = { Text(tr("مفتاح القراءة المُسمّاة", "Named reading key")) },
                modifier = Modifier.fillMaxWidth(), singleLine = true
            )
            "cpe_telemetry_read" -> OutlinedTextField(
                value = section, onValueChange = { section = it },
                label = { Text(tr("القسم", "Section")) },
                modifier = Modifier.fillMaxWidth(), singleLine = true
            )
            else -> Text(
                tr("قراءة ضوء ONT — بلا معطيات إضافية.", "ONT optical read — no extra parameters."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        errorCode?.let { code ->
            Spacer(Modifier.height(8.dp))
            Text(errorText(code), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }

        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CompactButton(
                text = tr("حفظ الربط", "Save mapping"),
                icon = Icons.Filled.Save,
                onClick = {
                    val params: RemoteOperationParams = when (opWire) {
                        "routeros_read" -> RemoteOperationParams.RouterOsRead(
                            path = path.trim(), query = query.trim().takeIf { q -> q.isNotEmpty() }
                        )
                        "routeros_rest_read" -> RemoteOperationParams.RouterOsRestRead(
                            path = path.trim(), query = query.trim().takeIf { q -> q.isNotEmpty() }
                        )
                        "snmp_get" -> RemoteOperationParams.SnmpGet(oid = oid.trim())
                        "snmp_walk" -> RemoteOperationParams.SnmpWalk(
                            rootOid = rootOid.trim(),
                            maxEntries = maxEntries.toIntOrNull() ?: -1
                        )
                        "ssh_read" -> RemoteOperationParams.SshRead(readingKey = readingKey.trim())
                        "ont_optical_read" -> RemoteOperationParams.OntOptical
                        else -> RemoteOperationParams.CpeTelemetry(section = section.trim())
                    }
                    val validation = params.validate()
                    if (validation != null) {
                        errorCode = "invalid:$validation"
                        return@CompactButton
                    }
                    val mapping = try {
                        RemoteDeviceMapping(
                            remoteDeviceId = remoteDeviceId.trim(),
                            companyId = companyId.trim(),
                            siteId = siteId.trim(),
                            gatewayId = gatewayId.trim().takeIf { it.isNotEmpty() },
                            onuId = onuId.trim().takeIf { it.isNotEmpty() },
                            params = params
                        )
                    } catch (e: IllegalArgumentException) {
                        errorCode = "invalid:${e.message}"
                        return@CompactButton
                    }
                    val saveError = onSave(nodeId.trim(), mapping)
                    errorCode = saveError
                },
                modifier = Modifier.testTag("remote_mapping_save_btn")
            )
            CompactOutlinedButton(
                text = tr("إلغاء", "Cancel"),
                onClick = onCancel
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            tr(
                "لا تُرسَل أي بيانات دخول مع الربط؛ البوابة تحتفظ باعتمادات الأجهزة لديها.",
                "No credentials are sent with a mapping; the gateway keeps device credentials itself."
            ),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SuggestionRow(values: List<String>, onPick: (String) -> Unit) {
    if (values.isEmpty()) return
    Spacer(Modifier.height(4.dp))
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        values.take(20).forEach { v ->
            FilterChip(
                selected = false,
                onClick = { onPick(v) },
                label = { Text(v, maxLines = 1, style = MaterialTheme.typography.labelSmall) }
            )
        }
    }
}
