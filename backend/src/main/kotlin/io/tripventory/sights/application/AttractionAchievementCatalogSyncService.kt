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
     * Reviewed replacement edges, not a transfer of evidence. A fresh database
     * may never have seen one or more retired definitions; their stable keys
     * still describe the succession. Retain all previously imported edges.
     */
    private fun syncSuccessors(unescoParents: Map<String, UUID>) {
        val curated = jdbc.query(
            "SELECT external_id, geo_entity_id FROM geo_entity_external_id WHERE source_code = 'TRIPVENTORY_CURATED_SIGHT'",
            { rs, _ -> rs.getString(1) to rs.getObject(2, UUID::class.java) }
        ).toMap()
        fun parent(slug: String): UUID = requireNotNull(
            if (slug.startsWith("unesco-")) unescoParents[slug.removePrefix("unesco-")] else curated[slug]
        ) { "Unknown successor catalogue parent $slug" }
        val seenPrevious = hashSetOf<Pair<UUID, String>>()
        val seenSuccessor = hashSetOf<Pair<UUID, String>>()
        reviewedAchievementSuccessors().forEach { columns ->
            val (oldParent, oldSlug, newParent, newSlug) = columns
            val previous = parent(oldParent) to oldSlug
            val successor = parent(newParent) to newSlug
            require(previous != successor && seenPrevious.add(previous) && seenSuccessor.add(successor))
            val published = jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM published_attraction_achievement WHERE parent_geo_entity_id = ? AND slug = ?)",
                Boolean::class.java, successor.first, successor.second
            ) == true
            require(published == (columns[4] == "PUBLISHED")) {
                "Declared successor state differs from catalogue: $newParent/$newSlug"
            }
            require(jdbc.queryForObject(
                "SELECT NOT EXISTS(SELECT 1 FROM published_attraction_achievement WHERE parent_geo_entity_id = ? AND slug = ?)",
                Boolean::class.java, previous.first, previous.second
            ) == true) { "Replacement predecessor must remain unpublished: $oldParent/$oldSlug" }
            jdbc.update(
                """INSERT INTO attraction_achievement_successor(previous_parent_id, previous_slug, successor_parent_id, successor_slug)
                   VALUES (?, ?, ?, ?)
                   ON CONFLICT (previous_parent_id, previous_slug) DO NOTHING""".trimIndent(),
                previous.first, previous.second, successor.first, successor.second
            )
            require(jdbc.queryForObject(
                """SELECT NOT EXISTS (SELECT 1 FROM attraction_achievement_successor
                    WHERE previous_parent_id = ? AND previous_slug = ?
                      AND (successor_parent_id, successor_slug) <> (?, ?))""".trimIndent(),
                Boolean::class.java, previous.first, previous.second, successor.first, successor.second
            ) == true) { "Cannot silently reassign a historical achievement successor" }
        }
        require(jdbc.queryForObject(
            """SELECT NOT EXISTS (SELECT 1 FROM attraction_achievement_successor_path
                   WHERE (previous_parent_id, previous_slug) = (successor_parent_id, successor_slug))""".trimIndent(),
            Boolean::class.java
        ) == true) { "Cyclic historical achievement succession" }
        require(jdbc.queryForObject(
            """SELECT NOT EXISTS (
                SELECT 1 FROM attraction_achievement_successor s JOIN published_attraction_achievement a
                  ON (s.previous_parent_id, s.previous_slug) = (a.parent_geo_entity_id, a.slug)
            )""".trimIndent(), Boolean::class.java
        ) == true) { "A historical predecessor cannot be published again" }
    }
}

/** Previous parent and slug, successor parent and slug, and the state of the successor. */
internal fun reviewedAchievementSuccessors(): List<List<String>> {
    val path = "catalogue/attraction-achievement-successors.tsv"
    val rows = requireNotNull(AttractionAchievementCatalogSyncService::class.java.classLoader.getResourceAsStream(path))
        .bufferedReader(StandardCharsets.UTF_8).use { it.readLines().filter(String::isNotBlank) }
    require(rows.firstOrNull() == "previous_parent_slug\tprevious_slug\tsuccessor_parent_slug\tsuccessor_slug\tsuccessor_state")
    return rows.drop(1).map { line ->
        line.split('\t').also { columns ->
            require(columns.size == 5 && columns.take(4).all { it.matches(Regex("[a-z0-9]+(-[a-z0-9]+)*")) }
                && columns[4] in setOf("PUBLISHED", "RETIRED"))
        }
    }
}
