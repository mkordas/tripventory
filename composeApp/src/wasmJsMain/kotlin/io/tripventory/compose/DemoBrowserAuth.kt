@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package io.tripventory.compose

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.js.js

private const val MODE = "tripventory-demo-browser"

internal class DemoBrowserAuth(private val google: GoogleAuthProvider) : GoogleAuthProvider by google, DemoCodeEntry {
    private var demo: GoogleAccount? = null
    private var expired: (suspend () -> Unit)? = null
    override var demoAvailable = false
        private set

    private suspend fun status(): GoogleAccount? = suspendCancellableCoroutine { continuation ->
        demoStatus { enabled, id ->
            if (continuation.isActive) {
                demoAvailable = enabled
                continuation.resume(id.takeIf(String::isNotBlank)?.let { GoogleAccount("demo-$it", null, null, isDemo = true) })
            }
        }
    }

    override suspend fun restoreSession(): GoogleAccount? {
        demo = status()
        return demo ?: google.restoreSession()
    }

    override fun currentAccountOrNull() = demo ?: google.currentAccountOrNull()
    override suspend fun accessTokenOrNull() = if (demo != null) MODE else google.accessTokenOrNull()
    override fun setOnSessionExpired(listener: (suspend () -> Unit)?) {
        expired = listener
        google.setOnSessionExpired(listener)
    }

    override suspend fun refreshAccessTokenAfterUnauthorized(failedToken: String?): String? {
        if (failedToken != MODE) return google.refreshAccessTokenAfterUnauthorized(failedToken)
        if (demo != null && status() == null) {
            try { clearDemo() } finally { expired?.invoke() }
        }
        return null
    }

    override suspend fun enterDemo(strings: UiStrings): GoogleAccount? {
        val success = suspendCancellableCoroutine { continuation ->
            demoForm(strings.text(UiText.DEMO_CODE), strings.text(UiText.DEMO_OPEN), strings.text(UiText.AUTH_CANCEL),
                strings.text(UiText.DEMO_ERROR)) { ok -> if (continuation.isActive) continuation.resume(ok) }
            continuation.invokeOnCancellation { removeDemoForm() }
        }
        if (!success) return null
        demo = status() ?: error("Demo session unavailable")
        return demo
    }

    override suspend fun watchDemoSession() {
        val account = demo ?: return
        while (demo == account) {
            kotlinx.coroutines.delay(15_000)
            if (demo == account && status() == null && demo == account) {
                try { clearDemo() } finally { expired?.invoke() }
            }
        }
    }

    private suspend fun clearDemo() {
        val account = demo ?: return
        demo = null
        io.tripventory.compose.autovisit.AutoVisitRuntime.erase(account.subject)
    }

    override suspend fun signOut() {
        if (demo == null) return google.signOut()
        val ended = suspendCancellableCoroutine { cont -> demoLogout { if (cont.isActive) cont.resume(it) } }
        check(ended) { "Demo sign-out unavailable" }
        clearDemo()
    }
}

private fun demoStatus(done: (Boolean, String) -> Unit): Unit = js("""(() => {
    fetch('/api/v1/auth/sessions/demo', {credentials:'same-origin', cache:'no-store', redirect:'error'})
        .then(r => r.ok ? r.json() : {}).then(v => done(v.enabled === true, v.accountId || ''))
        .catch(() => done(false, ''));
})()""")

private fun demoLogout(done: (Boolean) -> Unit): Unit = js("""(() => {
    fetch('/api/v1/auth/sessions/demo/logout', {method:'POST', credentials:'same-origin', cache:'no-store',
        redirect:'error', headers:{'X-Tripventory-Session':'1'}}).then(r => done(r.ok)).catch(() => done(false));
})()""")

private fun removeDemoForm(): Unit = js("document.getElementById('private-demo-dialog')?.remove()")

private fun demoForm(label: String, submit: String, cancel: String, failure: String, done: (Boolean) -> Unit): Unit = js("""(() => {
    const dialog = document.createElement('dialog');
    dialog.id = 'private-demo-dialog';
    dialog.setAttribute('aria-labelledby','private-demo-label');
    dialog.style.cssText = 'background:#182029;color:#f2f5f8;border:1px solid #536474;border-radius:20px;padding:clamp(12px,4vw,24px);width:min(26rem,calc(100% - 24px));max-height:calc(100dvh - 24px);overflow:auto;overflow-wrap:anywhere;box-sizing:border-box;font:1rem/1.5 system-ui';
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
    input.style.cssText='min-width:0;background:#111820;color:inherit;border:1px solid #9aaeba;border-radius:.65rem;padding:.75rem;font:inherit';
    const error = document.createElement('div'); error.setAttribute('role','alert'); error.hidden = true;
    const enter = document.createElement('button'); enter.type='submit'; enter.textContent = submit;
    const back = document.createElement('button'); back.type='button'; back.textContent = cancel;
    for (const b of [enter,back]) b.style.cssText='border:0;border-radius:2rem;padding:.75rem;font:inherit;font-weight:600;cursor:pointer;background:#a5d6e6;color:#10242e';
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
