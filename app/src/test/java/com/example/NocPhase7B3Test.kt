package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.noc.config.DeviceConfigValidation
import com.example.noc.contracts.CompanyApiOutcome
import com.example.noc.data.local.NocDatabase
import com.example.noc.engine.LiveNetworkProbeCoordinator
import com.example.noc.engine.SafeDiagnosticRunner
import com.example.noc.engine.TowerAutoArrange
import com.example.noc.model.DataFreshness
import com.example.noc.model.ManagementProtocol
import com.example.noc.model.NocDeviceRole
import com.example.noc.model.NocNode
import com.example.noc.model.NocNodeRole
import com.example.noc.model.NocSector
import com.example.noc.model.NocSite
import com.example.noc.model.SectorTechnology
import com.example.noc.model.TowerLevel
import com.example.noc.repository.PersistentNocRepository
import com.example.noc.transport.DeviceTransport
import com.example.noc.transport.DirectDeviceTransport
import com.example.noc.transport.HttpExchangeOutcome
import com.example.noc.transport.ProbeOutcome
import com.example.noc.transport.TransportKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Phase 7B.3 — configuration validation table, safe-diagnostic policy
 * (approval/allowlist/rate-limit/sanitize), SSH coordinator branch
 * (pin fail-closed; socket via transport), tower auto-arrange, pin persistence.
 * All targets are 127.0.0.1 fixtures or pure functions — no external network.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NocPhase7B3Test {

    private var db: NocDatabase? = null
    private val servers = mutableListOf<ServerSocket>()

    @After
    fun tearDown() {
        servers.forEach { runCatching { it.close() } }
        servers.clear()
        db?.close(); db = null
    }

    private class CountingTransport(val delegate: DeviceTransport) : DeviceTransport {
        val socketOpens = AtomicInteger(0); val tcpCalls = AtomicInteger(0)
        override val kind: TransportKind get() = delegate.kind
        override fun openSocket(host: String, port: Int, useTls: Boolean, timeoutMs: Int): Socket? {
            socketOpens.incrementAndGet(); return delegate.openSocket(host, port, useTls, timeoutMs)
        }
        override suspend fun tcpConnect(host: String, port: Int, timeoutMs: Int): ProbeOutcome {
            tcpCalls.incrementAndGet(); return delegate.tcpConnect(host, port, timeoutMs)
        }
        override suspend fun udpExchange(host: String, port: Int, payload: ByteArray, timeoutMs: Int): ProbeOutcome =
            delegate.udpExchange(host, port, payload, timeoutMs)
        override suspend fun httpGet(host: String, port: Int, path: String, useHttps: Boolean, headers: Map<String, String>, timeoutMs: Int): ProbeOutcome =
            delegate.httpGet(host, port, path, useHttps, headers, timeoutMs)
        override suspend fun httpExchange(host: String, port: Int, path: String, useHttps: Boolean, headers: Map<String, String>, basicAuth: String?, timeoutMs: Int): HttpExchangeOutcome? =
            delegate.httpExchange(host, port, path, useHttps, headers, basicAuth, timeoutMs)
    }

    private fun newRepo(): PersistentNocRepository {
        val context: Context = ApplicationProvider.getApplicationContext()
        val database = Room.inMemoryDatabaseBuilder(context, NocDatabase::class.java)
            .allowMainThreadQueries().build()
        db = database
        return PersistentNocRepository(database.nocDao(), database)
    }

    // ---------- 1. Configuration validation table (recovered original rules) ----------
    @Test fun validationTable() {
        // Host classification
        assertEquals(DeviceConfigValidation.HostClass.LOOPBACK, DeviceConfigValidation.classifyHost("127.0.0.1"))
        assertEquals(DeviceConfigValidation.HostClass.PRIVATE_LAN, DeviceConfigValidation.classifyHost("192.168.88.1"))
        assertEquals(DeviceConfigValidation.HostClass.PRIVATE_LAN, DeviceConfigValidation.classifyHost("10.250.0.1"))
        assertEquals(DeviceConfigValidation.HostClass.PUBLIC, DeviceConfigValidation.classifyHost("8.8.8.8"))
        assertEquals(DeviceConfigValidation.HostClass.HOSTNAME, DeviceConfigValidation.classifyHost("core1.example.com"))
        assertEquals(DeviceConfigValidation.HostClass.INVALID, DeviceConfigValidation.classifyHost("999.1.1.1"))
        assertEquals(DeviceConfigValidation.HostClass.INVALID, DeviceConfigValidation.classifyHost(""))

        // Node input: name required, public host flagged, vendor required
        assertFalse(DeviceConfigValidation.validateNodeInput("", "192.168.1.1", "MikroTik").isValid)
        assertFalse(DeviceConfigValidation.validateNodeInput("Core", "8.8.8.8", "MikroTik").isValid)
        assertTrue(DeviceConfigValidation.validateNodeInput("Core", "192.168.1.1", "MikroTik").isValid)

        // Credential: RouterOS API plain with defaults is valid
        assertTrue(
            DeviceConfigValidation.validateCredentialInput(
                host = "192.168.88.1", port = 8728, protocol = ManagementProtocol.ROUTEROS_API_PLAIN,
                username = "noc_ro", secretPresent = true
            ).isValid
        )
        // Unusual port for protocol is rejected (fail closed)
        val badPort = DeviceConfigValidation.validateCredentialInput(
            host = "192.168.88.1", port = 9999, protocol = ManagementProtocol.ROUTEROS_API_PLAIN,
            username = "noc_ro", secretPresent = true
        )
        assertEquals("PORT_UNUSUAL", badPort.errorFor("port")?.code)
        // Missing username / secret
        assertEquals(
            "USERNAME_REQUIRED",
            DeviceConfigValidation.validateCredentialInput("192.168.1.1", 8728, ManagementProtocol.ROUTEROS_API_PLAIN, "", true).errorFor("username")?.code
        )
        assertEquals(
            "SECRET_REQUIRED",
            DeviceConfigValidation.validateCredentialInput("192.168.1.1", 8728, ManagementProtocol.ROUTEROS_API_PLAIN, "u", false).errorFor("secret")?.code
        )
        // SSH requires an out-of-band host-key pin
        assertEquals(
            "SSH_PIN_REQUIRED",
            DeviceConfigValidation.validateCredentialInput("192.168.1.1", 22, ManagementProtocol.SSH, "u", true).errorFor("sshPin")?.code
        )
        assertTrue(
            DeviceConfigValidation.validateCredentialInput(
                "192.168.1.1", 22, ManagementProtocol.SSH, "u", true,
                sshHostKeyPin = "SHA256:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
            ).isValid
        )
        // SNMPv3 AES privacy requires a passphrase (secret errors include the priv-specific code)
        val v3 = DeviceConfigValidation.validateCredentialInput(
            "192.168.1.1", 161, ManagementProtocol.SNMPV3, "u3", false, snmpPrivProtocol = "AES"
        )
        assertTrue(v3.errors.any { it.code == "SNMPV3_PRIV_SECRET" })
        // Tower/sector numeric rules
        assertTrue(DeviceConfigValidation.validateAzimuth(270).isValid)
        assertFalse(DeviceConfigValidation.validateAzimuth(360).isValid)
        assertTrue(DeviceConfigValidation.validateFrequencyMhz(5800).isValid)
        assertFalse(DeviceConfigValidation.validateFrequencyMhz(900).isValid)
        assertTrue(DeviceConfigValidation.validateChannelWidthMhz(40).isValid)
        assertFalse(DeviceConfigValidation.validateChannelWidthMhz(33).isValid)
        assertTrue(DeviceConfigValidation.isValidMac("AA:BB:CC:DD:EE:FF"))
        assertFalse(DeviceConfigValidation.isValidMac("AA:BB:CC"))
        // Recovered default ports
        assertEquals(8728, DeviceConfigValidation.defaultPort(ManagementProtocol.ROUTEROS_API_PLAIN))
        assertEquals(8729, DeviceConfigValidation.defaultPort(ManagementProtocol.ROUTEROS_API_TLS))
        assertEquals(161, DeviceConfigValidation.defaultPort(ManagementProtocol.SNMPV2C))
        assertEquals(22, DeviceConfigValidation.defaultPort(ManagementProtocol.SSH))
    }

    // ---------- 2. Safe diagnostic policy: approval, allowlist, rate limit, sanitize ----------
    @Test fun safeDiagnosticPolicy() = runBlocking {
        val runner = SafeDiagnosticRunner(transport = DirectDeviceTransport(), minIntervalMs = 10_000)
        val target = SafeDiagnosticRunner.Target("192.168.88.1", 8728, ManagementProtocol.ROUTEROS_API_PLAIN, "u", "s3cr3t-value")

        // Not approved -> nothing sent, blocked.
        val denied = runner.run(target, approved = false)
        assertFalse(denied.allowed)
        assertTrue(denied.steps.any { it.status == SafeDiagnosticRunner.StepStatus.BLOCKED })

        // Public IP not in allowlist -> blocked before any traffic.
        val pub = runner.run(target.copy(host = "8.8.8.8"), approved = true)
        assertFalse(pub.allowed)
        // Same public host explicitly allowlisted -> allowed (TCP will fail fast to closed diag).
        runner.setAllowlist(setOf("8.8.8.8"))
        assertTrue(runner.isAllowed("8.8.8.8"))
        runner.setAllowlist(emptySet())
        assertFalse(runner.isAllowed("8.8.8.8"))
        assertTrue(runner.isAllowed("10.0.0.5")) // private auto-allowed semantics ≠ traffic allowed without approval (checked above)

        // Rate limit: second approved run to same host within window is blocked.
        val closedPort = ServerSocket(0).use { it.localPort }
        val first = runner.run(SafeDiagnosticRunner.Target("127.0.0.1", closedPort, ManagementProtocol.SSH), approved = true)
        assertTrue(first.allowed)
        val second = runner.run(SafeDiagnosticRunner.Target("127.0.0.1", closedPort, ManagementProtocol.SSH), approved = true)
        assertFalse(second.allowed)
        assertEquals("rate-limit", second.steps.firstOrNull()?.name)

        // Sanitization: secrets and key=value secrets never survive rendering.
        val dirty = "login failed password=hunter2 token: abc community = public s3cr3t-value"
        val clean = runner.sanitize("login failed password=hunter2 token: abc, s3cr3t-value", "s3cr3t-value")
        assertFalse(clean.contains("hunter2"))
        assertFalse(clean.contains("abc"))
        assertFalse(clean.contains("s3cr3t-value"))
        assertFalse(dirty.isEmpty()) // (documentation only)
    }

    // ---------- 3. Safe diagnostic against RouterOS fixture (binary, loopback) ----------
    @Test fun safeDiagnosticRouterOsFixture() = runBlocking {
        val server = startRouterOsFixture()
        val counting = CountingTransport(DirectDeviceTransport())
        val runner = SafeDiagnosticRunner(transport = counting, minIntervalMs = 0)
        val report = runner.run(
            SafeDiagnosticRunner.Target("127.0.0.1", server.localPort, ManagementProtocol.ROUTEROS_API_PLAIN, "noc_ro", "secret"),
            approved = true
        )
        assertTrue("report must be allowed: ${report.render()}", report.allowed)
        assertTrue("TCP must be probed via transport", counting.tcpCalls.get() >= 1)
        assertTrue("binary data socket must flow via transport", counting.socketOpens.get() >= 1)
        assertTrue("identity read must succeed: ${report.render()}", report.steps.any { it.status == SafeDiagnosticRunner.StepStatus.OK })
        assertFalse("secret must never appear in rendered report", report.render().contains("secret"))
    }

    private fun startRouterOsFixture(): ServerSocket {
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        servers.add(server)
        fun writeLen(out: java.io.OutputStream, len: Int) {
            if (len < 0x80) out.write(len)
            else { out.write((len shr 8) or 0x80); out.write(len and 0xFF) }
        }
        fun writeSentence(out: java.io.OutputStream, words: List<String>) {
            words.forEach { val b = it.toByteArray(Charsets.UTF_8); writeLen(out, b.size); out.write(b) }
            out.write(0); out.flush()
        }
        fun readSentence(inp: java.io.InputStream): List<String> {
            val words = mutableListOf<String>()
            while (true) {
                val first = inp.read(); if (first < 0) return words
                val len = when {
                    first and 0x80 == 0 -> first
                    first and 0xC0 == 0x80 -> ((first and 0x3F) shl 8) or inp.read()
                    else -> ((first and 0x3F) shl 12) or (inp.read() shl 8) or inp.read()
                }
                if (len <= 0) break
                val buf = ByteArray(len); var off = 0
                while (off < len) { val n = inp.read(buf, off, len - off); if (n < 0) break; off += n }
                words += buf.toString(Charsets.UTF_8)
            }
            return words
        }
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val sock = try { server.accept() } catch (e: Exception) { break }
                thread(isDaemon = true) {
                    try {
                        sock.use {
                            val inp = it.getInputStream(); val out = it.getOutputStream()
                            while (true) {
                                val words = readSentence(inp)
                                if (words.isEmpty()) break
                                when (words.firstOrNull()) {
                                    "/login" -> writeSentence(out, listOf("!done", "=ret=0102030405060708090a0b0c0d0e0f10"))
                                    "/system/identity/print" -> { writeSentence(out, listOf("!re", "=name=RB-7B3")); writeSentence(out, listOf("!done")) }
                                    else -> writeSentence(out, listOf("!done"))
                                }
                            }
                        }
                    } catch (_: Exception) { }
                }
            }
        }
        return server
    }

    // ---------- 4. Coordinator SSH branch: pin fail-closed; pinned opens socket via transport ----------
    @Test fun coordinatorSshPinGateAndTransport() = runBlocking {
        val repo = newRepo()
        val cid = "comp7b3ssh"
        repo.saveSite(NocSite("s7b3", cid, "Tower 7B3", "T7B3", "Karrada"))
        val closedPort = ServerSocket(0).use { it.localPort }

        // (a) No pin -> fail closed BEFORE any socket: DEGRADED + pin-missing summary, zero socket opens.
        repo.saveNode(
            NocNode(
                "nSshNoPin", cid, "s7b3", name = "SshRouter", role = NocNodeRole.CORE_ROUTER,
                vendor = "MikroTik", firmwareVersion = "7.15", ipAddress = "127.0.0.1",
                managementProtocol = ManagementProtocol.SSH, freshness = DataFreshness.MEASURED
            )
        )
        repo.saveCredentialProfile(
            id = "credNoPin", companyId = cid, label = "SSH no pin",
            host = "127.0.0.1", port = closedPort, protocol = ManagementProtocol.SSH,
            username = "noc_ro", plaintextSecret = "secret", sshHostKeyPin = ""
        )
        val countingNoPin = CountingTransport(DirectDeviceTransport())
        val coordNoPin = LiveNetworkProbeCoordinator(repo, countingNoPin, routeVerified = { true })
        val resNoPin = coordNoPin.triggerCoordinatorSweep(cid)
        assertTrue("sweep completes (fail-closed is not a crash): $resNoPin", resNoPin.isSuccess)
        assertEquals("no socket may be opened without a pin", 0, countingNoPin.socketOpens.get())
        val nodeNoPin = awaitNodeState(repo, "nSshNoPin", "DEGRADED")
        assertEquals("DEGRADED", nodeNoPin?.state?.name)
        assertEquals("no TCP gate may run before the pin check", 0, countingNoPin.tcpCalls.get())

        // (b) Pin present + listening TCP fixture -> gate passes, SSH attempted through transport socket provider.
        val listener = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        servers.add(listener)
        thread(isDaemon = true) {
            while (!listener.isClosed) {
                try { listener.accept().close() } catch (e: Exception) { break }
            }
        }
        repo.saveNode(
            NocNode(
                "nSshPin", cid, "s7b3", name = "SshRouter2", role = NocNodeRole.CORE_ROUTER,
                vendor = "MikroTik", firmwareVersion = "7.15", ipAddress = "127.0.0.1",
                managementProtocol = ManagementProtocol.SSH, freshness = DataFreshness.MEASURED
            )
        )
        repo.saveCredentialProfile(
            id = "credPin", companyId = cid, label = "SSH pinned",
            host = "127.0.0.1", port = listener.localPort, protocol = ManagementProtocol.SSH,
            username = "noc_ro", plaintextSecret = "secret",
            sshHostKeyPin = "SHA256:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
        )
        val countingPin = CountingTransport(DirectDeviceTransport())
        val coordPin = LiveNetworkProbeCoordinator(repo, countingPin, routeVerified = { true })
        val resPin = coordPin.triggerCoordinatorSweep(cid)
        assertTrue("sweep completes: $resPin", resPin.isSuccess)
        assertTrue("SSH socket must open via transport provider", countingPin.socketOpens.get() >= 1)
        // Plain-TCP fixture cannot complete SSH: node must not claim SSH-sourced measured telemetry.
        val nodePin = repo.observeLiveSnapshot().first().nodes.first { it.id == "nSshPin" }
        assertFalse("failed SSH handshake must not be reported as SSH measurement", nodePin.telemetrySource.name == "SSH_RO")
    }

    /** Room flows may emit a pre-sweep value first; await the persisted state with a deadline. */
    private suspend fun awaitNodeState(repo: PersistentNocRepository, nodeId: String, state: String): NocNode? {
        var found: NocNode? = null
        try {
            kotlinx.coroutines.withTimeout(8000) {
                repo.observeLiveSnapshot().first { snap ->
                    found = snap.nodes.firstOrNull { it.id == nodeId }
                    found?.state?.name == state
                }.let { found = it.nodes.firstOrNull { n -> n.id == nodeId } }
            }
        } catch (_: Exception) { }
        return found
    }

    // ---------- 5. Tower auto-arrange (shape/role/levels/azimuth spread) ----------
    @Test fun towerAutoArrange() {
        val cid = "comp7b3"
        val levels = listOf(
            TowerLevel("lTop", cid, "sA", 3, "Links", 30.0),
            TowerLevel("lMid", cid, "sA", 2, "Sectors", 20.0),
            TowerLevel("lBot", cid, "sA", 1, "Cabinet", 5.0)
        )
        fun node(id: String, name: String, role: NocNodeRole, sector: String? = null, parent: String? = null) =
            NocNode(id, cid, "sA", name = name, role = role, vendor = "MikroTik", firmwareVersion = "7.15", ipAddress = "192.168.88.5", sectorId = sector, parentNodeId = parent)
        val nodes = listOf(
            node("nCore", "RB4011 Core", NocNodeRole.CORE_ROUTER),
            node("nAp1", "Sector A1", NocNodeRole.ACCESS_POINT, sector = "sec1"),
            node("nAp2", "Sector A2", NocNodeRole.ACCESS_POINT, sector = "sec2"),
            node("nBh", "Backhaul to Hub", NocNodeRole.CPE_ONT),
            node("nSw", "CRS Switch", NocNodeRole.SWITCH)
        )
        val sectors = listOf(
            NocSector("sec1", cid, "sA", "North", azimuthDeg = 10, frequencyMhz = 5800, channelWidthMhz = 40, technology = SectorTechnology.WIRELESS_SECTOR),
            NocSector("sec2", cid, "sA", "South", azimuthDeg = 190, frequencyMhz = 5800, channelWidthMhz = 40, technology = SectorTechnology.WIRELESS_SECTOR)
        )
        val placements = TowerAutoArrange.arrange(cid, "sA", nodes, sectors, levels)
        assertEquals(5, placements.size)
        val byNode = placements.associateBy { it.nodeId }
        assertEquals(NocDeviceRole.ROUTER, byNode["nCore"]?.role)
        assertEquals("lBot", byNode["nCore"]?.levelId)           // routers in cabinet (bottom)
        assertEquals(NocDeviceRole.SECTOR_AP, byNode["nAp1"]?.role)
        assertEquals("lMid", byNode["nAp1"]?.levelId)            // sectors on middle ring
        assertEquals(10, byNode["nAp1"]?.azimuthDeg)             // sector azimuth preserved
        assertEquals(190, byNode["nAp2"]?.azimuthDeg)
        assertEquals(NocDeviceRole.BACKHAUL_LINK, byNode["nBh"]?.role)
        assertEquals("lTop", byNode["nBh"]?.levelId)             // links on top
        assertEquals(NocDeviceRole.SWITCH, byNode["nSw"]?.role)
        assertEquals("lBot", byNode["nSw"]?.levelId)
        // Idempotent skip: already-placed nodes are not re-placed.
        val again = TowerAutoArrange.arrange(cid, "sA", nodes, sectors, levels, alreadyPlacedNodeIds = setOf("nCore", "nAp1"))
        assertEquals(3, again.size)
        assertTrue(again.none { it.nodeId == "nCore" })
    }

    // ---------- 6. SSH pin persistence round-trip (Room v4 migration column) ----------
    @Test fun sshPinPersistenceRoundTrip() = runBlocking {
        val repo = newRepo()
        val cid = "comp7b3pin"
        val pin = "SHA256:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
        repo.saveCredentialProfile(
            id = "credPinRt", companyId = cid, label = "SSH pinned",
            host = "192.168.88.9", port = 22, protocol = ManagementProtocol.SSH,
            username = "noc_ro", plaintextSecret = "secret", sshHostKeyPin = pin
        )
        val snap1 = repo.observeLiveSnapshot().first()
        val loaded = snap1.credentialProfiles.first { it.id == "credPinRt" }
        assertEquals(pin, loaded.sshHostKeyPin)
        assertTrue(loaded.hasStoredSecret)
        // Re-saving with a blank secret keeps the stored secret and preserves the existing pin.
        repo.saveCredentialProfile(
            id = "credPinRt", companyId = cid, label = "SSH pinned (edited)",
            host = "192.168.88.9", port = 22, protocol = ManagementProtocol.SSH,
            username = "noc_ro", plaintextSecret = "", sshHostKeyPin = ""
        )
        val snap2 = repo.observeLiveSnapshot().first()
        val reloaded = snap2.credentialProfiles.first { it.id == "credPinRt" }
        assertEquals("blank pin on edit must preserve stored pin", pin, reloaded.sshHostKeyPin)
        assertTrue(reloaded.hasStoredSecret)
    }
}
