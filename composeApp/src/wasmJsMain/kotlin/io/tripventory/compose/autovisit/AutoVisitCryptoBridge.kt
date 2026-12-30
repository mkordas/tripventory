package io.tripventory.compose.autovisit

import io.tripventory.shared.offline.AutoVisitPayloadCipher
import io.tripventory.shared.offline.UnavailableAutoVisitCipher

actual object AutoVisitCryptoBridge {
    actual fun cipher(): AutoVisitPayloadCipher = UnavailableAutoVisitCipher
}
