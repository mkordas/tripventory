package io.tripventory.sights.application

import io.tripventory.geography.unesco.UnescoCatalogLoader
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.core.annotation.Order
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID
import java.nio.charset.StandardCharsets

/** Publishes subattractions after both curated and UNESCO imports; reuse the actual canonical property owner. */
@Service
@Order(21)
class AttractionAchievementCatalogSyncService(
    private val loader: AttractionAchievementCatalogLoader,
    private val repository: AttractionAchievementRepository,
    private val jdbc: JdbcTemplate,
) : ApplicationRunner {
    @Transactional
    override fun run(args: ApplicationArguments) = sync()

    @Transactional
    fun sync() {
        val parents = jdbc.query(
            """SELECT external_id, geo_entity_id FROM geo_entity_external_id WHERE source_code = ?""".trimIndent(),
            { rs, _ -> rs.getString(1) to rs.getObject(2, UUID::class.java) }, UnescoCatalogLoader.SOURCE_CODE,
        ).toMap()
        repository.syncCatalog(loader.load(parents))
        syncSuccessors(parents)
    }

    /**
     * Reviewed replacement edges, not a transfer of evidence. On a fresh database
     * the retired definition may never have existed; there is then nothing to link.
     * Retain existing edges even if their source file is later shortened.
     */
    private fun syncSuccessors(unescoParents: Map<String, UUID>) {
        val path = "catalogue/attraction-achievement-successors.tsv"
        val rows = requireNotNull(javaClass.classLoader.getResourceAsStream(path)).bufferedReader(StandardCharsets.UTF_8)
            .use { it.readLines().filter(String::isNotBlank) }
        require(rows.firstOrNull() == "previous_parent_slug\tprevious_slug\tsuccessor_parent_slug\tsuccessor_slug")
        val curated = jdbc.query(
            "SELECT external_id, geo_entity_id FROM geo_entity_external_id WHERE source_code = 'TRIPVENTORY_CURATED_SIGHT'",
            { rs, _ -> rs.getString(1) to rs.getObject(2, UUID::class.java) }
        ).toMap()
        fun parent(slug: String): UUID = requireNotNull(
            if (slug.startsWith("unesco-")) unescoParents[slug.removePrefix("unesco-")] else curated[slug]
        ) { "Unknown successor catalogue parent $slug" }
        val seenPrevious = hashSetOf<Pair<UUID, String>>()
        val seenSuccessor = hashSetOf<Pair<UUID, String>>()
        rows.drop(1).forEach { line ->
            val columns = line.split('\t')
            require(columns.size == 4 && columns.all { it.matches(Regex("[a-z0-9]+(-[a-z0-9]+)*")) })
            val (oldParent, oldSlug, newParent, newSlug) = columns
            val previous = parent(oldParent) to oldSlug
            val successor = parent(newParent) to newSlug
            require(previous != successor && seenPrevious.add(previous) && seenSuccessor.add(successor))
            require(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM published_attraction_achievement WHERE parent_geo_entity_id = ? AND slug = ?)",
                Boolean::class.java, successor.first, successor.second
            ) == true) { "Unpublished successor: $newParent/$newSlug" }
            require(jdbc.queryForObject(
                "SELECT NOT EXISTS(SELECT 1 FROM published_attraction_achievement WHERE parent_geo_entity_id = ? AND slug = ?)",
                Boolean::class.java, previous.first, previous.second
            ) == true) { "Replacement predecessor must remain unpublished: $oldParent/$oldSlug" }
            jdbc.update(
                """INSERT INTO attraction_achievement_successor(previous_parent_id, previous_slug, successor_parent_id, successor_slug)
                   SELECT parent_geo_entity_id, slug, ?, ? FROM attraction_achievement
                    WHERE parent_geo_entity_id = ? AND slug = ?
                   ON CONFLICT (previous_parent_id, previous_slug) DO NOTHING""".trimIndent(),
                successor.first, successor.second, previous.first, previous.second
            )
            require(jdbc.queryForObject(
                """SELECT NOT EXISTS (SELECT 1 FROM attraction_achievement_successor
                    WHERE previous_parent_id = ? AND previous_slug = ?
                      AND (successor_parent_id, successor_slug) <> (?, ?))""".trimIndent(),
                Boolean::class.java, previous.first, previous.second, successor.first, successor.second
            ) == true) { "Cannot silently reassign a historical achievement successor" }
        }
        require(seenPrevious.intersect(seenSuccessor).isEmpty()) { "Chained achievement successors are not supported" }
        require(jdbc.queryForObject(
            """SELECT NOT EXISTS (
                SELECT 1 FROM attraction_achievement_successor a JOIN attraction_achievement_successor b
                  ON (a.successor_parent_id, a.successor_slug) = (b.previous_parent_id, b.previous_slug)
            )""".trimIndent(), Boolean::class.java
        ) == true) { "Chained historical achievement successors are not supported" }
    }
}
