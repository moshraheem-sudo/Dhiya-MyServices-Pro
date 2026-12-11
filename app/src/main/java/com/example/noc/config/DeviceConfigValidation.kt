package com.example.noc.config

import com.example.noc.model.DeviceCredentialProfile
import com.example.noc.model.ManagementProtocol
import com.example.noc.transport.DeviceAddressPolicy

/**
 * Phase 7B.3: reconstructed device/tower configuration validation.
 * Rules are derived from the recovered original evidence (device form fields,
 * protocol matrix ports, tower/sector semantics) and fail closed.
 * Pure functions — no network, no persistence. Bilingual (EN/AR) messages.
 */
object DeviceConfigValidation {

    data class FieldError(val field: String, val code: String, val messageEn: String, val messageAr: String)

    data class ValidationResult(val errors: List<FieldError>) {
        val isValid: Boolean get() = errors.isEmpty()
        fun errorFor(field: String): FieldError? = errors.firstOrNull { it.field == field }
    }

    enum class HostClass { LOOPBACK, PRIVATE_LAN, PUBLIC, HOSTNAME, INVALID }

    fun classifyHost(raw: String): HostClass {
        val host = raw.trim()
        if (host.isBlank()) return HostClass.INVALID
        if (DeviceAddressPolicy.isLoopback(host)) return HostClass.LOOPBACK
        if (DeviceAddressPolicy.isPrivateV4(host)) return HostClass.PRIVATE_LAN
        if (looksLikeIpv4(host)) return if (isValidIpv4(host)) HostClass.PUBLIC else HostClass.INVALID
        // Hostname: letters/digits/hyphen/dots, at least one dot preferred but single label allowed.
        return if (host.matches(Regex("^[A-Za-z0-9][A-Za-z0-9\\-.]{0,252}[A-Za-z0-9]$")) || host.length == 1) HostClass.HOSTNAME else HostClass.INVALID
    }

    fun isValidIpv4(host: String): Boolean {
        val p = host.trim().split(".")
        return p.size == 4 && p.all { it.toIntOrNull()?.let { v -> v in 0..255 && it.all(Char::isDigit) } == true }
    }

    fun looksLikeIpv4(host: String): Boolean = host.all { it.isDigit() || it == '.' } && host.contains('.')

    private val macRegex = Regex("^([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}$")

    fun isValidMac(mac: String): Boolean = macRegex.matches(mac.trim())

    /** Default management port per protocol (recovered protocol matrix). */
    fun defaultPort(protocol: ManagementProtocol): Int? = when (protocol) {
        ManagementProtocol.ROUTEROS_REST -> 443
        ManagementProtocol.ROUTEROS_API_PLAIN -> 8728
        ManagementProtocol.ROUTEROS_API_TLS -> 8729
        ManagementProtocol.SNMPV2C, ManagementProtocol.SNMPV3 -> 161
        ManagementProtocol.SSH -> 22
        ManagementProtocol.ICMP_TCP, ManagementProtocol.AGENT_RELAY -> null
    }

    /** Acceptable port range per protocol (1..65535 always; warn outside the known set). */
    fun knownPorts(protocol: ManagementProtocol): Set<Int> = when (protocol) {
        ManagementProtocol.ROUTEROS_REST -> setOf(80, 443, 8443)
        ManagementProtocol.ROUTEROS_API_PLAIN -> setOf(8728)
        ManagementProtocol.ROUTEROS_API_TLS -> setOf(8729)
        ManagementProtocol.SNMPV2C, ManagementProtocol.SNMPV3 -> setOf(161)
        ManagementProtocol.SSH -> setOf(22)
        ManagementProtocol.ICMP_TCP -> setOf(80, 443, 22, 8291, 8728, 8729)
        ManagementProtocol.AGENT_RELAY -> emptySet()
    }

    fun requiresUsername(protocol: ManagementProtocol): Boolean = when (protocol) {
        ManagementProtocol.ROUTEROS_REST, ManagementProtocol.ROUTEROS_API_PLAIN,
        ManagementProtocol.ROUTEROS_API_TLS, ManagementProtocol.SSH, ManagementProtocol.SNMPV3 -> true
        ManagementProtocol.SNMPV2C -> true // field carries the RO community
        ManagementProtocol.ICMP_TCP, ManagementProtocol.AGENT_RELAY -> false
    }

    fun requiresSecret(protocol: ManagementProtocol): Boolean = when (protocol) {
        ManagementProtocol.ROUTEROS_REST, ManagementProtocol.ROUTEROS_API_PLAIN,
        ManagementProtocol.ROUTEROS_API_TLS, ManagementProtocol.SSH, ManagementProtocol.SNMPV3 -> true
        ManagementProtocol.SNMPV2C, ManagementProtocol.ICMP_TCP, ManagementProtocol.AGENT_RELAY -> false
    }

    fun requiresSshPin(protocol: ManagementProtocol): Boolean = protocol == ManagementProtocol.SSH

    fun validateNodeInput(name: String, host: String, vendor: String): ValidationResult {
        val errors = mutableListOf<FieldError>()
        if (name.isBlank()) errors += FieldError("name", "NAME_REQUIRED", "Device name is required.", "اسم الجهاز مطلوب.")
        when (classifyHost(host)) {
            HostClass.INVALID -> errors += FieldError("host", "HOST_INVALID", "Enter a valid IPv4 address or hostname.", "أدخل عنوان IP صحيح أو اسم مضيف.")
            HostClass.PUBLIC -> errors += FieldError("host", "HOST_PUBLIC_DIRECT", "Public IPs are reachable only via relay/TLS or the verified LAN route; direct cleartext is blocked.", "العناوين العامة لا تُصل إلا عبر الريلي أو مسار LAN موثّق؛ الاتصال المباشر غير المشفر محظور.")
            else -> Unit
        }
        if (vendor.isBlank()) errors += FieldError("vendor", "VENDOR_REQUIRED", "Manufacturer is required.", "الشركة المصنعة مطلوبة.")
        return ValidationResult(errors)
    }

    fun validateCredentialInput(
        host: String,
        port: Int,
        protocol: ManagementProtocol,
        username: String,
        secretPresent: Boolean,
        snmpPrivProtocol: String = "NONE",
        sshHostKeyPin: String = "",
        existingSecretStored: Boolean = false
    ): ValidationResult {
        val errors = mutableListOf<FieldError>()
        when (classifyHost(host)) {
            HostClass.INVALID -> errors += FieldError("host", "HOST_INVALID", "Enter a valid IPv4 address or hostname.", "أدخل عنوان IP صحيح أو اسم مضيف.")
            HostClass.PUBLIC -> errors += FieldError("host", "HOST_PUBLIC", "Public target: connections require the relay transport or a verified LAN route.", "هدف عام: الاتصال يتطلب مسار الريلي أو LAN موثّقاً.")
            else -> Unit
        }
        if (port !in 1..65535) {
            errors += FieldError("port", "PORT_RANGE", "Port must be 1–65535.", "المنفذ يجب أن يكون بين 1 و65535.")
        } else {
            val known = knownPorts(protocol)
            if (known.isNotEmpty() && port !in known) {
                errors += FieldError("port", "PORT_UNUSUAL",
                    "Unusual port for ${protocol.labelEn} (known: ${known.joinToString()}). Continue only if the device was reconfigured.",
                    "منفذ غير معتاد لبروتوكول ${protocol.labelEn} (المعروف: ${known.joinToString()}). تابع فقط إذا أُعيد ضبط الجهاز.")
            }
        }
        if (requiresUsername(protocol) && username.isBlank()) {
            val label = if (protocol == ManagementProtocol.SNMPV2C) "RO community is required." else "Username is required."
            val labelAr = if (protocol == ManagementProtocol.SNMPV2C) "المجتمع RO مطلوب." else "اسم المستخدم مطلوب."
            errors += FieldError("username", "USERNAME_REQUIRED", label, labelAr)
        }
        if (requiresSecret(protocol) && !secretPresent && !existingSecretStored) {
            errors += FieldError("secret", "SECRET_REQUIRED", "Secret/password is required for this protocol.", "كلمة السر/العبارة مطلوبة لهذا البروتوكول.")
        }
        if (protocol == ManagementProtocol.SNMPV3 && snmpPrivProtocol.equals("AES", true) && !secretPresent && !existingSecretStored) {
            errors += FieldError("secret", "SNMPV3_PRIV_SECRET", "SNMPv3 AES privacy needs a passphrase.", "تشفير SNMPv3 AES يحتاج عبارة مرور.")
        }
        if (requiresSshPin(protocol) && sshHostKeyPin.isBlank()) {
            errors += FieldError("sshPin", "SSH_PIN_REQUIRED",
                "SSH host-key pin required (SHA256 fingerprint, recorded out-of-band). Connection fails closed without it.",
                "مطلوب تثبيت بصمة مضيف SSH (SHA256) خارجياً. الاتصال محظور بدونه.")
        }
        return ValidationResult(errors)
    }

    fun validateCredentialProfile(profile: DeviceCredentialProfile, secretPresent: Boolean): ValidationResult =
        validateCredentialInput(
            host = profile.host, port = profile.port, protocol = profile.protocol,
            username = profile.username, secretPresent = secretPresent,
            snmpPrivProtocol = profile.snmpPrivProtocol, sshHostKeyPin = profile.sshHostKeyPin,
            existingSecretStored = profile.hasStoredSecret
        )

    fun validateAzimuth(deg: Int): ValidationResult =
        if (deg in 0..359) ValidationResult(emptyList())
        else ValidationResult(listOf(FieldError("azimuth", "AZIMUTH_RANGE", "Azimuth must be 0–359°.", "السمت يجب أن يكون بين 0 و359 درجة.")))

    fun validateFrequencyMhz(mhz: Int): ValidationResult {
        val bands = listOf(2400..2500, 4900..6100, 57000..66000)
        return if (bands.any { mhz in it }) ValidationResult(emptyList())
        else ValidationResult(listOf(FieldError("frequency", "FREQ_BAND",
            "Frequency outside known wireless bands (2.4/5/60 GHz).", "التردد خارج نطاقات اللاسلكي المعروفة.")))
    }

    fun validateChannelWidthMhz(mhz: Int): ValidationResult =
        if (mhz in setOf(5, 10, 20, 40, 80, 160)) ValidationResult(emptyList())
        else ValidationResult(listOf(FieldError("channelWidth", "CHAN_WIDTH", "Channel width must be 5/10/20/40/80/160 MHz.", "عرض القناة يجب أن يكون 5/10/20/40/80/160 ميجاهرتز.")))
}
