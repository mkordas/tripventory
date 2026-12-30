package io.tripventory.publicweb.web

import io.tripventory.publicweb.catalogue.CountryDefinition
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
 * server-rendered public web (search autocomplete, SVG map geometry, great-circle distance,
 * and anonymous compare). Never reads or leaks authenticated account data.
 */
@RestController
@RequestMapping("/api/v1/public/web")
class PublicWebApiController(
    private val catalogue: PublicCatalogueFacade,
) {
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
        val setA = a.split(',').map { it.trim().uppercase() }.filter { it.isNotEmpty() }.take(300).toSet()
        val setB = b.split(',').map { it.trim().uppercase() }.filter { it.isNotEmpty() }.take(300).toSet()
        val r = catalogue.compareSets(setA, setB, definition)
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
                    "denominator" to r.definitionDenominator,
                    "note" to "Both visited never implies travelled together.",
                )
            )
    }
}
