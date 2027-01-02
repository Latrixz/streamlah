// Against `wrangler dev`: node e2e-music.mjs http://127.0.0.1:8799
import assert from 'node:assert/strict';
const base = process.argv[2];
const until = async (what, f) => { const end = Date.now() + 5000; while (!f()) { if (Date.now() > end) throw new Error('not: ' + what); await new Promise((r) => setTimeout(r, 20)); } };
const { code, hostKey } = await (await fetch(base + '/v1/rooms', { method: 'POST', body: JSON.stringify({ kind: 'music' }) })).json();
assert.equal((await fetch(`${base}/v1/rooms/${code}`)).status, 404); // an app from before
assert.equal((await (await fetch(`${base}/v1/rooms/${code}?kinds=1`)).json()).kind, 'music');
function client(secret, hello = {}) {
  const ws = new WebSocket(base.replace('http', 'ws') + `/v1/rooms/${code}/ws`);
  const c = { ws, room: null, queue: null, whole: 0, errors: [], closed: null, send: (m) => ws.send(JSON.stringify(m)) };
  ws.onmessage = (e) => { const m = JSON.parse(e.data); if (m.t === 'room') { c.room = m; if (m.queue) { c.queue = m.queue; c.whole++; } } if (m.t === 'error') c.errors.push(m.code); };
  ws.onclose = (e) => (c.closed = e.code);
  return new Promise((ok, no) => { ws.onerror = no; ws.onopen = () => { c.send({ t: 'hello', secret, music: true, ...hello }); ok(c); }; });
}
const names = (c) => c.queue.map((s) => s.song.s.title).join('');
const ann = await client('ann-secret-1234567', { hostKey, name: 'Ann' });
const ben = await client('ben-secret-1234567', { name: 'Ben' });
await until('both in', () => ann.room?.members.length === 2 && ben.room?.host === ann.room.you);
ann.send({ t: 'add', songs: [{ s: { title: 'a' } }] });
ben.send({ t: 'add', songs: [{ s: { title: 'b' } }] });
await until('both have both', () => ann.queue?.length === 2 && ben.queue?.length === 2);
assert.equal(names(ann), names(ben));
const whole = ben.whole;
ann.send({ t: 'state', id: ann.room.now, playing: false });
await until('paused', () => ben.room.playing === false);
assert.equal(ben.whole, whole); // the queue isn't sent again for that
ben.send({ t: 'go', id: null, from: ben.room.now });
ann.send({ t: 'go', id: null, from: ann.room.now });
await until('skipped', () => ben.room.now === '2');
for (const c of [ann, ben]) c.send({ t: 'ended', id: '2' });
await until('at its end', () => ben.room.now === null);
const old = await client('old-secret-1234567', { music: undefined });
await until('turned away', () => old.closed !== null);
assert.deepEqual(old.errors, ['kind']);
ben.ws.close();
await until('gone', () => ann.room.members.length === 1);
const again = await client('ben-secret-1234567');
await until('back with the queue', () => again.queue?.length === 2);
for (const c of [ann, again]) c.send({ t: 'bye' });
console.log('music e2e ok', code);
process.exit(0);
