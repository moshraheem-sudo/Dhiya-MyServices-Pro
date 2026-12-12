package com.mysvcs.gateway

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Phase 7C.2-D.4-B.1: secure credential vault for the standalone gateway.
 *  - Scope: (companyId, siteId, deviceId, protocol) — a credential is only
 *    ever resolved for its exact scope; the scope string is the AES-GCM AAD,
 *    so ciphertext cannot be transplanted to another scope.
 *  - Standard authenticated encryption: AES-256-GCM per entry (random IV).
 *    Username and secret are sealed together as one plaintext blob.
 *  - Separately protected master key: the 32-byte master key lives in its
 *    own key file, AES-GCM-wrapped under a PBKDF2-HMAC-SHA256 key derived
 *    from a passphrase supplied via environment (never persisted, never argv).
 *  - No plaintext persistence, no export operation, no fallback: a missing
 *    or mismatched scope resolves to null (drivers fail closed as
 *    "unconfigured"); the vault never tries another scope/protocol/device.
 *  - Secrets leave the vault only as fresh CharArray copies; callers wipe.
 */
data class CredentialScope(
    val companyId: String,
    val siteId: String,
    val deviceId: String,
    val protocol: String
) {
    init {
        require(companyId.isNotBlank() && siteId.isNotBlank() && deviceId.isNotBlank()) { "scope ids required" }
        require(PROTOCOL_RE.matches(protocol)) { "protocol must be a lowercase token (snmp|routeros|ssh|cpe|ont|...)" }
    }

    fun aad(): ByteArray = "mysvcs-gw-cred-v1|$companyId|$siteId|$deviceId|$protocol".toByteArray(Charsets.UTF_8)
    internal fun mapKey(): String = listOf(companyId, siteId, deviceId, protocol).joinToString("\u0000")

    companion object {
        val PROTOCOL_RE = Regex("[a-z0-9][a-z0-9_-]{0,31}")
    }
}

/** A freshly opened credential. The secret copy is caller-owned — call [wipe]. */
class VaultCredential(val username: String, val secret: CharArray) {
    fun wipe() {
        secret.fill('\u0000')
    }
}

open class GatewayCredentialVault internal constructor(
    private var masterKey: ByteArray,
    private val entries: MutableMap<String, SealedEntry>
) {
    internal data class SealedEntry(
        val scope: CredentialScope,
        val iv: ByteArray,
        val ct: ByteArray // ciphertext + GCM tag
    )

    private val random = SecureRandom()

    init {
        require(masterKey.size == 32) { "master key must be 32 bytes" }
    }

    /** Provisions (or rotates) the credential for an exact scope. */
    @Synchronized
    fun put(scope: CredentialScope, username: String, secret: CharArray) {
        require(secret.isNotEmpty()) { "secret must not be empty" }
        val plaintext = GatewayJson.obj(
            "u" to username,
            "s" to String(secret)
        ).toByteArray(Charsets.UTF_8)
        try {
            entries[scope.mapKey()] = seal(scope, masterKey, plaintext)
        } finally {
            plaintext.fill(0)
        }
    }

    /** Explicit selection: resolves ONLY the exact scope, or null. */
    @Synchronized
    open fun open(scope: CredentialScope): VaultCredential? {
        val entry = entries[scope.mapKey()] ?: return null
        val plaintext = try {
            unseal(scope, masterKey, entry.iv, entry.ct)
        } catch (_: Exception) {
            return null // tampered / wrong key / transplanted ciphertext: fail closed
        }
        try {
            val obj = GatewayJson.asObject(GatewayJson.parse(String(plaintext, Charsets.UTF_8))) ?: return null
            // Raw reads: empty username is legitimate (SNMP community credentials).
            val user = obj["u"] as? String ?: return null
            val secret = obj["s"] as? String ?: return null
            return VaultCredential(user, secret.toCharArray())
        } finally {
            plaintext.fill(0)
        }
    }

    @Synchronized
    fun delete(scope: CredentialScope): Boolean = entries.remove(scope.mapKey()) != null

    /** Metadata only (scopes) — never opens or exposes sealed contents. */
    @Synchronized
    fun listScopes(): List<CredentialScope> = entries.values.map { it.scope }.sortedBy { it.mapKey() }

    @Synchronized
    fun size(): Int = entries.size

    /** Rotates the master key: re-seals every entry under a fresh master key. */
    @Synchronized
    fun rotateMaster(): Int {
        val newKey = ByteArray(32).also { random.nextBytes(it) }
        try {
            val resealed = HashMap<String, SealedEntry>()
            for ((k, entry) in entries) {
                val plaintext = unseal(entry.scope, masterKey, entry.iv, entry.ct)
                try {
                    resealed[k] = seal(entry.scope, newKey, plaintext)
                } finally {
                    plaintext.fill(0)
                }
            }
            masterKey.fill(0)
            masterKey = newKey
            entries.clear()
            entries.putAll(resealed)
            return resealed.size
        } catch (e: Exception) {
            newKey.fill(0)
            throw e
        }
    }

    fun wipeMasterKey() {
        masterKey.fill(0)
    }

    // ------------------------------------------------------------- persistence

    fun toJson(): String = buildString {
        // keyId binds this vault file to exactly one wrapped master key (7C.2-D.4-B.2):
        // an interrupted rotation leaves a detectable mismatch instead of silent loss.
        append("{\"version\":1,\"keyId\":\"").append(keyFingerprint(masterKey)).append("\",\"entries\":[")
        val list = entries.values.sortedBy { it.scope.mapKey() }
        list.forEachIndexed { i, e ->
            if (i > 0) append(',')
            append('{')
            append("\"companyId\":\"").append(GatewayJson.escape(e.scope.companyId)).append("\",")
            append("\"siteId\":\"").append(GatewayJson.escape(e.scope.siteId)).append("\",")
            append("\"deviceId\":\"").append(GatewayJson.escape(e.scope.deviceId)).append("\",")
            append("\"protocol\":\"").append(GatewayJson.escape(e.scope.protocol)).append("\",")
            append("\"iv\":\"").append(b64(e.iv)).append("\",")
            append("\"ct\":\"").append(b64(e.ct)).append('"')
            append('}')
        }
        append("]}")
    }

    fun save(vaultFile: File) {
        atomicWrite(vaultFile, toJson())
    }

    companion object {
        private const val KDF_ALGO = "PBKDF2WithHmacSHA256"
        private const val KDF_ITERATIONS = 210_000

        fun createEmpty(): GatewayCredentialVault {
            val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
            return GatewayCredentialVault(key, mutableMapOf())
        }

        /** SHA-256 fingerprint (first 16 hex) identifying one master key. */
        fun keyFingerprint(masterKey: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(masterKey).joinToString("") { "%02x".format(it) }.take(16)

        /** Refuses world/group-accessible vault or key files where POSIX perms exist (7C.2-D.4-B.2). */
        fun checkFilePermissions(file: File) {
            val perms = try {
                Files.getPosixFilePermissions(file.toPath())
            } catch (_: UnsupportedOperationException) {
                return // non-POSIX filesystem (e.g. Windows dev): best-effort only
            } catch (_: Exception) {
                return
            }
            val tooOpen = setOf(
                java.nio.file.attribute.PosixFilePermission.GROUP_READ,
                java.nio.file.attribute.PosixFilePermission.GROUP_WRITE,
                java.nio.file.attribute.PosixFilePermission.OTHERS_READ,
                java.nio.file.attribute.PosixFilePermission.OTHERS_WRITE
            )
            require(perms.none { it in tooOpen }) {
                "vault file ${file.name} permissions too permissive (owner-only 600 required)"
            }
        }

        /** Loads vault + unwraps the master key from [keyFile] using [passphrase]. */
        fun load(vaultFile: File, keyFile: File, passphrase: CharArray): GatewayCredentialVault {
            checkFilePermissions(vaultFile)
            checkFilePermissions(keyFile)
            val master = unwrapMasterKey(keyFile, passphrase)
            try {
                val root = GatewayJson.asObject(GatewayJson.parse(vaultFile.readText()))
                    ?: throw IllegalArgumentException("bad vault file")
                val vaultKeyId = GatewayJson.str(root, "keyId")
                require(vaultKeyId == null || vaultKeyId == keyFingerprint(master)) {
                    "vault/key mismatch: rotation may have been interrupted; restore the .bak pair"
                }
                val entries = mutableMapOf<String, SealedEntry>()
                val raw = root["entries"] as? List<*> ?: throw IllegalArgumentException("bad vault entries")
                for (item in raw) {
                    val o = GatewayJson.asObject(item) ?: throw IllegalArgumentException("bad vault entry")
                    val scope = CredentialScope(
                        companyId = GatewayJson.str(o, "companyId") ?: throw IllegalArgumentException("bad scope"),
                        siteId = GatewayJson.str(o, "siteId") ?: throw IllegalArgumentException("bad scope"),
                        deviceId = GatewayJson.str(o, "deviceId") ?: throw IllegalArgumentException("bad scope"),
                        protocol = GatewayJson.str(o, "protocol") ?: throw IllegalArgumentException("bad scope")
                    )
                    val iv = unb64(GatewayJson.str(o, "iv") ?: throw IllegalArgumentException("bad iv"))
                    val ct = unb64(GatewayJson.str(o, "ct") ?: throw IllegalArgumentException("bad ct"))
                    entries[scope.mapKey()] = SealedEntry(scope, iv, ct)
                }
                return GatewayCredentialVault(master, entries)
            } catch (e: Exception) {
                master.fill(0)
                throw e
            }
        }

        fun saveKeyFile(keyFile: File, masterKeyHolder: GatewayCredentialVault, passphrase: CharArray) {
            atomicWrite(keyFile, wrapMasterKeyJson(masterKeyHolder.exposeMasterKeyForWrap(), passphrase))
        }

        /** Writes a fresh wrapped key file for [vault]'s current master key. */
        fun writeWrappedKeyFile(keyFile: File, vault: GatewayCredentialVault, passphrase: CharArray) {
            atomicWrite(keyFile, wrapMasterKeyJson(vault.exposeMasterKeyForWrap(), passphrase))
        }

        private fun wrapMasterKeyJson(masterKey: ByteArray, passphrase: CharArray): String {
            val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
            val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
            val kek = deriveKey(passphrase, salt, KDF_ITERATIONS)
            try {
                val ct = crypt(Cipher.ENCRYPT_MODE, kek, iv, null, masterKey)
                return buildString {
                    append('{')
                    append("\"version\":1,")
                    append("\"keyId\":\"").append(keyFingerprint(masterKey)).append("\",")
                    append("\"kdf\":\"").append(KDF_ALGO).append("\",")
                    append("\"iterations\":").append(KDF_ITERATIONS).append(',')
                    append("\"salt\":\"").append(b64(salt)).append("\",")
                    append("\"iv\":\"").append(b64(iv)).append("\",")
                    append("\"ct\":\"").append(b64(ct)).append('"')
                    append('}')
                }
            } finally {
                kek.fill(0)
            }
        }

        private fun unwrapMasterKey(keyFile: File, passphrase: CharArray): ByteArray {
            val o = GatewayJson.asObject(GatewayJson.parse(keyFile.readText()))
                ?: throw IllegalArgumentException("bad key file")
            require(GatewayJson.str(o, "kdf") == KDF_ALGO) { "unsupported kdf" }
            val iterations = GatewayJson.long(o, "iterations", KDF_ITERATIONS.toLong()).toInt()
            require(iterations in 50_000..2_000_000) { "kdf iterations out of range" }
            val salt = unb64(GatewayJson.str(o, "salt") ?: throw IllegalArgumentException("bad salt"))
            val iv = unb64(GatewayJson.str(o, "iv") ?: throw IllegalArgumentException("bad iv"))
            val ct = unb64(GatewayJson.str(o, "ct") ?: throw IllegalArgumentException("bad ct"))
            val kek = deriveKey(passphrase, salt, iterations)
            try {
                val master = crypt(Cipher.DECRYPT_MODE, kek, iv, null, ct)
                require(master.size == 32) { "bad master key length" }
                val declaredKeyId = GatewayJson.str(o, "keyId")
                require(declaredKeyId == null || declaredKeyId == keyFingerprint(master)) { "key file keyId mismatch" }
                return master
            } finally {
                kek.fill(0)
            }
        }

        private fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int): ByteArray {
            val spec = PBEKeySpec(passphrase, salt, iterations, 256)
            try {
                return SecretKeyFactory.getInstance(KDF_ALGO).generateSecret(spec).encoded
            } finally {
                spec.clearPassword()
            }
        }

        private fun seal(scope: CredentialScope, key: ByteArray, plaintext: ByteArray): SealedEntry {
            val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
            return SealedEntry(scope, iv, crypt(Cipher.ENCRYPT_MODE, key, iv, scope.aad(), plaintext))
        }

        private fun unseal(scope: CredentialScope, key: ByteArray, iv: ByteArray, ct: ByteArray): ByteArray =
            crypt(Cipher.DECRYPT_MODE, key, iv, scope.aad(), ct)

        private fun crypt(mode: Int, key: ByteArray, iv: ByteArray, aad: ByteArray?, input: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            if (aad != null) cipher.updateAAD(aad)
            return cipher.doFinal(input)
        }

        private fun b64(b: ByteArray): String = java.util.Base64.getEncoder().encodeToString(b)
        private fun unb64(s: String): ByteArray = java.util.Base64.getDecoder().decode(s)

        private fun atomicWrite(file: File, content: String) {
            val parent = file.absoluteFile.parentFile
            parent?.mkdirs()
            val tmp = File(parent, file.name + ".tmp")
            tmp.writeText(content)
            restrictPermissions(tmp)
            try {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: Exception) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            restrictPermissions(file)
        }

        private fun restrictPermissions(f: File) {
            try {
                Files.setPosixFilePermissions(
                    f.toPath(),
                    java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")
                )
            } catch (_: Exception) {
                // Non-POSIX filesystems (Windows dev): best effort only.
            }
        }
    }

    /** Internal: only for key-file wrapping during provisioning/rotation. */
    internal fun exposeMasterKeyForWrap(): ByteArray = masterKey.copyOf()
}

/**
 * Provider bridge between the vault and the device drivers.
 * Authorization runs BEFORE any secret resolution: the device must be
 * present in the live broker-pushed policy (company + site taken from that
 * policy, never from the request), and only the exact
 * (company, site, device, protocol) scope is opened. No fallback to any
 * other credential on any failure.
 */
class VaultCredentialProviders(
    private val vault: GatewayCredentialVault,
    private val policyProvider: () -> GatewayPolicy?
) {
    private fun open(deviceId: String, protocol: String): VaultCredential? {
        val policy = policyProvider() ?: return null
        val device = policy.devices.firstOrNull { it.deviceId == deviceId } ?: return null
        if (device.siteId.isBlank()) return null
        if (policy.companyId.isBlank()) return null
        return vault.open(CredentialScope(policy.companyId, device.siteId, deviceId, protocol))
    }

    /** (deviceId) -> password/community secret copy, or null (fail-closed). */
    fun secretProvider(protocol: String): (String) -> CharArray? = { deviceId ->
        open(deviceId, protocol)?.secret
    }

    /** (deviceId) -> username, or "" (fail-closed). The opened secret copy is wiped. */
    fun usernameProvider(protocol: String): (String) -> String = { deviceId ->
        val cred = open(deviceId, protocol)
        if (cred == null) "" else cred.username.also { cred.wipe() }
    }

    /** CPE/ONT DeviceCredential provider for one exact protocol scope. */
    fun deviceCredentialProvider(protocol: String): (String) -> DeviceCredential? = { deviceId ->
        open(deviceId, protocol)?.let { DeviceCredential(it.username, it.secret) }
    }

    /**
     * SNMPv3 credential provider (protocol scope "snmpv3"). Vault secret format:
     * "authPassword" (authNoPriv) or "authPassword:privPassword" (authPriv) —
     * split on the FIRST ':' (passwords containing ':' are unsupported in the
     * combined form). The vault username is the USM username. No fallback of
     * any kind: a missing/malformed entry resolves to null.
     */
    fun snmpV3CredentialProvider(): (String) -> SnmpV3Credential? = { deviceId ->
        val cred = open(deviceId, "snmpv3")
        if (cred == null || cred.username.isBlank()) {
            cred?.wipe()
            null
        } else {
            try {
                val secretStr = String(cred.secret)
                val sep = secretStr.indexOf(':')
                val auth = if (sep < 0) secretStr else secretStr.substring(0, sep)
                val priv = if (sep < 0) "" else secretStr.substring(sep + 1)
                if (auth.isEmpty()) null else SnmpV3Credential(cred.username, auth.toCharArray(), priv.toCharArray())
            } finally {
                cred.wipe()
            }
        }
    }
}
