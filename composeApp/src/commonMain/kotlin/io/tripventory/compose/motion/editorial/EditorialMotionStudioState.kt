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
    var busy by mutableStateOf(false)
        private set
    var denied by mutableStateOf(false)
        private set
    var statusMessage by mutableStateOf<String?>(null)
        private set
    var errorMessage by mutableStateOf<String?>(null)
        private set

    private var pendingRequestId: String? = null

    val hasUnsavedChanges: Boolean
        get() {
            val rev = activeRevision ?: return true
            return rev.script != scriptJson || rev.approvedFactsHash != approvedFactsHash
        }

    val canApproveCurrentRevision: Boolean
        get() {
            val rev = activeRevision ?: return false
            return !denied &&
                !busy &&
                !hasUnsavedChanges &&
                rev.status == MotionRevisionStatus.CURRENT &&
                !rev.approved &&
                rightsConfirmed
        }

    fun selectPreset(preset: EditorialFixturePreset) {
        if (denied) return
        val (h, s, c) = EditorialMotionScriptBuilder.defaultCopy(preset, strings)
        activeRevision = null
        pendingRequestId = null
        topicRef = preset.topicRef
        selectedSubjects = preset.subjects
        headline = h
        subtitle = s
        closing = c
        customScriptMode = false
        resolvedSnapshot = null
        approvedFactsHash = null
        attributions = emptyList()
        excludedFacts = emptyList()
        validation = null
        rightsConfirmed = false
        subjectError = null
        errorMessage = null
        statusMessage = null
        regenerateScript()
    }

    fun startNewProject() = selectPreset(EditorialFixturePreset.BENELUX)

    fun updateTopicRef(next: String) {
        if (denied) return
        topicRef = next
        pendingRequestId = null
        rightsConfirmed = false
        validation = null
        if (!customScriptMode) regenerateScript()
    }

    fun updateFormat(next: MotionFormat) {
        if (denied) return
        format = next
        pendingRequestId = null
        rightsConfirmed = false
        validation = null
        if (!customScriptMode) regenerateScript()
    }

    fun toggleSubject(subject: String) {
        if (denied) return
        val next = if (subject in selectedSubjects) selectedSubjects - subject else selectedSubjects + subject
        selectedSubjects = next
        subjectError = null
        pendingRequestId = null
        rightsConfirmed = false
        validation = null
    }

    fun addCustomSubject(): Boolean {
        if (denied) return false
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
                selectedSubjects = selectedSubjects + trimmed
                subjectDraft = ""
                subjectError = null
                pendingRequestId = null
                rightsConfirmed = false
                validation = null
                true
            }
        }
    }

    fun updateHeadline(next: String) {
        if (denied) return
        headline = next
        onContentEdited()
    }

    fun updateSubtitle(next: String) {
        if (denied) return
        subtitle = next
        onContentEdited()
    }

    fun updateClosing(next: String) {
        if (denied) return
        closing = next
        onContentEdited()
    }

    fun updateCustomScript(next: String) {
        if (denied) return
        customScriptMode = true
        scriptJson = next
        pendingRequestId = null
        rightsConfirmed = false
        validation = null
        statusMessage = null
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
            locale = locale,
            headline = headline,
            subtitle = subtitle,
            closing = closing,
            snapshot = resolvedSnapshot,
            attributions = attributions,
            revision = nextRevision,
            seed = nextRevision.toLong(),
        )
    }

    suspend fun loadProjects(): Boolean = runEditorialCall {
        val response = api.listEditorialMotionProjects()
        projects = response.projects
    }

    suspend fun loadFacts(): Boolean = runEditorialCall {
        val response = api.previewEditorialMotionFacts(
            MotionEditorialFactsRequestDto(subjects = selectedSubjects, locale = locale),
        )
        resolvedSnapshot = response.snapshot
        approvedFactsHash = response.approvedFactsHash
        attributions = response.attributions
        excludedFacts = response.excluded
        validation = null
        rightsConfirmed = false
        if (!customScriptMode) regenerateScript()
    }

    suspend fun validateScript(): Boolean = runEditorialCall {
        if (scriptJson.isBlank()) regenerateScript()
        val result = api.validateEditorialMotionScript(
            ValidateEditorialMotionScriptRequestDto(
                script = scriptJson,
                factSubjects = selectedSubjects,
                approvedFactsHash = approvedFactsHash,
            ),
        )
        validation = result
        statusMessage = if (result.valid) {
            strings.text(UiTextMotion.EDITORIAL_VALID_OK, result.scriptHash?.take(10).orEmpty())
        } else {
            val detail = result.errors.joinToString(", ") { "${it.path}:${it.code}" }.ifBlank { "invalid" }
            strings.text(UiTextMotion.EDITORIAL_VALID_FAILED, detail)
        }
    }

    @OptIn(ExperimentalUuidApi::class)
    suspend fun saveProjectOrRevision(): Boolean = runEditorialCall {
        val hash = approvedFactsHash
        if (hash.isNullOrBlank()) {
            errorMessage = strings.text(UiTextMotion.EDITORIAL_PROVENANCE_EMPTY)
            return@runEditorialCall
        }
        if (scriptJson.isBlank()) regenerateScript()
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
        applyLoadedRevision(saved)
        pendingRequestId = null
        statusMessage = strings.text(UiTextMotion.EDITORIAL_SAVED, saved.revision)
        projects = api.listEditorialMotionProjects().projects
    }

    suspend fun openProject(projectId: String): Boolean = runEditorialCall {
        val loaded = api.readEditorialMotionProject(projectId)
        applyLoadedRevision(loaded)
    }

    suspend fun approveCurrentRevision(): Boolean = runEditorialCall {
        val current = activeRevision ?: return@runEditorialCall
        if (!rightsConfirmed || current.status != MotionRevisionStatus.CURRENT || current.approved) return@runEditorialCall
        val approved = api.approveEditorialMotionRevision(
            projectId = current.projectId,
            revision = current.revision,
            request = ApproveEditorialMotionRevisionRequestDto(
                expectedScriptHash = current.scriptHash,
                approvedFactsHash = current.approvedFactsHash,
            ),
        )
        applyLoadedRevision(approved)
        statusMessage = strings.text(UiTextMotion.EDITORIAL_APPROVED_DONE, approved.revision)
        projects = api.listEditorialMotionProjects().projects
    }

    suspend fun deleteActiveProject(): Boolean = runEditorialCall {
        val current = activeRevision ?: return@runEditorialCall
        api.deleteEditorialMotionProject(current.projectId)
        activeRevision = null
        pendingRequestId = null
        rightsConfirmed = false
        statusMessage = strings.text(UiTextMotion.EDITORIAL_DELETED)
        projects = api.listEditorialMotionProjects().projects
    }

    private fun applyLoadedRevision(rev: MotionEditorialProjectRevisionDto) {
        activeRevision = rev
        topicRef = rev.topicRef
        selectedSubjects = rev.factSubjects.toSet()
        scriptJson = rev.script
        customScriptMode = true
        approvedFactsHash = rev.approvedFactsHash
        attributions = rev.attributions
        excludedFacts = emptyList()
        resolvedSnapshot = runCatching { MotionFactValidator.decodeCanonical(rev.facts) }.getOrNull()
        validation = null
        rightsConfirmed = rev.approved
    }

    /** Clears all editorial project, fact, script and attribution data on denial. */
    fun clearAllProjectData() {
        projects = emptyList()
        activeRevision = null
        pendingRequestId = null
        resolvedSnapshot = null
        approvedFactsHash = null
        attributions = emptyList()
        excludedFacts = emptyList()
        scriptJson = ""
        validation = null
        rightsConfirmed = false
        statusMessage = null
    }

    private suspend fun runEditorialCall(block: suspend () -> Unit): Boolean {
        busy = true
        errorMessage = null
        return try {
            cancellableRunCatching { block() }.fold(
                onSuccess = { true },
                onFailure = { err ->
                    handleFailure(err)
                    false
                },
            )
        } finally {
            busy = false
        }
    }

    private fun handleFailure(err: Throwable) {
        if (err is ApiCallException && (err.statusCode == 401 || err.statusCode == 403)) {
            clearAllProjectData()
            denied = true
            errorMessage = strings.text(UiTextMotion.EDITORIAL_DENIED)
        } else {
            errorMessage = err.message?.takeIf { it.isNotBlank() } ?: strings.text(UiTextMotion.EDITORIAL_ERROR)
        }
    }
}
