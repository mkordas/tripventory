package io.tripventory.compose

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import io.tripventory.compose.explore.parseIsoDate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.common.userFacingError
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.icons.CollectibleEmblems
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.DiscoveryPromptDto
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.offline.airports.displayRarity
import io.tripventory.shared.domain.intelligence.DiscoveryPromptKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * TV-256 Discovery Inbox: dismissible Tier C questions derived from the user's flights, shown as a short, animated
 * run of cards with a progress bar. Connection prompts are answered through the existing stay override; a sight prompt can
 * register a visit (the user confirms or edits the suggested date first). Nothing is applied automatically.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DiscoveryPromptsSection(
    api: FlightApi,
    refreshKey: Int,
    strings: UiStrings,
    airports: Map<String, AirportSnapshotEntryDto> = emptyMap(),
    travelApi: TravelDataApi? = null,
    navigation: DiscoveryNavigation? = null,
    onOpenFlight: ((String) -> Unit)? = null,
    onFlightChanged: (() -> Unit)? = null,
    onMessage: (String) -> Unit = {},
    onError: (String) -> Unit = {},
    onCountChanged: (Int) -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    var prompts by remember(api) { mutableStateOf<List<DiscoveryPromptDto>>(emptyList()) }
    var busyKey by remember(api) { mutableStateOf<String?>(null) }
    var leaving by remember(api) { mutableStateOf<Set<String>>(emptySet()) }
    var radiusKm by remember(api) { mutableStateOf(100) }
    var nextRadiusKm by remember(api) { mutableStateOf<Int?>(null) }
    var loaded by remember(api) { mutableStateOf(false) }
    var answered by remember(api) { mutableStateOf(0) }
    var visitFor by remember(api) { mutableStateOf<DiscoveryPromptDto?>(null) }
    var airportCard by remember(api) { mutableStateOf<String?>(null) }
    var sightCard by remember(api) { mutableStateOf<DiscoveryPromptLogic.Segment.Sight?>(null) }
    var sightCardCategory by remember(api) { mutableStateOf(CollectibleCategory.LANDMARK) }

    suspend fun reload() {
        runCatching { api.discoveryPrompts(radiusKm) }
            .onSuccess {
                prompts = it.prompts
                leaving = emptySet()
                nextRadiusKm = it.nextRadiusKm
                loaded = true
                onCountChanged(it.prompts.size)
            }
            .onFailure { onError(strings.text(UiTextDiscovery.LOAD_FAILED)) }
    }

    /** Animates a card out, then refreshes the list from the server. */
    fun answer(prompt: DiscoveryPromptDto, action: suspend () -> Result<Unit>, successMessage: String, changedFlights: Boolean) {
        busyKey = prompt.key
        scope.launch {
            action()
                .onSuccess {
                    answered++
                    leaving = leaving + prompt.key
                    onMessage(successMessage)
                    if (changedFlights) onFlightChanged?.invoke()
                    delay(280)
                }
                .onFailure { onError(userFacingError(it, strings.text(UiText.GENERIC_ERROR)).message) }
            reload()
            busyKey = null
        }
    }

    LaunchedEffect(api, refreshKey, radiusKm) { reload() }

    // Nothing to ask and nothing wider to try (fewer than two flights, or not loaded): stay out of the way.
    if (!loaded || (prompts.isEmpty() && nextRadiusKm == null && radiusKm == 100 && answered == 0)) return

    val total = answered + prompts.size
    val progress by animateFloatAsState(
        targetValue = if (total == 0) 0f else answered.toFloat() / total,
        animationSpec = tween(450),
        label = "discovery-progress"
    )

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().testTag("discovery-prompts")
    ) {
        Column(
            Modifier
                .background(
                    Brush.verticalGradient(
                        listOf(MaterialTheme.colorScheme.surfaceContainerHigh, Color.Transparent)
                    )
                )
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBadge(Icons.Default.Star, MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.onSurfaceVariant)
                Column(Modifier.weight(1f)) {
                    Text(strings.text(UiTextDiscovery.TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        strings.text(UiTextDiscovery.SUBTITLE),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (prompts.isNotEmpty()) {
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                        Text(
                            prompts.size.toString(),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
            if (answered > 0) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth().clip(CircleShape).testTag("discovery-progress")
                    )
                    Text(
                        strings.text(UiTextDiscovery.PROGRESS, answered, total),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            prompts.forEachIndexed { index, prompt ->
                PromptCard(
                    prompt = prompt,
                    index = index,
                    leaving = prompt.key in leaving,
                    busy = busyKey == prompt.key,
                    strings = strings,
                    onOpenFlight = onOpenFlight,
                    navigation = navigation,
                    airportTier = { iata -> airports[iata]?.displayRarity()?.tier },
                    onAirport = { airportCard = it },
                    onSight = { sight, category -> sightCard = sight; sightCardCategory = category },
                    onAnswerStay = { mode ->
                        answer(
                            prompt,
                            { runCatching { api.setFlightStayOverride(prompt.flightId, mode) } },
                            strings.text(UiTextDiscovery.SAVED_NOTICE),
                            changedFlights = true
                        )
                    },
                    onVisited = { visitFor = prompt },
                    onDismiss = {
                        answer(
                            prompt,
                            { runCatching { api.dismissDiscoveryPrompt(prompt.key) } },
                            strings.text(UiTextDiscovery.DISMISSED_NOTICE),
                            changedFlights = false
                        )
                    }
                )
            }

            AnimatedVisibility(
                visible = prompts.isEmpty(),
                enter = fadeIn(tween(300)) + scaleIn(spring(dampingRatio = Spring.DampingRatioMediumBouncy), initialScale = 0.8f),
                exit = fadeOut()
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(40.dp)
                    )
                    Text(strings.text(UiTextDiscovery.ALL_DONE), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    if (radiusKm > 100) {
                        Text(
                            strings.text(UiTextDiscovery.NOTHING_MORE, radiusKm),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("discovery-nothing-more")
                        )
                    }
                    nextRadiusKm?.let { next ->
                        Button(
                            onClick = { radiusKm = next; answered = 0 },
                            modifier = Modifier.testTag("discovery-ask-more")
                        ) { Text(strings.text(UiTextDiscovery.ASK_MORE, next)) }
                    }
                }
            }
        }
    }

    airportCard?.let { iata -> AirportChipDialog(iata, airports, strings) { airportCard = null } }
    sightCard?.let { sight ->
        val sightId = sight.sightId
        if (sightId != null) {
            SightChipDialog(sightId, sight.name, sightCardCategory, sight.unesco, travelApi, strings, navigation?.openEntity) { sightCard = null }
        }
    }

    visitFor?.let { prompt ->
        VisitSheet(
            prompt = prompt,
            strings = strings,
            onDismissRequest = { visitFor = null },
            onSave = { date -> api.registerDiscoveryVisit(DiscoveryPromptLogic.visitRequest(prompt, date)) },
            onSaved = {
                visitFor = null
                answer(prompt, { Result.success(Unit) }, strings.text(UiTextDiscovery.VISIT_SAVED), changedFlights = true)
            }
        )
    }
}

@Composable
private fun IconBadge(icon: ImageVector, container: Color, content: Color) {
    Box(
        Modifier.size(40.dp).clip(CircleShape).background(container),
        contentAlignment = Alignment.Center
    ) { Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(22.dp)) }
}

private val CompactPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp)
private val CompactHeight = 34.dp

/** The buttons of a prompt card are small and quiet: one filled primary action, outlined alternatives, a plain text dismiss. */
@Composable
private fun CompactButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable () -> Unit) {
    Button(onClick = onClick, enabled = enabled, contentPadding = CompactPadding, modifier = modifier.height(CompactHeight)) {
        ProvideTextStyle(MaterialTheme.typography.labelLarge) { content() }
    }
}

@Composable
private fun CompactOutlinedButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable () -> Unit) {
    OutlinedButton(onClick = onClick, enabled = enabled, contentPadding = CompactPadding, modifier = modifier.height(CompactHeight)) {
        ProvideTextStyle(MaterialTheme.typography.labelLarge) { content() }
    }
}

@Composable
private fun CompactTextButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, contentPadding = CompactPadding, modifier = modifier.height(CompactHeight)) {
        ProvideTextStyle(MaterialTheme.typography.labelLarge) { content() }
    }
}


@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PromptCard(
    prompt: DiscoveryPromptDto,
    index: Int,
    leaving: Boolean,
    busy: Boolean,
    strings: UiStrings,
    onOpenFlight: ((String) -> Unit)?,
    navigation: DiscoveryNavigation?,
    airportTier: (String) -> RarityTier?,
    onAirport: (String) -> Unit,
    onSight: (DiscoveryPromptLogic.Segment.Sight, CollectibleCategory) -> Unit,
    onAnswerStay: (String) -> Unit,
    onVisited: () -> Unit,
    onDismiss: () -> Unit
) {
    // Cards float in one after another instead of all at once.
    var entered by remember(prompt.key) { mutableStateOf(false) }
    LaunchedEffect(prompt.key) {
        delay(index * 80L)
        entered = true
    }
    val kind = DiscoveryPromptLogic.kindOf(prompt)
    val pin = DiscoveryPromptLogic.pinOf(prompt)
    val (icon, container, content) = when (kind) {
        DiscoveryPromptKind.NEARBY_WONDER -> Triple(
            CollectibleEmblems.of(pin),
            MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.onSurfaceVariant
        )
        DiscoveryPromptKind.OPEN_JAW_GAP -> Triple(TripventoryIcons.Route, MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
        else -> Triple(TripventoryIcons.Flight, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
    }
    AnimatedVisibility(
        visible = entered && !leaving,
        enter = fadeIn(tween(320)) + slideInVertically(tween(320)) { it / 3 } + expandVertically(tween(320)),
        exit = fadeOut(tween(220)) + slideOutHorizontally(tween(260)) { it / 2 } + shrinkVertically(tween(260))
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp,
            shadowElevation = 1.dp,
            border = BorderStroke(1.dp, container),
            modifier = Modifier.fillMaxWidth().testTag("discovery-prompt-${prompt.kind.lowercase()}")
        ) {
            Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (kind == DiscoveryPromptKind.NEARBY_WONDER) {
                    PlaceArt(
                        artKey = prompt.artKey,
                        category = pin,
                        state = InkState.GHOST,
                        size = 40.dp,
                        reducedMotion = true,
                        contentDescription = prompt.args.firstOrNull(),
                        modifier = Modifier.testTag("discovery-prompt-art")
                    )
                } else {
                    IconBadge(icon, container, content)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    DiscoveryPromptContent(
                        prompt = prompt,
                        strings = strings,
                        sightCategory = pin,
                        airportTier = airportTier,
                        onAirport = onAirport,
                        onSight = { sight -> onSight(sight, pin) },
                        modifier = Modifier.testTag("discovery-sentence"),
                        showSightIcon = false
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (DiscoveryPromptLogic.canAnswerStay(prompt)) {
                            CompactButton(
                                enabled = !busy,
                                onClick = { onAnswerStay("COUNT") },
                                modifier = Modifier.testTag("discovery-answer-count")
                            ) { Text(strings.text(UiTextDiscovery.ACTION_STAY)) }
                            CompactOutlinedButton(
                                enabled = !busy,
                                onClick = { onAnswerStay("TRANSIT") },
                                modifier = Modifier.testTag("discovery-answer-transit")
                            ) { Text(strings.text(UiTextDiscovery.ACTION_TRANSIT)) }
                        } else {
                            if (DiscoveryPromptLogic.canFillGap(prompt) && navigation != null) {
                                CompactButton(onClick = navigation.addFlight, modifier = Modifier.testTag("discovery-add-flight")) {
                                    Text(strings.text(UiTextDiscovery.ACTION_ADD_FLIGHT))
                                }
                                CompactOutlinedButton(onClick = navigation.addPastTrip, modifier = Modifier.testTag("discovery-add-trip")) {
                                    Text(strings.text(UiTextDiscovery.ACTION_ADD_TRIP))
                                }
                                if (DiscoveryPromptLogic.canAddAirportTrip(prompt)) {
                                    CompactOutlinedButton(
                                        onClick = { navigation.addAirportTrip(DiscoveryPromptLogic.airportTripStops(prompt)) },
                                        modifier = Modifier.testTag("discovery-add-airport-trip")
                                    ) { Text(strings.text(UiTextDiscovery.ACTION_ADD_AIRPORT_TRIP)) }
                                }
                            }
                            if (DiscoveryPromptLogic.canRegisterVisit(prompt)) {
                                DiscoveryVisitButton(
                                    enabled = !busy,
                                    onClick = onVisited,
                                    label = strings.text(UiTextDiscovery.ACTION_VISITED),
                                    modifier = Modifier.testTag("discovery-visited")
                                )
                            }
                            if (onOpenFlight != null) {
                                CompactOutlinedButton(
                                    onClick = { onOpenFlight(prompt.flightId) },
                                    modifier = Modifier.testTag("discovery-open-flight")
                                ) { Text(strings.text(UiTextDiscovery.ACTION_OPEN)) }
                            }
                        }
                        CompactTextButton(
                            enabled = !busy,
                            onClick = onDismiss,
                            modifier = Modifier.testTag("discovery-dismiss")
                        ) {
                            Text(strings.text(if (DiscoveryPromptLogic.canFillGap(prompt)) UiTextDiscovery.ACTION_ACCEPT else UiTextDiscovery.ACTION_DISMISS))
                        }
                    }
                }
            }
        }
    }
}

/** Registers a visit to the sight: the date is prefilled with the earliest realistic arrival and stays editable. */
@Composable
internal fun VisitSheet(
    prompt: DiscoveryPromptDto,
    strings: UiStrings,
    onDismissRequest: () -> Unit,
    onSave: suspend (String) -> Unit,
    onSaved: () -> Unit
) {
    var date by remember(prompt.key) { mutableStateOf(prompt.suggestedDate.orEmpty()) }
    var saving by remember(prompt.key) { mutableStateOf(false) }
    var saveError by remember(prompt.key) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val valid = parseIsoDate(date) != null
    val focus = LocalFocusManager.current
    // Keep the modal layout outside the page's text selection hierarchy.
    androidx.compose.foundation.text.selection.DisableSelection {
        AlertDialog(
            onDismissRequest = { if (!saving) onDismissRequest() },
            modifier = Modifier.testTag("discovery-visit-sheet"),
            title = { Text(prompt.args.firstOrNull() ?: strings.text(UiTextDiscovery.VISIT_TITLE), fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(strings.text(UiTextDiscovery.VISIT_TITLE), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    DiscoveryPromptLogic.visitHint(strings, prompt)?.let {
                        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                            Text(it, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    StepDateField(value = date, onValueChange = { date = it }, label = strings.text(UiTextDiscovery.VISIT_DATE), tag = "discovery-visit-date", optional = false)
                    if (!valid) {
                        Text(strings.text(UiTextDiscovery.VISIT_DATE_INVALID), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    saveError?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("discovery-visit-error"))
                    }
                    if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(
                    enabled = valid && !saving,
                    onClick = {
                        if (!saving) {
                            val confirmedDate = parseIsoDate(date)?.toString()
                            if (confirmedDate != null) {
                                saving = true
                                saveError = null
                                focus.clearFocus(force = true)
                                scope.launch {
                                    try {
                                        onSave(confirmedDate)
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (failure: Exception) {
                                        saveError = userFacingError(failure, strings.text(UiText.GENERIC_ERROR)).message
                                        saving = false
                                        return@launch
                                    }
                                    onSaved()
                                }
                            }
                        }
                    },
                    modifier = Modifier.testTag("discovery-visit-save")
                ) { Text(strings.text(UiTextDiscovery.VISIT_SAVE)) }
            },
            dismissButton = { TextButton(enabled = !saving, onClick = onDismissRequest) { Text(strings.text(UiText.COMMON_CANCEL)) } }
        )
    }
}
