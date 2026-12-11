package io.tripventory.shared.domain.motion

internal object MotionFixtures {
    val editorialJson = """
    {
      "schemaVersion": 1, "purpose": "EDITORIAL_PUBLIC", "format": "STORY_9_16", "locale": "en",
      "theme": "TRIPVENTORY", "fps": 30, "seed": 42,
      "context": {"kind": "EDITORIAL_TOPIC", "ref": "benelux"},
      "privacy": {"preset": "AGGREGATE", "showNames": true},
      "scenes": [
        {"type":"HOOK","id":"hook","frames":75,"headlineKey":"motion.editorial.threeCountries"},
        {"type":"MAP_SEQUENCE","id":"map","frames":270,"factRefs":["be","nl","lu"],"camera":"FIT_TARGETS","reveal":"SEQUENTIAL"},
        {"type":"COLLECTION_REVEAL","id":"set","frames":150,"factRefs":["benelux_membership"],"particles":12},
        {"type":"END_CARD","id":"end","frames":105,"headlineKey":"motion.editorial.howMany"}
      ]
    }
    """.trimIndent()

    fun decodeOk(json: String = editorialJson, known: Set<String>? = null): MotionDecodeResult.Success =
        when (val r = MotionScriptDecoder.decode(json, known)) {
            is MotionDecodeResult.Success -> r
            is MotionDecodeResult.Failure -> error("expected success: ${r.errors}")
        }

    fun errorsOf(json: String, known: Set<String>? = null): List<MotionError> =
        when (val r = MotionScriptDecoder.decode(json, known)) {
            is MotionDecodeResult.Failure -> r.errors
            is MotionDecodeResult.Success -> error("expected failure")
        }

    fun scene(id: String, frames: Int = 120, fade: Int = 0) = MotionScene.Hook(
        id = id, frames = frames,
        transition = if (fade > 0) MotionTransition.FADE else MotionTransition.CUT,
        transitionFrames = fade, headlineKey = "motion.x.y",
    )

    fun script(vararg scenes: MotionScene) = MotionScript(
        schemaVersion = 1, purpose = MotionPurpose.EDITORIAL_PUBLIC, format = MotionFormat.STORY_9_16, locale = "en",
        seed = 7, context = StoryContext(StoryContextKind.EDITORIAL_TOPIC, ref = "t"),
        privacy = MotionPrivacyPolicy(), scenes = scenes.toList(),
    )
}
