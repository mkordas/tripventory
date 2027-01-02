package io.tripventory.compose.briefing

import io.tripventory.compose.UiStrings
import io.tripventory.compose.airportBriefingForIdentity
import io.tripventory.shared.api.AirportKnowledgeDto
import io.tripventory.shared.domain.SavedFlightOption

internal enum class BriefingGuideSection { ALL, SECURITY, LOUNGE, BAGGAGE, WIFI, WATER }

/** No gate, terminal, border zone or operator is guessed. Only airport-wide unconditional evidence becomes a value. */
internal fun briefingQuickFacts(knowledge:AirportKnowledgeDto?,airportId:String,iata:String,flight:SavedFlightOption,strings:UiStrings):UpcomingPictogramState? {
    val guide=airportBriefingForIdentity(knowledge,airportId,iata)?:return null
    val unknown="?"
    val rules=guide.securityRules.filter{it.direction in setOf("DEPARTURES","ALL")}
    val liquids=rules.takeIf{it.isNotEmpty()&&it.all{r->r.terminal.equals("all",true)&&r.queue.equals("STANDARD",true)&&r.notesEn.isNullOrBlank()&&r.additionalContainerLimitMl==null&&r.additionalContainerCount==null&&r.containerLimitMl!=null}}
        ?.mapNotNull{it.containerLimitMl}?.distinct()?.singleOrNull()
    val wifi=guide.wifiNetworks.filter{it.terminal.equals("all",true)&&it.zone.equals("MIXED",true)&&it.loungeBranchId==null}
    val free=wifi.map{it.isFree}.distinct().singleOrNull()
    val operator=flight.operatingCarrierCode?.uppercase()?.takeIf{it.matches(Regex("[A-Z0-9]{2,3}"))}
    val baggage=knowledge?.baggageAggregates.orEmpty().singleOrNull{it.airportIata==iata&&it.operatingAirline==operator&&it.windowDays==90&&it.publishable&&(it.uniquePersons?:0)>=5}
    fun rate(value:Double?)=value?.takeIf{it.isFinite()&&it in 0.0..1.0}?.let{strings.decimal(it*100,0)+"%"}?:unknown
    val liquidValue=liquids?.let{if(it>=1000&&it%1000==0) "${it/1000} L" else "$it ml"}?:unknown
    val wifiValue=if(free==true)strings.text("briefing.free") else unknown
    if(liquids==null&&free==null&&baggage==null&&guide.loungeProfiles.isEmpty())return null
    fun label(key:String,value:String)=strings.text(key)+": "+if(value==unknown)strings.text("airport.unknown") else value
    return UpcomingPictogramState(strings.text("briefing.quick.lounge_unknown"),unknown,
        label("briefing.security.title",liquidValue),liquidValue,label("briefing.baggage.dimension",rate(baggage?.dimensionRate)),rate(baggage?.dimensionRate),
        label("briefing.baggage.weight",rate(baggage?.weightRate)),rate(baggage?.weightRate),label("briefing.wifi.title",wifiValue),wifiValue)
}

/** Only current claim-covered fields of the backend's dated evidence projection can be shown as facts. */
internal data class WaterRefillDetail(
    val service: io.tripventory.shared.api.BriefingServiceDto,
    val place: io.tripventory.shared.api.BriefingPlaceDto?,
    val placeFields: Set<String>,
    val evidenceIds: List<String>,
)

internal fun waterRefillDetails(
    guide: io.tripventory.shared.api.AirportBriefingDto,
    departureOnly: Boolean = false,
    selectedTerminal: String = "all",
): List<WaterRefillDetail> = guide.services.mapNotNull { service ->
    val serviceClaims = guide.claims.filter { it.subjectId == service.id && it.evidenceIds.isNotEmpty() }
    if (service.category != "WATER_REFILL" || serviceClaims.none { "category" in it.fields }) return@mapNotNull null
    val place = guide.places.singleOrNull { it.id == service.placeId && it.airportId == guide.airportId }
        ?.takeIf { serviceClaims.any { c -> "placeId" in c.fields } }
    val placeClaims = guide.claims.filter { it.subjectId == place?.id && it.evidenceIds.isNotEmpty() }
    val fields = placeClaims.flatMap { it.fields }.toSet()
    // Mixed, transit, arrival and unknown flows are not verified for this departure.
    if (departureOnly && ("flow" !in fields || place?.flow != "DEPARTURES")) return@mapNotNull null
    val exactTerminal = place?.terminal?.takeIf { "terminal" in fields && !it.equals("unspecified", true) }
    if (!selectedTerminal.equals("all", true) && exactTerminal != null &&
        !exactTerminal.equals("all", true) && !exactTerminal.equals(selectedTerminal, true)) return@mapNotNull null
    WaterRefillDetail(service, place, fields, (serviceClaims + placeClaims).flatMap { it.evidenceIds }.distinct())
}

internal fun verifiedWaterServices(guide: io.tripventory.shared.api.AirportBriefingDto): List<io.tripventory.shared.api.BriefingServiceDto> =
    waterRefillDetails(guide).map { it.service }
