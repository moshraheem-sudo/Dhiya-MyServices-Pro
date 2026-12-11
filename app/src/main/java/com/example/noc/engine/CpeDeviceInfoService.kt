package com.example.noc.engine

import com.example.noc.adapters.CpeDeviceDrivers
import com.example.noc.adapters.CpeReadOutcome
import com.example.noc.adapters.ZteOntDriver
import com.example.noc.model.CpeCredentialFamily
import com.example.noc.repository.PersistentNocRepository
import com.example.noc.transport.DeviceTransport
import kotlinx.coroutines.CancellationException

/**
 * Phase 7B.5 — production call-graph link between device records
 * (NetworkDevice / NocNode), the explicit credential resolver
 * ([PersistentNocRepository.resolveExplicitCpeProfile]) and
 * [CpeDeviceDrivers] over the shared [DeviceTransport]
 * (`RoutingDeviceTransport` in the ViewModel).
 *
 * Safety contract (enforced here, before any secret is resolved or any
 * socket is opened):
 *  - the caller must pass approved=true (explicit target approval in UI);
 *  - the target's company must equal the active company (isolation);
 *  - TP-Link Archer (RSA-encrypted login per recovered evidence) is
 *    Unsupported without touching the network — never claimed operational;
 *  - the profile must resolve by exact id+company+family, otherwise the
 *    fetch fails closed. There is no fallback/cycling: exactly one attempt
 *    with the one explicitly selected credential.
 * The returned [CpeFetchResult] never contains the secret.
 */
enum class CpeFetchStatus { IDLE, RUNNING, SUCCESS, AUTH_FAILED, UNREACHABLE, TIMED_OUT, UNSUPPORTED, FAILED }

data class CpeFetchResult(
    val status: CpeFetchStatus = CpeFetchStatus.IDLE,
    val message: String = "",
    val deviceLabel: String = "",
    val hostLine: String = "",
    val fields: Map<String, String> = emptyMap(),
    val rxDbm: Double? = null,
    val signalDbm: Int? = null,
    val summary: String = ""
)

data class CpeFetchTarget(
    val companyId: String,
    val label: String,
    val host: String,
    val vendorLabel: String,
    val modelLabel: String = ""
)

object CpeDeviceInfoService {

    fun isArcherDevice(vendorLabel: String, modelLabel: String): Boolean {
        val v = vendorLabel.lowercase(); val m = modelLabel.lowercase()
        val tpLinkish = v.contains("tp-link") || v.contains("tplink") || v.contains("tp link") || v.contains("archer")
        return tpLinkish && (v.contains("archer") || m.contains("archer"))
    }

    fun familyForVendor(vendorLabel: String, modelLabel: String): CpeCredentialFamily? {
        val v = vendorLabel.lowercase()
        return when {
            v.contains("zte") -> CpeCredentialFamily.ONT_HUAWEI_ZTE
            v.contains("huawei") -> CpeCredentialFamily.ONT_HUAWEI_ZTE
            v.contains("ubiquiti") || v.contains("ubnt") -> CpeCredentialFamily.UBIQUITI
            v.contains("mikrotik") -> CpeCredentialFamily.MIKROTIK_CPE
            v.contains("tenda") -> CpeCredentialFamily.TPLINK_ARCHER_TENDA
            v.contains("tp-link") || v.contains("tplink") || v.contains("tp link") || v.contains("archer") ->
                if (isArcherDevice(vendorLabel, modelLabel)) CpeCredentialFamily.TPLINK_ARCHER_TENDA
                else CpeCredentialFamily.TPLINK_LEGACY
            else -> null
        }
    }

    suspend fun fetch(
        repo: PersistentNocRepository,
        transport: DeviceTransport,
        target: CpeFetchTarget,
        activeCompanyId: String,
        profileId: String,
        approved: Boolean,
        portOverride: Int? = null
    ): CpeFetchResult {
        fun fail(status: CpeFetchStatus, message: String) = CpeFetchResult(
            status = status, message = message,
            deviceLabel = target.label, hostLine = target.host
        )
        // Guards first: no secret resolution and no network before these pass.
        if (!approved) return fail(CpeFetchStatus.FAILED, "Target not approved by operator")
        if (target.companyId.isBlank() || target.companyId != activeCompanyId) {
            return fail(CpeFetchStatus.FAILED, "Device belongs to another company")
        }
        if (target.host.isBlank()) return fail(CpeFetchStatus.FAILED, "Device has no IP/address")
        if (isArcherDevice(target.vendorLabel, target.modelLabel)) {
            return fail(
                CpeFetchStatus.UNSUPPORTED,
                "TP-Link Archer login is RSA-encrypted (evidence: tplink_agile/mer services, &data=&h=&s=); not supported — no connection attempted"
            )
        }
        val family = familyForVendor(target.vendorLabel, target.modelLabel)
            ?: return fail(CpeFetchStatus.UNSUPPORTED, "Vendor '${target.vendorLabel}' has no CPE web reader")

        val resolved = repo.resolveExplicitCpeProfile(target.companyId, family, profileId)
            ?: return fail(CpeFetchStatus.FAILED, "Selected credential profile not found for this company/family")
        val (profile, secret) = resolved

        val outcome: CpeReadOutcome = try {
            if (family == CpeCredentialFamily.MIKROTIK_CPE) {
                if (!profile.apiEnabled) {
                    return fail(CpeFetchStatus.UNSUPPORTED, "MikroTik API connection is disabled in the selected profile")
                }
                val port = portOverride ?: if (profile.apiUseTls && profile.apiPort == 8728) 8729 else profile.apiPort
                CpeDeviceDrivers.readDevice(family, transport, target.host, port, profile.username, secret)
            } else if (target.vendorLabel.contains("zte", true)) {
                // ONT family covers Huawei+ZTE; vendor selects the documented service flow.
                ZteOntDriver.readOptical(transport, target.host, portOverride ?: 80, profile.username, secret)
            } else {
                CpeDeviceDrivers.readDevice(family, transport, target.host, portOverride ?: 80, profile.username, secret)
            }
        } catch (e: java.net.SocketTimeoutException) {
            CpeReadOutcome.TimedOut("Device did not answer in time")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CpeReadOutcome.Failed(e.javaClass.simpleName)
        }

        return when (outcome) {
            is CpeReadOutcome.Success -> CpeFetchResult(
                status = CpeFetchStatus.SUCCESS,
                message = outcome.summary,
                deviceLabel = target.label, hostLine = target.host,
                fields = outcome.fields, rxDbm = outcome.rxDbm,
                signalDbm = outcome.signalDbm, summary = outcome.summary
            )
            is CpeReadOutcome.AuthFailed -> fail(CpeFetchStatus.AUTH_FAILED, outcome.reason)
            is CpeReadOutcome.Unreachable -> fail(CpeFetchStatus.UNREACHABLE, outcome.reason)
            is CpeReadOutcome.TimedOut -> fail(CpeFetchStatus.TIMED_OUT, outcome.reason)
            is CpeReadOutcome.Unsupported -> fail(CpeFetchStatus.UNSUPPORTED, outcome.reason)
            is CpeReadOutcome.Failed -> fail(CpeFetchStatus.FAILED, outcome.reason)
        }
    }
}
