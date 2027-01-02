package io.tripventory.geography

import io.tripventory.experience.application.ExperienceCatalogueSource
import io.tripventory.experience.application.ExperienceContentException
import io.tripventory.geography.application.AttractionSnapshotRow
import io.tripventory.geography.application.CitySnapshotRow
import io.tripventory.geography.application.PlaceSnapshotRepository
import io.tripventory.geography.application.PlaceSnapshotService
import io.tripventory.geography.application.VisitProfileCatalogLoader
import io.tripventory.sets.application.WorldSetCatalogLoader
import io.tripventory.shared.api.DetourWorthiness
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.core.io.support.PathMatchingResourcePatternResolver
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

class PlaceSnapshotExperienceTest {
    private val colosseum = UUID.fromString("a1a0a188-efdc-6a1d-2abe-b9980c45fb1c")
    private val unbound = UUID.fromString("20000000-0000-4000-8000-000000000001")

    // The test consumes the shipped research catalogue, whose verification dates
    // legitimately advance as new batches land. Anchor the test clock to its
    // latest authored date instead of the wall clock or a fixed historical date.
    private val latestResearchDate: LocalDate by lazy {
        val resolver = PathMatchingResourcePatternResolver(ExperienceCatalogueSource::class.java.classLoader)
        val directories = listOf("experience", "experience-factors", "experience-alternatives")
        directories.flatMap { directory ->
            resolver.getResources("classpath*:catalogue/$directory/*.tsv").flatMap { resource ->
                resource.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    val lines = reader.readLines().filter { it.isNotBlank() && !it.startsWith("#") }
                    val dateIndex = lines.first().split('\t').indexOf("verified_on")
                    require(dateIndex >= 0) { "Missing verified_on in ${resource.filename}" }
                    // Editorial estimates carry no research date.
                    lines.drop(1).mapNotNull { line -> line.split('\t')[dateIndex].takeIf { it.isNotEmpty() }?.let(LocalDate::parse) }
                }
            }
        }.maxOrNull() ?: error("No packaged Experience Intelligence research dates")
    }

    private fun row(id: UUID, lifecycle: String = "ACTIVE") = AttractionSnapshotRow(
        geoEntityId = id,
        name = "Synthetic $id",
        lifecycleStatus = lifecycle,
        latitude = 41.89,
        longitude = 12.49,
        categoryCode = "LANDMARK",
        annualVisitors = null,
        visitorsSource = null,
        nearestHubKm = null,
        elevationMeters = null,
        isRoadlessIsland = false,
        unescoRef = null,
        withinCityBoundaryParentId = null,
        worldSetCodes = listOf("WORLD_ICONS_250"),
        parentCountries = emptyList(),
    )

    private fun explore(
        today: String,
        rows: List<AttractionSnapshotRow>,
        experience: ExperienceCatalogueSource = ExperienceCatalogueSource(),
    ) = PlaceSnapshotService(
        object : PlaceSnapshotRepository {
            override fun loadWorldSetAttractions() = rows
            override fun loadCuratedAndTopCities(
                curatedIso3: Set<String>,
                curatedLowerNames: Set<String>,
                curatedGeoNamesIds: Set<Long>,
                maxCities: Int,
            ) = emptyList<CitySnapshotRow>()
        },
        WorldSetCatalogLoader(),
        cacheSeconds = 0,
        visitProfiles = VisitProfileCatalogLoader(),
        transactionManager = snapshotTestTransactionManager(),
        experience = experience,
        clock = Clock.fixed(Instant.parse("${today}T12:00:00Z"), ZoneOffset.UTC),
    ).snapshot().places.associate { it.geoEntityId to it.explore!! }

    @Test
    fun `PlaceSnapshot attaches a compact prose-free summary to active bound attractions only`() {
        val byId = explore(latestResearchDate.toString(), listOf(row(colosseum), row(unbound)))
        val metadata = byId.getValue(colosseum)
        val summary = requireNotNull(metadata.experience)
        assertEquals((1 shl 3) or (1 shl 4) or (1 shl 9), summary.bestMonthsMask)
        assertEquals(DetourWorthiness.WORLD_JOURNEY, summary.detourWorthiness)
        assertNull(byId.getValue(unbound).experience)

        val encoded = metadata.encoded()
        assertTrue("http" !in encoded)
        val overhead = encoded.length - metadata.copy(experience = null).encoded().length
        assertTrue(overhead in 1..256, "summary adds $overhead characters")

        assertNull(explore(latestResearchDate.toString(), listOf(row(colosseum, "CLOSED"))).getValue(colosseum).experience)
    }

    @Test
    fun `PlaceSnapshot still builds without summaries when guide content is invalid`() {
        val broken = object : ExperienceCatalogueSource() {
            override val boundEntityIds: Set<UUID> get() = throw ExperienceContentException("synthetic broken shard")
        }
        assertNull(explore(latestResearchDate.toString(), listOf(row(colosseum)), broken).getValue(colosseum).experience)
    }

    @Test
    fun `PlaceSnapshot drops stale profile facts`() {
        val summary = explore(latestResearchDate.plusYears(2).toString(), listOf(row(colosseum))).getValue(colosseum).experience
        assertNull(summary?.detourWorthiness)
        assertEquals(0, summary?.bestMonthsMask ?: 0)
    }
}
