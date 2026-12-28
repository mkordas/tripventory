package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** The signed-in account under the Overview title, with sign-out. */
@Composable
internal fun OverviewAccountRow(account: GoogleAccount?, onSignOut: () -> Unit) {
    val strings = LocalUiStrings.current
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(account?.email ?: account?.displayName ?: strings.text(UiText.AUTH_GOOGLE_ACCOUNT), style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = onSignOut) { Text(strings.text(UiText.AUTH_SIGN_OUT)) }
    }
}
