package com.mysvcs.gateway

import java.io.File
import java.security.KeyStore
import java.util.concurrent.CountDownLatch
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory

/**
 * Independent gateway runtime (Phase 7C.2-B foundation).
 *
 * Usage:
 *   gateway [--broker-ws ws://127.0.0.1:8766/ws]
 *           [--token-env GATEWAY_TOKEN | --token-file gateway.token | --token <token>]
 *           [--gateway-id <id>] [--company-id <expected company>]
 *           [--label field-gw-1]
 *           [--heartbeat-seconds 15] [--stale-seconds 45]
 *           [--config-max-age-minutes 30]
 *           [--reconnect-base-ms 1000] [--reconnect-cap-ms 60000]
 *           [--max-reconnects 0]            (0 = retry forever with capped backoff)
 *           [--tls-store trust.p12] [--tls-pass-env GW_TLS_PASS]
 *           [--insecure-lab-tls]            (lab only: trust any cert)
 *
 * The gateway dials OUT to the operator broker only. It forwards no
 * device traffic yet; it proves identity, connection, heartbeat,
 * config sync, expiry/revocation handling and bounded reconnect.
 * Tokens are never printed.
 */
fun main(args: Array<String>) {
    val opts = parseArgs(args)
    fun req(name: String): String =
        opts.remove(name) ?: run {
            System.err.println("missing required --$name (see usage in Main.kt)")
            kotlin.system.exitProcess(2)
        }

    val brokerWsUrl = opts.remove("broker-ws") ?: "ws://127.0.0.1:8766/ws"
    val token = when {
        opts.containsKey("token-env") -> System.getenv(opts.getValue("token-env")).orEmpty()
        opts.containsKey("token-file") -> File(opts.getValue("token-file"))
            .readText().trim().takeIf { it.isNotBlank() }
            ?: run { System.err.println("--token-file is empty"); kotlin.system.exitProcess(2) }
        opts.containsKey("token") -> opts.getValue("token")
        else -> run {
            System.err.println("missing --token-env / --token-file / --token")
            kotlin.system.exitProcess(2)
        }
    }
    if (token.isBlank()) {
        System.err.println("gateway token is blank")
        kotlin.system.exitProcess(2)
    }

    val sslContext = buildSslContext(opts)
    lateinit var runtime: GatewayRuntime
    runtime = GatewayRuntime(
        GatewayRuntime.GatewayRuntimeConfig(
            brokerWsUrl = brokerWsUrl,
            token = token,
            gatewayId = opts["gateway-id"],
            expectedCompanyId = opts["company-id"],
            label = opts["label"] ?: "gateway",
            heartbeatIntervalMs = ((opts["heartbeat-seconds"] ?: "15").toLongOrNull() ?: 15L) * 1000,
            staleAfterMs = ((opts["stale-seconds"] ?: "45").toLongOrNull() ?: 45L) * 1000,
            maxConfigAgeMs = ((opts["config-max-age-minutes"] ?: "30").toLongOrNull() ?: 30L) * 60_000L,
            reconnectBaseMs = opts["reconnect-base-ms"]?.toLongOrNull() ?: 1_000L,
            reconnectCapMs = opts["reconnect-cap-ms"]?.toLongOrNull() ?: 60_000L,
            maxReconnectAttempts = opts["max-reconnects"]?.toIntOrNull() ?: 0,
            sslContext = sslContext
        )
    ) { state ->
        println("[gateway ${System.currentTimeMillis()}] status=$state configVersion=${runtime.configSnapshot()?.configVersion ?: "-"}")
    }

    val latch = CountDownLatch(1)
    Runtime.getRuntime().addShutdownHook(Thread {
        runtime.stop()
        latch.countDown()
    })
    println("gateway starting: broker=$brokerWsUrl gatewayId=${opts["gateway-id"] ?: "(broker-asserted)"} company=${opts["company-id"] ?: "(any enrolled)"}")
    runtime.start()
    // Exit when the runtime finishes terminally (revoked/unauthorized/bounded-reconnects).
    Thread({
        while (!runtime.finished) {
            try {
                Thread.sleep(250)
            } catch (_: InterruptedException) {
                break
            }
        }
        println("[gateway] finished status=${runtime.status()}")
        latch.countDown()
    }, "gateway-watch").apply { isDaemon = true; start() }
    latch.await()
}

private fun buildSslContext(opts: Map<String, String>): SSLContext? {
    val storePath = opts["tls-store"]
    val insecure = opts.containsKey("insecure-lab-tls")
    if (insecure) {
        println("WARNING: --insecure-lab-tls is ON (lab only): broker certificates are not verified.")
        return SSLContext.getInstance("TLS").apply {
            init(null, arrayOf(object : javax.net.ssl.X509TrustManager {
                override fun checkClientTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) { }
                override fun checkServerTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) { }
                override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
            }), java.security.SecureRandom())
        }
    }
    if (storePath == null) return null
    val pass = opts["tls-pass-env"]?.let { System.getenv(it) } ?: ""
    val ks = KeyStore.getInstance("PKCS12")
    File(storePath).inputStream().use { ks.load(it, pass.toCharArray()) }
    val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
    tmf.init(ks)
    return SSLContext.getInstance("TLS").apply { init(null, tmf.trustManagers, null) }
}

private fun parseArgs(args: Array<String>): MutableMap<String, String> {
    val out = HashMap<String, String>()
    var i = 0
    while (i < args.size) {
        val a = args[i]
        if (a.startsWith("--")) {
            val key = a.removePrefix("--")
            if (key == "insecure-lab-tls") { out[key] = "true"; i++ }
            else if (i + 1 < args.size && !args[i + 1].startsWith("--")) { out[key] = args[i + 1]; i += 2 }
            else { out[key] = "true"; i++ }
        } else i++
    }
    return out
}
