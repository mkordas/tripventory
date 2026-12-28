package io.tripventory.compose.motion.editorial

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextMotion
import io.tripventory.compose.rememberOpenTextFile
import io.tripventory.compose.rememberSaveBinaryFiles
import io.tripventory.compose.rememberSaveTextFile
import io.tripventory.shared.domain.motion.MotionLimits
import kotlinx.coroutines.launch

/** Browser clipboard reads are asynchronous and require an explicit user gesture. */
internal expect suspend fun readEditorialPaste(maxChars: Int, nativeRead: () -> String): String

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditorialMotionImportPanel(controller: EditorialMotionStudioController) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val saveText = rememberSaveTextFile()
    val savePack = rememberSaveBinaryFiles()
    val openFile = rememberOpenTextFile(
        acceptExtensions = listOf("json"),
        maxBytes = MotionLimits.MAX_SCRIPT_BYTES.toLong(),
        maxChars = MotionLimits.MAX_SCRIPT_BYTES,
    ) { picked ->
        if (picked == null) return@rememberOpenTextFile
        controller.importMotionScript(picked.content, tooLarge = picked.tooLarge)
    }

    FlowRow(
        modifier = Modifier.fillMaxWidth().testTag("editorial-import-panel"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedButton(
            onClick = {
                scope.launch {
                    val files = EditorialMotionImport.packFiles()
                    if (!savePack(files, "application/zip", "motionscript-authoring-pack.zip")) {
                        controller.reportImportFailure(strings.text(UiTextMotion.EDITORIAL_PACK_FAILED))
                    }
                }
            },
            enabled = controller.canEdit,
            modifier = Modifier.testTag("editorial-download-pack"),
        ) { Text(strings.text(UiTextMotion.EDITORIAL_DOWNLOAD_PACK)) }

        OutlinedButton(
            onClick = openFile,
            enabled = controller.canEdit,
            modifier = Modifier.testTag("editorial-import-file"),
        ) { Text(strings.text(UiTextMotion.EDITORIAL_IMPORT_FILE)) }

        OutlinedButton(
            onClick = {
                val previous = controller.scriptJson
                scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                    val pasted = io.tripventory.compose.cancellableRunCatching {
                        readEditorialPaste(EditorialMotionImport.MAX_BYTES) { clipboard.getText()?.text.orEmpty() }
                    }.getOrNull()
                    if (controller.scriptJson != previous || !controller.canEdit) return@launch
                    if (pasted == null) {
                        controller.reportImportFailure(strings.text(UiTextMotion.EDITORIAL_IMPORT_FAILED, "CLIPBOARD"))
                    } else {
                        controller.importMotionScript(pasted)
                    }
                }
            },
            enabled = controller.canEdit,
            modifier = Modifier.testTag("editorial-paste-script"),
        ) { Text(strings.text(UiTextMotion.EDITORIAL_PASTE_SCRIPT)) }

        OutlinedButton(
            onClick = { scope.launch { controller.dryRunScript() } },
            enabled = controller.canEdit && controller.scriptJson.isNotBlank(),
            modifier = Modifier.testTag("editorial-dry-run"),
        ) { Text(strings.text(UiTextMotion.EDITORIAL_DRY_RUN)) }

        OutlinedButton(
            onClick = {
                val name = controller.topicRef.trim().ifBlank { "editorial" } + ".motion.json"
                if (!saveText(name, "application/json", controller.scriptJson)) {
                    controller.reportImportFailure(strings.text(UiTextMotion.EDITORIAL_DOWNLOAD_FAILED))
                }
            },
            enabled = controller.canEdit && controller.scriptJson.isNotBlank(),
            modifier = Modifier.testTag("editorial-download-script"),
        ) { Text(strings.text(UiTextMotion.EDITORIAL_DOWNLOAD_SCRIPT)) }
    }

    if (controller.importedLegacy) {
        Text(
            strings.text(UiTextMotion.EDITORIAL_IMPORT_V1),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("editorial-import-v1"),
        )
    }
}
