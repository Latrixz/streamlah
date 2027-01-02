// The rules of a room that listens together, free of Cloudflare so they can be tested alone (room.js has the watch party's).
//
// The room holds one queue, which everyone adds to, what plays of it, and where it was at a moment of the server's clock. Nobody
// streams to anybody: each member plays the song from their own sources and follows this. Nobody is waited for, either: a song begins
// LEAD_MS after it is said, so that most have it by then, and one who is slower comes in where the others are.
//
// A song is over when everyone who plays it says so, or OVER_MS after one who may skip, or half of them, do (their versions differ by seconds).
// One that nobody can play is passed over.
// A member may be there only to add songs ("sounds" off: a phone beside a TV), and isn't asked about either.
//
// What a song is, the room doesn't read: it is what the apps told each other of it (title, artist, source), no longer than MAX_SONG.

import { cleanLook, heard as checkedIn } from './room.js';

export const MAX_MEMBERS = 10;
export const MAX_QUEUE = 200; // songs to come
export const KEEP_PLAYED = 20;
export const MAX_SONG = 3000;
export const AT_ONCE = 50;
export const LEAD_MS = 1500;
export const OVER_MS = 4000;
export const SILENT_MS = 45_000;
export const GONE_MS = 2 * 60_000;
export const HOST_AWAY_MS = 60_000;
export const EMPTY_MS = 10 * 60_000;
export const LIFE_MS = 24 * 60 * 60_000;
const REACTIONS = new Set(['❤️', '😂', '😮', '😢', '👏', '🔥', '👍', '👀']);

const finite = (n) => typeof n === 'number' && Number.isFinite(n);
const text = (s, max) => (typeof s === 'string' ? s.trim().slice(0, max) : '');

export function newMusicRoom(hostKey, now) {
  return {
    kind: 'music',
    hostKey,
    host: null,
    hostGoneAt: null,
    everyone: false, // whether guests skip, pause and arrange too; adding is always everyone's
    queue: [], // { id, by, name, song }: those played, the one that plays, those to come
    now: null, // the id of the one that plays
    n: 0, // counts songs, for their ids
    q: 0, // goes up with each change of the queue, which is sent only then
    playing: false,
    pos: 0, // seconds, at [at]
    at: now,
    ended: {}, // id of member -> true: said it is over, or can't play it
    endedAt: null,
    seq: 0,
    members: {},
    createdAt: now,
    emptyAt: now,
  };
}

const online = (room) => Object.entries(room.members).filter(([, p]) => p.online);
const place = (room, id = room.now) => room.queue.findIndex((s) => s.id === id);
const mayControl = (room, id) => room.host === id || room.everyone;

/** Before the song's beginning (it was only just said) it stands at 0. */
export const positionAt = (room, now) => (room.playing ? room.pos + Math.max(0, now - room.at) / 1000 : room.pos);
function settle(room, now) {
  room.pos = positionAt(room, now);
  // What is still to begin keeps its beginning.
  room.at = room.playing ? Math.max(room.at, now) : now;
}

/** On to the song [id]; null: the queue is at its end, and waits for more. */
function begin(room, id, now) {
  room.now = id;
  room.pos = 0;
  room.at = now + LEAD_MS;
  room.playing = id !== null;
  room.ended = {};
  room.endedAt = null;
  const i = place(room);
  if (i > KEEP_PLAYED) room.queue.splice(0, i - KEEP_PLAYED);
  room.q++;
}
const follow = (room, now) => begin(room, room.queue[place(room) + 1]?.id ?? null, now);

/** Everyone gets this; the queue with it where theirs is older ([withQueue]). */
export function view(room, now, withQueue = true) {
  const out = {
    t: 'room',
    kind: 'music',
    seq: room.seq,
    host: room.host,
    everyone: room.everyone,
    now: room.now,
    playing: room.playing,
    pos: room.pos,
    at: room.at,
    q: room.q,
    members: online(room).map(([id, p]) => ({ id, name: p.name, avatar: p.avatar, look: p.look ?? null, away: p.silent === true, sounds: p.sounds !== false, lacks: p.lacks === room.now && room.now !== null })),
  };
  if (withQueue) out.queue = room.queue;
  return out;
}

/** Returns an error code, or null once in. */
export function join(room, id, hello, now) {
  // An app from before there was music can't do anything here.
  if (hello.music !== true) return 'kind';
  if (room.removed?.[id]) return 'removed';
  const known = room.members[id];
  if (!known?.online && online(room).length >= MAX_MEMBERS) return 'full';
  const asHost = text(hello.hostKey, 64) !== '' && hello.hostKey === room.hostKey;
  room.members[id] = {
    name: text(hello.name, 30) || known?.name || `Guest ${Object.keys(room.members).length + 1}`,
    avatar: Number.isInteger(hello.avatar) ? hello.avatar : known?.avatar ?? 0,
    look: cleanLook(hello.look) ?? known?.look ?? null,
    sounds: hello.sounds !== false,
    online: true,
    joined: known?.joined ?? now,
    seen: now,
    silent: false,
    lacks: null,
  };
  if (room.host === id || (asHost && room.host === null)) {
    room.host = id;
    room.hostGoneAt = null;
  }
  room.emptyAt = null;
  room.seq++;
  return null;
}

export function leave(room, id, now, { gone = false } = {}) {
  const p = room.members[id];
  if (!p) return;
  if (gone) delete room.members[id];
  else p.online = false;
  delete room.ended[id];
  if (room.host === id) room.hostGoneAt = gone ? now - HOST_AWAY_MS : now;
  if (online(room).length === 0) room.emptyAt = now;
  room.seq++;
  due(room, now);
}

/** What was sent as songs, cleaned: each a { s, f } of the apps' own, not read here. */
function songsOf(list) {
  if (!Array.isArray(list)) return [];
  return list.slice(0, AT_ONCE).filter((s) => typeof s === 'object' && s !== null && !Array.isArray(s) && JSON.stringify(s).length <= MAX_SONG);
}

/** Takes one message. Returns what to do: { room: true } to send everyone the room, { back: true } to the sender alone, { react }, { kick }, { error }. */
export function take(room, id, msg, now) {
  const me = room.members[id];
  if (!me?.online || typeof msg !== 'object' || msg === null) return {};
  const told = () => {
    room.seq++;
    return { room: true };
  };
  switch (msg.t) {
    // Songs put in at the end, or to play next.
    case 'add': {
      const at = place(room);
      const left = MAX_QUEUE - (room.queue.length - (at + 1));
      const all = songsOf(msg.songs);
      if (all.length === 0) return {};
      if (left <= 0) return { error: 'long' };
      const some = all.slice(0, left).map((song) => ({ id: String(++room.n), by: id, name: me.name, song }));
      // To be heard now, by one who may say so, it comes next and is gone on to.
      const play = msg.play === true && mayControl(room, id);
      if ((play || (msg.next === true && mayControl(room, id))) && room.now !== null) room.queue.splice(at + 1, 0, ...some);
      else room.queue.push(...some);
      room.q++;
      // The first of all, or the queue had run out: it goes on by itself. [play]: chosen to be heard now.
      if (room.now === null || play) begin(room, some[0].id, now);
      const done = told();
      return some.length < all.length ? { ...done, error: 'long' } : done;
    }
    // Each takes out their own; the host any.
    case 'remove': {
      const i = place(room, msg.id);
      if (i < 0) return { back: true };
      if (room.queue[i].by !== id && room.host !== id) return { back: true };
      if (msg.id === room.now) {
        follow(room, now);
        room.queue.splice(place(room, msg.id), 1);
      } else room.queue.splice(i, 1);
      room.q++;
      return told();
    }
    // A song to come, put after another one ([after]), or after the one that plays.
    case 'move': {
      if (!mayControl(room, id)) return { back: true };
      const from = place(room, msg.id);
      const playing = place(room);
      if (from < 0 || from <= playing) return { back: true };
      const [s] = room.queue.splice(from, 1);
      const after = typeof msg.after === 'string' ? place(room, msg.after) : playing;
      room.queue.splice(Math.max(after, playing) + 1, 0, s);
      room.q++;
      return told();
    }
    // On to one of them. [from]: what played where it was pressed, so that two pressing Next at once skip one song.
    case 'go': {
      if (!mayControl(room, id) || msg.from !== room.now) return { back: true };
      if (msg.id === null) follow(room, now);
      else if (place(room, msg.id) >= 0) begin(room, msg.id, now);
      else return { back: true };
      return told();
    }
    case 'state': {
      if (!mayControl(room, id) || msg.id !== room.now || room.now === null) return { back: true };
      const was = room.playing;
      settle(room, now);
      if (finite(msg.pos) && msg.pos >= 0) { room.pos = msg.pos; room.at = now; }
      if (typeof msg.playing === 'boolean') room.playing = msg.playing;
      if (!was && room.playing) room.at = now;
      room.ended = {};
      room.endedAt = null;
      return told();
    }
    // It is over here, or ([lacks]) none of this one's sources has it.
    case 'ended':
    case 'lacks': {
      if (msg.id !== room.now || room.now === null || me.sounds === false) return {};
      if (msg.t === 'lacks') me.lacks = room.now;
      room.ended[id] = true;
      // One who hasn't it waits for the others to hear it out, and a guest alone doesn't end it for the rest.
      me.over = msg.t === 'ended' ? room.now : null;
      const all = hearing(room);
      if (msg.t === 'ended' && (mayControl(room, id) || all.filter(([, p]) => p.over === room.now).length * 2 >= all.length)) room.endedAt ??= now;
      due(room, now);
      return told();
    }
    // Found after all (its source was added).
    case 'plays': {
      if (msg.id !== room.now || me.lacks !== room.now) return {};
      me.lacks = null;
      delete room.ended[id];
      return told();
    }
    case 'sounds': {
      if (typeof msg.on !== 'boolean' || (me.sounds !== false) === msg.on) return {};
      me.sounds = msg.on;
      delete room.ended[id];
      due(room, now);
      return told();
    }
    case 'control': {
      if (room.host !== id || typeof msg.everyone !== 'boolean') return { back: true };
      room.everyone = msg.everyone;
      return told();
    }
    case 'look': {
      const look = msg.look === null ? { f: null, p: null } : cleanLook(msg.look);
      if (!look || (me.look?.f === look.f && me.look?.p === look.p)) return {};
      me.look = look;
      return told();
    }
    case 'react':
      return REACTIONS.has(msg.e) ? { react: { t: 'react', from: id, e: msg.e } } : {};
    case 'kick': {
      const who = typeof msg.id === 'string' ? msg.id : '';
      if (room.host !== id || who === id || !room.members[who]) return {};
      leave(room, who, now, { gone: true });
      room.removed = { ...(room.removed ?? {}), [who]: true };
      return { room: true, kick: who };
    }
    default:
      return {};
  }
}

export const heard = (room, id, at) => checkedIn(room, id, at);
export const lost = (room, now) => online(room).filter(([, p]) => now - p.seen >= GONE_MS).map(([id]) => id);

/** Those whose word is waited for at a song's end. */
const hearing = (room) => online(room).filter(([, p]) => p.sounds !== false && !p.silent);

/** Does what time alone brings. Returns whether anything changed. */
export function due(room, now) {
  let changed = false;
  for (const [, p] of online(room)) {
    if (p.silent || now - p.seen < SILENT_MS) continue;
    p.silent = true;
    changed = true;
  }
  if (room.now !== null && room.playing) {
    const all = hearing(room);
    if (all.length === 0) {
      // Nobody hears it: it stands still until somebody does.
      settle(room, now);
      room.playing = false;
      room.idle = true;
      changed = true;
    } else if (all.every(([id]) => room.ended[id]) || (room.endedAt !== null && now - room.endedAt >= OVER_MS)) {
      follow(room, now);
      changed = true;
    }
  } else if (room.idle && room.now !== null && hearing(room).length > 0) {
    room.playing = true;
    room.at = now;
    changed = true;
  }
  if (room.playing || room.now === null) room.idle = false;
  if (room.hostGoneAt !== null && now - room.hostGoneAt >= HOST_AWAY_MS) {
    const next = online(room).sort((a, b) => a[1].joined - b[1].joined)[0];
    if (next) {
      room.host = next[0];
      room.hostGoneAt = null;
      changed = true;
    }
  }
  if (changed) room.seq++;
  return changed;
}

export function over(room, now) {
  if (now - room.createdAt >= LIFE_MS) return true;
  return room.emptyAt !== null && now - room.emptyAt >= EMPTY_MS;
}

export function nextDue(room) {
  const times = [room.createdAt + LIFE_MS];
  if (room.endedAt !== null) times.push(room.endedAt + OVER_MS);
  if (room.hostGoneAt !== null && online(room).length > 0) times.push(room.hostGoneAt + HOST_AWAY_MS);
  for (const [, p] of online(room)) times.push(p.seen + (p.silent ? GONE_MS : SILENT_MS));
  if (room.emptyAt !== null) times.push(room.emptyAt + EMPTY_MS);
  return Math.min(...times);
}
