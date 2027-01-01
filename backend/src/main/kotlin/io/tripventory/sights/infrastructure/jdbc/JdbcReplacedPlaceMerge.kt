package io.tripventory.sights.infrastructure.jdbc

import io.tripventory.sights.application.CuratedSightCatalogLoader
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

/**
 * Joins a place that had two records: everything a traveller did with the old one moves to the one that stays. No visit, wish or
 * confirmed achievement is lost, and dates and notes stay as they are. The old record stays as a `MERGED` pointer.
 *
 * Runs at every start inside the transaction of the catalogue import. That is cheap, and it also collects what an older version
 * still wrote to the old record while both versions were running.
 */
@Repository
class JdbcReplacedPlaceMerge(private val jdbc: JdbcTemplate) {
    fun mergeAll() {
        CuratedSightCatalogLoader.replacedIds.forEach(::merge)
        dropRetiredSet()
    }

    /** V1289 removed this set. An older version writes it again when it starts after a rollback. */
    private fun dropRetiredSet() {
        jdbc.update("DELETE FROM collection_member WHERE collection_id IN (SELECT id FROM collection WHERE system_code = ?)", RETIRED_SET)
        jdbc.update("DELETE FROM collection WHERE system_code = ?", RETIRED_SET)
        jdbc.update("DELETE FROM sight_collection WHERE collection_code = ?", RETIRED_SET)
    }

    private fun merge(old: UUID, kept: UUID) {
        // FOR UPDATE also holds back every new reference to the old record until the move is done.
        val exists = jdbc.query("SELECT 1 FROM geo_entity WHERE id = ? AND entity_type = 'ATTRACTION' FOR UPDATE", { _, _ -> true }, old).isNotEmpty()
        if (!exists) return
        jdbc.update(
            """INSERT INTO geo_entity(id, entity_type, canonical_name) SELECT ?, entity_type, canonical_name FROM geo_entity WHERE id = ?
               ON CONFLICT (id) DO NOTHING""".trimIndent(), kept, old
        )
        moveVisits(old, kept)
        moveWishes(old, kept)
        moveAchievements(old, kept)
        moveOtherHistory(old, kept)
        dropCatalogueRows(old, kept)
        jdbc.update(
            "UPDATE geo_entity SET lifecycle_status = 'MERGED', canonical_entity_id = ?, updated_at = now() WHERE id = ? AND (lifecycle_status <> 'MERGED' OR canonical_entity_id IS DISTINCT FROM ?)",
            kept, old, kept
        )
    }

    private fun moveVisits(old: UUID, kept: UUID) {
        // One stay may hold a place once. A second visit of the same stay stays as a visit of its own.
        jdbc.update(
            """UPDATE visit_episode v SET stay_group_id = NULL WHERE v.geo_entity_id = ? AND v.stay_group_id IS NOT NULL
                  AND EXISTS (SELECT 1 FROM visit_episode o WHERE o.user_id = v.user_id AND o.geo_entity_id = ? AND o.stay_group_id = v.stay_group_id)""".trimIndent(),
            old, kept
        )
        repoint("visit_episode", "geo_entity_id", old, kept)
        repoint("auto_visit_receipt", "geo_entity_id", old, kept)
        jdbc.update(
            """UPDATE auto_visit_suppression s SET suppression_revision = o.suppression_revision, reason = o.reason, visit_episode_id = o.visit_episode_id, updated_at = o.updated_at
                 FROM auto_visit_suppression o WHERE s.geo_entity_id = ? AND o.geo_entity_id = ? AND o.user_id = s.user_id AND o.suppression_revision > s.suppression_revision""".trimIndent(),
            kept, old
        )
        deleteWhereKept("auto_visit_suppression", "geo_entity_id", "user_id", old, kept)
        repoint("auto_visit_suppression", "geo_entity_id", old, kept)
    }

    private fun moveWishes(old: UUID, kept: UUID) {
        // Only one wish per place may be open. The earlier one goes on, and the later one stays as a closed wish.
        jdbc.update(
            """UPDATE place_want_episode w SET closed_at = GREATEST(now(), w.wanted_at), row_version = w.row_version + 1
                WHERE w.closed_at IS NULL AND w.geo_entity_id IN (?, ?)
                  AND EXISTS (SELECT 1 FROM place_want_episode o WHERE o.user_id = w.user_id AND o.closed_at IS NULL AND o.geo_entity_id IN (?, ?)
                                 AND (o.wanted_at, o.id) < (w.wanted_at, w.id))""".trimIndent(),
            old, kept, old, kept
        )
        repoint("place_want_episode", "geo_entity_id", old, kept)
        jdbc.update(
            """UPDATE place_want_revision r SET revision = r.revision + o.revision FROM place_want_revision o
                WHERE r.geo_entity_id = ? AND o.geo_entity_id = ? AND o.user_id = r.user_id""".trimIndent(), kept, old
        )
        deleteWhereKept("place_want_revision", "geo_entity_id", "user_id", old, kept)
        repoint("place_want_revision", "geo_entity_id", old, kept)
        repoint("place_want_operation", "undo_place_id", old, kept)
    }

    private fun moveAchievements(old: UUID, kept: UUID) {
        jdbc.update(
            """INSERT INTO attraction_achievement(parent_geo_entity_id, slug, published, tier, latitude, longitude)
               SELECT ?, slug, published, tier, latitude, longitude FROM attraction_achievement WHERE parent_geo_entity_id = ? ON CONFLICT DO NOTHING""".trimIndent(), kept, old
        )
        jdbc.update(
            """INSERT INTO attraction_achievement_text(parent_geo_entity_id, slug, language_tag, title, criterion)
               SELECT ?, slug, language_tag, title, criterion FROM attraction_achievement_text WHERE parent_geo_entity_id = ? ON CONFLICT DO NOTHING""".trimIndent(), kept, old
        )
        // The same achievement confirmed on both records counts once, and a valid confirmation wins over a withdrawn one.
        jdbc.update(
            """DELETE FROM attraction_achievement_confirmation c USING attraction_achievement_confirmation o
                WHERE c.parent_geo_entity_id = ? AND o.parent_geo_entity_id = ? AND o.user_id = c.user_id AND o.slug = c.slug
                  AND c.revoked_at IS NOT NULL AND o.revoked_at IS NULL""".trimIndent(), kept, old
        )
        deleteWhereKept("attraction_achievement_confirmation", "parent_geo_entity_id", "user_id, slug", old, kept)
        repoint("attraction_achievement_confirmation", "parent_geo_entity_id", old, kept)
        deleteWhereKept("attraction_achievement_successor", "previous_parent_id", "previous_slug", old, kept)
        jdbc.update(
            """UPDATE attraction_achievement_successor SET previous_parent_id = CASE WHEN previous_parent_id = ? THEN ? ELSE previous_parent_id END,
                      successor_parent_id = CASE WHEN successor_parent_id = ? THEN ? ELSE successor_parent_id END
                WHERE previous_parent_id = ? OR successor_parent_id = ?""".trimIndent(), old, kept, old, kept, old, old
        )
        jdbc.update("DELETE FROM attraction_achievement WHERE parent_geo_entity_id = ?", old)
    }

    private fun moveOtherHistory(old: UUID, kept: UUID) {
        jdbc.update(
            """UPDATE collection_member m SET removed_at = NULL FROM collection_member o
                WHERE m.geo_entity_id = ? AND o.geo_entity_id = ? AND o.collection_id = m.collection_id AND o.removed_at IS NULL AND m.removed_at IS NOT NULL""".trimIndent(), kept, old
        )
        deleteWhereKept("collection_member", "geo_entity_id", "collection_id", old, kept)
        // An older version gives the members of a system set an id made from the slug. It must stay free, or that version cannot start after a rollback.
        jdbc.update(
            """UPDATE collection_member m SET id = gen_random_uuid() FROM collection c
                WHERE m.geo_entity_id = ? AND c.id = m.collection_id AND c.system_code IS NOT NULL""".trimIndent(), old
        )
        repoint("collection_member", "geo_entity_id", old, kept)
        for ((table, column) in OTHER_HISTORY) repoint(table, column, old, kept)
    }

    /** The import that follows writes the catalogue rows of the kept record. */
    private fun dropCatalogueRows(old: UUID, kept: UUID) {
        repoint("geo_entity_external_id", "geo_entity_id", old, kept)
        repoint("geo_entity_identifier", "geo_entity_id", old, kept)
        jdbc.update("UPDATE place_detail SET unesco_ref = NULL WHERE geo_entity_id = ? AND unesco_ref IS NOT NULL", old)
        jdbc.update("DELETE FROM standalone_sight_text WHERE geo_entity_id = ?", old)
        for (table in listOf("sight_catalog_entry", "sight_score", "standalone_sight", "geo_entity_geometry", "geo_entity_name")) {
            jdbc.update("DELETE FROM $table WHERE geo_entity_id = ?", old)
        }
        jdbc.update("DELETE FROM geo_entity_relationship WHERE parent_geo_entity_id = ? OR child_geo_entity_id = ?", old, old)
    }

    private fun repoint(table: String, column: String, old: UUID, kept: UUID) =
        jdbc.update("UPDATE $table SET $column = ? WHERE $column = ?", kept, old)

    private fun deleteWhereKept(table: String, column: String, key: String, old: UUID, kept: UUID) =
        jdbc.update("DELETE FROM $table WHERE $column = ? AND ($key) IN (SELECT $key FROM $table WHERE $column = ?)", old, kept)

    private companion object {
        const val RETIRED_SET = "WORLD_WATERFALLS_CAVES_DESERTS"
        val OTHER_HISTORY = listOf(
            "live_moment" to "place_entity_id", "road_trip_city_stop" to "city_geo_entity_id", "road_trip_city_stop" to "visit_geo_entity_id",
            "travel_journey" to "origin_geo_entity_id", "travel_journey" to "return_geo_entity_id",
            "travel_journey_leg" to "origin_geo_entity_id", "travel_journey_leg" to "destination_geo_entity_id",
            "user_travel_base" to "geo_entity_id", "user_rejected_base_inference" to "geo_entity_id",
        )
    }
}
