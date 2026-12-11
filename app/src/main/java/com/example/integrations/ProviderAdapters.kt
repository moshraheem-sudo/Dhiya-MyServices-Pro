package com.example.integrations

import com.example.data.model.ProviderType
import com.example.noc.contracts.SpecProvenance

data class ProviderCapabilitySummary(
    val providerType: ProviderType,
    val displayNameAr: String,
    val displayNameEn: String,
    val supportsQueueRenewal: Boolean,
    val supportsTrialActivation: Boolean,
    val supportsCardActivation: Boolean,
    val supportsFiberOntDiagnostics: Boolean,
    val supportsLiveSessionDisconnect: Boolean,
    val integrationModeNoteAr: String,
    val integrationModeNoteEn: String,
    val provenance: SpecProvenance = SpecProvenance.SANDBOX_SIMULATION,
    val isLiveOperational: Boolean = false
)

interface IspProviderAdapter {
    val providerType: ProviderType
    fun capabilities(): ProviderCapabilitySummary
    fun verifyConnection(endpoint: String, username: String): Result<String>
}

class StandardIspAdapter(override val providerType: ProviderType) : IspProviderAdapter {
    override fun capabilities(): ProviderCapabilitySummary = when (providerType) {
        ProviderType.LOCAL -> ProviderCapabilitySummary(
            providerType = ProviderType.LOCAL,
            displayNameAr = "إدارة محلية وسحابية مستقلة",
            displayNameEn = "Independent Local/Cloud ERP",
            supportsQueueRenewal = true,
            supportsTrialActivation = true,
            supportsCardActivation = true,
            supportsFiberOntDiagnostics = true,
            supportsLiveSessionDisconnect = true,
            integrationModeNoteAr = "تشغيل مباشر على قاعدة بيانات الشركة السحابية",
            integrationModeNoteEn = "Direct operation on company cloud database",
            provenance = SpecProvenance.FIRESTORE_USER_SCOPED,
            isLiveOperational = true
        )
        ProviderType.SAS4 -> ProviderCapabilitySummary(
            providerType = ProviderType.SAS4,
            displayNameAr = "SAS4 (محول مستقل - وضع محاكاة/تجريبي)",
            displayNameEn = "SAS4 (Independent Adapter - Sandbox)",
            supportsQueueRenewal = true,
            supportsTrialActivation = false,
            supportsCardActivation = true,
            supportsFiberOntDiagnostics = false,
            supportsLiveSessionDisconnect = true,
            integrationModeNoteAr = "وضع المحاكاة الآمن: يدعم تخطيط المشتركين، المدراء، الأرصدة، الكارتات والتجديد لحين ربط API المعتمد",
            integrationModeNoteEn = "Sandbox mode: maps subscribers, managers, balances, cards, and renewals until authorized API endpoint is configured",
            provenance = SpecProvenance.SANDBOX_SIMULATION,
            isLiveOperational = false
        )
        ProviderType.EARTHLINK -> ProviderCapabilitySummary(
            providerType = ProviderType.EARTHLINK,
            displayNameAr = "Earthlink (محول مستقل - وضع محاكاة/تجريبي)",
            displayNameEn = "Earthlink (Independent Adapter - Sandbox)",
            supportsQueueRenewal = false,
            supportsTrialActivation = true,
            supportsCardActivation = true,
            supportsFiberOntDiagnostics = false,
            supportsLiveSessionDisconnect = true,
            integrationModeNoteAr = "وضع المحاكاة الآمن: يدعم التفعيل بالرصيد أو الكارت والاشتراك التجريبي وتقارير الاستهلاك",
            integrationModeNoteEn = "Sandbox mode: supports balance/card activation, trial plans, and usage reports",
            provenance = SpecProvenance.SANDBOX_SIMULATION,
            isLiveOperational = false
        )
        ProviderType.NATIONAL_FTTH -> ProviderCapabilitySummary(
            providerType = ProviderType.NATIONAL_FTTH,
            displayNameAr = "المشروع الوطني FTTH (محول مستقل - وضع محاكاة/تجريبي)",
            displayNameEn = "National FTTH (Independent Adapter - Sandbox)",
            supportsQueueRenewal = true,
            supportsTrialActivation = false,
            supportsCardActivation = true,
            supportsFiberOntDiagnostics = true,
            supportsLiveSessionDisconnect = true,
            integrationModeNoteAr = "وضع المحاكاة الآمن: يدعم إدارة مشتركي الفايبر وأجهزة ONT/OLT والباقات",
            integrationModeNoteEn = "Sandbox mode: supports FTTH subscribers, ONT/OLT devices, and packages",
            provenance = SpecProvenance.SANDBOX_SIMULATION,
            isLiveOperational = false
        )
        ProviderType.FIBERX -> ProviderCapabilitySummary(
            providerType = ProviderType.FIBERX,
            displayNameAr = "FiberX (محول مستقل - وضع محاكاة/تجريبي)",
            displayNameEn = "FiberX (Independent Adapter - Sandbox)",
            supportsQueueRenewal = true,
            supportsTrialActivation = true,
            supportsCardActivation = true,
            supportsFiberOntDiagnostics = true,
            supportsLiveSessionDisconnect = true,
            integrationModeNoteAr = "وضع المحاكاة الآمن: يدعم خيار بدء الباقة فوراً أو بعد انتهاء الحالية ومنع الخصم المكرر",
            integrationModeNoteEn = "Sandbox mode: supports immediate/queued package start and duplicate-charge prevention",
            provenance = SpecProvenance.SANDBOX_SIMULATION,
            isLiveOperational = false
        )
        ProviderType.MIKROTIK -> ProviderCapabilitySummary(
            providerType = ProviderType.MIKROTIK,
            displayNameAr = "MikroTik RouterOS (فحص LAN/VPN + محول مستقل)",
            displayNameEn = "MikroTik RouterOS (LAN/VPN Probe + Adapter)",
            supportsQueueRenewal = true,
            supportsTrialActivation = false,
            supportsCardActivation = false,
            supportsFiberOntDiagnostics = false,
            supportsLiveSessionDisconnect = true,
            integrationModeNoteAr = "يدعم فحص الوصول المحلي LAN/TCP عبر المنفذ 8291/80 عند الاتصال بالشبكة أو VPN",
            integrationModeNoteEn = "Supports local LAN/TCP probe on port 8291/80 when connected via LAN or VPN",
            provenance = SpecProvenance.CONFIRMED_LOCAL_RUNTIME,
            isLiveOperational = true
        )
    }

    override fun verifyConnection(endpoint: String, username: String): Result<String> {
        return when {
            providerType == ProviderType.LOCAL ->
                Result.success("متصل بنجاح بنظام الإدارة السحابي المستقل")
            endpoint.isBlank() || username.isBlank() ->
                Result.failure(IllegalArgumentException("يرجى إدخال عنوان الخادم واسم المستخدم المعتمد للاتصال"))
            providerType == ProviderType.MIKROTIK ->
                Result.success("تم حفظ بيانات MikroTik ($endpoint) — نفّذ الفحص الفعلي عبر نفق WireGuard أو LAN في قسم NOC")
            else ->
                Result.success("تم حفظ إعدادات المزود (${providerType.name}) في وضع المحاكاة فقط — لم يتم تنفيذ اتصال API خارجي")
        }
    }
}

object ProviderAdapterRegistry {
    fun get(type: ProviderType): IspProviderAdapter = StandardIspAdapter(type)
}
