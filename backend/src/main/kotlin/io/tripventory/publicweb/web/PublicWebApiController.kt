package io.tripventory.publicweb.web

import io.tripventory.publicweb.catalogue.CountryDefinition
import io.tripventory.publicweb.catalogue.PublicCatalogueEngines
import io.tripventory.publicweb.catalogue.PublicCatalogueFacade
import io.tripventory.publicweb.catalogue.PublicLocale
import io.tripventory.publicweb.catalogue.PublicSearchResult
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Read-only, allowlisted public JSON endpoints for progressive enhancement of the
 * server-rendered public web (A3).
 *
 * - Serves ONLY static/cacheable public catalogue projections and ordinary public search.
 * - Never accepts or reflects private guest selections, exclusions, or user coordinates in URLs.
 * - All personal calculations (DNA, Compare, Where Next, Flight Distance, Nearby) execute
 *   strictly locally in the browser against these bounded public projections.
 */
@RestController
@RequestMapping("/api/v1/public/web")
class PublicWebApiController(
    private val catalogue: PublicCatalogueFacade,
) {
    @GetMapping("/countries-index.json", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun countriesIndex(): ResponseEntity<Map<String, Any>> {
        val denominators = CountryDefinition.entries.associate { def ->
            def.code to catalogue.countriesInDefinition(def).size
        }
        val items = catalogue.countries.map { c ->
            mapOf(
                "mapKey" to c.mapKey,
                "iso2" to c.isoAlpha2,
                "iso3" to c.isoAlpha3,
                "slug" to c.slug,
                "nameEn" to c.nameEn,
                "namePl" to c.namePl,
                "flag" to c.flagEmoji(),
                "continent" to c.continentCode,
                "defs" to CountryDefinition.entries.filter { c.inDefinition(it) }.map { it.code },
                "isMicrostate" to c.isMicrostate,
                "isIsland" to PublicCatalogueEngines.isIslandKey(c.mapKey),
                "isRemote" to PublicCatalogueEngines.isRemoteKey(c.mapKey),
                "isNordic" to PublicCatalogueEngines.isNordicKey(c.mapKey),
            )
        }
        val continents = catalogue.continents.map { c ->
            mapOf("code" to c.code, "nameEn" to c.nameEn, "namePl" to c.namePl)
        }
        return ResponseEntity.ok()
            .cacheControl(CacheControl.maxAge(1, TimeUnit.DAYS).cachePublic())
            .body(
                mapOf(
                    "version" to catalogue.snapshotVersion,
                    "denominators" to denominators,
                    "continents" to continents,
                    "countries" to items,
                )
            )
    }

    /** Bounded static candidate projection so /where-next ranks and excludes 100% locally (A3). */
    @GetMapping("/where-next-candidates.json", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun whereNextCandidates(
        @RequestParam(defaultValue = "en") lang: String,
    ): ResponseEntity<Map<String, Any>> {
        val loc = PublicLocale.fromCode(lang)
        val ranked = catalogue.places
            .sortedWith(compareByDescending<io.tripventory.publicweb.catalogue.PublicPlace> { it.score?.totalOutOf100 ?: -1.0 }.thenBy { it.slug })
            .take(120)
            .map { p ->
                val continents = p.countryKeys.mapNotNull { catalogue.countriesByKey[it]?.continentCode }.distinct()
                mapOf(
                    "slug" to p.slug,
                    "name" to p.name(loc),
                    "category" to p.category,
                    "countryKeys" to p.countryKeys,
                    "countries" to p.countryKeys.mapNotNull { catalogue.countriesByKey[it]?.name(loc) }.joinToString(", "),
                    "continents" to continents,
                    "score" to p.score?.let { (it.totalOutOf100 * 10.0).roundToInt() / 10.0 },
                    "href" to "${loc.pathPrefix}/places/${p.slug}",
                )
            }
        return ResponseEntity.ok()
            .cacheControl(CacheControl.maxAge(1, TimeUnit.DAYS).cachePublic())
            .body(mapOf("version" to catalogue.snapshotVersion, "candidates" to ranked))
    }

    /** Compact public place coordinate projection so /nearby computes distances 100% locally (A3). */
    @GetMapping("/places-geo.json", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun placesGeo(
        @RequestParam(defaultValue = "en") lang: String,
    ): ResponseEntity<Map<String, Any>> {
        val loc = PublicLocale.fromCode(lang)
        val places = catalogue.places.map { p ->
            mapOf(
                "slug" to p.slug,
                "name" to p.name(loc),
                "category" to p.category,
                "lat" to (p.latitude * 10000.0).roundToInt() / 10000.0,
                "lon" to (p.longitude * 10000.0).roundToInt() / 10000.0,
                "href" to "${loc.pathPrefix}/places/${p.slug}",
            )
        }
        return ResponseEntity.ok()
            .cacheControl(CacheControl.maxAge(1, TimeUnit.DAYS).cachePublic())
            .body(mapOf("version" to catalogue.snapshotVersion, "places" to places))
    }

    @GetMapping("/airports", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun airportsWithCoords(): ResponseEntity<List<Map<String, Any?>>> {
        val items = catalogue.airports
            .filter { it.latitude != null && it.longitude != null }
            .map { a ->
                mapOf(
                    "iata" to a.iata,
                    "icao" to a.icao,
                    "name" to a.name,
                    "lat" to a.latitude,
                    "lon" to a.longitude,
                )
            }
        return ResponseEntity.ok()
            .cacheControl(CacheControl.maxAge(1, TimeUnit.DAYS).cachePublic())
            .body(items)
    }

    @GetMapping("/search", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun search(
        @RequestParam(defaultValue = "") q: String,
        @RequestParam(defaultValue = "en") lang: String,
    ): ResponseEntity<List<PublicSearchResult>> {
        val trimmed = q.trim().take(80)
        val results = if (trimmed.length < 2) emptyList() else catalogue.search(trimmed, PublicLocale.fromCode(lang), 5)
        return ResponseEntity.ok()
            .cacheControl(CacheControl.maxAge(5, TimeUnit.MINUTES).cachePublic())
            .body(results)
    }

    @GetMapping("/world-map.json", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun worldMap(): ResponseEntity<ByteArray> =
        ResponseEntity.ok()
            .cacheControl(CacheControl.maxAge(7, TimeUnit.DAYS).cachePublic())
            .body(catalogue.mapGeometry.rawJsonBytes)

    @GetMapping("/quiz/{type}", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun quiz(
        @org.springframework.web.bind.annotation.PathVariable type: String,
        @RequestParam(defaultValue = "en") lang: String,
        @RequestParam(required = false) seed: Long?,
        @RequestParam(defaultValue = "10") count: Int,
    ): ResponseEntity<Map<String, Any>> {
        val cleanType = if (type == "airports") "airports" else "flags"
        val actualSeed = seed ?: System.currentTimeMillis()
        val questions = catalogue.generateQuiz(cleanType, PublicLocale.fromCode(lang), actualSeed, count)
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore().cachePrivate())
            .body(mapOf("type" to cleanType, "seed" to actualSeed, "questions" to questions))
    }
}
