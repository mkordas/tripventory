package io.tripventory.countries.application

/**
 * Multi-label country classification. Category membership describes selectable travel-log
 * definitions; it is deliberately not a legal statement about sovereignty or recognition.
 */
internal object CountryCategoryRules {
    // ISO entries which are not UN member states. XK is a GeoNames operational code, not ISO.
    private val unNonMemberIsoCodes = setOf(
        "AI","AQ","AS","AW","AX","BL","BM","BQ","BV","CC","CK","CW","CX","EH",
        "FK","FO","GF","GG","GI","GL","GP","GS","GU","HK","HM","IM","IO","JE",
        "KY","MF","MO","MP","MQ","MS","NC","NF","NU","PF","PN","PM","PR","RE",
        "SH","SJ","SX","TC","TF","TK","UM","VG","VI","WF","YT","TW","PS","VA"
    )
    private val dependentAlpha2 = setOf(
        "AI","AS","AW","AX","BL","BM","BQ","BV","CC","CX","CW","FK","FO","GF","GG","GI",
        "GL","GP","GS","GU","HK","HM","IM","IO","JE","KY","MF","MO","MP","MQ","MS",
        "NC","NF","PF","PN","PM","PR","RE","SH","SJ","SX","TC","TF","TK","UM","VG",
        "VI","WF","YT"
    )

    fun unitKind(iso2: String): String = when (iso2) {
        "XK", "TW" -> "DE_FACTO_ENTITY"
        "CK", "NU" -> "OTHER"
        in dependentAlpha2 -> "DEPENDENT_TERRITORY"
        "EH" -> "DISPUTED_AREA"
        "AQ" -> "SPECIAL_AREA"
        else -> "SOVEREIGN_STATE"
    }

    fun categoryCodes(iso2: String): List<String> = buildList {
        // XK is GeoNames' Kosovo code, not a code assigned by ISO 3166-1.
        if (iso2 != "XK") add("ISO_3166_1_ENTITY")
        if (iso2 !in unNonMemberIsoCodes && iso2 != "XK") add("UN_MEMBER_STATE")
        if (iso2 == "VA" || iso2 == "PS") add("UN_OBSERVER_STATE")
        if ((iso2 !in unNonMemberIsoCodes && iso2 != "XK") || iso2 == "VA" || iso2 == "PS") add("SOVEREIGN_STATE")
        if (iso2 in dependentAlpha2) add("DEPENDENT_TERRITORY")
        if (iso2 in setOf("GG", "JE", "IM")) add("CROWN_DEPENDENCY")
        if (iso2 in setOf("CK", "NU")) add("ASSOCIATED_STATE")
        if (iso2 in setOf("HK", "MO")) add("SPECIAL_ADMINISTRATIVE_REGION")
        if (iso2 in setOf("TW", "XK")) add("DE_FACTO_ENTITY")
        if (iso2 in setOf("TW", "XK", "EH")) add("DISPUTED_AREA")
        if (iso2 == "AQ") add("SPECIAL_AREA")
    }

    fun unMemberStateCount(): Int = 249 - unNonMemberIsoCodes.size

    /**
     * Resolves a populated-place centroid to a separately selectable constituent/expanded unit.
     * This is intentionally a visit-attribution rule, not a legal boundary assertion.
     */
    fun specialTerritoryForPopulatedPlace(
        countryAlpha2: String?,
        admin1Code: String?,
        geonameId: Long,
        latitude: Double,
        longitude: Double
    ): String? {
        val admin = admin1Code?.uppercase()?.substringAfterLast('.')
        return when {
            // GeoNames uses XK operationally for Kosovo, although XK is not an ISO 3166-1 code.
            countryAlpha2 == "XK" -> "KOSOVO"
            countryAlpha2 == "GB" && admin == "ENG" -> "ENGLAND"
            countryAlpha2 == "GB" && admin == "SCT" -> "SCOTLAND"
            countryAlpha2 == "GB" && admin == "WLS" -> "WALES"
            countryAlpha2 == "GB" && admin in setOf("NIR", "NIRL") -> "NORTHERN_IRELAND"
            countryAlpha2 == "GE" && isInsideAbkhazia(longitude, latitude) -> "ABKHAZIA"
            countryAlpha2 == "GE" && isInsideSouthOssetia(longitude, latitude) -> "SOUTH_OSSETIA"
            countryAlpha2 == "MD" && admin == "58" -> "TRANSNISTRIA"
            countryAlpha2 == "CY" && geonameId != 146268L && isInsidePolygon(longitude, latitude, northernCyprusOutline) -> "NORTHERN_CYPRUS"
            countryAlpha2 == "SO" && isInsideSomaliland(longitude, latitude) -> "SOMALILAND"
            countryAlpha2 == "BQ" && (admin == "SB" || isNear(latitude, longitude, 17.6350, -63.2327, 0.18)) -> "SABA"
            countryAlpha2 == "BQ" && isNear(latitude, longitude, 12.15, -68.27, 0.25) -> "BONAIRE"
            countryAlpha2 == "BQ" && isNear(latitude, longitude, 17.49, -62.98, 0.10) -> "SINT_EUSTATIUS"
            countryAlpha2 == "GG" && latitude in 49.68..49.76 && longitude in -2.27..-2.13 -> "ALDERNEY"
            countryAlpha2 == "GG" && latitude in 49.39..49.47 && longitude in -2.41..-2.30 -> "SARK"
            countryAlpha2 == "GG" && isNear(latitude, longitude, 49.454, -2.576, 0.15) -> "GUERNSEY_ISLAND"
            countryAlpha2 == "SH" && isNear(latitude, longitude, -7.95, -14.36, 0.20) -> "ASCENSION_ISLAND"
            countryAlpha2 == "SH" && isNear(latitude, longitude, -37.10, -12.28, 0.22) -> "TRISTAN_DA_CUNHA"
            countryAlpha2 == "SH" && isNear(latitude, longitude, -15.965, -5.708, 0.15) -> "SAINT_HELENA_ISLAND"
            countryAlpha2 == "SJ" && latitude >= 74.0 -> "SVALBARD"
            countryAlpha2 == "SJ" && isNear(latitude, longitude, 70.99, -8.53, 0.28) -> "JAN_MAYEN"
            else -> null
        }
    }

    private val somalilandOutline = listOf(
        48.948 to 11.411, 48.938 to 9.452, 47.789 to 8.003, 46.948 to 7.997,
        43.679 to 9.184, 42.559 to 10.573, 43.145 to 11.462, 44.118 to 10.446,
        46.645 to 10.817, 48.948 to 11.411
    )

    private fun isInsideSomaliland(longitude: Double, latitude: Double) =
        isInsidePolygon(longitude, latitude, somalilandOutline)

    private val abkhaziaOutline = listOf(
        40.00 to 43.58, 40.00 to 42.38, 40.43 to 42.43, 40.86 to 42.52,
        41.24 to 42.70, 41.72 to 42.73, 42.04 to 42.92, 42.03 to 43.22,
        41.62 to 43.48, 41.02 to 43.58, 40.00 to 43.58
    )
    private val southOssetiaOutline = listOf(
        43.55 to 42.50, 43.54 to 42.22, 43.72 to 42.04, 44.06 to 41.98,
        44.42 to 42.12, 44.48 to 42.36, 44.22 to 42.54, 43.85 to 42.60,
        43.55 to 42.50
    )

    private fun isInsideAbkhazia(longitude: Double, latitude: Double) =
        isInsidePolygon(longitude, latitude, abkhaziaOutline)

    private fun isInsideSouthOssetia(longitude: Double, latitude: Double) =
        isInsidePolygon(longitude, latitude, southOssetiaOutline)

    private fun isNear(latitude: Double, longitude: Double, centerLat: Double, centerLon: Double, radiusDegrees: Double): Boolean {
        val latScale = kotlin.math.cos(Math.toRadians(centerLat)).coerceAtLeast(0.1)
        val dx = (longitude - centerLon) * latScale
        val dy = latitude - centerLat
        return dx * dx + dy * dy <= radiusDegrees * radiusDegrees
    }

    private val northernCyprusOutline = listOf(
        32.732 to 35.140,
        32.947 to 35.387,
        33.667 to 35.373,
        34.576 to 35.672,
        33.901 to 35.246,
        33.974 to 35.059,
        32.732 to 35.140
    )

    private fun isInsidePolygon(longitude: Double, latitude: Double, polygon: List<Pair<Double, Double>>): Boolean {
        var inside = false
        var j = polygon.lastIndex
        for (i in polygon.indices) {
            val (xi, yi) = polygon[i]
            val (xj, yj) = polygon[j]
            val crosses = (yi > latitude) != (yj > latitude) &&
                longitude < (xj - xi) * (latitude - yi) / ((yj - yi).takeIf { it != 0.0 } ?: 1e-12) + xi
            if (crosses) inside = !inside
            j = i
        }
        return inside
    }

    fun uniqueVisitedCount(countries: Iterable<CountryItem>, includedCodes: Set<String>): Int =
        countries.asSequence()
            .filter { it.visited && it.categoryCodes.any(includedCodes::contains) }
            .distinctBy(CountryItem::geoEntityId)
            .count()
}
