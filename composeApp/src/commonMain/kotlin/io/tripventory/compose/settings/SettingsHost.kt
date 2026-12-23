package io.tripventory.compose.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.CountryCountingPreferencesSection
import io.tripventory.compose.UiLanguage
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextTrash
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.TravelDataApi
import io.tripventory.shared.offline.OfflineOutbox

@Composable
internal fun SettingsHost(
    selectedCode: String,
    displayLanguage: UiLanguage,
    strings: UiStrings,
    api: TravelDataApi,
    offlineOutbox: OfflineOutbox,
    accountNamespace: String,
    refreshOfflineQueue: suspend () -> Unit,
    onDismiss: () -> Unit,
    onOpenTrash: () -> Unit,
    onLanguageSelected: (String) -> Unit,
    onCountryPreferencesChanged: () -> Unit,
    onAccountErased: suspend () -> Unit,
    storyApi: io.tripventory.compose.story.StoryApi? = null
) {
    androidx.compose.foundation.text.selection.DisableSelection { AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(strings.text(UiText.SETTINGS_TITLE)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                io.tripventory.compose.LanguagePicker(
                    selectedCode = selectedCode,
                    displayLanguage = displayLanguage,
                    strings = strings,
                    onSelected = onLanguageSelected
                )
                HorizontalDivider()
                TextButton(
                    onClick = onOpenTrash,
                    modifier = Modifier.fillMaxWidth().testTag("open-trash")
                ) { Text(strings.text(UiTextTrash.OPEN)) }
                HorizontalDivider()
                CountryCountingPreferencesSection(
                    api = api,
                    offlineOutbox = offlineOutbox,
                    accountNamespace = accountNamespace,
                    refreshOfflineQueue = refreshOfflineQueue,
                    onPreferencesUpdated = onCountryPreferencesChanged
                )
                if (storyApi != null) {
                    HorizontalDivider()
                    io.tripventory.compose.story.TravelContextCard(api = storyApi)
                }
                HorizontalDivider()
                PrivacySettingsSection(api = api)
                HorizontalDivider()
                ConnectSettingsSection(api = api)
                HorizontalDivider()
                AccountDataSection(api = api, onAccountErased = onAccountErased)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("settings-close")) {
                Text(strings.text(UiTextWorld.COUNTRY_CLOSE))
            }
        }
    ) }
}
