package io.tripventory.compose.motion

import io.tripventory.compose.ApiCallException
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextMotion
import io.tripventory.compose.motion.editorial.EditorialFixturePreset
import io.tripventory.compose.motion.editorial.EditorialMotionImport
import io.tripventory.compose.motion.editorial.EditorialMotionScriptBuilder
import io.tripventory.compose.motion.editorial.EditorialMotionStudioController
import io.tripventory.compose.motion.editorial.EditorialMotionSubjectPolicy
import io.tripventory.compose.motion.editorial.EditorialSubjectValidation
import io.tripventory.shared.api.ApproveEditorialMotionRevisionRequestDto
import io.tripventory.shared.api.CollectionDto
import io.tripventory.shared.api.CollectionMemberDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.CreateCollectionRequestDto
import io.tripventory.shared.api.CreateEditorialMotionProjectRequestDto
import io.tripventory.shared.api.CreateVisitRequestDto
import io.tripventory.shared.api.CsvImportPreviewDto
import io.tripventory.shared.api.CsvReviewRequestDto
import io.tripventory.shared.api.MotionEditorialFactAttributionDto
import io.tripventory.shared.api.MotionEditorialFactsRequestDto
import io.tripventory.shared.api.MotionEditorialFactsResponseDto
import io.tripventory.shared.api.MotionEditorialProjectRevisionDto
import io.tripventory.shared.api.MotionEditorialProjectSummaryDto
import io.tripventory.shared.api.MotionEditorialProjectsResponseDto
import io.tripventory.shared.api.MotionRevisionStatus
import io.tripventory.shared.api.MotionScriptValidationDto
import io.tripventory.shared.api.PlaceDto
import io.tripventory.shared.api.ReviseEditorialMotionProjectRequestDto
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.api.TopSightsProgressDto
import io.tripventory.shared.api.TrashedActivityDto
import io.tripventory.shared.api.UpdateCountryCategoryPreferencesDto
import io.tripventory.shared.api.UpdateVisitRequestDto
import io.tripventory.shared.api.ValidateEditorialMotionScriptRequestDto
import io.tripventory.shared.api.VisitEpisodeDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import io.tripventory.shared.domain.motion.MotionCompositionBindings
import io.tripventory.shared.domain.motion.MotionDocumentResult
import io.tripventory.shared.domain.motion.MotionFact
import io.tripventory.shared.domain.motion.MotionFactIds
import io.tripventory.shared.domain.motion.MotionFactKind
import io.tripventory.shared.domain.motion.MotionFactPrecision
import io.tripventory.shared.domain.motion.MotionFactProvenance
import io.tripventory.shared.domain.motion.MotionFactScope
import io.tripventory.shared.domain.motion.MotionFactScopeKind
import io.tripventory.shared.domain.motion.MotionFactSnapshot
import io.tripventory.shared.domain.motion.MotionFactSource
import io.tripventory.shared.domain.motion.MotionFactValidator
import io.tripventory.shared.domain.motion.MotionFactValue
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionPrivacyPolicy
import io.tripventory.shared.domain.motion.MotionPrivacyPreset
import io.tripventory.shared.domain.motion.MotionPurpose
import io.tripventory.shared.domain.motion.MotionScriptDecoder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * TV-517: Verifies owner-only editorial reel Studio controller, both sourced public fixtures
 * (`set:benelux` and `airport:ZUDC`/`airport:SLLP`), provenance approval, edit-after-approval
 * invalidation, fail-closed 403 clearing, personal-subject rejection, and all seven locales.
 */
class EditorialMotionStudioTest {
    private val en = UiStrings(UiLanguages.fromTag("en"))

    @Test
    fun `ordinary user receives no editorial access by default and denied response clears all project data`() = runTest {
        val fake = FakeEditorialTravelApi(allowOwner = true)
        val controller = EditorialMotionStudioController(fake, "en", en)

        assertTrue(controller.loadProjects())
        assertTrue(controller.loadFacts())
        assertTrue(controller.saveProjectOrRevision())
        assertNotNull(controller.activeRevision)
        assertNotNull(controller.resolvedSnapshot)
        assertTrue(controller.attributions.isNotEmpty())

        // Revoke owner access mid-session: the next TV-1267 call returns 403 and must wipe all data.
        fake.allowOwner = false
        assertFalse(controller.loadProjects())
        assertTrue(controller.denied)
        assertTrue(controller.projects.isEmpty())
        assertNull(controller.activeRevision)
        assertNull(controller.resolvedSnapshot)
        assertNull(controller.approvedFactsHash)
        assertTrue(controller.attributions.isEmpty())
        assertTrue(controller.scriptJson.isEmpty())
        assertTrue(controller.topicRef.isEmpty())
        assertTrue(controller.headline.isEmpty())
        assertTrue(controller.selectedSubjects.isEmpty())
        assertFalse(controller.loadFacts())
        assertFalse(controller.canApproveCurrentRevision)
    }

    @Test
    fun `both sourced public fixtures create validate save revise and approve provenance via TV-1267 routes`() = runTest {
        val fake = FakeEditorialTravelApi(allowOwner = true)
        val controller = EditorialMotionStudioController(fake, "en", en)

        // Fixture 1: Benelux
        controller.selectPreset(EditorialFixturePreset.BENELUX)
        assertTrue(controller.loadFacts())
        assertEquals(setOf("set:benelux"), controller.selectedSubjects)
        assertEquals(1, controller.attributions.size)
        assertEquals("Benelux Union", controller.attributions.single().sourceName)

        assertTrue(controller.validateScript())
        assertEquals(true, controller.validation?.valid)

        assertTrue(controller.saveProjectOrRevision())
        val rev1 = assertNotNull(controller.activeRevision)
        assertEquals(1, rev1.revision)
        assertFalse(rev1.approved)
        assertNull(rev1.manifestHash)
        assertFalse(controller.canApproveCurrentRevision, "approval requires explicit rights confirmation")

        controller.confirmRights(true)
        assertTrue(controller.canApproveCurrentRevision)
        assertTrue(controller.approveCurrentRevision())
        val approvedRev1 = assertNotNull(controller.activeRevision)
        assertTrue(approvedRev1.approved)
        assertNotNull(approvedRev1.manifestHash)

        // Editing an approved revision resets confirmation and saves unapproved revision 2.
        controller.updateHeadline("Benelux updated headline")
        assertFalse(controller.rightsConfirmed)
        assertFalse(controller.canApproveCurrentRevision)
        assertTrue(controller.saveProjectOrRevision())
        val rev2 = assertNotNull(controller.activeRevision)
        assertEquals(2, rev2.revision)
        assertFalse(rev2.approved)
        assertNull(rev2.manifestHash)

        // Fixture 2: High-altitude airports (ZUDC + SLLP)
        controller.selectPreset(EditorialFixturePreset.HIGH_ALTITUDE_AIRPORTS)
        assertTrue(controller.loadFacts())
        assertEquals(setOf("airport:ZUDC", "airport:SLLP"), controller.selectedSubjects)
        assertEquals(2, controller.attributions.size)
        assertTrue(controller.attributions.all { it.sourceName == "OurAirports" })
        assertTrue(controller.saveProjectOrRevision())
        controller.confirmRights(true)
        assertTrue(controller.approveCurrentRevision())
        assertNotNull(controller.activeRevision?.manifestHash)

        // Delete active project
        assertTrue(controller.deleteActiveProject(checkNotNull(controller.activeRevision).projectId))
        assertNull(controller.activeRevision)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `disposed editor ignores held response and rejects further calls and edits`() = runTest {
        val fake = FakeEditorialTravelApi(allowOwner = true)
        val gate = CompletableDeferred<Unit>()
        fake.factGate = gate
        val controller = EditorialMotionStudioController(fake, "en", en)
        val pending = async { controller.loadFacts() }
        runCurrent()
        assertTrue(controller.busy)
        assertFalse(controller.loadProjects())
        controller.updateHeadline("must not change in flight")
        controller.dispose()
        gate.complete(Unit)
        assertFalse(pending.await())
        assertNull(controller.resolvedSnapshot)
        assertTrue(controller.selectedSubjects.isEmpty())
        assertTrue(controller.headline.isEmpty())
        assertFalse(controller.loadProjects())
        assertFalse(controller.busy)
    }

    @Test
    fun `subject edits invalidate provenance and loaded portrait restores editable copy`() = runTest {
        val fake = FakeEditorialTravelApi(allowOwner = true)
        val controller = EditorialMotionStudioController(fake, "en", en)
        controller.selectPreset(EditorialFixturePreset.BENELUX)
        controller.updateFormat(MotionFormat.PORTRAIT_4_5)
        controller.updateHeadline("My portrait title")
        assertTrue(controller.loadFacts())
        assertTrue(controller.saveProjectOrRevision())
        val rev = assertNotNull(controller.activeRevision)
        assertTrue(controller.openProject(rev.projectId))
        assertEquals(MotionFormat.PORTRAIT_4_5, controller.format)
        assertEquals("My portrait title", controller.headline)
        assertFalse(controller.customScriptMode)
        controller.updateHeadline("Updated")
        assertTrue(controller.hasUnsavedChanges)
        controller.confirmRights(true)
        assertFalse(controller.approveCurrentRevision())
        controller.toggleSubject("airport:ZUDC")
        assertNull(controller.approvedFactsHash)
        assertNull(controller.resolvedSnapshot)
        assertFalse(controller.validateScript())
        assertFalse(controller.saveProjectOrRevision())
        assertTrue(controller.loadFacts())
        assertTrue(controller.saveProjectOrRevision())
        val saved = assertNotNull(controller.activeRevision)
        assertFalse(controller.deleteActiveProject("wrong"))
        assertTrue(controller.deleteActiveProject(saved.projectId))
        assertTrue(controller.scriptJson.isEmpty())
        assertTrue(controller.selectedSubjects.isEmpty())
        assertNull(controller.resolvedSnapshot)
        assertFalse(controller.saveProjectOrRevision())
    }

    @Test
    fun `stale loaded revisions never expose rights until fresh facts then require renewed approval`() = runTest {
        val fake = FakeEditorialTravelApi(true)
        val controller = EditorialMotionStudioController(fake, "en", en)
        controller.selectPreset(EditorialFixturePreset.BENELUX)
        assertTrue(controller.loadFacts())
        assertTrue(controller.saveProjectOrRevision())
        val rev = assertNotNull(controller.activeRevision)
        for (status in listOf(MotionRevisionStatus.FACTS_CHANGED, MotionRevisionStatus.RULES_CHANGED, MotionRevisionStatus.SUPERSEDED)) {
            fake.readStatus = status
            assertTrue(controller.openProject(rev.projectId))
            assertEquals(status, controller.activeRevision?.status)
            assertTrue(controller.showingStaleRevision)
            assertEquals(rev.script, controller.scriptJson)
            assertNull(controller.resolvedSnapshot)
            assertNull(controller.approvedFactsHash)
            assertTrue(controller.attributions.isEmpty())
            assertFalse(controller.hasCurrentFacts)
            assertFalse(controller.canSave)
            assertFalse(controller.validateScript())
            assertFalse(controller.saveProjectOrRevision())
            assertFalse(controller.approveCurrentRevision())
        }
        fake.readStatus = null
        assertTrue(controller.loadFacts())
        assertFalse(controller.showingStaleRevision)
        assertTrue(controller.hasCurrentFacts)
        assertTrue(controller.attributions.isNotEmpty())
        controller.convertToTemplate()
        assertTrue(controller.canSave)
        assertTrue(controller.saveProjectOrRevision())
        assertEquals(2, controller.activeRevision?.revision)
        assertFalse(controller.canApproveCurrentRevision)
        controller.confirmRights(true)
        assertTrue(controller.approveCurrentRevision())
    }

    @Test
    fun `custom script edits are not silently replaced by template controls`() = runTest {
        val controller = EditorialMotionStudioController(FakeEditorialTravelApi(true), "en", en)
        controller.selectPreset(EditorialFixturePreset.BENELUX)
        assertTrue(controller.loadFacts())
        controller.updateCustomScript("")
        assertFalse(controller.validateScript())
        assertFalse(controller.saveProjectOrRevision())
        assertTrue(controller.scriptJson.isEmpty())
        controller.updateCustomScript("{custom draft}")
        controller.updateHeadline("do not replace")
        controller.updateFormat(MotionFormat.PORTRAIT_4_5)
        assertEquals("{custom draft}", controller.scriptJson)
        controller.toggleSubject("airport:ZUDC")
        assertEquals("{custom draft}", controller.scriptJson)
        assertNull(controller.resolvedSnapshot)
        controller.convertToTemplate()
        assertFalse(controller.customScriptMode)
        assertTrue(controller.scriptJson != "{custom draft}")
    }

    @Test
    fun `import dry-run accepts v2 and v1 scripts and rejects oversized private or coded input`() = runTest {
        val controller = EditorialMotionStudioController(FakeEditorialTravelApi(true), "en", en)
        controller.selectPreset(EditorialFixturePreset.BENELUX)
        assertTrue(controller.loadFacts())
        val v2 = controller.scriptJson
        assertTrue(controller.importMotionScript("```json\n$v2\n```"))
        assertTrue(controller.customScriptMode)
        assertFalse(controller.importedLegacy)
        assertEquals("benelux", controller.topicRef)
        assertEquals(MotionFormat.STORY_9_16, controller.format)
        assertTrue(controller.dryRunScript())
        val v1 = """
            {"schemaVersion":1,"purpose":"EDITORIAL_PUBLIC","format":"STORY_9_16","locale":"en",
            "theme":"TRIPVENTORY","fps":30,"seed":1,"context":{"kind":"EDITORIAL_TOPIC","ref":"benelux"},
            "privacy":{"preset":"AGGREGATE","showNames":false,"showDates":false,"showIdentifiers":false},
            "scenes":[{"type":"HOOK","id":"a","frames":300,"headlineKey":"motion.a.b"},
            {"type":"END_CARD","id":"b","frames":300,"headlineKey":"motion.a.c"}]}
        """.trimIndent()
        assertTrue(controller.importMotionScript(v1))
        assertTrue(controller.importedLegacy)
        assertTrue(controller.dryRunScript())
        assertFalse(controller.importMotionScript("x".repeat(EditorialMotionImport.MAX_BYTES + 1)))
        assertFalse(controller.importMotionScript("""{"schemaVersion":2,"purpose":"PERSONAL"}"""))
        assertFalse(controller.importMotionScript("<script>alert(1)</script>"))
        assertFalse(controller.importMotionScript("{}", tooLarge = true))
        val personal = v1.replace("\"ref\":\"benelux\"", "\"ref\":\"user:private-trip\"")
        assertFalse(controller.importMotionScript(personal))
        val previous = controller.scriptJson
        assertFalse(controller.importMotionScript(" ".repeat(EditorialMotionImport.MAX_BYTES) + v2))
        val padded = "\u2003".repeat(EditorialMotionImport.MAX_BYTES / 3 + 1) + v2
        assertTrue(padded.length < EditorialMotionImport.MAX_BYTES)
        assertFalse(controller.importMotionScript(padded))
        assertEquals(previous, controller.scriptJson)
        assertTrue(controller.importedLegacy)
    }

    @Test
    fun `ordered approved scenes survive reopening and undo stages a separate unapproved revision`() = runTest {
        val api = FakeEditorialTravelApi(true)
        val editor = EditorialMotionStudioController(api, "en", en)
        editor.selectPreset(EditorialFixturePreset.HIGH_ALTITUDE_AIRPORTS)
        assertTrue(editor.loadFacts())
        val original = editor.beats
        assertEquals(2, original.size)
        val first = original.first()
        editor.editBeats(listOf(first, first))
        editor.editBeats(listOf(first.copy(factId = "unknown")))
        editor.editBeats(listOf(first.copy(seconds = 3)))
        editor.editBeats(emptyList())
        assertEquals(original, editor.beats)
        assertTrue(editor.saveProjectOrRevision())
        val id = assertNotNull(editor.activeRevision).projectId
        editor.confirmRights(true)
        assertTrue(editor.approveCurrentRevision())
        val changed = listOf(original.last().copy(seconds = 8), first)
        editor.editBeats(changed)
        assertFalse(editor.rightsConfirmed)
        assertFalse(editor.approveCurrentRevision())
        val preview = editor.scriptJson
        assertTrue(editor.validateScript())
        assertTrue(editor.saveProjectOrRevision())
        assertTrue(editor.openProject(id))
        assertEquals(preview, editor.scriptJson)
        assertEquals(changed, editor.beats)
        assertFalse(editor.customScriptMode)
        assertTrue(editor.undoRevision())
        assertEquals(2, editor.activeRevision?.revision)
        assertEquals(original, editor.beats)
        assertFalse(editor.canApproveCurrentRevision)
        assertTrue(editor.saveProjectOrRevision())
        assertEquals(3, editor.activeRevision?.revision)
        assertEquals(false, editor.activeRevision?.approved)
        assertNull(editor.activeRevision?.manifestHash)
        editor.editBeats(listOf(first))
        editor.editBeats(listOf(original.last()))
        assertEquals(listOf(original.last()), editor.beats)
        assertEquals(2, editor.resolvedSnapshot?.facts?.size)
        assertTrue(editor.validateScript())
    }

    @Test
    fun `invalid copy blocks preview and saving while localization preserves authored text`() = runTest {
        val editor = EditorialMotionStudioController(FakeEditorialTravelApi(true), "en", en)
        editor.selectPreset(EditorialFixturePreset.BENELUX)
        assertTrue(editor.loadFacts())
        for (invalid in listOf("", "a".repeat(121), "<tag>", "a  b", "a\u202Eb")) {
            editor.updateHeadline(invalid)
            assertFalse(editor.canSave)
            assertEquals("", editor.scriptJson)
            assertFalse(editor.saveProjectOrRevision())
        }
        editor.updateHeadline("A custom title")
        assertFalse(editor.localize("xx"))
        assertTrue(editor.localize("pl"))
        assertEquals("pl", editor.resolvedSnapshot?.locale)
        assertEquals("A custom title", editor.headline)
        assertEquals(UiStrings(UiLanguages.fromTag("pl")).text(UiTextMotion.EDITORIAL_PRESET_BENELUX_CLOSING), editor.closing)
        editor.updateSubtitle("")
        assertTrue(editor.canSave)
        editor.updateClosing("")
        assertFalse(editor.canSave)
    }

    @Test
    fun `initial facts conflict allows refresh and retry with the same draft`() = runTest {
        val api = FakeEditorialTravelApi(true)
        val editor = EditorialMotionStudioController(api, "en", en)
        assertTrue(editor.loadFacts())
        editor.updateHeadline("Keep this opening")
        val draft = editor.scriptJson
        api.rejectCreation = true
        assertFalse(editor.saveProjectOrRevision())
        assertFalse(editor.conflict)
        assertNull(editor.activeRevision)
        assertEquals(draft, editor.scriptJson)
        assertFalse(editor.hasCurrentFacts)
        assertFalse(editor.canSave)
        api.rejectCreation = false
        assertTrue(editor.loadFacts())
        assertTrue(editor.saveProjectOrRevision())
        assertEquals("Keep this opening", editor.headline)
    }

    @Test
    fun `changed rights at approval require reopening even on the same revision`() = runTest {
        val api = FakeEditorialTravelApi(true)
        val editor = EditorialMotionStudioController(api, "en", en)
        assertTrue(editor.loadFacts())
        assertTrue(editor.saveProjectOrRevision())
        val saved = assertNotNull(editor.activeRevision)
        editor.confirmRights(true)
        api.readStatus = MotionRevisionStatus.FACTS_CHANGED
        assertFalse(editor.approveCurrentRevision())
        assertTrue(editor.conflict)
        assertFalse(editor.rightsConfirmed)
        assertFalse(editor.hasCurrentFacts)
        assertFalse(editor.localize("pl"))
        assertFalse(editor.loadFacts())
        assertEquals(saved.script, editor.scriptJson)
        assertTrue(editor.openProject(saved.projectId))
        assertTrue(editor.showingStaleRevision)
        assertFalse(editor.canApproveCurrentRevision)
    }

    @Test
    fun `two editors cannot overwrite a newer revision or approve a conflicting draft`() = runTest {
        val api = FakeEditorialTravelApi(true)
        val editor = EditorialMotionStudioController(api, "en", en)
        val other = EditorialMotionStudioController(api, "en", en)
        assertTrue(editor.loadFacts())
        assertTrue(editor.saveProjectOrRevision())
        val id = assertNotNull(editor.activeRevision).projectId
        assertTrue(other.openProject(id))
        editor.updateHeadline("New version")
        assertTrue(editor.saveProjectOrRevision())
        other.updateHeadline("Keep this draft")
        assertTrue(other.validateScript())
        val authoredDraft = other.scriptJson
        assertTrue(other.hasCurrentFacts)
        assertTrue(other.attributions.isNotEmpty())
        assertFalse(other.saveProjectOrRevision())
        assertTrue(other.conflict)
        assertFalse(other.canSave)
        assertFalse(other.canApproveCurrentRevision)
        assertEquals("Keep this draft", other.headline)
        assertEquals(authoredDraft, other.scriptJson)
        assertFalse(other.hasCurrentFacts)
        assertNull(other.resolvedSnapshot)
        assertNull(other.approvedFactsHash)
        assertNull(other.validation)
        assertTrue(other.attributions.isEmpty())
        assertFalse(other.validateScript())
        assertFalse(other.loadFacts())
        assertEquals(authoredDraft, other.scriptJson)
        assertTrue(other.openProject(id))
        assertFalse(other.conflict)
        assertTrue(other.hasCurrentFacts)
        assertEquals("New version", other.headline)
    }

    @Test
    fun `personal history subjects are blocked and arbitrary public subjects are accepted`() {
        assertEquals(EditorialSubjectValidation.PERSONAL_FORBIDDEN, EditorialMotionSubjectPolicy.validate("user:123"))
        assertEquals(EditorialSubjectValidation.PERSONAL_FORBIDDEN, EditorialMotionSubjectPolicy.validate("flight:KRK-FRA"))
        assertEquals(EditorialSubjectValidation.PERSONAL_FORBIDDEN, EditorialMotionSubjectPolicy.validate("visit:abc"))
        assertEquals(EditorialSubjectValidation.PERSONAL_FORBIDDEN, EditorialMotionSubjectPolicy.validate("wrapped:2025"))
        assertEquals(EditorialSubjectValidation.INVALID_FORMAT, EditorialMotionSubjectPolicy.validate("invalid subject!"))
        assertEquals(EditorialSubjectValidation.VALID, EditorialMotionSubjectPolicy.validate("set:benelux"))
        assertEquals(EditorialSubjectValidation.VALID, EditorialMotionSubjectPolicy.validate("airport:ZUDC"))
        assertTrue(EditorialMotionSubjectPolicy.isValidTopicRef("alpine-airports-2026"))
        assertFalse(EditorialMotionSubjectPolicy.isValidTopicRef("user:private-trip"))
    }

    @Test
    fun `all seven locales localize every editorial key and produce valid MotionScript v2 for both fixtures`() {
        assertEquals(7, UiLanguages.supported.size)
        val requiredKeys = listOf(
            UiTextMotion.TAB_EDITORIAL,
            UiTextMotion.EDITORIAL_TITLE,
            UiTextMotion.EDITORIAL_SUBTITLE,
            UiTextMotion.EDITORIAL_PRESET_BENELUX,
            UiTextMotion.EDITORIAL_PRESET_AIRPORTS,
            UiTextMotion.EDITORIAL_LOAD_FACTS,
            UiTextMotion.EDITORIAL_APPROVE,
            UiTextMotion.EDITORIAL_DENIED,
            UiTextMotion.EDITORIAL_SCENES,
            UiTextMotion.EDITORIAL_EARLIER,
            UiTextMotion.EDITORIAL_LATER,
            UiTextMotion.EDITORIAL_REMOVE,
            UiTextMotion.EDITORIAL_REPLACE,
            UiTextMotion.EDITORIAL_ADD,
            UiTextMotion.EDITORIAL_LANGUAGE,
            UiTextMotion.EDITORIAL_UNDO,
            UiTextMotion.EDITORIAL_DRAFT,
            UiTextMotion.EDITORIAL_CONFLICT,
            UiTextMotion.EDITORIAL_PLAIN,
            UiTextMotion.EDITORIAL_FIX,
            UiTextMotion.EDITORIAL_DOWNLOAD_PACK,
            UiTextMotion.EDITORIAL_IMPORT_FILE,
            UiTextMotion.EDITORIAL_PASTE_SCRIPT,
            UiTextMotion.EDITORIAL_DRY_RUN,
            UiTextMotion.EDITORIAL_DOWNLOAD_SCRIPT,
            UiTextMotion.EDITORIAL_IMPORT_OK,
            UiTextMotion.EDITORIAL_IMPORT_FAILED,
            UiTextMotion.EDITORIAL_IMPORT_TOO_LARGE,
            UiTextMotion.EDITORIAL_IMPORT_V1,
            UiTextMotion.EDITORIAL_PACK_FAILED,
            UiTextMotion.EDITORIAL_DOWNLOAD_FAILED,
        )
        UiLanguages.supported.forEach { lang ->
            val strings = UiStrings(lang)
            val own = strings.ownTranslations()
            requiredKeys.forEach { key ->
                assertTrue(own[key]?.isNotBlank() == true, "Missing $key in ${lang.code}")
            }
            EditorialFixturePreset.entries.forEach { preset ->
                val snapshot = fakeEditorialSnapshot(preset.subjects, lang.code)
                val attrs = fakeEditorialAttributions(preset.subjects)
                val (headline, subtitle, closing) = EditorialMotionScriptBuilder.defaultCopy(preset, strings)
                val json = EditorialMotionScriptBuilder.buildCanonicalJson(
                    topicRef = preset.topicRef,
                    format = MotionFormat.STORY_9_16,
                    locale = lang.code,
                    headline = headline,
                    subtitle = subtitle,
                    closing = closing,
                    snapshot = snapshot,
                    attributions = attrs,
                )
                val bindings = MotionCompositionBindings(facts = snapshot.facts.associate { it.id to it.kind })
                val decoded = assertIs<MotionDocumentResult.Composition>(
                    MotionScriptDecoder.decodeVersioned(json, bindings = bindings),
                    "Invalid script for ${preset.name} in ${lang.code}",
                )
                assertEquals(MotionPurpose.EDITORIAL_PUBLIC, decoded.script.purpose)
                assertEquals(lang.code, decoded.script.locale)
            }
        }
    }
}

internal fun fakeEditorialSnapshot(subjects: Set<String>, locale: String): MotionFactSnapshot {
    val facts = buildList {
        if ("set:benelux" in subjects) {
            add(
                MotionFact(
                    id = MotionFactIds.derive("public-catalogue-v1", "set:benelux|members"),
                    kind = MotionFactKind.MEMBERSHIP,
                    scope = MotionFactScope(MotionFactScopeKind.CURRENT),
                    precision = MotionFactPrecision.EXACT,
                    value = MotionFactValue.Count(3, 3),
                    methodKey = "motion.method.catalogue.setMembers",
                    provenance = MotionFactProvenance(MotionFactSource.PUBLIC_CATALOGUE, "catalogue-2026.12"),
                    labelKey = "motion.catalogue.benelux",
                    label = "Benelux",
                    evidenceUrl = "https://www.benelux.int/en/",
                )
            )
        }
        if ("airport:ZUDC" in subjects) {
            add(
                MotionFact(
                    id = MotionFactIds.derive("public-catalogue-v1", "airport:ZUDC|elevation"),
                    kind = MotionFactKind.RECORD,
                    scope = MotionFactScope(MotionFactScopeKind.LIFETIME),
                    precision = MotionFactPrecision.EXACT,
                    value = MotionFactValue.Measure(4411, "m"),
                    methodKey = "motion.method.catalogue.airportElevation",
                    provenance = MotionFactProvenance(MotionFactSource.PUBLIC_CATALOGUE, "catalogue-2026.12"),
                    labelKey = "motion.catalogue.airportZUDC",
                    label = "Daocheng Yading Airport",
                    evidenceUrl = "https://ourairports.com/airports/ZUDC/",
                )
            )
        }
        if ("airport:SLLP" in subjects) {
            add(
                MotionFact(
                    id = MotionFactIds.derive("public-catalogue-v1", "airport:SLLP|elevation"),
                    kind = MotionFactKind.RECORD,
                    scope = MotionFactScope(MotionFactScopeKind.LIFETIME),
                    precision = MotionFactPrecision.EXACT,
                    value = MotionFactValue.Measure(4061, "m"),
                    methodKey = "motion.method.catalogue.airportElevation",
                    provenance = MotionFactProvenance(MotionFactSource.PUBLIC_CATALOGUE, "catalogue-2026.12"),
                    labelKey = "motion.catalogue.airportSLLP",
                    label = "El Alto International Airport",
                    evidenceUrl = "https://ourairports.com/airports/SLLP/",
                )
            )
        }
    }
    return MotionFactSnapshot(
        purpose = MotionPurpose.EDITORIAL_PUBLIC,
        locale = locale,
        privacy = MotionPrivacyPolicy(
            preset = MotionPrivacyPreset.AGGREGATE,
            showNames = true,
            showDates = false,
            showIdentifiers = false,
        ),
        facts = facts,
    )
}

internal fun fakeEditorialAttributions(subjects: Set<String>): List<MotionEditorialFactAttributionDto> = buildList {
    if ("set:benelux" in subjects) {
        add(
            MotionEditorialFactAttributionDto(
                factId = MotionFactIds.derive("public-catalogue-v1", "set:benelux|members"),
                sourceName = "Benelux Union",
                sourceUrl = "https://www.benelux.int/en/",
                license = "CC0",
                credit = "Benelux Union",
                asOf = "2026-12-01",
                rightsEvidenceUrl = "https://www.benelux.int/en/",
                methodology = "Reviewed set membership count",
                reviewReference = "SYNTH-OD13-BENELUX",
                rightsNotes = "Public factual count",
                methodLabel = "Number of members in the reviewed set",
            )
        )
    }
    if ("airport:ZUDC" in subjects) {
        add(
            MotionEditorialFactAttributionDto(
                factId = MotionFactIds.derive("public-catalogue-v1", "airport:ZUDC|elevation"),
                sourceName = "OurAirports",
                sourceUrl = "https://ourairports.com/airports/ZUDC/",
                license = "PD",
                credit = "OurAirports",
                asOf = "2026-12-01",
                rightsEvidenceUrl = "https://ourairports.com/data/",
                methodology = "Rounded airport elevation in metres",
                reviewReference = "SYNTH-OD13-ZUDC",
                rightsNotes = "Public domain dataset",
                methodLabel = "Airport elevation in metres, rounded",
            )
        )
    }
    if ("airport:SLLP" in subjects) {
        add(
            MotionEditorialFactAttributionDto(
                factId = MotionFactIds.derive("public-catalogue-v1", "airport:SLLP|elevation"),
                sourceName = "OurAirports",
                sourceUrl = "https://ourairports.com/airports/SLLP/",
                license = "PD",
                credit = "OurAirports",
                asOf = "2026-12-01",
                rightsEvidenceUrl = "https://ourairports.com/data/",
                methodology = "Rounded airport elevation in metres",
                reviewReference = "SYNTH-OD13-SLLP",
                rightsNotes = "Public domain dataset",
                methodLabel = "Airport elevation in metres, rounded",
            )
        )
    }
}

private class FakeEditorialTravelApi(var allowOwner: Boolean = false) : TravelDataApi {
    private val stored = linkedMapOf<String, MutableList<MotionEditorialProjectRevisionDto>>()
    private var nextId = 1
    var factGate: CompletableDeferred<Unit>? = null
    var rejectCreation = false
    var readStatus: MotionRevisionStatus? = null

    private fun requireOwner() {
        if (!allowOwner) throw ApiCallException(403, "Product owner access required")
    }

    override suspend fun editorialMotionAccess(): Boolean = allowOwner

    override suspend fun listEditorialMotionProjects(): MotionEditorialProjectsResponseDto {
        requireOwner()
        return MotionEditorialProjectsResponseDto(
            stored.values.map { revisions ->
                val latest = revisions.last()
                MotionEditorialProjectSummaryDto(
                    projectId = latest.projectId,
                    topicRef = latest.topicRef,
                    currentRevision = latest.currentRevision,
                    approved = latest.approved,
                    createdAt = latest.createdAt,
                    updatedAt = latest.createdAt,
                    schemaVersion = 2,
                    format = "STORY_9_16",
                    locale = "en",
                )
            }
        )
    }

    override suspend fun previewEditorialMotionFacts(request: MotionEditorialFactsRequestDto): MotionEditorialFactsResponseDto {
        requireOwner()
        factGate?.await()
        val snapshot = fakeEditorialSnapshot(request.subjects, request.locale)
        val hash = MotionFactValidator.hash(snapshot)
        return MotionEditorialFactsResponseDto(
            snapshot = snapshot,
            factsHash = hash,
            approvedFactsHash = hash,
            timeZonePolicy = "UTC",
            rulesVersion = "rules-2026.12",
            catalogueVersion = "catalogue-2026.12",
            attributions = fakeEditorialAttributions(request.subjects),
            excluded = emptyList(),
        )
    }

    override suspend fun validateEditorialMotionScript(request: ValidateEditorialMotionScriptRequestDto): MotionScriptValidationDto {
        requireOwner()
        val snapshot = fakeEditorialSnapshot(request.factSubjects, "en")
        val bindings = MotionCompositionBindings(facts = snapshot.facts.associate { it.id to it.kind })
        return when (val decoded = MotionScriptDecoder.decodeVersioned(request.script, bindings = bindings)) {
            is MotionDocumentResult.Composition -> MotionScriptValidationDto(valid = true, scriptHash = decoded.hash)
            is MotionDocumentResult.Failure -> MotionScriptValidationDto(
                valid = false,
                errors = decoded.errors.map { io.tripventory.shared.api.MotionScriptErrorDto(it.path, it.code.name) },
            )
            is MotionDocumentResult.Legacy -> MotionScriptValidationDto(valid = false)
        }
    }

    override suspend fun createEditorialMotionProject(request: CreateEditorialMotionProjectRequestDto): MotionEditorialProjectRevisionDto {
        requireOwner()
        if (rejectCreation) throw ApiCallException(409, "Facts changed")
        val projectId = "00000000-0000-4000-8000-${(nextId++).toString().padStart(12, '0')}"
        val snapshot = fakeEditorialSnapshot(request.factSubjects, "en")
        val rev = MotionEditorialProjectRevisionDto(
            projectId = projectId,
            topicRef = request.topicRef,
            revision = 1,
            currentRevision = 1,
            status = MotionRevisionStatus.CURRENT,
            approved = false,
            createdAt = "2026-12-25T00:00:00Z",
            script = request.script,
            scriptHash = "a".repeat(64),
            facts = MotionFactValidator.canonicalJson(snapshot),
            factsHash = request.approvedFactsHash,
            approvedFactsHash = request.approvedFactsHash,
            factSubjects = request.factSubjects.sorted(),
            timeZonePolicy = "UTC",
            rulesVersion = "rules-2026.12",
            catalogueVersion = "catalogue-2026.12",
            manifestHash = null,
            attributions = fakeEditorialAttributions(request.factSubjects),
        )
        stored[projectId] = mutableListOf(rev)
        return rev
    }

    override suspend fun readEditorialMotionProject(projectId: String): MotionEditorialProjectRevisionDto {
        requireOwner()
        val revision = stored[projectId]?.last() ?: throw ApiCallException(404, "Not found")
        return readStatus?.let { revision.copy(status = it, attributions = emptyList(), manifestHash = null) } ?: revision
    }

    override suspend fun readEditorialMotionRevision(projectId: String, revision: Int): MotionEditorialProjectRevisionDto {
        requireOwner()
        return stored[projectId]?.firstOrNull { it.revision == revision } ?: throw ApiCallException(404, "Not found")
    }

    override suspend fun reviseEditorialMotionProject(
        projectId: String,
        request: ReviseEditorialMotionProjectRequestDto,
    ): MotionEditorialProjectRevisionDto {
        requireOwner()
        val list = stored[projectId] ?: throw ApiCallException(404, "Not found")
        if (request.expectedRevision != list.last().currentRevision) throw ApiCallException(409, "Conflict")
        val nextRev = list.last().currentRevision + 1
        val snapshot = fakeEditorialSnapshot(request.factSubjects, "en")
        val rev = list.last().copy(
            revision = nextRev,
            currentRevision = nextRev,
            approved = false,
            approvedAt = null,
            manifestHash = null,
            script = request.script,
            scriptHash = "b".repeat(64),
            facts = MotionFactValidator.canonicalJson(snapshot),
            factsHash = request.approvedFactsHash,
            approvedFactsHash = request.approvedFactsHash,
            factSubjects = request.factSubjects.sorted(),
            attributions = fakeEditorialAttributions(request.factSubjects),
        )
        list.add(rev)
        return rev
    }

    override suspend fun approveEditorialMotionRevision(
        projectId: String,
        revision: Int,
        request: ApproveEditorialMotionRevisionRequestDto,
    ): MotionEditorialProjectRevisionDto {
        requireOwner()
        val list = stored[projectId] ?: throw ApiCallException(404, "Not found")
        if (readStatus == MotionRevisionStatus.FACTS_CHANGED) throw ApiCallException(409, "Facts changed")
        val idx = list.indexOfLast { it.revision == revision }
        if (idx < 0) throw ApiCallException(404, "Not found")
        val approved = list[idx].copy(
            approved = true,
            approvedAt = "2026-12-25T00:05:00Z",
            manifestHash = "c".repeat(64),
        )
        list[idx] = approved
        return approved
    }

    override suspend fun deleteEditorialMotionProject(projectId: String) {
        requireOwner()
        stored.remove(projectId)
    }

    // Unused TravelDataApi methods for unrelated screens
    override suspend fun countriesProgress(): CountryProgressDto = error("unused")
    override suspend fun updateCountryCategoryPreferences(request: UpdateCountryCategoryPreferencesDto): CountryProgressDto = error("unused")
    override suspend fun searchPlaces(query: String, type: String?): List<PlaceDto> = error("unused")
    override suspend fun previewFlightCsv(csvText: String): CsvImportPreviewDto = error("unused")
    override suspend fun getFlightCsvPreview(batchId: String): CsvImportPreviewDto = error("unused")
    override suspend fun reviewFlightCsv(batchId: String, request: CsvReviewRequestDto): CsvImportPreviewDto = error("unused")
    override suspend fun resetFlightCsvReview(batchId: String): CsvImportPreviewDto = error("unused")
    override suspend fun commitFlightCsv(batchId: String): CsvImportPreviewDto = error("unused")
    override suspend fun topSightsProgress(): TopSightsProgressDto = error("unused")
    override suspend fun listTopSights(): List<SightCatalogItemDto> = error("unused")
    override suspend fun listUnescoSights(): List<SightCatalogItemDto> = error("unused")
    override suspend fun listVisits(): List<VisitEpisodeDto> = error("unused")
    override suspend fun listVisitTimeline(): List<VisitTimelineEntryDto> = error("unused")
    override suspend fun createVisit(request: CreateVisitRequestDto): VisitEpisodeDto = error("unused")
    override suspend fun updateVisit(visitId: String, request: UpdateVisitRequestDto): VisitEpisodeDto = error("unused")
    override suspend fun deleteVisit(visitId: String) = error("unused")
    override suspend fun restoreActivity(activityId: String) = error("unused")
    override suspend fun listTrash(): List<TrashedActivityDto> = error("unused")
    override suspend fun listCollections(): List<CollectionDto> = error("unused")
    override suspend fun createCollection(request: CreateCollectionRequestDto): CollectionDto = error("unused")
    override suspend fun listCollectionMembers(collectionId: String): List<CollectionMemberDto> = error("unused")
    override suspend fun addCollectionMember(collectionId: String, geoEntityId: String) = error("unused")
    override suspend fun removeCollectionMember(collectionId: String, geoEntityId: String) = error("unused")
}
