package io.tripventory.founder

import io.tripventory.common.ConflictException
import io.tripventory.common.ForbiddenException
import io.tripventory.common.NotFoundException
import io.tripventory.founder.application.FounderPackService
import io.tripventory.publicweb.catalogue.PublicLocale
import io.tripventory.publicweb.web.FounderHtml
import io.tripventory.shared.api.AcceptFounderPackTextRequestDto
import io.tripventory.shared.api.CheckFounderFactRequestDto
import io.tripventory.shared.api.CreateFounderSubjectRequestDto
import io.tripventory.founder.application.matchesFounderPrice
import io.tripventory.shared.api.ExperienceMeasureUnit
import io.tripventory.shared.api.ExperienceMeasurementDto
import io.tripventory.shared.api.FounderFactDto
import io.tripventory.shared.api.FounderMarkKind
import io.tripventory.shared.api.FounderPackItemDto
import io.tripventory.shared.api.FounderPackTextDto
import io.tripventory.shared.api.FounderSubjectKind
import io.tripventory.shared.api.FounderTextDto
import io.tripventory.shared.api.FounderViewerPreferenceDto
import io.tripventory.shared.api.SaveFounderDraftRequestDto
import io.tripventory.shared.api.SetFounderMarkRequestDto
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** TV-1300: what each public claim rests on, and the drafts that ship with the application. All statements here are synthetic. */
class FounderEvidenceIntegrationTest : FounderIntegrationTestBase() {
    @Autowired private lateinit var packs: FounderPackService
    @Autowired private lateinit var html: FounderHtml

    private fun mark(place: UUID, kind: FounderMarkKind, month: String? = null, attested: Boolean = false, detail: String? = null) =
        studio.setMark(place, SetFounderMarkRequestDto(kind.name, true, month, attested, detail), "en")

    private fun shown(place: UUID) = public.place(place, "en").marks

    @Test
    fun `a month needs a recorded visit in that month`() {
        val place = places[0]
        visit(FOUNDER, place, "2024-05-11")
        assertFailsWith<ConflictException> { mark(place, FounderMarkKind.BEEN_THERE, "2024-06") }
        mark(place, FounderMarkKind.BEEN_THERE, "2024-05")
        assertEquals("2024-05", shown(place).single().month)
        jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", FOUNDER)
        visit(FOUNDER, place, "2023-01-02")
        assertNull(shown(place).single().month, "the visit still counts, its old month does not")
    }

    @Test
    fun `a visit alone never proves an activity`() {
        val place = places[0]
        visit(FOUNDER, place, "2024-05-11")
        assertFailsWith<IllegalArgumentException> { mark(place, FounderMarkKind.DRONE_TESTED, "2024-05") }
        assertFailsWith<IllegalArgumentException> { mark(place, FounderMarkKind.DRONE_TESTED, attested = true) }
        mark(place, FounderMarkKind.DRONE_TESTED, "2024-05", attested = true, detail = "From the lower car park")
        assertEquals("From the lower car park", shown(place).single().detail)
        // A row from before the statement was asked for stays private until he confirms it.
        jdbc.update("UPDATE founder_mark SET attested_on = NULL")
        assertTrue(shown(place).isEmpty())
        assertTrue(studio.place(place, "en").marks.single().needsAttestation)
        mark(place, FounderMarkKind.DRONE_TESTED, "2024-05", attested = true)
        jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", FOUNDER)
        assertTrue(shown(place).isEmpty(), "without the visit the activity goes too")
    }

    @Test
    fun `opposite labels replace each other and a pick without a visit is a selection`() {
        val place = places[0]
        mark(place, FounderMarkKind.FOUNDERS_PICK)
        assertTrue(shown(place).single().editorial)
        assertTrue("My pick · editorial selection" in panel(place))
        visit(FOUNDER, place)
        mark(place, FounderMarkKind.WOULD_RETURN)
        mark(place, FounderMarkKind.ONCE_IS_ENOUGH)
        assertEquals(listOf("FOUNDERS_PICK" to false, "ONCE_IS_ENOUGH" to false), shown(place).map { it.kind to it.editorial })
    }

    @Test
    fun `only the current exact price in the right currency can corroborate an observation`() {
        val price = ExperienceMeasurementDto(ExperienceMeasureUnit.CURRENCY_MINOR, 850L, 850L, "EUR", 2)
        val note = FounderFactDto("PARKING_PRICE", "", "8,50 EUR", "Gate", "2026-08-10", "2026-09-10")
        assertTrue(matchesFounderPrice(note, price))
        assertTrue(matchesFounderPrice(note.copy(value = "8.5 EUR"), price))
        assertFalse(matchesFounderPrice(note.copy(scope = "Terminal B"), price))
        assertFalse(matchesFounderPrice(note.copy(value = "8.50 USD"), price))
        assertFalse(matchesFounderPrice(note.copy(value = "9 EUR"), price))
        assertFalse(matchesFounderPrice(note.copy(value = "8.500 EUR"), price))
        assertFalse(matchesFounderPrice(note, price.copy(maximum = 900L)))
    }

    @Test
    fun `a check follows the catalogue value and its own zone`() {
        val place = places[0]
        fun check(scope: String, value: String) = studio.checkFact(place, CheckFounderFactRequestDto(
            FounderFactDto("PARKING_PRICE", scope, value, "Sign at the gate", "2026-08-10", "2027-08-09")), "en")
        fun values() = public.place(place, "en").facts.associate { it.scope to it.value }
        catalogueValue = "price-a"
        val at = fixed()
        fun checkAt(scope: String, value: String) = at.studio.checkFact(place, CheckFounderFactRequestDto(
            FounderFactDto("PARKING_PRICE", scope, value, "Sign at the gate", "2026-08-10", "2027-08-09")), "en")
        checkAt("Zone A", "€8"); checkAt("Zone B", "€5"); checkAt(" zone  a ", "€9")
        fun read() = at.public.place(place, "en").facts.associate { it.scope.trim().lowercase() to it.value }
        assertEquals(mapOf("zone a" to "€9", "zone b" to "€5"), read().mapKeys { it.key.replace(Regex("\\s+"), " ") }, "one value per zone, and zones stay apart")
        assertTrue(at.public.place(place, "en").facts.none { it.verified }, "a version alone cannot verify either zone")
        assertTrue(at.studio.place(place, "en").facts.none { it.fact.verified })
        catalogueValue = "price-b"
        assertTrue(read().isEmpty(), "a new price ends the old check")
        assertTrue(at.studio.place(place, "en").facts.all { it.outdated })
        catalogueValue = null
        assertTrue(read().isEmpty(), "a removed source ends it too")

        // Where the catalogue has no such value the entry is an observation and is never called checked.
        checkAt("Zone A", "€8")
        assertFalse(at.public.place(place, "en").facts.single().verified)
        assertTrue(values().isNotEmpty())
        val page = panel(place)
        assertTrue("What Michał observed" in page && "Observed in August 2026" in page && "Checked by" !in page, page)
        check("Zone A", "€8")
    }

    private fun panel(place: UUID) = html.panel(public.place(place, "en"), PublicLocale.EN)

    @Test
    fun `turning off the cache keeps every other header and the status`() {
        val original = ResponseEntity.status(HttpStatus.ACCEPTED).header("Vary", "Accept-Language").header("Content-Security-Policy", "default-src 'self'")
            .header("Content-Language", "pl").header("Link", "<https://example.com/a>; rel=\"canonical\"").header("Cache-Control", "public, max-age=600").body("x")
        val fresh = FounderHtml.fresh(original, hasFounderContent = true)
        assertEquals(HttpStatus.ACCEPTED, fresh.statusCode)
        assertEquals("no-cache", fresh.headers.cacheControl)
        listOf("Vary", "Content-Security-Policy", "Content-Language", "Link").forEach { assertEquals(original.headers[it], fresh.headers[it], it) }
        assertEquals(original, FounderHtml.fresh(original, hasFounderContent = false))
    }

    @Test
    fun `one answer carries every label and only proven visits`() {
        visit(FOUNDER, places[1])
        mark(places[0], FounderMarkKind.FOUNDERS_PICK)
        mark(places[1], FounderMarkKind.BEEN_THERE)
        assertEquals(listOf(places[0].toString()) to listOf(places[1].toString()), public.markedPlaces().let { it.picks to it.visited })
        jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", FOUNDER)
        assertTrue(public.markedPlaces().visited.isEmpty())
        assertFalse(FOUNDER.toString() in get("/api/v1/public/web/founder/marks").body())
    }

    @Test
    fun `hiding the founder is kept with the account`() {
        assertEquals(FounderViewerPreferenceDto(), traveller.preference(viewer))
        traveller.savePreference(viewer, FounderViewerPreferenceDto(hidden = true))
        traveller.savePreference(viewer, FounderViewerPreferenceDto(hidden = true, hintDismissed = true))
        assertEquals(FounderViewerPreferenceDto(hidden = true, hintDismissed = true), traveller.preference(viewer))
        assertEquals(FounderViewerPreferenceDto(), traveller.preference(FOUNDER))
    }

    private fun item(id: String): FounderPackItemDto = packs.pack().items.single { it.id == id }
    private fun text(id: String, locale: String): FounderPackTextDto = item(id).locales.single { it.locale == locale }

    @Test
    fun `a draft pack only proposes and each text is taken on its own`() {
        val before = packs.pack()
        assertEquals(0, count("founder_subject", "owner_user_id"), "looking writes nothing")
        assertTrue(before.items.all { item -> item.locales.map { it.locale } == listOf("pl", "en") || item.locales.map { it.locale } == listOf("en", "pl") })
        assertEquals("How much of the world fits between Friday and Monday?", text("profile", "en").texts.first().body)

        val story = packs.accept("three-hours-in-milan", "pl", AcceptFounderPackTextRequestDto())
        assertEquals(listOf("pl" to "DRAFT"), story.revisions.map { it.locale to it.state }, "the other language is a separate decision")
        assertNull(public.profile("pl"))
        assertTrue(text("three-hours-in-milan", "pl").accepted && !text("three-hours-in-milan", "en").accepted)
        // A repeated answer changes nothing, even after he edited the draft.
        val draft = working(story, "pl")
        studio.saveDraft(id(story), SaveFounderDraftRequestDto("pl", listOf(FounderTextDto("TITLE", "Mój tytuł"), FounderTextDto("STORY", "Mój tekst")), draft.rowVersion))
        val again = packs.accept("three-hours-in-milan", "pl", AcceptFounderPackTextRequestDto())
        assertEquals(setOf("Mój tytuł", "Mój tekst"), working(again, "pl").texts.map { it.body }.toSet())

        val stories = packs.accept("airports-worth-booking", "en", AcceptFounderPackTextRequestDto())
        assertTrue(stories.draftStops.isEmpty(), "a collection never gets places on its own")
        listOf("founder_mark", "founder_fact_check", "founder_public_metric").forEach { assertEquals(0, count(it, "owner_user_id"), it) }
        assertEquals(0, count("visit_episode", FOUNDER))
    }

    @Test
    fun `his own text is replaced only after he compared both`() {
        val profile = create(FounderSubjectKind.PROFILE)
        studio.saveDraft(id(profile), draft("en", "HEADLINE" to "My own line", "INTRO" to "Mine", "CLOSING" to "Bye"))
        val proposed = text("profile", "en")
        assertTrue(proposed.replaces)
        assertEquals("My own line", proposed.current.single { it.field == "HEADLINE" }.body)
        assertFailsWith<ConflictException> { packs.accept("profile", "en", AcceptFounderPackTextRequestDto(proposed.expectedRowVersion)) }
        assertEquals("My own line", working(studio.overview("en").subjects.single()).texts.first { it.field == "HEADLINE" }.body)
        assertFailsWith<ConflictException> { packs.accept("profile", "en", AcceptFounderPackTextRequestDto(99, replace = true)) }

        // Live text stays live: the proposal becomes a new draft beside it, and fields it does not mention are kept.
        publish(studio.overview("en").subjects.single())
        val landing = packs.accept("landing", "en", AcceptFounderPackTextRequestDto())
        assertEquals("My own line", public.profile("en")!!.texts.first { it.field == "HEADLINE" }.body)
        val next = working(landing).texts.associate { it.field to it.body }
        assertEquals("My own line" to "Want my itinerary?", next["HEADLINE"] to next["LANDING_LEAD"])
        publish(landing)
        assertFalse(public.profile("en")!!.texts.any { it.field.startsWith("LANDING") }, "the landing lines are for the landing page")
        assertTrue("Want my itinerary?" in get("/").body())
    }

    @Test
    fun `a place without one clear match stays private and unlinked`() {
        jdbc.update("UPDATE geo_entity SET lifecycle_status = 'ACTIVE' WHERE id = ?", places[0])
        val lemon = item("limone-sul-garda")
        if (!lemon.resolved) {
            assertFailsWith<ConflictException> { packs.accept("limone-sul-garda", "en", AcceptFounderPackTextRequestDto()) }
            assertFailsWith<NotFoundException> { packs.accept("limone-sul-garda", "en", AcceptFounderPackTextRequestDto(geoEntityId = places[0].toString())) }
            assertEquals(0, count("founder_subject", "owner_user_id"))
        }
        listOf("madonna-della-corona", "cima-capi").map(::item).filter { it.resolved }.forEach { item ->
            val saved = packs.accept(item.id, "en", AcceptFounderPackTextRequestDto())
            assertEquals(item.geoEntityId, saved.geoEntityId)
            // First person without a visit: it can be approved, never published.
            assertFailsWith<ConflictException> { publish(saved) }
        }
        assertNotNull(places)
    }

    @Test
    fun `an invited editor prepares drafts and nothing else`() {
        val editor = editorServices(viewer)
        val subject = editor.studio.create(CreateFounderSubjectRequestDto("STORY", slug = "synthetic-editor"))
        val saved = editor.studio.saveDraft(id(subject), draft("en", "TITLE" to "Prepared", "STORY" to "By an editor"))
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM founder_audit WHERE actor_user_id = ? AND action = 'DRAFT_SAVED'", Int::class.java, viewer))
        assertFalse(editor.studio.overview("en").canPublish)
        assertFailsWith<ForbiddenException> { editor.studio.approve(revision(saved), io.tripventory.shared.api.FounderTransitionRequestDto(working(saved).rowVersion)) }
        assertFailsWith<ForbiddenException> { editor.studio.withdraw(id(subject)) }
        assertFailsWith<ForbiddenException> { editor.studio.setMark(places[0], SetFounderMarkRequestDto("FOUNDERS_PICK", true), "en") }
        assertFailsWith<ForbiddenException> { editor.studio.importStarter() }
        // Removing the account from the configuration ends the access on the next call.
        assertFailsWith<ForbiddenException> { editorServices(null).studio.overview("en") }
    }

    private fun count(table: String, column: String) = jdbc.queryForObject("SELECT count(*) FROM $table WHERE $column = ?", Int::class.java, FOUNDER)!!
}
