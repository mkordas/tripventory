package io.tripventory.compose.motion.editorial

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.size
import androidx.compose.ui.platform.LocalFocusManager
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiTextMotion
import io.tripventory.compose.UiTextWrapped
import io.tripventory.compose.motion.MotionCompositionPlayer
import io.tripventory.compose.motion.collectorFontFamily
import io.tripventory.compose.motion.scenes.MotionSceneEnvironment
import io.tripventory.compose.motion.scenes.MotionSceneText
import io.tripventory.compose.wrapped.WrappedChip
import io.tripventory.compose.wrapped.WrappedFilterCard
import io.tripventory.compose.wrapped.WrappedFilterGroup
import io.tripventory.shared.api.MotionEditorialFactAttributionDto
import io.tripventory.shared.api.MotionRevisionStatus
import io.tripventory.shared.domain.motion.MotionFormat
import kotlinx.coroutines.launch

/**
 * Product-owner-only desktop Editorial Reel Studio (TV-517, OD-20).
 *
 * Deliberately takes no private travel history ([WrappedInput]) and talks exclusively to the
 * TV-1267 `/api/v1/motion/editorial/projects` routes. Local vector playback runs at 60 fps
 * via [MotionCompositionPlayer] with zero video codec, provider, or publish dependency.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditorialMotionStudioPanel(
    api: TravelDataApi,
    accountNamespace: String,
    onAccessDenied: () -> Unit = {},
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val locale = strings.language.code
    val scope = rememberCoroutineScope()
    val controller = remember(api, accountNamespace, locale) {
        EditorialMotionStudioController(api, locale, strings)
    }
    var scriptEditorExpanded by remember(controller) { mutableStateOf(false) }
    var deleteConfirmation by remember(controller) { mutableStateOf<Pair<String, String>?>(null) }
    var templateConfirmation by remember(controller) { mutableStateOf(false) }
    DisposableEffect(controller) { onDispose { controller.dispose() } }
    if (!controller.denied) {
        deleteConfirmation?.let { (id, topic) ->
            DisableSelection {
                AlertDialog(
                    onDismissRequest = { deleteConfirmation = null },
                    modifier = Modifier.testTag("editorial-delete-dialog"),
                    title = { Text(strings.text(UiTextMotion.EDITORIAL_DELETE)) },
                    text = { Text(strings.text("motion.editorial.delete_confirm", topic)) },
                    confirmButton = {
                        TextButton(
                            onClick = { deleteConfirmation = null; scope.launch { controller.deleteActiveProject(id) } },
                            enabled = controller.canEdit,
                            modifier = Modifier.testTag("editorial-delete-confirm"),
                        ) { Text(strings.text(UiTextMotion.EDITORIAL_DELETE)) }
                    },
                    dismissButton = {
                        TextButton(
                            onClick = { deleteConfirmation = null },
                            modifier = Modifier.testTag("editorial-delete-cancel"),
                        ) { Text(strings.text("motion.editorial.cancel")) }
                    },
                )
            }
        }
        if (templateConfirmation) {
            DisableSelection {
                AlertDialog(
                    onDismissRequest = { templateConfirmation = false },
                    modifier = Modifier.testTag("editorial-template-dialog"),
                    title = { Text(strings.text("motion.editorial.convert_template")) },
                    text = { Text(strings.text("motion.editorial.convert_confirm")) },
                    confirmButton = {
                        TextButton(
                            onClick = { templateConfirmation = false; controller.convertToTemplate() },
                            enabled = controller.canEdit,
                            modifier = Modifier.testTag("editorial-template-confirm"),
                        ) { Text(strings.text("motion.editorial.convert_template")) }
                    },
                    dismissButton = {
                        TextButton(
                            onClick = { templateConfirmation = false },
                            modifier = Modifier.testTag("editorial-template-cancel"),
                        ) { Text(strings.text("motion.editorial.cancel")) }
                    },
                )
            }
        }
    }

    LaunchedEffect(controller) {
        controller.loadProjects()
    }
    LaunchedEffect(controller.denied) {
        if (controller.denied) {
            deleteConfirmation = null
            templateConfirmation = false
            scriptEditorExpanded = false
            onAccessDenied()
        }
    }

    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val windowHeight = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }
    val authoringHeight = (windowHeight - 230.dp).coerceIn(280.dp, 760.dp)
    val authoringScroll = rememberScrollState()
    // Once facts are loaded, the workspace starts with the actual editable scenes.
    // Switching to another project reveals its storyboard without changing the saved revision.
    val storyboardFirst = controller.hasCurrentFacts && !controller.customScriptMode
    LaunchedEffect(controller, storyboardFirst, controller.activeRevision?.projectId) {
        if (storyboardFirst) authoringScroll.scrollTo(0)
    }
    // Leave room for the controls below the aspect-ratio-preserving preview on desktop.
    val previewHeight = (windowHeight - 470.dp).coerceIn(180.dp, 420.dp)
    val fonts = collectorFontFamily()
    val filmStrings = remember(controller.scriptLocale) { UiStrings(UiLanguages.fromTag(controller.scriptLocale)) }
    val env = remember(filmStrings, measurer, density, direction, fonts) {
        MotionSceneEnvironment(
            text = MotionSceneText { key, _ -> filmStrings.text(key).takeUnless { it == key } },
            measurer = measurer,
            density = density,
            fonts = fonts,
            direction = direction,
            studioLayout = true,
        )
    }
    val preview = remember(controller.scriptJson, controller.resolvedSnapshot, env) {
        EditorialMotionPreviewBuilder.prepare(controller.scriptJson, controller.resolvedSnapshot, env)
    }

    @Composable
    fun RevisionControls() {
        controller.activeRevision?.let { rev ->
            if (controller.conflict) {
                Text(strings.text(UiTextMotion.EDITORIAL_CONFLICT), color = MaterialTheme.colorScheme.error)
            } else if (controller.showingStaleRevision || !controller.hasUnsavedChanges) {
                EditorialRevisionStatusBanner(rev)
                if (rev.revision > 1 && !controller.hasUnsavedChanges) {
                    OutlinedButton(
                        onClick = {
                            focus.clearFocus(force = true)
                            scope.launch { controller.undoRevision() }
                        },
                        enabled = controller.canEdit,
                        modifier = Modifier.testTag("editorial-undo"),
                    ) { Text(strings.text(UiTextMotion.EDITORIAL_UNDO, rev.revision - 1)) }
                }
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth().testTag("editorial-studio"),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (controller.denied) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                modifier = Modifier.fillMaxWidth().testTag("editorial-denied"),
            ) {
                Text(
                    strings.text(UiTextMotion.EDITORIAL_DENIED),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(16.dp),
                )
            }
            return@Column
        }

        // Studio header toolbar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    strings.text(UiTextMotion.EDITORIAL_TITLE),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    strings.text(UiTextMotion.EDITORIAL_SUBTITLE),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = { controller.startNewProject() },
                    enabled = !controller.busy,
                    modifier = Modifier.testTag("editorial-new-project"),
                ) { Text(strings.text(UiTextMotion.EDITORIAL_NEW)) }
                TextButton(
                    onClick = { scope.launch { controller.loadProjects() } },
                    enabled = !controller.busy,
                    modifier = Modifier.testTag("editorial-refresh"),
                ) { Text(strings.text(UiTextMotion.EDITORIAL_REFRESH)) }
            }
        }

        controller.errorMessage?.let { msg ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth().testTag("editorial-error").semantics { liveRegion = LiveRegionMode.Polite },
            ) {
                Text(
                    msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }

        controller.statusMessage?.let { msg ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth().testTag("editorial-status").semantics { liveRegion = LiveRegionMode.Polite },
            ) {
                Text(
                    msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }

        // Two-column desktop workspace: authoring + provenance left, live vector preview right
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(
                modifier = Modifier.weight(1.15f).heightIn(max = authoringHeight).verticalScroll(authoringScroll).testTag("editorial-authoring-scroll"),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // The ready storyboard is the work surface; project/source setup stays available below.
                if (storyboardFirst) {
                    WrappedFilterCard(Modifier.testTag("editorial-storyboard-card")) {
                        RevisionControls()
                        Storyboard(controller)
                    }
                }

                // 1. Saved editorial projects
                WrappedFilterCard(Modifier.testTag("editorial-projects-card")) {
                    WrappedFilterGroup(
                        label = strings.text(UiTextMotion.EDITORIAL_PROJECTS),
                        badge = controller.projects.size.toString(),
                        active = controller.projects.isNotEmpty(),
                    ) {
                        if (controller.projects.isEmpty()) {
                            Text(
                                strings.text(UiTextMotion.EDITORIAL_PROJECTS_EMPTY),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("editorial-projects-empty"),
                            )
                        } else {
                            controller.projects.forEach { summary ->
                                val statusText = strings.text(
                                    if (summary.approved) UiTextMotion.EDITORIAL_STATUS_APPROVED else UiTextMotion.EDITORIAL_STATUS_UNAPPROVED,
                                    summary.currentRevision,
                                )
                                WrappedChip(
                                    label = "${summary.topicRef} · $statusText",
                                    icon = StatIcons.Public,
                                    selected = controller.activeRevision?.projectId == summary.projectId,
                                    tag = "editorial-project-${summary.projectId}",
                                    enabled = !controller.busy,
                                ) {
                                    scope.launch { controller.openProject(summary.projectId) }
                                }
                            }
                        }
                    }
                    if (controller.activeRevision != null) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(
                                onClick = { controller.activeRevision?.let { deleteConfirmation = it.projectId to it.topicRef } },
                                enabled = !controller.busy,
                                modifier = Modifier.testTag("editorial-delete-project"),
                            ) { Text(strings.text(UiTextMotion.EDITORIAL_DELETE)) }
                        }
                    }
                }

                // 2. Sourced public fixtures, arbitrary topic & approved public subjects
                WrappedFilterCard(Modifier.testTag("editorial-topic-card")) {
                    WrappedFilterGroup(strings.text(UiTextMotion.EDITORIAL_PRESETS)) {
                        EditorialFixturePreset.entries.forEach { preset ->
                            val tag = if (preset == EditorialFixturePreset.BENELUX) "editorial-preset-benelux" else "editorial-preset-airports"
                            WrappedChip(
                                label = strings.text(preset.labelKey),
                                icon = StatIcons.Explore,
                                selected = controller.topicRef == preset.topicRef && controller.selectedSubjects == preset.subjects,
                                tag = tag,
                                enabled = !controller.busy,
                            ) {
                                controller.selectPreset(preset)
                                scope.launch { controller.loadFacts() }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = controller.topicRef,
                            onValueChange = { controller.updateTopicRef(it) },
                            singleLine = true,
                            enabled = controller.canEdit && controller.activeRevision == null,
                            label = { Text(strings.text(UiTextMotion.EDITORIAL_TOPIC_LABEL)) },
                            modifier = Modifier.weight(1f).testTag("editorial-topic-ref"),
                        )
                    }

                    WrappedFilterGroup(strings.text(UiTextWrapped.GROUP_FORMAT)) {
                        WrappedChip(
                            label = strings.text(UiTextWrapped.FORMAT_STORY),
                            icon = StatIcons.Straighten,
                            selected = controller.format == MotionFormat.STORY_9_16,
                            tag = "editorial-format-story",
                            enabled = controller.canEdit && !controller.customScriptMode,
                        ) { controller.updateFormat(MotionFormat.STORY_9_16) }
                        WrappedChip(
                            label = strings.text(UiTextWrapped.FORMAT_PORTRAIT),
                            icon = StatIcons.Explore,
                            selected = controller.format == MotionFormat.PORTRAIT_4_5,
                            tag = "editorial-format-portrait",
                            enabled = controller.canEdit && !controller.customScriptMode,
                        ) { controller.updateFormat(MotionFormat.PORTRAIT_4_5) }
                    }

                    val allSubjectChips = remember(controller.selectedSubjects) {
                        (EditorialFixturePreset.knownPublicSubjects + controller.selectedSubjects).distinct()
                    }
                    WrappedFilterGroup(
                        label = strings.text(UiTextMotion.EDITORIAL_SUBJECTS),
                        badge = controller.selectedSubjects.size.toString(),
                        active = controller.selectedSubjects.isNotEmpty(),
                    ) {
                        allSubjectChips.forEach { subject ->
                            WrappedChip(
                                label = when (subject) {
                                    "set:benelux" -> "Benelux · $subject"
                                    "airport:ZUDC" -> "Daocheng Yading · $subject"
                                    "airport:SLLP" -> "El Alto · $subject"
                                    else -> subject
                                },
                                icon = StatIcons.Public,
                                selected = subject in controller.selectedSubjects,
                                tag = "editorial-subject-${subject.replace(':', '-')}",
                                enabled = !controller.busy,
                            ) { controller.toggleSubject(subject) }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = controller.subjectDraft,
                            onValueChange = controller::updateSubjectDraft,
                            singleLine = true,
                            enabled = !controller.busy,
                            label = { Text(strings.text(UiTextMotion.EDITORIAL_SUBJECT_ADD_LABEL)) },
                            modifier = Modifier.weight(1f).testTag("editorial-subject-input"),
                        )
                        OutlinedButton(
                            onClick = { controller.addCustomSubject() },
                            enabled = !controller.busy && controller.subjectDraft.isNotBlank(),
                            modifier = Modifier.testTag("editorial-subject-add"),
                        ) { Text(strings.text(UiTextMotion.EDITORIAL_SUBJECT_ADD)) }
                    }

                    controller.subjectError?.let { err ->
                        Text(
                            err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.testTag("editorial-subject-error"),
                        )
                    }

                    Button(
                        onClick = { scope.launch { controller.loadFacts() } },
                        enabled = !controller.busy && !controller.conflict && controller.selectedSubjects.isNotEmpty(),
                        modifier = Modifier.testTag("editorial-load-facts"),
                    ) { Text(strings.text(UiTextMotion.EDITORIAL_LOAD_FACTS)) }
                }

                // 3. Authored story copy, script JSON disclosure, validate & save
                WrappedFilterCard(Modifier.testTag("editorial-story-card")) {
                    Text(
                        strings.text(UiTextMotion.EDITORIAL_STORY),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    EditorialMotionImportPanel(controller)
                    if (!controller.customScriptMode) {
                        if (!storyboardFirst) Storyboard(controller)
                        StoryCopy(controller.headline, 120, UiTextMotion.EDITORIAL_HEADLINE, "headline", controller.canEdit, controller::updateHeadline)
                        StoryCopy(controller.subtitle, 140, UiTextMotion.EDITORIAL_SUBHEADING, "subtitle", controller.canEdit, controller::updateSubtitle)
                        StoryCopy(controller.closing, 120, UiTextMotion.EDITORIAL_CLOSING, "closing", controller.canEdit, controller::updateClosing)
                    }
                    if (controller.customScriptMode) {
                        OutlinedButton(
                            onClick = { templateConfirmation = true },
                            enabled = controller.canEdit,
                            modifier = Modifier.testTag("editorial-template-convert"),
                        ) {
                            Text(strings.text("motion.editorial.convert_template"))
                        }
                    }
                    TextButton(
                        onClick = { scriptEditorExpanded = !scriptEditorExpanded },
                        modifier = Modifier.testTag("editorial-script-toggle"),
                    ) {
                        Text(
                            strings.text(
                                if (scriptEditorExpanded) UiTextMotion.EDITORIAL_SCRIPT_HIDE
                                else UiTextMotion.EDITORIAL_SCRIPT_SHOW,
                            ),
                        )
                    }

                    if (scriptEditorExpanded) {
                        OutlinedTextField(
                            value = controller.scriptJson,
                            onValueChange = { controller.updateCustomScript(it) },
                            minLines = 6,
                            maxLines = 12,
                            enabled = !controller.busy,
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.fillMaxWidth().testTag("editorial-script-json"),
                        )
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { scope.launch { controller.validateScript() } },
                            enabled = controller.canEdit && controller.hasCurrentFacts && controller.copyValid,
                            modifier = Modifier.testTag("editorial-validate"),
                        ) { Text(strings.text(UiTextMotion.EDITORIAL_VALIDATE)) }

                        Button(
                            onClick = { scope.launch { controller.saveProjectOrRevision() } },
                            enabled = controller.canSave,
                            modifier = Modifier.testTag("editorial-save"),
                        ) {
                            Text(
                                strings.text(
                                    if (controller.activeRevision == null) UiTextMotion.EDITORIAL_SAVE_NEW
                                    else UiTextMotion.EDITORIAL_SAVE_REVISION,
                                ),
                            )
                        }
                    }

                    if (!storyboardFirst) RevisionControls()
                }

                // 4. Source & rights provenance + explicit owner approval
                WrappedFilterCard(Modifier.testTag("editorial-provenance")) {
                    Text(
                        strings.text(UiTextMotion.EDITORIAL_PROVENANCE),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (controller.attributions.isEmpty() && controller.excludedFacts.isEmpty()) {
                        Text(
                            strings.text(UiTextMotion.EDITORIAL_PROVENANCE_EMPTY),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("editorial-provenance-empty"),
                        )
                    } else {
                        val factLabels = remember(controller.resolvedSnapshot) {
                            controller.resolvedSnapshot?.facts.orEmpty().associate { it.id to it.label.orEmpty() }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            controller.attributions.forEach { attr ->
                                EditorialAttributionCard(attr, factLabel = factLabels[attr.factId].orEmpty())
                            }
                        }
                        if (controller.excludedFacts.isNotEmpty()) {
                            Column(
                                modifier = Modifier.fillMaxWidth().testTag("editorial-excluded-facts"),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    strings.text(UiTextMotion.EDITORIAL_EXCLUDED),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                controller.excludedFacts.forEach { ex ->
                                    Text(
                                        "${ex.subject} · ${ex.attribute} (${ex.reason})",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    val rev = controller.activeRevision
                    if (!controller.conflict && !controller.hasUnsavedChanges && rev != null && rev.status == MotionRevisionStatus.CURRENT && !rev.approved) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Checkbox(
                                checked = controller.rightsConfirmed,
                                onCheckedChange = controller::confirmRights,
                                enabled = !controller.busy && !controller.hasUnsavedChanges,
                                modifier = Modifier.testTag("editorial-rights-confirm"),
                            )
                            Text(
                                strings.text(UiTextMotion.EDITORIAL_RIGHTS_CONFIRM),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Button(
                            onClick = {
                                focus.clearFocus(force = true)
                                scope.launch { controller.approveCurrentRevision() }
                            },
                            enabled = controller.canApproveCurrentRevision,
                            modifier = Modifier.testTag("editorial-approve"),
                        ) { Text(strings.text(UiTextMotion.EDITORIAL_APPROVE)) }
                    }
                }
            }

            // Right column: Live 60 fps local vector playback (codec-independent)
            Column(
                modifier = Modifier.weight(0.85f).widthIn(min = 320.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                WrappedFilterCard(Modifier.testTag("editorial-preview-card")) {
                    if (controller.hasUnsavedChanges && !controller.showingStaleRevision && !controller.conflict) {
                        Text(
                            strings.text(UiTextMotion.EDITORIAL_DRAFT, (controller.activeRevision?.currentRevision ?: 0) + 1),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (!controller.copyValid) {
                        Text(strings.text(UiTextMotion.EDITORIAL_FIX), color = MaterialTheme.colorScheme.error)
                    } else when (preview) {
                        is EditorialPreviewPreparation.Ready -> {
                            MotionCompositionPlayer(
                                renderer = preview.preparation.renderer,
                                accountNamespace = accountNamespace,
                                showNoExportNote = false,
                                previewHeightLimit = previewHeight,
                            )
                        }
                        is EditorialPreviewPreparation.LegacyReady -> {
                            EditorialMotionLegacyPlayer(
                                preparation = preview,
                                previewHeightLimit = previewHeight,
                            )
                        }
                        is EditorialPreviewPreparation.NeedsFacts -> {
                            Text(
                                strings.text(UiTextMotion.EDITORIAL_PREVIEW_EMPTY),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 24.dp).testTag("editorial-preview-empty"),
                            )
                        }
                        is EditorialPreviewPreparation.Invalid -> {
                            Text(
                                preview.detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(vertical = 16.dp).testTag("editorial-preview-invalid"),
                            )
                        }
                    }
                    Text(
                        strings.text(UiTextMotion.EDITORIAL_PREVIEW_NOTE),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("editorial-preview-note"),
                    )
                }
            }
        }
    }
}

@Composable
private fun EditorialRevisionStatusBanner(rev: io.tripventory.shared.api.MotionEditorialProjectRevisionDto) {
    val strings = LocalUiStrings.current
    val primaryStatus = when {
        rev.status == MotionRevisionStatus.FACTS_CHANGED -> strings.text(UiTextMotion.EDITORIAL_STATUS_FACTS_CHANGED)
        rev.status == MotionRevisionStatus.RULES_CHANGED -> strings.text(UiTextMotion.EDITORIAL_STATUS_RULES_CHANGED)
        rev.status == MotionRevisionStatus.SUPERSEDED -> strings.text(UiTextMotion.EDITORIAL_STATUS_SUPERSEDED)
        rev.approved -> strings.text(UiTextMotion.EDITORIAL_STATUS_APPROVED, rev.revision)
        else -> strings.text(UiTextMotion.EDITORIAL_STATUS_UNAPPROVED, rev.revision)
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (rev.approved && rev.status == MotionRevisionStatus.CURRENT) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
        modifier = Modifier.fillMaxWidth().testTag("editorial-revision-status"),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                primaryStatus,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (rev.approved && rev.status == MotionRevisionStatus.CURRENT) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            rev.manifestHash?.let { hash ->
                Text(
                    strings.text(UiTextMotion.EDITORIAL_MANIFEST_READY, hash.take(12)),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("editorial-manifest-hash"),
                )
            }
        }
    }
}

@Composable
private fun EditorialAttributionCard(attr: MotionEditorialFactAttributionDto, factLabel: String = "") {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().testTag("editorial-attribution-${attr.factId}"),
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    if (factLabel.isNotBlank()) "$factLabel · ${attr.sourceName}" else attr.sourceName,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "${attr.license} · ${attr.asOf}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (attr.methodLabel.isNotBlank()) {
                Text(
                    attr.methodLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                listOf(attr.credit, attr.reviewReference, attr.rightsNotes)
                    .filter { it.isNotBlank() }
                    .joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StoryCopy(value: String, limit: Int, label: String, tag: String, enabled: Boolean, change: (String) -> Unit) {
    val strings = LocalUiStrings.current
    val invalid = !validStoryCopy(value, limit, optional = tag == "subtitle")
    OutlinedTextField(
        value = value,
        onValueChange = change,
        enabled = enabled,
        singleLine = true,
        label = { Text(strings.text(label)) },
        isError = invalid,
        supportingText = {
            Text(if (invalid) strings.text(UiTextMotion.EDITORIAL_PLAIN, limit) else "${value.length} / $limit")
        },
        modifier = Modifier.fillMaxWidth().testTag("editorial-$tag"),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Storyboard(controller: EditorialMotionStudioController) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val beats = controller.beats
    val facts = controller.resolvedSnapshot?.facts.orEmpty()
    val enabled = controller.canEdit && !controller.conflict
    var languages by remember(controller) { mutableStateOf(false) }
    var selected by remember(controller, controller.activeRevision, facts) { mutableStateOf<String?>(null) }
    val index = beats.indexOfFirst { it.factId == selected }.coerceAtLeast(0)
    val beat = beats.getOrNull(index)
    val language = UiLanguages.fromTag(controller.scriptLocale)
    val languageFocus = remember { FocusRequester() }
    TextButton(
        onClick = {
            languageFocus.requestFocus()
            languages = !languages
        },
        enabled = enabled,
        modifier = Modifier.focusRequester(languageFocus).testTag("editorial-language"),
    ) {
        Text(strings.text(UiTextMotion.EDITORIAL_LANGUAGE, language.nativeName))
    }
    if (languages) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            UiLanguages.supported.forEach { target ->
                FilterChip(
                    selected = target == language,
                    trailingIcon = if (target == language) { { StorySelectionMark() } } else null,
                    enabled = enabled,
                    onClick = {
                        focus.clearFocus(force = true)
                        languages = false
                        scope.launch { controller.localize(target.code) }
                    },
                    label = { Text(target.nativeName) },
                    modifier = Modifier.testTag("editorial-language-${target.code}"),
                )
            }
        }
    }
    if (facts.isEmpty() || beat == null) return
    val byId = facts.associateBy { it.id }
    Text(strings.text(UiTextMotion.EDITORIAL_SCENES), style = MaterialTheme.typography.titleMedium)
    Column {
        beats.forEachIndexed { position, item ->
            FilterChip(
                selected = position == index,
                trailingIcon = if (position == index) { { StorySelectionMark() } } else null,
                enabled = enabled,
                onClick = { selected = item.factId },
                label = { Text("${position + 1}   ${byId[item.factId]?.label ?: item.factId}  ·  ${item.seconds} s") },
                modifier = Modifier.testTag("editorial-scene-$position"),
            )
        }
    }
    fun move(to: Int) {
        selected = beat.factId
        controller.editBeats(beats.toMutableList().apply { add(to, removeAt(index)) })
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(onClick = { move(index - 1) }, enabled = enabled && index > 0, modifier = Modifier.testTag("editorial-earlier")) {
            Text(strings.text(UiTextMotion.EDITORIAL_EARLIER))
        }
        TextButton(onClick = { move(index + 1) }, enabled = enabled && index < beats.lastIndex, modifier = Modifier.testTag("editorial-later")) {
            Text(strings.text(UiTextMotion.EDITORIAL_LATER))
        }
        TextButton(
            enabled = enabled && beats.size > 1,
            onClick = {
                focus.clearFocus(force = true)
                controller.editBeats(beats - beat)
            },
            modifier = Modifier.testTag("editorial-remove"),
        ) { Text(strings.text(UiTextMotion.EDITORIAL_REMOVE), color = if (enabled && beats.size > 1) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (seconds in 4..8) {
            FilterChip(
                selected = beat.seconds == seconds,
                trailingIcon = if (beat.seconds == seconds) { { StorySelectionMark() } } else null,
                enabled = enabled,
                onClick = { controller.editBeats(beats.map { if (it == beat) it.copy(seconds = seconds) else it }) },
                label = { Text("$seconds s") },
                modifier = Modifier.testTag("editorial-duration-$seconds"),
            )
        }
    }
    facts.filter { fact -> beats.none { it.factId == fact.id } }.forEach { fact ->
        val label = fact.label ?: fact.id
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = {
                focus.clearFocus(force = true)
                selected = fact.id
                controller.editBeats(beats.map { if (it == beat) it.copy(factId = fact.id) else it })
            }, enabled = enabled) { Text(strings.text(UiTextMotion.EDITORIAL_REPLACE, label)) }
            if (beats.size < 6) {
                TextButton(onClick = {
                    focus.clearFocus(force = true)
                    controller.editBeats(beats + StoryBeat(fact.id))
                }, enabled = enabled) { Text(strings.text(UiTextMotion.EDITORIAL_ADD, label)) }
            }
        }
    }
}

@Composable
private fun StorySelectionMark() {
    Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(15.dp))
}
