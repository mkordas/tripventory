package io.tripventory.compose.motion.editorial

internal actual suspend fun readEditorialPaste(maxChars: Int, nativeRead: () -> String): String =
    nativeRead().take(maxChars + 1)
