package io.tripventory.shared.common

import io.tripventory.shared.domain.motion.Sha256

/** Platform-independent SHA-256 for content accepted from an untrusted transport. */
fun contentSha256Hex(bytes: ByteArray): String = Sha256.hex(bytes)
