package com.example

import com.example.data.model.Subscriber
import com.example.noc.transport.ConnectivityState
import com.example.noc.transport.DeviceAddressPolicy
import com.example.noc.transport.DisabledRelayTransport
import com.example.noc.transport.DirectDeviceTransport
import com.example.noc.transport.HttpRelayDeviceTransport
import com.example.noc.transport.LoopbackRelayTransport
import com.example.noc.transport.OutageAssessment
import com.example.noc.transport.ProbeOutcome
import com.example.noc.transport.ReadOnlyCommandPolicy
import com.example.noc.transport.RoutingDeviceTransport
import com.example.noc.transport.TransportKind
import com.example.noc.transport.UnavailableSshExecutor
import com.example.noc.transport.WsRelayDeviceTransport
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NocPhase7ATest {

    @Test fun privateV4Detection() {
        assertTrue(DeviceAddressPolicy.isPrivateV4("10.15.1.2"))
        assertTrue(DeviceAddressPolicy.isPrivateV4("192.168.1.10"))
        assertTrue(DeviceAddressPolicy.isPrivateV4("172.16.0.5"))
        assertTrue(DeviceAddressPolicy.isPrivateV4("100.64.0.10"))
        assertFalse(DeviceAddressPolicy.isPrivateV4("8.8.8.8"))
        assertFalse(DeviceAddressPolicy.isPrivateV4("172.32.0.1"))
        assertFalse(DeviceAddressPolicy.isPrivateV4("999.1.1.1"))
        assertTrue(DeviceAddressPolicy.isLoopback("127.0.0.1"))
    }

    @Test fun timeoutAndAuthAreNeverOutages() {
        assertFalse(OutageAssessment.assess(ConnectivityState.TIMEOUT, 5, true).isPhysicalOutageConfirmed)
        assertFalse(OutageAssessment.assess(ConnectivityState.AUTH_FAILED, 5, true).isPhysicalOutageConfirmed)
        assertFalse(OutageAssessment.assess(ConnectivityState.UNSUPPORTED, 5, true).isPhysicalOutageConfirmed)
        assertFalse(OutageAssessment.assess(ConnectivityState.STALE, 5, true).isPhysicalOutageConfirmed)
        assertFalse(OutageAssessment.assess(ConnectivityState.CACHED, 5, true).isPhysicalOutageConfirmed)
        assertFalse(OutageAssessment.assess(ConnectivityState.UNMEASURED, 5, true).isPhysicalOutageConfirmed)
        assertFalse(OutageAssessment.assess(ConnectivityState.UNREACHABLE, 1, true).isPhysicalOutageConfirmed)
        assertFalse(OutageAssessment.assess(ConnectivityState.UNREACHABLE, 3, false).isPhysicalOutageConfirmed)
        // 7B.1: repetition alone never confirms; corroboration required.
        assertFalse(OutageAssessment.assess(ConnectivityState.UNREACHABLE, 9, true).isPhysicalOutageConfirmed)
        assertTrue(OutageAssessment.assess(ConnectivityState.UNREACHABLE, 2, true, corroboratedByParentOrAgent = true).isPhysicalOutageConfirmed)
    }

    @Test fun disabledAndUnconfiguredRelaysFailClosed() = runTest {
        val d = DisabledRelayTransport()
        assertEquals(TransportKind.DISABLED, d.kind)
        assertEquals(ConnectivityState.UNSUPPORTED, d.tcpConnect("10.0.0.1", 8728).state)

        val http = HttpRelayDeviceTransport(baseUrl = null)
        assertEquals(ConnectivityState.UNSUPPORTED, http.tcpConnect("10.0.0.1", 8728).state)
        assertEquals(ConnectivityState.UNSUPPORTED, http.udpExchange("10.0.0.1", 161, byteArrayOf(1)).state)

        val ws = WsRelayDeviceTransport()
        assertEquals(ConnectivityState.UNSUPPORTED, ws.tcpConnect("10.0.0.1", 22).state)
    }

    @Test fun loopbackFixtureReplies() = runTest {
        val relay = LoopbackRelayTransport(
            udpHandlers = mapOf("127.0.0.1:161" to { req -> byteArrayOf(0x30, req.size.toByte()) })
        )
        val out = relay.udpExchange("127.0.0.1", 161, byteArrayOf(1, 2, 3))
        assertTrue(out is ProbeOutcome.UdpReplied)
        assertEquals(ConnectivityState.MEASURED, out.state)
        assertEquals(ConnectivityState.UNREACHABLE, relay.tcpConnect("127.0.0.1", 9999).state)
    }

    @Test fun routingOffLanDisabledRelayStaysUnsupportedNotOutage() = runTest {
        val routing = RoutingDeviceTransport(
            direct = DirectDeviceTransport(),
            relay = DisabledRelayTransport(),
            isOnTargetLan = { false }
        )
        val out = routing.tcpConnect("10.15.1.2", 8728)
        assertEquals(ConnectivityState.UNSUPPORTED, out.state)
        assertFalse(OutageAssessment.assess(out.state, 3, true).isPhysicalOutageConfirmed)
    }

    @Test fun directBlocksPublicCleartext() = runTest {
        val out = DirectDeviceTransport().tcpConnect("8.8.8.8", 8728, timeoutMs = 300)
        assertEquals(ConnectivityState.UNSUPPORTED, out.state)
    }

    @Test fun sshReadOnlyPolicy() {
        assertTrue(ReadOnlyCommandPolicy.isAllowed("/interface print"))
        assertTrue(ReadOnlyCommandPolicy.isAllowed("/system resource print"))
        assertTrue(ReadOnlyCommandPolicy.isAllowed("/interface wireless registration-table print"))
        assertFalse(ReadOnlyCommandPolicy.isAllowed("/system reboot"))
        assertFalse(ReadOnlyCommandPolicy.isAllowed("/interface wireless registration-table remove .id=*1"))
        assertFalse(ReadOnlyCommandPolicy.isAllowed("/ip address set 0 address=1.2.3.4"))
        assertFalse(ReadOnlyCommandPolicy.isAllowed(""))
    }

    @Test fun unavailableSshSendsNothingAndStaysUnsupported() = runTest {
        val out = UnavailableSshExecutor().executeReadOnly("10.0.0.1", 22, "admin", "/interface print")
        assertEquals(ConnectivityState.UNSUPPORTED, out.state)
        val denied = UnavailableSshExecutor().executeReadOnly("10.0.0.1", 22, "admin", "/system reboot")
        assertEquals(ConnectivityState.UNSUPPORTED, denied.state)
    }

    @Test fun subscriberPasswordNeverSerializedToFirestore() {
        val sub = Subscriber(id = "s1", userId = "u1", companyId = "c1", username = "u", password = "secret123")
        val map = sub.toCreateMap()
        assertFalse(map.containsKey("password"))
        assertFalse(map.values.any { it.toString().contains("secret123") })
    }

}
