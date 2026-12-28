package io.tripventory.compose.motion.editorial

import kotlin.js.JsString
import kotlin.js.Promise
import kotlinx.coroutines.await

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("""async (limit) => {
    const text = await navigator.clipboard.readText();
    return text.slice(0, limit + 1);
}""")
private external fun browserPaste(limit: Int): Promise<JsString>

@OptIn(ExperimentalWasmJsInterop::class)
internal actual suspend fun readEditorialPaste(maxChars: Int, nativeRead: () -> String): String =
    browserPaste(maxChars).await().toString()
