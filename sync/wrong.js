// "This source has another film under that name": told by people who chose to (Settings, Player, Streams), used by everyone's app.
// A report is a code the app made of the title and the source's page together (a hash: nothing here says which), on one of 256
// shelves. Apps ask for a whole shelf, so which title is open isn't told either. Three different devices are needed before a source is
// put last anywhere; nobody's app hides one for it. A device is known by a random code made for this alone, kept here as its hash.

export const ENOUGH = 3; // devices
export const PER_ADDRESS = 40; // a day
const DAY = 24 * 60 * 60 * 1000;
export const KEEP = 182 * DAY; // a source may have put it right since

const json = (body, status = 200, more = {}) => new Response(JSON.stringify(body), { status, headers: { 'content-type': 'application/json', ...more } });
const hash = async (s) => [...new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(s)))].slice(0, 16).map((b) => b.toString(16).padStart(2, '0')).join('');
const hex = (s, n) => typeof s === 'string' && s.length === n && /^[0-9a-f]+$/.test(s);

/** GET /v1/wrong?shelf=ab, POST /v1/wrong {shelf, code, device, say: 1 wrong | -1 right | 0 taken back}, POST /v1/wrong/back {device}. */
export async function wrong(request, env, now = Date.now()) {
  if (request.headers.get('x-app') !== 'streamlah') return json({ error: 'app' }, 403);
  const url = new URL(request.url), back = url.pathname === '/v1/wrong/back';
  if (request.method === 'GET' && !back) {
    const shelf = url.searchParams.get('shelf');
    if (!hex(shelf, 2)) return json({ error: 'shelf' }, 400);
    const { results } = await env.DB.prepare('SELECT code FROM wrong WHERE shelf = ? AND at > ? GROUP BY code HAVING SUM(say) >= ? ORDER BY code LIMIT 5000').bind(shelf, now - KEEP, ENOUGH).all();
    return json({ codes: results.map((r) => r.code) }, 200, { 'cache-control': 'public, max-age=3600' });
  }
  if (request.method !== 'POST') return json({ error: 'method' }, 405);
  let b;
  try { b = await request.json(); } catch { return json({ error: 'bad json' }, 400); }
  if (!b || !hex(b.device, 32)) return json({ error: 'device' }, 400);
  const who = await hash(`wrong|${b.device}`);
  if (back) {
    await env.DB.prepare('DELETE FROM wrong WHERE who = ?').bind(who).run();
    return json({ ok: true });
  }
  if (!hex(b.shelf, 2)) return json({ error: 'shelf' }, 400);
  if (!hex(b.code, 32)) return json({ error: 'code' }, 400);
  if (![1, 0, -1].includes(b.say)) return json({ error: 'say' }, 400);
  // Taking back is always possible.
  if (b.say === 0) {
    await env.DB.prepare('DELETE FROM wrong WHERE code = ? AND who = ?').bind(b.code, who).run();
    return json({ ok: true });
  }
  // The address, as no more than a hash of it with the day, let go the day after.
  const from = await hash(`wrong|${Math.floor(now / DAY)}|${request.headers.get('cf-connecting-ip') || 'unknown'}`);
  const seen = await env.DB.prepare('SELECT COUNT(*) AS mine, COALESCE(SUM(code = ? AND who <> ?), 0) AS others FROM wrong_sends WHERE sender = ? AND at > ?').bind(b.code, who, from, now - DAY).first();
  if (seen.mine >= PER_ADDRESS) return json({ error: 'too many' }, 429);
  // One address passing for several devices counts as one: the app is told the same, and nothing is added.
  if (seen.others > 0) return json({ ok: true });
  await env.DB.batch([
    env.DB.prepare('INSERT INTO wrong_sends (sender, code, who, at) VALUES (?, ?, ?, ?)').bind(from, b.code, who, now),
    env.DB.prepare('INSERT INTO wrong (code, who, shelf, say, at) VALUES (?, ?, ?, ?, ?) ON CONFLICT (code, who) DO UPDATE SET say = excluded.say, at = excluded.at').bind(b.code, who, b.shelf, b.say, now),
  ]);
  return json({ ok: true });
}

/** Once a day: reports go after half a year, who sent after a day. */
export const forgetWrong = (env, now = Date.now()) => env.DB.batch([
  env.DB.prepare('DELETE FROM wrong WHERE at < ?').bind(now - KEEP),
  env.DB.prepare('DELETE FROM wrong_sends WHERE at < ?').bind(now - DAY),
]);
