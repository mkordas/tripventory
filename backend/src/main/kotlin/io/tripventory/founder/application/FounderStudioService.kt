package io.tripventory.founder.application

import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.founder.infrastructure.jdbc.FounderFact
import io.tripventory.founder.infrastructure.jdbc.FounderMark
import io.tripventory.founder.infrastructure.jdbc.FounderRevision
import io.tripventory.founder.infrastructure.jdbc.FounderStop
import io.tripventory.founder.infrastructure.jdbc.FounderSubject
import io.tripventory.founder.infrastructure.jdbc.JdbcFounderRepository
import io.tripventory.founder.infrastructure.jdbc.RevisionState
import io.tripventory.shared.api.CheckFounderFactRequestDto
import io.tripventory.shared.api.CreateFounderSubjectRequestDto
import io.tripventory.shared.api.FounderMarkDto
import io.tripventory.shared.api.FounderMarkKind
import io.tripventory.shared.api.FounderQueuePlaceDto
import io.tripventory.shared.api.FounderRevisionDto
import io.tripventory.shared.api.FounderStudioDto
import io.tripventory.shared.api.FounderStudioFactDto
import io.tripventory.shared.api.FounderStudioPlaceDto
import io.tripventory.shared.api.FounderSubjectDto
import io.tripventory.shared.api.FounderSubjectKind
import io.tripventory.shared.api.FounderTextDto
import io.tripventory.shared.api.FounderTextField
import io.tripventory.shared.api.FounderTopic
import io.tripventory.shared.api.FounderTransitionRequestDto
import io.tripventory.shared.api.SaveFounderDraftRequestDto
import io.tripventory.shared.api.SaveFounderStopsRequestDto
import io.tripventory.shared.api.SetFounderMarkRequestDto
import io.tripventory.shared.api.SetFounderMetricRequestDto
import org.springframework.core.io.ClassPathResource
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/** Every method authorizes the founder before it reads or writes anything. */
@Service
@Transactional
class FounderStudioService(
    private val access: FounderAccess,
    private val repository: JdbcFounderRepository,
    private val public: FounderPublicService,
    private val footprint: UserFootprintService,
    private val evidence: FounderEvidence,
    private val factSource: FounderFactSource,
) {
    private val shown = setOf(RevisionState.DRAFT, RevisionState.APPROVED, RevisionState.SCHEDULED, RevisionState.PUBLISHED)
    private val live = setOf(RevisionState.SCHEDULED, RevisionState.PUBLISHED)

    @Transactional(readOnly = true)
    fun overview(locale: String): FounderStudioDto {
        val founder = access.requireDraftAccess()
        val subjects = repository.subjects(founder)
        // An editor sees the texts they may edit, never the founder's travel history.
        if (access.isEditor()) return FounderStudioDto(subjects.toDtos(locale), emptyList(), emptyList(), emptyList(), emptyList(), canPublish = false)
        val covered = subjects.mapNotNullTo(hashSetOf()) { it.geoEntityId }
        val visited = footprint.footprint(founder).places.keys.map(UUID::fromString)
        val today = public.today()
        val expiring = repository.facts(founder, null).filter {
            LocalDate.parse(it.fact.validUntil) < today.plusDays(EXPIRY_NOTICE_DAYS) || public.isOutdated(it, today)
        }
        return FounderStudioDto(
            subjects = subjects.toDtos(locale),
            visitedWithoutTake = queue(visited.filter { it !in covered }, locale),
            visitedWithoutRating = queue(repository.unrated(visited), locale),
            expiringFacts = expiring.toFactDtos(locale),
            metrics = repository.metrics(founder).sorted(),
        )
    }

    @Transactional(readOnly = true)
    fun place(place: UUID, locale: String): FounderStudioPlaceDto {
        val founder = access.requireFounder()
        val entity = requirePlace(place)
        val proof = evidence.of(founder, place, entity.entityType)
        return FounderStudioPlaceDto(
            geoEntityId = place.toString(),
            name = public.describe(listOf(FounderStop(1, place, null)), locale).firstOrNull()?.name.orEmpty(),
            entityType = entity.entityType,
            visitProven = proof.present,
            transitOnly = proof.transitOnly,
            ratingKey = repository.externalKey(place),
            subject = repository.placeSubject(founder, place)?.let { listOf(it).toDtos(locale).single() },
            marks = repository.marks(founder, listOf(place)).map {
                FounderMarkDto(it.kind.name, it.month?.toString()?.take(7), it.detail, needsAttestation = it.kind.needsAttestation && it.attestedOn == null)
            },
            facts = repository.facts(founder, place).toFactDtos(locale),
        )
    }

    /** Opening the same place, slug or profile again returns the existing subject. */
    fun create(request: CreateFounderSubjectRequestDto): FounderSubjectDto {
        val founder = access.requireDraftAccess()
        val kind = parse<FounderSubjectKind>(request.kind)
        val place = request.geoEntityId?.let(UUID::fromString)?.also { requirePlace(it) }
        val completedOn = request.completedOn?.let(LocalDate::parse)
        require((kind == FounderSubjectKind.PLACE_TAKE) == (place != null)) { "Choose a place for a personal note." }
        require((kind == FounderSubjectKind.JOURNEY) == (completedOn != null)) { "Enter the day the journey ended." }
        val slugged = kind == FounderSubjectKind.JOURNEY || kind == FounderSubjectKind.COLLECTION || kind == FounderSubjectKind.STORY
        require(slugged == (request.slug != null)) { "Enter a page address." }
        require(request.slug == null || (request.slug!!.length <= 80 && SLUG.matches(request.slug!!))) {
            "Use lowercase letters, digits and single hyphens in the page address."
        }
        val topic = request.topic?.let { parse<FounderTopic>(it).name }
        require(topic == null || kind == FounderSubjectKind.STORY) { "Only a story has a subject." }
        val created = repository.insertSubject(founder, FounderSubject(UUID.randomUUID(), kind, place, request.slug, completedOn, topic))
        val subject = when {
            place != null -> repository.placeSubject(founder, place)
            request.slug != null -> repository.slugSubject(founder, kind, request.slug!!)
            else -> repository.subjects(founder, listOf(kind)).firstOrNull()
        }!!
        if (created) repository.audit(founder, "CREATED", subject.id, access.editorId())
        return dto(subject)
    }

    /** Writes the working draft. The live text stays as it is until the next publication. */
    fun saveDraft(subjectId: UUID, request: SaveFounderDraftRequestDto): FounderSubjectDto {
        val founder = access.requireDraftAccess()
        val subject = lock(founder, subjectId)
        writeDraft(subject, request)
        repository.audit(founder, "DRAFT_SAVED", subject.id, access.editorId())
        return dto(subject)
    }

    /** The caller holds the page lock. A draft may still lack required fields. */
    internal fun writeDraft(subject: FounderSubject, request: SaveFounderDraftRequestDto) {
        require(request.locale in LOCALES) { "Founder texts are available in English and Polish." }
        val note = subject.kind == FounderSubjectKind.PLACE_TAKE
        val texts = request.texts.map { text ->
            val field = parse<FounderTextField>(text.field)
            require(field in subject.kind.fields) { "This page does not use the field ${field.name}." }
            // Without an explicit decision a place note counts as first-hand, so it needs a visit.
            FounderTextDto(field.name, clean(text.body), firsthand = note && (field.firsthand || text.firsthand != false))
        }.filter { it.body.isNotEmpty() }
        require(texts.isNotEmpty()) { "Write something before saving." }
        require(texts.map { it.field }.toSet().size == texts.size) { "Each field can appear once." }
        texts.forEach { require(it.body.length <= if (it.field == FounderTextField.TITLE.name) MAX_TITLE else MAX_BODY) { "The text is too long." } }
        val revisions = repository.revisions(listOf(subject.id), shown)
        val source = request.translatedFrom?.let { id ->
            val original = revisions.firstOrNull { it.id == UUID.fromString(id) && it.locale != request.locale && it.state in live }
                ?: throw ConflictException("The original text changed. Reload it before you translate.")
            // A chain would keep showing a text whose first original is long gone.
            if (original.translatedFrom != null) throw ConflictException("That text is a translation itself. Translate the original, or save this text on its own.")
            original.id
        }
        val working = revisions.firstOrNull { it.locale == request.locale && it.isWorking() }
        if (working?.rowVersion != request.expectedRowVersion) {
            throw ConflictException("This draft changed on another device. Reload it before you continue.")
        }
        val id = working?.id ?: UUID.randomUUID()
        if (working == null) repository.insertDraft(id, subject.id, request.locale, repository.nextRevision(subject.id, request.locale), source)
        else repository.reopenDraft(id, working.rowVersion, source)
        repository.replaceTexts(id, texts)
    }

    /** Approves the text together with the exact list of places the founder looked at. */
    fun approve(revisionId: UUID, request: FounderTransitionRequestDto): FounderSubjectDto = transition(revisionId, "APPROVED") { _, subject, revision ->
        requireState(revision, RevisionState.DRAFT)
        val missing = revision.missing(subject.kind)
        require(missing.isEmpty()) { "Fill in the required fields first: ${missing.joinToString { it.name.lowercase() }}." }
        if (subject.kind.hasStops) {
            val edition = editionFor(revision, repository.revisions(listOf(subject.id), live), repository.workingEditions(listOf(subject.id))[subject.id])
                ?: throw ConflictException("Add at least one place first.")
            if (request.expectedStopsVersion != edition.toString()) throw ConflictException("The places changed. Check them again before you approve.", STOPS_CHANGED)
            requireAvailable(edition)
            repository.bindEdition(revision.id, edition)
        }
        repository.move(revision.id, request.expectedRowVersion, RevisionState.DRAFT, RevisionState.APPROVED)
    }

    /** Publishes now, or on a later UTC day, exactly what was approved. Evidence is checked here and again on every public read. */
    fun publish(revisionId: UUID, request: FounderTransitionRequestDto): FounderSubjectDto {
        val releaseOn = request.releaseOn?.let(LocalDate::parse)
        return transition(revisionId, if (releaseOn == null) "PUBLISHED" else "SCHEDULED") { founder, subject, revision ->
            requireState(revision, RevisionState.APPROVED)
            val today = public.today()
            require(releaseOn == null || releaseOn > today) { "Choose a day in the future, or publish now." }
            if (subject.completedOn != null && subject.completedOn >= (releaseOn ?: today)) {
                throw ConflictException("A journey can appear only after it has ended.")
            }
            val missing = revision.missing(subject.kind)
            if (missing.isNotEmpty()) throw ConflictException("Fill in the required fields first: ${missing.joinToString { it.name.lowercase() }}.")
            subject.geoEntityId?.let { place ->
                val entity = requirePlace(place)
                if (revision.texts.any { it.firsthand == true } && !evidence.of(founder, place, entity.entityType).present) {
                    throw ConflictException("Your history does not show a visit here, so first-hand fields cannot be published.")
                }
            }
            revision.translatedFrom?.let { requireSource(subject, revision, it, releaseOn ?: today) }
            if (subject.kind.hasStops) requireAvailable(revision.editionId ?: throw ConflictException("Approve this text together with its places first."))
            // A scheduled text waits beside the live one; publishing now replaces both.
            repository.retire(subject.id, revision.locale, if (releaseOn == null) live else setOf(RevisionState.SCHEDULED), RevisionState.SUPERSEDED)
            repository.move(revision.id, request.expectedRowVersion, RevisionState.APPROVED,
                if (releaseOn == null) RevisionState.PUBLISHED else RevisionState.SCHEDULED, releaseOn)
        }
    }

    /** On its first day a translation must stand beside the original it was made from, with the same places. */
    private fun requireSource(subject: FounderSubject, revision: FounderRevision, sourceId: UUID, day: LocalDate) {
        val others = repository.revisions(listOf(subject.id), live)
        val source = others.firstOrNull { it.id == sourceId }
        val replaced = source != null && others.any {
            it.id != sourceId && it.locale == source.locale && it.state == RevisionState.SCHEDULED && it.releaseOn!! <= day && it.revision > source.revision
        }
        if (source == null || replaced || source.translatedFrom != null || source.editionId != revision.editionId) {
            throw ConflictException("The original text changed. Check this translation again.")
        }
        if (!source.isLive(day)) throw ConflictException("The original appears later than this translation. Publish it first, or choose the same day.")
    }

    /** What an approval would freeze: the original's places for a translation, the edited list otherwise. */
    private fun editionFor(revision: FounderRevision, liveTexts: List<FounderRevision>, working: UUID?): UUID? = when {
        revision.editionId != null -> revision.editionId
        revision.translatedFrom != null -> liveTexts.firstOrNull { it.id == revision.translatedFrom }?.editionId
        else -> working
    }

    private fun requireAvailable(edition: UUID) {
        val places = repository.stops(listOf(edition))[edition].orEmpty().mapTo(hashSetOf()) { it.geoEntityId }
        val active = repository.entities(places).filterValues { it.active }
        if (places.isEmpty() || !active.keys.containsAll(places)) throw ConflictException("One of these places is no longer available. Edit the list first.")
    }

    /** Removes every live text of the page at once. Drafts stay. */
    fun withdraw(subjectId: UUID): FounderSubjectDto {
        val founder = access.requireFounder()
        val subject = lock(founder, subjectId)
        repository.retire(subject.id, null, live, RevisionState.WITHDRAWN)
        repository.audit(founder, "WITHDRAWN", subject.id)
        return dto(subject)
    }

    fun discardDraft(revisionId: UUID, expectedRowVersion: Long): FounderSubjectDto = transition(revisionId, "DRAFT_DISCARDED") { _, _, revision ->
        repository.deleteDraft(revision.id, expectedRowVersion)
    }

    /** Replaces the edited list. An approval of the previous list ends; a scheduled or published page keeps its own. */
    fun saveStops(subjectId: UUID, request: SaveFounderStopsRequestDto): FounderSubjectDto {
        val founder = access.requireDraftAccess()
        val subject = lock(founder, subjectId)
        val journey = subject.kind == FounderSubjectKind.JOURNEY
        require(subject.kind.hasStops) { "This page has no places." }
        require(request.stops.size in 1..MAX_STOPS) { "Add between 1 and $MAX_STOPS places." }
        val stops = request.stops.mapIndexed { index, stop -> FounderStop(index + 1, UUID.fromString(stop.geoEntityId), stop.day) }
        require(stops.all { if (journey) it.day in 1..366 else it.day == null }) { "Give each journey stop a day from 1 to 366." }
        require(!journey || stops.zipWithNext().all { (a, b) -> a.day!! <= b.day!! }) { "Put the stops in day order." }
        require(journey || stops.map { it.geoEntityId }.toSet().size == stops.size) { "A collection lists each place once." }
        val active = repository.entities(stops.map { it.geoEntityId }.toSet()).filterValues { it.active }
        if (stops.any { it.geoEntityId !in active }) throw NotFoundException("One of these places is not available.")
        val current = repository.workingEditions(listOf(subject.id))[subject.id]
        if (current?.toString() != request.expectedVersion) throw ConflictException("The places changed on another device. Reload them before you continue.", STOPS_CHANGED)
        if (current == null || repository.stops(listOf(current))[current] != stops) {
            repository.replaceWorkingStops(subject.id, stops, repeatable = journey)
            repository.audit(founder, "STOPS_SAVED", subject.id, access.editorId())
        }
        return dto(subject)
    }

    /** The one journey the profile leads with. It appears only while that journey is public. */
    fun feature(subjectId: UUID, featured: Boolean): FounderStudioDto {
        val founder = access.requireFounder()
        val subject = lock(founder, subjectId)
        require(subject.kind == FounderSubjectKind.JOURNEY) { "Only a journey can lead the profile." }
        repository.feature(founder, subject.id.takeIf { featured })
        repository.audit(founder, if (featured) "FEATURED" else "UNFEATURED", subject.id)
        return overview("en")
    }

    fun setMark(place: UUID, request: SetFounderMarkRequestDto, locale: String): FounderStudioPlaceDto {
        val founder = access.requireFounder()
        val entity = requirePlace(place)
        val kind = parse<FounderMarkKind>(request.kind)
        repository.revokeMark(founder, place, kind)
        if (request.active) {
            val month = request.month?.let { YearMonth.parse(it).atDay(1) }
            val detail = request.detail?.let(::clean)?.takeIf { it.isNotEmpty() }
            require(month == null || month <= public.today()) { "Choose a past month." }
            require(kind != FounderMarkKind.ON_MY_RADAR || month == null) { "A future plan never shows a date." }
            require(month != null || !kind.needsMonth) { "Enter the month of this activity." }
            require(kind != FounderMarkKind.AIRPORT_TESTED || entity.entityType == "AIRPORT") { "This label is for airports." }
            require(!kind.needsAttestation || request.attested) { "Confirm that you did this here yourself." }
            require(detail == null || (kind.needsAttestation && detail.length <= MAX_DETAIL)) { "Name only what you tested, in up to $MAX_DETAIL characters." }
            val proof = evidence.of(founder, place, entity.entityType)
            if (kind.needsVisit && !proof.present) throw ConflictException("Your history does not show a visit here.")
            if (month != null && !proof.covers(month)) throw ConflictException("Your history does not show a visit in that month.")
            kind.opposite?.let { repository.revokeMark(founder, place, it) }
            repository.insertMark(founder, FounderMark(place, kind, month, public.today().takeIf { kind.needsAttestation }, detail))
        }
        repository.audit(founder, if (request.active) "MARK_${kind.name}".take(24) else "MARK_REMOVED", place)
        return place(place, locale)
    }

    fun checkFact(place: UUID, request: CheckFounderFactRequestDto, locale: String): FounderStudioPlaceDto {
        val founder = access.requireFounder()
        requirePlace(place)
        val fact = request.fact.copy(scope = clean(request.fact.scope), value = clean(request.fact.value), source = clean(request.fact.source))
        require(fact.fact in FACTS) { "Unknown fact." }
        require(fact.value.length in 1..200 && fact.source.length in 1..500 && fact.scope.length <= 120) { "Enter a short value and its source." }
        val checkedOn = LocalDate.parse(fact.checkedOn)
        val validUntil = LocalDate.parse(fact.validUntil)
        require(checkedOn <= public.today()) { "The check cannot be in the future." }
        require(validUntil in checkedOn..checkedOn.plusYears(1)) { "A check is valid for up to one year." }
        repository.insertFact(UUID.randomUUID(), founder, place, fact, factSource.version(place, fact.fact, public.today()))
        repository.audit(founder, "FACT_CHECKED", place)
        return place(place, locale)
    }

    fun revokeFact(id: UUID, reason: String) {
        val founder = access.requireFounder()
        require(reason in REVOCATIONS) { "Unknown reason." }
        if (!repository.revokeFact(founder, id, reason)) throw NotFoundException("This check is no longer active.")
        repository.audit(founder, "FACT_REVOKED", id)
    }

    fun setMetric(request: SetFounderMetricRequestDto) {
        val founder = access.requireFounder()
        require(request.metric in METRICS) { "Unknown figure." }
        repository.setMetric(founder, request.metric, request.released)
        repository.audit(founder, if (request.released) "METRIC_RELEASED" else "METRIC_HIDDEN", null)
    }

    /** Adds the starter biography as drafts. A language that already has any text is left alone, so a retry changes nothing. */
    fun importStarter(): FounderSubjectDto {
        val founder = access.requireFounder()
        repository.insertSubject(founder, FounderSubject(UUID.randomUUID(), FounderSubjectKind.PROFILE, null, null, null))
        val subject = lock(founder, repository.subjects(founder, listOf(FounderSubjectKind.PROFILE)).single().id)
        LOCALES.filter { repository.nextRevision(subject.id, it) == 1 }.forEach { locale ->
            writeDraft(subject, SaveFounderDraftRequestDto(locale, starterTexts(locale)))
            repository.audit(founder, "STARTER_IMPORTED", subject.id)
        }
        return dto(subject)
    }

    /** One lock per page: two devices can never approve, schedule or publish on top of each other. */
    private fun transition(id: UUID, action: String, block: (UUID, FounderSubject, FounderRevision) -> Unit): FounderSubjectDto {
        val founder = access.requireFounder()
        val subject = lock(founder, repository.revision(founder, id)?.subjectId ?: throw NotFoundException("This text was not found."))
        // Read again under the lock.
        val revision = repository.revision(founder, id) ?: throw NotFoundException("This text was not found.")
        block(founder, subject, revision)
        repository.audit(founder, action, subject.id)
        return dto(subject)
    }

    internal fun lock(founder: UUID, subjectId: UUID): FounderSubject {
        val subject = requireSubject(founder, subjectId)
        repository.lockSubject(subject.id)
        repository.settle(subject.id, public.today())
        return subject
    }

    private fun requireState(revision: FounderRevision, state: RevisionState) {
        if (revision.state != state) throw ConflictException("This text is ${revision.state.name.lowercase()} now. Reload it before you continue.")
    }

    private fun requireSubject(founder: UUID, id: UUID) = repository.subject(founder, id) ?: throw NotFoundException("This page was not found.")
    private fun requirePlace(id: UUID) =
        repository.entities(listOf(id))[id]?.takeIf { it.active } ?: throw NotFoundException("This place is not available.")

    internal fun dto(subject: FounderSubject) = listOf(subject).toDtos("en").single()

    private fun queue(ids: List<UUID>, locale: String): List<FounderQueuePlaceDto> =
        public.describe(ids.sorted().take(QUEUE_SIZE).map { FounderStop(1, it, null) }, locale)
            .filter { it.entityType == "ATTRACTION" }.map { FounderQueuePlaceDto(it.geoEntityId, it.name) }.sortedBy { it.name }

    private fun List<FounderFact>.toFactDtos(locale: String): List<FounderStudioFactDto> {
        val names = public.describe(map { FounderStop(1, it.geoEntityId, null) }, locale).associate { it.geoEntityId to it.name }
        val today = public.today()
        return map {
            FounderStudioFactDto(it.id.toString(), it.geoEntityId.toString(), names[it.geoEntityId.toString()].orEmpty(),
                it.fact.copy(verified = it.sourceVersion != null && public.isCurrent(it, today) && factSource.confirms(it.geoEntityId, it.fact, today)),
                outdated = public.isOutdated(it, today))
        }
    }

    private fun List<FounderSubject>.toDtos(locale: String): List<FounderSubjectDto> {
        val ids = map { it.id }
        val revisions = repository.revisions(ids, shown).groupBy { it.subjectId }
        val working = repository.workingEditions(ids)
        val lists = repository.stops((working.values + revisions.values.flatten().mapNotNull { it.editionId }).toSet())
        val places = lists.values.flatten().map { it.geoEntityId } + mapNotNull { it.geoEntityId }
        val named = public.describe(places.distinct().map { FounderStop(1, it, null) }, locale).associateBy { it.geoEntityId }
        fun stops(edition: UUID?) = lists[edition].orEmpty().mapNotNull { named[it.geoEntityId.toString()]?.copy(position = it.position, day = it.day) }
        return map { subject ->
            val own = revisions[subject.id].orEmpty()
            val current = own.filter { it.state in live }
            FounderSubjectDto(
                id = subject.id.toString(), kind = subject.kind.name, geoEntityId = subject.geoEntityId?.toString(),
                placeName = subject.geoEntityId?.let { named[it.toString()]?.name }, slug = subject.slug, completedOn = subject.completedOn?.toString(),
                revisions = own.map { revision ->
                    val edition = if (subject.kind.hasStops) editionFor(revision, current, working[subject.id]) else null
                    FounderRevisionDto(revision.id.toString(), revision.locale, revision.revision, revision.state.name, revision.rowVersion,
                        revision.texts.map { if (subject.kind == FounderSubjectKind.PLACE_TAKE) it else it.copy(firsthand = null) }, revision.releaseOn?.toString(),
                        stale = revision.translatedFrom != null && current.none { it.id == revision.translatedFrom && it.translatedFrom == null },
                        stops = stops(edition), stopsVersion = edition?.toString(), missing = revision.missing(subject.kind).map { it.name })
                },
                draftStops = stops(working[subject.id]), stopsVersion = working[subject.id]?.toString(), topic = subject.topic, featured = subject.featured,
            )
        }
    }

    private fun FounderRevision.isWorking() = state == RevisionState.DRAFT || state == RevisionState.APPROVED

    private inline fun <reified E : Enum<E>> parse(name: String): E =
        enumValues<E>().firstOrNull { it.name == name } ?: throw IllegalArgumentException("Unknown value: ${name.take(40)}")

    /** Plain text only. Control characters go; every renderer escapes the rest. */
    private fun clean(text: String) = text.replace("\r\n", "\n").filter { it == '\n' || !it.isISOControl() }.trim()

    companion object {
        /** `conflict` value when an approval or an edit names an older list of places. */
        const val STOPS_CHANGED = "FOUNDER_STOPS_CHANGED"
        internal val LOCALES = listOf("en", "pl")
        private val SLUG = Regex("[a-z0-9]+(-[a-z0-9]+)*")
        private val FACTS = setOf("PARKING_PRICE", "TICKET_PRICE", "OPENING_HOURS", "ACCESS_ROUTE", "TRAIL_CONDITION", "LOUNGE_ACCESS", "TRANSFER_TIME")
        private val REVOCATIONS = setOf("VALUE_CHANGED", "SOURCE_REMOVED", "CONFLICT", "WITHDRAWN")
        private val METRICS = setOf("COUNTRIES", "CONTINENTS", "AIRPORTS", "COUNTRY_MAP")
        private const val MAX_DETAIL = 60
        private const val MAX_TITLE = 160
        private const val MAX_BODY = 6000
        private const val MAX_STOPS = 200
        private const val QUEUE_SIZE = 50
        private const val EXPIRY_NOTICE_DAYS = 14L

        /** Blank-line paragraphs: the headline, the introduction, the story and the closing line. */
        internal fun starterTexts(locale: String): List<FounderTextDto> {
            val paragraphs = ClassPathResource("founder/starter-biography-$locale.txt").getContentAsString(Charsets.UTF_8).trim().split("\n\n")
            return listOf(
                FounderTextDto(FounderTextField.HEADLINE.name, paragraphs.first()),
                FounderTextDto(FounderTextField.INTRO.name, paragraphs[1]),
                FounderTextDto(FounderTextField.STORY.name, paragraphs.drop(2).dropLast(1).joinToString("\n\n")),
                FounderTextDto(FounderTextField.CLOSING.name, paragraphs.last()),
            )
        }
    }
}
