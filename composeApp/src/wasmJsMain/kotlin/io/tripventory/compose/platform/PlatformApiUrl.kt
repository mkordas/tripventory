package io.tripventory.compose

// The Codespaces preview serves web and API at one private, HTTPS-forwarded origin.
// Keep the original localhost API for regular local development and browser E2E.
@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("""() => {
    if (typeof location === 'undefined') return '';
    if (location.origin === 'https://tripventory-test-424715901681.europe-west3.run.app') return location.origin;
    const localPreview = (location.hostname === 'localhost' || location.hostname === '127.0.0.1') && location.port === '8081';
    const codespacePreview = location.protocol === 'https:' && /^[a-z0-9-]+-8081[.]app[.]github[.]dev$/.test(location.hostname);
    if (!localPreview && !codespacePreview) return '';
    const scope = location.pathname.match(/^\/preview\/p[0-9]+-[a-f0-9]{40}-[a-f0-9]{32}(?=\/|$)/);
    return location.origin + (scope ? scope[0] : '');
}""")
internal external fun browserPreviewOrigin(): String

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("""() => {
    if (typeof location === 'undefined' || location.protocol !== 'https:') return '';
    const configured = document.querySelector('meta[name="tripventory-api-mode"]')?.content === 'same-origin';
    return configured || location.origin === 'https://tripventory.app' ? location.origin : '';
}""")
private external fun productionApiOrigin(): String

actual fun platformApiBaseUrl(): String = browserPreviewOrigin().ifEmpty {
    productionApiOrigin().ifEmpty { "http://127.0.0.1:8081" }
}
