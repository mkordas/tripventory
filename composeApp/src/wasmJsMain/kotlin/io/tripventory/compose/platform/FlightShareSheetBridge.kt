package io.tripventory.compose.platform

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun(
    """(title, text, url) => {
        try {
            if (navigator.share) {
                const payload = url ? { title: title, text: text, url: url } : { title: title, text: text };
                navigator.share(payload).catch(() => {});
                return true;
            }
            if (navigator.clipboard && navigator.clipboard.writeText) {
                navigator.clipboard.writeText(url ? text + '\n' + url : text).catch(() => {});
                return true;
            }
            return false;
        } catch (e) {
            return false;
        }
    }"""
)
private external fun webShareTextAndUrl(title: String, text: String, url: String): Boolean

actual fun shareFlightTextAndUrl(title: String, text: String, url: String?): Boolean =
    webShareTextAndUrl(title, text, url.orEmpty())
