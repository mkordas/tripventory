package io.tripventory.compose.overview

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.QuickCaptureIcons
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.UiText
import io.tripventory.compose.story.EarthHorizonArt
import io.tripventory.compose.story.UiTextStory
import io.tripventory.shared.domain.DashboardDisplayState
import io.tripventory.shared.domain.DashboardUiState

/** Labels owned by the first-atlas entry (NH-01/02). */
internal object UiTextFirstAtlas {
    const val TITLE = "firstatlas.title"
    const val BODY = "firstatlas.body"
    const val IMPORT = "firstatlas.import"
    const val IMPORT_HINT = "firstatlas.import_hint"
    const val ADD_FLIGHT = "firstatlas.add_flight"
    const val MARK_PLACE = "firstatlas.mark_place"
    const val SKIP = "firstatlas.skip"
}

/**
 * Shows the first-atlas entry only for a loaded Overview that is genuinely empty. Loading, error and offline-unknown
 * states never show it, and a dismissal lasts for the current session only.
 */
internal fun firstAtlasEntryVisible(state: DashboardUiState, dismissed: Boolean): Boolean =
    !dismissed && state.displayState == DashboardDisplayState.EMPTY

/** Regular disclosure widgets must never flash during initial loading or the first-atlas entry. */
internal fun overviewDisclosuresVisible(
    state: DashboardUiState,
    dismissed: Boolean,
    isFirstRunOverview: Boolean,
    hasWidgetDeepLink: Boolean,
): Boolean = hasWidgetDeepLink ||
    (!isFirstRunOverview && (dismissed || state.displayState != DashboardDisplayState.LOADING))

/**
 * Night-flight first-run Travel Story entry (PR #849).
 *
 * Edge-to-edge composition directly on Tripventory's sole dark canvas: static orbital Earth horizon,
 * single headline, signature circular primary control (microphone when supported, writing icon when
 * voice is genuinely unavailable), balanced alternative tiles, and quiet manual/dismiss actions.
 * Adapts intentionally to both width and [viewportHeight] (including short phones, split-screen,
 * landscape, tablets, desktop, and 200% font scale) without shrinking touch targets below 48 dp.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FirstAtlasEntry(
    onImportFlights: () -> Unit,
    onAddFlight: () -> Unit,
    onMarkPlace: () -> Unit,
    onSkip: () -> Unit,
    onStartVoiceStory: (() -> Unit)? = null,
    onStartTextStory: (() -> Unit)? = null,
    viewportHeight: Dp = 844.dp,
    telemetryConsentSlot: @Composable () -> Unit = {},
    onPresented: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    val currentPresented = rememberUpdatedState(onPresented)
    val scheme = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    var showManualSheet by remember { mutableStateOf(false) }
    var reducedMotion by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val scale = coroutineContext[MotionDurationScale] ?: return@LaunchedEffect
        snapshotFlow { scale.scaleFactor }.collect { reducedMotion = it == 0f }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .testTag("first-atlas-entry")
            .onGloballyPositioned { coordinates ->
                if (coordinates.isAttached && !coordinates.boundsInWindow().isEmpty) currentPresented.value()
            }
    ) {
        val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val effectiveWidth = maxWidth.value / fontScale
        val effectiveHeight = viewportHeight.value / fontScale.coerceAtMost(1.35f)

        val landscapeSplit = maxWidth >= 600.dp && viewportHeight < 520.dp && effectiveWidth >= 500f
        val wide = landscapeSplit || (maxWidth >= 960.dp && maxWidth >= viewportHeight * 0.95f && effectiveWidth >= 700f)
        val compact = effectiveWidth < 360f
        val tightHeadline = effectiveWidth < 385f
        val shortScreen = viewportHeight < 700.dp || effectiveHeight < 640f
        val stackTiles = effectiveWidth < 340f || fontScale >= 1.3f

        // Reduce decorative Earth height first on shorter viewports; keep primary actions prominent.
        val heroHeight: Dp = when {
            landscapeSplit -> 118.dp
            wide && viewportHeight < 720.dp -> 200.dp
            wide -> 286.dp
            viewportHeight <= 650.dp -> 108.dp
            fontScale >= 1.8f -> 100.dp
            shortScreen -> 134.dp
            compact -> 148.dp
            maxWidth >= 700.dp -> 290.dp
            maxWidth >= 560.dp -> 248.dp
            // The navigation bar and global header consume viewport space. Reserve room for
            // both 48 dp secondary actions on normal phones by trimming only decorative art.
            effectiveWidth < 390f -> if (viewportHeight < 900.dp) 146.dp else 166.dp
            effectiveWidth < 413f -> if (viewportHeight < 900.dp) 166.dp else 186.dp
            else -> if (viewportHeight < 900.dp) 190.dp else 210.dp
        }
        val micSize: Dp = if (viewportHeight <= 650.dp) 68.dp else if (compact || shortScreen) 76.dp else 82.dp
        val sidePad: Dp = if (compact) 16.dp else 20.dp
        val sectionGap: Dp = when {
            viewportHeight <= 650.dp -> 10.dp
            shortScreen -> 14.dp
            else -> 22.dp
        }

        val headlineBlock: @Composable () -> Unit = {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = sidePad),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(if (shortScreen) 3.dp else 6.dp)
            ) {
                Text(
                    text = strings.text(UiText.APP_TAGLINE),
                    style = when {
                        landscapeSplit -> MaterialTheme.typography.headlineLarge.copy(fontSize = 30.sp, lineHeight = 36.sp, letterSpacing = (-0.3).sp)
                        wide -> MaterialTheme.typography.displaySmall.copy(fontSize = 38.sp, lineHeight = 44.sp, letterSpacing = (-0.5).sp)
                        viewportHeight <= 650.dp -> MaterialTheme.typography.headlineMedium.copy(fontSize = 27.sp, lineHeight = 32.sp, letterSpacing = (-0.3).sp)
                        compact || tightHeadline || shortScreen -> MaterialTheme.typography.headlineLarge.copy(fontSize = 30.sp, lineHeight = 36.sp, letterSpacing = (-0.3).sp)
                        else -> MaterialTheme.typography.displaySmall.copy(fontSize = 35.sp, lineHeight = 41.sp, letterSpacing = (-0.45).sp)
                    },
                    fontWeight = FontWeight.Bold,
                    color = scheme.onBackground,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() }
                )
                Text(
                    text = strings.text(
                        if (onStartVoiceStory != null || onStartTextStory != null) UiTextStory.ENTRY_INVITE
                        else UiTextFirstAtlas.BODY
                    ),
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontSize = if (shortScreen) 14.sp else 16.sp,
                        lineHeight = if (shortScreen) 20.sp else 23.sp
                    ),
                    color = scheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 2
                )
            }
        }

        val actionsBlock: @Composable (Modifier) -> Unit = { colModifier ->
            Column(
                modifier = colModifier.padding(horizontal = if (wide) 0.dp else sidePad),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                when {
                    onStartVoiceStory != null -> {
                        SignatureHeroCircleAction(
                            icon = QuickCaptureIcons.Mic,
                            label = strings.text(UiTextStory.ENTRY_START_VOICE),
                            hint = strings.text(UiTextStory.ENTRY_REVIEW_HINT),
                            size = micSize,
                            reducedMotion = reducedMotion,
                            onClick = onStartVoiceStory,
                            modifier = Modifier.testTag("first-atlas-story-voice")
                        )
                        Spacer(Modifier.height(sectionGap))
                        AlternativeActions(
                            stackVertically = stackTiles,
                            showTextTile = onStartTextStory != null,
                            shortScreen = shortScreen,
                            textLabel = strings.text(UiTextStory.ENTRY_WRITE_TILE),
                            importLabel = strings.text(UiTextFirstAtlas.IMPORT),
                            onTextClick = onStartTextStory ?: {},
                            onImportClick = onImportFlights
                        )
                    }

                    onStartTextStory != null -> {
                        // Voice genuinely unsupported: promote writing into the same signature circular hero
                        // action with zero duplicate text tile, keeping composition equally elevated.
                        SignatureHeroCircleAction(
                            icon = Icons.Filled.Edit,
                            label = strings.text(UiTextStory.ENTRY_WRITE_TILE),
                            hint = strings.text(UiTextStory.ENTRY_REVIEW_HINT),
                            size = micSize,
                            reducedMotion = reducedMotion,
                            onClick = onStartTextStory,
                            modifier = Modifier.testTag("first-atlas-story-text")
                        )
                        Spacer(Modifier.height(sectionGap))
                        AlternativeTile(
                            icon = TripventoryIcons.Flight,
                            label = strings.text(UiTextFirstAtlas.IMPORT),
                            onClick = onImportFlights,
                            fullRow = true,
                            shortScreen = shortScreen,
                            modifier = Modifier.fillMaxWidth().testTag("first-atlas-import")
                        )
                    }

                    else -> {
                        Button(
                            onClick = onImportFlights,
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .testTag("first-atlas-import")
                        ) {
                            Icon(TripventoryIcons.Flight, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.size(10.dp))
                            Text(
                                text = strings.text(UiTextFirstAtlas.IMPORT),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = strings.text(UiTextFirstAtlas.IMPORT_HINT),
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                Spacer(Modifier.height(if (shortScreen) 2.dp else 10.dp))
                TextButton(
                    onClick = { showManualSheet = true },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("first-atlas-add-manual")
                ) {
                    Text(
                        text = strings.text(UiTextStory.ENTRY_ADD_MANUALLY),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = scheme.primary
                    )
                }
                TextButton(
                    onClick = {
                        focus.clearFocus(force = true)
                        onSkip()
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("first-atlas-skip")
                ) {
                    Text(
                        text = strings.text(
                            if (onStartVoiceStory != null || onStartTextStory != null) UiTextStory.ENTRY_EXPLORE_FIRST
                            else UiTextFirstAtlas.SKIP
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant
                    )
                }
                telemetryConsentSlot()
            }
        }

        val veryShortScreen = viewportHeight <= 650.dp
        if (wide) {
            val minContentHeight = if (landscapeSplit) 0.dp else (viewportHeight - 110.dp).coerceAtLeast(0.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = minContentHeight)
                    .padding(horizontal = if (landscapeSplit) 24.dp else 36.dp, vertical = if (landscapeSplit) 12.dp else 20.dp),
                horizontalArrangement = Arrangement.spacedBy(if (landscapeSplit) 28.dp else 52.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f).widthIn(max = 540.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(if (landscapeSplit) 8.dp else 14.dp)
                ) {
                    EarthHorizonArt(height = heroHeight, fadeEdges = true, modifier = Modifier.fillMaxWidth())
                    headlineBlock()
                }
                actionsBlock(Modifier.widthIn(min = 320.dp, max = 420.dp))
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = if (shortScreen) 4.dp else 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                EarthHorizonArt(height = heroHeight, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(if (veryShortScreen) 2.dp else if (shortScreen) 6.dp else 10.dp))
                headlineBlock()
                Spacer(Modifier.height(if (veryShortScreen) 6.dp else sectionGap))
                actionsBlock(Modifier.widthIn(max = 440.dp).fillMaxWidth())
            }
        }
    }

    if (showManualSheet) {
        ModalBottomSheet(
            onDismissRequest = { showManualSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = scheme.surfaceContainer,
            contentColor = scheme.onSurface,
            modifier = Modifier.testTag("first-atlas-manual-sheet")
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 480.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = strings.text(UiTextStory.ENTRY_ADD_MANUALLY),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(bottom = 8.dp).semantics { heading() }
                )
                ManualOptionRow(
                    icon = TripventoryIcons.Flight,
                    title = strings.text(UiTextFirstAtlas.ADD_FLIGHT),
                    onClick = {
                        focus.clearFocus(force = true)
                        showManualSheet = false
                        onAddFlight()
                    },
                    testTag = "first-atlas-add-flight"
                )
                HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.45f))
                ManualOptionRow(
                    icon = Icons.Filled.Place,
                    title = strings.text(UiTextFirstAtlas.MARK_PLACE),
                    onClick = {
                        focus.clearFocus(force = true)
                        showManualSheet = false
                        onMarkPlace()
                    },
                    testTag = "first-atlas-mark-place"
                )
                HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.45f))
                ManualOptionRow(
                    icon = Icons.Filled.Add,
                    title = strings.text(UiTextFirstAtlas.IMPORT),
                    subtitle = strings.text(UiTextFirstAtlas.IMPORT_HINT),
                    onClick = {
                        focus.clearFocus(force = true)
                        showManualSheet = false
                        onImportFlights()
                    },
                    testTag = "first-atlas-manual-import"
                )
            }
        }
    }
}

@Composable
private fun SignatureHeroCircleAction(
    icon: ImageVector,
    label: String,
    hint: String,
    size: Dp,
    reducedMotion: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 0.97f else 1f,
        animationSpec = tween(durationMillis = if (pressed) 90 else 160)
    )
    val haloSize = size + 22.dp
    // Cohesive blue-to-lavender signature surface anchored to Tripventory's dark palette.
    val buttonBrush = remember {
        Brush.linearGradient(
            colors = listOf(Color(0xFF7B98FF), Color(0xFF9C9BF8), Color(0xFF7BCFE9))
        )
    }
    val ambientHalo = remember {
        Brush.radialGradient(
            0.0f to Color(0xFF879CF3).copy(alpha = 0.22f),
            0.64f to Color(0xFF6DD4F8).copy(alpha = 0.08f),
            1.0f to Color.Transparent
        )
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClickLabel = label,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                }
            )
            .semantics(mergeDescendants = true) { contentDescription = label }
            .padding(horizontal = 16.dp, vertical = 4.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(haloSize)
        ) {
            // Soft static atmospheric halo (never pulses at idle).
            Box(
                modifier = Modifier
                    .size(haloSize)
                    .background(ambientHalo, CircleShape)
            )
            if (focused) {
                Box(
                    modifier = Modifier
                        .size(size + 10.dp)
                        .border(2.dp, scheme.primary, CircleShape)
                )
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(size)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                    .clip(CircleShape)
                    .background(buttonBrush)
                    .border(
                        width = 0.75.dp,
                        brush = Brush.verticalGradient(
                            colors = listOf(Color.White.copy(alpha = 0.34f), Color.Transparent)
                        ),
                        shape = CircleShape
                    )
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = Color(0xFF0A1121),
                    modifier = Modifier.size(32.dp)
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp, lineHeight = 24.sp),
            fontWeight = FontWeight.SemiBold,
            color = scheme.onBackground,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = hint,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 18.sp),
            color = scheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun AlternativeActions(
    stackVertically: Boolean,
    showTextTile: Boolean,
    shortScreen: Boolean,
    textLabel: String,
    importLabel: String,
    onTextClick: () -> Unit,
    onImportClick: () -> Unit
) {
    if (!showTextTile) {
        AlternativeTile(
            icon = TripventoryIcons.Flight,
            label = importLabel,
            onClick = onImportClick,
            fullRow = true,
            shortScreen = shortScreen,
            modifier = Modifier.fillMaxWidth().testTag("first-atlas-import")
        )
        return
    }
    if (stackVertically) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            AlternativeTile(
                icon = Icons.Filled.Edit,
                label = textLabel,
                onClick = onTextClick,
                fullRow = true,
                shortScreen = shortScreen,
                modifier = Modifier.fillMaxWidth().testTag("first-atlas-story-text")
            )
            AlternativeTile(
                icon = TripventoryIcons.Flight,
                label = importLabel,
                onClick = onImportClick,
                fullRow = true,
                shortScreen = shortScreen,
                modifier = Modifier.fillMaxWidth().testTag("first-atlas-import")
            )
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            AlternativeTile(
                icon = Icons.Filled.Edit,
                label = textLabel,
                onClick = onTextClick,
                fullRow = false,
                shortScreen = shortScreen,
                modifier = Modifier.weight(1f).fillMaxHeight().testTag("first-atlas-story-text")
            )
            AlternativeTile(
                icon = TripventoryIcons.Flight,
                label = importLabel,
                onClick = onImportClick,
                fullRow = false,
                shortScreen = shortScreen,
                modifier = Modifier.weight(1f).fillMaxHeight().testTag("first-atlas-import")
            )
        }
    }
}

@Composable
private fun AlternativeTile(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    fullRow: Boolean,
    shortScreen: Boolean,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = scheme.surfaceContainerLow,
        border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = modifier.heightIn(min = if (fullRow) { if (shortScreen) 48.dp else 56.dp } else { if (shortScreen) 80.dp else 90.dp })
    ) {
        if (fullRow) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = if (shortScreen) 10.dp else 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(icon, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(21.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, lineHeight = 20.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurface
                )
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth().padding(15.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.Start
            ) {
                Icon(icon, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(21.dp))
                Spacer(Modifier.height(10.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, lineHeight = 20.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurface
                )
            }
        }
    }
}

@Composable
private fun ManualOptionRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit,
    testTag: String
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(testTag)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(icon, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(22.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = scheme.onSurface
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant
                )
            }
        }
    }
}
