@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package io.tripventory.compose

import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.js.js

// Keep the handle out of the route codec, offline state, screen analytics and reload history.
private fun takeConsentHandle(): String = js("""(() => {
    if (!location.hash.startsWith('#connect=')) return '';
    const handle = location.hash.slice(9);
    history.replaceState(null, '', location.pathname);
    if (window.self !== window.top || !/^consent_[A-Za-z0-9_-]{32,100}$/.test(handle)) return 'invalid';
    return handle;
})()""")

private fun returnToChatGPT(url: String): Unit = js("""(() => {
    const target = new URL(url);
    if (target.origin === 'https://chatgpt.com') location.replace(target.href);
})()""")

private fun showConsent(
    title: String, details: String, positive: String, negative: String, onChoice: (String) -> Unit
): Unit = js("""(() => {
    const root = document.getElementById('tripventory-app');
    const page = document.createElement('main');
    page.dataset.connectConsent = 'true';
    page.style.cssText = 'height:100%;overflow:auto;background:#0a1c24;color:#eef6f5;font:16px/1.5 system-ui';
    const panel = document.createElement('section');
    panel.style.cssText = 'max-width:480px;margin:auto;padding:clamp(24px,6vh,80px) 24px';
    const label = document.createElement('strong');
    label.textContent = 'TRIPVENTORY  /  CONNECT';
    label.style.cssText = 'letter-spacing:.13em;color:#86e2cd;font-size:12px';
    const heading = document.createElement('h1');
    heading.textContent = title;
    heading.style.cssText = 'line-height:1.15;font-size:30px';
    const body = document.createElement('p');
    body.style.cssText = 'white-space:pre-wrap;overflow-wrap:anywhere;color:#d0dfdf';
    body.textContent = details;
    panel.append(label, heading, body);
    const button = (text, choice) => {
        if (!text) return;
        const el = document.createElement('button');
        el.textContent = text;
        el.style.cssText = 'width:100%;padding:14px;border:1px solid #86e2cd;border-radius:12px;margin:6px 0;font:inherit;cursor:pointer;' +
            (choice === 'approve' ? 'background:#86e2cd;color:#072d27' : 'background:transparent;color:white');
        el.onclick = () => {
            panel.querySelectorAll('button').forEach(b => b.disabled = true);
            onChoice(choice);
        };
        panel.append(el);
    };
    button(positive, 'approve');
    button(negative, 'deny');
    page.append(panel);
    root.replaceChildren(page);
})()""")

internal fun startConnectConsent(): Boolean {
    val handle = takeConsentHandle()
    if (handle.isEmpty()) return false
    fun message(title: String, detail: String = "") = showConsent(title, detail, "", "") {}
    fun failed() = message("Request unavailable", "Return to ChatGPT and start again with the correct Tripventory account.")
    val provider = platformGoogleAuthProvider()
    if (provider == null || handle == "invalid") {
        failed()
        return true
    }
    val scope = MainScope()
    fun send(action: String) {
        scope.launch {
            try {
                val account = checkNotNull(provider.currentAccountOrNull())
                check(!account.isDemo)
                val token = checkNotNull(provider.accessTokenOrNull())
                postSessionJsonWithCredentials(
                    platformApiBaseUrl().trimEnd('/') + "/api/v1/connect/consent",
                    Json.encodeToString(mapOf("handle" to handle, "action" to action)),
                    token,
                    onResponse = { status, raw ->
                        runCatching {
                            check(status == 200)
                            val result = Json.decodeFromString<Map<String, String>>(raw)
                            when {
                                "message" in result -> message(result.getValue("message"))
                                action == "claim" -> showConsent(
                                    result.getValue("title"),
                                    listOfNotNull(account.email ?: account.displayName, result.getValue("detail")).joinToString("\n\n"),
                                    result.getValue("approve"), "Deny"
                                ) { choice -> send(choice) }
                                else -> returnToChatGPT(result.getValue("redirect"))
                            }
                        }.onFailure { failed() }
                    },
                    onError = { failed() }
                )
            } catch (_: Exception) {
                failed()
            }
        }
    }
    message("Checking your Tripventory session…")
    scope.launch {
        if (runCatching { provider.restoreSession() }.getOrNull() != null) {
            send("claim")
        } else {
            showConsent("Sign in to Tripventory", "You can review the request before deciding.", "Sign in with Google", "") {
                scope.launch {
                    runCatching { provider.signIn() }.onSuccess { send("claim") }.onFailure { failed() }
                }
            }
        }
    }
    return true
}
