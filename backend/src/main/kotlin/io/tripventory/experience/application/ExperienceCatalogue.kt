package io.tripventory.experience.application

import io.tripventory.geography.unesco.UnescoCatalogLoader
import io.tripventory.shared.api.ExperienceGuideDto
import io.tripventory.shared.resources.Utf8Properties
import io.tripventory.sights.application.CuratedSightCatalogLoader
import org.springframework.core.io.support.PathMatchingResourcePatternResolver
import org.springframework.stereotype.Component
import java.nio.charset.StandardCharsets
import java.util.UUID

/**
 * Loads every TSV shard under catalogue/experience at startup (TV-1035) and serves verified visit guidance by canonical
 * attraction entity. Attraction keys resolve the same way as the attraction achievement catalogue: a curated slug, or
 * `unesco-N` mapped to its curated entity when one exists. Localized keys resolve in
 * `catalogue/experience-i18n/<shard>/<locale>.properties` for all seven locales.
 * Startup fails on an unknown attraction, a place in two shards, bad grammar, a missing or orphan locale key,
 * or an oversized shard.
 */
@Component
class ExperienceCatalogue(
    private val sights: CuratedSightCatalogLoader,
    private val unesco: UnescoCatalogLoader,
) {
    companion object {
        const val SHARD_DIR = "catalogue/experience"
        const val I18N_DIR = "catalogue/experience-i18n"
        const val DEFAULT_LOCALE = "en"
    }

    private class Entry(val record: ExperienceRecord, val texts: Map<String, Map<String, String>>)

    private val resolver = PathMatchingResourcePatternResolver()
    private val entries: Map<UUID, Entry> = load()

    /** The guide for [entityId] in [locale] (base tag), or null when no verified field exists. */
    fun guideFor(entityId: UUID, locale: String?): ExperienceGuideDto? {
        val entry = entries[entityId] ?: return null
        val lang = locale?.takeIf { it in CuratedSightCatalogLoader.SUPPORTED_LOCALES } ?: DEFAULT_LOCALE
        val r = entry.record
        fun text(key: String?) = key?.let { entry.texts.getValue(lang).getValue(it) }
        return ExperienceGuideDto(
            bestMonths = r.bestMonths,
            avoidMonths = r.avoidMonths,
            bestTimeOfDay = r.bestTimeOfDay,
            typicalDurationMin = r.typicalDurationMin,
            signatureExperience = text(r.signatureExperienceKey),
            signatureConditions = r.signatureConditions,
            weatherSensitivity = r.weatherSensitivity,
            crowdSensitivity = r.crowdSensitivity,
            reservation = r.reservation,
            access = r.access,
            detourWorthiness = r.detourWorthiness,
            photoTip = text(r.photoTipKey),
            sourceUrls = r.sourceUrls,
            verifiedOn = r.verifiedOn.toString(),
        )
    }

    private fun load(): Map<UUID, Entry> {
        val shards = resolver.getResources("classpath*:$SHARD_DIR/*.tsv")
            .sortedBy { it.filename }
            .associate { res ->
                val name = requireNotNull(res.filename).removeSuffix(".tsv")
                name to res.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
            }
        val records = ExperienceGuideParser.parse(shards)
        val byEntity = hashMapOf<UUID, Entry>()
        val keysByShard = records.values.groupBy({ it.shard }, { listOfNotNull(it.signatureExperienceKey, it.photoTipKey) })
            .mapValues { (_, keys) -> keys.flatten().toSet() }
        requireUniqueExperienceCopyKeys(keysByShard)
        val copy = shards.keys.associateWith { shard -> loadLocales(shard) }

        // Locale copy is checked per shard: every referenced key present in all seven locales, and no orphan keys.
        shards.keys.forEach { shard ->
            val used = keysByShard[shard].orEmpty()
            val locales = copy.getValue(shard)
            CuratedSightCatalogLoader.SUPPORTED_LOCALES.forEach { lang ->
                val props = locales.getValue(lang)
                used.forEach { key ->
                    require(props.containsKey(key)) { "Missing '$key' in $I18N_DIR/$shard/$lang.properties" }
                }
                require((props.keys - used).isEmpty()) {
                    "Orphan keys in $I18N_DIR/$shard/$lang.properties: ${props.keys - used}"
                }
            }
        }
        records.values.forEach { record ->
            val entityId = resolveAttraction(record.attractionKey)
            require(byEntity.put(entityId, Entry(record, copy.getValue(record.shard))) == null) {
                "Attraction '${record.attractionKey}' resolves to an entity that already has experience data"
            }
        }
        return byEntity
    }

    private fun loadLocales(shard: String): Map<String, Map<String, String>> =
        CuratedSightCatalogLoader.SUPPORTED_LOCALES.associateWith { lang ->
            val path = "$I18N_DIR/$shard/$lang.properties"
            val stream = javaClass.classLoader.getResourceAsStream(path)
            if (stream == null) emptyMap()
            else Utf8Properties.parseStrict(stream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() })
        }

    private fun resolveAttraction(key: String): UUID {
        sights.allEntries.firstOrNull { it.slug == key }?.let { return it.geoEntityId }
        require(key.matches(Regex("unesco-[0-9]+"))) { "Unknown attraction '$key' in $SHARD_DIR" }
        val ref = key.removePrefix("unesco-")
        require(unesco.sites.any { it.unescoRef == ref }) { "Unknown UNESCO attraction '$key' in $SHARD_DIR" }
        val curated = unesco.curatedLinks.firstOrNull { it.unescoRef == ref }
        return curated?.let { link ->
            requireNotNull(sights.allEntries.firstOrNull { it.slug == link.slug }) {
                "Curated link '${link.slug}' for '$key' has no curated sight"
            }.geoEntityId
        } ?: UnescoCatalogLoader.entityId(ref)
    }
}

internal fun requireUniqueExperienceCopyKeys(keysByShard: Map<String, Set<String>>) {
    val shardByKey = mutableMapOf<String, String>()
    keysByShard.forEach { (shard, keys) ->
        keys.forEach { key ->
            val previousShard = shardByKey.putIfAbsent(key, shard)
            require(previousShard == null) {
                "Experience copy key '$key' is defined in both '$previousShard' and '$shard'"
            }
        }
    }
}
