@file:JsModule("./skiko.mjs")
package io.tripventory.compose.timelinefilm

/** The running Skia module. Its memory holds the finished picture, so the encoder can read it without another copy. */
internal external val loadedWasm: JsAny

/** The WebGL contexts of the same module. Skia can only draw into one that is registered here. */
internal external val GL: JsAny
