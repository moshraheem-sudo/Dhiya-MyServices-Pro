package com.example

import com.example.core.security.ProductionReadOnlyGuard
import com.example.noc.adapters.MikroTikRestTransportChannel
import org.junit.Assert.*
import org.junit.Test

class RouterReadBoundaryTest {
    @Test fun restrictTargetsAndResources() {
        fun allowed(host: String, path: String = "/rest/ppp/active", ro: Boolean = true) =
            ProductionReadOnlyGuard.allowsRouterOsGet(host, "http", 80, path, ro)
        assertTrue(allowed("10.0.0.1"))
        assertFalse(allowed("10.0.0.1", ro = false))
        assertFalse(allowed("10.0.0.1", "/rest/ppp/active?extra"))
        assertFalse(allowed("10.0.0.1.example.org"))
        assertFalse(allowed("10.0.0.1@example.org"))
        assertFalse(allowed("203.0.113.1"))
    }

    @Test fun distinguishEmptyInvalidAndMeasuredSessions() {
        fun parse(body: String) = MikroTikRestTransportChannel.parseRestPppActive(body, "10.0.0.1")
        assertNull(parse("{}"))
        assertNull(parse("[{}]"))
        assertTrue(parse("[]")!!.isEmpty())
        val session = parse("""[{".id":"*1","name":"fixture","uptime":"2m"}]""")!!.single()
        assertEquals("fixture", session.username)
        assertEquals(120L, session.uptimeSeconds)
    }
}
