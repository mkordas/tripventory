package io.tripventory.publicweb.seo

import io.tripventory.founder.application.FounderPublicService
import io.tripventory.publicweb.catalogue.PublicLocale
import io.tripventory.publicweb.config.PublicWebProperties
import io.tripventory.shared.api.FounderIdentity
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Serves UTF-8 XML sitemap index and per-locale, per-family shards (< 50,000 URLs each)
 * containing only canonical, public, indexable 200 URLs, with ETag / 304 conditional GET.
 */
@RestController
class SitemapController(
    private val validator: PublicationValidator,
    private val properties: PublicWebProperties,
    private val founder: FounderPublicService? = null,
) {
    private val maxUrlsPerShard = 40_000

    private val cachedShards: Pair<String, Map<String, String>> by lazy {
        val report = validator.buildSnapshot()
        val grouped = report.eligible.groupBy { "${it.locale.code}-${it.family}" }
        val shards = LinkedHashMap<String, String>()
        val shardLastMod = LinkedHashMap<String, String?>()
        grouped.toSortedMap().forEach { (key, entries) ->
            entries.chunked(maxUrlsPerShard).forEachIndexed { idx, chunk ->
                val shardName = "$key-${idx + 1}"
                shards[shardName] = buildUrlSetXml(chunk)
                shardLastMod[shardName] = chunk.mapNotNull { validIsoDate(it.lastMod) }.maxOrNull()
            }
        }
        val indexXml = buildIndexXml(shards.keys.toList() + listOfNotNull(FOUNDER_SHARD.takeIf { founder != null }), shardLastMod)
        indexXml to shards
    }

    @GetMapping("/sitemap.xml", produces = [MediaType.APPLICATION_XML_VALUE])
    fun index(@RequestHeader(HttpHeaders.IF_NONE_MATCH, required = false) ifNoneMatch: String?): ResponseEntity<String> =
        xmlResponse(cachedShards.first, ifNoneMatch)

    @GetMapping("/sitemap-{shard}.xml", produces = [MediaType.APPLICATION_XML_VALUE])
    fun shard(
        @PathVariable shard: String,
        @RequestHeader(HttpHeaders.IF_NONE_MATCH, required = false) ifNoneMatch: String?,
    ): ResponseEntity<String> {
        if (shard == FOUNDER_SHARD && founder != null) return xmlResponse(buildFounderXml(founder), ifNoneMatch, CacheControl.noCache())
        val xml = cachedShards.second[shard] ?: return ResponseEntity.status(HttpStatus.NOT_FOUND).build()
        return xmlResponse(xml, ifNoneMatch)
    }

    /** Read live on each request, so a withdrawn page leaves the sitemap at once. */
    private fun buildFounderXml(founder: FounderPublicService): String {
        val paths = PublicLocale.entries.flatMap { loc ->
            val profile = founder.profile(loc.code) ?: return@flatMap emptyList()
            val root = loc.pathPrefix + FounderIdentity.PUBLIC_PATH
            listOf(root) + listOf("journeys" to profile.journeys, "collections" to profile.collections, "stories" to profile.stories)
                .flatMap { (section, pages) -> pages.map { "$root/$section/${it.slug}" } }
        }
        val urls = paths.joinToString("") { "  <url><loc>${xmlEscape(properties.normalizedBaseUrl + it)}</loc></url>\n" }
        return """<?xml version="1.0" encoding="UTF-8"?>""" + "\n" +
            """<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">""" + "\n$urls</urlset>\n"
    }

    private fun xmlResponse(
        xml: String,
        ifNoneMatch: String?,
        cache: CacheControl = CacheControl.maxAge(1, TimeUnit.HOURS).cachePublic(),
    ): ResponseEntity<String> {
        val etag = "\"${sha256Short(xml)}\""
        if (ifNoneMatch != null && ifNoneMatch.split(',').any { it.trim() == etag }) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag(etag).build()
        }
        return ResponseEntity.ok()
            .eTag(etag)
            .cacheControl(cache)
            .contentType(MediaType("application", "xml", Charsets.UTF_8))
            .body(xml)
    }

    private fun buildIndexXml(shardNames: List<String>, shardLastMods: Map<String, String?>): String {
        val base = properties.normalizedBaseUrl
        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        sb.append("""<sitemapindex xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">""").append('\n')
        shardNames.forEach { name ->
            sb.append("  <sitemap><loc>").append(xmlEscape("$base/sitemap-$name.xml")).append("</loc>")
            shardLastMods[name]?.let { lm ->
                sb.append("<lastmod>").append(xmlEscape(lm)).append("</lastmod>")
            }
            sb.append("</sitemap>\n")
        }
        sb.append("</sitemapindex>\n")
        return sb.toString()
    }

    private fun buildUrlSetXml(entries: List<PublicationEntry>): String {
        val base = properties.normalizedBaseUrl
        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        sb.append("""<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">""").append('\n')
        entries.forEach { entry ->
            sb.append("  <url><loc>").append(xmlEscape("$base${entry.fullPath}")).append("</loc>")
            validIsoDate(entry.lastMod)?.let { lm ->
                sb.append("<lastmod>").append(xmlEscape(lm)).append("</lastmod>")
            }
            sb.append("</url>\n")
        }
        sb.append("</urlset>\n")
        return sb.toString()
    }

    private fun validIsoDate(raw: String?): String? =
        raw?.trim()?.takeIf { Regex("^\\d{4}-\\d{2}-\\d{2}(T.*)?$").matches(it) }

    private fun xmlEscape(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace("\"", "&quot;").replace("'", "&apos;")

    private fun sha256Short(s: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
        return digest.take(10).joinToString("") { "%02x".format(it) }
    }

    private companion object { const val FOUNDER_SHARD = "founder-1" }
}
