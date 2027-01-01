package io.tripventory.compose.founder

import io.tripventory.compose.ApiCallException
import io.tripventory.shared.api.*

/** Synthetic content. None of it is a statement by the founder. */
internal class FakeFounderApi(var founderAccount: Boolean = false, var published: Boolean = true) : FounderApi {
    val calls = mutableListOf<String>()
    var failNext: ApiCallException? = null
    private val garda = "00000000-0000-4000-8000-00000000000"

    private fun <T> call(name: String, value: () -> T): T {
        calls += name
        failNext?.let { failNext = null; throw it }
        return value()
    }

    val countries = listOf(FounderCountryDto("ITA", "Italy", "🇮🇹"), FounderCountryDto("POL", "Poland", "🇵🇱"), FounderCountryDto("NOR", "Norway", "🇳🇴"), FounderCountryDto("JPN", "Japan", "🇯🇵"))
    private val stops = listOf(
        FounderStopDto(1, garda + "1", "CITY", "Riva del Garda", 1, FounderPointDto(45.885, 10.843)), FounderStopDto(2, garda + "2", "ATTRACTION", "Cima Capi", 1, FounderPointDto(45.874, 10.815), categoryCode = "PEAK"),
        FounderStopDto(3, garda + "3", "ATTRACTION", "Santuario Madonna della Corona", 3, FounderPointDto(45.654, 10.855), categoryCode = "SACRED"),
    )
    var place = FounderPlaceDto(
        garda + "2", "en",
        listOf(
            FounderTextDto("VERDICT", "Sample verdict: short route, big view."), FounderTextDto("INSIDER_TIP", "Sample tip: start before nine and carry water."),
            FounderTextDto("FIRST_IMPRESSION", "Sample first impression, two short sentences long. This one is the second."), FounderTextDto("DETOUR", "Sample answer: yes, half a day."),
            FounderTextDto("WOULD_CHANGE", "Sample change: leave more time for the descent."),
        ),
        listOf(FounderMarkDto("FOUNDERS_PICK"), FounderMarkDto("BEEN_THERE", "2025-06"), FounderMarkDto("TRAIL_TESTED", "2025-06")),
        listOf(FounderFactDto("PARKING_PRICE", "Summer", "€8 per day", "Sign at the car park", "2026-08-10", "2027-08-10")),
    )
    var subject = FounderSubjectDto(
        "s1", "COLLECTION", slug = "worth-flying-for",
        revisions = listOf(
            FounderRevisionDto("r1", "en", 1, "PUBLISHED", 4, listOf(FounderTextDto("TITLE", "Sample collection"), FounderTextDto("INTRO", "Sample introduction."))),
            FounderRevisionDto("r2", "pl", 1, "DRAFT", 1, listOf(FounderTextDto("TITLE", "Przykładowa kolekcja")), stale = true),
        ),
        draftStops = stops.map { it.copy(day = null) },
    )
    var savedDraft: SaveFounderDraftRequestDto? = null

    override suspend fun profile() = call("profile") {
        if (!published) throw ApiCallException(404, "This profile is not available.")
        FounderProfileDto(
            locale = "en",
            texts = listOf(FounderTextDto("HEADLINE", "Sample opening line of the profile."), FounderTextDto("INTRO", "Sample introduction in two sentences. It stands in for the approved biography."),
                FounderTextDto("STORY", "Sample story paragraph.\n\nSecond sample paragraph."), FounderTextDto("CLOSING", "Sample closing line.")),
            stats = FounderStatsDto(4, 2, 12), countries = countries,
            journeys = listOf(FounderListingDto("lake-garda", "en", "Sample journey: Lake Garda", "Three days between the lake and the rock.", 3, "2026-09-01", stops.mapNotNull { it.point })),
            collections = listOf(FounderListingDto("worth-flying-for", "en", "Sample collection", "A sample selection.", 3, "2026-09-01", listOf(FounderPointDto(64.1, -21.9), FounderPointDto(30.3, 35.4), FounderPointDto(-25.7, -54.4), FounderPointDto(-17.9, 25.8)))),
            stories = listOf(FounderListingDto("could-live", "en", "Sample story", null)),
        )
    }
    override suspend fun place(id: String) = call("place") { place }
    override suspend fun guide(section: FounderSection, slug: String) = call("guide") {
        FounderGuideDto(slug, "en", "Sample ${section.segment}", listOf(FounderTextDto("INTRO", "Sample introduction."), FounderTextDto("ADVICE", "Sample advice.")),
            if (section == FounderSection.JOURNEY) stops else if (section == FounderSection.COLLECTION) stops.map { it.copy(day = null) } else emptyList(), "2026-09-01")
    }
    override suspend fun compare() = call("compare") { FounderCompareDto(countries.take(1), countries.drop(3), countries.subList(1, 3), stops.drop(2).map { it.copy(day = null) }) }
    override suspend fun progress(slug: String) = call("progress") { FounderProgressDto(1, 3) }
    override suspend fun saveAll(slug: String) = call("saveAll") { FounderSaveAllResultDto(1, 1, 1) }
    val copies = mutableListOf<CopyFounderJourneyRequestDto>()
    override suspend fun copyJourney(slug: String, request: CopyFounderJourneyRequestDto): TravelPlanDto { copies += request; return call("copy") { plan } }
    val plan = TravelPlanDto("p1", "Sample journey: Lake Garda", "2027-05-01", stops.map { TravelPlanStopDto(it.geoEntityId, it.entityType, it.name, "2027-05-0${it.day}") })
    override suspend fun plans() = call("plans") { listOf(plan) }
    override suspend fun deletePlan(id: String) = call("deletePlan") { }

    override suspend fun access() = call("access") { founderAccount }
    private val queue = (1..12).map { FounderQueuePlaceDto("10000000-0000-4000-8000-0000000000" + (10 + it), "Sample place $it") }
    override suspend fun overview() = call("overview") {
        FounderStudioDto(listOf(subject), queue, queue.take(2), listOf(FounderStudioFactDto("f1", garda + "2", "Cima Capi", place.facts.first())), listOf("COUNTRIES"))
    }
    override suspend fun importStarter() = call("starter") { subject }
    override suspend fun setMetric(request: SetFounderMetricRequestDto) = call("metric") { FounderStudioDto(listOf(subject), queue, emptyList(), emptyList(), listOf(request.metric)) }
    var visitProven = true
    override suspend fun studioPlace(id: String) = call("studioPlace") {
        FounderStudioPlaceDto(id, "Cima Capi", "ATTRACTION", visitProven, "sight:cima-capi", null, place.marks, listOf(FounderStudioFactDto("f1", id, "Cima Capi", place.facts.first())))
    }
    override suspend fun setMark(placeId: String, request: SetFounderMarkRequestDto) = studioPlace(placeId)
    override suspend fun checkFact(placeId: String, request: CheckFounderFactRequestDto) = studioPlace(placeId)
    override suspend fun revokeFact(id: String, request: RevokeFounderFactRequestDto) = call("revokeFact") { }
    override suspend fun create(request: CreateFounderSubjectRequestDto) = call("create") { FounderSubjectDto("s2", request.kind, request.geoEntityId, slug = request.slug) }
    override suspend fun saveDraft(subjectId: String, request: SaveFounderDraftRequestDto): FounderSubjectDto {
        savedDraft = request
        return call("saveDraft") { move(request.locale, "DRAFT", request.texts) }
    }
    override suspend fun saveStops(subjectId: String, request: SaveFounderStopsRequestDto) = call("saveStops") { subject }
    override suspend fun withdraw(subjectId: String) = call("withdraw") { subject.copy(revisions = emptyList()) }
    override suspend fun approve(revisionId: String, request: FounderTransitionRequestDto) = call("approve") { move("en", "APPROVED") }
    override suspend fun publish(revisionId: String, request: FounderTransitionRequestDto) = call("publish") { move("en", "PUBLISHED") }
    override suspend fun discard(revisionId: String, expectedRowVersion: Long) = call("discard") { subject }

    private fun move(locale: String, state: String, texts: List<FounderTextDto>? = null): FounderSubjectDto {
        val before = subject.revisions.lastOrNull { it.locale == locale }
        val next = FounderRevisionDto("r9", locale, 2, state, (before?.rowVersion ?: 0) + 1, texts ?: before?.texts.orEmpty())
        subject = subject.copy(revisions = subject.revisions.filter { it.locale != locale || it.state == "PUBLISHED" && state != "PUBLISHED" } + next)
        return subject
    }
}
