package io.tripventory.publicweb.catalogue

import java.text.Normalizer

enum class CountryDefinition(val code: String, val labelKey: String) {
    UN_193("UN_193", "countries.definition.un193"),
    UN_195("UN_195", "countries.definition.un195"),
    ISO_249("ISO_249", "countries.definition.iso249"),
    EXPANDED_270("EXPANDED_270", "countries.definition.expanded270");
}

data class PublicContinent(
    val code: String,
    val slug: String,
    val nameEn: String,
    val namePl: String,
) {
    fun name(locale: PublicLocale): String = if (locale == PublicLocale.PL) namePl else nameEn
}

data class PublicCountry(
    val mapKey: String,
    val isoAlpha2: String?,
    val isoAlpha3: String?,
    val slug: String,
    val nameEn: String,
    val namePl: String,
    val continentCode: String,
    val latitude: Double,
    val longitude: Double,
    val isUnMember: Boolean,
    val isUnObserver: Boolean,
    val isIso: Boolean,
    val isDependent: Boolean,
    val isDisputed: Boolean,
    val isMicrostate: Boolean,
    val capitalEn: String?,
    val population: Long?,
    val touristArrivals: Long?,
    val safetyTier: Int?,
    val sovereignCode: String?,
    val lastReviewed: String?,
) {
    fun name(locale: PublicLocale): String = if (locale == PublicLocale.PL) namePl else nameEn

    fun flagEmoji(): String {
        val code = isoAlpha2 ?: return "🌐"
        if (code.length != 2 || code.any { it !in 'A'..'Z' }) return "🌐"
        val first = Character.toChars(0x1F1E6 + (code[0] - 'A'))
        val second = Character.toChars(0x1F1E6 + (code[1] - 'A'))
        return String(first) + String(second)
    }

    fun inDefinition(definition: CountryDefinition): Boolean = when (definition) {
        CountryDefinition.UN_193 -> isUnMember
        CountryDefinition.UN_195 -> isUnMember || isUnObserver
        CountryDefinition.ISO_249 -> isIso
        CountryDefinition.EXPANDED_270 -> true
    }
}

data class PublicPlaceScore(
    val wow: Int,
    val uniqueness: Int,
    val significance: Int,
    val atmosphere: Int,
    val experience: Int,
    val rationaleEn: String,
    val sourceUrl: String,
) {
    /** Weighted 0..100 score matching Tripventory SightScore weights (30/25/20/15/10). */
    val totalOutOf100: Double
        get() = ((wow * 30 + uniqueness * 25 + significance * 20 + atmosphere * 15 + experience * 10) / 1000.0)
}

data class PublicPlace(
    val key: String,
    val slug: String,
    val nameEn: String,
    val namePl: String?,
    val descriptionEn: String?,
    val descriptionPl: String?,
    val category: String,
    val countryKeys: List<String>,
    val latitude: Double,
    val longitude: Double,
    val elevationMeters: Int?,
    val rankInSet: Int?,
    val setCodes: List<String>,
    val score: PublicPlaceScore?,
    val lastReviewed: String?,
) {
    fun name(locale: PublicLocale): String =
        if (locale == PublicLocale.PL && !namePl.isNullOrBlank()) namePl else nameEn

    fun description(locale: PublicLocale): String? =
        if (locale == PublicLocale.PL) descriptionPl?.takeIf { it.isNotBlank() } else descriptionEn?.takeIf { it.isNotBlank() }

    /** True when locale has distinct translated body text (prevents English body under PL metadata). */
    fun isFullyLocalized(locale: PublicLocale): Boolean =
        locale == PublicLocale.EN || (!namePl.isNullOrBlank() && namePl != nameEn)
}

data class PublicCollection(
    val code: String,
    val slug: String,
    val nameEn: String,
    val namePl: String,
    val descriptionEn: String,
    val descriptionPl: String,
    val memberCount: Int,
    val sampleMemberSlugs: List<String>,
    val sourceNote: String,
    val lastReviewed: String?,
) {
    fun name(locale: PublicLocale): String = if (locale == PublicLocale.PL) namePl else nameEn
    fun description(locale: PublicLocale): String = if (locale == PublicLocale.PL) descriptionPl else descriptionEn
}

data class AirportCodeLineage(
    val ident: String,
    val name: String,
    val lifecycle: String,
    val validFrom: String,
    val validTo: String,
)

data class PublicAirport(
    val iata: String,
    val icao: String? = null,
    val slug: String,
    val name: String,
    val nameIsVerified: Boolean = false,
    val countryKey: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val lifecycle: String = "ACTIVE",
    val vaultedTier: String? = null,
    val specialApproach: String? = null,
    val historicalLineage: List<AirportCodeLineage> = emptyList(),
    val score: PublicPlaceScore?,
    val facts: List<Pair<String, String>>,
    val sourceUrl: String?,
    val lastReviewed: String?,
    // Physical OurAirports import identity can differ from the current ICAO code.
    val briefingSourceIdent: String? = null,
)

data class PublicAirline(
    val icao: String,
    val iata: String,
    val slug: String,
    val name: String,
    val countryCode: String,
    val activeFrom: String,
    val activeTo: String,
    val source: String,
)

data class PublicAircraft(
    val icao: String,
    val slug: String,
    val manufacturer: String,
    val family: String,
    val model: String,
    val propulsion: String,
    val approxProduced: Int?,
    val status: String,
    val source: String,
)

data class PublicAchievement(
    val id: String,
    val slug: String,
    val titleEn: String,
    val titlePl: String,
    val kind: String,
    val setId: String?,
    val thresholds: List<Int>,
) {
    fun title(locale: PublicLocale): String = if (locale == PublicLocale.PL) titlePl else titleEn
}

data class PublicSearchResult(
    val group: String,
    val title: String,
    val subtitle: String,
    val href: String,
)

data class NearbyPlaceMatch(
    val place: PublicPlace,
    val distanceKm: Double,
    val bandKm: Int,
)

data class CompareResult(
    val totalA: Int,
    val totalB: Int,
    val intersection: List<String>,
    val onlyA: List<String>,
    val onlyB: List<String>,
    val union: List<String>,
    val definitionDenominator: Int,
)

data class TravelDnaArchetype(
    val id: String,
    val titleEn: String,
    val titlePl: String,
    val explanationEn: String,
    val explanationPl: String,
    val evidenceCount: Int,
    val threshold: Int,
)

data class WhereNextSlot(
    val slot: String,
    val place: PublicPlace?,
    val reasonEn: String,
    val reasonPl: String,
    val exhausted: Boolean,
)

data class QuizQuestion(
    val id: String,
    val prompt: String,
    val choices: List<String>,
    val answerIndex: Int,
    val explanation: String,
)

internal object PublicSlugger {
    private val NON_ALNUM = Regex("[^a-z0-9]+")
    private val DIACRITICS = Regex("\\p{InCombiningDiacriticalMarks}+")

    fun slugify(input: String): String {
        val folded = Normalizer.normalize(input, Normalizer.Form.NFD)
            .replace(DIACRITICS, "")
            .replace("ł", "l").replace("Ł", "l")
            .lowercase()
        return folded.replace(NON_ALNUM, "-").trim('-').ifBlank { "item" }
    }

    fun foldSearch(input: String): String =
        Normalizer.normalize(input, Normalizer.Form.NFD)
            .replace(DIACRITICS, "")
            .replace("ł", "l").replace("Ł", "l")
            .lowercase()
            .trim()
}
