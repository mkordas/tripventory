package io.tripventory.geography.application

import io.tripventory.shared.explore.autovisit.VisitProfileBundle
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Loads the reviewed automatic-visit classes and sharded profiles (TV-819).
 *
 * `gps-visit-profiles/index.json` is written by `scripts/generate-gps-visit-profiles.py`; the bundle version is
 * recomputed here from the exact resource bytes, so a stale index fails fast instead of syncing mismatched modes.
 */
class VisitProfileCatalogLoader(private val root: String = "catalogue") {
    val bundle: VisitProfileBundle by lazy { load() }

    private fun load(): VisitProfileBundle {
        val classesBytes = bytes("$root/$CLASSES")
        val index = VisitProfileBundle.parseIndex(String(bytes("$root/$PROFILES/index.json"), StandardCharsets.UTF_8))
        require(index.schemaVersion == 1) { "unsupported visit profile index ${index.schemaVersion}" }
        require(index.shards == index.shards.sorted().distinct()) { "visit profile shards must be sorted and unique" }
        val shards = index.shards.map { it to bytes("$root/$PROFILES/$it.json") }
        val computed = versionOf(classesBytes, shards)
        require(computed == index.bundleVersion) { "gps-visit-profiles/index.json is stale: run scripts/generate-gps-visit-profiles.py --write" }
        val profiles = shards.flatMap { (_, b) -> VisitProfileBundle.parseShard(String(b, StandardCharsets.UTF_8)) }
        require(profiles.map { it.geoEntityId }.sorted() == index.profiles.keys.sorted()) { "visit profile index does not match shards" }
        profiles.forEach { p ->
            require(index.profiles.getValue(p.geoEntityId).version == p.version) { "visit profile ${p.geoEntityId} version mismatch" }
            require(p.problems().isEmpty()) { "visit profile ${p.geoEntityId}: ${p.problems()}" }
        }
        return VisitProfileBundle(computed, VisitProfileBundle.parseClasses(String(classesBytes, StandardCharsets.UTF_8)), profiles)
    }

    private fun bytes(path: String): ByteArray =
        requireNotNull(javaClass.classLoader.getResourceAsStream(path)) { "Required visit profile resource not found: $path" }
            .use { it.readBytes() }

    companion object {
        const val CLASSES = "gps-visit-classes.tsv"
        const val PROFILES = "gps-visit-profiles"

        /** Same digest as the generator: named, NUL-separated classes then shards in index order; 16 hex chars. */
        fun versionOf(classes: ByteArray, shards: List<Pair<String, ByteArray>>): String {
            val digest = MessageDigest.getInstance("SHA-256")
            fun part(name: String, body: ByteArray) {
                digest.update(name.toByteArray(StandardCharsets.UTF_8))
                digest.update(0)
                digest.update(body)
                digest.update(0)
            }
            part(CLASSES, classes)
            shards.forEach { (name, body) -> part("$PROFILES/$name.json", body) }
            return digest.digest().joinToString("") { "%02x".format(it) }.take(16)
        }
    }
}
