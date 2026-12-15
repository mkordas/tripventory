package io.tripventory.compose

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import com.russhwolf.settings.Settings
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.shared.offline.store.OfflineStorageProvider
import kotlinx.browser.document
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    val preferredLanguage = Settings().getStringOrNull("tripventory.ui.language") ?: UiLanguages.SYSTEM
    val initialLanguage = UiLanguages.fromCode(preferredLanguage, platformLanguageTag())
    MainScope().launch {
        OfflineStorageProvider.prepare(previewAccountNamespace(platformApiBaseUrl()))
        UiStrings.ensureLoaded(initialLanguage)
        TerritoryNames.ensureLoaded(initialLanguage)
        ComposeViewport(document.body!!) { App(googleAuthProvider = platformGoogleAuthProvider()) }
    }
}
