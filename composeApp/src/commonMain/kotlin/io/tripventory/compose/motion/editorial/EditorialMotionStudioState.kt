package io.tripventory.compose.motion.editorial

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiLanguages
import io.tripventory.shared.domain.motion.authoring.MotionAuthoringTextPolicy
import io.tripventory.compose.UiTextMotion
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.shared.api.ApproveEditorialMotionRevisionRequestDto
import io.tripventory.shared.api.CreateEditorialMotionProjectRequestDto
import io.tripventory.shared.api.MotionEditorialExcludedFactDto
import io.tripventory.shared.api.MotionEditorialFactAttributionDto
import io.tripventory.shared.api.MotionEditorialFactsRequestDto
import io.tripventory.shared.api.MotionEditorialProjectRevisionDto
import io.tripventory.shared.api.MotionEditorialProjectSummaryDto
import io.tripventory.shared.api.MotionRevisionStatus
import io.tripventory.shared.api.MotionScriptValidationDto
import io.tripventory.shared.api.ReviseEditorialMotionProjectRequestDto
import io.tripventory.shared.api.ValidateEditorialMotionScriptRequestDto
import io.tripventory.shared.domain.motion.MotionFactSnapshot
import io.tripventory.shared.domain.motion.MotionLimits
import io.tripventory.shared.domain.motion.MotionFactValidator
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionPurpose
import io.tripventory.shared.domain.motion.MotionFactSource
import io.tripventory.shared.domain.motion.MotionCompositionBindings
import io.tripventory.shared.domain.motion.MotionDocumentResult
import io.tripventory.shared.domain.motion.MotionNodeContent
import io.tripventory.shared.domain.motion.MotionScriptDecoder
import io.tripventory.shared.domain.motion.MotionTextSpan
import io.tripventory.shared.domain.motion.MotionCanonical
import io.tripventory.compose.motion.composition.MotionCompositionRegistry
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

internal data class StoryBeat(val factId: String, val seconds: Int = 4)

internal fun validStoryCopy(value: String, limit: Int, optional: Boolean = false): Boolean =
    (optional || value.isNotBlank()) && value.length <= limit &&
        MotionAuthoringTextPolicy.isInertPlainText(value) &&
        MotionAuthoringTextPolicy.sanitizeInertMetadata(value, limit) == value

/**
 * Pure state machine for the product-owner-only Editorial Reel Studio (TV-517).
 *
 * Every mutation and read uses the TV-1267 `/api/v1/motion/editorial/projects` routes.
 * On any 401/403 response, all project, fact, script, and attribution data is cleared immediately
 * so a denied response can never display project data.
 */
@Stable
internal class EditorialMotionStudioController(
    private val api: TravelDataApi,
    private val locale: String,
    private val strings: UiStrings,
) {
    var projects by mutableStateOf<List<MotionEditorialProjectSummaryDto>>(emptyList())
        private set
    var activeRevision by mutableStateOf<MotionEditorialProjectRevisionDto?>(null)
        private set
    var topicRef by mutableStateOf(EditorialFixturePreset.BENELUX.topicRef)
        private set
    var format by mutableStateOf(MotionFormat.STORY_9_16)
        private set
    var selectedSubjects by mutableStateOf<Set<String>>(EditorialFixturePreset.BENELUX.subjects)
        private set
    var subjectDraft by mutableStateOf("")
        private set
    fun updateSubjectDraft(next: String) { if (canEdit) subjectDraft = next }
    var subjectError by mutableStateOf<String?>(null)
        private set

    private val initialCopy = EditorialMotionScriptBuilder.defaultCopy(EditorialFixturePreset.BENELUX, strings)
    var headline by mutableStateOf(initialCopy.first)
        private set
    var subtitle by mutableStateOf(initialCopy.second)
        private set
    var closing by mutableStateOf(initialCopy.third)
        private set

    var scriptJson by mutableStateOf("")
        private set
    var customScriptMode by mutableStateOf(false)
        private set
    var importedLegacy by mutableStateOf(false)
        private set
    var resolvedSnapshot by mutableStateOf<MotionFactSnapshot?>(null)
        private set
    var approvedFactsHash by mutableStateOf<String?>(null)
        private set
    var attributions by mutableStateOf<List<MotionEditorialFactAttributionDto>>(emptyList())
        private set
    var excludedFacts by mutableStateOf<List<MotionEditorialExcludedFactDto>>(emptyList())
        private set
    var validation by mutableStateOf<MotionScriptValidationDto?>(null)
        private set
    var rightsConfirmed by mutableStateOf(false)
        private set
    fun confirmRights(next: Boolean) { if (canEdit && !hasUnsavedChanges) rightsConfirmed = next }
    var busy by mutableStateOf(false)
        private set
    var denied by mutableStateOf(false)
        private set
    var statusMessage by mutableStateOf<String?>(null)
        private set
    var errorMessage by mutableStateOf<String?>(null)
        private set

    private var pendingRequestId: String? = null
    private var disposed = false
    private var epoch = 0L
    private var factsSubjects: Set<String>? = null
    var scriptLocale by mutableStateOf(locale)
        private set
    var beats by mutableStateOf(emptyList<StoryBeat>())
        private set
    var conflict by mutableStateOf(false)
        private set
    val copyValid get() = customScriptMode || (validStoryCopy(headline, 120) &&
        validStoryCopy(subtitle, 140, optional = true) && validStoryCopy(closing, 120))

    fun editBeats(next: List<StoryBeat>) {
        val snapshot = resolvedSnapshot ?: return
        if (!canEdit || customScriptMode || next == beats || next.size !in 1..6 ||
            next.distinctBy { it.factId }.size != next.size ||
            next.any { it.factId !in snapshot.factIds || it.seconds !in 4..8 }) return
        beats = next.toList()
        onContentEdited()
    }

    suspend fun localize(code: String): Boolean {
        val target = UiLanguages.supported.singleOrNull { it.code == code } ?: return false
        if (!canEdit || conflict || customScriptMode || code == scriptLocale) return false
        if (!runEditorialCall { token ->
                UiStrings.ensureLoaded(target)
                checkCurrent(token)
            }) return false
        EditorialFixturePreset.entries.find { it.topicRef == topicRef }?.let { preset ->
            val old = EditorialMotionScriptBuilder.defaultCopy(preset, UiStrings(UiLanguages.fromTag(scriptLocale)))
            val translated = EditorialMotionScriptBuilder.defaultCopy(preset, UiStrings(target))
            if (headline == old.first) headline = translated.first
            if (subtitle == old.second) subtitle = translated.second
            if (closing == old.third) closing = translated.third
        }
        scriptLocale = code
        invalidateFacts()
        return loadFacts()
    }

    val canEdit: Boolean get() = !denied && !disposed && !busy
    val hasCurrentFacts: Boolean get() = resolvedSnapshot != null && !approvedFactsHash.isNullOrBlank() && factsSubjects == selectedSubjects
    val canSave: Boolean get() = canEdit && !conflict && copyValid && hasCurrentFacts && scriptJson.isNotBlank() && hasUnsavedChanges && EditorialMotionSubjectPolicy.isValidTopicRef(topicRef)
    private fun invalidateFacts(preserveDraft: Boolean = false) {
        pendingRequestId = null
        statusMessage = null
        resolvedSnapshot = null
        approvedFactsHash = null
        factsSubjects = null
        attributions = emptyList()
        excludedFacts = emptyList()
        validation = null
        rightsConfirmed = false
        if (!preserveDraft && !customScriptMode) regenerateScript()
    }

    val showingStaleRevision: Boolean
        get() {
            val rev = activeRevision ?: return false
            return rev.status != MotionRevisionStatus.CURRENT && rev.script == scriptJson &&
                rev.factSubjects.toSet() == selectedSubjects && resolvedSnapshot == null
        }

    val hasUnsavedChanges: Boolean
        get() {
            val rev = activeRevision ?: return true
            return rev.topicRef != topicRef.trim() || rev.factSubjects.toSet() != selectedSubjects || rev.script != scriptJson || rev.approvedFactsHash != approvedFactsHash
        }

    val canApproveCurrentRevision: Boolean
        get() {
            val rev = activeRevision ?: return false
            return canEdit && !conflict &&
                hasCurrentFacts &&
                !hasUnsavedChanges &&
                rev.status == MotionRevisionStatus.CURRENT &&
                !rev.approved &&
                rightsConfirmed
        }

    fun selectPreset(preset: EditorialFixturePreset) {
        if (!canEdit) return
        val (h, s, c) = EditorialMotionScriptBuilder.defaultCopy(preset, strings)
        activeRevision = null
        pendingRequestId = null
        beats = emptyList()
        conflict = false
        scriptLocale = locale
        format = MotionFormat.STORY_9_16
        subjectDraft = ""
        topicRef = preset.topicRef
        selectedSubjects = preset.subjects
        headline = h
        subtitle = s
        closing = c
        customScriptMode = false
        importedLegacy = false
        invalidateFacts()
        subjectError = null
        errorMessage = null
        statusMessage = null
        regenerateScript()
    }

    fun startNewProject() = selectPreset(EditorialFixturePreset.BENELUX)

    fun updateTopicRef(next: String) {
        if (!canEdit) return
        if (activeRevision != null || next == topicRef) return
        topicRef = next
        pendingRequestId = null
        rightsConfirmed = false
        validation = null
        if (!customScriptMode) regenerateScript()
    }

    fun updateFormat(next: MotionFormat) {
        if (!canEdit) return
        if (customScriptMode || next == format) return
        format = next
        pendingRequestId = null
        rightsConfirmed = false
        validation = null
        if (!customScriptMode) regenerateScript()
    }

    fun toggleSubject(subject: String) {
        if (!canEdit) return
        val next = if (subject in selectedSubjects) selectedSubjects - subject else selectedSubjects + subject
        if (EditorialMotionSubjectPolicy.validate(subject) != EditorialSubjectValidation.VALID) return
        beats = emptyList()
        selectedSubjects = next
        subjectError = null
        pendingRequestId = null
        invalidateFacts()
    }

    fun addCustomSubject(): Boolean {
        if (!canEdit) return false
        val trimmed = subjectDraft.trim()
        return when (EditorialMotionSubjectPolicy.validate(trimmed)) {
            EditorialSubjectValidation.PERSONAL_FORBIDDEN -> {
                subjectError = strings.text(UiTextMotion.EDITORIAL_SUBJECT_PERSONAL_BLOCKED)
                false
            }
            EditorialSubjectValidation.INVALID_FORMAT -> {
                subjectError = strings.text(UiTextMotion.EDITORIAL_SUBJECT_INVALID)
                false
            }
            EditorialSubjectValidation.VALID -> {
                if (trimmed in selectedSubjects) return false
                beats = emptyList()
                selectedSubjects = selectedSubjects + trimmed
                subjectDraft = ""
                subjectError = null
                pendingRequestId = null
                invalidateFacts()
                true
            }
        }
    }

    fun updateHeadline(next: String) {
        if (!canEdit) return
        if (customScriptMode || next == headline) return
        headline = next
        onContentEdited()
    }

    fun updateSubtitle(next: String) {
        if (!canEdit) return
        if (customScriptMode || next == subtitle) return
        subtitle = next
        onContentEdited()
    }

    fun updateClosing(next: String) {
        if (!canEdit) return
        if (customScriptMode || next == closing) return
        closing = next
        onContentEdited()
    }

    fun updateCustomScript(next: String) {
        if (!canEdit) return
        if (next == scriptJson) return
        importedLegacy = false
        updateDraft(next)
    }

    fun importMotionScript(raw: String, tooLarge: Boolean = false): Boolean {
        if (!canEdit) return false
        return when (val inspected = EditorialMotionImport.inspect(raw, tooLarge)) {
            is EditorialImportInspection.Rejected -> {
                importedLegacy = false
                errorMessage = if (inspected.code == "TOO_LARGE") {
                    strings.text(UiTextMotion.EDITORIAL_IMPORT_TOO_LARGE, EditorialMotionImport.MAX_BYTES)
                } else {
                    strings.text(UiTextMotion.EDITORIAL_IMPORT_FAILED, "${inspected.path}:${inspected.code}")
                }
                statusMessage = null
                false
            }
            is EditorialImportInspection.Accepted -> {
                if (activeRevision == null && !inspected.topicRef.isNullOrBlank() &&
                    EditorialMotionSubjectPolicy.isValidTopicRef(inspected.topicRef)
                ) {
                    topicRef = inspected.topicRef
                }
                val nextLocale = inspected.locale?.takeIf { it in MotionLimits.locales }
                val localeChanged = nextLocale != null && nextLocale != scriptLocale
                if (nextLocale != null) scriptLocale = nextLocale
                format = inspected.format
                importedLegacy = inspected.legacy
                updateDraft(inspected.json)
                if (localeChanged) invalidateFacts(preserveDraft = true)
                errorMessage = null
                statusMessage = strings.text(UiTextMotion.EDITORIAL_IMPORT_OK, inspected.hash.take(10))
                true
            }
        }
    }

    fun reportImportFailure(message: String) {
        if (!canEdit) return
        errorMessage = message
    }

    suspend fun dryRunScript(): Boolean {
        if (!canEdit || scriptJson.isBlank()) return false
        return when (val inspected = EditorialMotionImport.inspect(scriptJson)) {
            is EditorialImportInspection.Rejected -> {
                errorMessage = strings.text(UiTextMotion.EDITORIAL_IMPORT_FAILED, "${inspected.path}:${inspected.code}")
                statusMessage = null
                false
            }
            is EditorialImportInspection.Accepted -> {
                importedLegacy = inspected.legacy
                if (inspected.legacy) {
                    statusMessage = strings.text(UiTextMotion.EDITORIAL_IMPORT_V1)
                    errorMessage = null
                    true
                } else if (hasCurrentFacts) {
                    validateScript()
                } else {
                    statusMessage = strings.text(UiTextMotion.EDITORIAL_IMPORT_OK, inspected.hash.take(10))
                    errorMessage = null
                    true
                }
            }
        }
    }

    private fun updateDraft(next: String) {
        customScriptMode = true
        scriptJson = next
        pendingRequestId = null
        rightsConfirmed = false
        validation = null
        statusMessage = null
    }

    /** Replacing arbitrary authored JSON is never an implicit side effect of editing copy. */
    fun convertToTemplate() {
        if (!canEdit || !customScriptMode) return
        val preset = EditorialFixturePreset.entries.find { it.topicRef == topicRef }
        val fallback = preset?.let { EditorialMotionScriptBuilder.defaultCopy(it, UiStrings(UiLanguages.fromTag(scriptLocale))) }
        if (!validStoryCopy(headline, 120)) headline = fallback?.first ?: topicRef
        if (!validStoryCopy(subtitle, 140, optional = true)) subtitle = fallback?.second.orEmpty()
        if (!validStoryCopy(closing, 120)) closing = fallback?.third ?: headline
        onContentEdited()
    }

    private fun onContentEdited() {
        customScriptMode = false
        importedLegacy = false
        pendingRequestId = null
        rightsConfirmed = false
        validation = null
        statusMessage = null
        regenerateScript()
    }

    private fun regenerateScript() {
        val nextRevision = (activeRevision?.currentRevision ?: 0) + 1
        scriptJson = if (copyValid) storyJson(resolvedSnapshot, nextRevision, nextRevision.toLong()) else ""
    }

    // Only the scene builder sees the ordered subset. The approved snapshot and credits stay intact.
    private fun storyJson(snapshot: MotionFactSnapshot?, revision: Int, seed: Long): String {
        val facts = snapshot?.facts.orEmpty().associateBy { it.id }
        val story = EditorialMotionScriptBuilder.buildComposition(
            topicRef = topicRef,
            format = format,
            locale = scriptLocale,
            headline = headline,
            subtitle = subtitle,
            closing = closing,
            snapshot = snapshot?.copy(facts = beats.mapNotNull { facts[it.factId] }),
            attributions = attributions,
            revision = revision,
            seed = seed,
        )
        return MotionCanonical.toCanonicalJson(story.copy(scenes = story.scenes.mapIndexed { index, scene ->
            val beat = beats.getOrNull(index - 1)
            if (snapshot != null && beat != null) scene.copy(frames = beat.seconds * 60) else scene
        }))
    }

    suspend fun loadProjects(): Boolean = runEditorialCall { token ->
        val response = api.listEditorialMotionProjects()
        checkCurrent(token)
        projects = response.projects
    }

    suspend fun loadFacts(): Boolean = runEditorialCall { token ->
        // Reload the authoritative project (or explicitly start a new one) after
        // a conflict; refreshing facts alone cannot reconcile the revision.
        if (conflict || selectedSubjects.isEmpty()) return@runEditorialCall false
        val response = api.previewEditorialMotionFacts(
            MotionEditorialFactsRequestDto(subjects = selectedSubjects, locale = scriptLocale),
        )
        checkCurrent(token)
        if (!verifiedPublicSnapshot(response.snapshot, response.factsHash, response.attributions) ||
            response.snapshot.locale != scriptLocale || response.approvedFactsHash.isBlank()
        ) {
            invalidateFacts()
            errorMessage = strings.text(UiTextMotion.EDITORIAL_PROVENANCE_EMPTY)
            return@runEditorialCall false
        }
        factsSubjects = selectedSubjects
        if (beats.isEmpty() || beats.any { it.factId !in response.snapshot.factIds }) {
            beats = response.snapshot.facts.take(6).map { StoryBeat(it.id) }
        }
        resolvedSnapshot = response.snapshot
        approvedFactsHash = response.approvedFactsHash
        attributions = response.attributions
        excludedFacts = response.excluded
        validation = null
        rightsConfirmed = false
        if (!customScriptMode) regenerateScript()
        Unit
    }

    suspend fun validateScript(): Boolean = runEditorialCall { token ->
        if (!hasCurrentFacts || scriptJson.isBlank()) return@runEditorialCall false
        val result = api.validateEditorialMotionScript(
            ValidateEditorialMotionScriptRequestDto(
                script = scriptJson,
                factSubjects = selectedSubjects,
                approvedFactsHash = approvedFactsHash,
            ),
        )
        checkCurrent(token)
        validation = result
        statusMessage = if (result.valid) {
            strings.text(UiTextMotion.EDITORIAL_VALID_OK, result.scriptHash?.take(10).orEmpty())
        } else {
            val detail = result.errors.joinToString(", ") { "${it.path}:${it.code}" }.ifBlank { "invalid" }
            strings.text(UiTextMotion.EDITORIAL_VALID_FAILED, detail)
        }
        result.valid
    }

    @OptIn(ExperimentalUuidApi::class)
    suspend fun saveProjectOrRevision(): Boolean = runEditorialCall { token ->
        val hash = approvedFactsHash
        if (conflict || !copyValid || !hasCurrentFacts || hash.isNullOrBlank() || scriptJson.isBlank() || !hasUnsavedChanges || !EditorialMotionSubjectPolicy.isValidTopicRef(topicRef)) {
            errorMessage = strings.text(UiTextMotion.EDITORIAL_PROVENANCE_EMPTY)
            return@runEditorialCall false
        }
        val current = activeRevision
        val saved = if (current == null) {
            val reqId = pendingRequestId ?: Uuid.random().toString().also { pendingRequestId = it }
            api.createEditorialMotionProject(
                CreateEditorialMotionProjectRequestDto(
                    requestId = reqId,
                    topicRef = topicRef.trim(),
                    script = scriptJson,
                    factSubjects = selectedSubjects,
                    approvedFactsHash = hash,
                ),
            )
        } else {
            api.reviseEditorialMotionProject(
                projectId = current.projectId,
                request = ReviseEditorialMotionProjectRequestDto(
                    expectedRevision = current.currentRevision,
                    script = scriptJson,
                    factSubjects = selectedSubjects,
                    approvedFactsHash = hash,
                ),
            )
        }
        checkCurrent(token)
        applyLoadedRevision(saved)
        pendingRequestId = null
        statusMessage = strings.text(UiTextMotion.EDITORIAL_SAVED, saved.revision)
        val updated = api.listEditorialMotionProjects().projects
        checkCurrent(token)
        projects = updated
    }

    suspend fun openProject(projectId: String): Boolean = runEditorialCall { token ->
        if (projectId.isBlank()) return@runEditorialCall false
        val loaded = api.readEditorialMotionProject(projectId)
        checkCurrent(token)
        val language = MotionFactValidator.decodeCanonical(loaded.facts).locale
        if (UiLanguages.supported.any { it.code == language }) UiStrings.ensureLoaded(language)
        checkCurrent(token)
        applyLoadedRevision(loaded)
    }

    suspend fun approveCurrentRevision(): Boolean {
        if (!canApproveCurrentRevision) return false
        return runEditorialCall { token ->
            val current = activeRevision ?: return@runEditorialCall false
            if (!hasCurrentFacts || hasUnsavedChanges || !rightsConfirmed || current.status != MotionRevisionStatus.CURRENT || current.approved) return@runEditorialCall false
        val approved = api.approveEditorialMotionRevision(
            projectId = current.projectId,
            revision = current.revision,
            request = ApproveEditorialMotionRevisionRequestDto(
                expectedScriptHash = current.scriptHash,
                approvedFactsHash = current.approvedFactsHash,
            ),
        )
        checkCurrent(token)
        applyLoadedRevision(approved)
        statusMessage = strings.text(UiTextMotion.EDITORIAL_APPROVED_DONE, approved.revision)
        val updated = api.listEditorialMotionProjects().projects
        checkCurrent(token)
        projects = updated
        }
    }

    suspend fun deleteActiveProject(expectedProjectId: String): Boolean = runEditorialCall { token ->
        val current = activeRevision ?: return@runEditorialCall false
        if (current.projectId != expectedProjectId) return@runEditorialCall false
        api.deleteEditorialMotionProject(current.projectId)
        checkCurrent(token)
        clearEditData()
        statusMessage = strings.text(UiTextMotion.EDITORIAL_DELETED)
        val updated = api.listEditorialMotionProjects().projects
        checkCurrent(token)
        projects = updated
    }

    // Undo stages a new draft. The current revision remains the optimistic write barrier.
    suspend fun undoRevision(): Boolean = runEditorialCall { token ->
        val current = activeRevision ?: return@runEditorialCall false
        if (conflict || hasUnsavedChanges || current.revision < 2) return@runEditorialCall false
        val old = api.readEditorialMotionRevision(current.projectId, current.revision - 1)
        checkCurrent(token)
        val snapshot = MotionFactValidator.decodeCanonical(old.facts)
        val fresh = api.previewEditorialMotionFacts(
            MotionEditorialFactsRequestDto(subjects = old.factSubjects.toSet(), locale = snapshot.locale),
        )
        checkCurrent(token)
        if (old.projectId != current.projectId || old.revision != current.revision - 1 ||
            old.topicRef != current.topicRef || fresh.factsHash != old.factsHash ||
            fresh.approvedFactsHash != old.approvedFactsHash ||
            !verifiedPublicSnapshot(fresh.snapshot, fresh.factsHash, fresh.attributions)) {
            errorMessage = strings.text(UiTextMotion.EDITORIAL_PROVENANCE_EMPTY)
            return@runEditorialCall false
        }
        val decoded = MotionScriptDecoder.decodeVersioned(old.script, bindings = MotionCompositionBindings(
            facts = fresh.snapshot.facts.associate { it.id to it.kind },
            assets = MotionCompositionRegistry().assetBindings,
        )) as? MotionDocumentResult.Composition ?: return@runEditorialCall false
        UiStrings.ensureLoaded(fresh.snapshot.locale)
        checkCurrent(token)
        selectedSubjects = old.factSubjects.toSet()
        factsSubjects = selectedSubjects
        resolvedSnapshot = fresh.snapshot
        approvedFactsHash = fresh.approvedFactsHash
        attributions = fresh.attributions
        excludedFacts = fresh.excluded
        val restored = decoded.script.copy(revision = current.currentRevision + 1)
        updateDraft(MotionCanonical.toCanonicalJson(restored))
        readStory(restored, fresh.snapshot)
    }

    private fun applyLoadedRevision(rev: MotionEditorialProjectRevisionDto) {
        conflict = false
        statusMessage = null
        activeRevision = rev
        topicRef = rev.topicRef
        selectedSubjects = rev.factSubjects.toSet()
        scriptJson = rev.script
        customScriptMode = true
        importedLegacy = false
        val snapshot = runCatching { MotionFactValidator.decodeCanonical(rev.facts) }.getOrNull()
            ?.takeIf { it.purpose == MotionPurpose.EDITORIAL_PUBLIC &&
                it.facts.all { fact -> fact.provenance.source == MotionFactSource.PUBLIC_CATALOGUE } &&
                MotionFactValidator.validate(it).isEmpty() && MotionFactValidator.hash(it) == rev.factsHash
            }
        val currentSnapshot = snapshot?.takeIf {
            rev.status == MotionRevisionStatus.CURRENT &&
                verifiedPublicSnapshot(it, rev.factsHash, rev.attributions) &&
                rev.approvedFactsHash.isNotBlank()
        }
        // Historical facts/scripts are retained in the immutable revision only. Never present old
        // or revoked rights as current preview bindings; a fresh facts request is mandatory.
        resolvedSnapshot = currentSnapshot
        approvedFactsHash = rev.approvedFactsHash.takeIf { currentSnapshot != null }
        attributions = if (currentSnapshot != null) rev.attributions else emptyList()
        excludedFacts = emptyList()
        validation = null
        factsSubjects = if (currentSnapshot != null) selectedSubjects else null
        subjectDraft = ""
        rightsConfirmed = currentSnapshot != null && rev.approved
        val decoded = snapshot?.let {
            MotionScriptDecoder.decodeVersioned(rev.script, bindings = MotionCompositionBindings(
                facts = it.facts.associate { fact -> fact.id to fact.kind },
                assets = MotionCompositionRegistry().assetBindings,
            ))
        } as? MotionDocumentResult.Composition
        headline = ""
        subtitle = ""
        closing = ""
        beats = snapshot?.facts.orEmpty().take(6).map { StoryBeat(it.id) }
        if (decoded != null && snapshot != null) readStory(decoded.script, snapshot)
    }

    private fun readStory(composition: io.tripventory.shared.domain.motion.MotionComposition, snapshot: MotionFactSnapshot) {
        format = composition.format
        scriptLocale = composition.locale
        fun editorialText(id: String): String = composition.scenes.flatMap { it.nodes }
            .find { it.id == id }?.content.let { it as? MotionNodeContent.Text }
            ?.spans?.singleOrNull().let { it as? MotionTextSpan.Editorial }?.text.orEmpty()
        headline = editorialText("hook_title")
        subtitle = editorialText("hook_sub")
        closing = editorialText("end_title")
        val ordered = composition.scenes.drop(1).dropLast(1).mapNotNull { scene ->
            val span = scene.nodes.flatMap { (it.content as? MotionNodeContent.Text)?.spans.orEmpty() }
                .filterIsInstance<MotionTextSpan.Fact>().singleOrNull() ?: return@mapNotNull null
            StoryBeat(span.factId, scene.frames / 60)
        }
        beats = snapshot.facts.take(6).map { StoryBeat(it.id) }
        if (ordered.size in 1..6 && ordered.distinctBy { it.factId }.size == ordered.size &&
            ordered.all { it.seconds in 4..8 && it.factId in snapshot.factIds }) {
            beats = ordered
        }
        customScriptMode = storyJson(snapshot, composition.revision, composition.seed) != MotionCanonical.toCanonicalJson(composition)
    }

    private fun verifiedPublicSnapshot(
        snapshot: MotionFactSnapshot,
        factsHash: String,
        rights: List<MotionEditorialFactAttributionDto>,
    ): Boolean = snapshot.purpose == MotionPurpose.EDITORIAL_PUBLIC &&
        snapshot.facts.all { it.provenance.source == MotionFactSource.PUBLIC_CATALOGUE } &&
        MotionFactValidator.validate(snapshot).isEmpty() && MotionFactValidator.hash(snapshot) == factsHash &&
        rights.map { it.factId }.let { ids -> ids.size == ids.toSet().size && ids.toSet() == snapshot.factIds }

    private fun clearEditData() {
        topicRef = ""
        format = MotionFormat.STORY_9_16
        selectedSubjects = emptySet()
        subjectDraft = ""
        subjectError = null
        headline = ""
        subtitle = ""
        closing = ""
        customScriptMode = false
        beats = emptyList()
        conflict = false
        scriptLocale = locale
        activeRevision = null
        pendingRequestId = null
        resolvedSnapshot = null
        approvedFactsHash = null
        factsSubjects = null
        attributions = emptyList()
        excludedFacts = emptyList()
        scriptJson = ""
        importedLegacy = false
        validation = null
        rightsConfirmed = false
        statusMessage = null
        errorMessage = null
    }

    /** Invalidate pending responses before clearing all private state on loss of the composition. */
    fun dispose() {
        disposed = true
        epoch++
        projects = emptyList()
        clearEditData()
        busy = false
    }

    private fun checkCurrent(token: Long) {
        if (disposed || denied || token != epoch) error("Editorial session invalidated")
    }

    private suspend fun runEditorialCall(block: suspend (Long) -> Any?): Boolean {
        if (!canEdit) return false
        val token = epoch
        busy = true
        errorMessage = null
        return try {
            cancellableRunCatching { block(token) }.fold(
                onSuccess = { it != false && token == epoch && !disposed && !denied },
                onFailure = { err ->
                    if (token == epoch && !disposed) handleFailure(err)
                    false
                },
            )
        } finally {
            if (token == epoch) busy = false
        }
    }

    private suspend fun handleFailure(err: Throwable) {
        if (err is ApiCallException && (err.statusCode == 401 || err.statusCode == 403)) {
            epoch++
            projects = emptyList()
            clearEditData()
            busy = false
            denied = true
            errorMessage = strings.text(UiTextMotion.EDITORIAL_DENIED)
        } else {
            if (err is ApiCallException && err.statusCode == 409) {
                // A 409 may signal changed rights, a newer revision or a quota.
                // Keep the draft but never reuse its validation or rights.
                invalidateFacts(preserveDraft = true)
                val current = activeRevision
                if (current != null) {
                    val token = epoch
                    val latest = cancellableRunCatching { api.readEditorialMotionProject(current.projectId) }
                    if (token != epoch || disposed) return
                    val failure = latest.exceptionOrNull()
                    if (failure is ApiCallException && failure.statusCode in setOf(401, 403)) {
                        handleFailure(failure)
                        return
                    }
                    val project = latest.getOrNull()
                    if (project == null || project.currentRevision != current.currentRevision ||
                        project.status != MotionRevisionStatus.CURRENT ||
                        project.approvedFactsHash != current.approvedFactsHash) {
                        conflict = true
                        errorMessage = strings.text(UiTextMotion.EDITORIAL_CONFLICT)
                        return
                    }
                }
            }
            errorMessage = err.message?.takeIf { it.isNotBlank() } ?: strings.text(UiTextMotion.EDITORIAL_ERROR)
        }
    }
}
