package io.tripventory.founder.application

import io.tripventory.common.NotFoundException
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.countries.application.CountryProgress
import io.tripventory.footprint.application.UserFootprintRepository
import io.tripventory.footprint.application.UserFootprintService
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
import io.tripventory.shared.api.FounderPlaceDto
import io.tripventory.shared.api.FounderProfileDto
import io.tripventory.shared.api.FounderProgressDto
import io.tripventory.shared.api.FounderStatsDto
import io.tripventory.shared.api.FounderStopDto
import io.tripventory.shared.api.FounderSubjectKind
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
    private val clock: Clock,
) {
    private val live = setOf(RevisionState.PUBLISHED, RevisionState.SCHEDULED)

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun place(place: UUID, locale: String): FounderPlaceDto {
        val empty = FounderPlaceDto(place.toString())
        val founder = access.founderId ?: return empty
        val entity = repository.entities(listOf(place))[place]?.takeIf { it.active } ?: return empty
        val marks = repository.marks(founder, listOf(place))
        val text = repository.placeSubject(founder, place)?.let { liveTexts(listOf(it), locale)[it.id] }
        val firsthand = text?.texts.orEmpty().filter { FounderTextField.valueOf(it.field).firsthand }
        val proven = (firsthand.isNotEmpty() || marks.any { it.kind.needsVisit }) && visited(founder, entity.id, entity.entityType)
        val today = today()
        return FounderPlaceDto(
            geoEntityId = place.toString(),
            locale = text?.locale,
            texts = text?.texts.orEmpty().filter { proven || it !in firsthand },
            marks = marks.filter { proven || !it.kind.needsVisit }.sortedBy { it.kind.ordinal }
                .map { FounderMarkDto(it.kind.name, it.month?.toString()?.take(7)) },
            facts = repository.facts(founder, place).map { it.fact }
                .filter { LocalDate.parse(it.checkedOn) <= today && LocalDate.parse(it.validUntil) >= today },
        )
    }

    fun airport(iata: String, locale: String): FounderPlaceDto? =
        access.founderId?.let { repository.airportId(iata) }?.let { place(it, locale) }?.takeUnless { it.isEmpty }

    /** One query for any number of cards. */
    @Transactional(readOnly = true)
    fun picks(): Set<UUID> = access.founderId?.let { founder ->
        repository.marks(founder, null).filter { it.kind == FounderMarkKind.FOUNDERS_PICK }.mapTo(linkedSetOf()) { it.geoEntityId }
    }.orEmpty()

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
            texts = bio.texts,
            stats = FounderStatsDto(
                countries = progress?.visitedCount?.takeIf { "COUNTRIES" in metrics },
                continents = visited.mapNotNull { catalogue.countriesByKey[it.mapKey]?.continentCode }.distinct().size.takeIf { "CONTINENTS" in metrics },
                airports = if ("AIRPORTS" in metrics) footprint.footprint(founder).airports.values.count { it.states.isNotEmpty() } else null,
            ),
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
        return FounderProfileDto(locale = bio.locale, texts = bio.texts, stats = FounderStatsDto(countries = count))
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun guide(kind: FounderSubjectKind, slug: String, locale: String): FounderGuideDto {
        val missing = { NotFoundException("This page is not available.") }
        val founder = access.founderId ?: throw missing()
        val subject = repository.slugSubject(founder, kind, slug) ?: throw missing()
        val text = liveTexts(listOf(subject), locale)[subject.id] ?: throw missing()
        val stops = publicStops(listOf(subject))[subject.id].orEmpty()
        if (kind != FounderSubjectKind.STORY && stops.isEmpty()) throw missing()
        return FounderGuideDto(slug, text.locale, text.title(), text.texts.filter { it.field != FounderTextField.TITLE.name },
            describe(stops, locale), text.publishedOn?.toString())
    }

    @Transactional(readOnly = true)
    fun progress(viewer: UUID, slug: String): FounderProgressDto {
        val members = guide(FounderSubjectKind.COLLECTION, slug, "en").stops.map { UUID.fromString(it.geoEntityId) }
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
        )
    }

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

    internal fun visited(user: UUID, place: UUID, entityType: String): Boolean = when (entityType) {
        "ATTRACTION", "TRANSPORT_HUB" -> place in footprint.presentAmong(user, listOf(place))
        else -> place in footprint.visitedEntityIds(user)
    }

    internal fun today(): LocalDate = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC)

    /** The live text of each subject, preferring [locale]. A translation of a text that is no longer live does not count. */
    private fun liveTexts(subjects: List<FounderSubject>, locale: String): Map<UUID, FounderRevision> {
        val today = today()
        val open = subjects.filter { it.completedOn == null || it.completedOn < today }
        return repository.revisions(open.map { it.id }, live).filter { it.isLive(today) }.groupBy { it.subjectId }.mapNotNull { (id, rows) ->
            val newest = rows.distinctBy { it.locale }
            val ids = newest.map { it.id }
            val current = newest.filter { it.translatedFrom == null || it.translatedFrom in ids }
            (current.firstOrNull { it.locale == locale } ?: current.firstOrNull { it.locale == "en" } ?: current.firstOrNull())?.let { id to it }
        }.toMap()
    }

    private fun listings(subjects: List<FounderSubject>, texts: Map<UUID, FounderRevision>): Map<FounderSubjectKind, List<FounderListingDto>> {
        val stops = publicStops(subjects)
        val covers = stops.mapValues { (_, rows) -> rows.map { it.geoEntityId }.take(COVER_PLACES) }
        val looks = repository.looks(covers.values.flatten().toSet())
        return subjects.mapNotNull { subject ->
            val text = texts[subject.id] ?: return@mapNotNull null
            val places = stops[subject.id].orEmpty().map { it.geoEntityId }.distinct().size
            if (subject.kind != FounderSubjectKind.STORY && places == 0) return@mapNotNull null
            subject.kind to FounderListingDto(subject.slug!!, text.locale, text.title(), text.body(FounderTextField.INTRO), places, text.publishedOn?.toString(),
                covers[subject.id].orEmpty().mapNotNull { looks[it]?.point })
        }.groupBy({ it.first }, { it.second })
    }

    private fun publicStops(subjects: List<FounderSubject>): Map<UUID, List<FounderStop>> {
        val stops = repository.stops(subjects.map { it.id }, "PUBLISHED")
        val active = repository.entities(stops.values.flatten().mapTo(hashSetOf()) { it.geoEntityId }).filterValues { it.active }
        return stops.mapValues { (_, rows) -> rows.filter { it.geoEntityId in active } }
    }

    private fun CountryProgress.rules(): Set<String> = categoryProgress.filter { it.included }.mapTo(hashSetOf()) { it.code }

    private fun CountryProgress.counted(rules: Set<String>): List<FounderCountryDto> =
        countries.filter { it.visited && it.counts(rules) }.map { FounderCountryDto(it.mapKey, it.name, it.flagEmoji) }

    private fun FounderRevision.body(field: FounderTextField): String? = texts.firstOrNull { it.field == field.name }?.body
    private fun FounderRevision.title(): String = body(FounderTextField.TITLE).orEmpty()

    private companion object {
        const val COVER_PLACES = 24
    }
}
