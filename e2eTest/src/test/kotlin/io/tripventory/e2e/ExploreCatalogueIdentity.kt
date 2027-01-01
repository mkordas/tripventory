package io.tripventory.e2e

// A real catalogue UUID has a stable nested details action even when the row's
// art-ready suffix appears. A ranked editorial row or suggestion is not equivalent.
private val catalogueExploreRowId = Regex(
    "^explore-result-([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})(?:-art-ready-[a-z_]+)?$",
)

internal fun catalogueExploreActionId(rowId: String, actionIds: List<String>): String? {
    val id = catalogueExploreRowId.matchEntire(rowId)?.groupValues?.get(1) ?: return null
    return id.takeIf { actionIds == listOf("explore-place-open-$id") }
}
