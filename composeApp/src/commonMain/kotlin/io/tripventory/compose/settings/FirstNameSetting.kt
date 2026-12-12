package io.tripventory.compose.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiTextAccount
import io.tripventory.shared.api.ProfileDto
import io.tripventory.shared.api.UpdateProfileRequestDto
import io.tripventory.shared.domain.ProfileFirstName
import kotlinx.coroutines.launch

/**
 * TV-378: "Your first name" in Settings → Account. Shows the stored name (filled from Google or typed by the user),
 * with save and clear. Hidden when the profile API is not configured (offline demo).
 */
@Composable
fun FirstNameSetting(api: TravelDataApi, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    var available by remember { mutableStateOf(false) }
    var profile by remember { mutableStateOf(ProfileDto()) }
    var draft by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(api) {
        runCatching { api.getProfile() }.onSuccess {
            profile = it
            draft = it.firstName.orEmpty()
            available = true
        }
    }
    if (!available) return

    fun submit(value: String?) {
        if (busy) return
        notice = null
        error = null
        val normalized = try {
            ProfileFirstName.normalizeUserInput(value)
        } catch (_: IllegalArgumentException) {
            error = strings.text(UiTextAccount.FIRST_NAME_TOO_LONG, ProfileFirstName.MAX_LENGTH.toString())
            return
        }
        busy = true
        scope.launch {
            runCatching { api.updateProfile(UpdateProfileRequestDto(normalized)) }
                .onSuccess {
                    profile = it
                    draft = it.firstName.orEmpty()
                    notice = strings.text(UiTextAccount.FIRST_NAME_SAVED)
                }
                .onFailure { error = strings.text(UiTextAccount.FIRST_NAME_FAILED) }
            busy = false
        }
    }

    Column(
        modifier = modifier.fillMaxWidth().testTag("account-first-name"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(strings.text(UiTextAccount.FIRST_NAME_TITLE), style = MaterialTheme.typography.labelLarge)
        Text(
            strings.text(UiTextAccount.FIRST_NAME_HINT),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it; notice = null; error = null },
            label = { Text(strings.text(UiTextAccount.FIRST_NAME_LABEL)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("account-first-name-input")
        )
        if (profile.firstNameSource == ProfileFirstName.SOURCE_GOOGLE) {
            Text(
                strings.text(UiTextAccount.FIRST_NAME_GOOGLE_NOTE),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("account-first-name-google-note")
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { submit(draft) },
                enabled = !busy && draft.trim() != profile.firstName.orEmpty(),
                modifier = Modifier.testTag("account-first-name-save")
            ) { Text(strings.text(UiTextAccount.FIRST_NAME_SAVE)) }
            OutlinedButton(
                onClick = { submit(null) },
                enabled = !busy && profile.firstName != null,
                modifier = Modifier.testTag("account-first-name-clear")
            ) { Text(strings.text(UiTextAccount.FIRST_NAME_CLEAR)) }
        }
        notice?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag("account-first-name-notice"))
        }
        error?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("account-first-name-error"))
        }
    }
}
