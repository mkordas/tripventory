package io.tripventory.compose.mappamundi

/** Local browser proof only. Native and normal production rendering do not allocate probe state. */
internal expect fun platformMappaDrawProbeEnabled(): Boolean
internal expect fun platformRecordMappaMovingDraw(posesMs: Double, geometryMs: Double, overlayMs: Double, totalMs: Double, geometryCalls: Int)
