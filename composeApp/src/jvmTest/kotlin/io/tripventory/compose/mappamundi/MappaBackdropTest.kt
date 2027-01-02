package io.tripventory.compose.mappamundi

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.test.Test
import kotlin.test.assertEquals

class MappaBackdropTest {
    @Test
    fun viewportDependentLabelsNeverUseTheOverscanDrawingBounds() {
        @OptIn(InternalComposeUiApi::class)
        registerSkikoComposeImplementation()
        val backdrop = MappaBackdrop()
        val viewport = Size(200f, 100f)
        val overscan = Size(300f, 150f)
        val geometrySizes = mutableListOf<Size>()
        val geometryOrigins = mutableListOf<Offset>()
        val labelSizes = mutableListOf<Size>()
        val labelOrigins = mutableListOf<Offset>()
        fun frame(origin: Offset) {
            val target = ImageBitmap(200, 100)
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(target), viewport) {
                backdrop.draw(this, "same geometry", origin, Color.Black, content = { at ->
                    geometrySizes += size
                    geometryOrigins += at
                    drawRect(Color.Blue)
                }, overlay = { at ->
                    labelSizes += size
                    labelOrigins += at
                    // A label at y=120 would be falsely admissible in the overscan
                    // image but outside the actual viewport. The real label chooser
                    // uses these same DrawScope bounds.
                    if (120f <= size.height) drawRect(Color.Red)
                })
            }
        }

        val origins = listOf(Offset.Zero, Offset(10f, 0f), Offset(20f, 0f), Offset(20f, 0f))
        origins.forEach(::frame)
        // First direct draw, then overscan recording, then image reuse, then rest.
        assertEquals(listOf(viewport, overscan, viewport), geometrySizes)
        assertEquals(listOf(Offset.Zero, Offset(60f, 25f), Offset(20f, 0f)), geometryOrigins)
        // The same actual viewport and exact current origin govern every label,
        // including the cached drag frame and the first stationary redraw.
        assertEquals(List(origins.size) { viewport }, labelSizes)
        assertEquals(origins, labelOrigins)
    }
}
