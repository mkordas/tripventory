package io.tripventory.publicweb.catalogue

import kotlin.random.Random

/**
 * Deterministic catalogue-backed engines for Where Next (R5), Travel DNA (R7),
 * and seeded Flag / Airport Quizzes (R10). Kept separate from `PublicCatalogueFacade`
 * so every Kotlin file stays compact and well below the 48 KB rule.
 */
object PublicCatalogueEngines {

    private val ISLAND_KEYS = setOf(
        "ISL", "IRL", "GBR", "MLT", "CYP", "JPN", "PHL", "IDN", "NZL", "MDG", "CUB", "JAM",
        "DOM", "HTI", "BHS", "BRB", "LCA", "ATG", "GRD", "KNA", "VCT", "TTO", "CPV", "STP",
        "COM", "SYC", "MUS", "MDV", "LKA", "SGP", "TWN", "FJI", "TON", "WSM", "VUT", "SLB",
        "KIR", "MHL", "FSM", "PLW", "NRU", "TUV", "AUS", "GRL", "FRO", "BMU", "ABW", "CUW",
    )
    private val REMOTE_KEYS = setOf(
        "ATA", "GRL", "SJM", "SVALBARD", "JAN_MAYEN", "BVT", "SGS", "ATF", "HMD", "FLK",
        "PCN", "TKL", "NIU", "SHN", "SAINT_HELENA_ISLAND", "ASCENSION_ISLAND", "TRISTAN_DA_CUNHA",
        "KIR", "TUV", "NRU", "PLW", "MNG", "BTN",
    )
    private val NORDIC_KEYS = setOf("ISL", "NOR", "SWE", "FIN", "DNK", "GRL", "FRO", "ALA", "SJM", "SVALBARD", "JAN_MAYEN")

    fun isIslandKey(mapKey: String): Boolean = mapKey in ISLAND_KEYS
    fun isRemoteKey(mapKey: String): Boolean = mapKey in REMOTE_KEYS
    fun isNordicKey(mapKey: String): Boolean = mapKey in NORDIC_KEYS

    fun evaluateTravelDna(
        catalogue: PublicCatalogueFacade,
        selectedKeys: Set<String>,
    ): List<TravelDnaArchetype> {
        val selected = selectedKeys.mapNotNull { catalogue.countriesByKey[it] }
        if (selected.isEmpty()) return emptyList()
        val byContinent = selected.groupingBy { it.continentCode }.eachCount()
        val continentCount = byContinent.keys.size
        val microCount = selected.count { it.isMicrostate }
        val islandCount = selected.count { it.mapKey in ISLAND_KEYS }
        val remoteCount = selected.count { it.mapKey in REMOTE_KEYS }
        val europeCount = byContinent["EU"] ?: 0
        val asiaCount = byContinent["AS"] ?: 0
        val nordicCount = selected.count { it.mapKey in NORDIC_KEYS }
        val results = mutableListOf<TravelDnaArchetype>()

        if (selected.size >= 50) {
            results += TravelDnaArchetype(
                "world-collector", "World Collector", "Kolekcjoner świata",
                "${selected.size} territories reached across $continentCount continents.",
                "Odwiedzone terytoria: ${selected.size} na $continentCount kontynentach.",
                selected.size, 50,
            )
        }
        if (continentCount >= 4) {
            results += TravelDnaArchetype(
                "continental-explorer", "Continental Explorer", "Odkrywca kontynentów",
                "Travels span $continentCount distinct continents.",
                "Podróże obejmują $continentCount różne kontynenty.",
                continentCount, 4,
            )
        }
        if (islandCount >= 3 && islandCount.toDouble() / selected.size >= 0.35) {
            results += TravelDnaArchetype(
                "island-collector", "Island Collector", "Kolekcjoner wysp",
                "$islandCount of ${selected.size} selected territories are island states or archipelagos.",
                "$islandCount z ${selected.size} wybranych terytoriów to wyspy lub archipelagi.",
                islandCount, 3,
            )
        }
        if (remoteCount >= 2) {
            results += TravelDnaArchetype(
                "remote-explorer", "Remote Explorer", "Odkrywca krańców świata",
                "Includes $remoteCount remote or sparsely populated territories.",
                "Obejmuje $remoteCount odległe lub słabo zaludnione terytoria.",
                remoteCount, 2,
            )
        }
        if (microCount >= 3) {
            results += TravelDnaArchetype(
                "microstate-hunter", "Microstate Hunter", "Łowca mikropaństw",
                "Includes $microCount microstates or enclaves from Tripventory's canonical set.",
                "Obejmuje $microCount mikropaństw lub enklaw z kanonicznego zestawu.",
                microCount, 3,
            )
        }
        if (nordicCount >= 3) {
            results += TravelDnaArchetype(
                "northern-soul", "Northern Soul", "Dusza północy",
                "Reached $nordicCount Nordic or high-latitude territories.",
                "Odwiedzono $nordicCount nordyckich lub północnych terytoriów.",
                nordicCount, 3,
            )
        }
        if (europeCount >= 6 && europeCount.toDouble() / selected.size >= 0.55) {
            results += TravelDnaArchetype(
                "european-specialist", "European Specialist", "Specjalista od Europy",
                "$europeCount of ${selected.size} selected territories are in Europe.",
                "$europeCount z ${selected.size} wybranych terytoriów leży w Europie.",
                europeCount, 6,
            )
        }
        if (asiaCount >= 5 && asiaCount.toDouble() / selected.size >= 0.45) {
            results += TravelDnaArchetype(
                "asia-explorer", "Asia Specialist", "Specjalista od Azji",
                "$asiaCount of ${selected.size} selected territories are in Asia.",
                "$asiaCount z ${selected.size} wybranych terytoriów leży w Azji.",
                asiaCount, 5,
            )
        }
        if (results.isEmpty()) {
            val topCont = byContinent.maxByOrNull { it.value }?.key
            val contEn = catalogue.continents.firstOrNull { it.code == topCont }?.nameEn ?: "World"
            val contPl = catalogue.continents.firstOrNull { it.code == topCont }?.namePl ?: "Świat"
            results += TravelDnaArchetype(
                "emerging-atlas", "Early Explorer", "Początkujący odkrywca",
                "Starting with ${selected.size} selected territories, strongest footprint in $contEn.",
                "Początek atlasu: ${selected.size} wybranych terytoriów, najsilniejszy ślad: $contPl.",
                selected.size, 1,
            )
        }
        return results.sortedWith(compareByDescending<TravelDnaArchetype> { it.evidenceCount }.thenBy { it.id })
    }

    fun whereNext(
        catalogue: PublicCatalogueFacade,
        selectedKeys: Set<String>,
        excludeSlugs: Set<String>,
        offset: Int,
    ): List<WhereNextSlot> {
        val visitedContinents = selectedKeys.mapNotNull { catalogue.countriesByKey[it]?.continentCode }.toSet()
        val eligible = catalogue.places.filter { p ->
            p.slug !in excludeSlugs && p.countryKeys.none { it in selectedKeys }
        }.sortedWith(compareByDescending<PublicPlace> { it.score?.totalOutOf100 ?: -1.0 }.thenBy { it.slug })

        val familiarPool = eligible.filter { p ->
            visitedContinents.isEmpty() || p.countryKeys.any { catalogue.countriesByKey[it]?.continentCode in visitedContinents }
        }
        val differentPool = eligible.filter { p ->
            visitedContinents.isNotEmpty() && p.countryKeys.all { catalogue.countriesByKey[it]?.continentCode !in visitedContinents }
        }.ifEmpty { eligible.filter { it.category != familiarPool.firstOrNull()?.category } }

        val familiar = familiarPool.getOrNull(offset)
        val different = differentPool.filter { it.slug != familiar?.slug }.getOrNull(offset)
        val extraordinary = eligible.filter { it.slug != familiar?.slug && it.slug != different?.slug }.getOrNull(offset)
        val differentContinents = different?.countryKeys.orEmpty().mapNotNull { catalogue.countriesByKey[it]?.continentCode }
        val newContinent = visitedContinents.isNotEmpty() && differentContinents.isNotEmpty() &&
            differentContinents.all { it !in visitedContinents }

        return listOf(
            WhereNextSlot(
                slot = "familiar",
                place = familiar,
                reasonEn = if (visitedContinents.isEmpty()) "A starting point from our ranked selection." else "A highlight in a continent already on your map.",
                reasonPl = if (visitedContinents.isEmpty()) "Pomysł na początek z naszej listy polecanych miejsc." else "Ciekawe miejsce na kontynencie, który jest już na Twojej mapie.",
                exhausted = familiar == null,
            ),
            WhereNextSlot(
                slot = "different",
                place = different,
                reasonEn = if (newContinent) "Discover a continent not yet on your map." else "Another direction for your next trip.",
                reasonPl = if (newContinent) "Odkryj kontynent, którego nie ma jeszcze na Twojej mapie." else "Inny pomysł na kolejną podróż.",
                exhausted = different == null,
            ),
            WhereNextSlot(
                slot = "extraordinary",
                place = extraordinary,
                reasonEn = "Another destination from our ranked selection.",
                reasonPl = "Kolejny kierunek z naszej listy polecanych miejsc.",
                exhausted = extraordinary == null,
            ),
        )
    }

    fun generateQuiz(
        catalogue: PublicCatalogueFacade,
        type: String,
        locale: PublicLocale,
        seed: Long,
        count: Int = 10,
    ): List<QuizQuestion> {
        val rng = Random(seed)
        return if (type == "airports") {
            val pool = catalogue.airports.filter { it.nameIsVerified && it.iata.length == 3 }.distinctBy { it.iata }
            val chosen = pool.shuffled(rng).take(count)
            chosen.mapIndexed { idx, target ->
                val distractors = pool.filter { it.iata != target.iata }.shuffled(rng).take(3)
                val options = (listOf(target) + distractors).shuffled(rng)
                val ansIdx = options.indexOfFirst { it.iata == target.iata }
                val countryHint = target.countryKey?.let { catalogue.countriesByKey[it]?.name(locale) }
                QuizQuestion(
                    id = "ap-${idx}-${target.iata}",
                    prompt = if (locale == PublicLocale.PL) "Które lotnisko ma kod IATA ${target.iata}?" else "Which airport uses IATA code ${target.iata}?",
                    choices = options.map { it.name },
                    answerIndex = ansIdx,
                    explanation = listOfNotNull("${target.iata} = ${target.name}", target.icao?.let { "ICAO: $it" }, countryHint).joinToString(" · "),
                )
            }
        } else {
            val pool = catalogue.countries.filter { it.isIso && !it.isoAlpha2.isNullOrBlank() }
            val chosen = pool.shuffled(rng).take(count)
            chosen.mapIndexed { idx, target ->
                val distractors = pool.filter { it.mapKey != target.mapKey }.shuffled(rng).take(3)
                val options = (listOf(target) + distractors).shuffled(rng)
                val ansIdx = options.indexOfFirst { it.mapKey == target.mapKey }
                QuizQuestion(
                    id = "fl-${idx}-${target.mapKey}",
                    prompt = target.flagEmoji(),
                    choices = options.map { it.name(locale) },
                    answerIndex = ansIdx,
                    explanation = listOfNotNull(target.name(locale), target.capitalEn?.let { if (locale == PublicLocale.PL) "Stolica: $it" else "Capital: $it" }, target.isoAlpha2).joinToString(" · "),
                )
            }
        }
    }
}
