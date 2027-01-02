package io.tripventory.compose

import io.tripventory.shared.api.RoadRecordingStopConflict
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class RoadCaptureStopErrorTest {
    private val strings = UiStrings(UiLanguages.fromTag("pl"))

    @Test
    fun stableServerConflictKindsGiveDistinctLocalizedRecoveryAndKeepSupportCodes() {
        for ((kind, key) in listOf(
            RoadRecordingStopConflict.EMPTY to UiTextWorld.STOP_RECORDING_EMPTY,
            RoadRecordingStopConflict.TIMELINE_OVERLAP to UiTextWorld.STOP_RECORDING_OVERLAP,
        )) {
            val api = apiCallException(409, """{"detail":"Konflikt","reason":"English server reason","conflict":"$kind","requestId":"TEST-123"}""")
            val shown = roadCaptureStopError(api, strings)
            assertEquals(strings.text(key), shown.message)
            assertFalse(shown.message.contains("English server reason"))
            assertEquals("TEST-123", shown.supportCode)
        }
        val unfamiliar = apiCallException(409, """{"detail":"Inny konflikt","requestId":"TEST-456","conflict":"unknown"}""")
        assertEquals("Inny konflikt", roadCaptureStopError(unfamiliar, strings).message)
        assertEquals("TEST-456", roadCaptureStopError(unfamiliar, strings).supportCode)
    }

    @Test
    fun localAndTransportFailuresDoNotMasqueradeAsEmptyRecordingsOrExposeRawExceptions() {
        val cases = listOf(
            RoadStopBlocked(RoadStopBlock.QUEUED_POINTS) to UiTextWorld.STOP_RECORDING_QUEUED,
            RoadStopBlocked(RoadStopBlock.QUEUE_CONFLICT) to UiTextWorld.GPS_CONFLICT,
            RoadStopBlocked(RoadStopBlock.LOCAL_QUEUE_UNREADABLE) to UiTextWorld.STOP_RECORDING_LOCAL_QUEUE,
            RoadStopBlocked(RoadStopBlock.UNCONFIRMED, IllegalStateException("private transport detail")) to UiTextWorld.STOP_RECORDING_UNCONFIRMED,
            ApiCallException(503, "internal") to UiTextWorld.STOP_RECORDING_UNCONFIRMED,
            ApiCallException(404, "absent") to UiTextWorld.STOP_RECORDING_UNAVAILABLE,
        )
        for ((error, key) in cases) assertEquals(strings.text(key), roadCaptureStopError(error, strings).message)
    }
}
