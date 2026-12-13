package com.example.core.preferences

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.noc.security.KeystoreCredentialVault
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

private val Context.dataStore by preferencesDataStore(name = "myservices_pro_prefs")

enum class ThemeMode(val labelAr: String, val labelEn: String) {
    SYSTEM("حسب النظام", "System"),
    DARK("الوضع الداكن", "Dark"),
    LIGHT("الوضع الفاتح", "Light")
}

enum class DesignStyle(val labelAr: String, val labelEn: String) {
    MODERN("التصميم المودرن", "Modern"),
    GLASS("التصميم الزجاجي", "Glass"),
    BASIC("التصميم الأساسي", "Basic")
}

enum class DisplayScale(val factor: Float, val labelAr: String, val labelEn: String) {
    NORMAL(1.0f, "عادي", "Normal"),
    LARGE(1.12f, "كبير", "Large"),
    XLARGE(1.24f, "كبير جداً", "Extra Large")
}

enum class AppLanguage(val code: String, val labelAr: String, val labelEn: String) {
    AR("ar", "العربية", "Arabic"),
    EN("en", "English", "English")
}

enum class AppFontFamily(val labelAr: String, val labelEn: String) {
    IBM_PLEX("IBM Plex Sans Arabic", "IBM Plex Sans Arabic"),
    CAIRO("Cairo", "Cairo"),
    TAJAWAL("Tajawal", "Tajawal"),
    ALMARAI("Almarai", "Almarai"),
    ALEXANDRIA("Alexandria", "Alexandria")
}

enum class PrinterType(val labelAr: String, val labelEn: String) {
    SYSTEM("طابعة النظام (PDF)", "System Printer (PDF)"),
    BLUETOOTH("طابعة بلوتوث", "Bluetooth Printer"),
    ESCPOS("طابعة حرارية ESC/POS", "Thermal ESC/POS"),
    BUILTIN("الطابعة المدمجة بالجهاز", "Built-in Printer")
}

enum class PaperSize(val labelAr: String, val labelEn: String) {
    A4("ورق A4", "A4 Paper"),
    POS_58("حراري 58mm", "POS 58mm"),
    POS_80("حراري 80mm", "POS 80mm")
}

data class UserUiPreferences(
    val themeMode: ThemeMode = ThemeMode.DARK,
    val designStyle: DesignStyle = DesignStyle.MODERN,
    val displayScale: DisplayScale = DisplayScale.NORMAL,
    val language: AppLanguage = AppLanguage.AR,
    val fontFamily: AppFontFamily = AppFontFamily.CAIRO,
    val activeCompanyId: String = "",
    val allCompaniesCombined: Boolean = false,
    val activePageRole: String = "OWNER",
    val printerType: PrinterType = PrinterType.SYSTEM,
    val paperSize: PaperSize = PaperSize.A4,
    val defaultPrinterName: String = "System Print Spooler",
    val directPrint: Boolean = false,
    val preventDuplicatePrint: Boolean = true,
    val biometricLockEnabled: Boolean = false,
    val signalAlertThresholdDbm: Int = -75,
    val ccqAlertThresholdPct: Int = 75,
    val opticalRxAlertDbm: Double = -26.0,
    val tempAlertThresholdC: Double = 65.0,
    val desktopSidebarCollapsed: Boolean = false,
    val featureStoriesVisible: Boolean = true,
    val customActorName: String = "",
    val privacyHideProfits: Boolean = false,
    val printHeaderTitle: String = "",
    val printFooterMessage: String = "شكراً لاشتراككم معنا - خدمة إنترنت متواصلة",
    val printShowDebtOnReceipt: Boolean = true,
    val printShowUsernameOnReceipt: Boolean = true,
    // Phase 7C.1: optional operator relay (disabled by default). The gateway
    // token is stored ONLY as Keystore ciphertext (relayTokenCipher) — the
    // plaintext is never persisted, logged, or included in exports.
    val relayEnabled: Boolean = false,
    val relayBaseUrl: String = "",
    val relayWsUrl: String = "",
    val relayTokenCipher: String = "",
    // Phase 7C.2-E.3-C.2: explicit remote device mappings, JSON-encoded by
    // RemoteDeviceMappingCodec. Identifiers + typed operation params only —
    // never credentials. Empty (default) means NO remote mappings exist.
    val remoteDeviceMappingsJson: String = ""
    // Phase 7B.4: legacy plaintext CPE credential strings REMOVED.
    // Subscriber-device credentials now live only as ordered Keystore-encrypted
    // CpeCredentialProfile rows in Room (company-scoped); no defaults are hardcoded.
)

class AppPreferencesRepository(
    private val context: Context,
    private val inMemoryForTesting: MutableStateFlow<UserUiPreferences>? = null
) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val DESIGN_STYLE = stringPreferencesKey("design_style")
        val DISPLAY_SCALE = stringPreferencesKey("display_scale")
        val LANGUAGE = stringPreferencesKey("language")
        val FONT_FAMILY = stringPreferencesKey("font_family")
        val ACTIVE_COMPANY_ID = stringPreferencesKey("active_company_id")
        val ALL_COMPANIES_COMBINED = booleanPreferencesKey("all_companies_combined")
        val ACTIVE_PAGE_ROLE = stringPreferencesKey("active_page_role")
        val PRINTER_TYPE = stringPreferencesKey("printer_type")
        val PAPER_SIZE = stringPreferencesKey("paper_size")
        val DEFAULT_PRINTER_NAME = stringPreferencesKey("default_printer_name")
        val DIRECT_PRINT = booleanPreferencesKey("direct_print")
        val PREVENT_DUPLICATE_PRINT = booleanPreferencesKey("prevent_duplicate_print")
        val BIOMETRIC_LOCK = booleanPreferencesKey("biometric_lock")
        val SIGNAL_THRESHOLD = intPreferencesKey("signal_threshold")
        val CCQ_THRESHOLD = intPreferencesKey("ccq_threshold")
        val OPTICAL_THRESHOLD = doublePreferencesKey("optical_threshold")
        val TEMP_THRESHOLD = doublePreferencesKey("temp_threshold")
        val DESKTOP_SIDEBAR_COLLAPSED = booleanPreferencesKey("desktop_sidebar_collapsed")
        val FEATURE_STORIES_VISIBLE = booleanPreferencesKey("feature_stories_visible")
        val CUSTOM_ACTOR_NAME = stringPreferencesKey("custom_actor_name")
        val PRIVACY_HIDE_PROFITS = booleanPreferencesKey("privacy_hide_profits")
        val PRINT_HEADER_TITLE = stringPreferencesKey("print_header_title")
        val PRINT_FOOTER_MESSAGE = stringPreferencesKey("print_footer_message")
        val PRINT_SHOW_DEBT = booleanPreferencesKey("print_show_debt")
        val PRINT_SHOW_USERNAME = booleanPreferencesKey("print_show_username")
        val RELAY_ENABLED = booleanPreferencesKey("relay_enabled")
        val RELAY_BASE_URL = stringPreferencesKey("relay_base_url")
        val RELAY_WS_URL = stringPreferencesKey("relay_ws_url")
        val RELAY_TOKEN_CIPHER = stringPreferencesKey("relay_token_cipher")
        val REMOTE_DEVICE_MAPPINGS_JSON = stringPreferencesKey("remote_device_mappings_json")
        val CPE_TPLINK = stringPreferencesKey("cpe_tplink_creds")
        val CPE_UBIQUITI = stringPreferencesKey("cpe_ubiquiti_creds")
        val CPE_ONU = stringPreferencesKey("cpe_onu_creds")
    }

    val preferencesFlow: Flow<UserUiPreferences> = inMemoryForTesting ?: context.dataStore.data.map { prefs ->
        UserUiPreferences(
            themeMode = enumValues<ThemeMode>().firstOrNull { it.name == prefs[Keys.THEME_MODE] } ?: ThemeMode.DARK,
            designStyle = enumValues<DesignStyle>().firstOrNull { it.name == prefs[Keys.DESIGN_STYLE] } ?: DesignStyle.MODERN,
            displayScale = enumValues<DisplayScale>().firstOrNull { it.name == prefs[Keys.DISPLAY_SCALE] } ?: DisplayScale.NORMAL,
            language = enumValues<AppLanguage>().firstOrNull { it.name == prefs[Keys.LANGUAGE] } ?: AppLanguage.AR,
            fontFamily = enumValues<AppFontFamily>().firstOrNull { it.name == prefs[Keys.FONT_FAMILY] } ?: AppFontFamily.CAIRO,
            activeCompanyId = prefs[Keys.ACTIVE_COMPANY_ID] ?: "",
            allCompaniesCombined = prefs[Keys.ALL_COMPANIES_COMBINED] ?: false,
            activePageRole = prefs[Keys.ACTIVE_PAGE_ROLE] ?: "OWNER",
            printerType = enumValues<PrinterType>().firstOrNull { it.name == prefs[Keys.PRINTER_TYPE] } ?: PrinterType.SYSTEM,
            paperSize = enumValues<PaperSize>().firstOrNull { it.name == prefs[Keys.PAPER_SIZE] } ?: PaperSize.A4,
            defaultPrinterName = prefs[Keys.DEFAULT_PRINTER_NAME] ?: "System Print Spooler",
            directPrint = prefs[Keys.DIRECT_PRINT] ?: false,
            preventDuplicatePrint = prefs[Keys.PREVENT_DUPLICATE_PRINT] ?: true,
            biometricLockEnabled = prefs[Keys.BIOMETRIC_LOCK] ?: false,
            signalAlertThresholdDbm = prefs[Keys.SIGNAL_THRESHOLD] ?: -75,
            ccqAlertThresholdPct = prefs[Keys.CCQ_THRESHOLD] ?: 75,
            opticalRxAlertDbm = prefs[Keys.OPTICAL_THRESHOLD] ?: -26.0,
            tempAlertThresholdC = prefs[Keys.TEMP_THRESHOLD] ?: 65.0,
            desktopSidebarCollapsed = prefs[Keys.DESKTOP_SIDEBAR_COLLAPSED] ?: false,
            featureStoriesVisible = prefs[Keys.FEATURE_STORIES_VISIBLE] ?: true,
            customActorName = prefs[Keys.CUSTOM_ACTOR_NAME] ?: "",
            privacyHideProfits = prefs[Keys.PRIVACY_HIDE_PROFITS] ?: false,
            printHeaderTitle = prefs[Keys.PRINT_HEADER_TITLE] ?: "",
            printFooterMessage = prefs[Keys.PRINT_FOOTER_MESSAGE] ?: "شكراً لاشتراككم معنا - خدمة إنترنت متواصلة",
            printShowDebtOnReceipt = prefs[Keys.PRINT_SHOW_DEBT] ?: true,
            printShowUsernameOnReceipt = prefs[Keys.PRINT_SHOW_USERNAME] ?: true,
            relayEnabled = prefs[Keys.RELAY_ENABLED] ?: false,
            relayBaseUrl = prefs[Keys.RELAY_BASE_URL] ?: "",
            relayWsUrl = prefs[Keys.RELAY_WS_URL] ?: "",
            relayTokenCipher = prefs[Keys.RELAY_TOKEN_CIPHER] ?: "",
            remoteDeviceMappingsJson = prefs[Keys.REMOTE_DEVICE_MAPPINGS_JSON] ?: "",
        )
    }

    suspend fun updateThemeMode(mode: ThemeMode) {
        inMemoryForTesting?.let { flow -> flow.update { it.copy(themeMode = mode) }; return }
        context.dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun updateDesignStyle(style: DesignStyle) {
        inMemoryForTesting?.let { flow -> flow.update { it.copy(designStyle = style) }; return }
        context.dataStore.edit { it[Keys.DESIGN_STYLE] = style.name }
    }

    suspend fun updateDisplayScale(scale: DisplayScale) {
        inMemoryForTesting?.let { flow -> flow.update { it.copy(displayScale = scale) }; return }
        context.dataStore.edit { it[Keys.DISPLAY_SCALE] = scale.name }
    }

    suspend fun updateLanguage(lang: AppLanguage) {
        inMemoryForTesting?.let { flow -> flow.update { it.copy(language = lang) }; return }
        context.dataStore.edit { it[Keys.LANGUAGE] = lang.name }
    }

    suspend fun updateFontFamily(font: AppFontFamily) {
        inMemoryForTesting?.let { flow -> flow.update { it.copy(fontFamily = font) }; return }
        context.dataStore.edit { it[Keys.FONT_FAMILY] = font.name }
    }

    suspend fun updateActiveCompany(companyId: String, combined: Boolean) {
        inMemoryForTesting?.let { flow ->
            flow.update { it.copy(activeCompanyId = companyId, allCompaniesCombined = combined) }
            return
        }
        context.dataStore.edit {
            it[Keys.ACTIVE_COMPANY_ID] = companyId
            it[Keys.ALL_COMPANIES_COMBINED] = combined
        }
    }

    suspend fun updateActivePageRole(role: String) {
        inMemoryForTesting?.let { flow -> flow.update { it.copy(activePageRole = role) }; return }
        context.dataStore.edit { it[Keys.ACTIVE_PAGE_ROLE] = role }
    }

    suspend fun updatePrinterSettings(
        type: PrinterType,
        paperSize: PaperSize,
        printerName: String,
        directPrint: Boolean,
        preventDuplicate: Boolean
    ) {
        inMemoryForTesting?.let { flow ->
            flow.update {
                it.copy(
                    printerType = type,
                    paperSize = paperSize,
                    defaultPrinterName = printerName,
                    directPrint = directPrint,
                    preventDuplicatePrint = preventDuplicate
                )
            }
            return
        }
        context.dataStore.edit {
            it[Keys.PRINTER_TYPE] = type.name
            it[Keys.PAPER_SIZE] = paperSize.name
            it[Keys.DEFAULT_PRINTER_NAME] = printerName
            it[Keys.DIRECT_PRINT] = directPrint
            it[Keys.PREVENT_DUPLICATE_PRINT] = preventDuplicate
        }
    }

    suspend fun updateBiometricLock(enabled: Boolean) {
        inMemoryForTesting?.let { flow -> flow.update { it.copy(biometricLockEnabled = enabled) }; return }
        context.dataStore.edit { it[Keys.BIOMETRIC_LOCK] = enabled }
    }

    suspend fun updateAlertThresholds(signalDbm: Int, ccqPct: Int, opticalDbm: Double, tempC: Double) {
        inMemoryForTesting?.let { flow ->
            flow.update {
                it.copy(
                    signalAlertThresholdDbm = signalDbm,
                    ccqAlertThresholdPct = ccqPct,
                    opticalRxAlertDbm = opticalDbm,
                    tempAlertThresholdC = tempC
                )
            }
            return
        }
        context.dataStore.edit {
            it[Keys.SIGNAL_THRESHOLD] = signalDbm
            it[Keys.CCQ_THRESHOLD] = ccqPct
            it[Keys.OPTICAL_THRESHOLD] = opticalDbm
            it[Keys.TEMP_THRESHOLD] = tempC
        }
    }

    suspend fun toggleDesktopSidebar() {
        inMemoryForTesting?.let { flow ->
            flow.update { it.copy(desktopSidebarCollapsed = !it.desktopSidebarCollapsed) }
            return
        }
        context.dataStore.edit { prefs ->
            prefs[Keys.DESKTOP_SIDEBAR_COLLAPSED] = !(prefs[Keys.DESKTOP_SIDEBAR_COLLAPSED] ?: false)
        }
    }

    suspend fun updateFeatureStoriesVisible(visible: Boolean) {
        inMemoryForTesting?.let { flow -> flow.update { it.copy(featureStoriesVisible = visible) }; return }
        context.dataStore.edit { it[Keys.FEATURE_STORIES_VISIBLE] = visible }
    }

    suspend fun updateCustomActorName(name: String) {
        inMemoryForTesting?.let { flow -> flow.update { it.copy(customActorName = name.trim()) }; return }
        context.dataStore.edit { it[Keys.CUSTOM_ACTOR_NAME] = name.trim() }
    }

    suspend fun updatePrivacyHideProfits(hide: Boolean) {
        inMemoryForTesting?.let { flow -> flow.update { it.copy(privacyHideProfits = hide) }; return }
        context.dataStore.edit { it[Keys.PRIVACY_HIDE_PROFITS] = hide }
    }

    suspend fun updatePrintTemplate(
        headerTitle: String,
        footerMessage: String,
        showDebt: Boolean,
        showUsername: Boolean
    ) {
        inMemoryForTesting?.let { flow ->
            flow.update {
                it.copy(
                    printHeaderTitle = headerTitle.trim(),
                    printFooterMessage = footerMessage.trim(),
                    printShowDebtOnReceipt = showDebt,
                    printShowUsernameOnReceipt = showUsername
                )
            }
            return
        }
        context.dataStore.edit {
            it[Keys.PRINT_HEADER_TITLE] = headerTitle.trim()
            it[Keys.PRINT_FOOTER_MESSAGE] = footerMessage.trim()
            it[Keys.PRINT_SHOW_DEBT] = showDebt
            it[Keys.PRINT_SHOW_USERNAME] = showUsername
        }
    }

    /** Phase 7B.4: one-time purge of legacy plaintext CPE keys from DataStore. */
    /** Phase 7C.1 relay settings (endpoint only; token handled separately, encrypted). */
    suspend fun updateRelaySettings(enabled: Boolean, baseUrl: String, wsUrl: String) {
        inMemoryForTesting?.let { flow ->
            flow.update { it.copy(relayEnabled = enabled, relayBaseUrl = baseUrl.trim(), relayWsUrl = wsUrl.trim()) }
            return
        }
        context.dataStore.edit {
            it[Keys.RELAY_ENABLED] = enabled
            it[Keys.RELAY_BASE_URL] = baseUrl.trim()
            it[Keys.RELAY_WS_URL] = wsUrl.trim()
        }
    }

    /** Store the relay gateway token encrypted at rest. Blank clears it. Never logs the value. */
    /** Phase 7C.2-E.3-C.2: persist the encoded remote-mapping set (empty clears). */
    suspend fun updateRemoteDeviceMappingsJson(json: String) {
        inMemoryForTesting?.let { flow ->
            flow.update { it.copy(remoteDeviceMappingsJson = json) }
            return
        }
        context.dataStore.edit { it[Keys.REMOTE_DEVICE_MAPPINGS_JSON] = json }
    }

    suspend fun updateRelayToken(plainToken: String) {
        val cipher = if (plainToken.isBlank()) "" else KeystoreCredentialVault.encryptSecret(plainToken.trim())
        inMemoryForTesting?.let { flow ->
            flow.update { it.copy(relayTokenCipher = cipher) }
            return
        }
        context.dataStore.edit { it[Keys.RELAY_TOKEN_CIPHER] = cipher }
    }

    fun decryptRelayToken(cipherText: String): String = KeystoreCredentialVault.decryptSecret(cipherText)

    suspend fun relayTokenPlaintext(): String {
        val cipher = (inMemoryForTesting?.value ?: preferencesFlow.first()).relayTokenCipher
        return KeystoreCredentialVault.decryptSecret(cipher)
    }

    suspend fun purgeLegacyPlaintextCpeCredentials() {
        inMemoryForTesting?.let { return }
        context.dataStore.edit {
            it.remove(Keys.CPE_TPLINK)
            it.remove(Keys.CPE_UBIQUITI)
            it.remove(Keys.CPE_ONU)
        }
    }

    suspend fun clearSavedAccountOverrides() {
        inMemoryForTesting?.let { flow ->
            flow.update {
                it.copy(
                    customActorName = "",
                    activeCompanyId = "",
                    allCompaniesCombined = false,
                    activePageRole = "OWNER",
                )
            }
            return
        }
        context.dataStore.edit {
            it.remove(Keys.CUSTOM_ACTOR_NAME)
            it.remove(Keys.ACTIVE_COMPANY_ID)
            it.remove(Keys.ALL_COMPANIES_COMBINED)
            it.remove(Keys.ACTIVE_PAGE_ROLE)
            it.remove(Keys.CPE_TPLINK)
            it.remove(Keys.CPE_UBIQUITI)
            it.remove(Keys.CPE_ONU)
        }
    }
}
