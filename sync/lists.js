// Shared playlists: one list of songs that friends fill together (worker.js routes /v1/lists/… here). Who is in one is
// known by their Friends key (friends.js), and every call is signed with it, as there.
//
// What is kept: for each list, who made it, who is in it or asked into it, and its songs, each as a sealed text with who
// put it in, when, and its place. The list's own key is made on the device of whoever made it, and comes here only sealed
// for each of its people; the songs, the list's name and what its people call themselves are sealed with that key. So
// this server sees who shares a list with whom and how many songs they put in it when, never which.
//
// Every change counts [v] up, and a device asks only for what came after the v it has. Whoever is in a list hears of a
// change by their wire (wire.js); how far each list is comes with the inbox (friends.js).
//
// Who may do what: everyone in it adds songs; a song is taken out by who added it or by the list's maker; the order and the
// name are everyone's where the maker lets them (arrange), else the maker's; only the maker asks people in, puts them out
// and ends it.
//
// An invite link, while the maker has it on, lets in whoever has it (shared_doors): it holds the list's key, which never
// comes here, and a secret, of which a hash is kept. Taking someone out turns it off, or they would be back by it.

import { allowed, answer, signed } from './friends.js';
import { ring } from './wire.js';

const DAY = 86_400_000;
const KEY = /^[A-Za-z0-9_-]{43}$/, ID = /^[A-Za-z0-9_-]{8,40}$/;
export const MOST_PEOPLE = 10; // with those asked and not yet answered
export const MOST_SONGS = 1000;
export const MOST_LISTS = 50; // that one key is in
export const AT_ONCE = 100; // songs in one call
export const PAGE = 500;
export const UNUSED = 365 * DAY; // a list nobody opened in so long goes; each keeps the songs on their devices
const MOST_BODY = 400 * 1024;

const sealed = (s, most) => typeof s === 'string' && s.length > 0 && s.length <= most;
const DOOR = /^[A-Za-z0-9_-]{16,64}$/;
const hash = async (s) => [...new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode('streamlah-door|' + s)))].map((b) => b.toString(16).padStart(2, '0')).join('');
const place = (n) => typeof n === 'number' && Number.isFinite(n);
const no = (error, status = 400) => answer({ error }, status);

export async function lists(request, env, path, now = Date.now()) {
  if (request.method !== 'POST') return no('not found', 404);
  const { body, error } = await signed(request, path, now, MOST_BODY);
  if (error) return error;
  const me = body.key, db = env.DB;
  const sql = (q, ...a) => db.prepare(q).bind(...a);

  if (path === '/v1/lists/mine') {
    const { results } = await sql(
      `SELECT l.id, l.v, l.owner, l.head, m.state, m.sealed, m.by_key, m.at, (SELECT COUNT(*) FROM shared_songs s WHERE s.list = l.id AND s.gone = 0) AS songs,
         (SELECT COUNT(*) FROM shared_people p WHERE p.list = l.id AND p.state = 'in') AS people
       FROM shared_people m JOIN shared_lists l ON l.id = m.list WHERE m.key = ?`, me).all();
    return answer({ lists: results.map((r) => ({ id: r.id, v: r.v, owner: r.owner, head: r.head, state: r.state, sealed: r.sealed, by: r.by_key, at: r.at, songs: r.songs, people: r.people })) });
  }

  const id = body.id;
  if (typeof id !== 'string' || !ID.test(id)) return no('bad id');

  if (path === '/v1/lists/new') {
    if (!sealed(body.head, 1024) || !sealed(body.sealed, 2048) || !sealed(body.card, 1024)) return no('bad list');
    // Asked again, its answer having been lost: as it was made.
    const was = await sql('SELECT owner, v FROM shared_lists WHERE id = ?', id).first();
    if (was) return was.owner === me ? answer({ ok: true, v: was.v }) : no('taken', 409);
    if (!(await allowed(env, me, 'listnew', now))) return no('too many', 429);
    if ((await sql('SELECT COUNT(*) AS n FROM shared_people WHERE key = ?', me).first()).n >= MOST_LISTS) return no('lists', 409);
    await db.batch([
      sql('INSERT INTO shared_lists (id, owner, head, arrange, v, at, used) VALUES (?, ?, ?, 1, 1, ?, ?)', id, me, body.head, now, now),
      sql("INSERT INTO shared_people (list, key, state, sealed, by_key, card, at) VALUES (?, ?, 'in', ?, ?, ?, ?)", id, me, body.sealed, me, body.card, now),
    ]);
    return answer({ ok: true, v: 1 });
  }

  const list = await sql('SELECT * FROM shared_lists WHERE id = ?', id).first();
  let mine = list && (await sql('SELECT * FROM shared_people WHERE list = ? AND key = ?', id, me).first());

  // By its invite link: what it is, then in. One its maker blocked finds nothing there.
  const byLink = path === '/v1/lists/peek' || path === '/v1/lists/join';
  if (byLink) {
    if (typeof body.door !== 'string' || !DOOR.test(body.door)) return no('bad door');
    if (!(await allowed(env, me, 'listjoin', now))) return no('too many', 429);
    const door = await hash(body.door);
    const open = list && (await sql('SELECT 1 AS y FROM shared_doors WHERE list = ? AND door = ?', id, door).first());
    if (!open || (await sql('SELECT 1 AS y FROM friend_blocks WHERE key = ? AND blocked = ?', list.owner, me).first())) return no('gone', 404);
    if (path === '/v1/lists/peek') {
      const n = await sql("SELECT (SELECT COUNT(*) FROM shared_songs WHERE list = ?1 AND gone = 0) AS songs, (SELECT COUNT(*) FROM shared_people WHERE list = ?1 AND state = 'in') AS people", id).first();
      return answer({ head: list.head, songs: n.songs, people: n.people, in: mine?.state === 'in' });
    }
    if (!sealed(body.sealed, 2048) || !sealed(body.card, 1024)) return no('bad list');
    if (!mine) {
      if ((await sql('SELECT COUNT(*) AS n FROM shared_people WHERE key = ?', me).first()).n >= MOST_LISTS) return no('lists', 409);
      // Counted as it is put in: many may come by one link at once.
      await sql(
        `INSERT INTO shared_people (list, key, state, sealed, by_key, card, at) SELECT ?1, ?2, 'asked', ?3, ?2, '', ?4
         WHERE (SELECT COUNT(*) FROM shared_people WHERE list = ?1) < ?5 AND EXISTS (SELECT 1 FROM shared_doors WHERE list = ?1 AND door = ?6) ON CONFLICT (list, key) DO NOTHING`,
        id, me, body.sealed, now, MOST_PEOPLE, door).run();
      mine = await sql('SELECT * FROM shared_people WHERE list = ? AND key = ?', id, me).first();
      if (!mine) return no('people', 409);
    }
  }
  // One that never was, is over, or isn't theirs: all the same from outside.
  if (!mine) return no('gone', 404);
  const owner = list.owner === me;
  const up = () => sql('UPDATE shared_lists SET v = v + 1, used = ? WHERE id = ?', now, id);
  const v = async () => (await sql('SELECT v FROM shared_lists WHERE id = ?', id).first())?.v;
  // Everyone's open apps, this one's other devices among them.
  const tell = async (also = []) => {
    const { results } = await sql("SELECT key FROM shared_people WHERE list = ? AND state = 'in'", id).all();
    await Promise.all([...new Set([...results.map((r) => r.key), ...also])].map((k) => ring(env, k)));
  };
  const end = async () => {
    const { results } = await sql('SELECT key FROM shared_people WHERE list = ?', id).all();
    await db.batch(['shared_songs', 'shared_people', 'shared_doors'].map((t) => sql(`DELETE FROM ${t} WHERE list = ?`, id)).concat(sql('DELETE FROM shared_lists WHERE id = ?', id)));
    await Promise.all(results.map((r) => ring(env, r.key)));
  };

  if (path === '/v1/lists/answer' || path === '/v1/lists/join') {
    if (path === '/v1/lists/answer' && body.yes !== true) {
      if (mine.state === 'asked') { await db.batch([sql('DELETE FROM shared_people WHERE list = ? AND key = ?', id, me), up()]); await tell(); }
      return answer({ ok: true });
    }
    if (!sealed(body.card, 1024)) return no('bad card');
    if (mine.state !== 'in') {
      await db.batch([sql("UPDATE shared_people SET state = 'in', card = ?, at = ? WHERE list = ? AND key = ?", body.card, now, id, me), up()]);
      await tell();
    }
    return answer({ ok: true });
  }
  if (path === '/v1/lists/leave') {
    if (owner) await end();
    else { await db.batch([sql('DELETE FROM shared_people WHERE list = ? AND key = ?', id, me), up()]); await tell(); }
    return answer({ ok: true });
  }
  if (mine.state !== 'in') return no('asked', 403);

  switch (path) {
    case '/v1/lists/get': {
      const since = Number.isInteger(body.since) ? body.since : 0;
      if (now - list.used > DAY) await sql('UPDATE shared_lists SET used = ? WHERE id = ?', now, id).run();
      let { results: songs } = await sql('SELECT * FROM shared_songs WHERE list = ? AND v > ? ORDER BY v LIMIT ?', id, since, PAGE).all();
      let upTo = list.v, more = false;
      if (songs.length === PAGE) {
        // Cut between two changes, never in one (a change has at most AT_ONCE songs).
        const last = songs[songs.length - 1].v;
        songs = songs.filter((s) => s.v < last); upTo = last - 1; more = true;
      }
      const { results: people } = await sql('SELECT key, state, card, at FROM shared_people WHERE list = ? ORDER BY at', id).all();
      const door = owner && (await sql('SELECT sealed FROM shared_doors WHERE list = ?', id).first());
      return answer({
        ...(door && { door: door.sealed }), v: upTo, more, owner: list.owner, head: list.head, arrange: list.arrange === 1,
        people: people.map((p) => ({ key: p.key, state: p.state, card: p.card, at: p.at })),
        songs: songs.map((s) => (s.gone ? { id: s.id, gone: true } : { id: s.id, body: s.body, by: s.by_key, at: s.at, pos: s.pos })),
      });
    }
    case '/v1/lists/put': {
      const some = (x) => (Array.isArray(x) ? x : []);
      const add = some(body.add), move = some(body.move), gone = some(body.gone);
      if (add.length + move.length + gone.length > AT_ONCE) return no('too many', 413);
      if (!add.every((s) => s && ID.test(s.id ?? '') && sealed(s.body, 4096) && place(s.pos)) || !move.every((s) => s && ID.test(s.id ?? '') && place(s.pos)) || !gone.every((s) => typeof s === 'string' && ID.test(s))) return no('bad songs');
      if (!add.length && !move.length && !gone.length) return answer({ ok: true, v: list.v });
      if (!(await allowed(env, me, 'listput', now))) return no('too many', 429);
      if (add.length && (await sql('SELECT COUNT(*) AS n FROM shared_songs WHERE list = ? AND gone = 0', id).first()).n + add.length > MOST_SONGS) return no('full', 409);
      const at = '(SELECT v FROM shared_lists WHERE id = ?1)';
      await db.batch([
        up(),
        // One another person put in first stays theirs.
        ...add.map((s) => sql(
          `INSERT INTO shared_songs (list, id, body, by_key, at, pos, v, gone) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ${at}, 0)
           ON CONFLICT (list, id) DO UPDATE SET body = excluded.body, by_key = excluded.by_key, at = excluded.at, pos = excluded.pos, v = excluded.v, gone = 0 WHERE shared_songs.gone = 1`,
          id, s.id, s.body, me, now, s.pos)),
        ...(owner || list.arrange ? move.map((s) => sql(`UPDATE shared_songs SET pos = ?3, v = ${at} WHERE list = ?1 AND id = ?2 AND gone = 0`, id, s.id, s.pos)) : []),
        ...gone.map((s) => sql(`UPDATE shared_songs SET gone = 1, body = '', v = ${at} WHERE list = ?1 AND id = ?2 AND gone = 0 AND (by_key = ?3 OR ?4 = 1)`, id, s, me, owner ? 1 : 0)),
      ]);
      await tell();
      return answer({ ok: true, v: await v() });
    }
    case '/v1/lists/head': {
      if (body.head !== undefined && !sealed(body.head, 1024)) return no('bad head');
      if (!owner && (!list.arrange || body.arrange !== undefined)) return no('not yours', 403);
      await db.batch([sql('UPDATE shared_lists SET head = ?, arrange = ? WHERE id = ?', body.head ?? list.head, typeof body.arrange === 'boolean' ? (body.arrange ? 1 : 0) : list.arrange, id), up()]);
      await tell();
      return answer({ ok: true });
    }
    // What one calls themselves in it, and their picture.
    case '/v1/lists/card': {
      if (!sealed(body.card, 1024)) return no('bad card');
      await db.batch([sql('UPDATE shared_people SET card = ? WHERE list = ? AND key = ?', body.card, id, me), up()]);
      await tell();
      return answer({ ok: true });
    }
    case '/v1/lists/ask': {
      if (!owner) return no('not yours', 403);
      if (typeof body.to !== 'string' || !KEY.test(body.to) || body.to === me || !sealed(body.sealed, 2048)) return no('bad to');
      if (await sql('SELECT 1 AS y FROM shared_people WHERE list = ? AND key = ?', id, body.to).first()) return answer({ ok: true });
      if (!(await allowed(env, me, 'listask', now))) return no('too many', 429);
      if ((await sql('SELECT COUNT(*) AS n FROM shared_people WHERE list = ?', id).first()).n >= MOST_PEOPLE) return no('people', 409);
      // One who blocked them isn't asked, and that isn't said; nor one in more lists than they can be.
      const shut = await sql('SELECT 1 AS y FROM friend_blocks WHERE key = ? AND blocked = ?', body.to, me).first();
      if (shut || (await sql('SELECT COUNT(*) AS n FROM shared_people WHERE key = ?', body.to).first()).n >= MOST_LISTS) return answer({ ok: true });
      await db.batch([sql("INSERT INTO shared_people (list, key, state, sealed, by_key, card, at) VALUES (?, ?, 'asked', ?, ?, '', ?)", id, body.to, body.sealed, me, now), up()]);
      await tell([body.to]);
      return answer({ ok: true });
    }
    // The invite link turned on ([door] its secret, [sealed] the same for the maker's other devices), or off.
    case '/v1/lists/door': {
      if (!owner) return no('not yours', 403);
      if (body.door == null) await db.batch([sql('DELETE FROM shared_doors WHERE list = ?', id), up()]);
      else {
        if (typeof body.door !== 'string' || !DOOR.test(body.door) || !sealed(body.sealed, 1024)) return no('bad door');
        if (!(await allowed(env, me, 'listask', now))) return no('too many', 429);
        await db.batch([sql('INSERT INTO shared_doors (list, door, sealed, at) VALUES (?, ?, ?, ?) ON CONFLICT (list) DO UPDATE SET door = excluded.door, sealed = excluded.sealed, at = excluded.at', id, await hash(body.door), body.sealed, now), up()]);
      }
      await tell();
      return answer({ ok: true });
    }
    case '/v1/lists/out': {
      if (!owner || body.them === me) return no('not yours', 403);
      await db.batch([sql('DELETE FROM shared_people WHERE list = ? AND key = ?', id, String(body.them)), sql('DELETE FROM shared_doors WHERE list = ?', id), up()]);
      await tell(KEY.test(body.them ?? '') ? [body.them] : []);
      return answer({ ok: true });
    }
  }
  return no('not found', 404);
}

/** How far each list [key] is in or asked into is, for the inbox's answer: a device asks for those that moved. */
export async function listsOf(env, key) {
  const { results } = await env.DB.prepare('SELECT l.id, l.v, m.state FROM shared_people m JOIN shared_lists l ON l.id = m.list WHERE m.key = ?').bind(key).all();
  return Object.fromEntries(results.map((r) => [r.id, r.state === 'in' ? r.v : 0]));
}

/** A key taken away: the lists it made are over, and it is out of the others. */
export async function leaveLists(env, key) {
  const { results } = await env.DB.prepare('SELECT id FROM shared_lists WHERE owner = ?').bind(key).all();
  await drop(env, results.map((r) => r.id));
  await env.DB.batch([
    env.DB.prepare('UPDATE shared_lists SET v = v + 1 WHERE id IN (SELECT list FROM shared_people WHERE key = ?)').bind(key),
    env.DB.prepare('DELETE FROM shared_people WHERE key = ?').bind(key),
  ]);
}
async function drop(env, ids) {
  for (const id of ids) await env.DB.batch([
    env.DB.prepare('DELETE FROM shared_songs WHERE list = ?').bind(id),
    env.DB.prepare('DELETE FROM shared_people WHERE list = ?').bind(id),
    env.DB.prepare('DELETE FROM shared_doors WHERE list = ?').bind(id),
    env.DB.prepare('DELETE FROM shared_lists WHERE id = ?').bind(id),
  ]);
}
/** Once a day: lists nobody opened in a year. */
export async function forgetLists(env, now = Date.now()) {
  const { results } = await env.DB.prepare('SELECT id FROM shared_lists WHERE used < ? LIMIT 100').bind(now - UNUSED).all();
  await drop(env, results.map((r) => r.id));
}
