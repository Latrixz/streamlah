// StreamLah's sync: what a person watches, keeps and chooses, across their devices.
// Deployed as streamlah-sync (wrangler.toml) and, while apps with the old address are about, as skystream-sync
// (wrangler.old.toml): the same code and the same database. SkyStream Dev's apps are turned away (notApp).
//
// Friends (friends.js): each profile's own key, its handle, and an inbox of messages sealed for it.
// Shared playlists (lists.js): songs friends put in one list, sealed on their devices.
// Tips (support.js): Buy Me a Coffee's webhook, and how many tips each profile's key has, for its frames.
//
// A person's devices share a random sync code. The code is never stored: its
// SHA-256 names their space. Entries are last-writer-wins by the device's
// updatedAt; every accepted write gets the space's next sequence number, and a
// device asks for everything after the last number it saw.
//
// Pairing a TV without typing the code: the TV asks for a 6-digit PIN
// (POST /v1/pair), shows it, and polls GET /v1/pair/<pin>; a device that is
// already syncing sends its code for that PIN (POST /v1/pair/<pin>).

import { introDb, forgetSends } from './skips.js';
import { wrong, forgetWrong } from './wrong.js';
import { friends, forgetFriends } from './friends.js';
import { lists, forgetLists } from './lists.js';
import { support } from './support.js';
// The wires friends.js opens (Durable Objects, bound as WIRE in wrangler.toml).
export { FriendWire } from './wire.js';

const KINDS = new Set(['h', 'b', 'p', 'k']); // history, bookmarks, profiles, API keys (encrypted on the device)
const MAX_ENTRIES = 500;
// An entry's data at most: a planner's order of a few thousand titles (an md5 each) fits. It was 16 KB, and the order of a
// 672-title folder (the owner's sister's) was passed over without a word, so her other devices never had it.
export const MAX_DATA = 256 * 1024;
/** Entries a pull gives at most; a full page says where the next begins ([pageSeq]). */
export const PAGE = 5000;
const PIN_TTL = 10 * 60 * 1000;
const CODE_RE = /^[A-Z2-9]{20}$/;

const json = (body, status = 200) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { 'content-type': 'application/json', 'access-control-allow-origin': '*' },
  });

async function spaceOf(code) {
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(code));
  return [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, '0')).join('');
}

function codeFrom(request) {
  const auth = request.headers.get('authorization') || '';
  const code = auth.replace(/^Bearer\s+/i, '').replace(/[\s-]/g, '').toUpperCase();
  return CODE_RE.test(code) ? code : null;
}

/** Which address a device came by: "new" (streamlah-sync) or "old" (skystream-sync), so the old one can go once nobody uses it. */
export const via = (request) => (new URL(request.url).hostname.startsWith('streamlah-sync') ? 'new' : 'old');

/** How stale a device's last_seen may be before it is written again: every pull and push wrote it, a third of the database's writes. */
export const SEEN_EVERY = 15 * 60 * 1000;

// The device asking, recorded so every device can list the others, and by which address it came:
// written again only when its name or address changed, or its last_seen is older than SEEN_EVERY.
function seen(env, space, request) {
  const id = (request.headers.get('x-device-id') || '').slice(0, 40);
  if (!/^[A-Za-z0-9_-]{8,40}$/.test(id)) return null;
  const name = (request.headers.get('x-device-name') || 'Device').slice(0, 60);
  return env.DB.prepare(
    `INSERT INTO devices (space, id, name, last_seen, via) VALUES (?, ?, ?, ?, ?)
     ON CONFLICT (space, id) DO UPDATE SET name = excluded.name, last_seen = excluded.last_seen, via = excluded.via
     WHERE devices.last_seen < excluded.last_seen - ? OR devices.name IS NOT excluded.name OR devices.via IS NOT excluded.via`,
  ).bind(space, id, name, Date.now(), via(request), SEEN_EVERY);
}

/**
 * Where the next pull begins after [results]: the space's sequence when they are all there is, else just before the last
 * one's (a push's entries share one), so the rest are asked for and none skipped. It gave the space's sequence for a full
 * page too, and a device with more than 5,000 entries to take (one joining a big library) never got those after.
 */
export const pageSeq = (results, spaceSeq) => (results.length >= PAGE ? Math.max(0, results[results.length - 1].seq - 1) : spaceSeq);

/** One line for each call to sync, in the worker's logs (wrangler tail, or the dashboard's): what and how much, never what is in it. */
function log(what, request, space, more = {}) {
  console.log(JSON.stringify({ sync: what, space: space.slice(0, 8), device: (request.headers.get('x-device-name') || '').slice(0, 60), via: via(request), ...more }));
}

/** The space, and whether the device asking was removed from it (devices.removed_at, set by DELETE /v1/devices/<id> on another). */
async function asking(env, space, request) {
  const row = await env.DB.prepare('SELECT s.seq, (SELECT d.removed_at FROM devices d WHERE d.space = s.space AND d.id = ?) AS removed FROM spaces s WHERE s.space = ?')
    .bind((request.headers.get('x-device-id') || '').slice(0, 40), space).first();
  return row ? { seq: row.seq, removed: row.removed != null } : null;
}
/**
 * What a removed device is told: 404, on which every version of the app stops syncing by itself and keeps what it has;
 * "removed" tells the newer ones why.
 */
const gone = () => json({ error: 'removed' }, 404);

async function handle(request, env) {
  const url = new URL(request.url);
  const path = url.pathname.replace(/\/+$/, '');
  if (request.method === 'OPTIONS') {
    return new Response(null, {
      headers: {
        'access-control-allow-origin': '*',
        'access-control-allow-headers': 'authorization, content-type, x-device-id, x-device-name, x-sig, x-app',
        'access-control-allow-methods': 'GET, POST, DELETE, OPTIONS',
      },
    });
  }

  if (path === '/join' || path === '') return joinPage();
  if (path === '/friend') return friendPage();

  // Skip times marked in the player, sent on to IntroDB with StreamLah's key (skips.js).
  if (path === '/v1/introdb' && request.method === 'POST') return introDb(request, env);

  // Sources told of as having another film under a title's name (wrong.js).
  if (path === '/v1/wrong' || path === '/v1/wrong/back') return wrong(request, env);

  // Friends: handles, codes and an inbox of sealed messages for each profile's key (friends.js).
  if (path.startsWith('/v1/friends/')) return friends(request, env, path);

  // Shared playlists: songs friends put in one list together, sealed on their devices (lists.js).
  if (path.startsWith('/v1/lists/')) return lists(request, env, path);

  // Tips to the owner: Buy Me a Coffee's webhook, and each profile's tips, claimed by a code or an email (support.js).
  if (path.startsWith('/v1/support/')) return support(request, env, path);

  // Create a space for a new code (the device made the code).
  if (path === '/v1/spaces' && request.method === 'POST') {
    const code = codeFrom(request);
    if (!code) return json({ error: 'bad code' }, 400);
    const space = await spaceOf(code);
    await env.DB.prepare('INSERT OR IGNORE INTO spaces (space, seq, created_at) VALUES (?, 0, ?)')
      .bind(space, Date.now())
      .run();
    return json({ ok: true });
  }

  // Everything after a sequence number.
  if (path === '/v1/changes' && request.method === 'GET') {
    const code = codeFrom(request);
    if (!code) return json({ error: 'bad code' }, 400);
    const space = await spaceOf(code);
    const row = await asking(env, space, request);
    if (!row) return json({ error: 'unknown code' }, 404);
    const since = Number(url.searchParams.get('since') || 0) || 0;
    if (row.removed) {
      // Everything from the start is asked for by a device joining: a removed one let in again, by its code typed there.
      if (since > 0) return gone();
      await env.DB.prepare('UPDATE devices SET removed_at = NULL WHERE space = ? AND id = ?').bind(space, request.headers.get('x-device-id')).run();
    }
    const mark = seen(env, space, request);
    if (mark) await mark.run();
    const { results } = await env.DB.prepare(
      `SELECT kind, k, updated_at, deleted, data, seq FROM entries WHERE space = ? AND seq > ? ORDER BY seq LIMIT ${PAGE}`,
    )
      .bind(space, since)
      .all();
    log('pull', request, space, { since, got: results.length, bytes: results.reduce((n, r) => n + (r.data ? r.data.length : 0), 0) });
    return json({
      seq: pageSeq(results, row.seq),
      entries: results.map((r) => ({
        kind: r.kind,
        key: r.k,
        updatedAt: r.updated_at,
        deleted: !!r.deleted,
        data: r.data ? JSON.parse(r.data) : null,
      })),
    });
  }

  // Changes from a device; older than what the space holds are ignored.
  if (path === '/v1/push' && request.method === 'POST') {
    const code = codeFrom(request);
    if (!code) return json({ error: 'bad code' }, 400);
    const space = await spaceOf(code);
    const from = await asking(env, space, request);
    if (!from) return json({ error: 'unknown code' }, 404);
    if (from.removed) return gone();
    let body;
    try {
      body = await request.json();
    } catch {
      return json({ error: 'bad json' }, 400);
    }
    const entries = Array.isArray(body?.entries) ? body.entries : [];
    if (entries.length > MAX_ENTRIES) return json({ error: 'too many' }, 413);
    const stmts = [env.DB.prepare('UPDATE spaces SET seq = seq + 1 WHERE space = ?').bind(space)];
    const mark = seen(env, space, request);
    if (mark) stmts.push(mark);
    // Those not taken are said ("skipped", by kind|key): the device had no way to know.
    const skipped = []; let bytes = 0;
    for (const e of entries) {
      if (!KINDS.has(e?.kind) || typeof e.key !== 'string' || e.key.length > 600) continue;
      const updatedAt = Number(e.updatedAt) || 0;
      const data = e.deleted ? null : JSON.stringify(e.data ?? null);
      if (data && data.length > MAX_DATA) { skipped.push(`${e.kind}|${e.key}`); continue; }
      bytes += data ? data.length : 0;
      stmts.push(
        env.DB.prepare(
          `INSERT INTO entries (space, kind, k, updated_at, deleted, data, seq)
           VALUES (?1, ?2, ?3, ?4, ?5, ?6, (SELECT seq FROM spaces WHERE space = ?1))
           ON CONFLICT (space, kind, k) DO UPDATE SET
             updated_at = excluded.updated_at, deleted = excluded.deleted,
             data = excluded.data, seq = excluded.seq
           WHERE excluded.updated_at > entries.updated_at`,
        ).bind(space, e.kind, e.key, updatedAt, e.deleted ? 1 : 0, data),
      );
    }
    await env.DB.batch(stmts);
    log('push', request, space, { sent: entries.length, bytes, skipped: skipped.length, kinds: [...new Set(entries.map((e) => `${e?.kind}|${String(e?.key).split('|')[0]}`))].slice(0, 12) });
    return json(skipped.length ? { ok: true, skipped } : { ok: true });
  }

  // The devices in a space, most recent first; DELETE /v1/devices/<id> removes one: it is told so and stops syncing
  // when it next asks ([gone]). It was only taken off the list, and came back with its next pull.
  if (path === '/v1/devices' && request.method === 'GET') {
    const code = codeFrom(request);
    if (!code) return json({ error: 'bad code' }, 400);
    const space = await spaceOf(code);
    const from = await asking(env, space, request);
    if (!from) return json({ error: 'unknown code' }, 404);
    if (from.removed) return gone();
    const { results } = await env.DB.prepare(
      'SELECT id, name, last_seen FROM devices WHERE space = ? AND removed_at IS NULL ORDER BY last_seen DESC LIMIT 50',
    )
      .bind(space)
      .all();
    return json({ devices: results.map((r) => ({ id: r.id, name: r.name, lastSeen: r.last_seen })) });
  }
  const dev = path.match(/^\/v1\/devices\/([A-Za-z0-9_-]{8,40})$/);
  if (dev && request.method === 'DELETE') {
    const code = codeFrom(request);
    if (!code) return json({ error: 'bad code' }, 400);
    const space = await spaceOf(code);
    if ((await asking(env, space, request))?.removed) return gone();
    await env.DB.prepare('UPDATE devices SET removed_at = ? WHERE space = ? AND id = ?').bind(Date.now(), space, dev[1]).run();
    return json({ ok: true });
  }

  // Pairing by PIN.
  if (path === '/v1/pair' && request.method === 'POST') {
    await env.DB.prepare('DELETE FROM pairings WHERE expires_at < ?').bind(Date.now()).run();
    for (let i = 0; i < 5; i++) {
      const pin = String(100000 + (crypto.getRandomValues(new Uint32Array(1))[0] % 900000));
      const res = await env.DB.prepare('INSERT OR IGNORE INTO pairings (pin, code, expires_at) VALUES (?, NULL, ?)')
        .bind(pin, Date.now() + PIN_TTL)
        .run();
      if (res.meta.changes) return json({ pin, expiresIn: PIN_TTL / 1000 });
    }
    return json({ error: 'busy' }, 503);
  }
  const pair = path.match(/^\/v1\/pair\/(\d{6})$/);
  if (pair && request.method === 'GET') {
    const row = await env.DB.prepare('SELECT code, expires_at FROM pairings WHERE pin = ?').bind(pair[1]).first();
    if (!row || row.expires_at < Date.now()) return json({ error: 'expired' }, 404);
    if (!row.code) return json({ waiting: true });
    await env.DB.prepare('DELETE FROM pairings WHERE pin = ?').bind(pair[1]).run();
    return json({ code: row.code });
  }
  if (pair && request.method === 'POST') {
    const code = codeFrom(request);
    if (!code) return json({ error: 'bad code' }, 400);
    const from = await asking(env, await spaceOf(code), request);
    if (!from) return json({ error: 'unknown code' }, 404);
    if (from.removed) return gone();
    const res = await env.DB.prepare(
      'UPDATE pairings SET code = ? WHERE pin = ? AND code IS NULL AND expires_at >= ?',
    )
      .bind(code, pair[1], Date.now())
      .run();
    return res.meta.changes ? json({ ok: true }) : json({ error: 'expired' }, 404);
  }

  return json({ error: 'not found' }, 404);
}

// The page a QR code opens on a phone: shows the code (kept in the #fragment,
// which never reaches this server) with a copy button.
function joinPage() {
  const html = `<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">
<title>SkyStream sync code</title>
<style>body{font-family:system-ui;background:#0b0b0f;color:#eee;display:flex;min-height:90vh;align-items:center;justify-content:center;text-align:center}
code{display:block;font-size:26px;letter-spacing:2px;margin:18px 0;color:#fff}button{font-size:18px;padding:12px 22px;border-radius:12px;border:0;background:#6d8cff;color:#fff}</style>
<div><h2>SkyStream sync code</h2><p>In SkyStream: Settings &rsaquo; Sync &rsaquo; Join with a code</p>
<code id="c">-</code><button onclick="navigator.clipboard.writeText(c.textContent).then(()=>this.textContent='Copied')">Copy code</button></div>
<script>c.textContent=decodeURIComponent(location.hash.slice(1))||'-'</script>`;
  return new Response(html, { headers: { 'content-type': 'text/html; charset=utf-8' } });
}

// The page a friend's QR code or link opens: the code (in the #fragment, which never reaches this server) opens
// StreamLah to send them a request; where it isn't installed, the code shows, to type in Profile, Friends, Add a friend.
function friendPage() {
  const html = `<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Streamlah · Add a friend</title>
<style>body{font-family:system-ui;background:#0b0b0f;color:#eee;display:flex;min-height:90vh;align-items:center;justify-content:center;text-align:center}
code{display:block;font-size:34px;letter-spacing:4px;margin:18px 0;color:#fff}a{display:inline-block;font-size:18px;padding:12px 22px;border-radius:24px;background:#c8f24a;color:#111;text-decoration:none;font-weight:600}</style>
<div><h2>Add a friend on Streamlah</h2><code id="c">-</code><a id="o" href="#">Open Streamlah</a>
<p>Or in Streamlah: your profile › Friends › Add friend › Invite code. It works for ten minutes.</p></div>
<script>const d=(location.hash.slice(1).match(/\\d/g)||[]).join('').slice(0,6);c.textContent=d?d.slice(0,3)+' '+d.slice(3):'-';o.href='streamlah://friend?code='+d</script>`;
  return new Response(html, { headers: { 'content-type': 'text/html; charset=utf-8' } });
}

// Once a day: syncs no device has used for six months go, with everything in
// them (a sync's last use is its devices' newest sync, or when it was made if
// no device ever reported in). Expired PINs go too.
const IDLE = 182 * 24 * 60 * 60 * 1000;

async function cleanUp(env) {
  const cutoff = Date.now() - IDLE;
  const { results } = await env.DB.prepare(
    `SELECT s.space FROM spaces s
     WHERE COALESCE((SELECT MAX(d.last_seen) FROM devices d WHERE d.space = s.space), s.created_at) < ?`,
  )
    .bind(cutoff)
    .all();
  for (const { space } of results) {
    await env.DB.batch([
      env.DB.prepare('DELETE FROM entries WHERE space = ?').bind(space),
      env.DB.prepare('DELETE FROM devices WHERE space = ?').bind(space),
      env.DB.prepare('DELETE FROM spaces WHERE space = ?').bind(space),
    ]);
  }
  await env.DB.prepare('DELETE FROM pairings WHERE expires_at < ?').bind(Date.now()).run();
  await forgetSends(env);
  await forgetWrong(env);
  await forgetFriends(env);
  await forgetLists(env);
  return results.length;
}

/**
 * SkyStream Dev, which this served before: its apps are Flutter's, whose requests say "Dart/…" (dart:io) where
 * StreamLah's never do (OkHttp, Apple's). StreamLah sends x-app: streamlah too, from the version that moved here.
 */
export function notApp(request) {
  if (request.headers.get('x-app') === 'streamlah') return false;
  return /^Dart\//i.test(request.headers.get('user-agent') || '');
}

export default {
  async scheduled(event, env, ctx) {
    ctx.waitUntil(cleanUp(env));
  },

  async fetch(request, env) {
    if (notApp(request)) return json({ error: 'app', message: 'This sync is Streamlah\'s.' }, 403);
    try {
      return await handle(request, env);
    } catch (e) {
      return json({ error: 'server' }, 500);
    }
  },
};
