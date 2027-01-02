// The distribution task prepends a build-specific static file list. API responses and
// user data are never added to Cache Storage. Keep the last complete build on failure.
const root = new URL('./', self.location);
const prefix = 'tripventory-static:' + root.pathname + ':';
const bucket = prefix + version;
const files = new Set(assets.map(path => new URL(path, root).href));

self.addEventListener('install', event => event.waitUntil((async () => {
    const cache = await caches.open(bucket);
    const queue = [...files];
    // Limit parallel requests on mobile and local development servers.
    await Promise.all(Array.from({length: 4}, async () => {
        while (queue.length) {
            const url = queue.shift();
            const response = await fetch(url, {cache: 'no-cache', redirect: 'error'});
            if (!response.ok || response.type !== 'basic' ||
                (!url.endsWith('/index.html') && response.headers.get('content-type')?.includes('text/html'))) {
                throw new Error('Incomplete Tripventory distribution');
            }
            await cache.put(url, response);
        }
    }));
})()));

self.addEventListener('activate', event => event.waitUntil((async () => {
    for (const key of await caches.keys()) {
        if (key.startsWith(prefix) && key !== bucket) await caches.delete(key);
    }
    await self.clients.claim();
})()));

self.addEventListener('fetch', event => {
    const request = event.request;
    if (request.method !== 'GET' || request.headers.has('Authorization') || request.headers.has('Range')) return;
    const target = new URL(request.url);
    // Browser navigation requests can retain the Compose hash route on reload.
    target.hash = '';
    if (target.origin !== root.origin) return;
    if (request.mode === 'navigate' && target.pathname === root.pathname && !target.search) {
        target.pathname += 'index.html';
    }
    const url = target.href;
    if (!files.has(url)) return;
    event.respondWith(caches.open(bucket).then(async cache =>
        (await cache.match(url, {ignoreVary: true})) || fetch(request)));
});

// Private payloads never enter the offline HTTP cache or the URL.
// Connect consent shares the app pathname after clearing its fragment.
// Only the full application installs a listener and confirms readiness.
const pulseClients = new Set();
const pulseLinks = new Map();
self.addEventListener('push', event => {
    let data;
    try { data = event.data.json(); } catch { return; }
    if (!/^[0-9a-f-]{36}$/.test(data.flight) || !(Number(data.expires) > Date.now())) return;
    event.waitUntil(self.registration.showNotification('Tripventory', {
        tag: 'pulse-' + data.flight, body: data.body, data: {flight:data.flight, expires:data.expires}
    }));
});
self.addEventListener('notificationclick', event => {
    const {flight,expires} = event.notification.data || {};
    if (!flight || !event.notification.tag.startsWith('pulse-')) return;
    event.notification.close();
    if (!(Number(expires) > Date.now())) return;
    event.waitUntil((async () => {
        const tabs = await self.clients.matchAll({type:'window'});
        const existing = tabs.find(tab => pulseClients.has(tab.id) && new URL(tab.url).pathname === root.pathname);
        const tab = existing || await self.clients.openWindow(root.href);
        if (!tab) return;
        if (!pulseClients.has(tab.id)) {
            // Keep the worker alive during cold startup. A concurrent click supersedes
            // an older pending navigation for the same window.
            pulseLinks.get(tab.id)?.(false);
            const ready = await new Promise(resolve => {
                const timeout = setTimeout(() => finish(false), 30000);
                function finish(ok) {
                    clearTimeout(timeout);
                    pulseLinks.delete(tab.id);
                    resolve(ok);
                }
                pulseLinks.set(tab.id, finish);
            });
            if (!ready) return;
        }
        if (Number(expires) > Date.now()) {
            tab.postMessage({pulse:flight});
            if (existing) await tab.focus();
        }
    })());
});
self.addEventListener('message', event => {
    const client = event.source;
    if (event.data?.pulseReady !== true || client?.type !== 'window' ||
        new URL(client.url).pathname !== root.pathname) return;
    if (pulseClients.size >= 128) pulseClients.delete(pulseClients.values().next().value);
    pulseClients.add(client.id);
    pulseLinks.get(client.id)?.(true);
});
