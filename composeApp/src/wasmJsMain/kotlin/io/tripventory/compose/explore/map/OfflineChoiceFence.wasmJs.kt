@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package io.tripventory.compose.explore.map

@JsFun("() => { try { return localStorage.getItem('tripventory-map-choice-fence') || ''; } catch (_) { return ''; } }")
private external fun readChoiceFence(): String
@JsFun("(token) => { try { localStorage.setItem('tripventory-map-choice-fence', token); return localStorage.getItem('tripventory-map-choice-fence') === token; } catch (_) { return false; } }")
private external fun writeChoiceFence(token: String): Boolean

internal actual val platformOfflineChoiceFence: OfflineChoiceFence = object : OfflineChoiceFence {
    override fun read(): String? = readChoiceFence().takeIf { it.isNotEmpty() }
    override fun write(token: String): Boolean = writeChoiceFence(token)
}
