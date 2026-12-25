package io.tripventory.shared.domain.motion

import kotlin.test.Test
import kotlin.test.assertEquals

class MotionErrorPathsTest {
    @Test
    fun compositionErrorsKeepOnlySchemaPathsAndNeverSubmittedDetails() {
        val known = "$.scenes[0].nodes[2].content.spans[0].text"
        val error = MotionError("$known.SyntheticPrivateName", MotionErrorCode.UNSAFE_REFERENCE, "Synthetic private text")
        assertEquals(MotionError(known, error.code), MotionErrorPaths.redactComposition(error))
        assertEquals(MotionError("$", error.code), MotionErrorPaths.redactComposition(MotionError("$.SyntheticPrivateName", error.code, "Synthetic private text")))
    }

    @Test
    fun personalAndEditorialErrorsKeepTheirOwnSchemaVocabulary() {
        val error = MotionError("$.scenes[0].headlineKey.SyntheticPrivateName", MotionErrorCode.UNSAFE_REFERENCE)
        assertEquals(MotionError("$.scenes[0].headlineKey", error.code), MotionErrorPaths.redactPersonalProject(error))
        assertEquals(MotionError("$.scenes[0]", error.code), MotionErrorPaths.redactComposition(error))
    }
}
