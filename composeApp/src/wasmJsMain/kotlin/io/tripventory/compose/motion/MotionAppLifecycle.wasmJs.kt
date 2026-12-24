package io.tripventory.compose.motion

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("() => typeof document === 'undefined' || document.visibilityState !== 'hidden'")
private external fun isDocumentVisible(): Boolean

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("""(onChange) => {
  if (typeof document === 'undefined') return () => {};
  const listener = () => onChange(document.visibilityState !== 'hidden');
  document.addEventListener('visibilitychange', listener);
  return () => document.removeEventListener('visibilitychange', listener);
}""")
private external fun observeDocumentVisibility(onChange: (Boolean) -> Unit): () -> Unit

@Composable
internal actual fun rememberPlatformAppInForeground(): Boolean {
    var inForeground by remember { mutableStateOf(isDocumentVisible()) }
    DisposableEffect(Unit) {
        val unsubscribe = observeDocumentVisibility { visible -> inForeground = visible }
        onDispose { unsubscribe() }
    }
    return inForeground
}
