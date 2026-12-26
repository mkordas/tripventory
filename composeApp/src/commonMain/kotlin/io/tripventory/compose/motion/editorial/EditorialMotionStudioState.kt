package io.tripventory.compose.motion.editorial

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiStrings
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
    private var scriptLocale = locale
    val canEdit: Boolean get() = !denied && !disposed && !busy
    val hasCurrentFacts: Boolean get() = resolvedSnapshot != null && !approvedFactsHash.isNullOrBlank() && factsSubjects == selectedSubjects
    val canSave: Boolean get() = canEdit && hasCurrentFacts && scriptJson.isNotBlank() && hasUnsavedChanges && EditorialMotionSubjectPolicy.isValidTopicRef(topicRef)
    private fun invalidateFacts() {
        resolvedSnapshot = null
        approvedFactsHash = null
        factsSubjects = null
        attributions = emptyList()
        excludedFacts = emptyList()
        validation = null
        rightsConfirmed = false
        if (!customScriptMode) regenerateScript()
    }

    val hasUnsavedChanges: Boolean
        get() {
            val rev = activeRevision ?: return true
            return rev.topicRef != topicRef.trim() || rev.factSubjects.toSet() != selectedSubjects || rev.script != scriptJson || rev.approvedFactsHash != approvedFactsHash
        }

    val canApproveCurrentRevision: Boolean
        get() {
            val rev = activeRevision ?: return false
            return canEdit &&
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
        scriptLocale = locale
        format = MotionFormat.STORY_9_16
        subjectDraft = ""
        topicRef = preset.topicRef
        selectedSubjects = preset.subjects
        headline = h
        subtitle = s
        closing = c
        customScriptMode = false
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
        onContentEdited()
    }

    private fun onContentEdited() {
        customScriptMode = false
        pendingRequestId = null
        rightsConfirmed = false
        validation = null
        statusMessage = null
        regenerateScript()
    }

    private fun regenerateScript() {
        val nextRevision = (activeRevision?.currentRevision ?: 0) + 1
        scriptJson = EditorialMotionScriptBuilder.buildCanonicalJson(
            topicRef = topicRef,
            format = format,
            locale = scriptLocale,
            headline = headline,
            subtitle = subtitle,
            closing = closing,
            snapshot = resolvedSnapshot,
            attributions = attributions,
            revision = nextRevision,
            seed = nextRevision.toLong(),
        )
    }

    suspend fun loadProjects(): Boolean = runEditorialCall { token ->
        val response = api.listEditorialMotionProjects()
        checkCurrent(token)
        projects = response.projects
    }

    suspend fun loadFacts(): Boolean = runEditorialCall { token ->
        if (selectedSubjects.isEmpty()) return@runEditorialCall false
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
        if (!hasCurrentFacts || hash.isNullOrBlank() || scriptJson.isBlank() || !hasUnsavedChanges || !EditorialMotionSubjectPolicy.isValidTopicRef(topicRef)) {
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

    private fun applyLoadedRevision(rev: MotionEditorialProjectRevisionDto) {
        activeRevision = rev
        topicRef = rev.topicRef
        selectedSubjects = rev.factSubjects.toSet()
        scriptJson = rev.script
        customScriptMode = true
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
        if (decoded != null) {
            val composition = decoded.script
            format = composition.format
            scriptLocale = composition.locale
            fun editorialText(id: String): String = composition.scenes.flatMap { it.nodes }
                .find { it.id == id }?.content.let { it as? MotionNodeContent.Text }
                ?.spans?.singleOrNull().let { it as? MotionTextSpan.Editorial }?.text.orEmpty()
            headline = editorialText("hook_title")
            subtitle = editorialText("hook_sub")
            closing = editorialText("end_title")
            val rebuilt = EditorialMotionScriptBuilder.buildCanonicalJson(
                topicRef, format, scriptLocale, headline, subtitle, closing, snapshot, attributions,
                composition.revision, composition.seed,
            )
            customScriptMode = rebuilt != MotionCanonical.toCanonicalJson(composition)
        }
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
        scriptLocale = locale
        activeRevision = null
        pendingRequestId = null
        resolvedSnapshot = null
        approvedFactsHash = null
        factsSubjects = null
        attributions = emptyList()
        excludedFacts = emptyList()
        scriptJson = ""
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

    private fun handleFailure(err: Throwable) {
        if (err is ApiCallException && (err.statusCode == 401 || err.statusCode == 403)) {
            epoch++
            projects = emptyList()
            clearEditData()
            busy = false
            denied = true
            errorMessage = strings.text(UiTextMotion.EDITORIAL_DENIED)
        } else {
            errorMessage = err.message?.takeIf { it.isNotBlank() } ?: strings.text(UiTextMotion.EDITORIAL_ERROR)
        }
    }
}
