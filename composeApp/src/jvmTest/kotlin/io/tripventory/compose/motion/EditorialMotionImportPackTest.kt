package io.tripventory.compose.motion

import io.tripventory.compose.motion.editorial.EDITORIAL_PACK_EXAMPLE_PATH
import io.tripventory.compose.motion.editorial.EDITORIAL_PACK_GUIDE_PATH
import io.tripventory.compose.motion.editorial.EditorialMotionImport
import io.tripventory.compose.resources.readBundledResourceBytes
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class EditorialMotionImportPackTest {
    @Test
    fun bundledPackMatchesPublishedAuthoringFiles() = runTest {
        val docs = File("../docs/api/motion")
        assertEquals(docs.resolve("editorial.motion.json").readText(), readBundledResourceBytes(EDITORIAL_PACK_EXAMPLE_PATH).decodeToString())
        assertEquals(docs.resolve("authoring.md").readText(), readBundledResourceBytes(EDITORIAL_PACK_GUIDE_PATH).decodeToString())
        val files = EditorialMotionImport.packFiles()
        assertEquals(
            listOf("motionscript-v2.schema.json", "capabilities.json", "authoring.md", "editorial.motion.json"),
            files.map { it.name },
        )
        files.forEach { assertTrue(it.bytes.isNotEmpty(), it.name) }
        val example = files.single { it.name == "editorial.motion.json" }.bytes.decodeToString()
        assertIs<io.tripventory.compose.motion.editorial.EditorialImportInspection.Accepted>(
            EditorialMotionImport.inspect(example),
        )
    }
}
