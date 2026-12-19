// Tips to StreamLah's owner through Buy Me a Coffee, counted for a profile's key (worker.js routes /v1/support/… here),
// so the app can give its frames for them ("Supporter" for one tip, "Seraph" for three).
//
// Buy Me a Coffee tells this server of each tip (its webhook, POST /v1/support/bmc, signed with the secret BMC_SECRET:
// x-signature-sha256 is the hex HMAC-SHA256 of the body). What is kept of a tip: its id, when, a hash of the supporter's
// email (never the email), and the key it is credited to. A tip finds its key by a claim code in its message
// ("SL-7K3Q9", which the app shows), or later by the email, claimed from the app; a tip by an email already claimed goes
// to the same key by itself.
//
// The app's requests are signed with the profile's key as friends.js's are: POST, a JSON body with `key` and `at`, and
// x-sig, the Ed25519 signature of "streamlah-friends|<path>|<body>".

import { signed, allowed, address } from './friends.js';

/** What counts as one tip. Others (refunds, memberships ending, shop orders…) are answered and let be. */
export const COUNTED = new Set(['donation.created', 'membership.started', 'recurring_donation.started']);
/** The team's frames, by the role that wears them. */
export const TEAM_ROLES = new Set(['founder', 'moderator']);
export const PEPPER = 'streamlah-support-v1';
/** Letters nobody takes for another: no 0, O, 1, I or L. */
export const CODE_ALPHABET = '23456789ABCDEFGHJKMNPQRSTUVWXYZ';
const CODE_IN_NOTE = new RegExp(`(?:^|[^A-Z0-9])SL[\\s-]?([${CODE_ALPHABET}]{5})(?![A-Z0-9])`, 'i');

const answer = (body, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { 'content-type': 'application/json', 'access-control-allow-origin': '*' } });
const tooMany = (what) => answer({ error: 'too many', what }, 429);

const hex = (buf) => [...new Uint8Array(buf)].map((b) => b.toString(16).padStart(2, '0')).join('');
export const cleanEmail = (e) => (typeof e === 'string' ? e.trim().toLowerCase() : '');
/** An email as kept: a hash of it, peppered. */
export async function emailHash(email) {
  return hex(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(`${PEPPER}|${cleanEmail(email)}`)));
}

/** Whether [sig] (hex) is the HMAC-SHA256 of [text] with [secret]; compared in constant time (WebCrypto's verify). */
export async function bmcSigned(text, sig, secret) {
  if (!/^[0-9a-fA-F]{64}$/.test(sig)) return false;
  const key = await crypto.subtle.importKey('raw', new TextEncoder().encode(secret), { name: 'HMAC', hash: 'SHA-256' }, false, ['verify']);
  const bytes = Uint8Array.from(sig.match(/../g), (h) => parseInt(h, 16));
  return crypto.subtle.verify('HMAC', key, bytes, new TextEncoder().encode(text));
}

/** The claim code in a tip's message, as kept ("SL-7K3Q9"), or null. */
export function codeIn(note) {
  const m = typeof note === 'string' ? note.match(CODE_IN_NOTE) : null;
  return m ? 'SL-' + m[1].toUpperCase() : null;
}

const tipsOf = async (env, key) => (await env.DB.prepare('SELECT COUNT(*) AS n FROM support_tips WHERE key = ?').bind(key).first())?.n || 0;

export async function support(request, env, path, now = Date.now()) {
  const m = request.method;

  // Buy Me a Coffee's webhook.
  // The StreamLah team (staff): which keys wear Founder and Moderator, for anyone to check a frame against, and the frames
  // given to keys by hand (given_frames). The owner sets both in the database itself (no route changes them). Read by apps (a friend's frame) and the party server (a member's).
  if (path === '/v1/support/team' && m === 'GET') {
    const { results } = await env.DB.prepare('SELECT key, role FROM staff').all();
    const team = {}; for (const r of results ?? []) if (TEAM_ROLES.has(r.role)) team[r.key] = r.role;
    // Frames the owner gave by hand (a season's, say), each key's in the order given: apps add them to what was got.
    const { results: gifts } = await env.DB.prepare('SELECT key, frame FROM given_frames ORDER BY at').all();
    const given = {}; for (const r of gifts ?? []) (given[r.key] ??= []).push(r.frame);
    // The server's time too: apps take a season's frame by it, not by their own clock, which anyone can set to Christmas.
    return new Response(JSON.stringify({ team, given, now }), { headers: { 'content-type': 'application/json', 'access-control-allow-origin': '*', 'cache-control': 'public, max-age=300' } });
  }
  if (path === '/v1/support/bmc' && m === 'POST') {
    if (!env.BMC_SECRET) return answer({ error: 'not set up' }, 503);
    const text = await request.text();
    if (text.length > 64 * 1024) return answer({ error: 'too big' }, 413);
    if (!(await bmcSigned(text, request.headers.get('x-signature-sha256') || '', env.BMC_SECRET))) return answer({ error: 'unsigned' }, 401);
    let event;
    try { event = JSON.parse(text); } catch { return answer({ error: 'bad json' }, 400); }
    const type = event?.type, data = event?.data ?? {};
    if (!COUNTED.has(type)) return answer({ ok: true, counted: false });
    // "Send test" on Buy Me a Coffee's page: heard, not counted.
    if (event.live_mode === false) return answer({ ok: true, counted: false, test: true });
    const id = data.id ?? event.event_id;
    if (id === undefined || id === null || String(id).length > 100) return answer({ error: 'no id' }, 400);
    const tip = `${type}:${id}`;
    const hash = cleanEmail(data.supporter_email) ? await emailHash(data.supporter_email) : null;
    // Whose: by the code in its message, else whoever claimed this email before.
    let key = null;
    const code = codeIn(data.support_note);
    if (code) key = (await env.DB.prepare('SELECT key FROM support_codes WHERE code = ?').bind(code).first())?.key ?? null;
    if (!key && hash) key = (await env.DB.prepare('SELECT key FROM support_tips WHERE email_hash = ? AND key IS NOT NULL ORDER BY credited_at DESC LIMIT 1').bind(hash).first())?.key ?? null;
    // A webhook sent again (Buy Me a Coffee retries until it hears 200) counts once.
    const res = await env.DB.prepare('INSERT OR IGNORE INTO support_tips (id, kind, email_hash, at, key, credited_at) VALUES (?, ?, ?, ?, ?, ?)')
      .bind(tip, type, hash, now, key, key ? now : null).run();
    return answer({ ok: true, counted: res.meta.changes > 0, credited: !!key });
  }

  // A profile's claim code: the same one for the same key, to put in a tip's message.
  if (path === '/v1/support/code' && m === 'POST') {
    const { body, error } = await signed(request, path, now);
    if (error) return error;
    const mine = await env.DB.prepare('SELECT code FROM support_codes WHERE key = ?').bind(body.key).first();
    if (mine) return answer({ code: mine.code });
    if (!(await allowed(env, await address(request, now), 'tipcode', now))) return tooMany('tipcode');
    for (let i = 0; i < 8; i++) {
      const code = 'SL-' + [...crypto.getRandomValues(new Uint8Array(5))].map((b) => CODE_ALPHABET[b % CODE_ALPHABET.length]).join('');
      const res = await env.DB.prepare('INSERT OR IGNORE INTO support_codes (key, code, at) VALUES (?, ?, ?)').bind(body.key, code, now).run();
      if (res.meta.changes) return answer({ code });
    }
    return answer({ error: 'busy' }, 503);
  }

  // Tips by an email, not yet anyone's, credited to this key.
  if (path === '/v1/support/claim' && m === 'POST') {
    const { body, error } = await signed(request, path, now);
    if (error) return error;
    const email = cleanEmail(body.email);
    if (!email || email.length > 254 || !/^[^@\s]+@[^@\s]+$/.test(email)) return answer({ error: 'bad email' }, 400);
    // Emails can't be tried one after another: a few a day for a key, and from an address (keys cost nothing).
    if (!(await allowed(env, body.key, 'tipclaim', now))) return tooMany('tipclaim');
    if (!(await allowed(env, await address(request, now), 'tipclaimip', now))) return tooMany('tipclaimip');
    const hash = await emailHash(email);
    const { results } = await env.DB.prepare('SELECT key FROM support_tips WHERE email_hash = ?').bind(hash).all();
    if (!results.length) return answer({ error: 'none' }, 404);
    if (results.some((r) => r.key === null)) {
      await env.DB.prepare('UPDATE support_tips SET key = ?, credited_at = ? WHERE email_hash = ? AND key IS NULL').bind(body.key, now, hash).run();
    } else if (!results.some((r) => r.key === body.key)) {
      return answer({ error: 'claimed' }, 409);
    }
    return answer({ tips: await tipsOf(env, body.key) });
  }

  // How many tips are this key's.
  if (path === '/v1/support/tips' && m === 'POST') {
    const { body, error } = await signed(request, path, now);
    if (error) return error;
    return answer({ tips: await tipsOf(env, body.key) });
  }

  return answer({ error: 'not found' }, 404);
}
