package io.tripventory.geography

import io.tripventory.geography.imports.geoNamesDataEntry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.io.path.outputStream

class GeoNamesArchiveEntryTest {
    @Test
    fun `alternate names are read past the language table listed first`(@TempDir dir: Path) {
        val archive = dir.resolve("alternateNamesV2.zip")
        ZipOutputStream(archive.outputStream()).use { out ->
            listOf("iso-languagecodes.txt", "nested/alternateNamesV2.txt", "unexpected.txt", "alternateNamesV2.txt").forEach {
                out.putNextEntry(ZipEntry(it))
                out.closeEntry()
            }
        }
        ZipFile(archive.toFile()).use {
            assertEquals("alternateNamesV2.txt", geoNamesDataEntry(it, "alternateNamesV2.txt")?.name)
            assertNull(geoNamesDataEntry(it, "allCountries.txt"))
        }
    }
}
