// Friends, without accounts (worker.js routes /v1/friends/… here). Each StreamLah profile has a key of its own, made on
// the device: an Ed25519 key, whose public half is its friend id. Everything that changes something here is signed with
// it, so nobody but the key's owner can claim a handle for it, read its inbox or send in its name. No password, no email.
//
// What is kept: handles (a name to find a key by, claimed first come), codes of six digits for ten minutes (to add
// someone in the same room or by a link), an inbox per key of small messages sealed on the device for the friend alone
// (X25519 and AES-GCM: this server sees who sends what kind to whom and when, never what it says), blocks, and counts for
// the limits. A message goes once it is read, or after 30 days. The kinds now: request, accept, cancel, remove; later
// ones (invite, presence) fit the same inbox.
//
// A signed request: POST, a JSON body with `key` (the public key, base64url) and `at` (ms, within 10 minutes of now), and
// the header x-sig: base64url of the Ed25519 signature of "streamlah-friends|<path>|<body>".
//
// The wire (wire.js): GET /v1/friends/wire?b=<body>&s=<sig>, a WebSocket (which can't carry the header), signed the same
// way with the body and signature in the address. It hears "m" whenever a message comes for the key.

import { ring } from './wire.js';
import { leaveLists, listsOf } from './lists.js';

const HANDLE_RE = /^[a-z0-9_.]{3,20}$/;
/** Handles nobody may take: StreamLah's own names, and those that would look like them. Kept the same in the app (Friends.kt). */
export const RESERVED = new Set(['streamlah', 'admin', 'administrator', 'support', 'help', 'mod', 'mods', 'moderator', 'staff', 'team', 'official',
  'system', 'root', 'owner', 'security', 'skystream', 'api', 'www', 'app', 'null', 'undefined', 'me', 'you', 'everyone', 'friends', 'party', 'bot']);
const KEY_RE = /^[A-Za-z0-9_-]{43}$/;
const ID_RE = /^[A-Za-z0-9_-]{8,40}$/;
export const KINDS = new Set(['request', 'accept', 'cancel', 'remove', 'invite', 'presence', 'profile', 'say']);
const MINUTE = 60 * 1000, HOUR = 60 * MINUTE, DAY = 24 * HOUR;
export const CODE_TTL = 10 * MINUTE;
export const KEEP = 30 * DAY; // an unread message
export const HOLD = 14 * DAY; // a handle given up stays its owner's to take back
const SKEW = 10 * MINUTE;
const MAX_BODY = 6 * 1024; // a message, sealed
const MAX_INBOX = 200; // waiting for one key
/** [what]: how many in how long, for one key or one address. */
export const LIMITS = {
  handle: [3, 30 * DAY], // changes of a handle, after the first
  claim: [10, DAY], // handles claimed from one address
  look: [120, HOUR], // handles looked up from one address (and checked as one is typed)
  code: [20, HOUR], // codes tried from one address
  mkcode: [20, HOUR], // codes made by one key
  send: [400, HOUR], // messages sent by one key (a chat, as well as who is here)
  request: [30, DAY], // friend requests sent by one key
  wire: [120, HOUR], // wires opened by one key (an app comes back to the front, a network changes)
  // Tips to the owner (support.js): claimed by an email, so tried only so often, by one key and from one address.
  tipclaim: [10, DAY],
  tipclaimip: [30, DAY],
  tipcode: [20, HOUR], // claim codes made from one address
  // Shared playlists (lists.js), by one key: made, asked into, and changed.
  listnew: [20, DAY],
  listask: [60, DAY],
  listjoin: [60, DAY], // looked at, or gone into, by an invite link
  listput: [1500, HOUR],
};

export const answer = (body, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { 'content-type': 'application/json', 'access-control-allow-origin': '*' } });

/** What is wrong with a handle (already lower-cased), or null. */
export function handleProblem(h) {
  if (typeof h !== 'string' || h.length < 3) return 'short';
  if (h.length > 20) return 'long';
  if (!HANDLE_RE.test(h)) return 'letters';
  if (h.startsWith('.') || h.endsWith('.') || h.includes('..')) return 'dots';
  if (RESERVED.has(h) || RESERVED.has(h.replace(/[._]/g, '')) || h.replace(/[._]/g, '').includes('streamlah')) return 'reserved';
  return null;
}
export const cleanHandle = (h) => String(h ?? '').trim().replace(/^@/, '').toLowerCase();

const unb64 = (s) => Uint8Array.from(atob(s.replace(/-/g, '+').replace(/_/g, '/') + '='.repeat((4 - (s.length % 4)) % 4)), (c) => c.charCodeAt(0));

/** The body of a signed request, or the answer that turns it away. */
export async function signed(request, path, now = Date.now(), most = 16 * 1024) {
  return checked(await request.text(), request.headers.get('x-sig') || '', path, now, most);
}
/** [text] as a signed body for [path], with its signature [sig]. */
async function checked(text, sig, path, now, most = 16 * 1024) {
  if (text.length > most) return { error: answer({ error: 'too big' }, 413) };
  let body;
  try { body = JSON.parse(text); } catch { return { error: answer({ error: 'bad json' }, 400) }; }
  if (!body || typeof body.key !== 'string' || !KEY_RE.test(body.key)) return { error: answer({ error: 'bad key' }, 400) };
  if (!(Math.abs(Number(body.at) - now) <= SKEW)) return { error: answer({ error: 'clock' }, 401) };
  if (!/^[A-Za-z0-9_-]{86}$/.test(sig)) return { error: answer({ error: 'unsigned' }, 401) };
  let ok = false;
  try {
    const key = await crypto.subtle.importKey('raw', unb64(body.key), { name: 'Ed25519' }, false, ['verify']);
    ok = await crypto.subtle.verify({ name: 'Ed25519' }, key, unb64(sig), new TextEncoder().encode(`streamlah-friends|${path}|${text}`));
  } catch { ok = false; }
  if (!ok) return { error: answer({ error: 'unsigned' }, 401) };
  return { body };
}

/** One address, as no more than a hash of it and the day. */
export async function address(request, now) {
  const ip = request.headers.get('cf-connecting-ip') || 'unknown';
  const d = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(`friends|${Math.floor(now / DAY)}|${ip}`));
  return 'ip:' + [...new Uint8Array(d)].slice(0, 12).map((b) => b.toString(16).padStart(2, '0')).join('');
}
/** A limit's window is counted in [SLICES] slices: one row a slice, its count going up, where a row each time was two rows written (with its index) and up to 400 read. */
export const SLICES = 12;
/** Whether [who] may do [what] once more; counted when it may. The window is its slices since the one it began in: up to a slice longer, never shorter. */
export async function allowed(env, who, what, now) {
  const [most, window] = LIMITS[what];
  const slice = window / SLICES;
  const row = await env.DB.prepare('SELECT SUM(n) AS n FROM friend_counts WHERE who = ? AND what = ? AND b >= ?')
    .bind(who, what, Math.floor((now - window) / slice) * slice).first();
  if ((row?.n || 0) >= most) return false;
  await env.DB.prepare('INSERT INTO friend_counts (who, what, b, n) VALUES (?, ?, ?, 1) ON CONFLICT (who, what, b) DO UPDATE SET n = n + 1')
    .bind(who, what, Math.floor(now / slice) * slice).run();
  return true;
}
const tooMany = (what) => answer({ error: 'too many', what }, 429);

const active = (env, key) => env.DB.prepare('SELECT handle, claimed_at, findable FROM friend_handles WHERE key = ? AND released_at IS NULL').bind(key).first();

export async function friends(request, env, path, now = Date.now()) {
  const m = request.method;

  // Looking a handle up: whether it is free (as one is typed), or whose it is (to add them). One that can't be found by
  // its handle says only that it is taken.
  const look = path.match(/^\/v1\/friends\/handle\/([^/]+)$/);
  if (look && m === 'GET') {
    const h = cleanHandle(decodeURIComponent(look[1]));
    const problem = handleProblem(h);
    if (problem) return answer({ state: 'bad', problem });
    if (!(await allowed(env, await address(request, now), 'look', now))) return tooMany('look');
    const row = await env.DB.prepare('SELECT key, claimed_at, findable, released_at FROM friend_handles WHERE handle = ?').bind(h).first();
    if (!row || (row.released_at && row.released_at < now - HOLD)) return answer({ state: 'free', handle: h });
    if (row.released_at || !row.findable) return answer({ state: 'taken', handle: h });
    return answer({ state: 'found', handle: h, key: row.key, since: row.claimed_at });
  }

  // Claiming a handle, changing it, giving it up (null), and whether it can be found.
  if (path === '/v1/friends/handle' && m === 'POST') {
    const { body, error } = await signed(request, path, now);
    if (error) return error;
    const mine = await active(env, body.key);
    const findable = body.findable === false ? 0 : 1;
    if (body.handle === null) {
      if (mine) await env.DB.prepare('UPDATE friend_handles SET released_at = ?, changed_at = ? WHERE handle = ?').bind(now, now, mine.handle).run();
      return answer({ ok: true, handle: null });
    }
    const h = cleanHandle(body.handle);
    const problem = handleProblem(h);
    if (problem) return answer({ error: 'bad', problem }, 400);
    if (mine && mine.handle === h) {
      await env.DB.prepare('UPDATE friend_handles SET findable = ? WHERE handle = ?').bind(findable, h).run();
      return answer({ ok: true, handle: h, since: mine.claimed_at });
    }
    const row = await env.DB.prepare('SELECT key, released_at FROM friend_handles WHERE handle = ?').bind(h).first();
    if (row && row.key !== body.key && (!row.released_at || row.released_at >= now - HOLD)) return answer({ error: 'taken' }, 409);
    if (mine ? !(await allowed(env, body.key, 'handle', now)) : !(await allowed(env, await address(request, now), 'claim', now))) return tooMany(mine ? 'handle' : 'claim');
    const first = (await env.DB.prepare('SELECT MIN(claimed_at) AS since FROM friend_handles WHERE key = ?').bind(body.key).first())?.since || now;
    await env.DB.batch([
      ...(mine ? [env.DB.prepare('UPDATE friend_handles SET released_at = ?, changed_at = ? WHERE handle = ?').bind(now, now, mine.handle)] : []),
      env.DB.prepare(
        `INSERT INTO friend_handles (handle, key, claimed_at, changed_at, findable, released_at) VALUES (?, ?, ?, ?, ?, NULL)
         ON CONFLICT (handle) DO UPDATE SET key = excluded.key, claimed_at = excluded.claimed_at, changed_at = excluded.changed_at, findable = excluded.findable, released_at = NULL`,
      ).bind(h, body.key, first, now, findable),
    ]);
    return answer({ ok: true, handle: h, since: first });
  }

  // A code of six digits for ten minutes, to be added without a handle (by QR or a link). One a key at a time.
  if (path === '/v1/friends/code' && m === 'POST') {
    const { body, error } = await signed(request, path, now);
    if (error) return error;
    if (!(await allowed(env, body.key, 'mkcode', now))) return tooMany('mkcode');
    await env.DB.batch([
      env.DB.prepare('DELETE FROM friend_codes WHERE expires_at < ? OR key = ?').bind(now, body.key),
    ]);
    for (let i = 0; i < 5; i++) {
      const code = String(100000 + (crypto.getRandomValues(new Uint32Array(1))[0] % 900000));
      const res = await env.DB.prepare('INSERT OR IGNORE INTO friend_codes (code, key, expires_at) VALUES (?, ?, ?)').bind(code, body.key, now + CODE_TTL).run();
      if (res.meta.changes) return answer({ code, expiresIn: CODE_TTL / 1000 });
    }
    return answer({ error: 'busy' }, 503);
  }
  const code = path.match(/^\/v1\/friends\/code\/(\d{6})$/);
  if (code && m === 'GET') {
    if (!(await allowed(env, await address(request, now), 'code', now))) return tooMany('code');
    const row = await env.DB.prepare('SELECT key, expires_at FROM friend_codes WHERE code = ?').bind(code[1]).first();
    if (!row || row.expires_at < now) return answer({ error: 'expired' }, 404);
    const h = await active(env, row.key);
    return answer({ key: row.key, handle: h?.handle ?? null, since: h?.claimed_at ?? null });
  }

  // A message for another key, sealed for it on the device. One from a key it blocked is let go without a word.
  if (path === '/v1/friends/send' && m === 'POST') {
    const { body, error } = await signed(request, path, now);
    if (error) return error;
    const { to, id, kind } = body;
    if (typeof to !== 'string' || !KEY_RE.test(to) || to === body.key) return answer({ error: 'bad to' }, 400);
    if (typeof id !== 'string' || !ID_RE.test(id)) return answer({ error: 'bad id' }, 400);
    if (!KINDS.has(kind)) return answer({ error: 'bad kind' }, 400);
    if (typeof body.body !== 'string' || body.body.length > MAX_BODY) return answer({ error: 'too big' }, 413);
    if (!(await allowed(env, body.key, 'send', now))) return tooMany('send');
    if (kind === 'request' && !(await allowed(env, body.key, 'request', now))) return tooMany('request');
    const blocked = await env.DB.prepare('SELECT 1 AS b FROM friend_blocks WHERE key = ? AND blocked = ?').bind(to, body.key).first();
    if (blocked) return answer({ ok: true });
    const waiting = await env.DB.prepare('SELECT COUNT(*) AS n FROM friend_inbox WHERE to_key = ?').bind(to).first();
    if ((waiting?.n || 0) >= MAX_INBOX) return answer({ error: 'full' }, 507);
    await env.DB.prepare('INSERT OR IGNORE INTO friend_inbox (to_key, id, from_key, kind, body, at) VALUES (?, ?, ?, ?, ?, ?)')
      .bind(to, id, body.key, kind, body.body, now).run();
    await ring(env, to);
    return answer({ ok: true });
  }

  // A key's wire: its open apps hear at once that something came (wire.js).
  if (path === '/v1/friends/wire' && m === 'GET') {
    if (request.headers.get('upgrade') !== 'websocket') return answer({ error: 'websocket' }, 426);
    if (!env.WIRE) return answer({ error: 'not found' }, 404);
    const u = new URL(request.url);
    const { body, error } = await checked(u.searchParams.get('b') || '', u.searchParams.get('s') || '', path, now);
    if (error) return error;
    if (!(await allowed(env, body.key, 'wire', now))) return tooMany('wire');
    return env.WIRE.get(env.WIRE.idFromName(body.key)).fetch(new Request('https://wire/open', request));
  }

  // What waits for a key, oldest first; and taking what was read away.
  if (path === '/v1/friends/inbox' && m === 'POST') {
    const { body, error } = await signed(request, path, now);
    if (error) return error;
    const { results } = await env.DB.prepare('SELECT id, from_key, kind, body, at FROM friend_inbox WHERE to_key = ? ORDER BY at LIMIT 100').bind(body.key).all();
    const mine = await active(env, body.key);
    return answer({ messages: results.map((r) => ({ id: r.id, from: r.from_key, kind: r.kind, body: r.body, at: r.at })), handle: mine?.handle ?? null, lists: await listsOf(env, body.key) });
  }
  if (path === '/v1/friends/read' && m === 'POST') {
    const { body, error } = await signed(request, path, now);
    if (error) return error;
    const ids = Array.isArray(body.ids) ? body.ids.filter((x) => typeof x === 'string' && ID_RE.test(x)).slice(0, 100) : [];
    if (ids.length) await env.DB.batch(ids.map((id) => env.DB.prepare('DELETE FROM friend_inbox WHERE to_key = ? AND id = ?').bind(body.key, id)));
    return answer({ ok: true });
  }

  // Blocking a key (what it sent goes, and what it sends goes nowhere), and letting it be again.
  if (path === '/v1/friends/block' && m === 'POST') {
    const { body, error } = await signed(request, path, now);
    if (error) return error;
    if (typeof body.them !== 'string' || !KEY_RE.test(body.them)) return answer({ error: 'bad key' }, 400);
    await env.DB.batch(body.blocked === false
      ? [env.DB.prepare('DELETE FROM friend_blocks WHERE key = ? AND blocked = ?').bind(body.key, body.them)]
      : [env.DB.prepare('INSERT OR IGNORE INTO friend_blocks (key, blocked) VALUES (?, ?)').bind(body.key, body.them),
        env.DB.prepare('DELETE FROM friend_inbox WHERE to_key = ? AND from_key = ?').bind(body.key, body.them)]);
    return answer({ ok: true });
  }

  // A profile taken away: its handle, code, inbox and blocks go at once.
  if (path === '/v1/friends/forget' && m === 'POST') {
    const { body, error } = await signed(request, path, now);
    if (error) return error;
    await leaveLists(env, body.key);
    await env.DB.batch([
      env.DB.prepare('DELETE FROM friend_handles WHERE key = ?').bind(body.key),
      env.DB.prepare('DELETE FROM friend_codes WHERE key = ?').bind(body.key),
      env.DB.prepare('DELETE FROM friend_inbox WHERE to_key = ?').bind(body.key),
      env.DB.prepare('DELETE FROM friend_blocks WHERE key = ?').bind(body.key),
    ]);
    return answer({ ok: true });
  }

  return answer({ error: 'not found' }, 404);
}

/** Once a day: codes that are over, messages nobody read in 30 days, handles given up long enough ago, old counts. */
export async function forgetFriends(env, now = Date.now()) {
  await env.DB.batch([
    env.DB.prepare('DELETE FROM friend_codes WHERE expires_at < ?').bind(now),
    env.DB.prepare('DELETE FROM friend_inbox WHERE at < ?').bind(now - KEEP),
    env.DB.prepare('DELETE FROM friend_handles WHERE released_at IS NOT NULL AND released_at < ?').bind(now - HOLD),
    env.DB.prepare('DELETE FROM friend_counts WHERE b < ?').bind(now - 31 * DAY),
  ]);
}
