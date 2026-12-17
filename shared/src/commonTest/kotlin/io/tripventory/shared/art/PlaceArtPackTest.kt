package io.tripventory.shared.art

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlaceArtPackTest {
    private fun sampleDrawing(key: String, offset: Float = 0f): PlaceArtDrawing {
        val svg = """
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 96 96" data-accents="cobalt,ochre">
              <g id="backdrop">
                <circle cx="${48f + offset}" cy="48" r="36" class="t-light" />
              </g>
              <g id="subject">
                <path d="M${16f + offset} 80 L48 16 L80 80 Z" class="t-ink" />
              </g>
              <g id="detail">
                <path d="M36 60 Q48 44 60 60" class="t-shade" fill="none" stroke-width="2" stroke-linecap="butt" stroke-linejoin="bevel" />
              </g>
              <g id="accent">
                <path d="M48 16 C52 24 54 30 48 36" class="t-a1" fill="none" stroke-width="1.5" />
              </g>
            </svg>
        """.trimIndent()
        return PlaceArtSvgSubset.parse(key, svg)
    }

    @Test
    fun roundTripsDrawingsDeterministicallyAndPreservesGeometry() {
        val d1 = sampleDrawing("unesco-0252", 0f)
        val d2 = sampleDrawing("sight-eiffel-tower", 1.25f)
        val d3 = sampleDrawing("sight-matterhorn", -0.5f)

        val packA = PlaceArtPack.write(listOf(d1, d2, d3))
        val packB = PlaceArtPack.write(listOf(d3, d1, d2))
        assertEquals(packA, packB, "Pack compilation must be deterministic regardless of input order")

        val index = PlaceArtPackIndex.decode(packA.indexBytes)
        assertEquals(3, index.size)
        assertEquals(listOf("sight-eiffel-tower", "sight-matterhorn", "unesco-0252"), index.artKeys())
        assertNull(index.entryFor("sight-missing"))

        for (expected in listOf(d1, d2, d3)) {
            val entry = index.entryFor(expected.artKey)!!
            val chunk = packA.chunks[entry.chunkIndex]
            assertTrue(chunk.bytes.size < PlaceArtPack.MAX_ALLOWED_CHUNK_BYTES)
            val decoded = PlaceArtPack.decodeEntry(chunk.bytes, entry)
            assertDrawingsClose(expected, decoded)
        }
    }

    @Test
    fun fixedMaterialTokensRoundTripWithoutChangingAccentOrLegacyWireIds() {
        val drawing = PlaceArtSvgSubset.parse(
            "three-materials",
            """<svg viewBox="0 0 96 96" data-accents="copper,sand">
                <g id="subject">
                    <rect x="10" y="12" width="30" height="70" class="t-a1"/>
                    <rect x="40" y="12" width="30" height="70" class="t-a2"/>
                    <rect x="70" y="20" width="14" height="62" class="fill-t-foliage stroke-t-foliage" stroke-width="1.5"/>
                    <rect x="84" y="20" width="6" height="62" class="fill-t-brick stroke-t-brick" stroke-width="1.5"/>
                </g>
            </svg>"""
        )
        assertEquals(PlaceArtAccentHue.COPPER, drawing.accent1)
        assertEquals(PlaceArtAccentHue.SAND, drawing.accent2)
        assertEquals((1..9).toList(), PlaceArtToken.entries.map { it.wireId })
        val shapes = drawing.layer(PlaceArtLayerId.SUBJECT)!!.shapes
        val foliage = shapes[2]
        assertEquals(PlaceArtToken.FOLIAGE, foliage.fill)
        assertEquals(PlaceArtToken.FOLIAGE, foliage.stroke)
        assertEquals(PlaceArtToken.BRICK, shapes.last().fill)
        assertEquals(PlaceArtToken.BRICK, shapes.last().stroke)
        val pack = PlaceArtPack.write(listOf(drawing))
        val entry = PlaceArtPackIndex.decode(pack.indexBytes).entryFor(drawing.artKey)!!
        assertDrawingsClose(drawing, PlaceArtPack.decodeEntry(pack.chunks[entry.chunkIndex].bytes, entry))
    }

    @Test
    fun splitsAcrossMultipleChunksUnderBudget() {
        val drawings = (1..20).map { i -> sampleDrawing("sight-place-${i.toString().padStart(2, '0')}", (i % 5).toFloat()) }
        val pack = PlaceArtPack.write(drawings, maxChunkBytes = 900)
        assertTrue(pack.chunks.size >= 3, "Expected multiple chunks, got ${pack.chunks.size}")
        for (chunk in pack.chunks) {
            assertTrue(chunk.bytes.size <= 900, "Chunk ${chunk.fileName} was ${chunk.bytes.size} bytes")
            assertTrue(chunk.bytes.size < PlaceArtPack.MAX_ALLOWED_CHUNK_BYTES)
        }
        val index = PlaceArtPackIndex.decode(pack.indexBytes)
        assertEquals(pack.chunks.size, index.chunkCount)
        for (expected in drawings) {
            val entry = index.entryFor(expected.artKey)!!
            val decoded = PlaceArtPack.decodeEntry(pack.chunks[entry.chunkIndex].bytes, entry)
            assertDrawingsClose(expected, decoded)
        }
    }

    @Test
    fun rejectsDuplicatesAndCorruptedData() {
        val d = sampleDrawing("sight-dup")
        assertFailsWith<PlaceArtPackException> { PlaceArtPack.write(listOf(d, d)) }
        assertFailsWith<PlaceArtPackException> { PlaceArtPack.write(listOf(d), maxChunkBytes = PlaceArtPack.MAX_ALLOWED_CHUNK_BYTES + 1) }

        val pack = PlaceArtPack.write(listOf(d))
        val badIndex = pack.indexBytes.copyOf().also { it[0] = 'X'.code.toByte() }
        assertFailsWith<PlaceArtPackException> { PlaceArtPackIndex.decode(badIndex) }

        val truncatedChunk = pack.chunks.first().bytes.copyOf(8)
        val entry = PlaceArtPackIndex.decode(pack.indexBytes).entryFor("sight-dup")!!
        assertFailsWith<PlaceArtPackException> { PlaceArtPack.decodeEntry(truncatedChunk, entry) }
    }

    private fun assertDrawingsClose(expected: PlaceArtDrawing, actual: PlaceArtDrawing) {
        assertEquals(expected.artKey, actual.artKey)
        assertEquals(expected.accent1, actual.accent1)
        assertEquals(expected.accent2, actual.accent2)
        assertEquals(expected.layers.size, actual.layers.size)
        for (l in expected.layers.indices) {
            val el = expected.layers[l]
            val al = actual.layers[l]
            assertEquals(el.id, al.id)
            assertEquals(el.shapes.size, al.shapes.size)
            for (s in el.shapes.indices) {
                val es = el.shapes[s]
                val as_ = al.shapes[s]
                assertEquals(es.fill, as_.fill)
                assertEquals(es.stroke, as_.stroke)
                assertEquals(es.strokeWidth, as_.strokeWidth)
                assertEquals(es.fillRule, as_.fillRule)
                assertEquals(es.lineCap, as_.lineCap)
                assertEquals(es.lineJoin, as_.lineJoin)
                assertEquals(es.commands.size, as_.commands.size)
                for (c in es.commands.indices) {
                    assertCommandsClose(es.commands[c], as_.commands[c])
                }
            }
        }
    }

    private fun assertCommandsClose(a: PlaceArtCommand, b: PlaceArtCommand) {
        val eps = 0.02f
        when (a) {
            is PlaceArtCommand.MoveTo -> {
                assertTrue(b is PlaceArtCommand.MoveTo)
                assertTrue(abs(a.x - b.x) <= eps && abs(a.y - b.y) <= eps)
            }
            is PlaceArtCommand.LineTo -> {
                assertTrue(b is PlaceArtCommand.LineTo)
                assertTrue(abs(a.x - b.x) <= eps && abs(a.y - b.y) <= eps)
            }
            is PlaceArtCommand.QuadTo -> {
                assertTrue(b is PlaceArtCommand.QuadTo)
                assertTrue(abs(a.cx - b.cx) <= eps && abs(a.cy - b.cy) <= eps && abs(a.x - b.x) <= eps && abs(a.y - b.y) <= eps)
            }
            is PlaceArtCommand.CubicTo -> {
                assertTrue(b is PlaceArtCommand.CubicTo)
                assertTrue(
                    abs(a.c1x - b.c1x) <= eps && abs(a.c1y - b.c1y) <= eps &&
                        abs(a.c2x - b.c2x) <= eps && abs(a.c2y - b.c2y) <= eps &&
                        abs(a.x - b.x) <= eps && abs(a.y - b.y) <= eps
                )
            }
            PlaceArtCommand.Close -> assertEquals(PlaceArtCommand.Close, b)
        }
    }
}
