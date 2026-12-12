package io.tripventory.shared.domain.motion

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class MotionCompositionTest {
    private val scene = MotionCompositionScene(
        id = "scene",
        frames = 600,
        nodes = listOf(
            MotionNode("card", MotionNodeContent.Group(MotionFlow.ROW, padding = 100, gap = 100), placement = MotionPlacement(1000, 1000)),
            MotionNode("title", MotionNodeContent.Text(listOf(MotionTextSpan.Editorial("Scenic route"))), parentId = "card", z = 2),
            MotionNode("shape", MotionNodeContent.Shape(MotionGeometry.Ellipse), parentId = "card", endFrame = 300),
        ),
        tracks = listOf(
            MotionTrack("shape", MotionTrackProperty.TRANSLATION, listOf(
                MotionKeyframe(0, MotionTrackValue.Point(MotionPoint(-200, 0))),
                MotionKeyframe(200, MotionTrackValue.Point(MotionPoint(0, -300))),
            )),
        ),
    )
    private val script = MotionComposition(
        2, MotionCompositionLimits.CAPABILITY_VERSION, 1, MotionPurpose.EDITORIAL_PUBLIC,
        MotionFormat.STORY_9_16, "en", seed = 42, context = StoryContext(StoryContextKind.EDITORIAL_TOPIC, ref = "travel"),
        privacy = MotionPrivacyPolicy(), scenes = listOf(scene),
    )

    @Test
    fun canonicalRoundTripAndNativeProfile() {
        val decoded = success(script)
        val again = assertIs<MotionDocumentResult.Composition>(MotionScriptDecoder.decodeVersioned(decoded.canonicalJson))
        assertEquals(script, again.script)
        assertEquals(decoded.hash, again.hash)
        assertEquals(MotionCanonical.hash(script), decoded.hash)
        assertEquals(decoded.canonicalJson, again.canonicalJson)
        val profile = MotionProfileResolver.resolve(decoded)
        assertEquals(600, profile.outputFrames)
        assertEquals(60, profile.profile.fps)
        assertEquals(decoded.hash, profile.scriptHash)
        assertTrue(profile.claimsNativeCadence)
        val portrait = success(script.copy(format = MotionFormat.PORTRAIT_4_5))
        assertEquals(2700, MotionProfileResolver.resolve(portrait).profile.height)
    }

    @Test
    fun v1RetainsItsCanonicalIdentityAndUnknownVersionsFailAlone() {
        val v1 = MotionFixtures.decodeOk()
        assertEquals(v1, assertIs<MotionDocumentResult.Legacy>(MotionScriptDecoder.decodeVersioned(v1.canonicalJson)).result)
        val v2 = MotionCanonical.toCanonicalJson(script)
        val wrongVersion = MotionScriptDecoder.decodeVersioned(v2.replace("\"schemaVersion\":2", "\"schemaVersion\":9"))
        assertEquals(listOf(MotionError("$.schemaVersion", MotionErrorCode.UNSUPPORTED_VERSION, "9")), assertIs<MotionDocumentResult.Failure>(wrongVersion).errors)
        assertIs<MotionDecodeResult.Failure>(MotionScriptDecoder.decode(v2))
        assertError(script.copy(capabilityVersion = "later"), "$.capabilityVersion", MotionErrorCode.UNSUPPORTED_CAPABILITY)
        assertError(script.copy(fps = 30), "$.fps", MotionErrorCode.UNSUPPORTED_FPS)
    }

    @Test
    fun nestedLayoutAndHalfOpenTimelineSeekIndependently() {
        val outro = scene.copy(id = "outro", frames = 200, transition = MotionTransition.FADE, transitionFrames = 20, tracks = emptyList(),
            nodes = scene.nodes.take(2))
        val timeline = success(script.copy(scenes = listOf(scene, outro))).timeline
        assertEquals(780, timeline.totalFrames)
        assertEquals(listOf("scene", "outro"), timeline.frameStateAt(580).map { it.sceneId })
        assertEquals(listOf(975, 25), timeline.frameStateAt(580).map { it.timing.opacityPermille })
        assertEquals(listOf("outro"), timeline.frameStateAt(600).map { it.sceneId })
        assertTrue(timeline.frameStateAt(780).isEmpty())

        fun childrenAt(frame: Int, reduced: Boolean = false) =
            timeline.frameStateAt(frame, reducedMotion = reduced).first().nodes.single().children

        val nodes = childrenAt(100)
        assertEquals(listOf("shape", "title"), nodes.map { it.id })
        assertEquals(MotionBounds(540, 100, 360, 800), nodes.first().bounds)
        assertEquals(MotionSampledValue.Translation(MotionPoint(-100, -150)), nodes.first().animation[MotionTrackProperty.TRANSLATION])
        assertTrue(childrenAt(100, reduced = true).first().animation.isEmpty())
        assertEquals(listOf("title"), childrenAt(300).map { it.id })
        val frames = (-1..781).toList()
        val byFrame = frames.associateWith { timeline.frameStateAt(it) }
        frames.shuffled(Random(526)).forEach { assertEquals(byFrame[it], timeline.frameStateAt(it)) }
    }

    @Test
    fun physicalAspectFittingUsesTheOutputFormat() {
        val square = MotionNode(
            "square", MotionNodeContent.Shape(MotionGeometry.Rect()),
            placement = MotionPlacement(1000, 1000, anchor = MotionAnchor.CENTER, aspect = MotionAspect.SQUARE),
        )
        val withSquare = script.copy(scenes = listOf(scene.copy(nodes = listOf(square), tracks = emptyList())))
        fun bounds(format: MotionFormat) =
            success(withSquare.copy(format = format)).timeline.frameStateAt(0).single().nodes.single().bounds
        assertEquals(MotionBounds(0, 219, 1000, 562), bounds(MotionFormat.STORY_9_16))
        assertEquals(MotionBounds(0, 100, 1000, 800), bounds(MotionFormat.PORTRAIT_4_5))
    }

    @Test
    fun validatesLayoutAndTrackSemantics() {
        fun modified(updated: MotionCompositionScene) = script.copy(scenes = listOf(updated))
        val impossibleRow = scene.nodes.first().copy(content = MotionNodeContent.Group(MotionFlow.ROW, gap = 500))
        val nodes = listOf(impossibleRow) + (1..5).map { scene.nodes[1].copy(id = "child$it") }
        assertError(modified(scene.copy(nodes = nodes, tracks = emptyList())), "$.scenes[0].nodes[1]", MotionErrorCode.INVALID_LAYOUT)
        val cycle = scene.nodes[2].copy(content = MotionNodeContent.Group(), placement = MotionPlacement(100, 100))
        val parent = scene.nodes.first().copy(parentId = cycle.id)
        assertError(modified(scene.copy(nodes = listOf(parent, cycle), tracks = emptyList())), "$.scenes[0].nodes[0].parentId", MotionErrorCode.INVALID_LAYOUT)
        val outside = scene.nodes[1].copy(parentId = null, placement = MotionPlacement(500, 300, x = 800))
        assertError(modified(scene.copy(nodes = scene.nodes + outside.copy(id = "outside"))), "$.scenes[0].nodes[3]", MotionErrorCode.INVALID_LAYOUT)
        val wrongType = scene.tracks.first().copy(property = MotionTrackProperty.OPACITY)
        assertError(modified(scene.copy(tracks = listOf(wrongType))), "$.scenes[0].tracks[0].keyframes[0].value", MotionErrorCode.INVALID_TRACK)
        val badTarget = wrongType.copy(property = MotionTrackProperty.HIGHLIGHT)
        assertError(modified(scene.copy(tracks = listOf(badTarget))), "$.scenes[0].tracks[0].property", MotionErrorCode.INVALID_TRACK)
        assertError(modified(scene.copy(tracks = scene.tracks + scene.tracks)), "$.scenes[0].tracks[1].property", MotionErrorCode.DUPLICATE_TRACK)
        val reversed = scene.tracks.single().let { it.copy(keyframes = it.keyframes.reversed()) }
        assertError(modified(scene.copy(tracks = listOf(reversed))), "$.scenes[0].tracks[0].keyframes[1].frame", MotionErrorCode.INVALID_TRACK)
    }

    @Test
    fun validatesPrivacyFactsAndLocalAssets() {
        val privateScript = script.copy(purpose = MotionPurpose.PERSONAL_PRIVATE, context = StoryContext(StoryContextKind.LIFETIME))
        assertError(privateScript, "$.scenes[0].nodes[1].content.spans[0].text", MotionErrorCode.PRIVACY_VIOLATION)
        val fakeFact = "f0123456789abcdef0123"
        val tracking = scene.nodes[1].copy(content = MotionNodeContent.Progress(fakeFact))
        val asset = scene.nodes[2].copy(content = MotionNodeContent.Asset(MotionAssetKind.ICON, "stat.plane"))
        val typed = script.copy(scenes = listOf(scene.copy(nodes = listOf(scene.nodes[0], tracking, asset))))
        assertError(typed, "$.scenes[0].nodes[2].content.assetId", MotionErrorCode.UNKNOWN_ASSET_REF)
        val bindings = MotionCompositionBindings(mapOf("stat.plane" to MotionAssetKind.ICON), mapOf(fakeFact to MotionFactKind.COUNT))
        assertError(typed, "$.scenes[0].nodes[1].content.factId", MotionErrorCode.INCOMPATIBLE_FACT_KIND, bindings)
        success(typed, bindings.copy(facts = mapOf(fakeFact to MotionFactKind.SET_PROGRESS)))
    }

    @Test
    fun boundsMalformedInputAndCumulativeDrawCost() {
        val raw = MotionCanonical.toCanonicalJson(script)
        fun errorCode(text: String) = assertIs<MotionDocumentResult.Failure>(MotionScriptDecoder.decodeVersioned(text)).errors.first().code
        assertEquals(MotionErrorCode.DUPLICATE_KEY, errorCode(raw.replace("\"revision\":1", "\"revision\":1,\"revision\":2")))
        assertEquals(MotionErrorCode.WRONG_TYPE, errorCode(raw.replace("\"revision\":1", "\"revision\":1.1")))
        assertEquals(MotionErrorCode.UNKNOWN_KEY, errorCode(raw.replace("\"revision\":1", "\"revision\":1,\"svg\":\"<svg/>\"")))
        assertEquals(MotionErrorCode.TOO_LARGE, errorCode("䷀".repeat(MotionLimits.MAX_SCRIPT_BYTES / 2)))
        assertEquals(MotionErrorCode.TOO_DEEP, errorCode("[".repeat(30) + "0" + "]".repeat(30)))
        val polygon = MotionGeometry.Polygon(List(64) { MotionPoint(it, it) })
        val heavy = List(25) { MotionNode("shape$it", MotionNodeContent.Shape(polygon), placement = MotionPlacement(100, 100)) }
        val overBudget = script.copy(scenes = listOf(scene.copy(frames = 1400, nodes = heavy, tracks = emptyList())))
        assertError(overBudget, "$.scenes", MotionErrorCode.TOO_MANY)
    }

    @Test
    fun capabilityIdentifiesTheDraftWithoutClaimingRendering() {
        val manifest = MotionCanonical.json.parseToJsonElement(MotionAuthoringPack.capabilitiesJson()).jsonObject
        assertEquals("2", manifest.getValue("schemaVersion").jsonPrimitive.content)
        assertEquals("null", manifest.getValue("renderCapabilityVersion").jsonPrimitive.content)
        assertTrue("SHAPE" in manifest.getValue("nodes").toString())
    }

    private fun success(value: MotionComposition, bindings: MotionCompositionBindings = MotionCompositionBindings()) =
        assertIs<MotionDocumentResult.Composition>(MotionScriptDecoder.decodeVersioned(MotionCanonical.toCanonicalJson(value), bindings = bindings))

    private fun assertError(value: MotionComposition, path: String, code: MotionErrorCode, bindings: MotionCompositionBindings = MotionCompositionBindings()) {
        val result = assertIs<MotionDocumentResult.Failure>(MotionScriptDecoder.decodeVersioned(MotionCanonical.toCanonicalJson(value), bindings = bindings))
        assertTrue(result.errors.any { it.path == path && it.code == code }, "Expected $path $code, got ${result.errors}")
    }
}
