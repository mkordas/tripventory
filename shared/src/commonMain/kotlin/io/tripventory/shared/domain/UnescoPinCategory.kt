package io.tripventory.shared.domain

/**
 * Picks a pin category for a UNESCO World Heritage Site from its English name. The imported manifest has no cultural / natural split or
 * finer category (every site is stored as `LANDMARK`), so the name is the only signal. The result is a presentation hint only: it never
 * feeds rarity, propagation or any stored fact, and an unrecognised name returns `null` (the caller then shows the plain UNESCO mark).
 *
 * Codes are the names of the app's collectible emblems (`RUINS`, `SACRED`, `CASTLE`, `OLD_TOWN`, `PREHISTORIC`, `INDUSTRIAL`,
 * `LANDSCAPE`, `MONUMENT`, `NATIONAL_PARK`, `VOLCANO`, `GLACIER`, `CAVE`, `WATERFALL`, `ISLAND`, `MOUNTAIN_PEAK`, `DESERT`).
 */
object UnescoPinCategory {
    // Curated presentation hints from the official property descriptions; never stored as catalogue facts.
    private val verifiedNames = mapOf(
        "mathildenhöhe darmstadt" to "MONUMENT", // whc.unesco.org/en/list/1614/
        "shum sites of speyer, worms and mainz" to "SACRED", // whc.unesco.org/en/list/1636/
        "messel pit fossil site" to "LANDSCAPE" // whc.unesco.org/en/list/720/ (geological site)
    )

    private val rules: List<Pair<String, List<String>>> = listOf(
        "PREHISTORIC" to listOf("rock art", "rock-art", "rock drawing", "petroglyph", "megalith", "stonehenge", "prehistoric", "neolithic", "paleolithic", "palaeolithic", "mounds", "dolmen", "cave painting"),
        "NATIONAL_PARK" to listOf("national park", "nature reserve", "natural reserve", "forest", "wilderness", "biosphere", "natural park", "game reserve"),
        "VOLCANO" to listOf("volcan"),
        "GLACIER" to listOf("glacier", "icefield"),
        "WATERFALL" to listOf("waterfall", "falls"),
        "CAVE" to listOf(" cave", "caves", "karst", "grotto"),
        "DESERT" to listOf("desert", " dunes"),
        "MOUNTAIN_PEAK" to listOf("mountain", " mount ", "alps", "massif", "peak"),
        "ISLAND" to listOf("islands", " island", "archipelago", "atoll"),
        "SACRED" to listOf("cathedral", "church", "basilica", "abbey", "monaster", "convent", "mosque", "temple", "pagoda", "synagogue", "shrine", "mission", "sanctuary", "priory", "minster", "stupa", "pilgrimage"),
        "RUINS" to listOf("ruins", "archaeological", "archeological", "ancient", "roman", "necropolis", "limes", "acropolis", "forum", "amphitheatre", "pompeii", "petra", "carthage"),
        "CASTLE" to listOf("castle", "fortress", "fort ", "forts", "citadel", "fortification", "kremlin", "walls", "walled", "bastion", "defensive"),
        "INDUSTRIAL" to listOf("bridge", "canal", "aqueduct", "railway", "industrial", "mining", "mines", " mine ", "saltworks", "ironworks", "viaduct", "lighthouse", "dam "),
        "OLD_TOWN" to listOf("historic centre", "historic center", "old town", "medina", "historic town", "city of", "town of", "old city", "historic district", "historic city", "quarter", "bazaar", "villages"),
        "MONUMENT" to listOf("palace", "monument", "tomb", "mausole", "pyramid", "memorial", "opera", "theatre", "museum", "library", "university", "architecture", "works of", "tower", "gate", "house"),
        "LANDSCAPE" to listOf("landscape", "garden", "vineyard", "terraces", "cultural", "lake", "delta", "coast", "reef", "wadden", "bay", "wetland", "park", "valley", "river")
    )

    /** A collection thumbnail hint; never replaces a more specific stored category. */
    fun collectionHint(categoryCode: String?, canonicalName: String): String? {
        if (categoryCode != null && categoryCode != "LANDMARK") return null
        // Explicit presentation exceptions for curated names not covered by the generic keywords.
        return when (canonicalName.trim().lowercase()) {
            "great wall of china" -> "CASTLE"
            "louvre museum", "louvre" -> "MONUMENT"
            "notre-dame de paris", "notre-dame cathedral", "notre dame de paris" -> "SACRED"
            else -> classify(canonicalName)
        }
    }

    /** The pin category code for [englishName], or `null` when no rule matches. First matching rule wins; the order above is deliberate. */
    fun classify(englishName: String): String? {
        val normalized = englishName.trim().lowercase()
        verifiedNames[normalized]?.let { return it }
        val name = " " + normalized + " "
        // A named wooden church in a mountain region is still a church, not a peak.
        if ("wooden church" in name || "wooden tserkva" in name) return "SACRED"
        return rules.firstOrNull { (_, words) -> words.any { it in name } }?.first
    }
}
