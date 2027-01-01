package io.tripventory.e2e

private const val UUID_PATTERN = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"
private val catalogueTag = Regex("^explore-result-($UUID_PATTERN)(?:-art-ready-(?:ghost|want|inked|go_again))?$")

/** Artwork hydration and ink changes alter a row's semantic tag, not its catalogue identity. */
internal fun catalogueExploreResultId(tag: String?): String? =
    tag?.let { catalogueTag.matchEntire(it)?.groupValues?.get(1) }

/** The same live row can be found before and after the asynchronous artwork transition. */
internal fun catalogueExploreResultSelector(placeId: String): String {
    require(Regex(UUID_PATTERN).matches(placeId))
    return "#explore-place-list :is([id='explore-result-$placeId'], [id^='explore-result-$placeId-art-ready-'])"
}
