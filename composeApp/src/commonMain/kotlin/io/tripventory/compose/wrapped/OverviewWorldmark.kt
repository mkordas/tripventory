package io.tripventory.compose.wrapped

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UnvisitedTimelineReader
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextWrapped
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.privateHistoryFrame
import io.tripventory.compose.privateAirportHistoryKeys
import io.tripventory.compose.PrivateHistoryProjection
import io.tripventory.compose.isAuthoritativeDenial
import io.tripventory.compose.OfflineMode
import io.tripventory.shared.api.AchievementsDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.domain.wrapped.AtlasRings
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.builtins.ListSerializer

private val emblemSize = 72.dp

internal val worldmarkPrivateScopes = privateAirportHistoryKeys + listOf(
    OfflineReadCache.KEY_FLIGHT_BRIEFING_HISTORY_SCOPE,
    OfflineReadCache.KEY_COUNTRIES_PROGRESS,
    OfflineReadCache.KEY_TOP_SIGHTS,
    OfflineReadCache.KEY_ROAD_TRIPS,
    OfflineReadCache.KEY_WRAPPED_ACHIEVEMENTS,
)


@Composable
internal fun OverviewTitle(
    /** A returning traveller's recorded state (D8), blank while unknown; null shows the tagline of the empty state. */
    headline: String?,
    edit: @Composable () -> Unit = {},
    worldmark: @Composable () -> Unit,
) {
    Row(
        // The asynchronous history snapshot must not push the atlas down during zoom.
        modifier = Modifier.fillMaxWidth().heightIn(min = emblemSize),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            headline ?: LocalUiStrings.current.text(UiText.APP_TAGLINE),
            modifier = Modifier.weight(1f).testTag("overview-headline"),
            style = if (headline == null) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )
        edit()
        // Keep the same line breaks when the compact emblem becomes available.
        Box(Modifier.widthIn(min = emblemSize), contentAlignment = Alignment.CenterEnd) { worldmark() }
    }
}

/**
 * The small Worldmark on the Overview (TV-351). Local history renders immediately, independently of network refreshes.
 * It shows nothing when no travel evidence is available and opens the ring detail card when tapped.
 */
@Composable
internal fun OverviewWorldmark(
    api: TravelDataApi, readCache: OfflineReadCache, accountNamespace: String, airportCatalogue: AirportOfflineCatalogue?,
    aircraftTypeApi: io.tripventory.compose.AircraftTypeApi?, refreshKey: Any?,
    cataloguePending: Boolean, hasVisits: Boolean, localRevision: Int = 0, showLabel: Boolean = false,
    worldmark: WorldmarkReturn, navigate: (AppRoute) -> Unit,
    timelineReader: UnvisitedTimelineReader? = null,
) {
    val strings = LocalUiStrings.current
    val timelineKey = OfflineReadCache.KEY_VISIT_TIMELINE
    val privateFrame = privateHistoryFrame(readCache, worldmarkPrivateScopes)
    if (privateFrame.denied) return
    var snapshot by remember(accountNamespace, readCache, privateFrame.key) {
        mutableStateOf<PrivateHistoryProjection<WorldmarkSnapshot>?>(null)
    }
    var labels by remember(accountNamespace, readCache) { mutableStateOf(emptyMap<String, String>()) }
    var achievements by remember(accountNamespace, readCache, privateFrame.key) {
        mutableStateOf(readCache.load(OfflineReadCache.KEY_WRAPPED_ACHIEVEMENTS, AchievementsDto.serializer()))
    }
    var catalogueRevision by remember(accountNamespace) { mutableStateOf(0) }
    // Local writes reproject the emblem, but do not cause repeated network reads.
    LaunchedEffect(api, accountNamespace, readCache, aircraftTypeApi, refreshKey, strings.language, privateFrame.key) {
        val stamp = readCache.privateReadRevocations.value
        fun current() = worldmarkPrivateScopes.all {
            !readCache.privateReadDenied(it) && stamp.currentFor(readCache.privateReadRevocations.value, it)
        }
        if (OfflineMode.disconnected.value) return@LaunchedEffect
        delay(300)
        if (!current() || OfflineMode.disconnected.value) return@LaunchedEffect
        val key = OfflineReadCache.KEY_WRAPPED_ACHIEVEMENTS
        val attempt = readCache.beginPrivateRead(key)
        val result = cancellableRunCatching { api.achievements() }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (!current() || !readCache.currentPrivateRead(key, attempt)) return@LaunchedEffect
        val dto = result.getOrNull()?.copy(checklistLanguage = strings.language.code)
        if (dto != null && readCache.grantWrappedAchievements(attempt, dto)) {
            if (current() && readCache.currentPrivateRead(key, attempt)) achievements = dto
        } else if (isAuthoritativeDenial(result.exceptionOrNull())) {
            achievements = null
            readCache.resolvePrivateRead(key, attempt, false, listOf(key))
        }
        if (!current() || OfflineMode.disconnected.value) return@LaunchedEffect
        refreshWrappedAircraftTiers(readCache, aircraftTypeApi) { if (current()) labels = it }
        if (current()) catalogueRevision++
    }
    val airportRevision = airportCatalogue?.revision?.collectAsState()?.value
    LaunchedEffect(accountNamespace, readCache, airportCatalogue, airportRevision, achievements, localRevision, catalogueRevision, cataloguePending, refreshKey, privateFrame.key, strings.language) {
        val stamp = readCache.privateReadRevocations.value
        val found = cancellableRunCatching {
            val places = WorldmarkPlaces()
            val input = loadWrappedInput(achievements ?: AchievementsDto(), readCache, airportCatalogue, worldmark = places, language = strings.language)
            val resolved = if (input.aircraftCatalogue.isNullOrEmpty() && labels.isNotEmpty()) {
                input.copy(aircraftCatalogue = labels.keys)
            } else input
            WorldmarkSnapshot(resolved, places)
        }.getOrNull()
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (found != null) {
            val next = PrivateHistoryProjection(readCache, stamp, found)
            if (next.visible(readCache, worldmarkPrivateScopes) != null) snapshot = next
        }
    }
    var showCard by remember(accountNamespace) { mutableStateOf(worldmark.position != null) }
    // A ground visit may be the only evidence for showing the emblem, even before History is opened.
    if (showCard || hasVisits) {
        LaunchedEffect(accountNamespace, readCache, api, refreshKey, privateFrame.key, timelineReader) {
            val serializer = ListSerializer(VisitTimelineEntryDto.serializer())
            val key = OfflineReadCache.KEY_VISIT_TIMELINE
            if (readCache.load(key, serializer) == null && !readCache.privateReadDenied(key) && !OfflineMode.disconnected.value) {
                val stamp = readCache.privateReadRevocations.value
                if (timelineReader != null) {
                    val read = timelineReader.readAutomatic(stamp, refreshExisting = true) { api.listVisitTimeline() }
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    if (read?.visible(readCache, listOf(key)) != null) catalogueRevision++
                    return@LaunchedEffect
                }
                val attempt = readCache.beginPrivateRead(key)
                val result = cancellableRunCatching { api.listVisitTimeline() }
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (stamp.accountEpoch != readCache.privateReadRevocations.value.accountEpoch ||
                    !readCache.currentPrivateRead(key, attempt)) return@LaunchedEffect
                val entries = result.getOrNull()
                if (entries != null && readCache.grantVisitTimeline(attempt, entries)) catalogueRevision++
                else if (isAuthoritativeDenial(result.exceptionOrNull())) {
                    readCache.resolvePrivateRead(key, attempt, false, listOf(key, OfflineReadCache.KEY_VISITS))
                }
            }
        }
    }
    val current = snapshot?.visible(readCache, worldmarkPrivateScopes) ?: return
    val rings = current.rings
    if (!AtlasRings.hasAnything(rings)) return
    if (showCard) WorldmarkCard(current, labels, worldmark, navigate) {
        worldmark.clear()
        showCard = false
    }
    val title = strings.text(UiTextWrapped.WORLDMARK_OPEN)
    val focus = LocalFocusManager.current
    val labeled = showLabel && LocalDensity.current.fontScale <= 1.3f
    Row(
        modifier = Modifier.clip(RoundedCornerShape(28.dp))
            .clickable(
                role = Role.Button,
                onClickLabel = strings.text(UiTextWrapped.WORLDMARK_OPEN_HINT),
                onClick = { focus.clearFocus(force = true); showCard = true }
            )
            .semantics {
                contentDescription = (listOf(title) + rings.map { worldmarkRingDescription(it, strings) }).joinToString(". ")
            }
            .testTag("overview-worldmark"),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (labeled) {
            Text(
                title,
                modifier = Modifier.padding(start = 12.dp).widthIn(max = 160.dp),
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
        }
        Box(
            Modifier.size(emblemSize)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Canvas(Modifier.size(62.dp).testTag("overview-worldmark-rings")) {
                drawWorldmark(
                    rings, Offset(size.width / 2f, size.height / 2f), minOf(size.width, size.height) / 2f,
                    scale = 0.75f * density, trackAlpha = 0.46f, useDomainColors = true
                )
            }
        }
    }
}
