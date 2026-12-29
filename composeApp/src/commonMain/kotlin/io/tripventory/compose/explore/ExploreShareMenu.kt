package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.platformCopyText
import io.tripventory.compose.platformCopyTextConfirmed
import io.tripventory.compose.platformWebBaseUrl
import io.tripventory.compose.rememberSaveTextFile
import io.tripventory.shared.explore.ExploreAreaLinkBuildResult
import io.tripventory.shared.explore.ExploreExportCodec
import io.tripventory.shared.explore.ExploreExportFormat
import io.tripventory.shared.explore.ExploreExportOptions
import io.tripventory.shared.explore.ExploreExportPreview
import io.tripventory.shared.explore.ExploreExportScope
import io.tripventory.shared.explore.ExploreFilter
import io.tripventory.shared.explore.ExploreLinkCodec
import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.explore.ExploreSort
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.GeoPoint
import kotlinx.coroutines.launch

/** A retained snapshot from a previous account must never enter a local share preview. */
internal fun ExploreStoreSnapshot.exportStateFor(namespace: String, known: Boolean): ExploreState? =
    state.takeIf { known && accountNamespace == namespace }

internal enum class ExploreShareTab { AREA, EXPORT }

/** Account-scoped UI state for [ExploreShareDialog]. Reset whenever `accountNamespace` changes. */
internal data class ExploreShareMenuState(
    val accountNamespace: String,
    val tab: ExploreShareTab = ExploreShareTab.AREA,
    val confirmedLocationCenter: GeoPoint? = null,
    val exportOptions: ExploreExportOptions = ExploreExportOptions(),
    val notice: String? = null,
    val error: String? = null,
) {
    fun buildAreaLink(
        center: GeoPoint,
        zoom: Double,
        filter: ExploreFilter,
        sort: ExploreSort,
        isLocationDerivedCenter: Boolean,
        webBaseUrl: String?,
    ): ExploreAreaLinkBuildResult = ExploreLinkCodec.build(
        center = center,
        zoom = zoom,
        filter = filter,
        sort = sort,
        isLocationDerivedCenter = isLocationDerivedCenter,
        locationCenterConfirmed = confirmedLocationCenter == center,
        webBaseUrl = webBaseUrl,
    )

    companion object {
        fun initial(accountNamespace: String, defaultTab: ExploreShareTab = ExploreShareTab.AREA): ExploreShareMenuState =
            ExploreShareMenuState(accountNamespace = accountNamespace, tab = defaultTab)
    }
}

/**
 * Performs explicit clipboard handoff for a ready public area link.
 * Never writes anything when location-derived centre confirmation is missing or camera is invalid.
 */
internal suspend fun performAreaLinkCopy(
    result: ExploreAreaLinkBuildResult,
    writeClipboard: suspend (String) -> Boolean,
): Boolean {
    val ready = result as? ExploreAreaLinkBuildResult.Ready ?: return false
    val text = ready.url ?: ready.hash
    return writeClipboard(text)
}

/**
 * Performs explicit local file handoff for a non-empty export preview.
 * Never writes anything when [preview] has zero mappable places or when cancelled before invoking this function.
 */
internal fun performLocalExportHandoff(
    preview: ExploreExportPreview?,
    saveTextFile: (fileName: String, mimeType: String, content: String) -> Boolean,
): Boolean {
    val ready = preview?.takeIf { it.exportedCount > 0 } ?: return false
    return saveTextFile(ready.fileName, ready.mimeType, ready.content)
}

/** Toolbar chip opening the Share area & Export Dream Map dialog. */
@Composable
internal fun ExploreShareButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (io.tripventory.compose.LocalDemoPrivateActionsBlocked.current) return
    val strings = LocalUiStrings.current
    val focusManager = LocalFocusManager.current
    ExploreChip(
        selected = false,
        onClick = {
            focusManager.clearFocus(force = true)
            onClick()
        },
        leadingIcon = {
            Icon(
                imageVector = Icons.Filled.Share,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
        },
        label = {
            Text(
                text = strings.text(UiTextWorld.EXPLORE_SHARE_EXPORT),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        modifier = modifier.heightIn(min = 48.dp).testTag("explore-share-toggle"),
    )
}

/**
 * Modal dialog for:
 * 1. Sharing a stateless public Explore area link (camera + public catalogue filters only; private IDs/status stripped;
 *    deliberate confirmation required when the map centre came from device location).
 * 2. Local GPX / KML / GeoJSON export of Dream Map and/or Been places with live preview, privacy toggles,
 *    and explicit OS handoff (never hosted; cancel writes nothing).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExploreShareDialog(
    accountNamespace: String,
    center: GeoPoint,
    zoom: Double,
    filter: ExploreFilter,
    sort: ExploreSort,
    isLocationDerivedCenter: Boolean,
    places: List<ExplorePlace>,
    exploreState: ExploreState,
    stateKnown: Boolean,
    defaultTab: ExploreShareTab = ExploreShareTab.AREA,
    onDismiss: () -> Unit,
) {
    if (io.tripventory.compose.LocalDemoPrivateActionsBlocked.current) return
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val saveTextFile = rememberSaveTextFile()
    val webBaseUrl = remember { platformWebBaseUrl() }

    // Keyed on accountNamespace so switching accounts immediately wipes confirmation, options, and notices.
    var menuState by remember(accountNamespace, isLocationDerivedCenter) {
        mutableStateOf(ExploreShareMenuState.initial(accountNamespace, defaultTab))
    }

    val areaBuildResult = remember(
        center,
        zoom,
        filter,
        sort,
        isLocationDerivedCenter,
        menuState.confirmedLocationCenter,
        webBaseUrl,
    ) {
        menuState.buildAreaLink(
            center = center,
            zoom = zoom,
            filter = filter,
            sort = sort,
            isLocationDerivedCenter = isLocationDerivedCenter,
            webBaseUrl = webBaseUrl,
        )
    }
    val hasStrippedPrivate = remember(filter, sort) {
        ExploreLinkCodec.hasPrivateCriteria(filter, sort)
    }

    val exportPreview = remember(
        accountNamespace,
        places,
        exploreState,
        stateKnown,
        menuState.exportOptions,
    ) {
        if (!stateKnown) {
            null
        } else {
            ExploreExportCodec.buildExport(
                places = places,
                state = exploreState,
                options = menuState.exportOptions,
            )
        }
    }

    suspend fun copyText(text: String): Boolean =
        platformCopyTextConfirmed(text)
            ?: (platformCopyText(text) || runCatching { clipboard.setText(AnnotatedString(text)); true }.getOrDefault(false))

    // The app-wide SelectionContainer must not intercept pointer events in this separate dialog root.
    DisableSelection {
        AlertDialog(
            onDismissRequest = onDismiss,
            modifier = Modifier.testTag("explore-share-dialog"),
            title = {
                Text(
                    text = strings.text(UiTextWorld.EXPLORE_SHARE_TITLE),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        FilterChip(
                            selected = menuState.tab == ExploreShareTab.AREA,
                            onClick = {
                                menuState = menuState.copy(tab = ExploreShareTab.AREA, notice = null, error = null)
                            },
                            label = { Text(strings.text(UiTextWorld.EXPLORE_SHARE_TAB_AREA)) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("explore-share-tab-area"),
                        )
                        FilterChip(
                            selected = menuState.tab == ExploreShareTab.EXPORT,
                            onClick = {
                                menuState = menuState.copy(tab = ExploreShareTab.EXPORT, notice = null, error = null)
                            },
                            label = { Text(strings.text(UiTextWorld.EXPLORE_SHARE_TAB_EXPORT)) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("explore-share-tab-export"),
                        )
                    }

                    when (menuState.tab) {
                        ExploreShareTab.AREA -> {
                            Text(
                                text = strings.text(UiTextWorld.EXPLORE_SHARE_AREA_HINT),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (hasStrippedPrivate) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    modifier = Modifier.fillMaxWidth().testTag("explore-share-stripped-note"),
                                ) {
                                    Text(
                                        text = strings.text(UiTextWorld.EXPLORE_SHARE_AREA_STRIPPED),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(10.dp),
                                    )
                                }
                            }
                            if (isLocationDerivedCenter) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    border = BorderStroke(1.dp, TripventorySemanticColors.warning.copy(alpha = 0.65f)),
                                    modifier = Modifier.fillMaxWidth().testTag("explore-share-location-warning"),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = strings.text(UiTextWorld.EXPLORE_SHARE_LOCATION_WARNING),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = TripventorySemanticColors.warning,
                                        )
                                        PrivacyCheckboxRow(
                                            checked = menuState.confirmedLocationCenter == center,
                                            label = strings.text(UiTextWorld.EXPLORE_SHARE_LOCATION_CONFIRM),
                                            testTag = "explore-share-location-confirm",
                                            onToggle = { checked ->
                                                menuState = menuState.copy(
                                                    confirmedLocationCenter = center.takeIf { checked },
                                                    notice = null,
                                                    error = null,
                                                )
                                            },
                                        )
                                    }
                                }
                            }
                            if (areaBuildResult is ExploreAreaLinkBuildResult.TooLong) {
                                Text(strings.text(UiTextWorld.EXPLORE_SHARE_LINK_TOO_LONG),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (areaBuildResult is ExploreAreaLinkBuildResult.Ready) {
                                val displayLink = areaBuildResult.url ?: areaBuildResult.hash
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                                    modifier = Modifier.fillMaxWidth().testTag("explore-share-link-preview"),
                                ) {
                                    Text(
                                        text = displayLink,
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(10.dp),
                                    )
                                }
                            }
                        }

                        ExploreShareTab.EXPORT -> {
                            Text(
                                text = strings.text(UiTextWorld.EXPLORE_EXPORT_LOCAL_NOTE),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                ExploreExportScope.entries.forEach { scopeOption ->
                                    val labelKey = when (scopeOption) {
                                        ExploreExportScope.DREAM_MAP -> UiTextWorld.EXPLORE_EXPORT_SCOPE_DREAM
                                        ExploreExportScope.BEEN -> UiTextWorld.EXPLORE_EXPORT_SCOPE_BEEN
                                        ExploreExportScope.BOTH -> UiTextWorld.EXPLORE_EXPORT_SCOPE_BOTH
                                    }
                                    FilterChip(
                                        selected = menuState.exportOptions.scope == scopeOption,
                                        onClick = {
                                            menuState = menuState.copy(
                                                exportOptions = menuState.exportOptions.copy(scope = scopeOption),
                                                notice = null,
                                                error = null,
                                            )
                                        },
                                        label = { Text(strings.text(labelKey)) },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("explore-export-scope-${scopeOption.name.lowercase()}"),
                                    )
                                }
                            }
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                ExploreExportFormat.entries.forEach { formatOption ->
                                    val label = when (formatOption) {
                                        ExploreExportFormat.GPX -> "GPX"
                                        ExploreExportFormat.KML -> "KML"
                                        ExploreExportFormat.GEOJSON -> "GeoJSON"
                                    }
                                    FilterChip(
                                        selected = menuState.exportOptions.format == formatOption,
                                        onClick = {
                                            menuState = menuState.copy(
                                                exportOptions = menuState.exportOptions.copy(format = formatOption),
                                                notice = null,
                                                error = null,
                                            )
                                        },
                                        label = { Text(label) },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("explore-export-format-${formatOption.name.lowercase()}"),
                                    )
                                }
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                PrivacyCheckboxRow(
                                    checked = menuState.exportOptions.includeStatus,
                                    label = strings.text(UiTextWorld.EXPLORE_EXPORT_INCLUDE_STATUS),
                                    testTag = "explore-export-toggle-status",
                                    onToggle = { checked ->
                                        menuState = menuState.copy(
                                            exportOptions = menuState.exportOptions.copy(includeStatus = checked),
                                            notice = null,
                                            error = null,
                                        )
                                    },
                                )
                                PrivacyCheckboxRow(
                                    checked = menuState.exportOptions.includeDates,
                                    label = strings.text(UiTextWorld.EXPLORE_EXPORT_INCLUDE_DATES),
                                    testTag = "explore-export-toggle-dates",
                                    onToggle = { checked ->
                                        menuState = menuState.copy(
                                            exportOptions = menuState.exportOptions.copy(includeDates = checked),
                                            notice = null,
                                            error = null,
                                        )
                                    },
                                )
                                PrivacyCheckboxRow(
                                    checked = menuState.exportOptions.approximateCoordinates,
                                    label = strings.text(UiTextWorld.EXPLORE_EXPORT_APPROX_COORDS),
                                    testTag = "explore-export-toggle-approx",
                                    onToggle = { checked ->
                                        menuState = menuState.copy(
                                            exportOptions = menuState.exportOptions.copy(approximateCoordinates = checked),
                                            notice = null,
                                            error = null,
                                        )
                                    },
                                )
                            }

                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth().testTag("explore-export-preview"),
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (exportPreview == null) {
                                        Text(
                                            text = strings.text(UiTextWorld.EXPLORE_EXPORT_STATE_LOADING),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    } else {
                                        Text(
                                            text = strings.text(UiTextWorld.EXPLORE_EXPORT_PREVIEW_TITLE, exportPreview.fileName),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                        Text(
                                            text = if (exportPreview.exportedCount > 0) {
                                                strings.text(
                                                    UiTextWorld.EXPLORE_EXPORT_PREVIEW_COUNT,
                                                    strings.integer(exportPreview.exportedCount.toLong()),
                                                )
                                            } else {
                                                strings.text(UiTextWorld.EXPLORE_EXPORT_PREVIEW_EMPTY)
                                            },
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.testTag("explore-export-preview-count"),
                                        )
                                        if (exportPreview.skippedUnmappedCount > 0) {
                                            Text(
                                                text = strings.text(
                                                    UiTextWorld.EXPLORE_EXPORT_PREVIEW_SKIPPED,
                                                    strings.integer(exportPreview.skippedUnmappedCount.toLong()),
                                                ),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        if (exportPreview.previewPlaceNames.isNotEmpty()) {
                                            Column(
                                                modifier = Modifier.fillMaxWidth().testTag("explore-export-preview-places"),
                                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                exportPreview.previewPlaceNames.forEach { name ->
                                                    Text(name, style = MaterialTheme.typography.bodyMedium,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                                                }
                                                val remaining = exportPreview.exportedCount - exportPreview.previewPlaceNames.size
                                                if (remaining > 0) Text(
                                                    "+" + strings.integer(remaining.toLong()),
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    menuState.notice?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.labelMedium,
                            color = TripventorySemanticColors.success,
                            modifier = Modifier.testTag("explore-share-notice"),
                        )
                    }
                    menuState.error?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.testTag("explore-share-error"),
                        )
                    }
                }
            },
            confirmButton = {
                when (menuState.tab) {
                    ExploreShareTab.AREA -> {
                        Button(
                            onClick = {
                                scope.launch {
                                    val copied = performAreaLinkCopy(areaBuildResult, ::copyText)
                                    menuState = if (copied) {
                                        menuState.copy(notice = strings.text(UiTextWorld.EXPLORE_SHARE_LINK_COPIED), error = null)
                                    } else {
                                        menuState.copy(notice = null, error = strings.text(UiTextWorld.EXPLORE_SHARE_LINK_COPY_FAILED))
                                    }
                                }
                            },
                            enabled = areaBuildResult is ExploreAreaLinkBuildResult.Ready,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("explore-share-copy-link"),
                        ) {
                            Text(strings.text(UiTextWorld.EXPLORE_SHARE_COPY_LINK))
                        }
                    }

                    ExploreShareTab.EXPORT -> {
                        val formatLabel = when (menuState.exportOptions.format) {
                            ExploreExportFormat.GPX -> "GPX"
                            ExploreExportFormat.KML -> "KML"
                            ExploreExportFormat.GEOJSON -> "GeoJSON"
                        }
                        Button(
                            onClick = {
                                val ok = performLocalExportHandoff(exportPreview, saveTextFile)
                                val fileName = exportPreview?.fileName.orEmpty()
                                menuState = if (ok) {
                                    menuState.copy(
                                        notice = strings.text(UiTextWorld.EXPLORE_EXPORT_SAVED, fileName),
                                        error = null,
                                    )
                                } else {
                                    menuState.copy(
                                        notice = null,
                                        error = strings.text(UiTextWorld.EXPLORE_EXPORT_FAILED),
                                    )
                                }
                            },
                            enabled = exportPreview != null && exportPreview.exportedCount > 0,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("explore-export-confirm"),
                        ) {
                            Text(strings.text(UiTextWorld.EXPLORE_EXPORT_ACTION, formatLabel))
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("explore-share-cancel"),
                ) {
                    Text(strings.text(UiText.COMMON_CANCEL))
                }
            },
        )
    }
}

@Composable
private fun PrivacyCheckboxRow(
    checked: Boolean,
    label: String,
    testTag: String,
    onToggle: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onToggle)
            .padding(vertical = 2.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = null,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}
