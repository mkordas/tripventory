package io.tripventory.experience.application

import io.tripventory.geography.unesco.UnescoCatalogLoader
import io.tripventory.shared.api.ExperienceGuideDto
import io.tripventory.shared.resources.Utf8Properties
import io.tripventory.sights.application.CuratedSightCatalogLoader
import org.springframework.core.io.Resource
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
    private val entries: Map<UUID, Entry?> = load()

    internal val entityIds: Set<UUID> get() = entries.keys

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

    private fun load(): Map<UUID, Entry?> {
        val shards = resolver.getResources("classpath*:$SHARD_DIR/*.tsv")
            .sortedBy { it.filename }
            .associate { res ->
                val name = requireNotNull(res.filename).removeSuffix(".tsv")
                name to readBounded(res)
            }
        require(shards.isNotEmpty()) { "No experience shards found" }
        val resources = resolver.getResources("classpath*:$I18N_DIR/*/*")
        val localizedShards = resources.map { it.url.path.substringAfterLast("/$I18N_DIR/").substringBefore('/') }.toSet()
        requireKnownExperienceShards(shards.keys, localizedShards)
        resources.filter { it.filename?.endsWith(".tsv") == true }.forEach { readBounded(it) }
        val locales = resources.filter { it.filename?.endsWith(".properties") == true }
            .groupBy { it.url.path.substringAfterLast("/$I18N_DIR/").substringBefore('/') }
            .mapValues { (_, files) ->
                files.associate { file ->
                    val lang = requireNotNull(file.filename).removeSuffix(".properties")
                    require(lang in CuratedSightCatalogLoader.SUPPORTED_LOCALES) { "Unexpected locale: $file" }
                    lang to Utf8Properties.parseStrict(readBounded(file))
                }
            }
        return index(shards, locales)
    }

    private fun readBounded(resource: Resource): String {
        val limit = ExperienceGuideParser.MAX_SHARD_BYTES
        val bytes = resource.inputStream.use { it.readNBytes(limit + 1) }
        require(bytes.size <= limit) { "$resource exceeds 512 KB" }
        return String(bytes, StandardCharsets.UTF_8)
    }

    internal fun validate(shards: Map<String, String>, copy: Map<String, Map<String, Map<String, String>>>) {
        index(shards, copy)
    }

    private fun index(
        shards: Map<String, String>,
        copy: Map<String, Map<String, Map<String, String>>>,
    ): Map<UUID, Entry?> {
        requireKnownExperienceShards(shards.keys, copy.keys)
        val (owners, records) = ExperienceGuideParser.parseCatalogue(shards)
        val byEntity = hashMapOf<UUID, Entry?>()
        val keysByShard = records.values.groupBy({ it.shard }, { listOfNotNull(it.signatureExperienceKey, it.photoTipKey) })
            .mapValues { (_, keys) -> keys.flatten().toSet() }
        requireUniqueExperienceCopyKeys(keysByShard)

        // Locale copy is checked per shard: every referenced key present in all seven locales, and no orphan keys.
        shards.keys.forEach { shard ->
            val used = keysByShard[shard].orEmpty()
            val locales = copy[shard].orEmpty()
            CuratedSightCatalogLoader.SUPPORTED_LOCALES.forEach { lang ->
                val props = locales[lang].orEmpty()
                used.forEach { key ->
                    require(!props[key].isNullOrBlank()) { "Missing '$key' in $I18N_DIR/$shard/$lang.properties" }
                }
                require((props.keys - used).isEmpty()) {
                    "Orphan keys in $I18N_DIR/$shard/$lang.properties: ${props.keys - used}"
                }
            }
        }
        val canonicalOwners = hashMapOf<UUID, String>()
        owners.forEach { (key, shard) ->
            val entityId = resolveAttraction(key)
            val previous = canonicalOwners.putIfAbsent(entityId, shard)
            require(previous == null) { "Duplicate attraction $entityId in $previous.tsv and $shard.tsv" }
            // Empty rows still own their canonical ID and participate in the database integrity check.
            byEntity[entityId] = records[key]?.let { Entry(it, copy[shard].orEmpty()) }
        }
        return byEntity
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

internal fun requireKnownExperienceShards(shards: Set<String>, localized: Set<String>) {
    require(shards.containsAll(localized)) { "Orphan experience directories: ${localized - shards}" }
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
