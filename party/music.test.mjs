import assert from 'node:assert/strict';
import test from 'node:test';
import { due, GONE_MS, HOST_AWAY_MS, join, KEEP_PLAYED, LEAD_MS, leave, lost, MAX_MEMBERS, MAX_QUEUE, newMusicRoom, nextDue, over, EMPTY_MS, OVER_MS, positionAt, SILENT_MS, take, view } from './music.js';

const song = (t) => ({ s: { title: t } });
const titles = (r) => r.queue.map((s) => s.song.s.title).join('');
const id = (r, t) => r.queue.find((s) => s.song.s.title === t).id;
const playing = (r) => r.queue.find((s) => s.id === r.now)?.song.s.title ?? null;
function room(...more) {
  const r = newMusicRoom('K', 0);
  join(r, 'host', { music: true, hostKey: 'K', name: 'Ann' }, 0);
  join(r, 'guest', { music: true, name: 'Ben' }, 0);
  if (more.length) take(r, 'host', { t: 'add', songs: more.map(song) }, 0);
  return r;
}

test('an app that knows no music is turned away', () => {
  const r = newMusicRoom('K', 0);
  assert.equal(join(r, 'old', { name: 'x' }, 0), 'kind');
  assert.deepEqual(r.members, {});
});

test('the first song begins by itself, a moment later, and everyone adds', () => {
  const r = room('a');
  assert.equal(playing(r), 'a');
  assert.equal(positionAt(r, LEAD_MS), 0);
  assert.equal(positionAt(r, LEAD_MS + 3000), 3);
  take(r, 'guest', { t: 'add', songs: [song('b')] }, 5000);
  assert.equal(titles(r), 'ab');
  assert.equal(r.queue[1].by, 'guest');
  assert.equal(r.queue[1].name, 'Ben');
});

test('a guest adds only at the end, one who may arranges', () => {
  const r = room('a', 'b', 'c');
  take(r, 'guest', { t: 'add', songs: [song('d')], next: true, play: true }, 0);
  assert.equal(titles(r), 'abcd');
  assert.equal(playing(r), 'a');
  take(r, 'host', { t: 'add', songs: [song('e')], next: true }, 0);
  assert.equal(titles(r), 'aebcd');
  assert.deepEqual(take(r, 'guest', { t: 'move', id: id(r, 'd'), after: null }, 0), { back: true });
  take(r, 'host', { t: 'control', everyone: true }, 0);
  take(r, 'guest', { t: 'move', id: id(r, 'd'), after: null }, 0);
  assert.equal(titles(r), 'adebc');
  take(r, 'guest', { t: 'move', id: id(r, 'd'), after: id(r, 'b') }, 0);
  assert.equal(titles(r), 'aebdc');
  take(r, 'guest', { t: 'add', songs: [song('f')], play: true }, 0);
  assert.equal(playing(r), 'f');
  assert.equal(titles(r), 'afebdc');
  take(r, 'guest', { t: 'control', everyone: false }, 0);
  assert.equal(r.everyone, true);
});

test('each takes out their own, the host any', () => {
  const r = room('a', 'b');
  take(r, 'guest', { t: 'add', songs: [song('c'), song('d')] }, 0);
  take(r, 'guest', { t: 'remove', id: id(r, 'b') }, 0);
  take(r, 'guest', { t: 'remove', id: id(r, 'c') }, 0);
  assert.equal(titles(r), 'abd');
  take(r, 'host', { t: 'remove', id: id(r, 'd') }, 0);
  assert.equal(titles(r), 'ab');
  take(r, 'host', { t: 'remove', id: id(r, 'a') }, 0);
  assert.equal(titles(r), 'b');
  assert.equal(playing(r), 'b');
});

test('two pressing Next at once skip one song', () => {
  const r = room('a', 'b', 'c');
  take(r, 'host', { t: 'control', everyone: true }, 0);
  const was = r.now;
  take(r, 'host', { t: 'go', id: null, from: was }, 9000);
  assert.deepEqual(take(r, 'guest', { t: 'go', id: null, from: was }, 9010), { back: true });
  assert.equal(playing(r), 'b');
  assert.equal(positionAt(r, 9000 + LEAD_MS + 1000), 1);
});

test('a song ends for all once all say so, or soon after the host does', () => {
  const r = room('a', 'b', 'c');
  take(r, 'host', { t: 'ended', id: r.now }, 30_000);
  assert.equal(playing(r), 'a');
  assert.equal(nextDue(r), Math.min(SILENT_MS, 30_000 + OVER_MS));
  take(r, 'guest', { t: 'ended', id: r.now }, 31_000);
  assert.equal(playing(r), 'b');
  r.members.host.seen = r.members.guest.seen = 200_000;
  take(r, 'host', { t: 'ended', id: r.now }, 200_000);
  due(r, 200_000 + OVER_MS);
  assert.equal(playing(r), 'c');
  // Said of the one before: nothing.
  take(r, 'host', { t: 'ended', id: '1' }, 205_000);
  assert.equal(r.endedAt, null);
});

test('one guest alone ends no song for the others', () => {
  const r = room('a', 'b');
  join(r, 'third', { music: true }, 0);
  take(r, 'guest', { t: 'ended', id: r.now }, 20_000);
  due(r, 20_000 + OVER_MS);
  assert.equal(playing(r), 'a');
  take(r, 'third', { t: 'ended', id: r.now }, 21_000);
  due(r, 21_000 + OVER_MS);
  assert.equal(playing(r), 'b');
});

test('a song one lacks plays for the others; one nobody has is passed over', () => {
  const r = room('a', 'b');
  take(r, 'guest', { t: 'lacks', id: r.now }, 1000);
  assert.equal(playing(r), 'a');
  assert.equal(view(r, 1000).members[1].lacks, true);
  take(r, 'guest', { t: 'plays', id: r.now }, 1500);
  assert.equal(view(r, 1500).members[1].lacks, false);
  take(r, 'guest', { t: 'lacks', id: r.now }, 2000);
  take(r, 'host', { t: 'lacks', id: r.now }, 2000);
  assert.equal(playing(r), 'b');
  assert.equal(view(r, 2000).members[1].lacks, false);
});

test('the queue runs out, and goes on with the next one added', () => {
  const r = room('a');
  for (const m of ['host', 'guest']) take(r, m, { t: 'ended', id: r.now }, 9000);
  assert.equal(r.now, null);
  assert.equal(r.playing, false);
  take(r, 'guest', { t: 'add', songs: [song('b')] }, 20_000);
  assert.equal(playing(r), 'b');
  assert.equal(r.playing, true);
});

test('paused and sought by those who may', () => {
  const r = room('a');
  take(r, 'guest', { t: 'state', id: r.now, playing: false }, 5000);
  assert.equal(r.playing, true);
  take(r, 'host', { t: 'state', id: r.now, playing: false }, LEAD_MS + 5000);
  assert.equal(positionAt(r, 60_000), 5);
  take(r, 'host', { t: 'state', id: r.now, playing: true, pos: 30 }, 20_000);
  assert.equal(positionAt(r, 21_000), 31);
  // Paused before it began, and on again: from its start.
  const s = room('a');
  take(s, 'host', { t: 'state', id: s.now, playing: false }, 100);
  take(s, 'host', { t: 'state', id: s.now, playing: true }, 10_000);
  assert.equal(positionAt(s, 11_000), 1);
});

test('one only adding is not waited for; with nobody hearing it stands still', () => {
  const r = room('a', 'b');
  take(r, 'guest', { t: 'sounds', on: false }, 0);
  take(r, 'host', { t: 'ended', id: r.now }, 9000);
  assert.equal(playing(r), 'b');
  const at = 9000 + LEAD_MS + 4000;
  take(r, 'host', { t: 'sounds', on: false }, at);
  assert.equal(r.playing, false);
  take(r, 'host', { t: 'sounds', on: true }, at + 20_000);
  assert.equal(r.playing, true);
  assert.equal(positionAt(r, at + 21_000), 5);
});

test('the queue has an end, and keeps few of those played', () => {
  const r = room('a');
  for (let i = 0; i < 4; i++) take(r, 'guest', { t: 'add', songs: Array.from({ length: 50 }, (_, k) => song(`${i}.${k} `)) }, 0);
  assert.equal(r.queue.length, MAX_QUEUE + 1);
  assert.deepEqual(take(r, 'guest', { t: 'add', songs: [song('z')] }, 0), { error: 'long' });
  for (let i = 0; i < KEEP_PLAYED + 10; i++) take(r, 'host', { t: 'go', id: null, from: r.now }, i);
  assert.equal(r.queue.findIndex((s) => s.id === r.now), KEEP_PLAYED);
  assert.deepEqual(take(r, 'guest', { t: 'add', songs: [song('x'.repeat(4000)), 5, null] }, 0), {});
});

test('the host gone, the one longest there is; put out, one stays out', () => {
  const r = room('a');
  leave(r, 'host', 1000);
  due(r, 1000 + HOST_AWAY_MS);
  assert.equal(r.host, 'guest');
  join(r, 'host', { music: true, hostKey: 'K' }, 70_000);
  assert.equal(r.host, 'guest');
  assert.equal(take(r, 'guest', { t: 'kick', id: 'host' }, 71_000).kick, 'host');
  assert.equal(join(r, 'host', { music: true }, 72_000), 'removed');
  for (let i = 1; i < MAX_MEMBERS; i++) join(r, 'm' + i, { music: true }, 72_000);
  assert.equal(join(r, 'late', { music: true }, 72_000), 'full');
  assert.deepEqual(lost(r, 72_000 + GONE_MS).length, MAX_MEMBERS);
});

test('over once empty for a while', () => {
  const r = room();
  leave(r, 'host', 0, { gone: true });
  leave(r, 'guest', 0, { gone: true });
  assert.equal(over(r, EMPTY_MS - 1), false);
  assert.equal(over(r, EMPTY_MS), true);
});

test('what is shown has no keys of anyone', () => {
  assert.ok(!JSON.stringify(view(room('a'), 0)).includes('"K"'));
  assert.equal('queue' in view(room('a'), 0, false), false);
});
