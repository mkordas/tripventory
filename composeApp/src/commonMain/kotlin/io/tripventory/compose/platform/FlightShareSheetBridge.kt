package io.tripventory.compose.platform

/**
 * Dedicated bridge for sharing plain text + URL via the native OS share sheet
 * (`ACTION_SEND` on Android, `UIActivityViewController` on iOS, Web Share API with clipboard fallback on Web).
 */
expect fun shareFlightTextAndUrl(title: String, text: String, url: String?): Boolean
