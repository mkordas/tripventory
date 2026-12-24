package io.tripventory.compose.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextAccount
import io.tripventory.compose.rememberSaveTextFile
import io.tripventory.shared.api.ArchiveValidationResultDto
import io.tripventory.shared.domain.PersonalArchiveValidator
import kotlinx.coroutines.launch

/**
 * Settings section for TV-272: personal archive export (JSON), round-trip archive validator,
 * and synchronous GDPR account erasure with explicit two-step confirmation.
 */
@Composable
fun AccountDataSection(
    api: TravelDataApi,
    onAccountErased: suspend () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth().testTag("account-data-section"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        FirstNameSetting(api = api)
        HorizontalDivider()
        AccountExportSection(api = api)
        HorizontalDivider()
        AccountDangerZoneSection(api = api, onAccountErased = onAccountErased)
    }
}

/** Personal archive JSON export and round-trip archive validator (Settings -> Your data). */
@Composable
fun AccountExportSection(
    api: TravelDataApi,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val saveTextFile = rememberSaveTextFile()

    var exporting by remember { mutableStateOf(false) }
    var exportNotice by remember { mutableStateOf<String?>(null) }
    var exportError by remember { mutableStateOf<String?>(null) }

    var showValidator by remember { mutableStateOf(false) }
    var archiveInput by remember { mutableStateOf("") }
    var validating by remember { mutableStateOf(false) }
    var validationResult by remember { mutableStateOf<ArchiveValidationResultDto?>(null) }
    var validationError by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = modifier.fillMaxWidth().testTag("account-export-section"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = strings.text(UiTextAccount.DATA_TITLE),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = strings.text(UiTextAccount.DATA_INTRO),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    if (exporting) return@OutlinedButton
                    exporting = true
                    exportNotice = null
                    exportError = null
                    scope.launch {
                        runCatching { api.exportPersonalArchiveJson() }
                            .onSuccess { jsonText ->
                                archiveInput = jsonText
                                val parsed = PersonalArchiveValidator.validateJson(jsonText)
                                val summary = parsed.summary
                                val saved = saveTextFile("tripventory-archive.json", "application/json", jsonText)
                                val key = if (saved) UiTextAccount.EXPORT_SAVED else UiTextAccount.EXPORT_READY
                                exportNotice = strings.text(
                                    key,
                                    (summary?.flights ?: 0).toString(),
                                    (summary?.trips ?: 0).toString(),
                                    (summary?.visits ?: 0).toString()
                                )
                            }
                            .onFailure {
                                exportError = strings.text(UiTextAccount.EXPORT_FAILED)
                            }
                        exporting = false
                    }
                },
                enabled = !exporting,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.heightIn(min = 48.dp).testTag("account-export-json")
            ) {
                Text(if (exporting) strings.text(UiTextAccount.EXPORTING) else strings.text(UiTextAccount.EXPORT_JSON))
            }
        }

        exportNotice?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag("account-export-notice"))
        }
        exportError?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("account-export-error"))
        }

        TextButton(
            onClick = { showValidator = !showValidator },
            modifier = Modifier.heightIn(min = 48.dp).testTag("account-validate-toggle")
        ) {
            Text(strings.text(UiTextAccount.VALIDATE_TOGGLE))
        }

        if (showValidator) {
            OutlinedTextField(
                value = archiveInput,
                onValueChange = {
                    archiveInput = it
                    validationResult = null
                    validationError = null
                },
                label = { Text(strings.text(UiTextAccount.VALIDATE_HINT)) },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier.fillMaxWidth().testTag("account-validate-input")
            )
            OutlinedButton(
                onClick = {
                    if (validating) return@OutlinedButton
                    validating = true
                    validationError = null
                    scope.launch {
                        val result = runCatching { api.validatePersonalArchiveJson(archiveInput) }
                            .getOrElse { PersonalArchiveValidator.validateJson(archiveInput) }
                        validationResult = result
                        validating = false
                    }
                },
                enabled = !validating && archiveInput.isNotBlank(),
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.heightIn(min = 48.dp).testTag("account-validate-submit")
            ) {
                Text(if (validating) strings.text(UiTextAccount.VALIDATING) else strings.text(UiTextAccount.VALIDATE_ACTION))
            }
            validationError?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            validationResult?.let { res ->
                if (res.valid) {
                    Text(
                        text = strings.text(
                            UiTextAccount.VALIDATE_OK,
                            (res.schemaVersion ?: 1).toString(),
                            (res.summary?.flights ?: 0).toString(),
                            (res.summary?.trips ?: 0).toString(),
                            (res.summary?.visits ?: 0).toString()
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.testTag("account-validate-ok")
                    )
                } else {
                    Text(
                        text = strings.text(UiTextAccount.VALIDATE_ERRORS, res.errors.size.toString()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("account-validate-errors")
                    )
                    res.errors.take(5).forEach { issue ->
                        Text(
                            text = "${issue.path}: ${issue.message}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
                if (res.warnings.isNotEmpty()) {
                    Text(
                        text = strings.text(UiTextAccount.VALIDATE_WARNINGS, res.warnings.size.toString()),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/** Destructive account erasure with explicit two-step confirmation (Settings -> Danger zone). */
@Composable
fun AccountDangerZoneSection(
    api: TravelDataApi,
    onAccountErased: suspend () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()

    var showDeleteDialog by remember { mutableStateOf(false) }
    var confirmPhrase by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf(false) }
    var deleteError by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = modifier.fillMaxWidth().testTag("account-danger-zone-section"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = strings.text(UiTextAccount.DELETE_TITLE),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.error,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = strings.text(UiTextAccount.DELETE_INTRO),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedButton(
            onClick = {
                confirmPhrase = ""
                deleteError = null
                showDeleteDialog = true
            },
            enabled = !deleting,
            shape = MaterialTheme.shapes.small,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
            modifier = Modifier.heightIn(min = 48.dp).testTag("account-delete-open")
        ) {
            Text(strings.text(UiTextAccount.DELETE_ACTION))
        }
        deleteError?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("account-delete-error"))
        }
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { if (!deleting) showDeleteDialog = false },
            title = { Text(strings.text(UiTextAccount.DELETE_CONFIRM_TITLE)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(strings.text(UiTextAccount.DELETE_CONFIRM_BODY), style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = confirmPhrase,
                        onValueChange = { confirmPhrase = it },
                        label = { Text(strings.text(UiTextAccount.DELETE_CONFIRM_LABEL)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("account-delete-confirm-input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (deleting) return@Button
                        deleting = true
                        deleteError = null
                        scope.launch {
                            runCatching { api.deleteAccount() }
                                .onSuccess {
                                    showDeleteDialog = false
                                    runCatching { onAccountErased() }.onFailure {
                                        deleteError = strings.text(UiTextAccount.DELETE_LOCAL_CLEANUP_FAILED)
                                    }
                                }
                                .onFailure {
                                    deleteError = strings.text(UiTextAccount.DELETE_FAILED)
                                    showDeleteDialog = false
                                }
                            deleting = false
                        }
                    },
                    enabled = !deleting && confirmPhrase.trim() == "DELETE",
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("account-delete-confirm")
                ) {
                    Text(if (deleting) strings.text(UiTextAccount.DELETING) else strings.text(UiTextAccount.DELETE_CONFIRM_BUTTON))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showDeleteDialog = false },
                    enabled = !deleting
                ) {
                    Text(strings.text(UiText.AUTH_CANCEL))
                }
            }
        )
    }
}
