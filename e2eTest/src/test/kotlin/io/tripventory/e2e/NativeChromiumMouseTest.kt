package io.tripventory.e2e

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Tag

@Tag("smoke")
class NativeChromiumMouseTest {
    @Test
    fun `quantized inputs and draws cannot count multiple samples in one display frame`() {
        val frames = listOf(0.0, 16.7, 33.4, 50.1)
        assertEquals(listOf(0.0, 16.7, 33.4), distinctDisplayFramesForSamples(
            listOf(1.0, 1.0, 2.0, 16.7, 16.8, 33.5), frames,
        ))
        assertEquals(listOf(0.0, 33.4), distinctDisplayFramesForSamples(listOf(1.0, 34.0), frames))
        assertThrows(IllegalStateException::class.java) { distinctDisplayFramesForSamples(listOf(50.1), frames) }
        assertThrows(IllegalStateException::class.java) { distinctDisplayFramesForSamples(listOf(-1.0), frames) }
    }

    @Test
    fun `DevTools port file permits only an ephemeral loopback browser endpoint`() {
        val path = "/devtools/browser/12345678-1234-1234-1234-123456789abc"
        val uri = localDevToolsUri(listOf("49152", path))
        assertEquals("ws", uri.scheme)
        assertEquals("127.0.0.1", uri.host)
        assertEquals(49152, uri.port)
        assertEquals(path, uri.path)
        for (invalid in listOf(
            listOf("0", path),
            listOf("80", path),
            listOf("65536", path),
            listOf("49152", "ws://example.invalid:49152$path"),
            listOf("49152", "//example.invalid$path"),
            listOf("49152", "$path?secret=synthetic"),
            listOf("49152", "/devtools/page/12345678-1234-1234-1234-123456789abc"),
            listOf("49152", path, "additional"),
        )) {
            assertThrows(IllegalArgumentException::class.java) { localDevToolsUri(invalid) }
        }
    }
}
