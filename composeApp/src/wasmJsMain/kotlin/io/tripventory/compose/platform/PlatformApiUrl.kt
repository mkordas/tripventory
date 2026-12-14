package io.tripventory.compose

// The Codespaces preview serves web and API at one private, HTTPS-forwarded origin.
// Keep the original localhost API for regular local development and browser E2E.
@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("""() => {
    if (typeof location === 'undefined') return '';
    const localPreview = (location.hostname === 'localhost' || location.hostname === '127.0.0.1') && location.port === '8081';
    const codespacePreview = location.protocol === 'https:' && /^[a-z0-9-]+-8081[.]app[.]github[.]dev$/.test(location.hostname);
    return localPreview || codespacePreview ? location.origin : '';
}""")
internal external fun browserPreviewOrigin(): String

actual fun platformApiBaseUrl(): String = browserPreviewOrigin().ifEmpty { "http://127.0.0.1:8081" }
