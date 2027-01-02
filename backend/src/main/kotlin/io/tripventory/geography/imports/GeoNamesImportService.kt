package io.tripventory.geography.imports

import org.springframework.jdbc.core.JdbcTemplate
import io.tripventory.countries.application.CountryCategoryRules
import io.tripventory.sights.application.CuratedSightCatalogSyncService
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Service
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Date
import java.time.LocalDate
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

private const val IMPORT_BATCH_SIZE = 500
private val COUNTRY_POLITICAL_FEATURE_CODES = setOf("PCL", "PCLI", "PCLD", "PCLF", "PCLS")
private val SPECIAL_TERRITORY_IDS = mapOf(
    "NORTHERN_CYPRUS" to UUID.fromString("10000000-0000-4000-8000-000000000005"),
    "TRANSNISTRIA" to UUID.fromString("10000000-0000-4000-8000-000000000006"),
    "SABA" to UUID.fromString("10000000-0000-4000-8000-000000000007"),
    "KOSOVO" to UUID.fromString("10000000-0000-4000-8000-000000000008"),
    "SOMALILAND" to UUID.fromString("10000000-0000-4000-8000-000000000009"),
    "ENGLAND" to UUID.fromString("10000000-0000-4000-8000-00000000000a"),
    "SCOTLAND" to UUID.fromString("10000000-0000-4000-8000-00000000000b"),
    "WALES" to UUID.fromString("10000000-0000-4000-8000-00000000000c"),
    "NORTHERN_IRELAND" to UUID.fromString("10000000-0000-4000-8000-00000000000d"),
    "ABKHAZIA" to UUID.fromString("10000000-0000-4000-8000-00000000000e"),
    "SOUTH_OSSETIA" to UUID.fromString("10000000-0000-4000-8000-00000000000f"),
    "BONAIRE" to UUID.fromString("10000000-0000-4000-8000-000000000011"),
    "SINT_EUSTATIUS" to UUID.fromString("10000000-0000-4000-8000-000000000012"),
    "ALDERNEY" to UUID.fromString("10000000-0000-4000-8000-000000000013"),
    "SARK" to UUID.fromString("10000000-0000-4000-8000-000000000014"),
    "ASCENSION_ISLAND" to UUID.fromString("10000000-0000-4000-8000-000000000015"),
    "TRISTAN_DA_CUNHA" to UUID.fromString("10000000-0000-4000-8000-000000000016"),
    "SVALBARD" to UUID.fromString("10000000-0000-4000-8000-000000000017"),
    "JAN_MAYEN" to UUID.fromString("10000000-0000-4000-8000-000000000018"),
    "GUERNSEY_ISLAND" to UUID.fromString("10000000-0000-4000-8000-000000000019"),
    "SAINT_HELENA_ISLAND" to UUID.fromString("10000000-0000-4000-8000-00000000001a")
)

/**
 * The data file inside a GeoNames archive. alternateNamesV2.zip lists its language-code table first, and reading
 * that instead of the names imports no translations at all.
 */
internal fun geoNamesDataEntry(zip: ZipFile, expectedName: String): ZipEntry? {
    require(expectedName in setOf("allCountries.txt", "alternateNamesV2.txt"))
    return zip.entries().asSequence().filter { !it.isDirectory && it.name == expectedName }.singleOrNull()
}

/** countryInfo.txt still lists Netherlands Antilles and Serbia and Montenegro; neither is a country to visit. */
private val DISSOLVED_ISO2 = setOf("AN", "CS")

/**
 * Streaming importer for the official GeoNames daily dumps.
 * It keeps Tripventory IDs stable, imports every populated-place feature (feature class P),
 * and stores language-aware alternate names rather than making one row per language.
 *
 * The source files are intentionally supplied on disk: the several-hundred-MB source dumps
 * must not be uploaded through an application HTTP endpoint or loaded into memory at once.
 */
@Service
class GeoNamesImportService @Autowired constructor(
    private val jdbc: JdbcTemplate,
    private val curatedSights: CuratedSightCatalogSyncService? = null
) {
    constructor(jdbc: JdbcTemplate) : this(jdbc, null)

    fun importFiles(allCountriesZip: Path, alternateNamesZip: Path, countryInfoFile: Path): GeoNamesImportSummary {
        requireRegularFile(allCountriesZip, "allCountries.zip")
        requireRegularFile(alternateNamesZip, "alternateNamesV2.zip")
        requireRegularFile(countryInfoFile, "countryInfo.txt")

        val countryIndex = importCountries(countryInfoFile)
        importCountryMapCentres(allCountriesZip, countryIndex.byGeoNamesId)
        ensureCuratedCountryRelationships()
        curatedSights?.reconcileCountryRelationships()
        val (populatedPlaces, populatedPlaceIds) = importPopulatedPlaces(allCountriesZip, countryIndex.byIso2)
        val alternateNames = importAlternateNames(
            alternateNamesZip,
            countryIndex.byGeoNamesId.keys + populatedPlaceIds,
            countryIndex.byGeoNamesId
        )
        return GeoNamesImportSummary(countryIndex.byIso2.size, populatedPlaces, alternateNames)
    }

    private fun importCountries(countryInfoFile: Path): CountryImportIndex {
        val rows = mutableListOf<CountryRow>()
        Files.newBufferedReader(countryInfoFile, StandardCharsets.UTF_8).useLines { lines ->
            lines.filter { it.isNotBlank() && !it.startsWith("#") }.forEach { line ->
                val fields = line.split('\t')
                val iso2 = fields.getOrNull(0)?.trim()?.uppercase().orEmpty()
                val iso3 = fields.getOrNull(1)?.trim()?.uppercase().orEmpty()
                val name = fields.getOrNull(4)?.trim().orEmpty()
                val geonameId = fields.getOrNull(16)?.trim()?.toLongOrNull()
                if (iso2 !in DISSOLVED_ISO2 && iso2.matches(Regex("[A-Z]{2}")) && iso3.matches(Regex("[A-Z]{3}")) &&
                    name.isNotBlank() && geonameId != null && geonameId > 0) {
                    rows += CountryRow(iso2, iso3, name.take(240), geonameId, resolveCountryEntityId(geonameId, iso2, iso3), CountryCategoryRules.unitKind(iso2))
                }
            }
        }
        rows.chunked(IMPORT_BATCH_SIZE).forEach { batch ->
            jdbc.batchUpdate(
                """INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status)
                   VALUES (?, 'TERRITORIAL_UNIT', ?, 'ACTIVE')
                   ON CONFLICT (id) DO UPDATE SET canonical_name = EXCLUDED.canonical_name,
                     lifecycle_status = 'ACTIVE', updated_at = now()""".trimIndent(),
                batch.map { row -> arrayOf<Any?>(row.geoEntityId, row.name) }
            )
            jdbc.batchUpdate(
                """INSERT INTO territorial_unit_detail(geo_entity_id, unit_kind, iso_3166_1_alpha2, iso_3166_1_alpha3, map_key)
                   VALUES (?, ?, ?, ?, ?)
                   ON CONFLICT (geo_entity_id) DO UPDATE SET unit_kind = EXCLUDED.unit_kind,
                     iso_3166_1_alpha2 = EXCLUDED.iso_3166_1_alpha2, iso_3166_1_alpha3 = EXCLUDED.iso_3166_1_alpha3,
                     map_key = COALESCE(territorial_unit_detail.map_key, EXCLUDED.map_key)""".trimIndent(),
                batch.map { row ->
                    val isPseudoKosovo = row.iso2 == "XK"
                    arrayOf<Any?>(row.geoEntityId, row.unitKind,
                        row.iso2.takeUnless { isPseudoKosovo }, row.iso3.takeUnless { isPseudoKosovo },
                        row.iso3.takeUnless { isPseudoKosovo })
                }
            )
            jdbc.batchUpdate(
                """INSERT INTO geo_entity_external_id(id, geo_entity_id, source_code, external_id, last_imported_at)
                   VALUES (?, ?, 'GEONAMES', ?, now())
                   ON CONFLICT (source_code, external_id) DO UPDATE SET geo_entity_id = EXCLUDED.geo_entity_id,
                     last_imported_at = now()""".trimIndent(),
                batch.map { row -> arrayOf<Any?>(externalReferenceId(row.geonameId), row.geoEntityId, row.geonameId.toString()) }
            )
            batch.forEach { row ->
                val categories = CountryCategoryRules.categoryCodes(row.iso2)
                if (categories.isNotEmpty()) {
                    jdbc.batchUpdate(
                        """INSERT INTO geo_entity_country_category(geo_entity_id, category_code, source_code, note)
                           VALUES (?, ?, 'GEONAMES_COUNTRY_INFO', NULL)
                           ON CONFLICT (geo_entity_id, category_code) DO UPDATE SET source_code = EXCLUDED.source_code""".trimIndent(),
                        categories.map { category -> arrayOf<Any?>(row.geoEntityId, category) }
                    )
                }
            }
        }
        return CountryImportIndex(
            byIso2 = rows.associate { it.iso2 to it.geoEntityId },
            byGeoNamesId = rows.associate { it.geonameId to it.geoEntityId }
        )
    }

    private fun importCountryMapCentres(allCountriesZip: Path, countryEntitiesByGeoNamesId: Map<Long, UUID>) {
        if (countryEntitiesByGeoNamesId.isEmpty()) return
        val pending = mutableListOf<CountryMapCentre>()
        readFirstZipEntry(allCountriesZip, "allCountries.txt") { line ->
            val fields = line.split('\t')
            if (fields.getOrNull(6) != "A" || fields.getOrNull(7) !in COUNTRY_POLITICAL_FEATURE_CODES) return@readFirstZipEntry
            val id = fields.getOrNull(0)?.toLongOrNull() ?: return@readFirstZipEntry
            val entityId = countryEntitiesByGeoNamesId[id] ?: return@readFirstZipEntry
            val latitude = fields.getOrNull(4)?.toDoubleOrNull()?.takeIf { it in -90.0..90.0 } ?: return@readFirstZipEntry
            val longitude = fields.getOrNull(5)?.toDoubleOrNull()?.takeIf { it in -180.0..180.0 } ?: return@readFirstZipEntry
            pending += CountryMapCentre(id, entityId, latitude, longitude)
        }
        pending.chunked(IMPORT_BATCH_SIZE).forEach { batch ->
            jdbc.batchUpdate(
                """UPDATE territorial_unit_detail SET center_latitude = ?, center_longitude = ?,
                          map_key = COALESCE(map_key, iso_3166_1_alpha3)
                     WHERE geo_entity_id = ?""".trimIndent(),
                batch.map { row -> arrayOf<Any?>(row.latitude, row.longitude, row.geoEntityId) }
            )
            jdbc.batchUpdate(
                """INSERT INTO geo_entity_geometry(id, geo_entity_id, geometry_role, geom, source_code)
                   VALUES (?, ?, 'MAP_CENTER', ST_SetSRID(ST_Point(?, ?), 4326), 'GEONAMES')
                   ON CONFLICT (id) DO UPDATE SET geom = EXCLUDED.geom, source_code = 'GEONAMES'""".trimIndent(),
                batch.map { row -> arrayOf<Any?>(mapCentreGeometryId(row.geonameId), row.geoEntityId, row.longitude, row.latitude) }
            )
        }
    }

    private fun ensureCuratedCountryRelationships() {
        jdbc.update(
            """INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code)
               SELECT md5('TRIPVENTORY_SPECIAL_REL:' || parent.id::text || ':' || child.id::text)::uuid,
                      parent.id, child.id, 'CONTAINS', 'TRIPVENTORY_SPECIAL'
                 FROM (VALUES
                   ('NLD','10000000-0000-4000-8000-000000000007'::uuid),
                   ('BES','10000000-0000-4000-8000-000000000007'::uuid),
                   ('BES','10000000-0000-4000-8000-000000000011'::uuid),
                   ('BES','10000000-0000-4000-8000-000000000012'::uuid),
                   ('GBR','10000000-0000-4000-8000-000000000004'::uuid),
                   ('GBR','10000000-0000-4000-8000-00000000000a'::uuid),
                   ('GBR','10000000-0000-4000-8000-00000000000b'::uuid),
                   ('GBR','10000000-0000-4000-8000-00000000000c'::uuid),
                   ('GBR','10000000-0000-4000-8000-00000000000d'::uuid),
                   ('GEO','10000000-0000-4000-8000-00000000000e'::uuid),
                   ('GEO','10000000-0000-4000-8000-00000000000f'::uuid),
                   ('GGY','10000000-0000-4000-8000-000000000013'::uuid),
                   ('GGY','10000000-0000-4000-8000-000000000014'::uuid),
                   ('GGY','10000000-0000-4000-8000-000000000019'::uuid),
                   ('SHN','10000000-0000-4000-8000-000000000015'::uuid),
                   ('SHN','10000000-0000-4000-8000-000000000016'::uuid),
                   ('SHN','10000000-0000-4000-8000-00000000001a'::uuid),
                   ('SJM','10000000-0000-4000-8000-000000000017'::uuid),
                   ('SJM','10000000-0000-4000-8000-000000000018'::uuid),
                   ('CYP','10000000-0000-4000-8000-000000000005'::uuid),
                   ('MDA','10000000-0000-4000-8000-000000000006'::uuid),
                   ('SOM','10000000-0000-4000-8000-000000000009'::uuid)
                 ) AS pair(parent_iso3, child_id)
                 JOIN territorial_unit_detail parent_detail ON parent_detail.iso_3166_1_alpha3 = pair.parent_iso3
                 JOIN geo_entity parent ON parent.id = parent_detail.geo_entity_id
                 JOIN geo_entity child ON child.id = pair.child_id
               ON CONFLICT DO NOTHING""".trimIndent()
        )
    }

    /** Reuse an existing canonical country when another reference import already created it. */
    private fun resolveCountryEntityId(geonameId: Long, iso2: String, iso3: String): UUID {
        if (iso2 == "XK") return UUID.fromString("10000000-0000-4000-8000-000000000008")
        val mapped = jdbc.query(
            "SELECT geo_entity_id FROM geo_entity_external_id WHERE source_code = 'GEONAMES' AND external_id = ?",
            { rs, _ -> rs.getObject(1, UUID::class.java) }, geonameId.toString()
        ).firstOrNull()
        if (mapped != null) return mapped
        val existing = jdbc.query(
            "SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha2 = ? OR iso_3166_1_alpha3 = ? LIMIT 1",
            { rs, _ -> rs.getObject(1, UUID::class.java) }, iso2, iso3
        ).firstOrNull()
        return existing ?: entityId(geonameId)
    }

    private fun importPopulatedPlaces(allCountriesZip: Path, countryIds: Map<String, UUID>): Pair<Int, Set<Long>> {
        var imported = 0
        val importedIds = HashSet<Long>()
        var batch = mutableListOf<PopulatedPlaceRow>()
        readFirstZipEntry(allCountriesZip, "allCountries.txt") { line ->
            val fields = line.split('\t')
            if (fields.getOrNull(6) != "P") return@readFirstZipEntry
            val geonameId = fields.getOrNull(0)?.toLongOrNull() ?: return@readFirstZipEntry
            val name = fields.getOrNull(1)?.trim().orEmpty().take(240)
            val latitude = fields.getOrNull(4)?.toDoubleOrNull()
            val longitude = fields.getOrNull(5)?.toDoubleOrNull()
            val featureCode = fields.getOrNull(7)?.trim().orEmpty().take(10)
            if (name.isBlank() || latitude == null || latitude !in -90.0..90.0 ||
                longitude == null || longitude !in -180.0..180.0) return@readFirstZipEntry
            val countryCode = fields.getOrNull(8)?.trim()?.uppercase().orEmpty().takeIf { it.matches(Regex("[A-Z]{2}")) }
            val population = fields.getOrNull(14)?.trim()?.toLongOrNull()?.coerceAtLeast(0L)
            val modified = fields.getOrNull(18)?.trim()?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            importedIds += geonameId
            batch += PopulatedPlaceRow(
                geonameId, name, featureCode, latitude, longitude, countryCode, countryCode?.let(countryIds::get),
                population, fields.getOrNull(10)?.takeIf(String::isNotBlank)?.take(20),
                fields.getOrNull(11)?.takeIf(String::isNotBlank)?.take(80),
                fields.getOrNull(17)?.takeIf(String::isNotBlank)?.take(80), modified,
                lifecycleFor(featureCode)
            )
            if (batch.size >= IMPORT_BATCH_SIZE) {
                importCityBatch(batch)
                imported += batch.size
                batch = mutableListOf()
            }
        }
        if (batch.isNotEmpty()) {
            importCityBatch(batch)
            imported += batch.size
        }
        return imported to importedIds
    }

    private fun importCityBatch(batch: List<PopulatedPlaceRow>) {
        jdbc.batchUpdate(
            """INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status)
               VALUES (?, 'CITY', ?, ?)
               ON CONFLICT (id) DO UPDATE SET canonical_name = EXCLUDED.canonical_name,
                 lifecycle_status = EXCLUDED.lifecycle_status, updated_at = now()""".trimIndent(),
            batch.map { row -> arrayOf<Any?>(entityId(row.geonameId), row.name, row.lifecycleStatus) }
        )
        jdbc.batchUpdate(
            """INSERT INTO city_detail(geo_entity_id, settlement_kind, population, admin1_code, admin2_code, timezone_id)
               VALUES (?, ?, ?, ?, ?, ?)
               ON CONFLICT (geo_entity_id) DO UPDATE SET settlement_kind = EXCLUDED.settlement_kind,
                 population = EXCLUDED.population, admin1_code = EXCLUDED.admin1_code,
                 admin2_code = EXCLUDED.admin2_code, timezone_id = EXCLUDED.timezone_id""".trimIndent(),
            batch.map { row -> arrayOf<Any?>(entityId(row.geonameId), row.featureCode, row.population, row.admin1Code, row.admin2Code, row.timezoneId) }
        )
        jdbc.batchUpdate(
            """INSERT INTO geo_entity_external_id(id, geo_entity_id, source_code, external_id, source_modified_at, last_imported_at)
               VALUES (?, ?, 'GEONAMES', ?, ?, now())
               ON CONFLICT (source_code, external_id) DO UPDATE SET geo_entity_id = EXCLUDED.geo_entity_id,
                 source_modified_at = EXCLUDED.source_modified_at, last_imported_at = now()""".trimIndent(),
            batch.map { row -> arrayOf<Any?>(externalReferenceId(row.geonameId), entityId(row.geonameId), row.geonameId.toString(), row.modifiedOn?.let { Date.valueOf(it) }) }
        )
        jdbc.batchUpdate(
            """INSERT INTO geo_entity_geometry(id, geo_entity_id, geometry_role, geom, source_code)
               VALUES (?, ?, 'PRIMARY', ST_SetSRID(ST_Point(?, ?), 4326), 'GEONAMES')
               ON CONFLICT (id) DO UPDATE SET geom = EXCLUDED.geom, source_code = 'GEONAMES'""".trimIndent(),
            batch.map { row -> arrayOf<Any?>(geometryId(row.geonameId), entityId(row.geonameId), row.longitude, row.latitude) }
        )
        val located = batch.filter { it.countryGeoEntityId != null }
        if (located.isNotEmpty()) {
            jdbc.batchUpdate(
                """INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code)
                   VALUES (?, ?, ?, 'CONTAINS', 'GEONAMES') ON CONFLICT DO NOTHING""".trimIndent(),
                located.map { row -> arrayOf<Any?>(relationshipId(requireNotNull(row.countryGeoEntityId), row.geonameId), row.countryGeoEntityId, entityId(row.geonameId)) }
            )
        }
        val specialContainment = batch.mapNotNull { row ->
            val specialKey = CountryCategoryRules.specialTerritoryForPopulatedPlace(
                row.countryCode, row.admin1Code, row.geonameId, row.latitude, row.longitude
            ) ?: return@mapNotNull null
            val parentId = SPECIAL_TERRITORY_IDS.getValue(specialKey)
            arrayOf<Any?>(relationshipId(parentId, row.geonameId), parentId, entityId(row.geonameId))
        }
        if (specialContainment.isNotEmpty()) {
            jdbc.batchUpdate(
                """INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code)
                   VALUES (?, ?, ?, 'CONTAINS', 'TRIPVENTORY_SPECIAL') ON CONFLICT DO NOTHING""".trimIndent(),
                specialContainment
            )
        }
    }

    private fun importAlternateNames(
        alternateNamesZip: Path,
        importedGeoNamesIds: Set<Long>,
        countryEntitiesByGeoNamesId: Map<Long, UUID>
    ): Int {
        if (importedGeoNamesIds.isEmpty()) return 0
        var imported = 0
        var batch = mutableListOf<AlternateNameRow>()
        readFirstZipEntry(alternateNamesZip, "alternateNamesV2.txt") { line ->
            val fields = line.split('\t')
            if (fields.size < 10) return@readFirstZipEntry
            val geonameId = fields[1].toLongOrNull() ?: return@readFirstZipEntry
            if (geonameId !in importedGeoNamesIds) return@readFirstZipEntry
            val alternateNameId = fields[0].toLongOrNull() ?: return@readFirstZipEntry
            val languageTag = normalizeLanguageTag(fields[2]) ?: return@readFirstZipEntry
            val name = fields[3].trim().takeIf(String::isNotBlank)?.take(240) ?: return@readFirstZipEntry
            val isPreferred = fields[4] == "1"
            val isShort = fields[5] == "1"
            val isColloquial = fields[6] == "1"
            val isHistoric = fields[7] == "1"
            batch += AlternateNameRow(
                alternateNameId, geonameId, languageTag, name, isPreferred, isShort,
                isColloquial, isHistoric, parseYear(fields[8], start = true), parseYear(fields[9], start = false)
            )
            if (batch.size >= IMPORT_BATCH_SIZE) {
                importAlternateNameBatch(batch, countryEntitiesByGeoNamesId)
                imported += batch.size
                batch = mutableListOf()
            }
        }
        if (batch.isNotEmpty()) {
            importAlternateNameBatch(batch, countryEntitiesByGeoNamesId)
            imported += batch.size
        }
        return imported
    }

    private fun importAlternateNameBatch(
        batch: List<AlternateNameRow>,
        countryEntitiesByGeoNamesId: Map<Long, UUID>
    ) {
        jdbc.batchUpdate(
            """INSERT INTO geo_entity_name(
                   id, geo_entity_id, name, language_tag, name_type, source_code, source_external_id,
                   is_preferred_name, is_short_name, is_colloquial, valid_from, valid_to)
               SELECT ?, ?, ?, ?, ?, 'GEONAMES_ALT', ?, ?, ?, ?, ?, ?
                WHERE EXISTS (SELECT 1 FROM geo_entity_external_id ref
                               WHERE ref.source_code = 'GEONAMES' AND ref.external_id = ? AND ref.geo_entity_id = ?)
               ON CONFLICT (source_code, source_external_id)
                 WHERE source_code IS NOT NULL AND source_external_id IS NOT NULL
               DO UPDATE SET geo_entity_id = EXCLUDED.geo_entity_id, name = EXCLUDED.name,
                 language_tag = EXCLUDED.language_tag, name_type = EXCLUDED.name_type,
                 is_preferred_name = EXCLUDED.is_preferred_name, is_short_name = EXCLUDED.is_short_name,
                 is_colloquial = EXCLUDED.is_colloquial, valid_from = EXCLUDED.valid_from,
                 valid_to = EXCLUDED.valid_to""".trimIndent(),
            batch.map { row ->
                val geoId = countryEntitiesByGeoNamesId[row.geonameId] ?: entityId(row.geonameId)
                arrayOf<Any?>(
                    alternateNameEntityId(row.alternateNameId), geoId, row.name, row.languageTag,
                    if (row.isHistoric) "HISTORICAL" else "ALIAS", row.alternateNameId.toString(),
                    row.isPreferred, row.isShort, row.isColloquial,
                    row.validFrom?.let { Date.valueOf(it) }, row.validTo?.let { Date.valueOf(it) },
                    row.geonameId.toString(), geoId
                )
            }
        )
    }

    private fun readFirstZipEntry(path: Path, expectedName: String, consume: (String) -> Unit) {
        ZipFile(path.toFile()).use { zip ->
            val entry = geoNamesDataEntry(zip, expectedName) ?: error("GeoNames archive lacks a unique expected data entry: $expectedName")
            zip.getInputStream(entry).bufferedReader(StandardCharsets.UTF_8).useLines { lines ->
                lines.forEach(consume)
            }
        }
    }

    private fun entityId(geonameId: Long) = stableId("GEONAMES:$geonameId")
    private fun externalReferenceId(geonameId: Long) = stableId("GEONAMES:REF:$geonameId")
    private fun geometryId(geonameId: Long) = stableId("GEONAMES:POINT:$geonameId")
    private fun alternateNameEntityId(alternateNameId: Long) = stableId("GEONAMES:ALT:$alternateNameId")
    private fun relationshipId(countryId: UUID, cityId: Long) = stableId("GEONAMES:CONTAINS:$countryId:$cityId")

    private fun stableId(key: String) = UUID.nameUUIDFromBytes(key.toByteArray(StandardCharsets.UTF_8))

    private fun requireRegularFile(path: Path, label: String) {
        require(Files.isRegularFile(path) && Files.isReadable(path)) { "$label is missing or unreadable: $path" }
    }

    private fun normalizeLanguageTag(raw: String): String? {
        val value = raw.trim().replace('_', '-').lowercase()
        if (value.length > 35 || !value.matches(Regex("[a-z]{2,3}(-[a-z0-9]{2,8})*"))) return null
        if (value in setOf("und", "abbr", "post", "iata", "icao", "faac", "wkdt", "link")) return null
        return value
    }

    private fun parseYear(raw: String, start: Boolean): LocalDate? {
        val year = raw.trim().toIntOrNull()?.takeIf { it in 1..9999 } ?: return null
        return runCatching { if (start) LocalDate.of(year, 1, 1) else LocalDate.of(year, 12, 31) }.getOrNull()
    }

    private fun lifecycleFor(featureCode: String): String = when (featureCode) {
        "PPLH" -> "HISTORICAL"
        "PPLQ", "PPLW" -> "CLOSED"
        else -> "ACTIVE"
    }

    /** ISO 3166-1 contains sovereign states and many dependencies; membership is multi-dimensional. */
    private data class CountryImportIndex(
        val byIso2: Map<String, UUID>,
        val byGeoNamesId: Map<Long, UUID>
    )

    private data class CountryMapCentre(val geonameId: Long, val geoEntityId: UUID, val latitude: Double, val longitude: Double)

    private val mapCentreGeometryId: (Long) -> UUID = { id -> stableId("GEONAMES:MAP_CENTER:$id") }

    private data class CountryRow(
        val iso2: String, val iso3: String, val name: String, val geonameId: Long,
        val geoEntityId: UUID, val unitKind: String
    )

    private data class PopulatedPlaceRow(
        val geonameId: Long, val name: String, val featureCode: String, val latitude: Double, val longitude: Double,
        val countryCode: String?, val countryGeoEntityId: UUID?, val population: Long?, val admin1Code: String?, val admin2Code: String?,
        val timezoneId: String?, val modifiedOn: LocalDate?, val lifecycleStatus: String
    )

    private data class AlternateNameRow(
        val alternateNameId: Long, val geonameId: Long, val languageTag: String, val name: String,
        val isPreferred: Boolean, val isShort: Boolean, val isColloquial: Boolean, val isHistoric: Boolean,
        val validFrom: LocalDate?, val validTo: LocalDate?
    )
}

data class GeoNamesImportSummary(
    val countriesImported: Int,
    val populatedPlacesImported: Int,
    val languageNamesProcessed: Int
)
