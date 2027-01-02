package io.tripventory.e2e

// Require both the canonical, artwork-independent catalogue row identity and its
// one matching nested details action. A ranked editorial row is not equivalent.
internal fun catalogueExploreActionId(rowId: String, actionIds: List<String>): String? {
    val id = catalogueExploreResultId(rowId) ?: return null
    return id.takeIf { actionIds == listOf("explore-place-open-$id") }
}
