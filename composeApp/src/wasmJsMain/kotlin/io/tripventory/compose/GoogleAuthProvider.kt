@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package io.tripventory.compose

import io.tripventory.shared.api.AuthSessionResponseDto
import io.tripventory.shared.api.GoogleSessionExchangeRequestDto
import io.tripventory.shared.api.LogoutSessionRequestDto
import io.tripventory.shared.api.RefreshSessionRequestDto
import io.tripventory.shared.api.SessionClientPlatform
import io.tripventory.shared.api.SessionDeliveryMode
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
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

internal fun postSessionJsonWithCredentials(
    url: String,
    bodyJson: String,
    bearerToken: String,
    onResponse: (Int, String) -> Unit,
    onError: (String) -> Unit
): Unit = js("""(() => {
    const headers = {
        'Content-Type': 'application/json',
        'Accept': 'application/json',
        'X-Tripventory-Session': '1'
    };
    if (bearerToken) headers['Authorization'] = 'Bearer ' + bearerToken;
    fetch(url, {
        method: 'POST',
        redirect: 'error',
        credentials: 'include',
        headers,
        body: bodyJson
    }).then(async (response) => {
        const text = await response.text();
        onResponse(response.status, text);
    }).catch((err) => {
        onError(String(err?.message || err || 'Network error'));
    });
})()""")

private fun maybeReturnToPendingPublicImport(): Unit = js("""(() => {
    try {
        if (document.querySelector('main[data-connect-consent]')) return;
        const key = 'tripventory.pending_import.v1';
        const raw = localStorage.getItem(key);
        if (!raw) return;
        const p = JSON.parse(raw);
        if (!p || !p.opId || !Number.isFinite(p.expiresAt) || p.expiresAt < Date.now()) {
            localStorage.removeItem(key);
            return;
        }
        const allowed = new Set([
            '/visited-countries', '/pl/visited-countries',
            '/fingerprint', '/pl/fingerprint',
            '/travel-card', '/pl/travel-card'
        ]);
        if (!allowed.has(p.returnPath) || p.autoReturnPending === false) return;
        localStorage.setItem(key, JSON.stringify({ ...p, autoReturnPending: false }));
        window.location.replace(p.returnPath);
    } catch (_) { /* ignore storage errors */ }
})()""")

/**
 * Browser session client using `credentials: 'include'` so refresh tokens stay in HttpOnly
 * cookies and are never exposed to JavaScript or Web Storage.
 */
private class WasmCookieAuthSessionClient(private val baseUrl: String) : AuthSessionClient {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    override suspend fun exchangeGoogleIdToken(
        idToken: String,
        clientPlatform: SessionClientPlatform,
        deliveryMode: SessionDeliveryMode
    ): AuthSessionResponseDto {
        val body = json.encodeToString(GoogleSessionExchangeRequestDto(idToken, clientPlatform, deliveryMode))
        val text = post("$baseUrl/api/v1/auth/sessions/google", body, bearerToken = "")
        val dto = json.decodeFromString(AuthSessionResponseDto.serializer(), text)
        maybeReturnToPendingPublicImport()
        return dto
    }

    override suspend fun refresh(
        refreshToken: String?,
        deliveryMode: SessionDeliveryMode
    ): AuthSessionResponseDto {
        val body = json.encodeToString(RefreshSessionRequestDto(refreshToken = null, deliveryMode = deliveryMode))
        val text = post("$baseUrl/api/v1/auth/sessions/refresh", body, bearerToken = "")
        return json.decodeFromString(AuthSessionResponseDto.serializer(), text)
    }

    override suspend fun logout(
        refreshToken: String?,
        accessToken: String?,
        allSessions: Boolean
    ) {
        val body = json.encodeToString(LogoutSessionRequestDto(refreshToken = null, allSessions = allSessions))
        post("$baseUrl/api/v1/auth/sessions/logout", body, bearerToken = accessToken.orEmpty())
    }

    private suspend fun post(url: String, bodyJson: String, bearerToken: String): String =
        suspendCancellableCoroutine { continuation ->
            postSessionJsonWithCredentials(
                url = url,
                bodyJson = bodyJson,
                bearerToken = bearerToken,
                onResponse = { status, text ->
                    if (!continuation.isActive) return@postSessionJsonWithCredentials
                    if (status in 200..299) {
                        continuation.resume(text)
                    } else {
                        continuation.resumeWithException(apiCallException(status, text))
                    }
                },
                onError = { message ->
                    if (continuation.isActive) {
                        continuation.resumeWithException(IllegalStateException(message))
                    }
                }
            )
        }
}

private class WasmGoogleIdentitySource(private val clientId: String) : GoogleIdentitySource {
    private var pending: CancellableContinuation<GoogleSignInCredential>? = null

    override suspend fun restoreCredential(): GoogleSignInCredential? = null

    override suspend fun signIn(languageTag: String): GoogleSignInCredential {
        val language = UiLanguages.fromTag(languageTag)
        UiStrings.ensureLoaded(language)
        return suspendCancellableCoroutine { continuation ->
        pending = continuation
        continuation.invokeOnCancellation { if (pending === continuation) pending = null }
        loadGoogleIdentityServices { loaded ->
            if (!loaded) {
                failPending(IllegalStateException("Google Identity Services could not be loaded. Check the network and content security policy."))
            } else {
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
                            val credential = GoogleSignInCredential(
                                idToken = token,
                                account = GoogleAccount(subject, displayName.ifBlank { null }, email.ifBlank { null })
                            )
                            val callback = pending
                            pending = null
                            if (callback?.isActive == true) callback.resume(credential)
                        }
                    },
                    onCancel = { failPending(IllegalStateException("Google sign-in was cancelled.")) }
                )
            }
        }
        }
    }

    private fun failPending(error: Throwable) {
        val callback = pending
        pending = null
        if (callback?.isActive == true) callback.resumeWithException(error)
    }

    override suspend fun signOut() {
        disableGoogleAutoSelect()
    }
}

actual fun platformGoogleAuthProvider(context: Any?, serverClientId: String?): GoogleAuthProvider? {
    val clientId = serverClientId?.trim()?.takeIf(String::isNotBlank)
        ?: readGoogleWebClientId().trim().takeIf(String::isNotBlank)
        ?: return null
    return DemoBrowserAuth(FirstPartySessionAuthProvider(
        identitySource = WasmGoogleIdentitySource(clientId),
        sessionClient = WasmCookieAuthSessionClient(platformApiBaseUrl()),
        refreshTokenStore = NoOpRefreshTokenStore,
        clientPlatform = SessionClientPlatform.WEB,
        deliveryMode = SessionDeliveryMode.COOKIE
    ))
}
