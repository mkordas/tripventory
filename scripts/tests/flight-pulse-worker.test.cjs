const test = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');
const path = require('node:path');
const worker = fs.readFileSync(path.resolve(__dirname, '../../composeApp/src/wasmJsMain/worker/offline.js'), 'utf8');

function fixture() {
    const listeners = {};
    const events = [];
    const url = 'https://example.test/';
    const tab = id => ({id, url, type: 'window', focus: () => events.push(id + ' focused'),
        postMessage: message => events.push(id + ' ' + message.pulse)});
    const consent = tab('consent'), app = tab('app');
    const self = {location: url, addEventListener: (name, fn) => { listeners[name] = fn; },
        clients: {matchAll: async () => [consent, app], openWindow: async target => {
            assert.equal(target, url);
            events.push('open');
            return app;
        }}};
    vm.runInNewContext(worker, {self, version: 'test', assets: [], URL, setTimeout, clearTimeout});
    const ready = () => listeners.message({source: app, data: {pulseReady: true}});
    function click(expires = Date.now() + 60000) {
        let task;
        listeners.notificationclick({notification: {tag: 'pulse-SYNTH', data: {flight: 'SYNTH', expires},
            close() {}}, waitUntil: promise => { task = promise; }});
        return task;
    }
    return {events, click, ready};
}

test('same-path consent cannot receive a flight intended for the ready app', async () => {
    const {events, click, ready} = fixture();
    ready();
    await click();
    assert.deepEqual(events, ['app SYNTH', 'app focused']);
});

test('cold launch waits for the listener and delivers once', async () => {
    const {events, click, ready} = fixture();
    const pending = click();
    await new Promise(resolve => setImmediate(resolve));
    assert.deepEqual(events, ['open']);
    ready();
    ready();
    await pending;
    assert.deepEqual(events, ['open', 'app SYNTH']);
});

test('expired notification cannot open a window', async () => {
    const {events, click} = fixture();
    await click(1);
    assert.deepEqual(events, []);
});
