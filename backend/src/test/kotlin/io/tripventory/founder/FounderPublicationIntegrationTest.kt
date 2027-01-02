package io.tripventory.founder

import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.shared.api.CopyFounderJourneyRequestDto
import io.tripventory.shared.api.CreateFounderSubjectRequestDto
import io.tripventory.shared.api.FOUNDER_GUIDE_CHANGED
import io.tripventory.shared.api.FounderStopInputDto
import io.tripventory.shared.api.FounderSubjectDto
import io.tripventory.shared.api.FounderSubjectKind
import io.tripventory.shared.api.FounderTextDto
import io.tripventory.shared.api.FounderTransitionRequestDto
import io.tripventory.shared.api.SaveFounderCollectionRequestDto
import io.tripventory.shared.api.SaveFounderDraftRequestDto
import io.tripventory.shared.api.SaveFounderStopsRequestDto
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** TV-1300: visitors see, and copy, exactly the places that were approved. Synthetic data only. */
class FounderPublicationIntegrationTest : FounderIntegrationTestBase() {
    private fun shown(slug: String, locale: String = "en") =
        public.guide(FounderSubjectKind.JOURNEY, slug, locale).let { guide -> guide.title to guide.stops.map { places.indexOf(UUID.fromString(it.geoEntityId)) to it.day } }

    private fun Services.approve(subject: FounderSubjectDto, locale: String = "en") = working(subject, locale).let {
        studio.approve(UUID.fromString(it.id), FounderTransitionRequestDto(it.rowVersion, expectedStopsVersion = it.stopsVersion))
    }
    private fun Services.publish(subject: FounderSubjectDto, on: String? = null, locale: String = "en") = working(subject, locale).let {
        studio.publish(UUID.fromString(it.id), FounderTransitionRequestDto(it.rowVersion, on))
    }

    @Test
    fun `a scheduled replacement brings its own places and a later edit never leaks`() {
        val at = fixed()
        fun shown() = at.public.guide(FounderSubjectKind.JOURNEY, "synthetic-abc", "en")
            .let { guide -> guide.title to guide.stops.map { places.indexOf(UUID.fromString(it.geoEntityId)) to it.day } }
        val subject = at.studio.create(CreateFounderSubjectRequestDto("JOURNEY", slug = "synthetic-abc", completedOn = "2026-05-10"))
        val first = at.studio.saveStops(id(subject), stops(0 to 1, 1 to 2))
        at.publish(at.approve(at.studio.saveDraft(id(subject), draft("en", "TITLE" to "A"))))

        at.studio.saveStops(id(subject), stops(2 to 1, 1 to 3, 2 to 4, version = first.stopsVersion))
        val scheduled = at.publish(at.approve(at.studio.saveDraft(id(subject), draft("en", "TITLE" to "B"))), on = "2026-10-22")
        val third = at.studio.saveStops(id(subject), stops(3 to 1, version = scheduled.stopsVersion))
        at.studio.saveDraft(id(subject), draft("en", "TITLE" to "C"))

        val planA = "A" to listOf(0 to 1, 1 to 2)
        assertEquals(planA, shown())
        clock.now = Instant.parse("2026-10-21T23:59:59Z")
        assertEquals(planA, shown())
        clock.now = Instant.parse("2026-10-22T00:00:00Z")
        assertEquals("B" to listOf(2 to 1, 1 to 3, 2 to 4), shown(), "a repeated place keeps both stops")

        // Scheduling C must not bring A back while B is live.
        at.publish(at.approve(at.studio.overview("en").subjects.single()), on = "2026-10-25")
        assertEquals("B", shown().first)
        clock.now = Instant.parse("2026-10-25T00:00:00Z")
        assertEquals("C" to listOf(3 to 1), shown())
        assertEquals(third.stopsVersion, at.studio.overview("en").subjects.single().stopsVersion)
    }

    @Test
    fun `editing the places ends an approval and an old view cannot approve`() {
        val subject = studio.create(CreateFounderSubjectRequestDto("JOURNEY", slug = "synthetic-edit", completedOn = "2026-05-10"))
        val first = studio.saveStops(id(subject), stops(0 to 1, 1 to 2))
        val draft = working(studio.saveDraft(id(subject), draft("en", "TITLE" to "Edit")))
        val approved = studio.approve(UUID.fromString(draft.id), FounderTransitionRequestDto(draft.rowVersion, expectedStopsVersion = first.stopsVersion))
        val edited = studio.saveStops(id(subject), stops(1 to 1, 0 to 2, version = approved.stopsVersion))
        assertEquals("DRAFT", working(edited).state)
        assertFailsWith<ConflictException> { studio.publish(revision(approved), FounderTransitionRequestDto(working(approved).rowVersion)) }
        assertFailsWith<ConflictException> { studio.publish(revision(edited), FounderTransitionRequestDto(working(edited).rowVersion)) }
        for (seen in listOf(first.stopsVersion, null)) {
            assertFailsWith<ConflictException> { studio.approve(revision(edited), FounderTransitionRequestDto(working(edited).rowVersion, expectedStopsVersion = seen)) }
        }
        publish(edited)
        assertEquals(listOf(1 to 1, 0 to 2), shown("synthetic-edit").second)
    }

    @Test
    fun `competing sessions never lose or mix places`() {
        val subject = studio.create(CreateFounderSubjectRequestDto("JOURNEY", slug = "synthetic-race", completedOn = "2026-05-10"))
        val base = studio.saveStops(id(subject), stops(0 to 1, 1 to 2))
        assertFailsWith<ConflictException> { studio.saveStops(id(subject), stops(2 to 1)) }
        fun race(vararg calls: () -> Any): List<Result<Any>> {
            val start = CyclicBarrier(calls.size)
            val pool = Executors.newFixedThreadPool(calls.size)
            return try {
                calls.map { call -> pool.submit<Result<Any>> { start.await(); runCatching { call() } } }.map { it.get(30, TimeUnit.SECONDS) }
            } finally { pool.shutdownNow() }
        }
        val writes = race({ studio.saveStops(id(subject), stops(2 to 1, version = base.stopsVersion)) }, { studio.saveStops(id(subject), stops(3 to 1, version = base.stopsVersion)) })
        assertEquals(1, writes.count { it.isSuccess })
        assertTrue(writes.first { it.isFailure }.exceptionOrNull() is ConflictException)

        // An edit and a publication at the same moment: the page shows what was approved, whoever wins.
        val ready = studio.saveDraft(id(subject), draft("en", "TITLE" to "Race"))
        val approved = studio.approve(revision(ready), FounderTransitionRequestDto(working(ready).rowVersion, expectedStopsVersion = working(ready).stopsVersion))
        val before = approved.draftStops.map { it.geoEntityId }
        val both = race(
            { studio.publish(revision(approved), FounderTransitionRequestDto(working(approved).rowVersion)) },
            { studio.saveStops(id(subject), stops(4 to 1, version = approved.stopsVersion)) },
        )
        assertTrue(both[1].isSuccess)
        if (both[0].isSuccess) assertEquals(before, public.guide(FounderSubjectKind.JOURNEY, "synthetic-race", "en").stops.map { it.geoEntityId })
        else assertFailsWith<NotFoundException> { shown("synthetic-race") }
    }

    @Test
    fun `each language shows the places it was approved with`() {
        val english = journey("synthetic-two-languages", "English", 0 to 1, 1 to 2)
        val source = english.revisions.single { it.state == "PUBLISHED" }
        studio.saveStops(id(english), stops(2 to 1, version = english.stopsVersion))
        // A translation takes the places of its original, not the list that is being edited.
        publish(studio.saveDraft(id(english), draft("pl", "TITLE" to "Polski", from = source.id)), "pl")
        assertEquals("Polski" to listOf(0 to 1, 1 to 2), shown("synthetic-two-languages", "pl"))
        // An independent Polish text brings the edited list, and the English page keeps its own.
        publish(studio.saveDraft(id(english), draft("pl", "TITLE" to "Własny")), "pl")
        assertEquals("Własny" to listOf(2 to 1), shown("synthetic-two-languages", "pl"))
        assertEquals("English" to listOf(0 to 1, 1 to 2), shown("synthetic-two-languages", "en"))
        assertNotEquals(
            public.guide(FounderSubjectKind.JOURNEY, "synthetic-two-languages", "pl").version,
            public.guide(FounderSubjectKind.JOURNEY, "synthetic-two-languages", "en").version,
        )
        val profile = publish(studio.saveDraft(id(create(FounderSubjectKind.PROFILE)), draft("en", "HEADLINE" to "H", "INTRO" to "I")))
        assertEquals(listOf(1, 1), public.profile("pl")!!.journeys.single().let { listOf(it.placeCount, it.cover.size) })
        assertEquals(listOf(2, 2), public.profile("en")!!.journeys.single().let { listOf(it.placeCount, it.cover.size) })
        assertEquals("PROFILE", profile.kind)
    }

    @Test
    fun `a translation cannot hide behind another translation or an unpublished original`() {
        val at = fixed()
        val subject = at.studio.create(CreateFounderSubjectRequestDto("STORY", slug = "synthetic-chain"))
        fun text(locale: String, title: String, from: String? = null) = draft(locale, "TITLE" to title, "STORY" to "Body", from = from)
        val english = at.publish(at.approve(at.studio.saveDraft(id(subject), text("en", "One"))))
        val polish = at.publish(at.approve(at.studio.saveDraft(id(subject), text("pl", "Jeden", english.revisions.single().id)), "pl"), locale = "pl")
        val translation = polish.revisions.single { it.locale == "pl" }.id
        assertFailsWith<ConflictException> { at.studio.saveDraft(id(subject), text("en", "Two", translation)) }

        // A new original is scheduled: its translation may not appear first, and the live pair stays complete.
        val scheduled = at.publish(at.approve(at.studio.saveDraft(id(subject), text("en", "Two"))), on = "2026-10-24")
        val next = scheduled.revisions.single { it.state == "SCHEDULED" }.id
        val dwa = at.approve(at.studio.saveDraft(id(subject), text("pl", "Dwa", next)), "pl")
        assertFailsWith<ConflictException> { at.publish(dwa, locale = "pl") }
        assertFailsWith<ConflictException> { at.publish(dwa, on = "2026-10-23", locale = "pl") }
        fun title(locale: String) = at.public.guide(FounderSubjectKind.STORY, "synthetic-chain", locale).title
        assertEquals("Jeden", title("pl"))
        at.publish(dwa, on = "2026-10-24", locale = "pl")
        assertEquals(listOf("One", "Jeden"), listOf(title("en"), title("pl")))
        clock.now = Instant.parse("2026-10-24T00:00:00Z")
        assertEquals(listOf("Two", "Dwa"), listOf(title("en"), title("pl")))

        // A chain from older data is not shown either.
        jdbc.update("UPDATE founder_revision SET translated_from = ? WHERE id = ?", UUID.fromString(translation), UUID.fromString(next))
        assertFailsWith<NotFoundException> { title("pl") }
    }

    @Test
    fun `a place that left the catalogue stops a publication and leaves a live page consistent`() {
        val subject = journey("synthetic-gone", "Gone", 0 to 1, 1 to 2)
        val before = public.guide(FounderSubjectKind.JOURNEY, "synthetic-gone", "en")
        try {
            jdbc.update("UPDATE geo_entity SET lifecycle_status = 'DEPRECATED' WHERE id = ?", places[0])
            val after = public.guide(FounderSubjectKind.JOURNEY, "synthetic-gone", "en")
            assertEquals(listOf(2), after.stops.map { it.position }, "the remaining stop keeps its position")
            assertNotEquals(before.version, after.version)
            val request = CopyFounderJourneyRequestDto(UUID.randomUUID().toString(), "2027-01-10", listOf(2), before.version)
            assertEquals(FOUNDER_GUIDE_CHANGED, assertFailsWith<ConflictException> { traveller.copyJourney(viewer, "synthetic-gone", request) }.kind)
            val next = studio.saveDraft(id(subject), draft("en", "TITLE" to "Next"))
            assertFailsWith<ConflictException> { publish(next) }
            assertEquals("Gone", public.guide(FounderSubjectKind.JOURNEY, "synthetic-gone", "en").title, "a refused step changes nothing")
        } finally {
            jdbc.update("UPDATE geo_entity SET lifecycle_status = 'ACTIVE' WHERE id = ?", places[0])
        }
        studio.withdraw(id(subject))
        assertFailsWith<NotFoundException> { shown("synthetic-gone") }
    }

    @Test
    fun `a copy takes the places the traveller saw or nothing`() {
        val subject = journey("synthetic-copy", "Copy", 0 to 1, 1 to 3, 0 to 5)
        val seen = public.guide(FounderSubjectKind.JOURNEY, "synthetic-copy", "en")
        fun request(version: String?, positions: List<Int> = listOf(1, 3)) = CopyFounderJourneyRequestDto(UUID.randomUUID().toString(), "2027-02-01", positions, version)
        val first = request(seen.version)
        val plan = traveller.copyJourney(viewer, "synthetic-copy", first)
        assertEquals(listOf(places[0].toString() to "2027-02-01", places[0].toString() to "2027-02-05"), plan.stops.map { it.geoEntityId to it.plannedOn },
            "the same place twice, with the gap between the chosen days")

        // The same number of stops in another order, and another place at the same position.
        var version = subject.stopsVersion
        for (next in listOf(arrayOf(1 to 1, 0 to 3, 0 to 5), arrayOf(0 to 1, 2 to 3, 0 to 5))) {
            val edited = studio.saveStops(id(subject), stops(*next, version = version)).also { version = it.stopsVersion }
            publish(studio.saveDraft(id(edited), draft("en", "TITLE" to "Copy")))
            for (stale in listOf(seen.version, null)) {
                assertEquals(FOUNDER_GUIDE_CHANGED, assertFailsWith<ConflictException> { traveller.copyJourney(viewer, "synthetic-copy", request(stale)) }.kind)
            }
        }
        assertEquals(plan, traveller.copyJourney(viewer, "synthetic-copy", first), "a retry of a finished copy still finds it")
        assertFailsWith<ConflictException> { traveller.copyJourney(viewer, "synthetic-copy", first.copy(version = "another")) }
        assertFailsWith<IllegalArgumentException> {
            traveller.copyJourney(viewer, "synthetic-copy", request(public.guide(FounderSubjectKind.JOURNEY, "synthetic-copy", "en").version, listOf(1, 9)))
        }
        studio.withdraw(id(subject))
        assertEquals(plan, traveller.copyJourney(viewer, "synthetic-copy", first))
        assertEquals(1, count("travel_plan", viewer))
        assertEquals(0, count("visit_episode", viewer))
        // Another account with the same request ID gets nothing of it.
        assertFailsWith<NotFoundException> { traveller.copyJourney(FOUNDER, "synthetic-copy", first) }
    }

    @Test
    fun `a double tap makes one plan and the title follows the language that was read`() {
        val subject = journey("synthetic-polish", "Tylko po polsku", 0 to 1, 1 to 2, locale = "pl")
        val polish = public.guide(FounderSubjectKind.JOURNEY, "synthetic-polish", "en")
        assertEquals("pl", polish.locale, "the only language is shown and named honestly")
        val request = CopyFounderJourneyRequestDto(UUID.randomUUID().toString(), "2027-02-01", listOf(1, 2), polish.version, "pl")
        val start = CyclicBarrier(2)
        val pool = Executors.newFixedThreadPool(2)
        val ids = try {
            List(2) { pool.submit<String> { start.await(); traveller.copyJourney(viewer, "synthetic-polish", request).id } }.map { it.get(30, TimeUnit.SECONDS) }
        } finally { pool.shutdownNow() }
        assertEquals(1, ids.toSet().size)
        publish(studio.saveDraft(id(subject), draft("en", "TITLE" to "In English")))
        val english = public.guide(FounderSubjectKind.JOURNEY, "synthetic-polish", "en")
        val second = traveller.copyJourney(viewer, "synthetic-polish", CopyFounderJourneyRequestDto(UUID.randomUUID().toString(), "2027-02-01", listOf(1), english.version, "en"))
        assertEquals(setOf("Tylko po polsku", "In English"), traveller.plans(viewer, "en").map { it.title }.toSet())
        assertEquals("In English", second.title)
    }

    @Test
    fun `save all refuses a list that changed after it was read`() {
        collection("synthetic-list", places.take(3))
        val seen = public.guide(FounderSubjectKind.COLLECTION, "synthetic-list", "en")
        val subject = studio.overview("en").subjects.single()
        studio.saveStops(id(subject), SaveFounderStopsRequestDto(places.drop(1).take(3).map { FounderStopInputDto(it.toString()) }, subject.stopsVersion))
        publish(studio.saveDraft(id(subject), draft("en", "TITLE" to "Changed")))
        assertEquals(FOUNDER_GUIDE_CHANGED, assertFailsWith<ConflictException> { traveller.saveAll(viewer, "synthetic-list", SaveFounderCollectionRequestDto(seen.version)) }.kind)
        assertEquals(0, count("place_want_episode", viewer))
    }

    @Test
    fun `a page needs its required fields and a draft does not`() {
        val profile = create(FounderSubjectKind.PROFILE)
        val closing = studio.saveDraft(id(profile), draft("en", "CLOSING" to "Only a closing line", "HEADLINE" to "   "))
        assertEquals(listOf("INTRO", "HEADLINE"), working(closing).missing.sortedDescending())
        assertFailsWith<IllegalArgumentException> { studio.approve(revision(closing), FounderTransitionRequestDto(0)) }
        val story = studio.create(CreateFounderSubjectRequestDto("STORY", slug = "synthetic-untitled"))
        assertFailsWith<IllegalArgumentException> { publish(studio.saveDraft(id(story), draft("en", "STORY" to "No title"))) }
        assertFailsWith<IllegalArgumentException> { studio.saveDraft(id(story), draft("en", "TITLE" to " \n ", version = 0)) }
        // Older data that slipped through is not shown as an empty page or card.
        jdbc.update("UPDATE founder_revision SET state = 'PUBLISHED', approved_at = now(), published_at = now()")
        assertNull(public.profile("en"))
        assertFailsWith<NotFoundException> { public.guide(FounderSubjectKind.STORY, "synthetic-untitled", "en") }
        assertEquals(404, get("/michal").statusCode())
        assertFalse("synthetic-untitled" in get("/sitemap-founder-1.xml").body())
    }

    @Test
    fun `a note is first-hand unless the founder says it is editorial`() {
        val place = places[0]
        val subject = create(FounderSubjectKind.PLACE_TAKE, place = place)
        val request = SaveFounderDraftRequestDto("en", listOf(FounderTextDto("VERDICT", "I loved it"), FounderTextDto("BEST_FOR", "Families", firsthand = false),
            FounderTextDto("WOULD_CHANGE", "I would start earlier", firsthand = false)))
        val saved = studio.saveDraft(id(subject), request)
        assertEquals(listOf("VERDICT" to true, "WOULD_CHANGE" to true, "BEST_FOR" to false), working(saved).texts.map { it.field to it.firsthand })
        assertFailsWith<ConflictException> { publish(saved) }
        visit(FOUNDER, place)
        publish(studio.overview("en").subjects.single())
        assertEquals(3, public.place(place, "en").texts.size)
        assertTrue(public.place(place, "en").texts.all { it.firsthand == null }, "the Studio flag is not public")
        jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", FOUNDER)
        assertEquals(listOf("BEST_FOR"), public.place(place, "en").texts.map { it.field })
        assertFalse("I loved it" in get("/api/v1/public/web/founder/places/$place").body())
    }
}
