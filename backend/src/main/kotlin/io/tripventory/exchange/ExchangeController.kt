package io.tripventory.exchange

import io.tripventory.identity.CurrentUserProvider
import io.tripventory.roadtrips.infrastructure.jdbc.JdbcGpxCityCandidateRepository
import io.tripventory.shared.api.*
import io.tripventory.story.application.JdbcPlaceCandidateResolver
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.web.bind.annotation.*
import java.util.Base64
import java.util.UUID
import jakarta.servlet.http.HttpServletResponse

@RestController
@RequestMapping("/api/v1/stories/exchange")
class ExchangeController(
    private val currentUser: CurrentUserProvider,
    private val exporter: ExchangeExport,
    private val resolver: JdbcPlaceCandidateResolver,
    private val nearby: JdbcGpxCityCandidateRepository,
    private val jdbc: JdbcTemplate
) {
    @ModelAttribute
    fun preventCaching(response: HttpServletResponse) {
        response.setHeader("Cache-Control","no-store")
        response.setHeader("Pragma","no-cache")
    }

    @GetMapping("/{format}")
    fun export(@PathVariable format: String) = exporter.export(currentUser.requireUserId(),format)

    @PostMapping("/preview")
    fun preview(@RequestBody file: ExchangeFile): ExchangePreview {
        val user = currentUser.requireUserId()
        require(file.base64.length <= ((LIMIT + 2) / 3) * 4)
        val data = Base64.getDecoder().decode(file.base64)
        var lookups = 0
        val drafts = try {
            readExchange(file.name,data) { ids ->
                require(++lookups <= 2000)
                val matched = ids.filterKeys { it in setOf("geonames","unesco_whc","wikidata") }.mapNotNull { (source,id) ->
                    require(id.length in 1..120)
                    jdbc.query(
                        """SELECT coalesce(g.canonical_entity_id,g.id) FROM geo_entity_external_id x
                           JOIN geo_entity g ON g.id = x.geo_entity_id WHERE x.source_code = ? AND x.external_id = ?""",
                        { rs,_ -> rs.getString(1) },source.uppercase(),id
                    ).singleOrNull()
                }.distinct()
                require(matched.size <= 1)
                matched.singleOrNull()
            }
        } catch (_: Exception) {
            throw IllegalArgumentException("Invalid or unsupported travel file")
        }
        val places = mutableMapOf<Pair<String,String?>,JdbcPlaceCandidateResolver.Resolution>()
        val airports = mutableMapOf<String,String>()
        fun airport(code: String?): String {
            val ident = requireNotNull(code).uppercase()
            require(ident.matches(Regex("[A-Z0-9]{3,4}")))
            return airports.getOrPut(ident) {
                val column = if (ident.length == 3) "current_iata_code" else "source_ident"
                requireNotNull(jdbc.query("SELECT geo_entity_id FROM airport_detail WHERE $column = ? LIMIT 2",
                    { rs,_ -> rs.getString(1) },ident).singleOrNull()) { "Unknown or ambiguous airport" }
            }
        }
        val resolved = drafts.map { j ->
            j.copy(visits = j.visits.map { v ->
                val coordinatesOnly = v.latitude != null && v.rawMention == "${v.latitude}, ${v.longitude}"
                val result = if (coordinatesOnly) JdbcPlaceCandidateResolver.Resolution(null,emptyList(),true)
                else places.getOrPut(v.rawMention to v.countryCode) {
                    resolver.resolve(v.rawMention,countryHint = v.countryCode)
                }
                val matching = result.candidates.filter { v.entityType == null || it.entityType == v.entityType }
                val spatial = run {
                    if (v.latitude == null || v.longitude == null) emptyList() else
                        nearby.nearestCities(v.latitude!!,v.longitude!!,25000.0,5).map {
                            StoryCandidatePlaceDto(it.geoEntityId.toString(),it.name,it.name,"CITY",
                                latitude = it.latitude,longitude = it.longitude)
                        }
                }
                val candidates = (matching + spatial).distinctBy { it.geoEntityId }
                val exact = matching.filter { it.similarity == 1.0 &&
                    (v.countryCode == null || it.countryCode.equals(v.countryCode,true)) }
                val named = exact.singleOrNull { it.geoEntityId == v.geoEntityId } ?: exact.singleOrNull()
                val best = named?.takeIf { p ->
                    v.latitude == null || spatial.any { it.geoEntityId == p.geoEntityId } ||
                        (p.latitude != null && p.longitude != null &&
                            kotlin.math.abs(p.latitude!! - v.latitude!!) < 0.01 && kotlin.math.abs(p.longitude!! - v.longitude!!) < 0.01)
                }
                v.copy(geoEntityId = best?.geoEntityId, displayName = best?.displayName,entityType = best?.entityType,
                    candidates = candidates,needsResolution = best == null)
            }, flights = j.flights.map { f ->
                require(f.departureDate != null)
                f.copy(originAirportId = airport(f.originIata),destinationAirportId = airport(f.destinationIata),
                    needsPassengerConfirmation = true)
            })
        }
        val operation = UUID.nameUUIDFromBytes("exchange-v1:$user:".toByteArray() + data)
        return ExchangePreview(resolved,operation.toString())
    }
}
