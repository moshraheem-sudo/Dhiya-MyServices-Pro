package com.example.noc.transport

import com.example.core.security.ProductionReadOnlyGuard

import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.Base64

/**
 * Phase 7B maintained SSH client (mwiede JSch fork) behind ReadOnlySshExecutor.
 * - Host-key PINNING required: pinnedFingerprints[host] = SHA256 base64 (ssh-keygen format).
 *   Unknown/unpinned host -> AUTH_FAILED, nothing is trusted (TOFU only if caller pins after out-of-band check).
 * - Password supplied by caller from KeystoreCredentialVault-decrypted secret; never logged/stored here.
 * - Strictly read-only: ReadOnlyCommandPolicy enforced before connect.
 * - Cancellation disconnects session; output capped.
 */
class JSchReadOnlySshExecutor(
    private val pinnedFingerprints: Map<String, String> = emptyMap(),
    private val connectTimeoutMs: Int = 8000,
    private val execTimeoutMs: Int = 15000,
    private val maxOutputBytes: Int = 256 * 1024,
    /** Optional transport-backed socket provider: when set, the SSH TCP connection itself
     *  is opened through the selected [DeviceTransport] (7B.1), not a direct socket. */
    private val socketProvider: ((String, Int) -> java.net.Socket)? = null
) : ReadOnlySshExecutor {

    companion object {
        /** Phase 7B.2: executor whose SSH TCP connection is opened through [transport]. */
        fun fromTransport(
            transport: DeviceTransport,
            pinnedFingerprints: Map<String, String> = emptyMap(),
            connectTimeoutMs: Int = 8000,
            execTimeoutMs: Int = 15000
        ): JSchReadOnlySshExecutor = JSchReadOnlySshExecutor(
            pinnedFingerprints = pinnedFingerprints,
            connectTimeoutMs = connectTimeoutMs,
            execTimeoutMs = execTimeoutMs,
            socketProvider = { h, p -> TransportSockets.tcpConnector(transport)(h, p, false) }
        )

        fun sha256Fingerprint(hostKeyBlob: ByteArray): String =
            "SHA256:" + Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(hostKeyBlob)).trimEnd('=')
    }

    override suspend fun executeReadOnly(host: String, port: Int, username: String, command: String): ProbeOutcome =
        executeWithSecret(host, port, username, secret = "", command)

    suspend fun executeWithSecret(host: String, port: Int, username: String, secret: String, command: String): ProbeOutcome {
        ProductionReadOnlyGuard.requireReadOnlySshCommand(command).exceptionOrNull()?.let { guardError ->
            return ProbeOutcome.Failed(ConnectivityState.UNSUPPORTED, guardError.message ?: ReadOnlyCommandPolicy.denialReason(command), 0)
        }
        if (username.isBlank() || secret.isBlank()) {
            return ProbeOutcome.Failed(ConnectivityState.AUTH_FAILED, "SSH username/secret missing (supply from credential vault)", 0)
        }
        if (port !in 1..65535 || ProductionReadOnlyGuard.validateProductionDeviceTarget(host, true).isFailure)
            return ProbeOutcome.Failed(ConnectivityState.UNSUPPORTED, "SSH target denied", 0)
        val pinned = pinnedFingerprints[host.trim()]
            ?: return ProbeOutcome.Failed(ConnectivityState.AUTH_FAILED, "SSH host key not pinned for $host - pin out-of-band first", 0)
        val start = System.currentTimeMillis()
        var session: Session? = null
        return try {
            withContext(Dispatchers.IO) {
                val jsch = JSch()
                val s = jsch.getSession(username.trim(), host.trim(), port)
                session = s
                s.setPassword(secret)
                s.timeout = execTimeoutMs
                if (socketProvider != null) {
                    val provider = socketProvider
                    s.setSocketFactory(object : com.jcraft.jsch.SocketFactory {
                        override fun createSocket(h: String?, p: Int) = provider(h ?: host, p)
                        override fun getInputStream(socket: java.net.Socket) = socket.getInputStream()
                        override fun getOutputStream(socket: java.net.Socket) = socket.getOutputStream()
                    })
                }
                s.setConfig("StrictHostKeyChecking", "yes")
                s.setConfig("PreferredAuthentications", "password,keyboard-interactive")
                // Host-key verification via pinned fingerprint repository.
                var verified = false
                // mwiede JSch HostKeyRepository: check(host,key) 0=OK, else rejected. Fail closed on mismatch.
                s.hostKeyRepository = object : com.jcraft.jsch.HostKeyRepository {
                    override fun add(hk: com.jcraft.jsch.HostKey?, ui: com.jcraft.jsch.UserInfo?) {}
                    override fun check(host: String?, key: ByteArray?): Int {
                        if (key == null) return 1
                        val fp = sha256Fingerprint(key)
                        verified = fp.equals(pinned, ignoreCase = true) ||
                            fp.removePrefix("SHA256:").equals(pinned.removePrefix("SHA256:"), ignoreCase = true)
                        return if (verified) 0 else 2
                    }
                    override fun remove(host: String?, type: String?) {}
                    override fun remove(host: String?, type: String?, key: ByteArray?) {}
                    override fun getKnownHostsRepositoryID(): String = "pinned-only"
                    override fun getHostKey(): Array<com.jcraft.jsch.HostKey> = emptyArray()
                    override fun getHostKey(host: String?, type: String?): Array<com.jcraft.jsch.HostKey> = emptyArray()
                }
                currentCoroutineContext().ensureActive()
                s.connect(connectTimeoutMs)
                if (!verified) {
                    ProbeOutcome.Failed(ConnectivityState.AUTH_FAILED, "SSH host-key fingerprint mismatch for $host", System.currentTimeMillis() - start)
                } else {
                    val channel = s.openChannel("exec") as ChannelExec
                    channel.setCommand(command)
                    channel.setInputStream(null)
                    val out = ByteArrayOutputStream()
                    channel.setErrStream(out)
                    val inp = channel.inputStream
                    channel.connect(connectTimeoutMs)
                    val deadline = System.currentTimeMillis() + execTimeoutMs
                    val buf = ByteArray(8192)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        if (inp.available() > 0) {
                            val n = inp.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, minOf(n, maxOutputBytes - out.size()))
                            if (out.size() >= maxOutputBytes) break
                        }
                        if (channel.isClosed) {
                            if (inp.available() == 0) break
                        }
                        if (System.currentTimeMillis() > deadline) break
                        Thread.sleep(30)
                    }
                    channel.disconnect()
                    val text = out.toString(Charsets.UTF_8)
                    ProbeOutcome.UdpReplied(text.toByteArray(Charsets.UTF_8), System.currentTimeMillis() - start)
                }
            }
        } catch (e: JSchException) {
            val msg = e.localizedMessage ?: "ssh failed"
            val state = when {
                msg.contains("Auth fail", true) || msg.contains("authentication", true) -> ConnectivityState.AUTH_FAILED
                msg.contains("UnknownHostKey", true) || msg.contains("host key", true) -> ConnectivityState.AUTH_FAILED
                msg.contains("timeout", true) -> ConnectivityState.TIMEOUT
                else -> ConnectivityState.UNREACHABLE
            }
            ProbeOutcome.Failed(state, msg, System.currentTimeMillis() - start)
        } catch (e: UnknownHostException) {
            ProbeOutcome.Failed(ConnectivityState.UNREACHABLE, "Unknown host $host", System.currentTimeMillis() - start)
        } catch (e: SocketTimeoutException) {
            ProbeOutcome.Failed(ConnectivityState.TIMEOUT, "SSH connect timeout", System.currentTimeMillis() - start)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            ProbeOutcome.Failed(ConnectivityState.UNREACHABLE, e.localizedMessage ?: "ssh failed", System.currentTimeMillis() - start)
        } finally {
            runCatching { session?.disconnect() }
        }
    }
}
