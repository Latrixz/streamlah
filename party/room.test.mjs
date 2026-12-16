import assert from 'node:assert/strict';
import test from 'node:test';
import { chatText, EARNED_IN, EARNED_WITHIN_MS, CHATS_IN, CHATS_WITHIN_MS, due, EMPTY_MS, hostIdle, GONE_MS, heard, HOLD_MS, KEEP_CHATS, MAX_CHAT, HOLDS_WITHIN_MS, HOST_AWAY_MS, join, leave, cleanLink, lost, MAX_MEMBERS, newRoom, nextDue, over, positionAt, SILENT_MS, take, view } from './room.js';

const media = (key) => ({ key, title: 'Show' });
function party() {
  const r = newRoom('K', 0);
  join(r, 'host', { hostKey: 'K', name: 'Ann' }, 0);
  join(r, 'guest', { name: '' }, 0);
  take(r, 'host', { t: 'media', media: media('a'), pos: 10, ready: true }, 0);
  return r;
}

test('a key makes the host, and nobody else', () => {
  const r = newRoom('K', 0);
  join(r, 'x', { hostKey: 'wrong' }, 0);
  join(r, 'y', { hostKey: '' }, 0);
  assert.equal(r.host, null);
  join(r, 'h', { hostKey: 'K' }, 0);
  assert.equal(r.host, 'h');
  assert.equal(r.members.x.name, 'Guest 1');
});

test('new media starts when everyone has it', () => {
  const r = party();
  assert.deepEqual(view(r, 5000).waiting, ['guest']);
  assert.equal(positionAt(r, 5000), 10);
  take(r, 'guest', { t: 'ready', m: 1 }, 5000);
  assert.equal(positionAt(r, 7000), 12);
});

test('a stall holds everyone, and only so long', () => {
  const r = party();
  take(r, 'guest', { t: 'ready', m: 1 }, 0);
  take(r, 'guest', { t: 'wait', m: 1 }, 4000);
  assert.equal(positionAt(r, 9000), 14);
  assert.equal(nextDue(r), 4000 + HOLD_MS);
  assert.equal(due(r, 4000 + HOLD_MS), true);
  assert.equal(positionAt(r, 4000 + HOLD_MS + 1000), 15);
  // Not again until it has caught up.
  take(r, 'guest', { t: 'wait', m: 1 }, 40_000);
  assert.deepEqual(view(r, 40_000).waiting, []);
  take(r, 'guest', { t: 'ready', m: 1 }, 41_000);
  take(r, 'guest', { t: 'wait', m: 1 }, 42_000);
  assert.deepEqual(view(r, 42_000).waiting, ['guest']);
});

test('a late joiner stops nobody', () => {
  const r = party();
  take(r, 'guest', { t: 'ready', m: 1 }, 0);
  join(r, 'late', {}, 5000);
  take(r, 'late', { t: 'wait', m: 1 }, 5000);
  assert.equal(positionAt(r, 6000), 16);
});

test('the host controls, until everyone may', () => {
  const r = party();
  take(r, 'guest', { t: 'ready', m: 1 }, 0);
  assert.deepEqual(take(r, 'guest', { t: 'state', m: 1, playing: false, pos: 3 }, 1000), { back: true });
  assert.equal(r.playing, true);
  assert.deepEqual(take(r, 'guest', { t: 'control', everyone: true }, 1000), { back: true });
  take(r, 'host', { t: 'control', everyone: true }, 1000);
  take(r, 'guest', { t: 'state', m: 1, playing: false, pos: 3 }, 2000);
  assert.equal(r.playing, false);
  assert.equal(positionAt(r, 9000), 3);
});

test('what was said about the last episode is not taken for this one', () => {
  const r = party();
  take(r, 'host', { t: 'media', media: media('b') }, 1000);
  take(r, 'guest', { t: 'ready', m: 1 }, 1000);
  assert.deepEqual(view(r, 1000).waiting.sort(), ['guest', 'host']);
  assert.deepEqual(take(r, 'host', { t: 'state', m: 1, playing: false }, 1000), { back: true });
});

test('several reaching the end change the episode once', () => {
  const r = party();
  take(r, 'host', { t: 'control', everyone: true }, 0);
  take(r, 'host', { t: 'media', media: media('b') }, 0);
  assert.deepEqual(take(r, 'guest', { t: 'media', media: media('b') }, 10), { back: true });
  assert.equal(r.m, 2);
});

test('a host who drops and comes back is still the host', () => {
  const r = party();
  take(r, 'guest', { t: 'ready', m: 1 }, 0);
  leave(r, 'host', 1000);
  heard(r, 'guest', 60_000);
  assert.equal(due(r, 1000 + HOST_AWAY_MS - 1), false);
  join(r, 'host', {}, 20_000);
  assert.equal(due(r, 1000 + HOST_AWAY_MS), false);
  assert.equal(r.host, 'host');
});

test('a host who leaves hands over', () => {
  const r = party();
  leave(r, 'host', 1000, { gone: true });
  assert.equal(r.host, 'guest');
  leave(r, 'guest', 2000, { gone: true });
  assert.equal(over(r, 2000 + EMPTY_MS - 1), false);
  assert.equal(over(r, 2000 + EMPTY_MS), true);
});

test('someone who leaves holds nobody', () => {
  const r = party();
  leave(r, 'guest', 2000);
  assert.equal(positionAt(r, 3000), 11);
});

test('a full room, and nonsense', () => {
  const r = newRoom('K', 0);
  for (let i = 0; i < MAX_MEMBERS; i++) assert.equal(join(r, `m${i}`, {}, 0), null);
  assert.equal(join(r, 'more', {}, 0), 'full');
  assert.equal(join(r, 'm0', {}, 0), null);
  for (const msg of [null, 1, [], {}, { t: 'state', m: 0, pos: 'x' }, { t: 'media' }, { t: 'react', e: '<b>' }]) {
    assert.doesNotThrow(() => take(r, 'm0', msg, 0));
  }
  assert.equal(take(r, 'stranger', { t: 'react', e: '🔥' }, 0).react, undefined);
  assert.equal(take(r, 'm0', { t: 'react', e: '🔥' }, 0).react.from, 'm0');
  assert.ok(!JSON.stringify(view(r, 0)).includes('"K"'));
});

const member = (r, id, now) => view(r, now).members.find((m) => m.id === id);
const alive = (r, now, ...ids) => ids.forEach((id) => heard(r, id, now));

test('silence is away, then out, and the host hands over', () => {
  const r = party();
  take(r, 'guest', { t: 'ready', m: 1 }, 0);
  take(r, 'host', { t: 'wait', m: 1 }, 1000);
  alive(r, 40_000, 'guest');
  assert.ok(nextDue(r) <= 46_000);
  due(r, 31_000);
  assert.equal(due(r, SILENT_MS + 1000), true);
  assert.equal(member(r, 'host', 46_000).away, true);
  assert.deepEqual(view(r, 46_000).waiting, []);
  assert.equal(r.host, 'host');
  alive(r, 100_000, 'guest');
  assert.deepEqual(lost(r, 100_000), []);
  assert.deepEqual(lost(r, GONE_MS + 1000), ['host']);
  leave(r, 'host', GONE_MS + 1000, { gone: true });
  assert.equal(r.host, 'guest');
  // Back later, with the key: a guest now.
  join(r, 'host', { hostKey: 'K' }, 200_000);
  assert.equal(r.host, 'guest');
});

test('heard again is back', () => {
  const r = party();
  due(r, SILENT_MS);
  assert.equal(member(r, 'guest', SILENT_MS).away, true);
  assert.equal(heard(r, 'guest', SILENT_MS + 1), true);
  assert.equal(member(r, 'guest', SILENT_MS + 1).away, false);
  assert.equal(heard(r, 'guest', 5), false);
});

test('a host back after a restart is the host, if nobody took over', () => {
  const r = party();
  leave(r, 'host', 1000);
  join(r, 'host', { hostKey: 'K' }, 30_000);
  assert.equal(r.host, 'host');
});

test('from the background nobody is held', () => {
  const r = party();
  take(r, 'guest', { t: 'ready', m: 1 }, 0);
  take(r, 'guest', { t: 'wait', m: 1 }, 1000);
  take(r, 'guest', { t: 'away', on: true }, 2000);
  assert.equal(positionAt(r, 4000), 13);
  take(r, 'guest', { t: 'wait', m: 1 }, 4000);
  assert.deepEqual(view(r, 4000).waiting, []);
  // Nor is the next episode.
  take(r, 'host', { t: 'media', media: media('b'), ready: true }, 5000);
  assert.deepEqual(view(r, 5000).waiting, []);
  take(r, 'guest', { t: 'away', on: false }, 6000);
  take(r, 'guest', { t: 'ready', m: 2 }, 7000);
  take(r, 'guest', { t: 'wait', m: 2 }, 8000);
  assert.deepEqual(view(r, 8000).waiting, ['guest']);
});

test('stalling again and again holds the rest only so often', () => {
  const r = party();
  take(r, 'guest', { t: 'ready', m: 1 }, 0);
  let now = 0;
  const stall = () => {
    now += 10_000;
    take(r, 'guest', { t: 'wait', m: 1 }, now);
    const held = view(r, now).waiting.includes('guest');
    take(r, 'guest', { t: 'ready', m: 1 }, now + 1000);
    return held;
  };
  assert.deepEqual([stall(), stall(), stall(), stall()], [true, true, true, false]);
  assert.equal(member(r, 'guest', now).slow, true);
  assert.equal(stall(), false);
  // Leaving and coming back doesn't start the count again.
  leave(r, 'guest', now);
  join(r, 'guest', {}, now);
  take(r, 'guest', { t: 'ready', m: 1 }, now);
  assert.equal(stall(), false);
  now += HOLDS_WITHIN_MS;
  assert.equal(stall(), true);
  assert.equal(member(r, 'guest', now).slow, false);
});

test('chat is one clean line', () => {
  assert.equal(chatText('  hi\n\n there\u202e!  '), 'hi there !');
  assert.equal(chatText('é中文😀'), 'é中文😀');
  assert.equal([...chatText('😀'.repeat(500))].length, MAX_CHAT);
  assert.ok(chatText('a' + '\u0301'.repeat(50)).length < 4);
  for (const bad of [null, 5, {}, '', ' \n ', '\u200e']) assert.equal(chatText(bad), '');
  // A family emoji keeps its joiners.
  assert.equal(chatText('👨‍👩‍👧'), '👨‍👩‍👧');
});

test('chat reaches everyone, keeps the last, and has a pace', () => {
  const r = party();
  const said = take(r, 'guest', { t: 'chat', x: 'hello' }, 0).chat;
  assert.deepEqual([said.t, said.n, said.from, said.name, said.x], ['chat', 1, 'guest', 'Guest 2', 'hello']);
  for (let i = 1; i < CHATS_IN; i++) assert.ok(take(r, 'guest', { t: 'chat', x: 'x' }, 10).chat);
  assert.deepEqual(take(r, 'guest', { t: 'chat', x: 'x' }, 10), { error: 'fast' });
  // Not for the other, and not for ever; and not got round by rejoining.
  assert.ok(take(r, 'host', { t: 'chat', x: 'x' }, 10).chat);
  leave(r, 'guest', 20);
  join(r, 'guest', {}, 20);
  assert.deepEqual(take(r, 'guest', { t: 'chat', x: 'x' }, 30), { error: 'fast' });
  for (let i = 0; i < 80; i++) take(r, 'guest', { t: 'chat', x: `m${i}` }, (i + 1) * CHATS_WITHIN_MS);
  assert.equal(r.chats.length, KEEP_CHATS);
  assert.equal(r.chats.at(-1).x, 'm79');
  assert.ok(!('chats' in view(r, 0)));
  assert.equal(take(r, 'nobody', { t: 'chat', x: 'x' }, 0).chat, undefined);
});

test('the host says which video it has, until the media changes', () => {
  const r = party();
  assert.equal(view(r, 0).cut, null);
  assert.deepEqual(take(r, 'guest', { t: 'cut', m: 1, stream: 'B', length: 10 }, 0), {});
  for (const length of [0, -1, NaN, Infinity, 1e9, '5']) assert.deepEqual(take(r, 'host', { t: 'cut', m: 1, stream: 'A', length }, 0), {});
  assert.deepEqual(take(r, 'host', { t: 'cut', m: 0, stream: 'A', length: 10 }, 0), {});
  assert.deepEqual(take(r, 'host', { t: 'cut', m: 1, stream: 'A'.repeat(200), length: 2680.6 }, 0), { room: true });
  assert.deepEqual(view(r, 0).cut, { stream: 'A'.repeat(80), length: 2680.6 });
  take(r, 'host', { t: 'media', media: media('b') }, 0);
  assert.equal(view(r, 0).cut, null);
});

test('someone who left the player and came back holds no one', () => {
  const r = party();
  take(r, 'guest', { t: 'ready', m: 1 }, 0);
  take(r, 'guest', { t: 'away', on: true }, 1000);
  take(r, 'guest', { t: 'away', on: false }, 1000);
  assert.equal(r.members.guest.ready, false);
  assert.deepEqual(take(r, 'guest', { t: 'wait', m: 1 }, 2000), {});
  assert.deepEqual(view(r, 2000).waiting, []);
  assert.deepEqual(view(r, 2000).members.map((m) => m.away), [false, false]);
});

test('when the host leaves the video it goes on, and anyone may control it', () => {
  const r = party();
  take(r, 'guest', { t: 'ready', m: 1 }, 0);
  assert.deepEqual(take(r, 'guest', { t: 'state', m: 1, playing: false, pos: 5 }, 1000), { back: true });
  take(r, 'host', { t: 'watching', on: false }, 2000);
  assert.equal(hostIdle(r), true);
  assert.equal(r.playing, true);
  assert.equal(positionAt(r, 4000), 14);
  assert.equal(view(r, 4000).hostIdle, true);
  assert.deepEqual(view(r, 4000).members.map((m) => m.watching), [false, true]);
  assert.deepEqual(take(r, 'guest', { t: 'state', m: 1, playing: false, pos: 14 }, 4000), { room: true });
  take(r, 'host', { t: 'watching', on: true }, 5000);
  assert.equal(hostIdle(r), false);
  assert.deepEqual(take(r, 'guest', { t: 'state', m: 1, playing: true, pos: 14 }, 6000), { back: true });
  // Nor when its connection is gone, until someone else is the host.
  leave(r, 'host', 7000);
  assert.equal(hostIdle(r), true);
  heard(r, 'guest', 60_000);
  due(r, 7000 + HOST_AWAY_MS);
  assert.equal(r.host, 'guest');
  assert.equal(hostIdle(r), false);
});

test('before anything plays a host elsewhere is no reason to take over', () => {
  const r = newRoom('K', 0);
  join(r, 'host', { hostKey: 'K' }, 0);
  join(r, 'guest', {}, 0);
  take(r, 'host', { t: 'watching', on: false }, 0);
  assert.equal(hostIdle(r), false);
  assert.deepEqual(take(r, 'guest', { t: 'media', media: media('a') }, 0), { back: true });
});

test('new media does not wait for someone who is not at the video', () => {
  const r = party();
  take(r, 'guest', { t: 'watching', on: false }, 0);
  take(r, 'host', { t: 'media', media: media('b'), ready: true }, 1000);
  assert.deepEqual(view(r, 1000).waiting, []);
  assert.equal(positionAt(r, 3000), 2);
});

test('the host puts someone out, and they cannot come back', () => {
  const r = party();
  assert.deepEqual(take(r, 'guest', { t: 'kick', id: 'host' }, 1), {});
  assert.deepEqual(take(r, 'host', { t: 'kick', id: 'host' }, 1), {});
  assert.deepEqual(take(r, 'host', { t: 'kick', id: 'nobody' }, 1), {});
  assert.deepEqual(take(r, 'host', { t: 'kick', id: 'guest' }, 1), { room: true, kick: 'guest' });
  assert.equal(r.members.guest, undefined);
  assert.equal(join(r, 'guest', { name: 'Again' }, 2), 'removed');
  assert.equal(join(r, 'other', { name: 'Ben' }, 2), null);
  assert.deepEqual(view(r, 3).members.map((m) => m.id), ['host', 'other']);
});

test('a look comes with hello, is kept for one who returns, and reaches everyone', () => {
  const r = newRoom('K', 0);
  join(r, 'host', { hostKey: 'K', name: 'Ann', avatar: 3, look: { f: 'seraph', p: 'cat', x: 'more' } }, 0);
  join(r, 'guest', { name: 'Bo' }, 0);
  const [ann, bo] = view(r, 0).members;
  assert.deepEqual(ann.look, { f: 'seraph', p: 'cat' });
  assert.equal(bo.look, null);
  // Anything but a short word of small letters is dropped.
  join(r, 'odd', { look: { f: 'Seraph', p: 'a'.repeat(17) } }, 0);
  assert.deepEqual(r.members.odd.look, { f: null, p: null });
  join(r, 'odder', { look: 'seraph' }, 0);
  assert.equal(r.members.odder.look, null);
  join(r, 'oddest', { look: { f: 5, p: ['cat'] } }, 0);
  assert.deepEqual(r.members.oddest.look, { f: null, p: null });
  // Back without saying: as before.
  leave(r, 'host', 1000);
  join(r, 'host', { hostKey: 'K', name: 'Ann' }, 2000);
  assert.deepEqual(r.members.host.look, { f: 'seraph', p: 'cat' });
  // On each chat, next to the picture.
  const said = take(r, 'host', { t: 'chat', x: 'hi' }, 3000).chat;
  assert.deepEqual([said.avatar, said.look], [3, { f: 'seraph', p: 'cat' }]);
  assert.equal(take(r, 'guest', { t: 'chat', x: 'yo' }, 3000).chat.look, null);
});

test('a new look is told to everyone', () => {
  const r = party();
  const seq = r.seq;
  assert.deepEqual(take(r, 'guest', { t: 'look', look: { f: 'supporter' } }, 0), { room: true });
  assert.equal(r.seq, seq + 1);
  assert.deepEqual(view(r, 0).members.find((m) => m.id === 'guest').look, { f: 'supporter', p: null });
  assert.deepEqual(take(r, 'guest', { t: 'look', look: { f: 'supporter', p: null } }, 0), {}, 'the same again');
  assert.deepEqual(take(r, 'guest', { t: 'look', look: 'x' }, 0), {});
  assert.deepEqual(take(r, 'guest', { t: 'look' }, 0), {});
  assert.deepEqual(take(r, 'guest', { t: 'look', look: null }, 0), { room: true }, 'none');
  assert.deepEqual(r.members.guest.look, { f: null, p: null });
  assert.deepEqual(take(r, 'nobody', { t: 'look', look: { f: 'a' } }, 0), {});
});

test('a frame earned is a line in the chat of its own kind, a few an hour', () => {
  const r = party();
  take(r, 'host', { t: 'look', look: { f: 'seraph' } }, 0);
  take(r, 'guest', { t: 'chat', x: 'hello' }, 0);
  const said = take(r, 'host', { t: 'earned', f: 'seraph' }, 10).chat;
  assert.deepEqual(said, { t: 'chat', n: 2, from: 'host', name: 'Ann', avatar: 0, look: { f: 'seraph', p: null }, k: 'frame', x: 'seraph', at: 10 });
  assert.deepEqual(r.chats.at(-1), { n: 2, from: 'host', name: 'Ann', avatar: 0, look: { f: 'seraph', p: null }, k: 'frame', x: 'seraph', at: 10 });
  assert.deepEqual(take(r, 'host', { t: 'earned', f: 'Seraph!' }, 10), {});
  assert.deepEqual(take(r, 'host', { t: 'earned' }, 10), {});
  for (let i = 1; i < EARNED_IN; i++) assert.ok(take(r, 'host', { t: 'earned', f: 'supporter' }, 20).chat);
  assert.deepEqual(take(r, 'host', { t: 'earned', f: 'supporter' }, 30), {});
  assert.equal(r.chatN, 1 + EARNED_IN);
  assert.ok(take(r, 'guest', { t: 'earned', f: 'supporter' }, 30).chat, 'each their own');
  assert.ok(take(r, 'host', { t: 'earned', f: 'supporter' }, 10 + EARNED_WITHIN_MS).chat, 'an hour on');
  // Chat's own pace is apart from it.
  assert.ok(take(r, 'host', { t: 'chat', x: 'x' }, 10 + EARNED_WITHIN_MS).chat);
});

test('the host lends a link for what plays now, and only the host', () => {
  const r = party();
  const link = { name: 'Server 1', url: 'https://cdn.example/v.m3u8', type: 'hls', quality: 1080, headers: { Referer: 'https://site/' }, subs: [{ lang: 'English', url: 'https://subs/en.vtt' }, { lang: 'x', url: 'file:///etc/passwd' }] };
  assert.deepEqual(take(r, 'guest', { t: 'link', m: 1, link }, 1), {});
  assert.deepEqual(take(r, 'host', { t: 'link', m: 0, link }, 1), {});
  assert.deepEqual(take(r, 'host', { t: 'link', m: 1, link }, 1), { room: true });
  const v = view(r, 2).link;
  assert.equal(v.url, link.url); assert.equal(v.m, 1); assert.equal(v.subs.length, 1); assert.equal(v.headers.Referer, 'https://site/');
  // The same again changes nothing; null takes it back.
  assert.deepEqual(take(r, 'host', { t: 'link', m: 1, link }, 3), {});
  assert.deepEqual(take(r, 'host', { t: 'link', m: 1, link: null }, 4), { room: true });
  assert.equal(view(r, 5).link, null);
  // Lent for one title: the next has none until lent again.
  take(r, 'host', { t: 'link', m: 1, link }, 6);
  take(r, 'host', { t: 'media', media: media('b') }, 7);
  assert.equal(view(r, 8).link, null);
  // Only addresses of the web.
  assert.equal(cleanLink({ url: 'magnet:?xt=1' }), null);
  assert.equal(cleanLink({ url: 'https://' + 'a'.repeat(5000) }), null);
  assert.deepEqual(take(r, 'host', { t: 'link', m: 2, link: { url: 'file:///x' } }, 9), {});
});

test('a new host does not lend the last one\'s link', () => {
  const r = party();
  take(r, 'host', { t: 'link', m: 1, link: { url: 'https://cdn/v.mp4' } }, 0);
  leave(r, 'host', 1000);
  due(r, 1000 + HOST_AWAY_MS);
  assert.equal(r.host, 'guest');
  assert.equal(view(r, 1000 + HOST_AWAY_MS).link, null);
});
