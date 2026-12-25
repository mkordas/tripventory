package io.tripventory.shared.countryprofile

import kotlinx.datetime.LocalDate
import kotlin.math.abs
import kotlin.math.round

enum class PowerCompatibilityStatus {
    DIRECT_FIT,
    ADAPTER_SUFFICIENT,
    ADAPTER_MAY_BE_NEEDED,
    VOLTAGE_CONVERTER_REQUIRED,
    FREQUENCY_OR_GROUNDING_RISK,
    CHECK_DEVICE_LABEL,
    UNKNOWN,
}

data class PowerCompatibilityResult(
    val status: PowerCompatibilityStatus,
    val directSocketMatch: Boolean,
    val needsAdapter: Boolean,
    val needsVoltageConverter: Boolean,
    val groundingMismatch: Boolean,
    val frequencyMismatch: Boolean,
    val mixedWarning: Boolean,
    val compatibleSocketTypes: List<String>,
)

/**
 * Pure-KMP evaluators for the eight owner sign-off essentials:
 * tap water, power/voltage, card/cash, driving side, local time, entry docs, languages/scripts, measurements.
 */
object CountryEssentialsEvaluators {

    /**
     * Physical socket pin compatibility matrix (simplified practical traveller fit).
     * Never equates physical fit with voltage safety.
     */
    private val DIRECT_FIT_MAP: Map<String, Set<String>> = mapOf(
        "C" to setOf("C", "E", "F", "J", "K", "L", "N"),
        "E" to setOf("E"),
        "F" to setOf("F"),
        "A" to setOf("A", "B"),
        "B" to setOf("B"),
        "G" to setOf("G"),
        "I" to setOf("I"),
        "D" to setOf("D"),
        "M" to setOf("M"),
        "J" to setOf("J"),
        "K" to setOf("K"),
        "L" to setOf("L"),
        "N" to setOf("N"),
        "O" to setOf("O"),
        "H" to setOf("H"),
    )

    /**
     * Evaluates destination power against traveller's saved plug/device profile.
     * Physical fit, grounding, voltage range, and frequency are evaluated independently.
     */
    fun evaluatePower(power: PowerInfoDto, profile: PlugProfileDto): PowerCompatibilityResult {
        if (power.socketTypes.isEmpty()) {
            return PowerCompatibilityResult(
                status = PowerCompatibilityStatus.UNKNOWN,
                directSocketMatch = false,
                needsAdapter = false,
                needsVoltageConverter = false,
                groundingMismatch = false,
                frequencyMismatch = false,
                mixedWarning = power.mixedInstallations,
                compatibleSocketTypes = emptyList(),
            )
        }

        val userPlugs = profile.plugTypes.map { it.trim().uppercase() }.filter { it.isNotEmpty() }
        val destSockets = power.socketTypes.map { it.trim().uppercase() }.filter { it.isNotEmpty() }
        val compatible = destSockets.filter { dest ->
            userPlugs.any { plug -> dest in (DIRECT_FIT_MAP[plug] ?: emptySet()) }
        }
        val directMatch = compatible.isNotEmpty()
        val needsAdapter = !directMatch

        val vMin = power.voltageMin
        val vMax = power.voltageMax
        val supported = when (profile.voltageCapability) {
            DeviceVoltageCapability.DUAL_VOLTAGE_100_240 -> 100..240
            DeviceVoltageCapability.FIXED_220_240 -> 220..240
            DeviceVoltageCapability.FIXED_100_127 -> 100..127
            DeviceVoltageCapability.UNKNOWN -> null
        }
        val rangeKnown = vMin != null && vMax != null && vMin > 0 && vMax >= vMin
        val voltageSafe = rangeKnown && supported != null && vMin!! in supported && vMax!! in supported
        val needsConverter = rangeKnown && supported != null && (vMax!! < supported.first || vMin!! > supported.last)
        val groundedFit = destSockets.any { dest -> dest !in setOf("A", "C") &&
            userPlugs.any { plug -> plug !in setOf("A", "C") && dest in (DIRECT_FIT_MAP[plug] ?: emptySet()) } }
        val groundingMismatch = profile.groundingRequired && !groundedFit
        val frequencies = listOfNotNull(power.frequencyHz, power.additionalFrequencyHz).distinct()
        val frequencyMismatch = frequencies.any { it == 50 && !profile.supports50Hz || it == 60 && !profile.supports60Hz }
        val frequencyKnown = frequencies.isNotEmpty() && frequencies.all { it == 50 || it == 60 }
        val verified = power.provenance?.state == FactState.VERIFIED &&
            power.provenance?.sourceUrl?.startsWith("https://") == true
        val status = when {
            !verified || userPlugs.isEmpty() || (!profile.supports50Hz && !profile.supports60Hz) || supported == null || !rangeKnown || !frequencyKnown -> PowerCompatibilityStatus.CHECK_DEVICE_LABEL
            needsConverter -> PowerCompatibilityStatus.VOLTAGE_CONVERTER_REQUIRED
            !voltageSafe -> PowerCompatibilityStatus.CHECK_DEVICE_LABEL
            frequencyMismatch || groundingMismatch -> PowerCompatibilityStatus.FREQUENCY_OR_GROUNDING_RISK
            needsAdapter -> PowerCompatibilityStatus.ADAPTER_SUFFICIENT
            compatible.size < destSockets.size -> PowerCompatibilityStatus.ADAPTER_MAY_BE_NEEDED
            else -> PowerCompatibilityStatus.DIRECT_FIT
        }

        return PowerCompatibilityResult(
            status = status,
            directSocketMatch = directMatch,
            needsAdapter = needsAdapter,
            needsVoltageConverter = needsConverter,
            groundingMismatch = groundingMismatch,
            frequencyMismatch = frequencyMismatch,
            mixedWarning = power.mixedInstallations || (directMatch && compatible.size < destSockets.size),
            compatibleSocketTypes = if (status in setOf(PowerCompatibilityStatus.DIRECT_FIT, PowerCompatibilityStatus.ADAPTER_MAY_BE_NEEDED) && verified && voltageSafe && !frequencyMismatch && !groundingMismatch) compatible else emptyList(),
        )
    }

    /**
     * Resolves tap water verdict taking active warnings and expiry dates into account.
     * Active warnings override affirmative verdicts; expired affirmative verdicts become CHECK_LOCAL_NOTICE.
     */
    fun evaluateTapWater(info: TapWaterInfoDto, todayIso: String): TapWaterVerdict {
        if (info.advisoryActive) {
            return if (info.verdict == TapWaterVerdict.DO_NOT_USE) TapWaterVerdict.DO_NOT_USE else TapWaterVerdict.CHECK_LOCAL_NOTICE
        }
        if (info.verdict == TapWaterVerdict.SAFE_TO_DRINK &&
            (info.provenance?.state != FactState.VERIFIED || info.provenance?.sourceUrl.isNullOrBlank()
                || info.validUntil == null || info.validUntil < todayIso)) {
            return TapWaterVerdict.CHECK_LOCAL_NOTICE
        }
        return info.verdict
    }

    /** Legacy snapshots and expired or unsupported numbers must not look verified. */
    fun emergencyNumbers(info: EmergencyNumbersDto, todayIso: String): EmergencyNumbersDto {
        val today = runCatching { LocalDate.parse(todayIso) }.getOrNull()
        val reviewed = runCatching { LocalDate.parse(info.provenance?.reviewedAt.orEmpty()) }.getOrNull()
        val due = runCatching { LocalDate.parse(info.reviewDue.orEmpty()) }.getOrNull()
        val verified = info.provenance?.state == FactState.VERIFIED &&
            info.provenance?.sourceUrl?.startsWith("https://") == true &&
            today != null && reviewed != null && due != null && reviewed <= today && today <= due
        return if (verified) info else EmergencyNumbersDto(
            provenance = FactProvenance(
                sourceName = "Emergency service guidance",
                state = if (info.provenance?.state == FactState.NOT_APPLICABLE) FactState.NOT_APPLICABLE else FactState.UNKNOWN,
            ),
        )
    }

    /**
     * Resolves entry rules strictly keyed by citizenship.
     * Polish citizen rules are returned ONLY when `citizenshipIso2 == "PL"`.
     * Switching to any other passport clears Polish verdicts and returns `UNSUPPORTED_CITIZENSHIP`.
     */
    fun evaluateEntryRule(rules: List<EntryRuleDto>, citizenshipIso2: String?, todayIso: String): EntryRuleDto {
        val code = citizenshipIso2?.trim()?.uppercase()
        if (code.isNullOrEmpty()) {
            return EntryRuleDto(
                citizenshipIso2 = "",
                outcome = EntryOutcome.UNKNOWN,
                summaryNote = "Select passport citizenship to evaluate entry requirements.",
            )
        }
        val exact = rules.firstOrNull { it.citizenshipIso2.equals(code, ignoreCase = true) }
        if (exact != null) {
            val current = runCatching { LocalDate.parse(todayIso) }.getOrNull()
            val due = runCatching { LocalDate.parse(exact.reviewDue.orEmpty()) }.getOrNull()
            val reviewed = runCatching { LocalDate.parse(exact.provenance?.reviewedAt.orEmpty()) }.getOrNull()
            // Older cached/API profiles may predate the direct-source replay.
            // A destination-only Odyseusz URL is a research lead, not a basis
            // for a positive legal verdict on this release.
            val source = exact.provenance?.sourceUrl
            val verified = exact.provenance?.state == FactState.VERIFIED &&
                source != null && source.startsWith("https://") && !source.startsWith("https://odyseusz.gov.pl/") &&
                current != null && due != null && reviewed != null &&
                reviewed <= current && current <= due
            if (verified) return exact
            // Do not leak old green verdict, stay limit or document compatibility via cached DTOs.
            return EntryRuleDto(
                citizenshipIso2 = code,
                outcome = EntryOutcome.UNKNOWN,
                officialPortalUrl = exact.officialPortalUrl?.takeIf { it.startsWith("https://") },
                mfaUrl = exact.mfaUrl?.takeIf { it.startsWith("https://") },
            )
        }
        return EntryRuleDto(
            citizenshipIso2 = code,
            outcome = EntryOutcome.UNSUPPORTED_CITIZENSHIP,
            summaryNote = "Verified automated rules cover ordinary Polish (PL) passports for tourism only in this release.",
        )
    }

    /** Affine temperature conversion: °C -> °F. */
    fun celsiusToFahrenheit(c: Double): Double = c * 9.0 / 5.0 + 32.0

    /** Affine temperature conversion: °F -> °C. */
    fun fahrenheitToCelsius(f: Double): Double = (f - 32.0) * 5.0 / 9.0

    /** Converts mph -> km/h. */
    fun mphToKmh(mph: Double): Double = mph * 1.609344

    /** Converts km/h -> mph. */
    fun kmhToMph(kmh: Double): Double = kmh / 1.609344

    /** Converts mass ounce (avoirdupois oz) -> grams. Distinct from fluid ounce. */
    fun massOzToGrams(oz: Double): Double = oz * 28.349523125

    /** Converts US liquid gallon -> liters. */
    fun usGallonToLiters(gal: Double): Double = gal * 3.785411784

    /** Converts Imperial gallon -> liters. */
    fun imperialGallonToLiters(gal: Double): Double = gal * 4.54609

    /** Formats a measurement equivalent line for the compact equivalents sheet. */
    fun formatMeasurementEquivalents(info: MeasurementInfoDto): List<String> = buildList {
        if (info.speedUnit.equals("mph", ignoreCase = true)) {
            add("60 mph ≈ ${round(mphToKmh(60.0)).toInt()} km/h")
        }
        if (info.distanceUnit.equals("mi", ignoreCase = true)) {
            add("10 mi ≈ ${(round(mphToKmh(10.0) * 10.0) / 10.0)} km")
        }
        if (info.temperatureUnit.contains("F", ignoreCase = true)) {
            add("68 °F = ${round(fahrenheitToCelsius(68.0)).toInt()} °C")
        }
        if (info.weightUnit.contains("oz", ignoreCase = true) || info.weightUnit.contains("lb", ignoreCase = true)) {
            add("1 oz ≈ ${round(massOzToGrams(1.0)).toInt()} g")
        }
        when {
            info.fuelUnit.equals("US gal", ignoreCase = true) -> add("1 US gal ≈ ${formatOneDecimal(usGallonToLiters(1.0))} L")
            info.fuelUnit.equals("imp gal", ignoreCase = true) -> add("1 imp gal ≈ ${formatOneDecimal(imperialGallonToLiters(1.0))} L")
        }
    }

    /** Formats signed hour offset like "+02:00", "-05:30", or "0". */
    fun formatSignedOffset(diffMinutes: Int): String {
        if (diffMinutes == 0) return "0h"
        val sign = if (diffMinutes > 0) "+" else "−"
        val absMin = abs(diffMinutes)
        val hours = absMin / 60
        val mins = absMin % 60
        return if (mins == 0) "${sign}${hours}h" else "${sign}${hours}h ${mins}m"
    }

    private fun formatOneDecimal(value: Double): String {
        val r = round(value * 10.0) / 10.0
        val whole = r.toInt()
        val frac = abs(round((r - whole) * 10.0).toInt())
        return "$whole.$frac"
    }
}
