package io.tripventory.compose.imports

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextImportCleanup
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.shared.api.AchievementsDto
import io.tripventory.shared.api.ConfirmedChangeDto
import io.tripventory.shared.api.DiscoveryAttribution
import io.tripventory.shared.api.DiscoveryDto
import io.tripventory.shared.api.DiscoveryKind
import io.tripventory.shared.offline.OfflineReadCache

/** Shared import-host reveal for a TV-331 `ConfirmedChangeDto`. Story reconstruction still uses [WorldRevealModal]. */
@Composable
internal fun ConfirmedChangeRevealModal(
    change: ConfirmedChangeDto,
    api: TravelDataApi,
    readCache: OfflineReadCache,
    onDismiss: () -> Unit,
    onNext: (ConfirmedChangeNextAction) -> Unit,
    onWhy: (DiscoveryDto) -> Unit,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var labels by remember(change) { mutableStateOf<Map<String, DiscoveryLabel>>(emptyMap()) }
    var achievements by remember(change) { mutableStateOf<AchievementsDto?>(null) }
    var tpExpanded by remember(change) { mutableStateOf(false) }
    val next = ConfirmedChangeRevealLogic.nextAction(change)
    val firstStamp = ConfirmedChangeRevealLogic.firstStamp(change)
    val announcement = announcementText(strings, change, firstStamp)

    LaunchedEffect(change, api) {
        labels = loadDiscoveryLabels(
            api = api,
            change = change,
            firstStamp = strings.text(UiTextImportCleanup.WORLD_REVEAL_FIRST_STAMP),
            setFallback = strings.text(UiTextImportCleanup.WORLD_REVEAL_KIND_SET),
            trophyFallback = strings.text(UiTextImportCleanup.WORLD_REVEAL_KIND_TROPHY),
            placeFallback = strings.text(UiTextImportCleanup.WORLD_REVEAL_KIND_PLACE),
            titleForFamily = { key -> strings.text(key).takeIf { it != key } ?: strings.text(UiTextImportCleanup.WORLD_REVEAL_KIND_TROPHY) },
            titleForSet = { nameKey, name -> nameKey?.let { strings.text(it).takeIf { resolved -> resolved != it } } ?: name },
        )
        achievements = cancellableRunCatching { api.achievements() }.getOrNull()
        coordinateSeenUnlocks(readCache, change)
    }

    Dialog(
        onDismissRequest = {
            focus.clearFocus(force = true)
            onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxWidth(0.94f)
                .heightIn(max = 680.dp)
                .testTag("world-reveal-modal"),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = strings.text(
                            if (firstStamp) UiTextImportCleanup.WORLD_REVEAL_FIRST_STAMP
                            else UiTextImportCleanup.WORLD_REVEAL_BATCH_TITLE,
                        ),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.semantics { heading() }.testTag("world-reveal-title"),
                    )
                    Text(
                        text = announcement,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .semantics { liveRegion = LiveRegionMode.Polite }
                            .testTag("world-reveal-announcement"),
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .testTag("world-reveal-content")
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CountLine(strings.text(UiTextImportCleanup.WORLD_REVEAL_ACCEPTED, change.accepted), "world-reveal-accepted")
                    if (change.pending > 0) {
                        CountLine(strings.text(UiTextImportCleanup.WORLD_REVEAL_PENDING, change.pending), "world-reveal-pending")
                    }
                    if (change.duplicate > 0) {
                        CountLine(strings.text(UiTextImportCleanup.WORLD_REVEAL_DUPLICATE, change.duplicate), "world-reveal-duplicate")
                    }
                    if (change.skipped > 0) {
                        CountLine(strings.text(UiTextImportCleanup.WORLD_REVEAL_SKIPPED, change.skipped), "world-reveal-skipped")
                    }
                    when {
                        change.attribution == DiscoveryAttribution.UNAVAILABLE -> Text(
                            strings.text(UiTextImportCleanup.WORLD_REVEAL_UNAVAILABLE),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.testTag("world-reveal-unavailable"),
                        )
                        change.totalDiscoveries == 0 -> Text(
                            strings.text(UiTextImportCleanup.WORLD_REVEAL_ZERO),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.testTag("world-reveal-empty"),
                        )
                        else -> {
                            Text(
                                strings.text(UiTextImportCleanup.WORLD_REVEAL_DISCOVERIES, change.totalDiscoveries),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.testTag("world-reveal-discovery-count"),
                            )
                            change.discoveries.forEach { discovery ->
                                DiscoveryRow(
                                    discovery = discovery,
                                    label = labels[discovery.key],
                                    strings = strings,
                                    onWhy = {
                                        focus.clearFocus(force = true)
                                        onWhy(discovery)
                                    },
                                )
                            }
                        }
                    }
                    achievements?.explorerRank?.let { rank ->
                        Text(
                            strings.text(io.tripventory.compose.UiTextAchievements.RANK, strings.text(io.tripventory.compose.UiTextAchievements.rankName(rank))),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.testTag("world-reveal-rank"),
                        )
                    }
                    TextButton(
                        onClick = { tpExpanded = !tpExpanded },
                        modifier = Modifier.testTag("world-reveal-tp-toggle"),
                    ) {
                        Text(strings.text(UiTextImportCleanup.WORLD_REVEAL_TP_DETAILS))
                    }
                    if (tpExpanded) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.testTag("world-reveal-tp-breakdown"),
                        ) {
                            Text(
                                strings.text(UiTextImportCleanup.WORLD_REVEAL_TP_UNATTRIBUTED),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            achievements?.totalTp?.total?.let { total ->
                                Text(
                                    strings.text(UiTextImportCleanup.WORLD_REVEAL_TP_CURRENT, strings.integer(total.toLong())),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            Text(
                                strings.text(UiTextImportCleanup.WORLD_REVEAL_DATES_NOTE),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Button(
                    onClick = {
                        focus.clearFocus(force = true)
                        onNext(next)
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("world-reveal-next"),
                ) {
                    Text(
                        strings.text(
                            when (next) {
                                ConfirmedChangeNextAction.PENDING -> UiTextImportCleanup.WORLD_REVEAL_NEXT_PENDING
                                ConfirmedChangeNextAction.DISCOVERIES -> UiTextImportCleanup.WORLD_REVEAL_NEXT_DISCOVERIES
                                ConfirmedChangeNextAction.ATLAS -> UiTextImportCleanup.WORLD_REVEAL_NEXT_ATLAS
                            },
                        ),
                    )
                }
                OutlinedButton(
                    onClick = {
                        focus.clearFocus(force = true)
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("world-reveal-close"),
                ) {
                    Text(strings.text(UiTextImportCleanup.WORLD_REVEAL_CLOSE))
                }
            }
        }
    }
}

@Composable
private fun CountLine(text: String, tag: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag(tag))
}

@Composable
private fun DiscoveryRow(
    discovery: DiscoveryDto,
    label: DiscoveryLabel?,
    strings: UiStrings,
    onWhy: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().testTag("world-reveal-discovery-${discovery.key}"),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = label?.title ?: kindFallback(strings, discovery.kind),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                val detail = label?.detail ?: discovery.tier
                if (!detail.isNullOrBlank()) {
                    Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            TextButton(
                onClick = onWhy,
                modifier = Modifier.heightIn(min = 48.dp).testTag("world-reveal-why-${discovery.key}"),
            ) { Text(strings.text(UiTextImportCleanup.WORLD_REVEAL_WHY)) }
        }
    }
}

private fun kindFallback(strings: UiStrings, kind: DiscoveryKind): String = strings.text(
    when (kind) {
        DiscoveryKind.FIRST_ITEM -> UiTextImportCleanup.WORLD_REVEAL_FIRST_STAMP
        DiscoveryKind.SET_COMPLETED -> UiTextImportCleanup.WORLD_REVEAL_KIND_SET
        DiscoveryKind.TROPHY_TIER -> UiTextImportCleanup.WORLD_REVEAL_KIND_TROPHY
        DiscoveryKind.NEW_ENTITY -> UiTextImportCleanup.WORLD_REVEAL_KIND_PLACE
    },
)

private fun announcementText(strings: UiStrings, change: ConfirmedChangeDto, firstStamp: Boolean): String {
    val lead = if (firstStamp) strings.text(UiTextImportCleanup.WORLD_REVEAL_FIRST_STAMP) + ". " else ""
    val counts = strings.text(UiTextImportCleanup.WORLD_REVEAL_ACCEPTED, change.accepted)
    val discoveries = when {
        change.attribution == DiscoveryAttribution.UNAVAILABLE -> strings.text(UiTextImportCleanup.WORLD_REVEAL_UNAVAILABLE)
        change.totalDiscoveries == 0 -> strings.text(UiTextImportCleanup.WORLD_REVEAL_ZERO)
        else -> strings.text(UiTextImportCleanup.WORLD_REVEAL_DISCOVERIES, change.totalDiscoveries)
    }
    return lead + counts + " · " + discoveries
}
