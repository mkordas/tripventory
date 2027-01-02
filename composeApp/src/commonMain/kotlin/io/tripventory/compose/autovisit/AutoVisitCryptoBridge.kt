package io.tripventory.compose.autovisit

import io.tripventory.shared.offline.AutoVisitPayloadCipher

/** Platform-owned hardware/OS-backed encryption bridge for automatic-visit data at rest (TV-1199). */
expect object AutoVisitCryptoBridge {
    fun cipher(): AutoVisitPayloadCipher
}

/** Convenience wrapper so thin platform hosts (androidApp) avoid referencing :shared cipher types directly. */
fun autoVisitKeyedDigest(input: String): String? = AutoVisitCryptoBridge.cipher().keyedDigest(input)
