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
 * The gateway dials OUT to the operator broker only; authorized
 * read-only operations (7C.2-C contract) dispatch to the 7C.2-D.1
 * RouterOS/SNMP handlers below when credentials are configured.
 * Secrets come from environment variables only and are never printed:
 *   [--snmp-community-env GW_SNMP_COMMUNITY]
 *   [--routeros-user <username>] [--routeros-pass-env GW_ROS_PASS]
 * (RouterOS TLS 8729 reuses --tls-store/--insecure-lab-tls context.)
 * SSH (7C.2-D.2): [--ssh-user <username>] [--ssh-pass-env GW_SSH_PASS]
 *   [--ssh-pins-env GW_SSH_PINS]      (env: deviceId=SHA256:...[,deviceId=SHA256:...])
 *   [--ssh-commands-file readings.txt] (lines: reading-key=exact command)
 * Devices without a pin fail closed (host-key-unpinned) before connecting.
 * CPE/ONT (7C.2-D.3): [--ont-profiles-env GW_ONT_PROFILES]
 *   [--cpe-profiles-env GW_CPE_PROFILES] [--cpe-credentials-env GW_CPE_CREDS]
 *   profiles env: deviceId=huawei|zte[:tls|:plain] / deviceId=ubiquiti|
 *   tplink-legacy|tenda|mikrotik|archer[:tls] (comma-separated, per device)
 *   credentials env: deviceId=user:password (comma-separated; archer = unsupported)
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
    val runtimeRef = java.util.concurrent.atomic.AtomicReference<GatewayRuntime>()
    val resolver = DeviceEndpointResolver { deviceId -> runtimeRef.get()?.policySnapshot()?.device(deviceId) }
    fun envProvider(envName: String?): (() -> CharArray)? =
        envName?.let { name ->
            val v = System.getenv(name).orEmpty()
            if (v.isBlank()) {
                println("WARNING: env $name is unset/blank; corresponding device handler disabled.")
                null
            } else {
                { v.toCharArray() }
            }
        }
    val deviceHandlers = mutableMapOf<OperationType, OperationHandler>().apply {
        putAll(
            GatewayDeviceDrivers.readOnlyHandlers(
                resolver = resolver,
                snmpCommunityProvider = envProvider(opts["snmp-community-env"]),
                routerOsUsername = opts["routeros-user"] ?: "",
                routerOsPasswordProvider = envProvider(opts["routeros-pass-env"]),
                routerOsSslContext = sslContext
            )
        )
    }
    run {
        val pins = parseSshPins(opts["ssh-pins-env"]?.let { System.getenv(it) })
        val commands = opts["ssh-commands-file"]?.let { path ->
            try {
                parseSshCommands(File(path).readLines())
            } catch (e: Exception) {
                System.err.println("WARNING: cannot read --ssh-commands-file ($path): ${e.javaClass.simpleName}; SSH readings disabled.")
                null
            }
        }
        val sshHandler = GatewaySshDrivers.readOnlyHandler(
            resolver = resolver,
            username = opts["ssh-user"] ?: "",
            passwordProvider = envProvider(opts["ssh-pass-env"]),
            hostKeyPins = pins,
            commandMap = commands ?: emptyMap()
        )
        if (sshHandler != null) {
            deviceHandlers[OperationType.SSH_READ] = sshHandler
            println("ssh handler registered: pins=${pins.size} readings=${(commands ?: emptyMap()).size} (pins are per-device; unpinned devices fail closed)")
        }
    }
    run {
        val ontProfiles = parseOntProfiles(opts["ont-profiles-env"]?.let { System.getenv(it) })
        val cpeProfiles = parseCpeProfiles(opts["cpe-profiles-env"]?.let { System.getenv(it) })
        val creds = parseCpeCredentials(opts["cpe-credentials-env"]?.let { System.getenv(it) })
        if (ontProfiles.isNotEmpty() || cpeProfiles.isNotEmpty()) {
            val provider: (String) -> DeviceCredential? = { id ->
                creds[id]?.let { (u, p) -> DeviceCredential(u, p.toCharArray()) }
            }
            deviceHandlers.putAll(
                GatewayCpeDrivers.readOnlyHandlers(
                    resolver = resolver,
                    ontProfiles = ontProfiles,
                    cpeProfiles = cpeProfiles,
                    credentialProvider = provider,
                    sslContext = sslContext
                )
            )
            println("cpe/ont handlers: ontProfiles=${ontProfiles.size} cpeProfiles=${cpeProfiles.size} credentialedDevices=${creds.size}")
        }
    }
    if (deviceHandlers.isNotEmpty()) {
        println("device handlers registered: ${deviceHandlers.keys.map { it.wire }.sorted()}")
    }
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
            sslContext = sslContext,
            operationHandlers = deviceHandlers
        )
    ) { state ->
        println("[gateway ${System.currentTimeMillis()}] status=$state configVersion=${runtime.configSnapshot()?.configVersion ?: "-"}")
    }
    runtimeRef.set(runtime)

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

internal fun parseOntProfiles(raw: String?): Map<String, OntProfile> {
    if (raw.isNullOrBlank()) return emptyMap()
    val out = LinkedHashMap<String, OntProfile>()
    for (entry in raw.split(",")) {
        val trimmed = entry.trim()
        val idx = trimmed.indexOf('=')
        if (idx <= 0) continue
        val deviceId = trimmed.substring(0, idx).trim()
        val spec = trimmed.substring(idx + 1).trim().split(":")
        val vendor = when (spec[0].trim().lowercase()) {
            "huawei" -> OntVendor.HUAWEI
            "zte" -> OntVendor.ZTE
            else -> continue
        }
        val tls = when (spec.getOrNull(1)?.trim()?.lowercase()) { "tls" -> true; "plain" -> false; else -> null }
        out[deviceId] = OntProfile(vendor, tls)
    }
    return out
}

internal fun parseCpeProfiles(raw: String?): Map<String, CpeProfile> {
    if (raw.isNullOrBlank()) return emptyMap()
    val out = LinkedHashMap<String, CpeProfile>()
    for (entry in raw.split(",")) {
        val trimmed = entry.trim()
        val idx = trimmed.indexOf('=')
        if (idx <= 0) continue
        val deviceId = trimmed.substring(0, idx).trim()
        val spec = trimmed.substring(idx + 1).trim().split(":")
        val vendor = when (spec[0].trim().lowercase()) {
            "ubiquiti" -> CpeVendor.UBIQUITI
            "tplink-legacy" -> CpeVendor.TPLINK_LEGACY
            "tenda" -> CpeVendor.TENDA
            "mikrotik" -> CpeVendor.MIKROTIK
            "archer" -> CpeVendor.TPLINK_ARCHER
            else -> continue
        }
        val tls = when (spec.getOrNull(1)?.trim()?.lowercase()) { "tls" -> true; "plain" -> false; else -> null }
        out[deviceId] = CpeProfile(vendor, tls)
    }
    return out
}

/** Parse `deviceId=user:password` entries (password = rest after first ':'). */
internal fun parseCpeCredentials(raw: String?): Map<String, Pair<String, String>> {
    if (raw.isNullOrBlank()) return emptyMap()
    val out = LinkedHashMap<String, Pair<String, String>>()
    for (entry in raw.split(",")) {
        val trimmed = entry.trim()
        val idx = trimmed.indexOf('=')
        if (idx <= 0) continue
        val deviceId = trimmed.substring(0, idx).trim()
        val rest = trimmed.substring(idx + 1)
        val colon = rest.indexOf(':')
        out[deviceId] = if (colon >= 0) rest.substring(0, colon) to rest.substring(colon + 1)
        else "" to rest
    }
    return out
}

/** Parse `deviceId=SHA256:... (,deviceId=SHA256:...)*` from the pins env value. */
internal fun parseSshPins(raw: String?): Map<String, String> {
    if (raw.isNullOrBlank()) return emptyMap()
    return raw.split(",").mapNotNull { entry ->
        val idx = entry.indexOf('=')
        if (idx <= 0) null else entry.substring(0, idx).trim() to entry.substring(idx + 1).trim()
    }.toMap()
}

/** Parse reading-key=exact-command lines (# comments allowed); later lines win. */
internal fun parseSshCommands(lines: List<String>): Map<String, String> {
    val out = LinkedHashMap<String, String>()
    for (line in lines) {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
        val idx = trimmed.indexOf('=')
        if (idx <= 0) continue
        out[trimmed.substring(0, idx).trim()] = trimmed.substring(idx + 1).trim()
    }
    return out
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
