package io.tripventory.shared.domain.motion

import io.tripventory.shared.domain.motion.MotionFixtures.decodeOk
import io.tripventory.shared.domain.motion.MotionFixtures.editorialJson
import io.tripventory.shared.domain.motion.MotionFixtures.errorsOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MotionScriptDecoderTest {
    @Test
    fun sha256MatchesKnownVectors() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", Sha256.hex(ByteArray(0)))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Sha256.hex("abc".encodeToByteArray()))
        // two-block message (> 55 bytes) exercises padding across blocks
        assertEquals(
            "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1",
            Sha256.hex("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq".encodeToByteArray()),
        )
    }

    @Test
    fun decodesEditorialExampleAndRoundTripsCanonically() {
        val ok = decodeOk()
        assertEquals(600, MotionTimelineCompiler.compile(ok.script).totalFrames)
        val again = decodeOk(ok.canonicalJson)
        assertEquals(ok.script, again.script)
        assertEquals(ok.canonicalJson, again.canonicalJson)
        assertEquals(ok.hash, again.hash)
        assertEquals(64, ok.hash.length)
    }

    @Test
    fun hashIgnoresKeyOrderWhitespaceAndExplicitDefaults() {
        val reordered = """{"scenes":[{"headlineKey":"motion.a.b","frames":300,"id":"a","type":"HOOK"},
            {"id":"b","type":"END_CARD","frames":300,"headlineKey":"motion.a.c","transition":"CUT","easing":"EASE_IN_OUT_CUBIC"}],
            "privacy":{},"context":{"ref":"x","kind":"EDITORIAL_TOPIC"},"seed":1,"locale":"pl","format":"PORTRAIT_4_5",
            "purpose":"EDITORIAL_PUBLIC","schemaVersion":1}"""
        val compact = """{"schemaVersion":1,"purpose":"EDITORIAL_PUBLIC","format":"PORTRAIT_4_5","locale":"pl","theme":"TRIPVENTORY","fps":30,"seed":1,"context":{"kind":"EDITORIAL_TOPIC","ref":"x"},"privacy":{"preset":"AGGREGATE","showNames":false,"showDates":false,"showIdentifiers":false},"scenes":[{"type":"HOOK","id":"a","frames":300,"headlineKey":"motion.a.b"},{"type":"END_CARD","id":"b","frames":300,"headlineKey":"motion.a.c"}]}"""
        assertEquals(decodeOk(reordered).hash, decodeOk(compact).hash)
        assertTrue(decodeOk(compact).canonicalJson.contains("\"transitionFrames\":0"))
    }

    @Test
    fun differentSeedChangesHash() {
        val a = decodeOk()
        val b = decodeOk(editorialJson.replace("\"seed\": 42", "\"seed\": 43"))
        assertTrue(a.hash != b.hash)
    }

    private fun first(json: String, known: Set<String>? = null) = errorsOf(json, known).first()
    private fun mutate(from: String, to: String) = editorialJson.replace(from, to).also { assertTrue(it != editorialJson, "mutation '$from' missed") }

    @Test
    fun rejectsMalformedJson() {
        listOf("", "{", "[]x", "{\"a\":01}", "{\"a\":NaN}", "{\"a\":Infinity}", "{'a':1}", "{\"a\":1,}", "{\"a\":\"\u0001\"}", "nul").forEach {
            assertEquals(MotionErrorCode.MALFORMED_JSON, errorsOf(it).single().code, "input <$it>")
        }
    }

    @Test
    fun rejectsDuplicateKeysAtAnyDepth() {
        val top = mutate("\"seed\": 42,", "\"seed\": 42, \"seed\": 1,")
        assertEquals(MotionError("$.seed", MotionErrorCode.DUPLICATE_KEY, "duplicate key 'seed'"), first(top))
        val nested = mutate("\"id\":\"hook\"", "\"id\":\"hook\",\"id\":\"x\"")
        assertEquals("$.scenes[0].id", first(nested).path)
    }

    @Test
    fun rejectsUnknownKeysWithPaths() {
        assertEquals(MotionError("$.script", MotionErrorCode.UNKNOWN_KEY, "unknown key 'script'"), first(mutate("\"seed\": 42,", "\"seed\": 42, \"script\": \"x\",")))
        assertEquals("$.scenes[1].cssClass", first(mutate("\"camera\"", "\"cssClass\":\"a\",\"camera\"")).path)
        assertEquals("$.privacy.showEverything", first(mutate("\"showNames\": true", "\"showEverything\": true")).path)
    }

    @Test
    fun rejectsMissingAndWrongTypedFields() {
        assertEquals(MotionError("$.seed", MotionErrorCode.MISSING_FIELD, "required"), first(mutate("\"seed\": 42,", "")))
        assertEquals(MotionErrorCode.WRONG_TYPE, first(mutate("\"seed\": 42", "\"seed\": \"42\"")).code)
        assertEquals(MotionErrorCode.WRONG_TYPE, first(mutate("\"seed\": 42", "\"seed\": 4.5")).code)
        assertEquals(MotionErrorCode.WRONG_TYPE, first(mutate("\"seed\": 42", "\"seed\": 1e2")).code)
        assertEquals(MotionErrorCode.WRONG_TYPE, first(mutate("\"showNames\": true", "\"showNames\": \"true\"")).code)
        assertEquals(MotionErrorCode.WRONG_TYPE, first(mutate("[\"be\",\"nl\",\"lu\"]", "\"be\"")).code)
        assertEquals(MotionErrorCode.WRONG_TYPE, first(mutate("\"frames\":75", "\"frames\":null")).code)
        assertEquals(MotionErrorCode.OUT_OF_RANGE, first(mutate("\"frames\":75", "\"frames\":99999999999")).code)
    }

    @Test
    fun rejectsInvalidEnumsAndSceneTypes() {
        assertEquals(MotionError("$.format", MotionErrorCode.INVALID_ENUM, "'LANDSCAPE' not in [STORY_9_16, PORTRAIT_4_5]"), first(mutate("STORY_9_16", "LANDSCAPE")))
        assertEquals(MotionErrorCode.INVALID_ENUM, first(mutate("\"SEQUENTIAL\"", "\"EXPRESSION\"")).code)
        assertEquals(MotionError("$.scenes[0].type", MotionErrorCode.UNKNOWN_SCENE_TYPE, "'SHADER' not in [COLLECTION_REVEAL, COMPARISON, END_CARD, FLAG_GRID, HOOK, MAP_SEQUENCE, RANKED_LIST, STAT]"), first(mutate("\"HOOK\"", "\"SHADER\"")))
        assertEquals(MotionError("$.scenes[0].type", MotionErrorCode.MISSING_FIELD, "scene type missing"), first(mutate("\"type\":\"HOOK\",", "")))
    }

    @Test
    fun rejectsUnknownVersionAlone() {
        val e = errorsOf(mutate("\"schemaVersion\": 1", "\"schemaVersion\": 2, \"future\": true"))
        assertEquals(listOf(MotionError("$.schemaVersion", MotionErrorCode.UNSUPPORTED_VERSION, "2")), e)
    }

    @Test
    fun rejectsLimitViolations() {
        assertEquals(MotionErrorCode.TOO_LARGE, errorsOf("[" + "1,".repeat(MotionLimits.MAX_SCRIPT_BYTES) + "1]").single().code)
        assertEquals(MotionErrorCode.TOO_DEEP, errorsOf("[".repeat(40) + "]".repeat(40)).single().code)
        val long = mutate("\"frames\":270", "\"frames\":900").replace("\"frames\":150", "\"frames\":900")
        assertEquals(MotionErrorCode.OUT_OF_RANGE, errorsOf(long).first { it.path == "$.scenes" }.code)
        val many = (1..21).joinToString(",") { """{"type":"HOOK","id":"s$it","frames":30,"headlineKey":"motion.a.b"}""" }
        val tooMany = editorialJson.replace(Regex("\"scenes\": \\[.*\\]", RegexOption.DOT_MATCHES_ALL), "\"scenes\": [$many]")
        assertEquals(MotionErrorCode.TOO_MANY, first(tooMany).code)
    }

    @Test
    fun rejectsUnsafeReferencesAndUnknownFacts() {
        listOf("../etc/passwd", "https://evil.example/x", "a b", "<svg>", "file:///x", "").forEach { bad ->
            assertEquals(MotionErrorCode.UNSAFE_REFERENCE, first(mutate("\"be\"", "\"$bad\"")).code, bad)
        }
        assertEquals(MotionErrorCode.DUPLICATE_REF, first(mutate("[\"be\",\"nl\",\"lu\"]", "[\"be\",\"be\"]")).code)
        assertEquals(MotionErrorCode.TOO_FEW, first(mutate("[\"be\",\"nl\",\"lu\"]", "[]")).code)
        assertEquals(MotionErrorCode.OUT_OF_RANGE, first(mutate("\"seed\": 42", "\"seed\": 18446744073709551616")).code)
        assertEquals(MotionErrorCode.UNKNOWN_FACT_REF, first(editorialJson, known = setOf("be", "nl", "benelux_membership")).code)
        decodeOk(known = setOf("be", "nl", "lu", "benelux_membership"))
    }

    @Test
    fun rejectsBadIdsHeadlineKeysAndTransitions() {
        assertEquals(MotionErrorCode.DUPLICATE_ID, first(mutate("\"id\":\"map\"", "\"id\":\"hook\"")).code)
        assertEquals(MotionErrorCode.INVALID_ID, first(mutate("\"id\":\"map\"", "\"id\":\"Map 1\"")).code)
        assertEquals(MotionErrorCode.INVALID_HEADLINE_KEY, first(mutate("motion.editorial.howMany", "Click here <b>")).code)
        assertEquals(MotionErrorCode.INVALID_TRANSITION, first(mutate("\"frames\":75", "\"frames\":75,\"transition\":\"FADE\",\"transitionFrames\":10")).code)
        assertEquals(MotionErrorCode.INVALID_TRANSITION, first(mutate("\"frames\":270", "\"frames\":270,\"transition\":\"CUT\",\"transitionFrames\":5")).code)
        assertEquals(MotionErrorCode.INVALID_TRANSITION, first(mutate("\"frames\":270", "\"frames\":270,\"transition\":\"FADE\",\"transitionFrames\":99")).code)
    }

    @Test
    fun rejectsContextAndPrivacyViolations() {
        assertEquals(MotionErrorCode.INVALID_CONTEXT, first(mutate("\"EDITORIAL_TOPIC\", \"ref\": \"benelux\"", "\"LIFETIME\"")).code) // personal kind in editorial
        assertEquals(MotionErrorCode.INVALID_CONTEXT, first(mutate("\"ref\": \"benelux\"", "\"ref\": \"a/b\"")).code)
        assertEquals(MotionErrorCode.PRIVACY_VIOLATION, first(mutate("\"showNames\": true", "\"showIdentifiers\": true")).code)
        assertEquals(MotionErrorCode.PRIVACY_VIOLATION, first(mutate("\"showNames\": true", "\"showDates\": true")).code)
        val personal = editorialJson.replace("EDITORIAL_PUBLIC", "PERSONAL_PRIVATE").replace("\"EDITORIAL_TOPIC\", \"ref\": \"benelux\"", "\"YEAR\", \"year\": 2025")
        assertEquals(MotionErrorCode.PRIVACY_VIOLATION, first(personal).code) // names with AGGREGATE
        decodeOk(personal.replace("\"preset\": \"AGGREGATE\"", "\"preset\": \"PRIVATE_PREVIEW\""))
        assertEquals(MotionErrorCode.INVALID_CONTEXT, first(personal.replace("\"year\": 2025", "\"year\": 1500").replace("AGGREGATE", "PRIVATE_PREVIEW")).code)
    }

    @Test
    fun rejectsUnsupportedFpsLocaleAndSeed() {
        assertEquals(MotionErrorCode.UNSUPPORTED_FPS, first(mutate("\"fps\": 30", "\"fps\": 60")).code)
        assertEquals(MotionErrorCode.UNSUPPORTED_LOCALE, first(mutate("\"locale\": \"en\"", "\"locale\": \"../en\"")).code)
        assertEquals(MotionErrorCode.OUT_OF_RANGE, first(mutate("\"seed\": 42", "\"seed\": -1")).code)
        assertEquals(MotionErrorCode.OUT_OF_RANGE, first(mutate("\"seed\": 42", "\"seed\": 4294967296")).code)
    }

    @Test
    fun decodesFlagGridAndComparison() {
        val json = editorialJson.replace(
            """{"type":"COLLECTION_REVEAL","id":"set","frames":150,"factRefs":["benelux_membership"],"particles":12}""",
            """{"type":"FLAG_GRID","id":"flags","frames":90,"factRefs":["be","nl","lu"],"creditKey":"motion.editorial.howMany"},{"type":"COMPARISON","id":"cmp","frames":90,"methodKey":"motion.compare.equality","factRefs":["be","nl"],"leftStart":0,"leftDuration":40,"rightStart":10,"rightDuration":50}""",
        )
        val ok = decodeOk(json, known = setOf("be", "nl", "lu", "benelux_membership"))
        val flags = ok.script.scenes.filterIsInstance<MotionScene.FlagGrid>().single()
        val cmp = ok.script.scenes.filterIsInstance<MotionScene.Comparison>().single()
        assertEquals(listOf("be", "nl", "lu"), flags.factRefs)
        assertEquals("motion.editorial.howMany", flags.creditKey)
        assertEquals(10, cmp.rightStart)
        assertEquals(50, cmp.rightDuration)
        assertEquals("motion.compare.equality", cmp.methodKey)
    }

    @Test
    fun rejectsFlagGridAndComparisonFrameBoundsAndOverflowingRoutes() {
        val known = setOf("be", "nl", "lu", "benelux_membership")
        fun grid(frames: Int) = editorialJson.replace(
            """{"type":"COLLECTION_REVEAL","id":"set","frames":150,"factRefs":["benelux_membership"],"particles":12}""",
            """{"type":"FLAG_GRID","id":"flags","frames":$frames,"factRefs":["be","nl","lu"]}""",
        )
        fun cmp(start: Long, duration: Long, frames: Int = 90) = editorialJson.replace(
            """{"type":"COLLECTION_REVEAL","id":"set","frames":150,"factRefs":["benelux_membership"],"particles":12}""",
            """{"type":"COMPARISON","id":"cmp","frames":$frames,"methodKey":"motion.compare.equality","factRefs":["be","nl"],"leftStart":$start,"leftDuration":$duration,"rightStart":0,"rightDuration":0}""",
        )
        assertEquals(MotionError("$.scenes[2].frames", MotionErrorCode.OUT_OF_RANGE, "60..300"), first(grid(30), known))
        assertEquals(MotionError("$.scenes[2].frames", MotionErrorCode.OUT_OF_RANGE, "60..300"), first(grid(301), known))
        assertEquals(MotionError("$.scenes[2].frames", MotionErrorCode.OUT_OF_RANGE, "60..300"), first(cmp(0, 0, 30), known))
        assertEquals(MotionError("$.scenes[2].leftDuration", MotionErrorCode.OUT_OF_RANGE, "duration 0..90"), first(cmp(0, 2147483647), known))
        assertEquals(MotionError("$.scenes[2].leftStart", MotionErrorCode.OUT_OF_RANGE, "start 0..89"), first(cmp(2147483647, 1), known))
        assertEquals(MotionError("$.scenes[2].leftDuration", MotionErrorCode.OUT_OF_RANGE, "duration 0..10"), first(cmp(80, 11), known))
    }

    @Test
    fun fuzzedMutationsNeverThrow() {
        val rnd = kotlin.random.Random(1234)
        repeat(400) {
            val chars = editorialJson.toCharArray()
            repeat(1 + rnd.nextInt(4)) { chars[rnd.nextInt(chars.size)] = "{}[]\",:0a9-\\ ".random(rnd) }
            MotionScriptDecoder.decode(chars.concatToString())
        }
    }
}
