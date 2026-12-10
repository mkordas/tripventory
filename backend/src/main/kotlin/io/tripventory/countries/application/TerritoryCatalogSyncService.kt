package io.tripventory.countries.application

import io.tripventory.shared.resources.Utf8Properties
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.core.annotation.Order
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID

/**
 * Ensures all 249 ISO 3166-1 territories and all 21 curated/disputed/expanded territories (270 total)
 * exist in PostgreSQL/PostGIS with canonical identities, category memberships, map centres, and
 * complete localized names across all 7 shipped languages (`en`, `pl`, `de`, `es`, `fr`, `it`, `pt`).
 *
 * Static data is loaded from `catalogue/iso-territories.json` and `catalogue/territories-i18n/<lang>.properties`
 * following `docs/architecture/STATIC_DATA_STORAGE.md`.
 */
@Service
@Order(5)
class TerritoryCatalogSyncService(private val jdbc: JdbcTemplate) : ApplicationRunner {
    companion object {
        const val ISO_MANIFEST_RESOURCE = "catalogue/iso-territories.json"
        val SUPPORTED_LOCALES = listOf("en", "pl", "de", "es", "fr", "it", "pt")

        private fun deterministicUuid(seed: String): UUID {
            val bytes = MessageDigest.getInstance("MD5").digest(seed.toByteArray(StandardCharsets.UTF_8))
            val hex = bytes.joinToString("") { "%02x".format(it) }
            return UUID.fromString(
                "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20, 32)}"
            )
        }
    }

    @Transactional
    override fun run(args: ApplicationArguments) {
        syncTerritories()
    }

    @Transactional
    fun syncTerritories() {
        val localeNames: Map<String, Map<String, String>> = SUPPORTED_LOCALES.associateWith { lang ->
            Utf8Properties.parseStrict(readResource("catalogue/territories-i18n/$lang.properties"))
        }
        val englishNames = localeNames.getValue("en")

        val mapper = jacksonObjectMapper()
        val root = mapper.readTree(readResource(ISO_MANIFEST_RESOURCE))
        val territoriesNode = requireNotNull(root.get("territories")) {
            "Missing 'territories' array in $ISO_MANIFEST_RESOURCE"
        }

        // 1. Seed/update all 249 ISO 3166-1 territories while preserving any existing canonical UUIDs.
        val existingByIso2 = HashMap<String, UUID>()
        val existingByIso3 = HashMap<String, UUID>()
        val existingByMapKey = HashMap<String, UUID>()
        jdbc.query(
            "SELECT geo_entity_id, iso_3166_1_alpha2, iso_3166_1_alpha3, map_key FROM territorial_unit_detail"
        ) { rs ->
            val id = rs.getObject("geo_entity_id", UUID::class.java)
            rs.getString("iso_3166_1_alpha2")?.trim()?.uppercase()?.let { existingByIso2[it] = id }
            rs.getString("iso_3166_1_alpha3")?.trim()?.uppercase()?.let { existingByIso3[it] = id }
            rs.getString("map_key")?.trim()?.uppercase()?.let { existingByMapKey[it] = id }
        }

        val nameBatch = ArrayList<Array<Any?>>(270 * SUPPORTED_LOCALES.size)
        val categoryBatch = ArrayList<Array<Any?>>(600)

        for (i in 0 until territoriesNode.size()) {
            val node = territoriesNode.get(i)
            val iso2 = node.get("isoAlpha2").asString().uppercase()
            val iso3 = node.get("isoAlpha3").asString().uppercase()
            val mapKey = node.get("mapKey").asString().uppercase()
            val centerLat = node.get("centerLatitude").asDouble()
            val centerLon = node.get("centerLongitude").asDouble()
            val flagAssetKey = node.get("flagAssetKey")?.asString()?.takeIf(String::isNotBlank)
            val canonicalName = englishNames[mapKey] ?: iso3

            val entityId = existingByIso2[iso2]
                ?: existingByIso3[iso3]
                ?: existingByMapKey[mapKey]
                ?: deterministicUuid("TRIPVENTORY_ISO_COUNTRY:$iso2")

            if (entityId !in existingByIso2.values && entityId !in existingByIso3.values) {
                jdbc.update(
                    """INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status)
                       VALUES (?, 'TERRITORIAL_UNIT', ?, 'ACTIVE')
                       ON CONFLICT (id) DO NOTHING""".trimIndent(),
                    entityId, canonicalName
                )
            }

            jdbc.update(
                """INSERT INTO territorial_unit_detail(
                       geo_entity_id, unit_kind, iso_3166_1_alpha2, iso_3166_1_alpha3,
                       center_latitude, center_longitude, map_key, flag_asset_key
                   )
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                   ON CONFLICT (geo_entity_id) DO UPDATE SET
                     center_latitude = COALESCE(territorial_unit_detail.center_latitude, EXCLUDED.center_latitude),
                     center_longitude = COALESCE(territorial_unit_detail.center_longitude, EXCLUDED.center_longitude),
                     map_key = COALESCE(territorial_unit_detail.map_key, EXCLUDED.map_key),
                     flag_asset_key = COALESCE(territorial_unit_detail.flag_asset_key, EXCLUDED.flag_asset_key)""".trimIndent(),
                entityId, CountryCategoryRules.unitKind(iso2), iso2, iso3, centerLat, centerLon, mapKey, flagAssetKey
            )

            jdbc.update(
                """INSERT INTO geo_entity_geometry(id, geo_entity_id, geometry_role, geom, source_code)
                   VALUES (?, ?, 'MAP_CENTER', ST_SetSRID(ST_Point(?, ?), 4326), 'TRIPVENTORY_CLDR_TERRITORY')
                   ON CONFLICT (id) DO NOTHING""".trimIndent(),
                deterministicUuid("TRIPVENTORY_ISO_MAP_CENTER:$iso3"), entityId, centerLon, centerLat
            )

            CountryCategoryRules.categoryCodes(iso2).forEach { category ->
                categoryBatch.add(arrayOf(entityId, category, "ISO_3166_1_CLDR"))
            }

            existingByMapKey[mapKey] = entityId
        }

        if (categoryBatch.isNotEmpty()) {
            jdbc.batchUpdate(
                """INSERT INTO geo_entity_country_category(geo_entity_id, category_code, source_code)
                   VALUES (?, ?, ?)
                   ON CONFLICT (geo_entity_id, category_code) DO NOTHING""".trimIndent(),
                categoryBatch
            )
        }

        // The four UK parts replace the United Kingdom itself when that category is switched on. The UK row exists only after
        // this sync on a fresh database, so the link is written here as well as by migration V31.
        jdbc.update(
            """INSERT INTO country_category_replacement(category_code, geo_entity_id)
               SELECT 'UK_CONSTITUENT_COUNTRY', geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha2 = 'GB'
               ON CONFLICT DO NOTHING""".trimIndent()
        )
        // Each ISO Expanded group (BQ, GG, SH, SJ) replaces the composite ISO entity it splits into units (migration V32).
        jdbc.update(
            """INSERT INTO country_category_replacement(category_code, geo_entity_id)
               SELECT 'ISO_EXPANDED_' || iso_3166_1_alpha2, geo_entity_id FROM territorial_unit_detail
                WHERE iso_3166_1_alpha2 IN ('BQ','GG','SH','SJ')
               ON CONFLICT DO NOTHING""".trimIndent()
        )

        // 2. Upsert complete 7-language localized names for all 270 territories (249 ISO + 21 curated).
        englishNames.keys.forEach { mapKey ->
            val entityId = existingByMapKey[mapKey] ?: return@forEach
            SUPPORTED_LOCALES.forEach { lang ->
                val localized = localeNames.getValue(lang)[mapKey] ?: return@forEach
                nameBatch.add(
                    arrayOf(
                        deterministicUuid("TRIPVENTORY_CLDR_NAME:$mapKey:$lang"),
                        entityId,
                        localized,
                        lang,
                        "$mapKey:$lang"
                    )
                )
            }
        }

        if (nameBatch.isNotEmpty()) {
            jdbc.batchUpdate(
                """INSERT INTO geo_entity_name(
                       id, geo_entity_id, name, language_tag, name_type, source_code, source_external_id, is_preferred_name
                   )
                   VALUES (?, ?, ?, ?, 'LOCAL', 'TRIPVENTORY_CLDR_TERRITORY', ?, TRUE)
                   ON CONFLICT (id) DO UPDATE SET
                     name = EXCLUDED.name,
                     language_tag = EXCLUDED.language_tag,
                     is_preferred_name = TRUE""".trimIndent(),
                nameBatch
            )
        }

        // 3. Ensure structural sub-unit and toggle-gated integral-overseas containment edges exist
        //    (idempotent; guarantees consistency even on fresh DBs before GeoNames import).
        val structuralRelations = listOf(
            "GBR" to "ENGLAND",
            "GBR" to "SCOTLAND",
            "GBR" to "WALES",
            "GBR" to "NORTHERN_IRELAND",
            "BES" to "BONAIRE",
            "BES" to "SINT_EUSTATIUS",
            "BES" to "SABA",
            "GGY" to "GUERNSEY_ISLAND",
            "GGY" to "ALDERNEY",
            "GGY" to "SARK",
            "SHN" to "SAINT_HELENA_ISLAND",
            "SHN" to "ASCENSION_ISLAND",
            "SHN" to "TRISTAN_DA_CUNHA",
            "SJM" to "SVALBARD",
            "SJM" to "JAN_MAYEN",
            "CYP" to "NORTHERN_CYPRUS",
            "MDA" to "TRANSNISTRIA",
            "GEO" to "ABKHAZIA",
            "GEO" to "SOUTH_OSSETIA"
        )
        // Only constitutionally integral overseas parts / EU outermost regions; non-integral OCTs and
        // autonomous territories (e.g. BLM, PYF, NCL, WLF, SPM, ATF, ABW, CUW, SXM, GRL, FRO, PRI, BOTs)
        // are deliberately excluded and never propagate to a sovereign parent.
        val integralOverseasRelations = listOf(
            "FRA" to "GLP",
            "FRA" to "MTQ",
            "FRA" to "GUF",
            "FRA" to "REU",
            "FRA" to "MYT",
            "FRA" to "MAF",
            "NLD" to "BES",
            "FIN" to "ALA",
            "NOR" to "SJM"
        )
        val relationBatch = ArrayList<Array<Any?>>()
        structuralRelations.forEach { (parentKey, childKey) ->
            val parentId = existingByMapKey[parentKey] ?: return@forEach
            val childId = existingByMapKey[childKey] ?: return@forEach
            relationBatch.add(
                arrayOf(
                    deterministicUuid("TRIPVENTORY_STRUCTURAL_REL:$parentKey:$childKey"),
                    parentId,
                    childId,
                    "TRIPVENTORY_SPECIAL"
                )
            )
        }
        integralOverseasRelations.forEach { (parentKey, childKey) ->
            val parentId = existingByMapKey[parentKey] ?: return@forEach
            val childId = existingByMapKey[childKey] ?: return@forEach
            relationBatch.add(
                arrayOf(
                    deterministicUuid("TRIPVENTORY_INTEGRAL_OVERSEAS_REL:$parentKey:$childKey"),
                    parentId,
                    childId,
                    "TRIPVENTORY_INTEGRAL_OVERSEAS"
                )
            )
        }
        if (relationBatch.isNotEmpty()) {
            jdbc.batchUpdate(
                """INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code)
                   VALUES (?, ?, ?, 'CONTAINS', ?)
                   ON CONFLICT DO NOTHING""".trimIndent(),
                relationBatch
            )
        }
    }

    private fun readResource(path: String): String {
        val stream = requireNotNull(javaClass.classLoader.getResourceAsStream(path)) {
            "Required territory catalogue resource not found on classpath: $path"
        }
        return stream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
    }
}
