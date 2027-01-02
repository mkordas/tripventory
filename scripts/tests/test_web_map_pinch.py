"""Exercise the exact dependency-free browser guard from the shipped HTML."""
import pathlib
import re
import subprocess
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[2]
HTML = ROOT / "composeApp/src/wasmJsMain/resources/index.html"


class WebMapPinchTest(unittest.TestCase):
    def test_history_scroll_policy_is_early_and_only_uses_public_history_api(self):
        page = HTML.read_text()
        script = re.search(r'<script id="tripventory-history-scroll-policy">(.*?)</script>', page, re.S)
        self.assertIsNotNone(script)
        self.assertLess(script.start(), page.index("</head>"))
        runner = """
const assert = require('node:assert/strict');
const vm = require('node:vm');
const history = {scrollRestoration: 'auto'};
vm.runInNewContext(process.argv[1], {history});
assert.equal(history.scrollRestoration, 'manual');
const unsupported = {};
vm.runInNewContext(process.argv[1], {history: unsupported});
assert.equal(Object.keys(unsupported).length, 0);
vm.runInNewContext(process.argv[1], {});
"""
        result = subprocess.run(["node", "-e", runner, script.group(1)], text=True, capture_output=True)
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)

    def test_scoped_gesture_lifetime(self):
        script = re.search(r'<script id="tripventory-map-pinch-guard">(.*?)</script>', HTML.read_text(), re.S)
        self.assertIsNotNone(script)
        runner = """
const assert = require('node:assert/strict');
const vm = require('node:vm');
const handlers = {}, windowHandlers = {};
const app = {
  getBoundingClientRect: () => ({left: 10, top: 20, width: 300, height: 600}),
  addEventListener(type, cb, options) { handlers[type] = cb; assert.equal(options.passive, false); }
};
const window = { addEventListener(type, cb) { windowHandlers[type] = cb; } };
vm.runInNewContext(process.argv[1], {document: {getElementById: () => app}, window});
const api = window.tripventoryMapPinchRegions;
const t = (clientX, clientY) => ({clientX, clientY});
const inside = t(100, 160), second = t(200, 200), outside = t(100, 550), elsewhere = t(200, 550);
function send(type, touches, cancelable = true) {
  let prevented = false;
  handlers[type]({touches, cancelable, preventDefault() { prevented = true; }});
  return prevented;
}
function end() { send('touchend', []); }
api.set(1, .1, .1, .9, .55);
assert.equal(send('touchstart', [inside]), false, 'ordinary tap remains native');
assert.equal(send('touchstart', [inside, second]), true, 'second on same map claims pinch');
assert.equal(send('touchmove', [inside, second]), true);
assert.equal(send('gesturechange', [inside, second]), true);
assert.equal(send('touchmove', [inside, second], false), false);
end();
assert.equal(send('touchstart', [outside, elsewhere]), false, 'page zoom outside map remains available');
assert.equal(send('touchmove', [inside, second]), false, 'outside-started gesture cannot be stolen');
end();
assert.equal(send('touchstart', [inside]), false);
assert.equal(send('touchstart', [inside, outside]), false, 'split map/page cannot be stolen');
end();
api.set(2, .1, .7, .9, 1);
assert.equal(send('touchstart', [inside, outside]), false, 'two different maps cannot be stolen');
end();
assert.equal(send('touchstart', [inside, second]), true, 'simultaneous two-finger contact works');
api.remove(1);
assert.equal(send('touchmove', [inside, second]), false, 'detached map releases ownership');
end();
api.set(1, .1, .1, .9, .55);
assert.equal(send('touchstart', [inside, second]), true);
windowHandlers['tripventory-recreate-viewport']();
assert.equal(send('touchmove', [inside, second]), false, 'old viewport may not retain ownership');
api.set(3, .1, .1, .9, .55);
assert.equal(send('touchstart', [inside, second]), true);
send('touchcancel', []);
assert.equal(send('touchmove', [inside, second]), false);
"""
        result = subprocess.run(["node", "-e", runner, script.group(1)], text=True, capture_output=True)
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)


if __name__ == "__main__":
    unittest.main()
