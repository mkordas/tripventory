@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package io.tripventory.compose

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.coroutines.resume
import kotlin.js.js

private const val MODE = "tripventory-demo-browser"

private val bindingPattern = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
private data class DemoStatus(val account: GoogleAccount, val binding: String)
private class DemoLogin(val status: DemoStatus, val generation: GoogleLoginGeneration)

internal class DemoBrowserAuth(private val google: GoogleAuthProvider) : GoogleAuthProvider by google, DemoCodeEntry {
    private var selectedDemo = false
    private var demo: DemoLogin? = null
    private val demoGeneration = MutableStateFlow<GoogleLoginGeneration?>(null)
    override val loginGeneration: StateFlow<GoogleLoginGeneration?>?
        get() = if (selectedDemo) demoGeneration else google.loginGeneration
    private var expired: (suspend () -> Unit)? = null
    override var demoAvailable = false
        private set

    private suspend fun status(): DemoStatus? = suspendCancellableCoroutine { continuation ->
        demoStatus { enabled, id, binding ->
            if (continuation.isActive) {
                demoAvailable = enabled
                continuation.resume(if (enabled && bindingPattern.matches(id) && bindingPattern.matches(binding)) {
                    DemoStatus(GoogleAccount("demo-$id", null, null, isDemo = true), binding)
                } else null)
            }
        }
    }

    private fun install(status: DemoStatus): GoogleAccount {
        // Retire any prior headless/foreground collection before publishing demo login.
        io.tripventory.compose.autovisit.AutoVisitRuntime.signedOut()
        selectedDemo = true
        val login = DemoLogin(status, GoogleLoginGeneration(status.account.subject))
        demo = login
        demoGeneration.value = login.generation
        return status.account
    }

    override suspend fun restoreSession(): GoogleAccount? {
        demo?.let { return it.status.account }
        if (selectedDemo) return null
        val status = status()
        if (status != null) return install(status)
        return google.restoreSession()
    }

    override fun currentAccountOrNull() = if (selectedDemo) demo?.status?.account else google.currentAccountOrNull()
    override suspend fun accessTokenOrNull() =
        if (selectedDemo) demo?.status?.binding?.let { "$MODE.$it" } else google.accessTokenOrNull()

    override suspend fun signIn(languageTag: String): GoogleAccount {
        check(demo == null) { "Sign out of demo first" }
        val account = google.signIn(languageTag)
        selectedDemo = false
        return account
    }

    override fun setOnSessionExpired(listener: (suspend () -> Unit)?) {
        expired = listener
        google.setOnSessionExpired(if (listener == null) null else suspend { if (!selectedDemo) listener() })
    }

    private fun DemoLogin.matches(status: DemoStatus?) =
        status != null && status.binding == this.status.binding && status.account.subject == this.status.account.subject

    override suspend fun refreshAccessTokenAfterUnauthorized(failedToken: String?): String? {
        if (!selectedDemo) {
            if (failedToken?.startsWith(MODE) == true) return null
            return google.refreshAccessTokenAfterUnauthorized(failedToken)
        }
        val captured = demo ?: return null
        if (failedToken != "$MODE.${captured.status.binding}") return null
        if (!captured.matches(status()) && demo === captured) {
            try { clearDemo(captured) } finally { if (selectedDemo && demo == null) expired?.invoke() }
        }
        return null
    }

    override suspend fun enterDemo(strings: UiStrings): GoogleAccount? {
        check(currentAccountOrNull() == null) { "Sign out before entering demo" }
        val success = suspendCancellableCoroutine { continuation ->
            demoForm(strings.text(UiText.DEMO_CODE), strings.text(UiText.DEMO_OPEN), strings.text(UiText.AUTH_CANCEL),
                strings.text(UiText.DEMO_ERROR)) { ok -> if (continuation.isActive) continuation.resume(ok) }
            continuation.invokeOnCancellation { removeDemoForm() }
        }
        if (!success) return null
        return install(status() ?: error("Demo session unavailable"))
    }

    override suspend fun watchDemoSession() {
        val captured = demo ?: return
        while (demo === captured) {
            kotlinx.coroutines.delay(15_000)
            if (demo === captured && !captured.matches(status()) && demo === captured) {
                try { clearDemo(captured) } finally { if (selectedDemo && demo == null) expired?.invoke() }
            }
        }
    }

    private suspend fun clearDemo(captured: DemoLogin) {
        if (demo !== captured) return
        demo = null
        demoGeneration.value = null
        io.tripventory.compose.autovisit.AutoVisitRuntime.erase(captured.status.account.subject)
    }

    override suspend fun signOut() {
        if (!selectedDemo) return google.signOut()
        val captured = demo ?: return
        val ended = suspendCancellableCoroutine { cont ->
            demoLogout(captured.status.binding) { if (cont.isActive) cont.resume(it) }
        }
        if (!ended && captured.matches(status())) error("Demo sign-out unavailable")
        clearDemo(captured)
    }
}

private fun demoStatus(done: (Boolean, String, String) -> Unit): Unit = js("""(() => {
    fetch('/api/v1/auth/sessions/demo', {credentials:'same-origin', cache:'no-store', redirect:'error'})
        .then(r => r.ok ? r.json() : {}).then(v => done(v.enabled === true,
            typeof v.accountId === 'string' ? v.accountId : '', typeof v.sessionBinding === 'string' ? v.sessionBinding : ''))
        .catch(() => done(false, '', ''));
})()""")

private fun demoLogout(binding: String, done: (Boolean) -> Unit): Unit = js("""(() => {
    fetch('/api/v1/auth/sessions/demo/logout', {method:'POST', credentials:'same-origin', cache:'no-store',
        redirect:'error', headers:{'X-Tripventory-Session':'1','X-Tripventory-Demo-Binding':binding}}).then(r => done(r.ok)).catch(() => done(false));
})()""")

private fun removeDemoForm(): Unit = js("document.getElementById('private-demo-dialog')?.remove()")

private fun demoForm(label: String, submit: String, cancel: String, failure: String, done: (Boolean) -> Unit): Unit = js("""(() => {
    const dialog = document.createElement('dialog');
    dialog.id = 'private-demo-dialog';
    dialog.setAttribute('aria-labelledby','private-demo-label');
    dialog.style.cssText = 'background:#1c2535;color:#e8ebf5;border:1px solid #343d52;border-radius:20px;padding:clamp(12px,4vw,24px);width:min(26rem,calc(100% - 24px));max-height:calc(100dvh - 24px);overflow:auto;overflow-wrap:anywhere;box-sizing:border-box;font:1rem/1.5 system-ui';
    const form = document.createElement('form');
    form.style.cssText='display:grid;grid-template-columns:minmax(0,1fr);gap:clamp(8px,2vh,16px)';
    const title = document.createElement('label');
    title.textContent = label;
    title.id = 'private-demo-label';
    title.htmlFor = 'private-demo-code';
    title.style.cssText = 'font-size:1.25rem;font-weight:600';
    const input = document.createElement('input');
    input.type = 'password'; input.autocomplete = 'current-password'; input.id = 'private-demo-code';
    input.name = 'demo-code'; input.required = true; input.maxLength = 128;
    input.style.cssText='min-width:0;background:#101522;color:inherit;border:1px solid #77839a;border-radius:.65rem;padding:.75rem;font:inherit';
    const error = document.createElement('div'); error.setAttribute('role','alert'); error.hidden = true; error.style.color='#ffb4ab';
    const enter = document.createElement('button'); enter.type='submit'; enter.textContent = submit;
    const back = document.createElement('button'); back.type='button'; back.textContent = cancel;
    for (const b of [enter,back]) b.style.cssText='border:0;border-radius:2rem;padding:.75rem;font:inherit;font-weight:600;cursor:pointer;background:#879cf3;color:#101522';
    back.style.background='transparent'; back.style.color='inherit';
    const close = (success) => { input.value=''; dialog.close(); dialog.remove(); done(success); };
    back.onclick=() => close(false);
    dialog.oncancel=(e) => { e.preventDefault(); if (!enter.disabled) close(false); };
    form.onsubmit=async e => {
        e.preventDefault(); if (enter.disabled) return;
        enter.disabled=true; back.disabled=true; error.hidden=true;
        try {
            const request=fetch('/api/v1/auth/sessions/demo',{method:'POST',credentials:'same-origin',
                redirect:'error',cache:'no-store',headers:{'Content-Type':'text/plain','X-Tripventory-Session':'1'},body:input.value});
            input.value='';
            if ((await request).ok) { close(true); return; }
        } catch (_) {}
        error.hidden=false; error.textContent=failure; input.setAttribute('aria-invalid','true');
        enter.disabled=false; back.disabled=false; input.focus();
    };
    form.append(title,input,error,enter,back); dialog.append(form); document.body.append(dialog);
    dialog.showModal(); input.focus();
})()""")
