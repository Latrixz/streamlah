#!/usr/bin/env node
// Fake friends for trying Friends online: profiles of their own (keys kept in ~/.streamlah/fake-friends.json), each
// wearing a frame, that ask the given handles to be friends and then say they are here every few minutes, as an app does.
//
//   node tools/fake-friends.mjs request <handle> [<handle>…]   friend requests (accept them in the app)
//   node tools/fake-friends.mjs run <handle> [<handle>…]       here now, every 9 minutes until stopped (Ctrl-C says away)
//   node tools/fake-friends.mjs away <handle> [<handle>…]      gone
//   node tools/fake-friends.mjs remove <handle> [<handle>…]    no longer friends
// Only for testing: never in the app.

import crypto from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';

const SERVER = process.env.SYNC_SERVER || 'https://streamlah-sync.airroom.workers.dev';
const FILE = path.join(os.homedir(), '.streamlah', 'fake-friends.json');

// Big and small frames, and one without: [name, frame, avatar, watching].
const FAKES = [
  ['Test Phoenix', 'phoenix', 3, 'Solo Leveling · S2 E5'],
  ['Test Mythic', 'mythic', 9, null],
  ['Test Abyss', 'abyss', 14, 'Queen of Tears · E12'],
  ['Test Sakura', 'sakura', 21, null],
  ['Test Gold', 'gold', 27, 'Dune: Part Two'],
  ['Test Bronze', 'bronze', 33, null],
  ['Test Binger', 'binger', 40, null],
  ['Test NoFrame', '', 46, 'One Piece · E1120'],
  // Team frames show only for keys in the sync server's staff table (D1 skystream-sync): these two are put there by hand.
  ['Test Founder', 'founder', 52, 'Frieren · E28'],
  ['Test Moderator', 'moderator', 58, null],
];

const b64u = (b) => Buffer.from(b).toString('base64url');
const unb64u = (s) => Buffer.from(s, 'base64url');

function keys() {
  const kept = fs.existsSync(FILE) ? JSON.parse(fs.readFileSync(FILE, 'utf8')) : {};
  let changed = false;
  for (const [name] of FAKES) if (!kept[name]) {
    const jwk = crypto.generateKeyPairSync('ed25519').privateKey.export({ format: 'jwk' });
    kept[name] = { d: jwk.d, x: jwk.x }; changed = true;
  }
  if (changed) { fs.mkdirSync(path.dirname(FILE), { recursive: true }); fs.writeFileSync(FILE, JSON.stringify(kept, null, 1), { mode: 0o600 }); }
  return kept;
}
const priv = (k) => crypto.createPrivateKey({ key: { kty: 'OKP', crv: 'Ed25519', d: k.d, x: k.x }, format: 'jwk' });
const sign = (k, text) => b64u(crypto.sign(null, Buffer.from(text), priv(k)));

// An Ed25519 public key's X25519 half: u = (1 + y) / (1 - y) (Curve.agreeKey).
const P = (1n << 255n) - 19n;
const mod = (a) => ((a % P) + P) % P;
function pow(b, e) { let r = 1n; b = mod(b); while (e > 0n) { if (e & 1n) r = mod(r * b); b = mod(b * b); e >>= 1n; } return r; }
function agreeKey(pub) {
  const b = Buffer.from(pub); b[31] &= 0x7f;
  let y = 0n; for (let i = 31; i >= 0; i--) y = (y << 8n) | BigInt(b[i]);
  let u = mod((1n + y) * pow(mod(1n - y), P - 2n));
  const out = Buffer.alloc(32); for (let i = 0; i < 32; i++) { out[i] = Number(u & 0xffn); u >>= 8n; }
  return out;
}

// Friends.kt's sealFor and letter.
function sealFor(to, plain) {
  const theirs = agreeKey(unb64u(to));
  const e = crypto.generateKeyPairSync('x25519');
  const ephemeral = unb64u(e.publicKey.export({ format: 'jwk' }).x);
  const shared = crypto.diffieHellman({ privateKey: e.privateKey, publicKey: crypto.createPublicKey({ key: { kty: 'OKP', crv: 'X25519', x: b64u(theirs) }, format: 'jwk' }) });
  const key = crypto.createHash('sha512').update(Buffer.concat([Buffer.from('streamlah-friends-seal'), shared, ephemeral, theirs])).digest().subarray(0, 32);
  const nonce = crypto.randomBytes(12);
  const c = crypto.createCipheriv('aes-256-gcm', key, nonce);
  const sealed = Buffer.concat([nonce, c.update(plain, 'utf8'), c.final(), c.getAuthTag()]);
  return b64u(ephemeral) + '.' + sealed.toString('base64');
}
function letter(k, to, kind, id, says) {
  const inner = JSON.stringify({ ...says, from: k.x, to, kind, id, at: Date.now() });
  return sealFor(to, JSON.stringify({ m: inner, s: sign(k, 'streamlah-letter|' + inner) }));
}

async function post(k, p, fields = {}) {
  const body = JSON.stringify({ key: k.x, at: Date.now(), ...fields });
  const r = await fetch(SERVER + p, { method: 'POST', body, headers: { 'content-type': 'application/json', 'x-sig': sign(k, `streamlah-friends|${p}|${body}`), 'x-app': 'streamlah', 'user-agent': 'StreamLah-test' } });
  return { status: r.status, json: await r.json().catch(() => null) };
}
async function tell(k, to, kind, card, more = {}) {
  const id = b64u(crypto.randomBytes(12));
  return post(k, '/v1/friends/send', { to, id, kind, body: letter(k, to, kind, id, { ...card, ...more }) });
}
async function keyOf(handle) {
  const r = await fetch(`${SERVER}/v1/friends/handle/${encodeURIComponent(handle)}`, { headers: { 'x-app': 'streamlah', 'user-agent': 'StreamLah-test' } });
  const x = await r.json();
  if (x.state !== 'found') throw new Error(`@${handle}: ${x.state}`);
  return x.key;
}
// What waits for a fake (the friend's own presence, accepts) is read and let go, so it doesn't pile up; the presence of
// those it is for (an app that opened asks who is here) is what it answers, as an app does.
async function drain(k) {
  const r = await post(k, '/v1/friends/inbox');
  const got = r.json?.messages || [];
  if (got.length) await post(k, '/v1/friends/read', { ids: got.map((m) => m.id) });
  return got;
}

const [what, ...handles] = process.argv.slice(2);
if (!['request', 'run', 'away', 'remove'].includes(what) || !handles.length) { console.log('node tools/fake-friends.mjs request|run|away|remove <handle>…'); process.exit(1); }
const kept = keys();
const to = await Promise.all(handles.map(keyOf));
const card = (name, frame, avatar) => ({ handle: null, name, avatar, about: 'A test friend', frame, pic: '', sv: '' });

async function each(f) {
  for (const [name, frame, avatar, watching] of FAKES) for (let i = 0; i < to.length; i++) {
    const r = await f(kept[name], to[i], card(name, frame, avatar), watching);
    if (r && r.status !== 200) console.log(`${name} → @${handles[i]}: ${r.status} ${JSON.stringify(r.json)}`);
  }
}
const here = () => each((k, t, c, watching) => tell(k, t, 'presence', c, watching ? { on: true, watching } : { on: true }));

if (what === 'request') { await each((k, t, c) => tell(k, t, 'request', c)); console.log(`Asked ${handles.map((h) => '@' + h).join(', ')}: accept the ${FAKES.length} in Friends.`); }
if (what === 'remove') { await each((k, t, c) => tell(k, t, 'remove', c)); for (const [n] of FAKES) await drain(kept[n]); console.log('Removed.'); }
if (what === 'away') { await each((k, t, c) => tell(k, t, 'presence', c, { on: false })); for (const [n] of FAKES) await drain(kept[n]); console.log('Away.'); }
if (what === 'run') {
  let stopping = false;
  process.on('SIGINT', async () => { if (stopping) process.exit(0); stopping = true; await each((k, t, c) => tell(k, t, 'presence', c, { on: false })); console.log('\nAway.'); process.exit(0); });
  // Here every 9 minutes; and each 10 seconds, an app of theirs that said it is here is answered at once (one that opens
  // knows nothing of who is here until its friends answer).
  let beat = 0;
  while (true) {
    if (Date.now() - beat > 9 * 60_000) {
      beat = Date.now(); await here();
      console.log(new Date().toLocaleTimeString(), `${FAKES.length} here for ${handles.map((h) => '@' + h).join(', ')}`);
    }
    for (const [name, frame, avatar, watching] of FAKES) {
      const k = kept[name];
      const asking = new Set((await drain(k).catch(() => [])).filter((m) => m.kind === 'presence' && to.includes(m.from)).map((m) => m.from));
      for (const t of asking) await tell(k, t, 'presence', card(name, frame, avatar), watching ? { on: true, watching } : { on: true });
      if (asking.size) console.log(new Date().toLocaleTimeString(), `${name} answered ${[...asking].map((t) => '@' + handles[to.indexOf(t)]).join(', ')}`);
    }
    await new Promise((r) => setTimeout(r, 10_000));
  }
}
