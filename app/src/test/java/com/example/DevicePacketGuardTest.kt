package com.example

import com.example.core.security.ProductionReadOnlyGuard as Guard
import com.example.noc.adapters.RealSnmpClient
import com.example.noc.adapters.UdpPacketExchange
import com.example.noc.contracts.SnmpTargetSpec
import com.example.noc.contracts.SnmpVersion
import com.example.noc.transport.ConnectivityState
import com.example.noc.transport.DirectDeviceTransport
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DevicePacketGuardTest {
    @Test fun restrictVendorLoginFormsAndStatusPages() {
        assertTrue(Guard.allowsCpeRequest("POST", "/login.cgi", "username=test&password=fixture"))
        assertTrue(Guard.allowsCpeRequest("POST", "/login.gch", "username=test&password=fixture&sessionid=1&action=login"))
        assertFalse(Guard.allowsCpeRequest("POST", "/login.cgi", "username=test&password=fixture&extra=1"))
        assertFalse(Guard.allowsCpeRequest("POST", "/other", "password=fixture"))
        assertTrue(Guard.allowsCpeRequest("GET", "/goform/getWifi?random=123&modules=wifiBasicCfg", null))
        assertFalse(Guard.allowsCpeRequest("GET", "/goform/getStatus?random=1&extra=1", null))
        assertFalse(Guard.allowsCpeRequest("GET", "/start.ghtml", "extra=1"))
    }

    @Test fun packetAuthorizationIsScopedToOneExchange() = runBlocking {
        val target = SnmpTargetSpec("127.0.0.1", 161, SnmpVersion.V2C, "fixture")
        lateinit var captured: ByteArray
        val client = RealSnmpClient(maxRetries = 0, udpExchange = UdpPacketExchange { host, port, packet, _ ->
            captured = packet
            assertArrayEquals(packet, RealSnmpClient.authorizedPacket(host, port, packet))
            assertNull(RealSnmpClient.authorizedPacket(host, port + 1, packet))
            assertNull(RealSnmpClient.authorizedPacket(host, port, packet.copyOf()))
            packet[0] = 0
            assertNull(RealSnmpClient.authorizedPacket(host, port, packet))
            byteArrayOf()
        })
        client.getOids(target, listOf("1.3.6.1.2.1.1.1.0"))
        captured[0] = 0x30
        assertNull(RealSnmpClient.authorizedPacket(target.host, target.port, captured))
        assertEquals(ConnectivityState.UNSUPPORTED,
            DirectDeviceTransport().udpExchange(target.host, target.port, captured, 100).state)
    }
}
