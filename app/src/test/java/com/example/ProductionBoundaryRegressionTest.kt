package com.example

import com.example.core.security.ProductionReadOnlyGuard as Guard
import com.example.noc.adapters.MikroTikBinaryApiChannel
import com.example.noc.adapters.RealSnmpClient
import com.example.noc.adapters.UdpPacketExchange
import com.example.noc.contracts.*
import com.example.noc.model.DeviceCredentialProfile
import com.example.noc.model.ManagementProtocol
import com.example.noc.transport.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class ProductionBoundaryRegressionTest {
    private val profile = DeviceCredentialProfile(
        "fixture", "company", "local", "10.0.0.1", 443, ManagementProtocol.ROUTEROS_REST, "reader", true
    )

    @Test fun requireSecureTypedProductionBroker() {
        assertTrue(Guard.allowsBroker("https://broker.invalid", false))
        assertFalse(Guard.allowsBroker("https://broker.invalid", true))
        assertFalse(Guard.allowsBroker("http://broker.invalid", false))
        assertFalse(Guard.allowsBroker("https://user@broker.invalid", false))
        assertTrue(Guard.allowsBroker("ws://127.0.0.1:9000", true))
    }

    @Test fun bindingRequiresExactScopeAndReadOnly() {
        fun matches(p: DeviceCredentialProfile) =
            Guard.matchesProfile(p, "company", "10.0.0.1", ManagementProtocol.ROUTEROS_REST, 443)
        assertTrue(matches(profile))
        assertFalse(matches(profile.copy(readOnlyEnforced = false)))
        assertFalse(matches(profile.copy(companyId = "other")))
        assertFalse(matches(profile.copy(host = "10.0.0.2")))
        assertFalse(matches(profile.copy(port = 80)))
        assertFalse(matches(profile.copy(protocol = ManagementProtocol.SSH)))
    }

    @Test fun binaryDenialWritesNoBytes() {
        val sink = ByteArrayOutputStream()
        for (words in listOf(listOf("/unknown/print"), listOf("/interface/print", "extra"), listOf("/login"))) {
            assertThrows(IllegalArgumentException::class.java) {
                MikroTikBinaryApiChannel.executeCommand(ByteArrayInputStream(byteArrayOf()), sink, words)
            }
        }
        assertEquals(0, sink.size())
        assertTrue(Guard.allowsBinaryRead("/ppp/active/print"))
    }

    @Test fun nonReadOnlyBinaryNeverConnects() = runBlocking {
        val kind = MikroTikProtocolKind.BINARY_API_8728
        val channel = MikroTikBinaryApiChannel(kind) { _, _, _ -> error("unexpected socket") }
        val handle = RouterOsCredentialHandle(profile.host, 8728, kind, "fixture", false)
        assertTrue(channel.collectFullTelemetry(handle, "fixture") is CompanyApiOutcome.Unauthorized)
    }

    @Test fun missingSnmpCredentialsNeverSend() = runBlocking {
        var count = 0
        val client = RealSnmpClient(udpExchange = UdpPacketExchange { _, _, _, _ -> count++; byteArrayOf() })
        val v2 = SnmpTargetSpec(profile.host, 161, SnmpVersion.V2C, "")
        val v3 = SnmpTargetSpec(profile.host, 161, SnmpVersion.V3_AUTH_PRIV, "missing")
        for (target in listOf(v2, v3)) {
            assertTrue(client.getOids(target, listOf("1.3.6.1")) is CompanyApiOutcome.Unconfigured)
            assertTrue(client.walkSubtree(target, "1.3.6.1") is CompanyApiOutcome.Unconfigured)
        }
        assertEquals(0, count)
        assertEquals(listOf(160, 161), (0..255).filter { Guard.allowsSnmpPdu(it.toByte()) })
    }

    @Test fun rejectAdditionalSshCommandsAndDeceptiveHosts() {
        assertTrue(Guard.requireReadOnlySshCommand("mca-status").isSuccess)
        assertTrue(Guard.requireReadOnlySshCommand("/interface print\nextra").isFailure)
        assertTrue(Guard.requireReadOnlySshCommand("extra; /interface print").isFailure)
        assertTrue(Guard.validateProductionDeviceTarget("10.0.0.1.invalid", false).isFailure)
        assertTrue(Guard.validateProductionDeviceTarget("user@host", true).isFailure)
    }

    @Test fun invalidRelayResourcesFailBeforeDispatch() = runBlocking {
        val client = RemoteOperationClient(ConfigurableRelayTransport(RelayEndpointConfig(enabled = false)))
        for (params in listOf(RemoteOperationParams.RouterOsRead("/unknown"),
            RemoteOperationParams.RouterOsRestRead("/rest/unknown"))) {
            val result = client.execute(RemoteOperationRequest(deviceId = "fixture", params = params,
                companyId = "company", siteId = "site"))
            assertTrue(result is RemoteOperationOutcome.InvalidRequest)
        }
    }
}
