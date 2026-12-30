package io.tripventory.compose.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned

// Register normalized Compose root coordinates, not physical pixels: viewport and DPR may change.
@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("(id, l, t, r, b) => { window.tripventoryMapPinchRegions?.set(id, l, t, r, b); }")
private external fun registerMapRegion(id: Int, left: Double, top: Double, right: Double, bottom: Double)

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("(id) => { window.tripventoryMapPinchRegions?.remove(id); }")
private external fun removeMapRegion(id: Int)

private var nextMapRegionId = 0

@Composable
internal fun browserMapPinchRegion(modifier: Modifier): Modifier {
    val id = remember { ++nextMapRegionId }
    DisposableEffect(id) { onDispose { removeMapRegion(id) } }
    return modifier.onGloballyPositioned { coordinates ->
        if (!coordinates.isAttached) return@onGloballyPositioned
        val root = coordinates.findRootCoordinates().size
        val bounds = coordinates.boundsInRoot()
        if (root.width <= 0 || root.height <= 0 || bounds.width <= 0f || bounds.height <= 0f) {
            removeMapRegion(id)
        } else {
            registerMapRegion(id, bounds.left.toDouble() / root.width, bounds.top.toDouble() / root.height,
                bounds.right.toDouble() / root.width, bounds.bottom.toDouble() / root.height)
        }
    }
}
