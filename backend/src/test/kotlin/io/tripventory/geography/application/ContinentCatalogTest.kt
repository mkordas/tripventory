package io.tripventory.geography.application

import io.tripventory.shared.domain.TravelContinent
import java.security.MessageDigest
import java.util.HexFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.ObjectNode

class ContinentCatalogTest {
    private val catalog = ContinentCatalogLoader.loadResource()
    private val canonical = ContinentCatalogLoader.canonicalTerritoryCodes()
    private val mapper = JsonMapper.builder().build()
    private val raw = resource(ContinentCatalogLoader.RESOURCE)
    private val snapshot = resource("catalogue/m49-geographic-regions-2026-12-12.tsv")

    private fun resource(path: String): String =
        checkNotNull(javaClass.classLoader.getResourceAsStream(path)).bufferedReader(Charsets.UTF_8).use { it.readText() }

    private fun reject(change: (ObjectNode) -> Unit) {
        val root = mapper.readTree(raw) as ObjectNode
        change(root)
        assertFails { ContinentCatalogLoader.parse(root.toString(), canonical) }
    }

    @Test
    fun fullCanonicalCoverage() {
        assertEquals(249, canonical.size)
        assertEquals(249, catalog.territories.size)
        assertEquals(canonical, catalog.territories.map { it.iso3 }.toSet())
        assertEquals(emptyList(), catalog.integrityErrors(canonical))
        assertTrue(catalog.territories.all { it.productContinent != null && it.unassignedReason == null })
    }

    @Test
    fun everyOfficialAssignmentMatchesPinnedSource() {
        val rows = snapshot.lineSequence().filter { it.isNotBlank() && !it.startsWith("#") }.drop(1)
            .map { it.split('\t') }.toList()
        assertEquals(248, rows.size)
        assertEquals(canonical - "TWN", rows.map { it[0] }.toSet())
        rows.forEach { (iso, region, subregion) ->
            val assignment = assertNotNull(catalog.assignmentOf(iso))
            assertEquals(region, assignment.m49Region, iso)
            assertEquals(subregion.takeUnless { it == "-" }, assignment.m49Subregion, iso)
            assertNull(assignment.extensionReason, iso)
        }
        val taiwan = assertNotNull(catalog.assignmentOf("TWN"))
        assertEquals("142", taiwan.m49Region)
        assertEquals("030", taiwan.m49Subregion)
        assertNotNull(taiwan.extensionReason)
    }

    @Test
    fun pinnedSourceChecksumMatchesGitBlob() {
        val bytes = snapshot.toByteArray(Charsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-1")
        digest.update("blob ${bytes.size}\u0000".toByteArray(Charsets.UTF_8))
        assertEquals(catalog.sourceSnapshotGitBlobSha, HexFormat.of().formatHex(digest.digest(bytes)))
    }

    @Test
    fun productContinentsMatchCuriositiesContract() {
        fun continent(iso: String) = catalog.assignmentOf(iso)?.productContinent
        assertEquals(TravelContinent.NA, continent("PAN"))
        assertEquals(TravelContinent.SA, continent("COL"))
        assertEquals(TravelContinent.NA, continent("MEX"))
        assertEquals(TravelContinent.NA, continent("ABW"))
        assertEquals(TravelContinent.EU, continent("FRA"))
        assertEquals(TravelContinent.SA, continent("GUF"))
        assertEquals(TravelContinent.NA, continent("USA"))
        assertEquals(TravelContinent.OC, continent("GUM"))
        assertEquals(TravelContinent.AN, continent("ATA"))
        val six = listOf("USA", "BRA", "POL", "JPN", "KEN", "AUS").map(::continent).toSet()
        assertEquals(setOf(TravelContinent.AF, TravelContinent.AS, TravelContinent.EU,
            TravelContinent.NA, TravelContinent.SA, TravelContinent.OC), six)
        assertEquals(TravelContinent.entries.toSet(), six + continent("ATA"))
        assertEquals(TravelContinent.entries.toSet(), catalog.territories.mapNotNull { it.productContinent }.toSet())
        assertNull(catalog.assignmentOf("ZZZ"))
    }

    @Test
    fun rejectsDuplicateTerritoriesAndRegionCodes() {
        listOf("territories", "m49Regions", "m49Subregions").forEach { field ->
            reject { root -> root.withArray(field).add(root.withArray(field).get(0)) }
        }
    }

    @Test
    fun rejectsMissingAndUnknownTerritories() {
        reject { it.withArray("territories").remove(0) }
        reject { (it.withArray("territories").get(0) as ObjectNode).put("isoAlpha3", "ZZZ") }
    }

    @Test
    fun rejectsIncorrectJsonTypesAndVersion() {
        reject { it.put("schemaVersion", 1.5) }
        reject { it.put("schemaVersion", "1") }
        reject { it.put("unassigned", false) }
        reject { (it.withArray("territories").get(0) as ObjectNode).put("m49Region", 19) }
        reject { (it.withArray("territories").get(0) as ObjectNode).remove("m49Subregion") }
        reject { (it.withArray("territories").get(0) as ObjectNode).put("m49Subregion", "") }
        assertFails {
            ContinentCatalogLoader.parse(raw.replaceFirst("\"schemaVersion\": 1,", "\"schemaVersion\": 1, \"schemaVersion\": 1,"), canonical)
        }
    }

    @Test
    fun rejectsInvalidReasonsAndParentLinks() {
        reject { (it.get("unassigned") as ObjectNode).put("ZZZ", "orphan") }
        reject { (it.get("unassigned") as ObjectNode).put("ABW", "") }
        reject { (it.get("unassigned") as ObjectNode).put("ABW", "already assigned") }
        reject { (it.get("extensions") as ObjectNode).put("TWN", false) }
        reject { (it.withArray("territories").get(0) as ObjectNode).put("m49Region", "142") }
        reject { (it.withArray("m49Subregions").get(0) as ObjectNode).put("m49Region", "999") }
        reject {
            val ata = it.withArray("territories").first { node -> node.get("isoAlpha3").asText() == "ATA" } as ObjectNode
            ata.put("m49Region", "019")
            ata.put("m49Subregion", "005")
        }
    }

    @Test
    fun explicitlyUnknownFutureTerritoryCanBeRepresentedButNotAwarded() {
        val root = mapper.readTree(raw) as ObjectNode
        val row = root.withArray("territories").addObject()
        row.put("isoAlpha3", "ZZZ")
        row.putNull("m49Region")
        row.putNull("m49Subregion")
        (root.get("unassigned") as ObjectNode).put("ZZZ", "No reviewed placement")
        val future = ContinentCatalogLoader.parse(root.toString(), canonical + "ZZZ")
        assertNull(assertNotNull(future.assignmentOf("ZZZ")).productContinent)
    }
}
