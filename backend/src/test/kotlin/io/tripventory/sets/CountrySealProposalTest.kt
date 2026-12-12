package io.tripventory.sets

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tools.jackson.module.kotlin.jacksonObjectMapper

/**
 * TV-348: validates the owner-approved country-seal proposal without publishing it.
 *
 * Test-only: the proposal JSON and the locale table live under `docs/product/` and never enter runtime.
 * Every member ISO3 must resolve to a canonical territorial unit in `catalogue/iso-territories.json`.
 * The reviewed resolution table is written to `docs/product/country-seals-resolution.tsv`.
 * Regenerate it with `COUNTRY_SEALS_REGENERATE=1 scripts/check.sh backend '*CountrySealProposal*'`.
 */
class CountrySealProposalTest {

    private val docsDir = File("../docs/product")
    private val proposalFile = File(docsDir, "country-seals-proposal.json")
    private val voiceFile = File(docsDir, "NEXT_HORIZON_COUNTRY_SEALS_VOICE.md")
    private val resolutionFile = File(docsDir, "country-seals-resolution.tsv")

    private val proposal by lazy { jacksonObjectMapper().readTree(proposalFile.readText(Charsets.UTF_8)) }
    private val groups by lazy {
        val result = ArrayList<tools.jackson.databind.JsonNode>()
        for (node in proposal.get("groups")) result.add(node)
        result
    }
    private val sources by lazy { proposal.get("sources") }

    private val canonicalIso3 by lazy {
        val text = javaClass.classLoader.getResourceAsStream("catalogue/iso-territories.json")!!
            .use { String(it.readBytes(), Charsets.UTF_8) }
        val codes = HashSet<String>()
        for (node in jacksonObjectMapper().readTree(text).get("territories")) codes.add(node.get("isoAlpha3").asString())
        codes
    }

    /** Slug → the seven locale labels in table order EN, PL, DE, ES, FR, IT, PT. */
    private val voiceLabels by lazy {
        val labels = linkedMapOf<String, List<String>>()
        voiceFile.readLines(Charsets.UTF_8).forEach { line ->
            if (!line.startsWith("|")) return@forEach
            val cells = line.split("|").drop(1).dropLast(1).map { it.trim() }
            if (cells.size != 8 || cells[0] == "Stable slug" || cells[0].startsWith("---")) return@forEach
            labels[cells[0]] = cells.drop(1)
        }
        labels
    }

    /**
     * Reviewed exceptions from the TV-348 spec. A group with an exception is withheld from publication
     * until a later reviewed edition resolves it. Keys are group ids.
     */
    private val exceptions = mapOf(
        "scandinavia" to "Editorial subset of the Nordic Five (S1); owner decides whether both ship",
        "europe_microstates" to "VAT included; TV-231 microstates set has 16 members and differs",
        "landlocked_world" to "VAT (enclave) included; Factbook landlocked field not re-checked offline",
        "island_nations" to "Shared-island states IRL, PNG, TLS, DOM, HTI included; Factbook island field not re-checked offline",
        "giants" to "Factbook area ranking not re-checked offline",
        "equator_line" to "Crossing not confirmed: catalogue stores centre points only, no polygons",
        "greenwich_line" to "Crossing not confirmed: catalogue stores centre points only, no polygons",
        "asean" to "TLS membership date not recorded in the source list",
        "mercosur" to "BOL membership date not recorded in the source list; Venezuela suspended and excluded",
    )

    @Test
    fun `proposal resolves 45 unique groups with sources, labels and canonical members`() {
        assertEquals(45, groups.size, "proposal group count")
        val ids = groups.map { it.get("id").asString() }
        assertEquals(ids.size, ids.toSet().size, "duplicate group slug")
        for (group in groups) {
            val id = group.get("id").asString()
            assertTrue(group.get("en")?.asString().orEmpty().isNotBlank(), "$id: missing EN label")
            assertTrue(group.get("pl")?.asString().orEmpty().isNotBlank(), "$id: missing PL label")
            assertTrue(sources.get(group.get("source").asString()) != null, "$id: unknown source")
            val members: List<String> = memberIso3(group)
            assertTrue(members.isNotEmpty(), "$id: no members")
            assertEquals(members.size, members.toSet().size, "$id: duplicate member")
            for (iso3 in members) {
                assertTrue(iso3 in canonicalIso3, "$id: $iso3 does not resolve to a canonical territorial unit")
            }
        }
    }

    @Test
    fun `every slug has seven non-blank compact locale labels in the voice table`() {
        // The voice table holds compact display labels, deliberately shorter than the manifest's full names.
        // Only presence is enforced here; the EN/PL wording differences are reviewed by the owner, not asserted.
        for (group in groups) {
            val id = group.get("id").asString()
            val labels = requireNotNull(voiceLabels[id]) { "$id: missing from the locale table" }
            assertEquals(7, labels.size, "$id: locale count")
            assertTrue(labels.all { it.isNotBlank() }, "$id: blank locale label")
        }
        assertEquals(groups.size, voiceLabels.size, "locale table has rows not in the manifest")
    }

    @Test
    fun `reviewed resolution table matches the proposal`() {
        val expected = buildResolutionTsv()
        if (System.getenv("COUNTRY_SEALS_REGENERATE") == "1") {
            resolutionFile.writeText(expected, Charsets.UTF_8)
        }
        assertEquals(expected, resolutionFile.readText(Charsets.UTF_8), "regenerate with COUNTRY_SEALS_REGENERATE=1")
    }

    private fun memberIso3(group: tools.jackson.databind.JsonNode): List<String> {
        val result = ArrayList<String>()
        for (node in group.get("members")) result.add(node.asString())
        return result
    }

    private fun buildResolutionTsv(): String {
        val out = StringBuilder("slug\tmember_iso3\tcanonical_id\tstatus\texception\n")
        for (group in groups) {
            val id = group.get("id").asString()
            val exception = exceptions[id].orEmpty()
            val status = if (exception.isEmpty()) "OK" else "EXCEPTION"
            for (iso3 in memberIso3(group)) {
                out.append(id).append('\t').append(iso3).append('\t').append(iso3).append('\t')
                    .append(status).append('\t').append(exception).append('\n')
            }
        }
        return out.toString()
    }
}
