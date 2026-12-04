@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package io.tripventory.compose

import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.js.js

private fun readGoogleWebClientId(): String = js("document.querySelector('meta[name=\\\"google-signin-client_id\\\"]')?.getAttribute('content') || ''")

private fun loadGoogleIdentityServices(onReady: (Boolean) -> Unit): Unit = js("""(() => {
    if (globalThis.google?.accounts?.id) { onReady(true); return; }
    let script = document.getElementById('tripventory-google-identity-services');
    if (script?.dataset.loadState === 'loaded') { onReady(!!globalThis.google?.accounts?.id); return; }
    if (script?.dataset.loadState === 'failed') { script.remove(); script = null; }
    if (script) {
        script.addEventListener('load', () => onReady(!!globalThis.google?.accounts?.id), { once: true });
        script.addEventListener('error', () => onReady(false), { once: true });
        return;
    }
    script = document.createElement('script');
    script.id = 'tripventory-google-identity-services';
    script.dataset.loadState = 'loading';
    script.src = 'https://accounts.google.com/gsi/client';
    script.async = true;
    script.defer = true;
    script.onload = () => { script.dataset.loadState = 'loaded'; onReady(!!globalThis.google?.accounts?.id); };
    script.onerror = () => { script.dataset.loadState = 'failed'; onReady(false); };
    document.head.appendChild(script);
})()""")

private fun renderGoogleIdentityButton(
    clientId: String,
    languageTag: String,
    headingText: String,
    cancelText: String,
    onCredential: (String, String, String, String) -> Unit,
    onCancel: () -> Unit
): Unit = js("""(() => {
    if (!globalThis.google?.accounts?.id) return;
    const previous = document.getElementById('tripventory-google-signin-overlay');
    previous?.remove();
    const overlay = document.createElement('div');
    overlay.id = 'tripventory-google-signin-overlay';
    overlay.setAttribute('lang', languageTag);
    Object.assign(overlay.style, {
        position: 'fixed', inset: '0', zIndex: '2147483647',
        display: 'flex', alignItems: 'center', justifyContent: 'center',
        background: 'rgba(0,0,0,0.42)', padding: '24px', boxSizing: 'border-box'
    });
    const panel = document.createElement('div');
    Object.assign(panel.style, {
        display: 'flex', flexDirection: 'column', alignItems: 'center', gap: '18px',
        width: 'min(100%, 360px)', padding: '28px 20px', borderRadius: '20px',
        background: '#ffffff', boxShadow: '0 12px 40px rgba(0,0,0,0.24)'
    });
    const heading = document.createElement('div');
    heading.textContent = headingText;
    heading.setAttribute('role', 'heading');
    heading.setAttribute('aria-level', '2');
    heading.style.cssText = 'font: 600 18px system-ui; color: #202124';
    const buttonMount = document.createElement('div');
    buttonMount.id = 'tripventory-google-signin-button';
    const cancel = document.createElement('button');
    cancel.type = 'button';
    cancel.textContent = cancelText;
    cancel.style.cssText = 'border:0;background:transparent;color:#5f6368;font:500 14px system-ui;padding:8px 18px;cursor:pointer';
    cancel.onclick = () => { overlay.remove(); onCancel(); };
    panel.append(heading, buttonMount, cancel);
    overlay.appendChild(panel);
    overlay.addEventListener('click', event => {
        if (event.target === overlay) { overlay.remove(); onCancel(); }
    });
    document.body.appendChild(overlay);
    globalThis.google.accounts.id.initialize({
        client_id: clientId,
        auto_select: false,
        callback: (response) => {
            const token = response?.credential || '';
            if (!token) return;
            let claims = {};
            try {
                const encoded = token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/');
                const padded = encoded + '='.repeat((4 - encoded.length % 4) % 4);
                const json = atob(padded);
                const decoded = decodeURIComponent(Array.from(json, c => '%' + c.charCodeAt(0).toString(16).padStart(2, '0')).join(''));
                claims = JSON.parse(decoded);
            } catch (_) { }
            overlay.remove();
            onCredential(token, claims.sub || '', claims.email || '', claims.name || '');
        }
    });
    globalThis.google.accounts.id.renderButton(buttonMount, {
        type: 'standard', theme: 'outline', size: 'large', text: 'continue_with',
        shape: 'rectangular', width: 280, logo_alignment: 'left', locale: languageTag.split('-')[0]
    });
})()""")

private fun disableGoogleAutoSelect(): Unit = js("globalThis.google?.accounts?.id?.disableAutoSelect?.()")

private class WasmGoogleAuthProvider(private val clientId: String) : GoogleAuthProvider {
    private var idToken: String? = null
    private var account: GoogleAccount? = null
    private var pending: CancellableContinuation<GoogleAccount>? = null

    override fun currentAccountOrNull(): GoogleAccount? = account
    override suspend fun restoreSession(): GoogleAccount? = account
    override suspend fun accessTokenOrNull(): String? = idToken

    override suspend fun signIn(languageTag: String): GoogleAccount = suspendCancellableCoroutine { continuation ->
        pending = continuation
        continuation.invokeOnCancellation { if (pending === continuation) pending = null }
        loadGoogleIdentityServices { loaded ->
            if (!loaded) {
                failPending(IllegalStateException("Google Identity Services could not be loaded. Check the network and content security policy."))
            } else {
                val language = UiLanguages.fromTag(languageTag)
                val strings = UiStrings(language)
                renderGoogleIdentityButton(
                    clientId,
                    language.tag,
                    strings.text(UiText.AUTH_WEB_TITLE),
                    strings.text(UiText.AUTH_CANCEL),
                    onCredential = { token, subject, email, displayName ->
                        if (subject.isBlank()) {
                            failPending(IllegalStateException("Google ID token has no subject claim."))
                        } else {
                            val signedIn = GoogleAccount(subject, displayName.ifBlank { null }, email.ifBlank { null })
                            idToken = token
                            account = signedIn
                            val callback = pending
                            pending = null
                            if (callback?.isActive == true) callback.resume(signedIn)
                        }
                    },
                    onCancel = { failPending(IllegalStateException("Google sign-in was cancelled.")) }
                )
            }
        }
    }

    private fun failPending(error: Throwable) {
        val callback = pending
        pending = null
        if (callback?.isActive == true) callback.resumeWithException(error)
    }

    override suspend fun signOut() {
        idToken = null
        account = null
        disableGoogleAutoSelect()
    }
}

actual fun platformGoogleAuthProvider(context: Any?, serverClientId: String?): GoogleAuthProvider? {
    val clientId = serverClientId?.trim()?.takeIf(String::isNotBlank)
        ?: readGoogleWebClientId().trim().takeIf(String::isNotBlank)
        ?: return null
    return WasmGoogleAuthProvider(clientId)
}
