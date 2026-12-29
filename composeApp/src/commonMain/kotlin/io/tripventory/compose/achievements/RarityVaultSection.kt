package io.tripventory.compose.achievements

import androidx.compose.foundation.clickable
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
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.RarityBadge
import io.tripventory.compose.UiTextAchievements

/** Multi-Domain Rarity Vault: the `Epic`-or-better (and `VAULTED`) collections per domain. A domain with none shows nothing. */
@Composable
internal fun RarityVaultSection(vault: Map<VaultDomain, List<VaultEntry>>, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val journal = io.tripventory.compose.aviation.LocalJournal.current
    Column(modifier.fillMaxWidth().testTag("rarity-vault"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        VaultDomain.entries.forEach { domain ->
            val entries = vault[domain].orEmpty()
            if (entries.isEmpty()) return@forEach
            Column(Modifier.testTag("vault-domain-${domain.name.lowercase()}"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(strings.text(domain.labelKey), style = MaterialTheme.typography.labelLarge)
                entries.forEach { entry ->
                    val target = when (domain) {
                        VaultDomain.AIRCRAFT -> "aircraft"
                        VaultDomain.AIRPORTS -> "airports"
                        else -> null
                    }
                    val action = if (target != null && journal != null) Modifier.clickable {
                        journal.open(target, entry.tier.name)
                    } else Modifier
                    Row(Modifier.fillMaxWidth().then(action).padding(start = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        RarityBadge(entry.tier)
                        Text(strings.text(entry.family.titleKey), modifier = Modifier.weight(1f))
                        if (entry.vaulted) Text(strings.text(UiTextAchievements.VAULTED), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}
