package io.tripventory.compose.timelinefilm

import io.tripventory.shared.domain.timeline.TimelineLength

/** A proven codec, hardware preference and frame rate remain one inseparable capability. */
internal data class TimelineEncodeChoice(val codec: String, val hardware: String, val fps: Int) {
    val step: Int get() = TimelineLength.RATE / fps
}

/** Prefer 60 on a graphics stage and 30 on CPU; either proven rate is a valid fallback. */
internal fun timelineEncodeChoice(gpu: Boolean, fast: TimelineEncodeChoice?, slow: TimelineEncodeChoice?): TimelineEncodeChoice? =
    if (gpu) fast ?: slow else slow ?: fast
