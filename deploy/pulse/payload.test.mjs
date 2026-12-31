import test from 'node:test';
import assert from 'node:assert/strict';
import {payload,webSubscription} from './payload.mjs';
test('private and detailed messages expire independently of delivery order', () => {
  const m = {locale:'pl',field:'GATE',before:'A08',after:'A24',expires:'500',token:'SYNTH'};
  assert.equal(payload(m, 1).body, 'Bramka · A08 → A24');
  assert.equal(payload(m, 500), null);
  for (const locale of ['en','pl','de','fr','it','pt','es']) {
    const redacted = payload({...m,locale,field:'UPDATE'}, 1);
    assert.ok(redacted.body);
    assert.doesNotMatch(JSON.stringify(redacted),/A08|A24|SYNTH/);
  }
});
test('web subscriptions can never select an arbitrary host', () => {
  for (const endpoint of ['http://fcm.googleapis.com','https://fcm.googleapis.com.example.invalid','https://127.0.0.1']) {
    assert.throws(() => webSubscription(JSON.stringify({endpoint,keys:{}})));
  }
});
