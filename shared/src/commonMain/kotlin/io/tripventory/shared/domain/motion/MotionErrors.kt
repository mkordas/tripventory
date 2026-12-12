package io.tripventory.shared.domain.motion

/** Machine-readable error codes; paths are JSON-pointer-like (`$.scenes[2].frames`). */
enum class MotionErrorCode {
    TOO_LARGE,
    TOO_DEEP,
    MALFORMED_JSON,
    DUPLICATE_KEY,
    UNKNOWN_KEY,
    MISSING_FIELD,
    WRONG_TYPE,
    INVALID_ENUM,
    UNKNOWN_SCENE_TYPE,
    UNSUPPORTED_VERSION,
    UNSUPPORTED_FPS,
    UNSUPPORTED_LOCALE,
    OUT_OF_RANGE,
    TOO_MANY,
    TOO_FEW,
    DUPLICATE_REF,
    DUPLICATE_ID,
    INVALID_ID,
    UNSAFE_REFERENCE,
    UNKNOWN_FACT_REF,
    INVALID_HEADLINE_KEY,
    INVALID_TRANSITION,
    INVALID_CONTEXT,
    PRIVACY_VIOLATION,
    DECODE_FAILED,
    UNSUPPORTED_CAPABILITY,
    UNKNOWN_ASSET_REF,
    UNKNOWN_CLAIM_REF,
    INCOMPATIBLE_FACT_KIND,
    INVALID_INTERVAL,
    INVALID_LAYOUT,
    MISSING_NODE,
    INVALID_TRACK,
    DUPLICATE_TRACK,
    UNKNOWN_VARIANT,
}

data class MotionError(val path: String, val code: MotionErrorCode, val detail: String = "")

sealed class MotionDecodeResult {
    data class Success(val script: MotionScript, val canonicalJson: String, val hash: String) : MotionDecodeResult()
    data class Failure(val errors: List<MotionError>) : MotionDecodeResult()
}
