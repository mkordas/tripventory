package io.tripventory.sets

import io.tripventory.countries.application.CountryCategoryRules
import io.tripventory.geography.application.ContinentCatalogLoader
import io.tripventory.sets.application.WorldSetCatalogLoader
import java.io.File
import java.net.URI
import java.time.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.JsonNode
import tools.jackson.module.kotlin.jacksonObjectMapper

/** TV-348: offline review only. No runtime catalogue or awards are created here. */
class CountrySealProposalTest {
    private val docs = File("../docs/product")
    private val mapper = jacksonObjectMapper()
    private val proposal = json(File(docs, "country-seals-proposal.json").readText())
    private val evidence = json(File(docs, "country-seals-evidence.json").readText())
    private val groups = proposal.array("groups")
    private val reviews = uniqueIndex(evidence.array("groups"), "slug")
    private val territories = json(resource("catalogue/iso-territories.json")).array("territories")
    private val canonical = uniqueIndex(territories, "isoAlpha3")
    private val catalogue by lazy { WorldSetCatalogLoader().catalog }
    private val achievements = json(resource("catalogue/achievements.json"))
    private val countryCuriosities = json(File(docs, "curiosities.json").readText()).array("curiosities").filter {
        it.field("kind") == "ALL_OF" && it.get("params")?.get("type")?.asString() == "COUNTRY"
    }

    companion object {
        /** Explicit maintainer command; ordinary tests never write files. */
        @JvmStatic
        fun main(args: Array<String>) {
            require(args.isEmpty())
            val review = CountrySealProposalTest()
            review.approvedEditionHasUniqueCanonicalMembersAndEvidence()
            review.compactLabelsHaveExactlyOneRowPerSlugAndSevenLocales()
            review.assertNoWorldSetAlias()
            val resolution = review.resolution()
            val overlaps = review.overlaps()
            File(review.docs, "country-seals-resolution.tsv").writeText(resolution)
            File(review.docs, "country-seals-overlaps.tsv").writeText(overlaps)
        }
    }

    @Test
    fun approvedEditionHasUniqueCanonicalMembersAndEvidence() {
        assertEquals("2026-12-11", proposal.field("edition"))
        assertEquals(proposal.field("edition"), evidence.field("edition"))
        assertTrue(LocalDate.parse(evidence.field("reviewedOn")) >= LocalDate.parse(proposal.field("edition")))
        assertEquals(81, groups.size)
        assertEquals(uniqueIndex(groups, "id").keys, reviews.keys)
        uniqueIndex(territories, "isoAlpha2")
        uniqueIndex(territories, "mapKey")
        assertEquals(groups.size, groups.map { members(it).toSet() }.toSet().size, "duplicate member sets")
        assertEquals(groups.size, groups.map { it.field("icon") }.toSet().size, "duplicate emblem keys")
        for (group in groups) {
            val slug = group.field("id")
            assertTrue(slug.matches(Regex("[a-z][a-z0-9_]*")), slug)
            listOf("en", "pl", "region", "scope", "motif", "icon").forEach { group.field(it) }
            val source = requireNotNull(proposal.get("sources").get(group.field("source"))) { "$slug: missing source" }
            source.field("description")
            val uri = URI.create(source.field("url"))
            assertTrue(uri.scheme == "https" && !uri.host.isNullOrBlank(), "$slug: invalid source URL")
            val codes = members(group)
            assertTrue(codes.isNotEmpty(), "$slug: empty membership")
            assertEquals(codes.size, codes.toSet().size, "$slug: duplicate member")
            for (code in codes) {
                assertTrue(code.matches(Regex("[A-Z]{3}")), "$slug: invalid ISO3 $code")
                val territory = canonical.getValue(code)
                assertTrue("ISO_3166_1_ENTITY" in CountryCategoryRules.categoryCodes(territory.field("isoAlpha2")), "$slug: not ISO-249")
            }
            val review = reviews.getValue(slug)
            assertEquals(group.field("source"), review.field("source"), slug)
            assertEquals(source.field("url"), review.field("sourceUrl"), "$slug: source evidence drift")
            val reviewedOn = LocalDate.parse(review.field("reviewedOn"))
            assertTrue(reviewedOn >= LocalDate.parse(proposal.field("edition")) &&
                reviewedOn <= LocalDate.parse(evidence.field("reviewedOn")), slug)
            for (link in review.array("corroboratingUrls")) {
                val corroboratingUri = URI.create(link.asString())
                assertTrue(corroboratingUri.scheme == "https" && !corroboratingUri.host.isNullOrBlank(), slug)
            }
            assertEquals(group.field("scope"), review.field("scope"), slug)
            assertEquals(codes.toSet(), members(review).toSet(), "$slug: membership differs from reviewed checklist")
            assertEquals(members(review).size, members(review).toSet().size, "$slug: duplicate reviewed member")
            assertTrue(review.field("basis") in setOf("APPROVED_EDITORIAL_SCOPE", "REFERENCE_MEMBERSHIP", "GEOMETRY_AND_REFERENCE"))
            review.field("note")
            val status = review.field("status")
            val exception = requireNotNull(review.get("exception")).asString()
            assertTrue(status == "OK" && exception.isEmpty() || status == "EXCEPTION" && exception.isNotBlank(), slug)
        }
    }

    @Test
    fun expandedRegionalSealsUseFrozenDistinctMembership() {
        val bySlug = uniqueIndex(groups, "id")
        fun codes(slug: String) = members(bySlug.getValue(slug)).toSet()
        val m49 = ContinentCatalogLoader.loadResource()
        assertEquals(setOf("GBR", "IRL"), codes("britain_ireland"))
        assertEquals(setOf("ALB", "BIH", "BGR", "HRV", "GRC", "MNE", "MKD", "ROU", "SRB", "SVN"), codes("balkans"))
        assertEquals(m49.territories.filter { it.m49Subregion == "029" }.map { it.iso3 }.toSet(), codes("caribbean_complete"))
        assertEquals(m49.territories.filter { it.m49Subregion == "014" &&
            "UN_MEMBER_STATE" in CountryCategoryRules.categoryCodes(canonical.getValue(it.iso3).field("isoAlpha2"))
        }.map { it.iso3 }.toSet(), codes("eastern_africa_states"))
    }

    @Test
    fun languageWorldsResolveTerritoriesWithoutRegionalShortcuts() {
        val bySlug = uniqueIndex(groups, "id")
        fun codes(slug: String) = members(bySlug.getValue(slug)).toSet()
        assertTrue(setOf("MAC", "PRT").all { it in codes("lusophone_world") })
        assertTrue(setOf("PRI", "HKG", "SXM").all { it in codes("anglophone_world") })
        assertTrue(setOf("GLP", "MAF", "FRA").all { it in codes("francophone_world") })
        assertTrue(setOf("BES", "ABW", "CUW", "SXM").all { it in codes("dutch_world") })
        assertTrue("ALA" in codes("swedish_world"))
        assertTrue("PRI" in codes("hispanophone_world"))
        assertTrue("BES" !in codes("papiamento_world") && "BES" !in codes("anglophone_world"))
        assertTrue("ITA" !in codes("germanophone_world"))
        assertEquals(setOf("CHN", "HKG", "MAC", "SGP", "TWN"), codes("sinitic_world"))
    }

    @Test
    fun compactLabelsHaveExactlyOneRowPerSlugAndSevenLocales() {
        val labels = parseLabels(File(docs, "NEXT_HORIZON_COUNTRY_SEALS_VOICE.md").readText())
        assertEquals(groups.map { it.field("id") }.toSet(), labels.keys)
        for (group in groups) {
            val row = labels.getValue(group.field("id"))
            assertEquals(group.field("en"), row[0])
            assertEquals(group.field("pl"), row[1])
        }
        for (locale in 0 until 7) {
            assertEquals(groups.size, labels.values.map { it[locale].lowercase() }.toSet().size, "duplicate locale title")
        }
    }

    @Test
    fun canonicalKeysAndDecisionsMatchResolution() {
        assertEquals(resolution(), File(docs, "country-seals-resolution.tsv").readText())
    }

    @Test
    fun existingSetsAndAchievementFamiliesMatchOverlapReport() {
        assertEquals(overlaps(), File(docs, "country-seals-overlaps.tsv").readText())
        assertNoWorldSetAlias()
    }

    private fun assertNoWorldSetAlias() {
        val microstates = catalogue.microstates.map { it.iso3 }.toSet()
        assertTrue(groups.none { members(it).toSet() == microstates }, "existing World Set alias must not award twice")
        for (curiosity in countryCuriosities) {
            val codes = members(curiosity.get("params")).toSet()
            assertTrue(groups.none { members(it).toSet() == codes }, "existing Curiosity alias: " + curiosity.field("id"))
        }
    }

    @Test
    fun duplicateIdentitiesAndMalformedLabelsFailClosed() {
        val row = mapper.readTree("""{"id":"same"}""")
        assertThrows<IllegalArgumentException> { uniqueIndex(listOf(row, row), "id") }
        val header = "| Stable slug | EN | PL | DE | ES | FR | IT | PT |\n|---|---|---|---|---|---|---|---|\n"
        val valid = "| sample | a | b | c | d | e | f | g |\n"
        assertThrows<IllegalArgumentException> { parseLabels(header + valid + valid) }
        assertThrows<IllegalArgumentException> { parseLabels(header + "| sample | a |\n") }
    }

    private fun resolution(): String = buildString {
        append("slug\tmember_iso3\tcanonical_id\tstatus\texception\n")
        for (group in groups) {
            val slug = group.field("id")
            val review = reviews.getValue(slug)
            for (code in members(group)) {
                // mapKey is the stable catalogue lookup key, NOT a database UUID.
                appendLine(listOf(slug, code, canonical.getValue(code).field("mapKey"), review.field("status"),
                    requireNotNull(review.get("exception")).asString().ifEmpty { "-" }).joinToString("\t"))
            }
        }
    }

    private fun overlaps(): String = buildString {
        append("slug\tkind\ttarget\trelation\tshared_members\n")
        val microstates = catalogue.microstates.map { it.iso3 }.toSet()
        val sets = uniqueIndex(achievements.array("sets"), "id")
        val families = uniqueIndex(achievements.array("families"), "id").values
        val iso249 = canonical.filterValues { "ISO_3166_1_ENTITY" in CountryCategoryRules.categoryCodes(it.field("isoAlpha2")) }.keys
        val un193 = canonical.filterValues { "UN_MEMBER_STATE" in CountryCategoryRules.categoryCodes(it.field("isoAlpha2")) }.keys
        val continents = ContinentCatalogLoader.loadResource()
        val unByContinent = un193.groupBy { continents.assignmentOf(it)?.productContinent?.name }
        for (group in groups) {
            val slug = group.field("id")
            val codes = members(group).toSet()
            fun row(kind: String, target: String, relation: String, common: Set<String> = emptySet()) {
                appendLine(listOf(slug, kind, target, relation, common.sorted().joinToString(",").ifEmpty { "-" }).joinToString("\t"))
            }
            for (other in groups) {
                if (other == group) continue
                val otherCodes = members(other).toSet()
                if ((codes intersect otherCodes).isNotEmpty()) row("SEAL", other.field("id"), relation(codes, otherCodes), codes intersect otherCodes)
            }
            row("WORLD_SET", "microstates", relation(codes, microstates), codes intersect microstates)
            row("WORLD_SET", "world-capitals", "DISTINCT_ENTITY_TYPE")
            row("WORLD_SET", "world-top-cities-250", "DISTINCT_ENTITY_TYPE")
            for (family in families) {
                val setId = family.field("setId")
                require(setId in sets) { "unknown achievement set $setId" }
                val id = family.field("id")
                when (setId) {
                    "UN_193_COUNTRIES" -> row("ACHIEVEMENT", id, relation(codes, un193), codes intersect un193)
                    "ISO_249_TERRITORIES" -> row("ACHIEVEMENT", id, relation(codes, iso249), codes intersect iso249)
                    "EXTENDED_ATLAS_UNITS" -> row("ACHIEVEMENT", id, "LENS_DEPENDENT")
                    "AIRPORTS_RARE_OR_BETTER", "AIRPORTS_VAULTED", "AIRCRAFT_RARE_OR_BETTER",
                    "UNESCO_SITES", "UNESCO_CULTURAL", "UNESCO_NATURAL", "UNESCO_MIXED", "NATIONAL_CAPITALS", "ISLANDS_AND_NATURE", "HIGH_ALTITUDE_PLACES",
                    "POLAR_AND_HEMISPHERE_MARKS", "BORDER_CROSSINGS", "WORLD_ICONS_250", "WORLD_TOP_CITIES_250",
                    "AIRPORTS_MEGA_HUB", "AIRPORTS_EXTREME_APPROACH", "AIRPORTS_REMOTE_ISLAND",
                    "EQUATORIAL_BELT_PLACES",
                    "COMPLETED_FLIGHTS", "FLOWN_AIRPORTS", "FLOWN_ROUTES", "RECORDED_CARRIERS",
                    "CARRIER_COUNTRIES", "HISTORICAL_CARRIERS", "MULTI_CARRIER_ROUTES",
                    "KNOWN_AIRCRAFT_TYPES", "AIRCRAFT_FAMILIES", "AIRCRAFT_MANUFACTURERS",
                    "PROPELLER_FAMILIES", "CLASSIC_AIRCRAFT", "FLIGHT_MONTHS", "FLIGHT_YEARS",
                    "AIRPORT_COMPLETION_PL", "AIRPORT_COMPLETION_NL", "MULTI_AIRPORT_METROS",
                    "FLOWN_DISTANCE_KM", "BEST_YEAR_NEW_UN_COUNTRIES",
                    "FLOWN_M49_CONTINENT_PAIRS", "FLOWN_DOMESTIC_TERRITORIES", "PARALLEL_SERVED_CITY_ROUTES",
                    "CONSECUTIVE_DISCOVERY_YEARS", "COUNTED_PRESENCE_DECADES",
                    "UN_COUNTRIES_CAPITAL_CITY_CULTURAL_NATURAL", "UN_COUNTRIES_TWO_NON_CAPITAL_TOP_CITIES",
                    "CURATED_PLACES_ALL_FOUR_QUARTERS", "TEN_CURATED_POINTS_IN_FIFTY_KM",
                    "ISO_TERRITORIES_ENTERED_THREE_MODES", "ISLANDS_ARRIVED_BY_SEA",
                    "CONFIRMED_NATURAL_PHENOMENA", "CONFIRMED_NAMED_TRAILS", "CONFIRMED_NAMED_ROADS",
                    "BEST_GATEWAY_FOREIGN_TERRITORIES",
                    "FLOWN_MAKER_AIRBUS", "FLOWN_MAKER_BOEING", "FLOWN_MAKER_EMBRAER",
                    "FLOWN_MAKER_DHC", "FLOWN_MAKER_ATR", "FLOWN_MAKER_BOMBARDIER",
                    "FLOWN_MAKER_MCDONNELL_DOUGLAS", "FLOWN_MAKER_CESSNA", "FLOWN_MAKER_FOKKER",
                    "FLOWN_MAKER_SAAB", "FLOWN_MAKER_BEECHCRAFT", "FLOWN_MAKER_BAE_SYSTEMS",
                    "FLOWN_AIRCRAFT_SEATS_LT_100", "FLOWN_AIRCRAFT_SEATS_LT_50", "FLOWN_AIRCRAFT_SEATS_LT_25",
                    "FLOWN_AIRCRAFT_SEATS_LT_15", "FLOWN_AIRCRAFT_SEATS_LT_5" ->
                        row("ACHIEVEMENT", id, "DISTINCT_CRITERION")
                    "UN_CONTINENT_AF", "UN_CONTINENT_AS", "UN_CONTINENT_EU",
                    "UN_CONTINENT_NA", "UN_CONTINENT_SA", "UN_CONTINENT_OC" -> {
                        val continentMembers = unByContinent.getValue(setId.removePrefix("UN_CONTINENT_")).toSet()
                        check(continentMembers.size == sets.getValue(setId).get("total").asInt())
                        row("ACHIEVEMENT", id, relation(codes, continentMembers), codes intersect continentMembers)
                    }
                    else -> error("Review country-seal overlap for new achievement set $setId")
                }
            }
            for (curiosity in countryCuriosities) {
                val otherCodes = members(curiosity.get("params")).toSet()
                row("CURIOSITY", curiosity.field("id"), relation(codes, otherCodes), codes intersect otherCodes)
            }
        }
    }

    private fun relation(left: Set<String>, right: Set<String>): String = when {
        left == right -> "EQUAL"
        left.all { it in right } -> "SUBSET"
        right.all { it in left } -> "SUPERSET"
        (left intersect right).isEmpty() -> "DISJOINT"
        else -> "OVERLAP"
    }

    private fun parseLabels(text: String): Map<String, List<String>> {
        val rows = linkedMapOf<String, List<String>>()
        var headerSeen = false
        for (line in text.lineSequence().filter { it.startsWith("|") }) {
            val cells = line.split('|').drop(1).dropLast(1).map { it.trim() }
            require(line.endsWith("|") && cells.size == 8) { "Malformed locale row: $line" }
            if (cells.first() == "Stable slug") {
                require(!headerSeen && cells.drop(1) == listOf("EN", "PL", "DE", "ES", "FR", "IT", "PT"))
                headerSeen = true
            } else if (cells.all { it.matches(Regex("-{3,}")) }) {
                require(headerSeen)
            } else {
                require(headerSeen && cells.all { it.isNotBlank() })
                require(rows.put(cells.first(), cells.drop(1)) == null) { "Duplicate label: " + cells.first() }
            }
        }
        require(headerSeen)
        return rows
    }

    private fun uniqueIndex(nodes: List<JsonNode>, key: String): Map<String, JsonNode> {
        val index = linkedMapOf<String, JsonNode>()
        for (node in nodes) {
            val value = node.field(key)
            require(index.put(value, node) == null) { "Ambiguous $key: $value" }
        }
        return index
    }

    private fun members(node: JsonNode): List<String> = node.array("members").map { it.asString() }
    private fun JsonNode.array(key: String): List<JsonNode> {
        val array = requireNotNull(get(key)) { "Missing $key" }
        require(array.isArray) { "Expected array $key" }
        return (0 until array.size()).map { array.get(it) }
    }
    private fun JsonNode.field(key: String): String =
        requireNotNull(get(key)?.asString()?.takeIf { it.isNotBlank() }) { "Missing or blank $key" }

    private fun json(text: String): JsonNode = mapper.readTree(text)
    private fun resource(path: String): String =
        requireNotNull(javaClass.classLoader.getResourceAsStream(path)).bufferedReader(Charsets.UTF_8).use { it.readText() }
}
