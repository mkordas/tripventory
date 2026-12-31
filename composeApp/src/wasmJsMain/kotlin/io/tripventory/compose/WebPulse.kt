package io.tripventory.compose

internal fun installWebPulse() {
    if (listenForPulse { FlightPulseDevice.open(it) }) {
        FlightPulseDevice.install { requestWebPulse { id, token -> FlightPulseDevice.complete(id, "WEB", token) } }
    }
}

private fun listenForPulse(open: (String) -> Unit): Boolean = js("""(() => {
    if (!navigator.serviceWorker || !window.PushManager || !window.Notification) return false;
    navigator.serviceWorker.addEventListener('message', e => {
        if (e.source === navigator.serviceWorker.controller && typeof e.data?.pulse === 'string') open(e.data.pulse);
    });
    navigator.serviceWorker.controller?.postMessage({pulseReady:true});
    return !!document.querySelector('meta[name="pulse-vapid"]')?.content;
})()""")

private fun requestWebPulse(done: (String, String) -> Unit): Unit = js("""(() => {
    Notification.requestPermission().then(async permission => {
        if (permission !== 'granted') throw new Error();
        const key = document.querySelector('meta[name="pulse-vapid"]').content;
        const registration = await navigator.serviceWorker.ready;
        const subscription = await registration.pushManager.subscribe({userVisibleOnly:true, applicationServerKey:key});
        let id = localStorage.getItem('pulse-device');
        if (!id) { id = crypto.randomUUID(); localStorage.setItem('pulse-device',id); }
        done(id,JSON.stringify(subscription));
    }).catch(() => done('',''));
})()""")
