package io.tripventory.founder.application

import io.tripventory.common.NotFoundException
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.countries.application.CountryProgress
import io.tripventory.footprint.application.UserFootprintRepository
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.founder.infrastructure.jdbc.FounderFact
import io.tripventory.founder.infrastructure.jdbc.FounderMark
import io.tripventory.founder.infrastructure.jdbc.FounderRevision
import io.tripventory.founder.infrastructure.jdbc.FounderStop
import io.tripventory.founder.infrastructure.jdbc.FounderSubject
import io.tripventory.founder.infrastructure.jdbc.JdbcFounderRepository
import io.tripventory.founder.infrastructure.jdbc.RevisionState
import io.tripventory.publicweb.catalogue.PublicCatalogueFacade
import io.tripventory.shared.api.FounderCompareDto
import io.tripventory.shared.api.FounderCountryDto
import io.tripventory.shared.api.FounderGuideDto
import io.tripventory.shared.api.FounderListingDto
import io.tripventory.shared.api.FounderMarkDto
import io.tripventory.shared.api.FounderMarkKind
import io.tripventory.shared.api.FounderMarkedPlacesDto
import io.tripventory.shared.api.FounderPlaceDto
import io.tripventory.shared.api.FounderProfileDto
import io.tripventory.shared.api.FounderProgressDto
import io.tripventory.shared.api.FounderStatsDto
import io.tripventory.shared.api.FounderStopDto
import io.tripventory.shared.api.FounderSubjectKind
import io.tripventory.shared.api.FounderTasteDto
import io.tripventory.shared.api.FounderTextField
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/** Publication decides what is listed and evidence decides what is claimed. Both are checked on every read. */
@Service
class FounderPublicService(
    private val access: FounderAccess,
    private val repository: JdbcFounderRepository,
    private val footprint: UserFootprintService,
    private val entities: UserFootprintRepository,
    private val countries: CountryCatalogService,
    private val catalogue: PublicCatalogueFacade,
    private val evidence: FounderEvidence,
    private val factSource: FounderFactSource,
    private val clock: Clock,
) {
    private val live = setOf(RevisionState.PUBLISHED, RevisionState.SCHEDULED)

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun place(place: UUID, locale: String): FounderPlaceDto {
        val empty = FounderPlaceDto(place.toString())
        val founder = access.founderId ?: return empty
        val entity = repository.entities(listOf(place))[place]?.takeIf { it.active } ?: return empty
        val text = repository.placeSubject(founder, place)?.let { liveTexts(listOf(it), locale)[it.id] }
        val stored = repository.marks(founder, listOf(place))
        val needed = text?.texts.orEmpty().any { it.firsthand == true } || stored.any { it.kind.needsVisit || it.month != null }
        val proof = if (needed) evidence.of(founder, entity.id, entity.entityType) else NOTHING
        val texts = text?.texts.orEmpty().filter { it.firsthand != true || proof.present }
        val today = today()
        return FounderPlaceDto(
            geoEntityId = place.toString(),
            locale = text?.locale?.takeIf { texts.isNotEmpty() },
            texts = texts.map { it.copy(firsthand = null) },
            marks = publicMarks(stored, proof, experienced = texts.any { it.firsthand == true }),
            facts = repository.facts(founder, place).filter { isCurrent(it, today) }.map { it.fact.copy(verified = it.sourceVersion != null && factSource.confirms(place, it.fact, today)) },
        )
    }

    /** Each label stands on its own evidence. A month that no recorded visit covers any more goes, and so does a label that needs it. */
    private fun publicMarks(stored: List<FounderMark>, proof: PlaceEvidence, experienced: Boolean): List<FounderMarkDto> {
        val shown = stored.filter { mark ->
            (!mark.kind.needsVisit || proof.present) && (!mark.kind.needsAttestation || mark.attestedOn != null) &&
                (!mark.kind.needsMonth || (mark.month != null && proof.covers(mark.month)))
        }
        val visited = experienced || shown.any { it.kind.needsVisit }
        return shown.sortedBy { it.kind.ordinal }.map { mark ->
            FounderMarkDto(mark.kind.name, mark.month?.takeIf(proof::covers)?.toString()?.take(7), mark.detail,
                editorial = mark.kind == FounderMarkKind.FOUNDERS_PICK && !visited, transit = mark.kind == FounderMarkKind.BEEN_THERE && proof.transitOnly)
        }
    }

    /** A check ends with its last day, and as soon as the catalogue value it confirmed changes or disappears. */
    internal fun isCurrent(fact: FounderFact, today: LocalDate): Boolean =
        LocalDate.parse(fact.fact.checkedOn) <= today && LocalDate.parse(fact.fact.validUntil) >= today && !isOutdated(fact, today)

    internal fun isOutdated(fact: FounderFact, today: LocalDate): Boolean =
        fact.sourceVersion != null && fact.sourceVersion != factSource.version(fact.geoEntityId, fact.fact.fact, today)

    fun airport(iata: String, locale: String): FounderPlaceDto? =
        access.founderId?.let { repository.airportId(iata) }?.let { place(it, locale) }?.takeUnless { it.isEmpty }

    /** One query for any number of cards. */
    @Transactional(readOnly = true)
    fun picks(): Set<UUID> = access.founderId?.let { founder ->
        repository.marks(founder, null).filter { it.kind == FounderMarkKind.FOUNDERS_PICK }.mapTo(linkedSetOf()) { it.geoEntityId }
    }.orEmpty()

    /** All public labels for lists and maps. One footprint read proves every visit. */
    @Transactional(readOnly = true)
    fun markedPlaces(): FounderMarkedPlacesDto {
        val founder = access.founderId ?: return FounderMarkedPlacesDto()
        val marks = repository.marks(founder, null).filter { it.kind in LISTED }
        if (marks.isEmpty()) return FounderMarkedPlacesDto()
        val active = repository.entities(marks.mapTo(linkedSetOf()) { it.geoEntityId }).filterValues { it.active }.keys
        val (picks, visits) = marks.filter { it.geoEntityId in active }.partition { it.kind == FounderMarkKind.FOUNDERS_PICK }
        val proven = if (visits.isEmpty()) emptySet() else footprint.visitedEntityIds(founder)
        fun ids(rows: List<FounderMark>) = rows.map { it.geoEntityId.toString() }.distinct().sorted()
        val (again, been) = visits.filter { it.geoEntityId in proven }.partition { it.kind == FounderMarkKind.WOULD_RETURN }
        return FounderMarkedPlacesDto(ids(picks), ids(been), ids(again))
    }

    /** Null until the biography is published: no other section appears on its own. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun profile(locale: String): FounderProfileDto? {
        val founder = access.founderId ?: return null
        val all = repository.subjects(founder, FounderSubjectKind.entries - FounderSubjectKind.PLACE_TAKE)
        val texts = liveTexts(all, locale)
        val bio = all.firstOrNull { it.kind == FounderSubjectKind.PROFILE }?.let { texts[it.id] } ?: return null
        val metrics = repository.metrics(founder)
        val progress = if (metrics.any { it != "AIRPORTS" }) countries.progress(founder, locale) else null
        val visited = progress?.let { it.counted(it.rules()) }.orEmpty()
        val listed = listings(all.filter { it.kind != FounderSubjectKind.PROFILE }, texts)
        return FounderProfileDto(
            locale = bio.locale,
            texts = bio.open().filter { it.field !in LANDING },
            stats = FounderStatsDto(
                countries = progress?.visitedCount?.takeIf { "COUNTRIES" in metrics },
                continents = visited.mapNotNull { catalogue.countriesByKey[it.mapKey]?.continentCode }.distinct().size.takeIf { "CONTINENTS" in metrics },
                airports = if ("AIRPORTS" in metrics) footprint.footprint(founder).airports.values.count { it.states.isNotEmpty() } else null,
            ),
            countingRules = progress?.ruleNames().orEmpty(),
            countries = visited.takeIf { "COUNTRY_MAP" in metrics }.orEmpty(),
            journeys = listed[FounderSubjectKind.JOURNEY].orEmpty(),
            collections = listed[FounderSubjectKind.COLLECTION].orEmpty(),
            stories = listed[FounderSubjectKind.STORY].orEmpty(),
        )
    }

    /** The landing page needs only this. Null while the profile or the figure is not public. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun introduction(locale: String): FounderProfileDto? {
        val founder = access.founderId ?: return null
        val bio = repository.subjects(founder, listOf(FounderSubjectKind.PROFILE)).firstOrNull()
            ?.let { liveTexts(listOf(it), locale)[it.id] } ?: return null
        val count = if ("COUNTRIES" in repository.metrics(founder)) countries.visitedCount(founder) else null
        return FounderProfileDto(locale = bio.locale, texts = bio.open(), stats = FounderStatsDto(countries = count))
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun guide(kind: FounderSubjectKind, slug: String, locale: String): FounderGuideDto {
        val missing = { NotFoundException("This page is not available.") }
        val founder = access.founderId ?: throw missing()
        val subject = repository.slugSubject(founder, kind, slug) ?: throw missing()
        val text = liveTexts(listOf(subject), locale)[subject.id] ?: throw missing()
        val stops = describe(publicStops(listOf(text))[text.id].orEmpty(), locale)
        if (kind.hasStops && stops.isEmpty()) throw missing()
        return FounderGuideDto(slug, text.locale, text.title(), text.open().filter { it.field != FounderTextField.TITLE.name },
            stops, text.publishedOn?.toString(), if (kind.hasStops) itineraryVersion(text, stops) else null)
    }

    /** Changes with the published list, its days, and a place that is no longer available. Never derived from private data. */
    private fun itineraryVersion(text: FounderRevision, stops: List<FounderStopDto>): String =
        sha256(text.editionId.toString() + stops.joinToString("") { "|${it.position}:${it.geoEntityId}:${it.day ?: ""}" }).take(32)

    @Transactional(readOnly = true)
    fun progress(viewer: UUID, slug: String, locale: String): FounderProgressDto {
        val members = guide(FounderSubjectKind.COLLECTION, slug, locale).stops.map { UUID.fromString(it.geoEntityId) }
        val visited = footprint.visitedEntityIds(viewer)
        return FounderProgressDto(members.count { it in visited }, members.size)
    }

    /** Uses only what both sides may see: the viewer's own map and the countries the founder released. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun compare(viewer: UUID, locale: String): FounderCompareDto {
        val founder = access.founderId?.takeIf { "COUNTRY_MAP" in repository.metrics(it) && profile(locale) != null }
            ?: throw NotFoundException("Michał's public map is not available.")
        // His profile decides which areas count, for both sides. Otherwise a difference in settings would look like a journey.
        val his = countries.progress(founder, locale)
        val theirs = his.counted(his.rules()).associateBy { it.mapKey }
        val yours = countries.progress(viewer, locale).counted(his.rules()).associateBy { it.mapKey }
        val picks = picks()
        val shared = footprint.presentAmong(viewer, picks)
        return FounderCompareDto(
            shared = yours.filterKeys { it in theirs }.values.toList(),
            onlyYours = yours.filterKeys { it !in theirs }.values.toList(),
            onlyFounders = theirs.filterKeys { it !in yours }.values.toList(),
            sharedPicks = describe(picks.filter { it in shared }.mapIndexed { i, id -> FounderStop(i + 1, id, null) }, locale),
            countingRules = his.ruleNames(),
            taste = taste(founder, viewer, picks),
        )
    }

    /** |both| / |either| of two lists made independently. Too small a sample gives no figure. */
    private fun taste(founder: UUID, viewer: UUID, picks: Set<UUID>): FounderTasteDto? {
        val collections = liveTexts(repository.subjects(founder, listOf(FounderSubjectKind.COLLECTION)), "en").values.toList()
        val offered = publicStops(collections).values.flatten().mapTo(hashSetOf()) { it.geoEntityId }
        val his = picks - offered
        val theirs = repository.wishlist(viewer) - offered
        val total = (his union theirs).size
        if (his.isEmpty() || theirs.isEmpty() || total < FounderTasteDto.MINIMUM) return null
        return FounderTasteDto((his intersect theirs).size, total)
    }

    private fun CountryProgress.ruleNames(): List<String> = categoryProgress.filter { it.included }.map { it.nameKey.substringAfterLast('.') }

    internal fun describe(stops: List<FounderStop>, locale: String): List<FounderStopDto> {
        val names = entities.describeEntities(stops.mapTo(linkedSetOf()) { it.geoEntityId.toString() }, locale)
        val looks = repository.looks(stops.mapTo(linkedSetOf()) { it.geoEntityId })
        return stops.mapNotNull { stop ->
            val look = looks[stop.geoEntityId]
            names[stop.geoEntityId.toString()]?.let {
                FounderStopDto(stop.position, it.entityId, it.entityType, it.name, stop.day, look?.point, look?.artKey, look?.categoryCode)
            }
        }
    }

    internal fun today(): LocalDate = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC)

    /**
     * The live text of each subject, preferring [locale]. A translation counts only beside the original it was made from,
     * with the same places, and only an original can be translated. An incomplete text is never shown.
     */
    private fun liveTexts(subjects: List<FounderSubject>, locale: String): Map<UUID, FounderRevision> {
        val today = today()
        val open = subjects.filter { it.completedOn == null || it.completedOn < today }
        val kinds = open.associate { it.id to it.kind }
        return repository.revisions(open.map { it.id }, live).filter { it.isLive(today) }.groupBy { it.subjectId }.mapNotNull { (id, rows) ->
            val kind = kinds.getValue(id)
            val newest = rows.distinctBy { it.locale }.filter { it.missing(kind).isEmpty() && (!kind.hasStops || it.editionId != null) }
            val originals = newest.filter { it.translatedFrom == null }.associateBy { it.id }
            val current = newest.filter { it.translatedFrom == null || originals[it.translatedFrom]?.editionId == it.editionId && it.translatedFrom in originals }
            (current.firstOrNull { it.locale == locale } ?: current.firstOrNull { it.locale == "en" } ?: current.firstOrNull())?.let { id to it }
        }.toMap()
    }

    private fun listings(subjects: List<FounderSubject>, texts: Map<UUID, FounderRevision>): Map<FounderSubjectKind, List<FounderListingDto>> {
        val stops = publicStops(texts.values).mapKeys { (revision, _) -> texts.values.first { it.id == revision }.subjectId }
        val covers = stops.mapValues { (_, rows) -> rows.map { it.geoEntityId }.take(COVER_PLACES) }
        val looks = repository.looks(covers.values.flatten().toSet())
        return subjects.mapNotNull { subject ->
            val text = texts[subject.id] ?: return@mapNotNull null
            val places = stops[subject.id].orEmpty().map { it.geoEntityId }.distinct().size
            if (subject.kind.hasStops && places == 0) return@mapNotNull null
            subject.kind to FounderListingDto(subject.slug!!, text.locale, text.title(), text.body(FounderTextField.INTRO), places, text.publishedOn?.toString(),
                covers[subject.id].orEmpty().mapNotNull { looks[it]?.point }, subject.topic, subject.featured)
        }.groupBy({ it.first }, { it.second })
    }

    /** The places each text was approved with, without the ones that left the catalogue since. */
    private fun publicStops(texts: Collection<FounderRevision>): Map<UUID, List<FounderStop>> {
        val lists = repository.stops(texts.mapNotNull { it.editionId }.toSet())
        val active = repository.entities(lists.values.flatten().mapTo(hashSetOf()) { it.geoEntityId }).filterValues { it.active }
        return texts.associate { text -> text.id to lists[text.editionId].orEmpty().filter { it.geoEntityId in active } }
    }

    private fun CountryProgress.rules(): Set<String> = categoryProgress.filter { it.included }.mapTo(hashSetOf()) { it.code }

    private fun CountryProgress.counted(rules: Set<String>): List<FounderCountryDto> =
        countries.filter { it.visited && it.counts(rules) }.map { FounderCountryDto(it.mapKey, it.name, it.flagEmoji) }

    private fun FounderRevision.body(field: FounderTextField): String? = texts.firstOrNull { it.field == field.name }?.body
    /** The Studio flag stays in the Studio. */
    private fun FounderRevision.open() = texts.map { it.copy(firsthand = null) }
    private fun FounderRevision.title(): String = body(FounderTextField.TITLE).orEmpty()

    private companion object {
        const val COVER_PLACES = 24
        val LISTED = setOf(FounderMarkKind.FOUNDERS_PICK, FounderMarkKind.BEEN_THERE, FounderMarkKind.WOULD_RETURN)
        val LANDING = setOf(FounderTextField.LANDING_LEAD.name, FounderTextField.LANDING_BODY.name)
        val NOTHING = PlaceEvidence(present = false, transitOnly = false, spans = emptyList())
    }
}

/** Required fields this text still lacks. */
internal fun FounderRevision.missing(kind: FounderSubjectKind): List<FounderTextField> =
    kind.required.filter { field -> texts.none { it.field == field.name && it.body.isNotBlank() } }
