package io.tripventory.shared.domain.motion

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.serialization.json.Json

class MotionAuthoringPackTest {
    private val packDirectory = File("../docs/api/motion")

    @Test
    fun publishedPackMatchesTheAuthoringContract() {
        val targets = mapOf(
            "motionscript-v2.schema.json" to MotionAuthoringPack.schemaJson(),
            "capabilities.json" to MotionAuthoringPack.capabilitiesJson(),
        )
        for ((name, generated) in targets) {
            val file = packDirectory.resolve(name)
            if (System.getenv("TRIPVENTORY_REGENERATE_MOTION_PACK") == "1") {
                val formatted = Json { prettyPrint = true }.encodeToString(Json.parseToJsonElement(generated))
                file.writeText(formatted + "\n")
            }
            assertEquals(Json.parseToJsonElement(generated), Json.parseToJsonElement(file.readText()), "Regenerate $name")
        }
    }

    @Test
    fun publishedEditorialExampleDecodesAndCanSeekThroughItsFade() {
        val example = packDirectory.resolve("editorial.motion.json").readText()
        val result = assertIs<MotionDocumentResult.Composition>(MotionScriptDecoder.decodeVersioned(example))
        assertEquals(630, result.timeline.totalFrames)
        assertEquals(listOf("opening", "outro"), result.timeline.frameStateAt(340).map { it.sceneId })
        assertEquals(listOf("outro"), result.timeline.frameStateAt(600).map { it.sceneId })
        val canonical = assertIs<MotionDocumentResult.Composition>(MotionScriptDecoder.decodeVersioned(result.canonicalJson))
        assertEquals(result.hash, canonical.hash)
    }
}
