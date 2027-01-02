package io.tripventory.compose

import io.tripventory.compose.common.UserFacingError
import io.tripventory.compose.common.userFacingError
import io.tripventory.shared.api.RoadRecordingStopConflict

internal enum class RoadStopBlock { QUEUED_POINTS, QUEUE_CONFLICT, LOCAL_QUEUE_UNREADABLE, UNCONFIRMED }

internal class RoadStopBlocked(val block: RoadStopBlock, cause: Throwable? = null) : IllegalStateException(block.name, cause)

/** A stopped collector is paused even when saving fails. Never infer the cause from a point count or English prose. */
internal fun roadCaptureStopError(error: Throwable, strings: UiStrings): UserFacingError {
    val api = error as? ApiCallException
    val key = when ((error as? RoadStopBlocked)?.block) {
        RoadStopBlock.QUEUED_POINTS -> UiTextWorld.STOP_RECORDING_QUEUED
        RoadStopBlock.QUEUE_CONFLICT -> UiTextWorld.GPS_CONFLICT
        RoadStopBlock.LOCAL_QUEUE_UNREADABLE -> UiTextWorld.STOP_RECORDING_LOCAL_QUEUE
        RoadStopBlock.UNCONFIRMED -> UiTextWorld.STOP_RECORDING_UNCONFIRMED
        null -> when {
            api?.statusCode == 409 && api.conflict == RoadRecordingStopConflict.EMPTY -> UiTextWorld.STOP_RECORDING_EMPTY
            api?.statusCode == 409 && api.conflict == RoadRecordingStopConflict.TIMELINE_OVERLAP -> UiTextWorld.STOP_RECORDING_OVERLAP
            api?.statusCode == 404 -> UiTextWorld.STOP_RECORDING_UNAVAILABLE
            api != null && isRetryableForOffline(api) -> UiTextWorld.STOP_RECORDING_UNCONFIRMED
            else -> null
        }
    }
    return if (key != null) UserFacingError(strings.text(key), api?.requestId)
    else userFacingError(error, strings.text(UiTextWorld.STOP_RECORDING_FAILED))
}
