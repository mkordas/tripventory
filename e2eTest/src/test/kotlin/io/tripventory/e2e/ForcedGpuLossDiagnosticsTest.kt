package io.tripventory.e2e

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("smoke")
class ForcedGpuLossDiagnosticsTest {
    private val source = "http://127.0.0.1:8080/composeApp.js"
    private fun entry(text: String, url: String = source) = ForcedGpuLossDiagnostics.Entry(url, text)
    private val block = listOf("Shader compilation error", "------------------------", "   1\t#version 300 es",
        "   2\tvoid main() {}", "Errors:", "(unknown error)").map { entry(it) }

    @Test
    fun `only complete same bundle lost context diagnostics are accepted`() {
        assertTrue(ForcedGpuLossDiagnostics.onlyLostContextShaderDumps(emptyList(), source))
        assertTrue(ForcedGpuLossDiagnostics.onlyLostContextShaderDumps(block + block, source))
        assertFalse(ForcedGpuLossDiagnostics.onlyLostContextShaderDumps(block.dropLast(1), source))
        assertFalse(ForcedGpuLossDiagnostics.onlyLostContextShaderDumps(block + entry("unexpected error"), source))
        assertFalse(ForcedGpuLossDiagnostics.onlyLostContextShaderDumps(block.map { it.copy(source = "other.js") }, source))
        assertFalse(ForcedGpuLossDiagnostics.onlyLostContextShaderDumps(block.dropLast(1) + entry("syntax error"), source))
        assertFalse(ForcedGpuLossDiagnostics.onlyLostContextShaderDumps(block.toMutableList().apply { set(3, entry("   3\tvoid main() {}")) }, source))
        assertFalse(ForcedGpuLossDiagnostics.onlyLostContextShaderDumps(List(9) { block }.flatten(), source))
    }
}
