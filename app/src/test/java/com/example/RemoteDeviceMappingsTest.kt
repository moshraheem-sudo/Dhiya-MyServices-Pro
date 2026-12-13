package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import com.example.core.preferences.AppPreferencesRepository
import com.example.core.preferences.UserUiPreferences
import com.example.data.repository.ErpRepository
import com.example.data.repository.FinanceAndInventoryRepository
import com.example.noc.engine.RemoteDeviceMapping
import com.example.noc.engine.RemoteDeviceMappingCodec
import com.example.noc.transport.RemoteOperationParams
import com.example.viewmodel.MainErpViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * Phase 7C.2-E.3-C.2: remote device mapping persistence + settings rules.
 * Codec round-trips all seven typed operations, decode fails closed on
 * malformed/duplicate entries, and the ViewModel enforces role gating,
 * company isolation, and duplicate prevention on save/delete.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RemoteDeviceMappingsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val vmStore = ViewModelStore()
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder()
                    .setApplicationId("1:123456789:android:testc2")
                    .setApiKey("AIzaSyTestKeyForRobolectricPhaseC2")
                    .setProjectId("test-proj-c2")
                    .build()
            )
        }
    }

    private fun mapping(
        device: String = "gw-device-1",
        company: String = "comp_dijla",
        site: String = "site-1",
        onu: String? = null,
        params: RemoteOperationParams = RemoteOperationParams.CpeTelemetry()
    ) = RemoteDeviceMapping(
        remoteDeviceId = device,
        companyId = company,
        siteId = site,
        gatewayId = "gw-1",
        onuId = onu,
        params = params
    )

    private fun waitUntil(timeoutMs: Long = 8_000, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (cond()) return
            Thread.sleep(50)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    private fun createVm(prefsFlow: MutableStateFlow<UserUiPreferences>): MainErpViewModel {
        val vm = MainErpViewModel(
            userId = "guest_c2",
            isGuestMode = true,
            erpRepo = ErpRepository(context),
            finRepo = FinanceAndInventoryRepository(context),
            prefsRepo = AppPreferencesRepository(context, prefsFlow),
            persistentNocRepo = null,
            lanMonitor = null,
            appContext = context
        )
        vmStore.put("vm-" + System.nanoTime(), vm)
        return vm
    }

    // ── Codec ────────────────────────────────────────────────────────────────

    @Test
    fun codecRoundTripsAllOperations() {
        val original = mapOf(
            "n1" to mapping(device = "d1", params = RemoteOperationParams.CpeTelemetry("all")),
            "n2" to mapping(device = "d2", params = RemoteOperationParams.OntOptical, onu = "onu-9"),
            "n3" to mapping(device = "d3", params = RemoteOperationParams.RouterOsRead("/system/resource", "x=1")),
            "n4" to mapping(device = "d4", params = RemoteOperationParams.RouterOsRestRead("/rest/system/resource")),
            "n5" to mapping(device = "d5", params = RemoteOperationParams.SnmpGet(".1.3.6.1.2.1.1.3.0")),
            "n6" to mapping(device = "d6", params = RemoteOperationParams.SnmpWalk(".1.3.6.1.2.1", 42)),
            "n7" to mapping(device = "d7", params = RemoteOperationParams.SshRead("health"))
        )
        val decoded = RemoteDeviceMappingCodec.decode(RemoteDeviceMappingCodec.encode(original))
        assertEquals(original, decoded)
    }

    @Test
    fun codecDecodesEmptyAndMalformedToEmpty() {
        assertTrue(RemoteDeviceMappingCodec.decode("").isEmpty())
        assertTrue(RemoteDeviceMappingCodec.decode(null).isEmpty())
        assertTrue(RemoteDeviceMappingCodec.decode("not-json").isEmpty())
        assertTrue(RemoteDeviceMappingCodec.decode("[]").isEmpty())
    }

    @Test
    fun codecDropsInvalidAndDuplicateEntries() {
        val good = mapping(device = "good-1")
        val json = RemoteDeviceMappingCodec.encode(mapOf("node-a" to good)).removeSuffix("]") +
            ",{\"nodeId\":\"node-a\",\"remoteDeviceId\":\"dup\",\"companyId\":\"comp_dijla\"," +
            "\"siteId\":\"site-1\",\"op\":\"cpe_telemetry_read\",\"section\":\"all\"}," +
            "{\"nodeId\":\"node-b\",\"remoteDeviceId\":\"bad\",\"companyId\":\"comp_dijla\"," +
            "\"siteId\":\"site-1\",\"op\":\"snmp_get\",\"oid\":\"not-an-oid\"}," +
            "{\"nodeId\":\"node-c\",\"remoteDeviceId\":\"bad2\",\"companyId\":\"\"," +
            "\"siteId\":\"site-1\",\"op\":\"ont_optical_read\"}]"
        val decoded = RemoteDeviceMappingCodec.decode(json)
        assertEquals(mapOf("node-a" to good), decoded)
    }

    @Test
    fun duplicateRuleMatchesCompanySiteDeviceOp() {
        val existing = mapOf("node-a" to mapping())
        assertTrue(RemoteDeviceMappingCodec.isDuplicate(existing, "node-b", mapping()))
        // Editing the same node is not a duplicate.
        assertTrue(!RemoteDeviceMappingCodec.isDuplicate(existing, "node-a", mapping()))
        // Different operation on same device/site is allowed.
        assertTrue(
            !RemoteDeviceMappingCodec.isDuplicate(
                existing, "node-b",
                mapping(params = RemoteOperationParams.OntOptical)
            )
        )
        // Different site is allowed.
        assertTrue(!RemoteDeviceMappingCodec.isDuplicate(existing, "node-b", mapping(site = "site-2")))
    }

    // ── ViewModel rules ──────────────────────────────────────────────────────

    @Test
    fun vmSaveDeleteWithCompanyIsolationAndDuplicates() {
        val prefsFlow = MutableStateFlow(
            UserUiPreferences(activeCompanyId = "comp_dijla", activePageRole = "OWNER")
        )
        val vm = createVm(prefsFlow)
        waitUntil { vm.uiState.value.activeCompany?.id == "comp_dijla" }

        assertTrue(vm.remoteDeviceMappings.isEmpty()) // empty by default
        assertNull(vm.saveRemoteDeviceMapping("node-a", mapping()))
        assertEquals(setOf("node-a"), vm.remoteDeviceMappings.keys)
        waitUntil { prefsFlow.value.remoteDeviceMappingsJson.contains("gw-device-1") }
        assertEquals(
            listOf("node-a"),
            vm.uiState.value.remoteDeviceMappings.map { it.nodeId }
        )

        // Foreign company while single-company scoped -> rejected, nothing persisted.
        assertEquals(
            "company",
            vm.saveRemoteDeviceMapping("node-x", mapping(device = "gw-other", company = "comp_noor"))
        )
        assertTrue(!vm.remoteDeviceMappings.containsKey("node-x"))

        // Duplicate (same company/site/device/op on another node) -> rejected.
        assertEquals("duplicate", vm.saveRemoteDeviceMapping("node-b", mapping()))

        // Edit-replace of the same node is allowed.
        assertNull(vm.saveRemoteDeviceMapping("node-a", mapping(device = "gw-device-2")))
        assertEquals("gw-device-2", vm.remoteDeviceMappings["node-a"]?.remoteDeviceId)

        // Delete works once, then reports notfound.
        assertNull(vm.deleteRemoteDeviceMapping("node-a"))
        assertTrue(vm.remoteDeviceMappings.isEmpty())
        assertEquals("notfound", vm.deleteRemoteDeviceMapping("node-a"))
        vmStore.clear()
    }

    @Test
    fun vmRoleGateBlocksSaveAndDelete() {
        val prefsFlow = MutableStateFlow(
            UserUiPreferences(activeCompanyId = "comp_dijla", activePageRole = "SUB_MANAGER")
        )
        val vm = createVm(prefsFlow)
        waitUntil { vm.uiState.value.activeCompany?.id == "comp_dijla" }
        waitUntil { !vm.uiState.value.rolePermissions.canManageNocTopology }

        assertEquals("role", vm.saveRemoteDeviceMapping("node-a", mapping()))
        assertTrue(vm.remoteDeviceMappings.isEmpty())
        assertEquals("role", vm.deleteRemoteDeviceMapping("node-a"))
        vmStore.clear()
    }
}
