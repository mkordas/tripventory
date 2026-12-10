package io.tripventory.compose.achievements

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.RarityBadge
import io.tripventory.compose.UiTextAchievements

/** Multi-Domain Rarity Vault: the `Epic`-or-better (and `VAULTED`) collections per domain. A domain with none shows nothing. */
@Composable
internal fun RarityVaultSection(vault: Map<VaultDomain, List<VaultEntry>>, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    Column(modifier.fillMaxWidth().testTag("rarity-vault"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(strings.text(UiTextAchievements.VAULT_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        if (vault.isEmpty()) {
            Text(strings.text(UiTextAchievements.VAULT_EMPTY), modifier = Modifier.testTag("rarity-vault-empty"))
        }
        VaultDomain.entries.forEach { domain ->
            val entries = vault[domain].orEmpty()
            if (entries.isEmpty()) return@forEach
            Column(Modifier.testTag("vault-domain-${domain.name.lowercase()}"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(strings.text(domain.labelKey), style = MaterialTheme.typography.labelLarge)
                entries.forEach { entry ->
                    Row(Modifier.fillMaxWidth().padding(start = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        RarityBadge(entry.tier)
                        Text(strings.text(entry.family.titleKey), modifier = Modifier.weight(1f))
                        if (entry.vaulted) Text(strings.text(UiTextAchievements.VAULTED), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}
