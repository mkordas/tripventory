package io.tripventory.founder.application

import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.explore.application.ExploreIdentity
import io.tripventory.founder.infrastructure.jdbc.FounderRevision
import io.tripventory.founder.infrastructure.jdbc.FounderSubject
import io.tripventory.founder.infrastructure.jdbc.JdbcFounderRepository
import io.tripventory.founder.infrastructure.jdbc.RevisionState
import io.tripventory.shared.api.AcceptFounderPackTextRequestDto
import io.tripventory.shared.api.CreateFounderSubjectRequestDto
import io.tripventory.shared.api.FounderPackDto
import io.tripventory.shared.api.FounderPackItemDto
import io.tripventory.shared.api.FounderPackTextDto
import io.tripventory.shared.api.FounderSubjectDto
import io.tripventory.shared.api.FounderSubjectKind
import io.tripventory.shared.api.FounderTextDto
import io.tripventory.shared.api.FounderTextField
import io.tripventory.shared.api.SaveFounderDraftRequestDto
import org.springframework.core.io.ClassPathResource
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.util.UUID

internal data class DraftPack(val id: String, val items: List<Item>) {
    data class Item(
        val id: String, val kind: FounderSubjectKind, val slug: String? = null, val topic: String? = null, val place: Place? = null,
        val texts: Map<String, List<FounderTextDto>> = emptyMap(),
    )

    data class Place(val name: String, val entityType: String, val identifier: String? = null)
}

/**
 * Proposed texts that ship with the application. The founder compares each one with the current text and takes it, one language at a
 * time, as a private draft. It never publishes, and it never adds places, visits, labels, figures or checked facts.
 */
@Service
@Transactional
class FounderPackService(
    private val access: FounderAccess,
    private val repository: JdbcFounderRepository,
    private val studio: FounderStudioService,
    private val json: ObjectMapper,
) {
    private val pack: DraftPack by lazy {
        ClassPathResource("founder/draft-pack.json").inputStream.use { json.readValue(it, DraftPack::class.java) }.let { pack ->
            pack.copy(items = pack.items.map { item ->
                // The biography stays in its own plain-text files.
                if (item.id == PROFILE) item.copy(texts = FounderStudioService.LOCALES.associateWith(FounderStudioService::starterTexts)) else item
            })
        }
    }

    @Transactional(readOnly = true)
    fun pack(): FounderPackDto {
        val founder = access.requireFounder()
        val accepted = repository.acceptedPackItems(founder, pack.id)
        return FounderPackDto(pack.id, pack.items.map { item ->
            val place = item.place?.let(::resolve)
            val subject = subject(founder, item, place)
            val revisions = subject?.let { repository.revisions(listOf(it.id), OPEN) }.orEmpty()
            FounderPackItemDto(item.id, item.kind.name, label(item), place?.toString(), resolved = item.place == null || place != null,
                locales = item.texts.map { (locale, texts) ->
                    val current = current(revisions, locale)
                    val fields = texts.mapTo(hashSetOf()) { it.field }
                    FounderPackTextDto(locale, texts, current?.texts.orEmpty().filter { it.field in fields }, (item.id to locale) in accepted,
                        replaces(current, texts), current?.takeIf { it.isWorking() }?.rowVersion)
                })
        })
    }

    /** Writes one language of one item as a draft. Repeating an accepted one changes nothing, so a retry is safe. */
    fun accept(itemId: String, locale: String, request: AcceptFounderPackTextRequestDto): FounderSubjectDto {
        val founder = access.requireFounder()
        val item = pack.items.firstOrNull { it.id == itemId } ?: throw NotFoundException("This draft was not found.")
        val texts = item.texts[locale] ?: throw NotFoundException("This draft was not found.")
        val place = item.place?.let { proposed ->
            resolve(proposed) ?: chosen(proposed, request.geoEntityId) ?: throw ConflictException("Choose the place for this note first.")
        }
        val opened = studio.create(CreateFounderSubjectRequestDto(item.kind.name, place?.toString(), item.slug, topic = item.topic))
        val subject = studio.lock(founder, UUID.fromString(opened.id))
        val current = current(repository.revisions(listOf(subject.id), OPEN), locale)
        val first = repository.acceptPackItem(founder, pack.id, item.id, locale)
        if (!first && current != null) return studio.dto(subject)
        if (replaces(current, texts) && !request.replace) throw ConflictException("You already have your own text here. Compare both before you replace it.")
        val added = texts.mapTo(hashSetOf()) { it.field }
        // Fields the proposal does not mention stay as the founder wrote them.
        val merged = current?.texts.orEmpty().filter { it.field !in added } + texts
        studio.writeDraft(subject, SaveFounderDraftRequestDto(locale, merged, request.expectedRowVersion))
        repository.audit(founder, "PACK_ACCEPTED", subject.id)
        return studio.dto(subject)
    }

    private fun label(item: DraftPack.Item): String =
        item.place?.name ?: item.texts["en"]?.firstOrNull { it.field == FounderTextField.TITLE.name }?.body ?: item.id

    private fun subject(founder: UUID, item: DraftPack.Item, place: UUID?): FounderSubject? = when (item.kind) {
        FounderSubjectKind.PROFILE -> repository.subjects(founder, listOf(FounderSubjectKind.PROFILE)).firstOrNull()
        FounderSubjectKind.PLACE_TAKE -> place?.let { repository.placeSubject(founder, it) }
        else -> repository.slugSubject(founder, item.kind, item.slug!!)
    }

    /** The draft in progress, otherwise the text that is live or scheduled. */
    private fun current(revisions: List<FounderRevision>, locale: String): FounderRevision? {
        val own = revisions.filter { it.locale == locale }
        return own.firstOrNull { it.isWorking() } ?: own.firstOrNull { it.state == RevisionState.SCHEDULED } ?: own.firstOrNull()
    }

    private fun replaces(current: FounderRevision?, texts: List<FounderTextDto>): Boolean =
        current != null && current.isWorking() && (current.state == RevisionState.APPROVED ||
            current.texts.any { own -> texts.any { it.field == own.field && it.body != own.body } })

    /** A stable identifier wins. A bare name counts only when the catalogue has exactly one active place of that kind. */
    private fun resolve(place: DraftPack.Place): UUID? {
        val key = place.identifier ?: return repository.placeByName(place.name, place.entityType)
        val value = key.substringAfter(':')
        return if (key.startsWith("SIGHT:")) active(ExploreIdentity.sightId(value), place.entityType)
        else repository.placeByIdentifier(key.substringBefore(':'), value, place.entityType)
    }

    private fun active(id: UUID, entityType: String): UUID? = id.takeIf { repository.entities(listOf(it))[it]?.let { e -> e.active && e.entityType == entityType } == true }

    private fun chosen(place: DraftPack.Place, id: String?): UUID? =
        id?.let { active(UUID.fromString(it), place.entityType) ?: throw NotFoundException("This place is not available.") }

    private fun FounderRevision.isWorking() = state == RevisionState.DRAFT || state == RevisionState.APPROVED

    private companion object {
        const val PROFILE = "profile"
        val OPEN = setOf(RevisionState.DRAFT, RevisionState.APPROVED, RevisionState.SCHEDULED, RevisionState.PUBLISHED)
    }
}
