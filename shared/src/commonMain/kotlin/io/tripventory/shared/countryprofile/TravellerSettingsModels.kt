package io.tripventory.shared.countryprofile

import kotlinx.serialization.Serializable

/** Canonical supported fiat ISO 4217 allowlist for Traveller Settings & reference FX. */
object SupportedFiatCurrencies {
    val ALL: Set<String> = linkedSetOf(
        "AED", "AFN", "ALL", "AMD", "AOA", "ARS", "AUD", "AWG", "AZN", "BAM", "BBD", "BDT",
        "BGN", "BHD", "BIF", "BMD", "BND", "BOB", "BRL", "BSD", "BTN", "BWP", "BYN", "BZD",
        "CAD", "CDF", "CHF", "CLP", "CNY", "COP", "CRC", "CUP", "CVE", "CZK", "DJF", "DKK",
        "DOP", "DZD", "EGP", "ERN", "ETB", "EUR", "FJD", "FKP", "GBP", "GEL", "GHS", "GIP",
        "GMD", "GNF", "GTQ", "GYD", "HKD", "HNL", "HTG", "HUF", "IDR", "ILS", "INR", "IQD",
        "IRR", "ISK", "JMD", "JOD", "JPY", "KES", "KGS", "KHR", "KMF", "KPW", "KRW", "KWD",
        "KYD", "KZT", "LAK", "LBP", "LKR", "LRD", "LSL", "LYD", "MAD", "MDL", "MGA", "MKD",
        "MMK", "MNT", "MOP", "MRU", "MUR", "MVR", "MWK", "MXN", "MYR", "MZN", "NAD", "NGN",
        "NIO", "NOK", "NPR", "NZD", "OMR", "PAB", "PEN", "PGK", "PHP", "PKR", "PLN", "PYG",
        "QAR", "RON", "RSD", "RUB", "RWF", "SAR", "SBD", "SCR", "SDG", "SEK", "SGD", "SHP",
        "SLE", "SLS", "SOS", "SRD", "SSP", "STN", "SVC", "SYP", "SZL", "THB", "TJS", "TMT",
        "TND", "TOP", "TRY", "TTD", "TWD", "TZS", "UAH", "UGX", "USD", "UYU", "UZS", "VES",
        "VND", "VUV", "WST", "XAF", "XCD", "XCG", "XOF", "XPF", "YER", "ZAR", "ZMW", "ZWG",
    )

    val ZERO_DECIMAL: Set<String> = setOf("JPY", "KRW", "ISK", "HUF", "CLP", "VND", "XPF", "IDR")
    val THREE_DECIMAL: Set<String> = setOf("KWD", "BHD", "OMR", "JOD", "TND")

    fun decimalsOf(code: String): Int {
        val norm = code.trim().uppercase()
        return when (norm) {
            in ZERO_DECIMAL -> 0
            in THREE_DECIMAL -> 3
            else -> 2
        }
    }

    fun isSupported(code: String): Boolean = code.trim().uppercase() in ALL
}

@Serializable
enum class DeviceVoltageCapability {
    DUAL_VOLTAGE_100_240,
    FIXED_220_240,
    FIXED_100_127,
    UNKNOWN,
}

@Serializable
enum class DrivingDocumentType {
    PL_EU_LICENCE,
    IDP_1968_VIENNA,
    IDP_1949_GENEVA,
    NONE,
    UNKNOWN,
}

@Serializable
data class PlugProfileDto(
    val plugTypes: List<String> = emptyList(),
    val voltageCapability: DeviceVoltageCapability = DeviceVoltageCapability.UNKNOWN,
    val supports50Hz: Boolean = false,
    val supports60Hz: Boolean = false,
    val groundingRequired: Boolean = false,
)

/**
 * Canonical traveller settings extending Personal Fit.
 * Home country suggests defaults once and never silently overwrites an explicit currency or passport.
 */
/** Explicit passport selection, not a replacement of other account preferences. */
@Serializable
data class SelectTravellerPassportRequest(val passport: String, val legacyCurrency: String? = null)

@Serializable
data class TravellerSettingsDto(
    val homeCountryKey: String? = null,
    val referenceCurrency: String = "PLN",
    val explicitCurrencyChosen: Boolean = false,
    val homeTimeZoneId: String? = null,
    val homeAirportIatas: List<String> = emptyList(),
    val passportNationalities: List<String> = emptyList(),
    val residenceCountryKey: String? = null,
    val plugProfile: PlugProfileDto = PlugProfileDto(),
    val drivingDocument: DrivingDocumentType = DrivingDocumentType.UNKNOWN,
    val droneOperator: Boolean = false,
    val travellingWithChildren: Boolean = false,
    val mobilityNeeds: Boolean = false,
    val photoInterests: Boolean = false,
    val use24HourClock: Boolean = true,
    val migratedFromFitCurrency: String? = null,
    val updatedAt: String? = null,
    val deviceConfirmed: Boolean = false,
    /** The traveller removed their passport on purpose, so no default may be assumed. */
    val passportDeclined: Boolean = false,
) {
    /** Chosen passport, or the one assumed from language and region until the traveller decides. */
    fun activePassport(uiLanguage: String, deviceLanguageTag: String): String? =
        passportNationalities.firstOrNull()
            ?: if (passportDeclined) null else assumedPassport(uiLanguage, deviceLanguageTag)

    /**
     * Suggests defaults from [countryKey] ONLY for fields that have not yet been explicitly set.
     * Never overwrites an explicit reference currency or guesses citizenship from location.
     */
    fun applyHomeCountrySuggestion(
        countryKey: String,
        suggestedCurrency: String?,
        suggestedTimeZone: String?,
        suggestedPlugs: List<String>,
    ): TravellerSettingsDto {
        val normKey = countryKey.trim().uppercase()
        val nextCurrency = if (!explicitCurrencyChosen && suggestedCurrency != null && SupportedFiatCurrencies.isSupported(suggestedCurrency)) {
            suggestedCurrency.uppercase()
        } else {
            referenceCurrency
        }
        return copy(
            homeCountryKey = normKey,
            referenceCurrency = nextCurrency,
            homeTimeZoneId = suggestedTimeZone ?: homeTimeZoneId,
            plugProfile = if (homeCountryKey == null && suggestedPlugs.isNotEmpty()) {
                plugProfile.copy(plugTypes = suggestedPlugs)
            } else {
                plugProfile
            },
        )
    }

    /**
     * Safely migrates a legacy preferred currency (e.g. from ExperienceFitConstraints) without
     * overwriting an explicit selection or relabeling existing admission budgets.
     */
    fun migrateLegacyCurrency(legacyCurrency: String?): TravellerSettingsDto {
        val norm = legacyCurrency?.trim()?.uppercase()?.takeIf { SupportedFiatCurrencies.isSupported(it) } ?: return this
        if (updatedAt != null || explicitCurrencyChosen || migratedFromFitCurrency != null) return this
        return copy(
            referenceCurrency = norm,
            explicitCurrencyChosen = true,
            migratedFromFitCurrency = norm,
        )
    }
}

private val LANGUAGE_HOME = mapOf("de" to "DE", "es" to "ES", "fr" to "FR", "it" to "IT", "pt" to "PT")

/**
 * Display-only citizenship guess, never stored. Polish implies PL. Other languages prefer
 * the device region in that language, then their home country. English needs a region.
 */
fun assumedPassport(uiLanguage: String, deviceLanguageTag: String): String? {
    val language = uiLanguage.lowercase()
    if (language == "pl") return "PL"
    val parts = deviceLanguageTag.split('-', '_')
    val region = parts.drop(1).firstOrNull { it.length == 2 && it.all(Char::isLetter) }?.uppercase()
    return region?.takeIf { parts.first().equals(language, ignoreCase = true) } ?: LANGUAGE_HOME[language]
}
