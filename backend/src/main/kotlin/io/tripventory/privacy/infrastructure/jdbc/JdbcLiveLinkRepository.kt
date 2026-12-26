package io.tripventory.privacy.infrastructure.jdbc

import io.tripventory.geography.infrastructure.jdbc.JdbcEntityDetailRepository
import io.tripventory.geography.infrastructure.jdbc.placeArtKeySql
import io.tripventory.privacy.domain.SnapshotTokenCodec
import io.tripventory.sets.application.WorldSetCatalogLoader
import io.tripventory.shared.api.GeoPointDto
import io.tripventory.shared.api.PublicLiveMomentDto
import io.tripventory.shared.livemoments.LiveMomentKind
import io.tripventory.shared.livemoments.consentKindOf
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

data class LivePosition(val visibleAt: Instant, val id: UUID)

data class AuthorizedLiveRow(
    val linkId: String,
    val expiresAt: Instant,
    val detailAllowed: Boolean,
    val firstName: String?,
    val position: LivePosition?,
    val moment: PublicLiveMomentDto?,
    val countryMilestone: Boolean = false,
)

@Repository
class JdbcLiveLinkRepository(
    private val jdbc: JdbcTemplate,
    private val worldSets: WorldSetCatalogLoader,
) {
    fun insert(id: UUID, circle: UUID, token: String, created: Instant, expires: Instant) {
        jdbc.update(
            """INSERT INTO live_link(id, circle_id, token_hash, token_prefix, created_at, expires_at)
               VALUES (?, ?, ?, ?, ?, ?)""",
            id, circle, SnapshotTokenCodec.sha256Hex(token), SnapshotTokenCodec.prefixOf(token),
            Timestamp.from(created), Timestamp.from(expires),
        )
    }

    fun revoke(user: UUID, id: UUID): Boolean = jdbc.update(
        """UPDATE live_link l SET revoked_at = COALESCE(l.revoked_at, statement_timestamp())
           FROM sharing_circle c WHERE l.id = ? AND c.id = l.circle_id AND c.user_id = ?""",
        id, user,
    ) == 1

    // Only closed enum constants enter the SQL. Keep the consent mapping owned by the shared policy.
    private val consentCase = LiveMomentKind.entries.joinToString(" ") {
        "WHEN '${it.name}' THEN '${consentKindOf(it).name}'"
    }

    /** One statement snapshot covers link, circle, active grants and page, including a valid empty page. */
    fun read(hash: String, locale: String, since: LivePosition?): List<AuthorizedLiveRow> {
        val after = if (since == null) "" else "AND (m.visible_at, m.id) > (?, ?)"
        // Incremental readers take the oldest unseen batch first, so a backlog over 50 cannot be skipped.
        val direction = if (since == null) "DESC" else "ASC"
        val args = mutableListOf<Any>(hash, locale, locale, locale, locale)
        since?.let {
            args.add(Timestamp.from(it.visibleAt))
            args.add(it.id)
        }
        return jdbc.query(
            """WITH link AS (
                   SELECT l.id, l.expires_at, l.circle_id, c.user_id, u.first_name
                   FROM live_link l JOIN sharing_circle c ON c.id = l.circle_id
                   JOIN app_user u ON u.id = c.user_id
                   WHERE l.token_hash = ? AND l.revoked_at IS NULL AND l.expires_at > statement_timestamp()
                     AND c.deleted_at IS NULL
               ), grants AS (
                   SELECT k.* FROM circle_consent k JOIN link ON link.circle_id = k.circle_id
                   WHERE k.revoked_at IS NULL AND k.granted_at <= statement_timestamp()
                     AND k.expires_at > statement_timestamp()
               )
               SELECT l.id AS link_id, l.expires_at, l.first_name,
                      EXISTS(SELECT 1 FROM grants WHERE consent_kind = 'NOTIFICATION_DETAIL') AS detail,
                      cs.name AS set_name, cs.name_key, page.id, page.kind, page.visible_at, page.occurred_at, page.zone_id,
                      page.payload->>'ordinal' AS ordinal, page.payload->>'denominator' AS denominator,
                      CASE WHEN page.kind = 'COLLECTION_MILESTONE' AND NOT jsonb_exists(page.payload, 'collectionId')
                           THEN page.payload->>'count' END AS total,
                      (page.kind = 'COLLECTION_MILESTONE' AND NOT jsonb_exists(page.payload, 'collectionId')
                           AND jsonb_exists(page.payload, 'count')) AS country_milestone,
                      e.id AS place_id,
                      CASE WHEN page.kind IN ('AT_ATTRACTION', 'ARRIVED_CITY')
                           THEN (${placeArtKeySql("e.id", "pd.unesco_ref")}) END AS art_key,
                      ${JdbcEntityDetailRepository.nameSql("e")} AS place_name, a.current_iata_code,
                      COALESCE(a.latitude, ST_Y(g.pt)) AS lat, COALESCE(a.longitude, ST_X(g.pt)) AS lon,
                      COALESCE(d.latitude, ST_Y(dg.pt)) AS dep_lat, COALESCE(d.longitude, ST_X(dg.pt)) AS dep_lon
               FROM link l
               LEFT JOIN LATERAL (
                   SELECT m.* FROM live_moment m
                   WHERE m.user_id = l.user_id AND m.deleted_at IS NULL AND m.visible_at <= statement_timestamp()
                     $after AND EXISTS (
                         SELECT 1 FROM grants k WHERE k.consent_kind = CASE m.kind $consentCase END
                           AND m.occurred_at >= k.granted_at AND m.occurred_at < k.expires_at
                     )
                   ORDER BY m.visible_at $direction, m.id $direction LIMIT 50
               ) page ON TRUE
               LEFT JOIN geo_entity e ON e.id = page.place_entity_id AND e.entity_type = CASE page.kind
                   WHEN 'AT_ATTRACTION' THEN 'ATTRACTION' WHEN 'ARRIVED_CITY' THEN 'CITY'
                   WHEN 'LANDED' THEN 'AIRPORT' WHEN 'NEW_COUNTRY' THEN 'TERRITORIAL_UNIT'
                   WHEN 'UPCOMING_COUNTRY' THEN 'TERRITORIAL_UNIT' END
               LEFT JOIN collection cs ON page.kind = 'COLLECTION_MILESTONE' AND cs.collection_kind = 'SYSTEM_SET'
                   AND cs.id = ${payloadUuid("collectionId")}
               LEFT JOIN place_detail pd ON pd.geo_entity_id = e.id
               LEFT JOIN airport_detail a ON a.geo_entity_id = e.id
               LEFT JOIN airport_detail d ON page.kind = 'LANDED'
                   AND d.geo_entity_id = ${payloadUuid("departureAirportEntityId")}
               LEFT JOIN LATERAL (${geometry("e.id")}) g ON TRUE
               LEFT JOIN LATERAL (${geometry("d.geo_entity_id")}) dg ON TRUE
               ORDER BY page.visible_at DESC, page.id DESC""",
            { rs, _ ->
                val id = rs.getObject("id", UUID::class.java)
                AuthorizedLiveRow(
                    rs.getString("link_id"), rs.getTimestamp("expires_at").toInstant(),
                    rs.getBoolean("detail"), rs.getString("first_name"),
                    id?.let { LivePosition(rs.getTimestamp("visible_at").toInstant(), it) },
                    id?.let { rs.moment(it, locale) },
                    rs.getBoolean("country_milestone"),
                )
            },
            *args.toTypedArray(),
        )
    }

    // A corrupted or obsolete payload cannot crash the entire authorised feed.
    // These are closed, internal field names; invalid IDs simply have no catalogue match.
    private fun payloadUuid(field: String): String =
        "CASE WHEN page.payload->>'$field' ~ '^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\$' " +
            "THEN (page.payload->>'$field')::uuid END"

    private fun geometry(entity: String) =
        """SELECT ST_PointOnSurface(geom) AS pt FROM geo_entity_geometry
           WHERE geo_entity_id = $entity AND geometry_role = 'PRIMARY' ORDER BY created_at, id LIMIT 1"""

    private fun ResultSet.moment(id: UUID, locale: String): PublicLiveMomentDto {
        val kind = LiveMomentKind.valueOf(getString("kind"))
        val time = getTimestamp("occurred_at").toInstant().atZone(ZoneId.of(getString("zone_id")))
        val iata = getString("current_iata_code")?.trim()?.takeIf(String::isNotBlank)
        val setName = getString("name_key")?.let { worldSets.catalog.labelsByLanguage[locale]?.get(it) }
            ?: getString("set_name")
        val key = if (setName != null) "live.completed" else "live.${kind.name}"
        return PublicLiveMomentDto(
            id.toString(), kind, key, getString("place_id"),
            setName ?: getString("place_name")?.let { if (iata == null) it else "$it ($iata)" },
            time.format(DateTimeFormatter.ofPattern("HH:mm")),
            when (kind) {
                LiveMomentKind.AT_ATTRACTION, LiveMomentKind.ARRIVED_CITY, LiveMomentKind.LANDED -> point("")
                else -> null
            },
            if (kind == LiveMomentKind.LANDED) point("dep_") else null,
            getString("ordinal")?.toIntOrNull(), getString("denominator")?.toIntOrNull(), getString("total")?.toIntOrNull(),
            getString("art_key"),
        )
    }

    private fun ResultSet.point(prefix: String): GeoPointDto? {
        val lat = getDouble(prefix + "lat")
        if (wasNull()) return null
        val lon = getDouble(prefix + "lon")
        return if (wasNull()) null else GeoPointDto(lat, lon)
    }
}
