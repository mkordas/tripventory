package io.tripventory.compose.explore.map

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.OfflineMode
import io.tripventory.shared.earth.EarthImageryDescriptor
import kotlin.time.Clock

/**
 * Layer choice, disclosure consent and imagery evidence for one interactive map. Every Earth surface
 * shares this so there is a single admission rule. Nothing is requested before an imagery layer is confirmed.
 */
internal class EarthLayerSession(
    val layer: ExploreLayer,
    val requestedBasemap: Basemap,
    /** Null when the offline Atlas is all there is to draw. */
    val basemapSlot: (@Composable (MapCameraState, Modifier) -> Unit)?,
    private val layers: List<ExploreLayer>,
    val descriptors: Set<EarthImageryDescriptor>,
    val imageryOn: Boolean,
    private val synthetic: Boolean,
    private val credits: List<EarthCreditEntry>,
    private val coverage: ImageryCoverage,
    private val online: Boolean,
    /** Credits of the raster map on screen: the live provider, saved regions, or both. */
    private val rasterCredits: List<TileCredit>,
    /** Saved map regions; null while no reviewed source allows them. */
    val offlineRegions: OfflineRegions?,
    private val onSelect: (ExploreLayer) -> Unit,
) {
    val imagerySelectable: Boolean get() = layers.isNotEmpty()

    /** Chooser, coverage badge and credit, always outside the projected map and its markers. */
    @Composable
    fun ColumnScope.Controls(zoom: Double, chooserModifier: Modifier = Modifier) {
        val strings = LocalUiStrings.current
        // Loading tiles must not push the map's origin down under the mouse pointer.
        ExploreLayerChooser(layers, layer, onSelect = onSelect, displayDescriptors = descriptors,
            modifier = chooserModifier.align(Alignment.Start))
        if (synthetic && imageryOn) {
            Text("SYNTHETIC TEST IMAGE · NOT SATELLITE DATA", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp).testTag("earth-synthetic-label"))
        }
        val currentCredits = credits.filter { entry -> imageryOn && online && descriptors.any {
            it.sourceId == entry.sourceId && it.edition == entry.edition
        } }
        val showRasterAttribution = layer == ExploreLayer.MAP && rasterCredits.isNotEmpty() &&
            resolveEffectiveBasemap(requestedBasemap, zoom, basemapSlot != null) == Basemap.OSM
        val noImagery = layer.imagery && imageryOn && (coverage == ImageryCoverage.NONE ||
            resolveEffectiveBasemap(requestedBasemap, zoom, basemapSlot != null) != Basemap.OSM)
        val partialImagery = imageryOn && online && coverage == ImageryCoverage.PARTIAL
        if (showRasterAttribution || imageryOn || currentCredits.isNotEmpty() || noImagery || partialImagery) {
            Row(Modifier.align(Alignment.Start).fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                if (showRasterAttribution) RasterAttribution(rasterCredits, Modifier)
                if (noImagery || partialImagery) {
                    Text(
                        strings.text(if (noImagery) EarthLayerText.UNAVAILABLE else EarthLayerText.PARTIAL),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f, fill = false).padding(horizontal = 12.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite }
                            .testTag(if (noImagery) {
                                if (coverage == ImageryCoverage.NONE) "explore-layer-unavailable"
                                else "explore-layer-zoom-unavailable"
                            } else "explore-layer-partial"),
                    )
                }
                EarthCredit(currentCredits)
            }
        }
    }
}

/**
 * @param active false while the surface is hidden; imagery requests stop.
 * @param windowMode non-null in the in-flight window, which stays offline.
 * @param defaultLayer optional initial layer override (e.g. [ExploreLayer.ATLAS] for offline-first surfaces).
 */
@Composable
internal fun rememberEarthLayerSession(
    active: Boolean,
    windowMode: Any?,
    territoryOptions: AtlasTerritoryOptions,
    mapControlsBounds: Rect? = null,
    defaultLayer: ExploreLayer? = null,
): EarthLayerSession {
    val inFlight = windowMode != null
    val osmTiles = if (!inFlight) rememberOsmTileController() else null
    // The chooser exists only when a reviewed source is permitted for display.
    val fixture = LocalSyntheticEarthFixture.current.takeIf { !inFlight }
    // A fixture is a separate local evidence source, never permission to use a real registry endpoint.
    val displaySources = if (!inFlight && fixture == null) rememberDisplaySources() else emptyList()
    val syntheticEligible = rememberSyntheticEarthEligible(fixture)
    val sourceDescriptors = displaySources.map { it.descriptor }.toSet() +
        listOfNotNull(fixture?.descriptor.takeIf { syntheticEligible })
    val imageryAvailable = sourceDescriptors.isNotEmpty()
    val disconnected by OfflineMode.disconnected.collectAsState()
    val unreachable by OfflineMode.unreachable.collectAsState()
    // Saved regions read the device only, so they also serve the offline in-flight window.
    val offlineRegions = rememberOfflineRegions()
    val hasRegions = offlineRegions?.drawable()?.isNotEmpty() == true
    val drawRegions = hasRegions && (osmTiles == null || disconnected || unreachable)
    val rasterAvailable = osmTiles != null || hasRegions
    var regionCredits by remember { mutableStateOf(emptyList<TileCredit>()) }
    val layers = availableLayers(osmAvailable = rasterAvailable, imageryAvailable = imageryAvailable)
    var layerChoice by remember { mutableStateOf<ExploreLayer?>(null) }
    // Consent names the exact reviewed editions/hosts displayed in the disclosure.
    var acceptedSources by remember { mutableStateOf(emptySet<EarthImageryDescriptor>()) }
    val consentCurrent = sourceDescriptors.isNotEmpty() && acceptedSources.containsAll(sourceDescriptors)
    val choice = layerChoice?.takeIf { !it.imagery || consentCurrent }
    val layer = if (choice == null && defaultLayer == ExploreLayer.ATLAS) {
        ExploreLayer.ATLAS
    } else {
        resolveLayerChoice(choice, layers, osmAvailable = rasterAvailable)
    }
    LaunchedEffect(sourceDescriptors,windowMode) {
        if (layerChoice?.imagery == true && !consentCurrent) {
            layerChoice = null
            acceptedSources = emptySet()
        }
    }
    val routeCanShowImagery by rememberUpdatedState(active && !inFlight)
    val currentDescriptors by rememberUpdatedState(sourceDescriptors)
    // Read the mutable choice/consent at admission time, not the snapshot in the
    // effect that queued the fetch. Revocation precedes recomposition/disposal.
    val canRequestImagery = { descriptor: EarthImageryDescriptor ->
        earthLayerRequestAllowed(descriptor, layerChoice, acceptedSources, currentDescriptors,
            routeCanShowImagery, OfflineMode.disconnected.value, Clock.System.now())
    }
    val imageryLoader = if (imageryAvailable) rememberEarthImageryLoader() else null
    val imageryOn = layer.imagery && imageryLoader != null
    var earthCredits by remember { mutableStateOf(emptyList<EarthCreditEntry>()) }
    var imageryCoverage by remember { mutableStateOf(ImageryCoverage.NOT_VISIBLE) }
    val requestedBasemap = when {
        layer == ExploreLayer.ATLAS -> Basemap.ATLAS
        imageryOn || rasterAvailable -> Basemap.OSM
        else -> Basemap.ATLAS
    }
    val basemapSlot: (@Composable (MapCameraState, Modifier) -> Unit)? = when {
        imageryOn -> { cam, slotModifier ->
            EarthImageryBasemap(
                camera = cam,
                loader = imageryLoader!!,
                displaySources = displaySources,
                fixture = fixture,
                networkEnabled = active && !disconnected && !inFlight,
                canRequest = canRequestImagery,
                onCredits = { earthCredits = it },
                onCoverage = { imageryCoverage = it },
                modifier = slotModifier,
            )
            if (layer == ExploreLayer.HYBRID) {
                AtlasBasemap(
                    camera = cam,
                    territoryOptions = territoryOptions,
                    modifier = slotModifier,
                    showCountryLabels = true,
                    labelsOnly = true,
                    mapControlsBounds = mapControlsBounds,
                )
            }
        }
        layer == ExploreLayer.MAP && (osmTiles != null || drawRegions) -> { cam, slotModifier ->
            // "Unreachable" can mean our own server only, so live tiles may still arrive and cover the saved ones.
            if (drawRegions) {
                OfflineRegionBasemap(cam, checkNotNull(offlineRegions), { regionCredits = it }, slotModifier)
            }
            if (osmTiles != null) OsmBasemap(cam, osmTiles, slotModifier)
        }
        else -> null
    }
    return EarthLayerSession(
        layer = layer, requestedBasemap = requestedBasemap, basemapSlot = basemapSlot,
        layers = layers, descriptors = sourceDescriptors, imageryOn = imageryOn,
        synthetic = fixture != null && syntheticEligible, credits = earthCredits, coverage = imageryCoverage,
        online = active && !disconnected,
        rasterCredits = (if (osmTiles != null) OfflineTileSources.CartoCredits else emptyList<TileCredit>()).plus(regionCredits).distinct(),
        offlineRegions = offlineRegions,
        onSelect = {
            acceptedSources = if (it.imagery) sourceDescriptors else emptySet()
            layerChoice = it
        },
    )
}
