package io.tripventory.shared.domain.briefing

import io.tripventory.shared.common.contentSha256Hex

/**
 * One explicit visit receipt from a specific flight guide, per card and lounge branch.
 * Its account-scoped card/flight IDs are not public identifiers. A separate manual visit
 * (not linked to that flight) uses an independent client UUID.
 */
fun linkedLoungeVisitId(accessId: String, flightId: String, branchId: String): String {
    val digest = contentSha256Hex("lounge-visit-v1\u0000$accessId\u0000$flightId\u0000$branchId".encodeToByteArray())
    // UUIDv8 (application-defined SHA-256 content), variant 10xx.
    val variant = "89ab"[digest[16].digitToInt(16) and 3]
    return "${digest.substring(0,8)}-${digest.substring(8,12)}-8${digest.substring(13,16)}-$variant${digest.substring(17,20)}-${digest.substring(20,32)}"
}
