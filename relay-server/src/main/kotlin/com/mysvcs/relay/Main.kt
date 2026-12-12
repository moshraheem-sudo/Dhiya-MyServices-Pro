package com.mysvcs.relay

import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.CountDownLatch

/**
 * Standalone relay broker entry point (lab/development).
 *
 * Usage:
 *   relay-server [--host 127.0.0.1] [--port 8765]
 *                [--admin-token <token> | env RELAY_ADMIN_TOKEN]
 *                [--token-ttl-hours 24] [--stale-seconds 90]
 *                [--max-channels 16] [--channel-idle-seconds 120]
 *                [--audit-file relay-audit.log]
 *                [--tls-p12 cert.p12] [--tls-pass-env RELAY_TLS_PASS]
 *                [--insecure-lab-tls-to-devices]
 *
 * Enrollment (admin token):
 *   curl -X POST localhost:8765/admin/enroll -H "Authorization: Bearer $ADMIN" \
 *     -d '{"companyId":"lab-co","label":"field-gw","devices":[{"host":"192.168.88.1","port":8728,"proto":"tcp"},{"host":"192.168.88.1","port":161,"proto":"udp"},{"host":"192.168.88.1","port":80,"proto":"http"}]}'
 */
fun main(args: Array<String>) {
    val opts = parseArgs(args)
    val adminToken = opts["admin-token"] ?: System.getenv("RELAY_ADMIN_TOKEN")
        ?: ByteArray(24).also { SecureRandom().nextBytes(it) }.let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
        .also { println("RELAY_ADMIN_TOKEN not supplied; generated one-time admin token: $it") }

    val httpPort = (opts["port"] ?: "8765").toIntOrNull() ?: 8765
    val config = BrokerConfig(
        bindHost = opts["host"] ?: "127.0.0.1",
        port = httpPort,
        // WebSocket mux lives on its own raw-socket port: --ws-port or httpPort+1.
        wsPort = (opts["ws-port"] ?: (httpPort + 1).toString()).toIntOrNull() ?: (httpPort + 1),
        adminToken = adminToken,
        tokenTtlMs = ((opts["token-ttl-hours"] ?: "24").toDoubleOrNull() ?: 24.0).let { (it * 3600_000).toLong() },
        staleAfterMs = ((opts["stale-seconds"] ?: "90").toLongOrNull() ?: 90L) * 1000,
        maxChannelsPerGateway = (opts["max-channels"] ?: "16").toIntOrNull() ?: 16,
        channelIdleTimeoutMs = ((opts["channel-idle-seconds"] ?: "120").toLongOrNull() ?: 120L) * 1000,
        auditFile = opts["audit-file"],
        tlsPkcs12Path = opts["tls-p12"],
        tlsPkcs12Password = opts["tls-pass-env"]?.let { System.getenv(it) },
        insecureLabTlsToDevices = opts.containsKey("insecure-lab-tls-to-devices")
    )

    // 7C.2-D.4-B.2: insecure device TLS is restricted to loopback-bound lab brokers.
    if (config.insecureLabTlsToDevices && !isLoopbackHost(config.bindHost)) {
        System.err.println("refusing --insecure-lab-tls-to-devices: bind host '${config.bindHost}' is not loopback (lab fixtures only)")
        kotlin.system.exitProcess(2)
    }
    val broker = RelayBroker(config)
    val port = broker.start()
    val scheme = if (config.tlsPkcs12Path != null) "https" else "http"
    val wsScheme = if (config.tlsPkcs12Path != null) "wss" else "ws"
    println("MyServices Pro relay broker listening on $scheme://${config.bindHost}:$port (ws: $wsScheme://${config.bindHost}:${broker.actualWsPort}/ws)")
    if (config.tlsPkcs12Path == null) {
        println("WARNING: plain HTTP (development). Use --tls-p12 before exposing beyond loopback.")
    }
    if (config.insecureLabTlsToDevices) {
        println("WARNING: --insecure-lab-tls-to-devices is ON (lab only, loopback-bound): device HTTPS certificates are not verified.")
    }
    val latch = CountDownLatch(1)
    Runtime.getRuntime().addShutdownHook(Thread {
        println("shutting down relay broker...")
        broker.stop()
        latch.countDown()
    })
    latch.await()
}

/** Loopback literals/names allowed for insecure-lab TLS contexts only. */
internal fun isLoopbackHost(host: String?): Boolean {
    if (host == null) return false
    val h = host.trim().lowercase().removeSurrounding("[", "]")
    return h == "localhost" || h == "127.0.0.1" || h == "::1" || h.startsWith("127.")
}

private fun parseArgs(args: Array<String>): Map<String, String> {
    val out = HashMap<String, String>()
    var i = 0
    while (i < args.size) {
        val a = args[i]
        if (a.startsWith("--")) {
            val key = a.removePrefix("--")
            if (key == "insecure-lab-tls-to-devices") { out[key] = "true"; i++ }
            else if (i + 1 < args.size && !args[i + 1].startsWith("--")) { out[key] = args[i + 1]; i += 2 }
            else { out[key] = "true"; i++ }
        } else i++
    }
    return out
}
