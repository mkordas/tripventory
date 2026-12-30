package io.tripventory.compose.achievements

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.RarityBadge
import io.tripventory.compose.UiTextAchievements

/** Multi-Domain Rarity Vault: the `Epic`-or-better (and `VAULTED`) collections per domain. A domain with none shows nothing. */
@Composable
internal fun RarityVaultSection(
    vault: Map<VaultDomain, List<VaultEntry>>,
    modifier: Modifier = Modifier,
    onSelectFamily: ((String) -> Unit)? = null,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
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
                    val clickModifier = when {
                        target != null && journal != null -> Modifier.clickable(role = Role.Button) {
                            focus.clearFocus(force = true)
                            journal.open(target, entry.tier.name)
                        }
                        onSelectFamily != null -> Modifier.clickable(role = Role.Button) {
                            focus.clearFocus(force = true)
                            onSelectFamily(entry.family.familyId)
                        }
                        else -> Modifier
                    }
                    Row(
                        Modifier.fillMaxWidth()
                            .heightIn(min = 44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .then(clickModifier)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                            .testTag("vault-entry-${entry.family.familyId}"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RarityBadge(entry.tier)
                        Text(strings.text(entry.family.titleKey), modifier = Modifier.weight(1f))
                        if (entry.vaulted) Text(strings.text(UiTextAchievements.VAULTED), style = MaterialTheme.typography.labelMedium)
                        if (onSelectFamily != null) {
                            Icon(
                                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}
