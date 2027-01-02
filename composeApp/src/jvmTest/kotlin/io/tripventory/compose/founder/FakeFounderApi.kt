package io.tripventory.compose.founder

import io.tripventory.compose.ApiCallException
import io.tripventory.shared.api.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.Locale

/** The shipped Studio drafts in their real length, for captures that someone reads. They come from the files the Studio offers. */
internal object ShippedDrafts {
    private val folder = File("../backend/src/main/resources/founder")
    private val items = Json.parseToJsonElement(folder.resolve("draft-pack.json").readText()).jsonObject.getValue("items").jsonArray.map { it.jsonObject }
    fun texts(item: String, locale: String): List<FounderTextDto> =
        (items.first { it.getValue("id").jsonPrimitive.content == item }.getValue("texts") as JsonObject).getValue(locale).jsonArray.map {
            FounderTextDto(it.jsonObject.getValue("field").jsonPrimitive.content, it.jsonObject.getValue("body").jsonPrimitive.content)
        }
    fun profile(locale: String): List<FounderTextDto> = folder.resolve("starter-biography-$locale.txt").readText().trim().split("\n\n").let { parts ->
        listOf(FounderTextDto("HEADLINE", parts.first()), FounderTextDto("INTRO", parts[1]), FounderTextDto("STORY", parts.subList(2, parts.size - 1).joinToString("\n\n")), FounderTextDto("CLOSING", parts.last()))
    }
    fun listing(item: String, locale: String, places: Int, cover: List<FounderPointDto> = emptyList(), topic: String? = null) = texts(item, locale).associate { it.field to it.body }.let {
        FounderListingDto(item, locale, it.getValue("TITLE"), it["INTRO"], places, "2026-12-20", cover, topic)
    }
}

/** Synthetic content. None of it is a statement by the founder. With [real] the texts are the shipped drafts in that language. */
internal class FakeFounderApi(var founderAccount: Boolean = false, var published: Boolean = true, var real: String? = null) : FounderApi {
    val calls = mutableListOf<String>()
    var failNext: ApiCallException? = null
    var guideFailure: ApiCallException? = null
    private val garda = "00000000-0000-4000-8000-00000000000"

    private fun <T> call(name: String, value: () -> T): T {
        calls += name
        failNext?.let { failNext = null; throw it }
        return value()
    }

    val countries = listOf(FounderCountryDto("ITA", "Italy", "🇮🇹"), FounderCountryDto("POL", "Poland", "🇵🇱"), FounderCountryDto("NOR", "Norway", "🇳🇴"), FounderCountryDto("JPN", "Japan", "🇯🇵"))
    var stops = listOf(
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
        draftStops = stops.map { it.copy(day = null) }, stopsVersion = "s-1",
    )
    var savedDraft: SaveFounderDraftRequestDto? = null

    override suspend fun profile() = call("profile") {
        if (!published) throw ApiCallException(404, "This profile is not available.")
        real?.let { locale ->
            return@call FounderProfileDto(
                locale = locale, texts = ShippedDrafts.profile(locale), countries = world, countingRules = listOf("un_member", "un_observer"),
                journeys = listOf(FounderListingDto("lake-garda", locale, longTitle(locale), null, longStops.size, "2026-12-20", longStops.mapNotNull { it.point }, featured = true)),
                collections = listOf(
                    ShippedDrafts.listing("airports-worth-booking", locale, 9, listOf(FounderPointDto(17.6, -63.2), FounderPointDto(17.9, -62.8), FounderPointDto(27.7, 86.7))),
                    ShippedDrafts.listing("worth-the-detour", locale, 12, listOf(FounderPointDto(64.1, -21.9), FounderPointDto(30.3, 35.4), FounderPointDto(-25.7, -54.4))),
                    ShippedDrafts.listing("garda-from-above", locale, gardaMembers.size, gardaMembers.mapNotNull { it.point }),
                ),
                stories = listOf(ShippedDrafts.listing("three-hours-in-milan", locale, 0), ShippedDrafts.listing("making-room-for-600-mm", locale, 0, topic = "PHOTOGRAPHY")),
            )
        }
        FounderProfileDto(
            locale = "en",
            texts = listOf(FounderTextDto("HEADLINE", "Sample opening line of the profile."), FounderTextDto("INTRO", "Sample introduction in two sentences. It stands in for the approved biography."),
                FounderTextDto("STORY", "Sample story paragraph.\n\nSecond sample paragraph."), FounderTextDto("CLOSING", "Sample closing line.")),
            stats = FounderStatsDto(4, 2, 12), countingRules = listOf("un_member"), countries = countries,
            journeys = listOf(FounderListingDto("lake-garda", "en", "Sample journey: Lake Garda", "Three days between the lake and the rock.", 3, "2026-09-01", stops.mapNotNull { it.point })),
            collections = listOf(FounderListingDto("worth-flying-for", "en", "Sample collection", "A sample selection.", 3, "2026-09-01", listOf(FounderPointDto(64.1, -21.9), FounderPointDto(30.3, 35.4), FounderPointDto(-25.7, -54.4), FounderPointDto(-17.9, 25.8)))),
            stories = listOf(FounderListingDto("could-live", "en", "Sample story", null)),
        )
    }
    override suspend fun place(id: String) = call("place") { place }
    /** Enough countries to see how a dense map reads. They are a test pattern, not his history. */
    private val world get() = Locale.getISOCountries().map { Locale.of("", it) }.filterIndexed { index, _ -> index % 9 < 5 }
        .map { FounderCountryDto(it.isO3Country, it.getDisplayCountry(Locale.of(real ?: "en"))) }
    private fun longTitle(locale: String) = if (locale == "pl") "Cztery dni nad Gardą: ferraty, cytryny i kościół zawieszony na skale" else "Four days at Lake Garda: via ferratas, lemons and a church on a cliff"
    /** Four days, neighbours a few hundred metres apart, and a return to the first stop. */
    val longStops = listOf(
        FounderStopDto(1, garda + "1", "CITY", "Riva del Garda", 1, FounderPointDto(45.885, 10.843)),
        FounderStopDto(2, garda + "2", "ATTRACTION", "Via ferrata Fausto Susatti, Cima Capi", 1, FounderPointDto(45.874, 10.815), categoryCode = "PEAK"),
        FounderStopDto(3, garda + "4", "CITY", "Limone sul Garda", 2, FounderPointDto(45.813, 10.792)),
        FounderStopDto(4, garda + "5", "ATTRACTION", "Limonaia del Castèl", 2, FounderPointDto(45.814, 10.790), categoryCode = "MUSEUM"),
        FounderStopDto(5, garda + "6", "CITY", "Malcesine", 3, FounderPointDto(45.764, 10.809)),
        FounderStopDto(6, garda + "3", "ATTRACTION", "Santuario Madonna della Corona", 4, FounderPointDto(45.654, 10.855), categoryCode = "SACRED"),
        FounderStopDto(7, garda + "1", "CITY", "Riva del Garda", 4, FounderPointDto(45.885, 10.843)),
    )
    private val gardaMembers get() = longStops.distinctBy { it.geoEntityId }.map { it.copy(day = null) }
    var version = "v1"
    override suspend fun guide(section: FounderSection, slug: String) = call("guide") {
        guideFailure?.let { throw it }
        if (!published) throw ApiCallException(404, "This guide is not available.")
        real?.let { locale ->
            val texts = if (section == FounderSection.JOURNEY) emptyList() else ShippedDrafts.texts(slug, locale)
            return@call FounderGuideDto(slug, locale, texts.firstOrNull { it.field == "TITLE" }?.body ?: longTitle(locale), texts.filter { it.field != "TITLE" },
                when (section) { FounderSection.JOURNEY -> longStops; FounderSection.COLLECTION -> gardaMembers; else -> emptyList() }, "2026-12-20", version)
        }
        FounderGuideDto(slug, "en", "Sample ${section.segment}", listOf(FounderTextDto("INTRO", "Sample introduction."), FounderTextDto("ADVICE", "Sample advice.")),
            if (section == FounderSection.JOURNEY) stops else if (section == FounderSection.COLLECTION) stops.map { it.copy(day = null) } else emptyList(), "2026-09-01", version)
    }
    override suspend fun compare() = call("compare") { FounderCompareDto(countries.take(1), countries.drop(3), countries.subList(1, 3), stops.drop(2).map { it.copy(day = null) }, listOf("un_member"), taste) }
    var taste: FounderTasteDto? = null
    var marked = FounderMarkedPlacesDto()
    override suspend fun markedPlaces() = call("marks") { marked }
    var preference = FounderViewerPreferenceDto()
    override suspend fun preference() = call("preference") { preference }
    override suspend fun savePreference(value: FounderViewerPreferenceDto) = call("savePreference") { preference = value; value }
    override suspend fun progress(slug: String) = call("progress") { FounderProgressDto(1, if (real != null) gardaMembers.size else stops.size) }
    var savedVersion: String? = null
    override suspend fun saveAll(slug: String, request: SaveFounderCollectionRequestDto) = call("saveAll") { savedVersion = request.version; FounderSaveAllResultDto(1, 1, 1) }
    val copies = mutableListOf<CopyFounderJourneyRequestDto>()
    override suspend fun copyJourney(slug: String, request: CopyFounderJourneyRequestDto): TravelPlanDto { copies += request; return call("copy") { plan } }
    val plan = TravelPlanDto("p1", "Sample journey: Lake Garda", "2027-05-01", stops.map { TravelPlanStopDto(it.geoEntityId, it.entityType, it.name, "2027-05-0${it.day}") })
    override suspend fun plans() = call("plans") { listOf(plan) }
    override suspend fun deletePlan(id: String) = call("deletePlan") { }

    override suspend fun access() = call("access") { founderAccount }
    private val queue = (1..12).map { FounderQueuePlaceDto("10000000-0000-4000-8000-0000000000" + (10 + it), "Sample place $it") }
    override suspend fun overview() = call("overview") {
        FounderStudioDto(listOf(subject), queue, queue.take(2), listOf(FounderStudioFactDto("f1", garda + "2", "Cima Capi", place.facts.first())), listOf("COUNTRIES"), canPublish)
    }
    var pack = FounderPackDto("test", emptyList())
    val taken = mutableListOf<Triple<String, String, AcceptFounderPackTextRequestDto>>()
    override suspend fun pack() = call("pack") { pack }
    override suspend fun acceptPack(item: String, locale: String, request: AcceptFounderPackTextRequestDto) = call("acceptPack") { taken += Triple(item, locale, request); subject }
    override suspend fun feature(subjectId: String, featured: Boolean) = subject.let { subject = it.copy(featured = featured); overview() }
    override suspend fun importStarter() = call("starter") { subject }
    override suspend fun setMetric(request: SetFounderMetricRequestDto) = call("metric") { FounderStudioDto(listOf(subject), queue, emptyList(), emptyList(), listOf(request.metric)) }
    var canPublish = true
    var visitProven = true
    val marks = mutableListOf<SetFounderMarkRequestDto>()
    override suspend fun studioPlace(id: String) = call("studioPlace") {
        FounderStudioPlaceDto(id, "Cima Capi", "ATTRACTION", visitProven, ratingKey = "sight:cima-capi", marks = place.marks, facts = listOf(FounderStudioFactDto("f1", id, "Cima Capi", place.facts.first())))
    }
    override suspend fun setMark(placeId: String, request: SetFounderMarkRequestDto): FounderStudioPlaceDto { marks += request; return studioPlace(placeId) }
    override suspend fun checkFact(placeId: String, request: CheckFounderFactRequestDto) = studioPlace(placeId)
    override suspend fun revokeFact(id: String, request: RevokeFounderFactRequestDto) = call("revokeFact") { }
    override suspend fun create(request: CreateFounderSubjectRequestDto) = call("create") { FounderSubjectDto("s2", request.kind, request.geoEntityId, slug = request.slug) }
    override suspend fun saveDraft(subjectId: String, request: SaveFounderDraftRequestDto): FounderSubjectDto {
        savedDraft = request
        return call("saveDraft") { move(request.locale, "DRAFT", request.texts) }
    }
    override suspend fun saveStops(subjectId: String, request: SaveFounderStopsRequestDto) = call("saveStops") { subject }
    override suspend fun withdraw(subjectId: String) = call("withdraw") { subject.copy(revisions = emptyList()) }
    override suspend fun approve(revisionId: String, request: FounderTransitionRequestDto) = call("approve") { approved = request; move("en", "APPROVED") }
    var approved: FounderTransitionRequestDto? = null
    override suspend fun publish(revisionId: String, request: FounderTransitionRequestDto) = call("publish") { move("en", "PUBLISHED") }
    override suspend fun discard(revisionId: String, expectedRowVersion: Long) = call("discard") { subject }

    private fun move(locale: String, state: String, texts: List<FounderTextDto>? = null): FounderSubjectDto {
        val before = subject.revisions.lastOrNull { it.locale == locale }
        val next = FounderRevisionDto("r9", locale, 2, state, (before?.rowVersion ?: 0) + 1, texts ?: before?.texts.orEmpty(), stopsVersion = subject.stopsVersion)
        subject = subject.copy(revisions = subject.revisions.filter { it.locale != locale || it.state == "PUBLISHED" && state != "PUBLISHED" } + next)
        return subject
    }
}
