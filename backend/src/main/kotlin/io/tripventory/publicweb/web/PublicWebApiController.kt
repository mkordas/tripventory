package io.tripventory.publicweb.web

import io.tripventory.publicweb.catalogue.CountryDefinition
import io.tripventory.publicweb.catalogue.PublicCatalogueFacade
import io.tripventory.publicweb.catalogue.PublicLocale
import io.tripventory.publicweb.catalogue.PublicSearchResult
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Read-only, allowlisted public JSON endpoints for progressive enhancement of the
 * server-rendered public web. Never reads or leaks authenticated account data.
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
            )
        }
        return ResponseEntity.ok()
            .cacheControl(CacheControl.maxAge(1, TimeUnit.DAYS).cachePublic())
            .body(mapOf("denominators" to denominators, "countries" to items))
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

    @GetMapping("/flight-distance", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun flightDistance(
        @RequestParam lat1: Double,
        @RequestParam lon1: Double,
        @RequestParam lat2: Double,
        @RequestParam lon2: Double,
    ): ResponseEntity<Map<String, Any>> {
        if (lat1 !in -90.0..90.0 || lat2 !in -90.0..90.0 || lon1 !in -180.0..180.0 || lon2 !in -180.0..180.0) {
            return ResponseEntity.badRequest().body(mapOf("error" to "invalid_coordinates"))
        }
        val km = catalogue.greatCircleKm(lat1, lon1, lat2, lon2)
        val mi = km * 0.621371
        return ResponseEntity.ok()
            .cacheControl(CacheControl.maxAge(1, TimeUnit.HOURS).cachePublic())
            .body(
                mapOf(
                    "km" to (km * 10.0).roundToInt() / 10.0,
                    "mi" to (mi * 10.0).roundToInt() / 10.0,
                    "method" to "great-circle-wgs84-straight-line",
                )
            )
    }

    @GetMapping("/compare", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun compare(
        @RequestParam(defaultValue = "") a: String,
        @RequestParam(defaultValue = "") b: String,
        @RequestParam(defaultValue = "UN_193") def: String,
    ): ResponseEntity<Map<String, Any>> {
        val definition = CountryDefinition.entries.firstOrNull { it.code == def } ?: CountryDefinition.UN_193
        val rawA = a.split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(300)
        val rawB = b.split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(300)
        val unknownA = rawA.filter { catalogue.resolveCountryToken(it) == null }
        val unknownB = rawB.filter { catalogue.resolveCountryToken(it) == null }
        val r = catalogue.compareSets(rawA.toSet(), rawB.toSet(), definition)
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore().cachePrivate())
            .body(
                mapOf(
                    "totalA" to r.totalA,
                    "totalB" to r.totalB,
                    "intersectionCount" to r.intersection.size,
                    "onlyACount" to r.onlyA.size,
                    "onlyBCount" to r.onlyB.size,
                    "unionCount" to r.union.size,
                    "intersection" to r.intersection,
                    "onlyA" to r.onlyA,
                    "onlyB" to r.onlyB,
                    "unknownTokens" to (unknownA + unknownB).distinct(),
                    "denominator" to r.definitionDenominator,
                    "note" to "Both visited never implies travelled together.",
                )
            )
    }

    @GetMapping("/where-next", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun whereNext(
        @RequestParam(defaultValue = "") selected: String,
        @RequestParam(defaultValue = "") exclude: String,
        @RequestParam(defaultValue = "0") offset: Int,
        @RequestParam(defaultValue = "en") lang: String,
    ): ResponseEntity<List<Map<String, Any?>>> {
        val loc = PublicLocale.fromCode(lang)
        val sel = selected.split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(300).toSet()
        val excl = exclude.split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(200).toSet()
        val slots = catalogue.whereNext(sel, excl, offset).map { s ->
            mapOf(
                "slot" to s.slot,
                "exhausted" to s.exhausted,
                "reason" to if (loc == PublicLocale.PL) s.reasonPl else s.reasonEn,
                "place" to s.place?.let { p ->
                    mapOf(
                        "slug" to p.slug,
                        "name" to p.name(loc),
                        "category" to p.category,
                        "description" to p.description(loc).orEmpty().take(120),
                        "score" to p.score?.let { (it.totalOutOf100 * 10.0).roundToInt() / 10.0 },
                        "href" to "${loc.pathPrefix}/places/${p.slug}",
                    )
                },
            )
        }
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore().cachePrivate())
            .body(slots)
    }

    @GetMapping("/dna", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun dna(
        @RequestParam(defaultValue = "") selected: String,
        @RequestParam(defaultValue = "en") lang: String,
    ): ResponseEntity<List<Map<String, Any>>> {
        val loc = PublicLocale.fromCode(lang)
        val sel = selected.split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(300).toSet()
        val res = catalogue.evaluateTravelDna(sel).map { a ->
            mapOf(
                "id" to a.id,
                "title" to if (loc == PublicLocale.PL) a.titlePl else a.titleEn,
                "explanation" to if (loc == PublicLocale.PL) a.explanationPl else a.explanationEn,
                "evidenceCount" to a.evidenceCount,
                "threshold" to a.threshold,
            )
        }
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore().cachePrivate())
            .body(res)
    }

    @GetMapping("/quiz/{type}", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun quiz(
        @PathVariable type: String,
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

    @GetMapping("/nearby", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun nearby(
        @RequestParam lat: Double,
        @RequestParam lon: Double,
        @RequestParam(defaultValue = "200") radiusKm: Int,
        @RequestParam(defaultValue = "en") lang: String,
    ): ResponseEntity<List<Map<String, Any?>>> {
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) {
            return ResponseEntity.badRequest().build()
        }
        val loc = PublicLocale.fromCode(lang)
        val matches = catalogue.nearbyToCoordinates(lat, lon, radiusKm.coerceIn(25, 500)).map { m ->
            mapOf(
                "slug" to m.place.slug,
                "name" to m.place.name(loc),
                "category" to m.place.category,
                "distanceKm" to m.distanceKm,
                "bandKm" to m.bandKm,
                "href" to "${loc.pathPrefix}/places/${m.place.slug}",
            )
        }
        return ResponseEntity.ok()
            .cacheControl(CacheControl.maxAge(5, TimeUnit.MINUTES).cachePublic())
            .body(matches)
    }
}
