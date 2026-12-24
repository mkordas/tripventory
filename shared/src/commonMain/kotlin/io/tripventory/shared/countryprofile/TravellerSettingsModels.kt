package io.tripventory.shared.countryprofile

import kotlinx.serialization.Serializable

/** Canonical supported fiat ISO 4217 allowlist for Traveller Settings & reference FX. */
object SupportedFiatCurrencies {
    val ALL: Set<String> = linkedSetOf(
        "PLN", "EUR", "USD", "GBP", "CHF", "JPY", "CZK", "HUF", "SEK", "NOK", "DKK", "ISK",
        "CAD", "AUD", "NZD", "SGD", "HKD", "CNY", "KRW", "THB", "MYR", "IDR", "PHP", "INR",
        "TRY", "ILS", "ZAR", "BRL", "MXN", "RON", "BGN", "BAM", "RSD", "ALL", "MKD", "MDL",
        "UAH", "GEL", "AMD", "AZN", "KZT", "AED", "SAR", "QAR", "OMR", "KWD", "BHD", "JOD",
        "EGP", "MAD", "TND", "KES", "TZS", "NAD", "BWP", "MUR", "SCR", "VND", "TWD", "LKR",
        "NPR", "CLP", "COP", "PEN", "UYU", "CRC", "DOP", "GTQ", "JMD", "FJD", "XPF",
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
    val plugTypes: List<String> = listOf("C", "E"),
    val voltageCapability: DeviceVoltageCapability = DeviceVoltageCapability.DUAL_VOLTAGE_100_240,
    val supports50Hz: Boolean = true,
    val supports60Hz: Boolean = true,
    val groundingRequired: Boolean = false,
)

/**
 * Canonical traveller settings extending Personal Fit.
 * Home country suggests defaults once and never silently overwrites an explicit currency or passport.
 */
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
) {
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
            homeTimeZoneId = homeTimeZoneId ?: suggestedTimeZone,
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
        if (explicitCurrencyChosen || migratedFromFitCurrency != null) return this
        return copy(
            referenceCurrency = norm,
            explicitCurrencyChosen = true,
            migratedFromFitCurrency = norm,
        )
    }
}
