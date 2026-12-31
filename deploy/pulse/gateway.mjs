// Private service behind TLS and authenticated ingress. Never log the body or vendor errors.
import {createServer} from 'node:http';
import {connect} from 'node:http2';
import {readFileSync} from 'node:fs';
import {timingSafeEqual} from 'node:crypto';
import {initializeApp} from 'firebase-admin/app';
import {getMessaging} from 'firebase-admin/messaging';
import webpush from 'web-push';
import {payload,webSubscription} from './payload.mjs';
const env = process.env;
if (!(env.PULSE_KEY?.length >= 32)) throw Error('Missing service credential');
const secret = Buffer.from('Bearer ' + env.PULSE_KEY);
const firebase = initializeApp();
function apple(token, data) {
  if (!/^[a-f0-9]{64,256}$/.test(token) || !env.APNS_TOPIC) throw Error();
  const client = connect(env.APNS_SANDBOX === 'true' ? 'https://api.sandbox.push.apple.com' : 'https://api.push.apple.com',
    {cert:readFileSync(env.APNS_CERT),key:readFileSync(env.APNS_KEY)});
  return new Promise(resolve => {
    const done = status => { resolve(status); client.destroy(); };
    client.on('error', () => done(503));
    client.setTimeout(4000, () => done(503));
    const req = client.request({':method':'POST',':path':'/3/device/'+token,'apns-topic':env.APNS_TOPIC,
      'apns-push-type':'alert','apns-collapse-id':data.flight,'apns-expiration':String(Math.floor(data.expires/1000))});
    req.on('error', () => done(503));
    req.on('response', headers => done(headers[':status']));
    req.end(JSON.stringify({aps:{alert:{title:'Tripventory',body:data.body},'thread-id':data.flight},pulse:data}));
  });
}
async function deliver(m) {
  const data = payload(m);
  if (!data) return 204;
  const ttl = Number(m.expires) - Date.now();
  if (ttl <= 0) return 204;
  if (m.platform === 'IOS') return apple(m.token,data);
  if (m.platform === 'ANDROID') {
    await getMessaging(firebase).send({token:m.token,data,android:{ttl,collapseKey:data.flight,
      priority:data.urgent === 'true' ? 'high' : 'normal'}});
  } else if (m.platform === 'WEB') {
    await webpush.sendNotification(webSubscription(m.token),JSON.stringify(data),{TTL:Math.floor(ttl/1000),timeout:4000,
      vapidDetails:{subject:env.VAPID_SUBJECT,publicKey:env.VAPID_PUBLIC,privateKey:env.VAPID_PRIVATE}});
  } else return 400;
  return 202;
}
createServer(async (req,res) => {
  const auth = Buffer.from(req.headers.authorization || '');
  if (req.url !== '/v1/pulse' || req.method !== 'POST' || auth.length !== secret.length ||
      !timingSafeEqual(auth,secret)) return res.writeHead(403).end();
  try {
    let body = '';
    for await (const chunk of req.setEncoding('utf8')) {
      body += chunk;
      if (body.length > 12288) return res.writeHead(413).end();
    }
    res.writeHead(await deliver(JSON.parse(body))).end();
  } catch (e) {
    res.writeHead(e.statusCode === 410 || e.code === 'messaging/registration-token-not-registered' ? 410 : 503).end();
  }
}).listen(Number(env.PORT || 8080));
