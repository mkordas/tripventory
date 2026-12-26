package io.tripventory.compose.wrapped

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.tripventory.compose.UiStrings
import io.tripventory.compose.art.LocalPlaceArtStore
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.map.WorldMapRing
import io.tripventory.compose.motion.scenes.AtlasInkTimeline
import io.tripventory.compose.motion.scenes.MotionSceneFixtures
import io.tripventory.shared.art.PlaceArtDrawing
import io.tripventory.shared.domain.motion.MotionCamera
import io.tripventory.shared.domain.motion.MotionEasing
import io.tripventory.shared.domain.motion.MotionFactKind
import io.tripventory.shared.domain.motion.MotionFactValue
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionPrivacyPolicy
import io.tripventory.shared.domain.motion.MotionScene
import io.tripventory.shared.domain.motion.MotionTimelineCompiler
import io.tripventory.shared.domain.motion.story.StoryPlan
import io.tripventory.shared.domain.wrapped.WrappedMotionPreview
import io.tripventory.shared.explore.EvidencePrecision
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.PlaceEvidence
import kotlinx.datetime.LocalDate

/** Local Studio sample. No account data, private geography opt-in, export plan or live history. */
internal class MiniaturePreview(
    val drawing: PlaceArtDrawing,
    val rings: List<WorldMapRing>,
    locale: String,
    format: MotionFormat,
) {
    private val dated = mapOf("BRA" to 2021, "IND" to 2022, "CAN" to 2023, "AUS" to 2024)
    val atlas = run {
        val evidence = dated.mapValues { (key, year) ->
            listOf(PlaceEvidence("sample-$key", key, EvidencePrecision.YEAR, LocalDate(year, 1, 1), LocalDate(year, 12, 31)))
        } + ("DZA" to listOf(PlaceEvidence("sample-DZA", "DZA", EvidencePrecision.UNKNOWN)))
        val state = ExploreState(footprintBeenIds = evidence.keys, evidencesByPlace = evidence)
        AtlasInkTimeline.project(state, dated.values.toList(), evidence.keys.associateWith { it })
    }
    val placeFact = MotionSceneFixtures.fact("mini-place", MotionFactValue.Present, "motion.mini.place")
        .copy(kind = MotionFactKind.ENTITY)
    val atlasFact = MotionSceneFixtures.fact("mini-atlas", MotionFactValue.Count(atlas.closing.keys.size.toLong()), "motion.mini.atlas")
    private val placeScene = MotionScene.CollectionReveal("ink", 150, easing = MotionEasing.LINEAR, factRefs = listOf(placeFact.id))
    private val atlasScene = MotionScene.MapSequence("atlas", 180, easing = MotionEasing.LINEAR,
        factRefs = listOf(atlasFact.id), camera = MotionCamera.WORLD)
    val story = run {
        val policy = MotionPrivacyPolicy(showNames = true)
        val snapshot = MotionSceneFixtures.snapshot(placeFact, atlasFact, locale = locale).copy(privacy = policy)
        val script = MotionSceneFixtures.script(listOf(placeScene, atlasScene), format, locale).copy(privacy = policy)
        WrappedMotionStory(
            WrappedMotionPreview(snapshot, usesCachedReads = false),
            StoryPlan(script, emptyList(), emptyList(), fallback = false),
            MotionTimelineCompiler.compile(script),
            plannerScript = null,
        )
    }

    fun description(strings: UiStrings, frame: Int, reduced: Boolean): String {
        if (frame < placeScene.frames) return strings.text("motion.mini.place")
        val ink = atlas.at(frame - placeScene.frames, atlasScene.frames, reduced)
        val period = ink.year?.toString() ?: strings.text("motion.mini.all")
        val names = ink.keys.joinToString { strings.text("motion.mini.$it") }
        return "${strings.text("motion.mini.atlas")} · $period · $names"
    }

    companion object {
        const val ART_KEY = "sight-eiffel-tower"
    }
}

internal sealed interface MiniatureLoad {
    data object Loading : MiniatureLoad
    data object Failed : MiniatureLoad
    class Ready(val preview: MiniaturePreview) : MiniatureLoad
}

@Composable
internal fun rememberMiniatureLoad(locale: String, format: MotionFormat, attempt: Int): MiniatureLoad {
    val store = LocalPlaceArtStore.current
    var result by remember(store, locale, format, attempt) { mutableStateOf<MiniatureLoad>(MiniatureLoad.Loading) }
    LaunchedEffect(store, locale, format, attempt) {
        result = cancellableRunCatching {
            val art = requireNotNull(store.get(MiniaturePreview.ART_KEY))
            val rings = WorldMapData.visibleRings(sourceRings = WorldMapData.ensureLoaded())
            val preview = MiniaturePreview(art, rings, locale, format)
            val keys = rings.mapTo(hashSetOf()) { it.countryKey }
            require(keys.containsAll(preview.atlas.closing.keys))
            MiniatureLoad.Ready(preview)
        }.getOrNull() ?: MiniatureLoad.Failed
    }
    return result
}
