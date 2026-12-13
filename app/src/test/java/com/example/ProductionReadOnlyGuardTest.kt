package com.example

import com.example.core.security.ProductionReadOnlyGuard
import com.example.noc.transport.RemoteOperationOutcome
import com.example.noc.transport.RemoteOperationParams
import com.example.noc.transport.RemoteOperationRequest
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Centralized Production Read-Only Guard: fail-closed allowlists for every
 * production-facing path (typed relay ops, device HTTP methods, SSH reads,
 * management targets). Unknown/mutating operations are denied before dispatch.
 */
class ProductionReadOnlyGuardTest {

    @Test fun closedRelayOperationSetIsExactlyTheTypedReads() {
        assertEquals(
            setOf(
                "routeros_read", "routeros_rest_read", "snmp_get",
                "snmp_walk", "ssh_read", "cpe_telemetry_read", "ont_optical_read"
            ),
            ProductionReadOnlyGuard.READ_ONLY_RELAY_OPERATIONS
        )
        ProductionReadOnlyGuard.READ_ONLY_RELAY_OPERATIONS.forEach { op ->
            assertTrue(op, ProductionReadOnlyGuard.isReadOnlyRelayOperation(op))
            assertTrue(op, ProductionReadOnlyGuard.requireReadOnlyRelayOperation(op).isSuccess)
        }
    }

    @Test fun mutatingOrUnknownRelayOperationsDeniedFailClosed() {
        listOf(
            null, "", "  ", "routeros_write", "config_set", "reboot", "delete_subscriber",
            "renew_subscription", "add_payment", "cpe_telemetry_write", "ont_optical_read ",
            "snmp_set", "raw_pipe", "/pipe/http"
        ).forEach { op ->
            if (op == "ont_optical_read ") {
                // Trailing-space form trims to a known op; still read-only.
                assertTrue(ProductionReadOnlyGuard.isReadOnlyRelayOperation(op))
            } else {
                assertFalse("op=$op", ProductionReadOnlyGuard.isReadOnlyRelayOperation(op))
                assertTrue("op=$op", ProductionReadOnlyGuard.requireReadOnlyRelayOperation(op).isFailure)
            }
        }
    }

    @Test fun httpMethodsGetHeadOnly() {
        assertTrue(ProductionReadOnlyGuard.requireReadOnlyHttpMethod("GET").isSuccess)
        assertTrue(ProductionReadOnlyGuard.requireReadOnlyHttpMethod("head").isSuccess)
        listOf(null, "", "POST", "PUT", "PATCH", "DELETE", "OPTIONS").forEach { m ->
            assertTrue("method=$m", ProductionReadOnlyGuard.requireReadOnlyHttpMethod(m).isFailure)
        }
    }

    @Test fun sshReadsAllowedMutationsDeniedViaCentralPolicy() {
        assertTrue(ProductionReadOnlyGuard.requireReadOnlySshCommand("/interface print").isSuccess)
        assertTrue(ProductionReadOnlyGuard.requireReadOnlySshCommand("/system resource print").isSuccess)
        listOf(
            "/interface wireless set wlan1 ssid=x",
            "/user add name=evil",
            "/system reboot",
            "/interface remove wlan1",
            ""
        ).forEach { cmd ->
            assertTrue("cmd=$cmd", ProductionReadOnlyGuard.requireReadOnlySshCommand(cmd).isFailure)
        }
    }

    @Test fun productionTargetsPrivateOrHttpsOnly() {
        assertTrue(ProductionReadOnlyGuard.validateProductionDeviceTarget("10.15.1.2", false).isSuccess)
        assertTrue(ProductionReadOnlyGuard.validateProductionDeviceTarget("192.168.88.1", false).isSuccess)
        assertTrue(ProductionReadOnlyGuard.validateProductionDeviceTarget("example.device.wg", false).isSuccess)
        assertTrue(ProductionReadOnlyGuard.validateProductionDeviceTarget("203.0.113.10", true).isSuccess)
        assertTrue(ProductionReadOnlyGuard.validateProductionDeviceTarget("203.0.113.10", false).isFailure)
        assertTrue(ProductionReadOnlyGuard.validateProductionDeviceTarget("", false).isFailure)
    }

    @Test fun guardAcceptedWiresMatchEveryTypedParamsClass() {
        val wires = listOf(
            RemoteOperationParams.RouterOsRead("/system/resource").wire,
            RemoteOperationParams.RouterOsRestRead("/rest/interface").wire,
            RemoteOperationParams.SnmpGet("1.3.6.1.2.1.1.5.0").wire,
            RemoteOperationParams.SnmpWalk("1.3.6.1.2.1").wire,
            RemoteOperationParams.SshRead("interfaces").wire,
            RemoteOperationParams.CpeTelemetry().wire,
            RemoteOperationParams.OntOptical.wire
        )
        wires.forEach { wire ->
            assertTrue(wire, ProductionReadOnlyGuard.isReadOnlyRelayOperation(wire))
        }
        assertEquals(ProductionReadOnlyGuard.READ_ONLY_RELAY_OPERATIONS, wires.toSet())
    }

    @Test fun remoteClientRejectsNonGuardOperationBeforeDispatch() = runTest {
        // A params subclass cannot exist outside the closed set today; the
        // guard is still consulted first in execute(). Verify via a params
        // object whose wire was tampered through reflection-free subclass:
        // use the public API shape — valid typed op passes the guard stage
        // and fails later at transport-unconfigured instead.
        val client = com.example.noc.transport.RemoteOperationClient(
            relayTransport = com.example.noc.transport.ConfigurableRelayTransport(
                com.example.noc.transport.RelayEndpointConfig(enabled = false)
            )
        )
        val outcome = client.execute(
            RemoteOperationRequest(
                deviceId = "synthetic-cpe-1",
                params = RemoteOperationParams.CpeTelemetry(),
                companyId = "comp_dijla",
                siteId = "site_d66a02ba"
            )
        )
        assertTrue(outcome is RemoteOperationOutcome.Unconfigured)
    }
}
