// node --test lists.test.mjs: shared playlists, against the real schema in SQLite, as D1 runs it.
import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { DatabaseSync } from "node:sqlite";
import worker from "./worker.js";
import { AT_ONCE, MOST_PEOPLE, PAGE, UNUSED, forgetLists } from "./lists.js";

function d1() {
  const db = new DatabaseSync(":memory:");
  db.exec(readFileSync(new URL("./schema.sql", import.meta.url), "utf8"));
  const stmt = (sql, args = []) => ({
    bind: (...a) => stmt(sql, a),
    first: async () => db.prepare(sql).get(...args) ?? null,
    all: async () => ({ results: db.prepare(sql).all(...args) }),
    run: async () => { const r = db.prepare(sql).run(...args); return { meta: { changes: Number(r.changes) } }; },
  });
  return { db, prepare: (sql) => stmt(sql), batch: async (list) => { for (const s of list) await s.run(); } };
}
/** An env whose wires only note who was rung. */
function envOf() {
  const rung = [];
  return { DB: d1(), rung, WIRE: { idFromName: (n) => n, get: (n) => ({ fetch: async () => { rung.push(n); } }) } };
}
async function person() {
  const pair = await crypto.subtle.generateKey({ name: "Ed25519" }, true, ["sign", "verify"]);
  return { key: (await crypto.subtle.exportKey("jwk", pair.privateKey)).x, priv: pair.privateKey };
}
async function call(env, who, path, fields = {}) {
  const text = JSON.stringify({ key: who.key, at: Date.now(), ...fields });
  const sig = Buffer.from(await crypto.subtle.sign({ name: "Ed25519" }, who.priv, new TextEncoder().encode(`streamlah-friends|${path}|${text}`))).toString("base64url");
  const r = await worker.fetch(new Request("https://streamlah-sync.airroom.workers.dev" + path, { method: "POST", headers: { "x-app": "streamlah", "x-sig": sig }, body: text }), env);
  return { status: r.status, ...(await r.json()) };
}
const L = "listlist01";
const song = (id, pos = 1) => ({ id: `song-${id}`.padEnd(10, "_"), body: `sealed ${id}`, pos });
async function shared() {
  const env = envOf(), dan = await person(), mei = await person(), ola = await person();
  assert.equal((await call(env, dan, "/v1/lists/new", { id: L, head: "h", sealed: "kd", card: "cd" })).status, 200);
  assert.equal((await call(env, dan, "/v1/lists/ask", { id: L, to: mei.key, sealed: "km" })).status, 200);
  return { env, dan, mei, ola };
}
async function joined() { const s = await shared(); assert.equal((await call(s.env, s.mei, "/v1/lists/answer", { id: L, yes: true, card: "cm" })).status, 200); return s; }

test("made, asked, joined: nobody else sees it", async () => {
  const { env, dan, mei, ola } = await shared();
  assert.ok(env.rung.includes(mei.key));
  const asked = (await call(env, mei, "/v1/lists/mine")).lists;
  assert.deepEqual(asked.map((l) => [l.id, l.state, l.sealed, l.by, l.owner]), [[L, "asked", "km", dan.key, dan.key]]);
  // Asked isn't in: neither its songs nor a say.
  assert.equal((await call(env, mei, "/v1/lists/get", { id: L })).status, 403);
  assert.equal((await call(env, mei, "/v1/lists/put", { id: L, add: [song(1)] })).status, 403);
  await call(env, mei, "/v1/lists/answer", { id: L, yes: true, card: "cm" });
  const got = await call(env, mei, "/v1/lists/get", { id: L });
  assert.deepEqual(got.people.map((p) => [p.key, p.state, p.card]), [[dan.key, "in", "cd"], [mei.key, "in", "cm"]]);
  for (const p of ["get", "put", "leave", "head", "answer", "ask", "out"]) assert.equal((await call(env, ola, "/v1/lists/" + p, { id: L })).status, 404, p);
  assert.deepEqual((await call(env, ola, "/v1/lists/mine")).lists, []);
  assert.equal((await call(env, ola, "/v1/lists/new", { id: L, head: "h", sealed: "k", card: "c" })).status, 409);
  // Made again, its answer lost: the same one.
  assert.equal((await call(env, dan, "/v1/lists/new", { id: L, head: "h", sealed: "kd", card: "cd" })).status, 200);
});

test("the inbox says how far each list is", async () => {
  const { env, dan, mei } = await shared();
  assert.equal((await call(env, mei, "/v1/friends/inbox")).lists[L], 0);
  await call(env, mei, "/v1/lists/answer", { id: L, yes: true, card: "cm" });
  const was = (await call(env, mei, "/v1/friends/inbox")).lists[L];
  env.rung.length = 0;
  const put = await call(env, dan, "/v1/lists/put", { id: L, add: [song(1)] });
  assert.equal((await call(env, mei, "/v1/friends/inbox")).lists[L], put.v); assert.ok(put.v > was);
  assert.deepEqual([...env.rung].sort(), [dan.key, mei.key].sort());
});

test("songs: who added one keeps it, and who may take it out", async () => {
  const { env, dan, mei } = await joined();
  await call(env, dan, "/v1/lists/put", { id: L, add: [song(1, 1), song(2, 2)] });
  const a = await call(env, mei, "/v1/lists/put", { id: L, add: [song(1, 9), song(3, 3)] });
  let got = await call(env, dan, "/v1/lists/get", { id: L });
  assert.deepEqual(got.songs.map((s) => [s.id, s.by === dan.key ? "dan" : "mei", s.pos]).sort(), [[song(1).id, "dan", 1], [song(2).id, "dan", 2], [song(3).id, "mei", 3]]);
  // Mei can't take out Dan's; Dan, who made it, can take out hers.
  await call(env, mei, "/v1/lists/put", { id: L, gone: [song(1).id] });
  got = await call(env, mei, "/v1/lists/get", { id: L, since: a.v });
  assert.deepEqual(got.songs, []);
  await call(env, dan, "/v1/lists/put", { id: L, gone: [song(3).id] });
  got = await call(env, mei, "/v1/lists/get", { id: L, since: a.v });
  assert.deepEqual(got.songs, [{ id: song(3).id, gone: true }]);
  // Put in again: whoever does it now.
  await call(env, dan, "/v1/lists/put", { id: L, add: [song(3, 7)] });
  got = await call(env, mei, "/v1/lists/get", { id: L });
  assert.equal(got.songs.find((s) => s.id === song(3).id).by, dan.key);
});

test("order and name: everyone's, or the maker's alone", async () => {
  const { env, dan, mei } = await joined();
  await call(env, dan, "/v1/lists/put", { id: L, add: [song(1, 1)] });
  await call(env, mei, "/v1/lists/put", { id: L, move: [{ id: song(1).id, pos: 5 }] });
  assert.equal((await call(env, mei, "/v1/lists/head", { id: L, head: "h2" })).status, 200);
  assert.equal((await call(env, mei, "/v1/lists/head", { id: L, arrange: false })).status, 403);
  let got = await call(env, dan, "/v1/lists/get", { id: L });
  assert.deepEqual([got.head, got.songs[0].pos, got.arrange], ["h2", 5, true]);
  await call(env, dan, "/v1/lists/head", { id: L, arrange: false });
  await call(env, mei, "/v1/lists/put", { id: L, move: [{ id: song(1).id, pos: 8 }] });
  assert.equal((await call(env, mei, "/v1/lists/head", { id: L, head: "h3" })).status, 403);
  got = await call(env, dan, "/v1/lists/get", { id: L });
  assert.deepEqual([got.head, got.songs[0].pos, got.arrange], ["h2", 5, false]);
});

test("leaving, being put out, and the end of it", async () => {
  const { env, dan, mei, ola } = await joined();
  assert.equal((await call(env, mei, "/v1/lists/ask", { id: L, to: ola.key, sealed: "ko" })).status, 403);
  await call(env, mei, "/v1/lists/put", { id: L, add: [song(1)] });
  await call(env, mei, "/v1/lists/leave", { id: L });
  assert.equal((await call(env, mei, "/v1/lists/get", { id: L })).status, 404);
  // Her songs stay for the others.
  assert.equal((await call(env, dan, "/v1/lists/get", { id: L })).songs.length, 1);
  await call(env, dan, "/v1/lists/ask", { id: L, to: ola.key, sealed: "ko" }); await call(env, ola, "/v1/lists/answer", { id: L, yes: true, card: "co" });
  assert.equal((await call(env, ola, "/v1/lists/out", { id: L, them: dan.key })).status, 403);
  await call(env, dan, "/v1/lists/out", { id: L, them: ola.key });
  assert.equal((await call(env, ola, "/v1/lists/get", { id: L })).status, 404);
  await call(env, dan, "/v1/lists/leave", { id: L });
  for (const t of ["shared_lists", "shared_people", "shared_songs"]) assert.equal(env.DB.db.prepare(`SELECT COUNT(*) AS n FROM ${t}`).get().n, 0, t);
});

test("one who blocked isn't asked, and it isn't said; no more than ten", async () => {
  const { env, dan, ola } = await shared();
  await call(env, ola, "/v1/friends/block", { them: dan.key });
  assert.equal((await call(env, dan, "/v1/lists/ask", { id: L, to: ola.key, sealed: "ko" })).status, 200);
  assert.deepEqual((await call(env, ola, "/v1/lists/mine")).lists, []);
  for (let i = 2; i < MOST_PEOPLE; i++) assert.equal((await call(env, dan, "/v1/lists/ask", { id: L, to: (await person()).key, sealed: "k" })).status, 200);
  assert.equal((await call(env, dan, "/v1/lists/ask", { id: L, to: (await person()).key, sealed: "k" })).status, 409);
});

test("a long list comes in pages, none lost at their edge", async () => {
  const { env, dan, mei } = await joined();
  const n = PAGE + 150;
  for (let i = 0; i < n; i += AT_ONCE) await call(env, dan, "/v1/lists/put", { id: L, add: Array.from({ length: Math.min(AT_ONCE, n - i) }, (_, k) => song(i + k, i + k)) });
  const have = new Set(); let since = 0, pages = 0;
  for (;;) { const g = await call(env, mei, "/v1/lists/get", { id: L, since }); g.songs.forEach((s) => have.add(s.id)); since = g.v; pages++; if (!g.more) break; }
  assert.equal(have.size, n); assert.equal(pages, 2);
  assert.equal((await call(env, dan, "/v1/lists/put", { id: L, add: Array.from({ length: AT_ONCE + 1 }, (_, k) => song(k)) })).status, 413);
});

test("a key forgotten ends what it made and leaves the rest; a year unopened goes", async () => {
  const { env, dan, mei } = await joined();
  await call(env, mei, "/v1/friends/forget");
  assert.equal((await call(env, dan, "/v1/lists/get", { id: L })).people.length, 1);
  await forgetLists(env, Date.now() + UNUSED - 86_400_000);
  assert.equal((await call(env, dan, "/v1/lists/mine")).lists.length, 1);
  await forgetLists(env, Date.now() + UNUSED + 86_400_000);
  assert.equal((await call(env, dan, "/v1/lists/mine")).lists.length, 0);
  await call(env, dan, "/v1/lists/new", { id: L, head: "h", sealed: "k", card: "c" });
  await call(env, dan, "/v1/friends/forget");
  assert.equal(env.DB.db.prepare("SELECT COUNT(*) AS n FROM shared_lists").get().n, 0);
});

const DOOR = "doordoordoordoordoor01", DOOR2 = "doordoordoordoordoor02";
test("an invite link lets in whoever has it, until it is turned off", async () => {
  const { env, dan, mei, ola } = await joined();
  const join = (who, door = DOOR) => call(env, who, "/v1/lists/join", { id: L, door, sealed: "ks", card: "co" });
  assert.equal((await join(ola)).status, 404, "off as it begins");
  assert.equal((await call(env, mei, "/v1/lists/door", { id: L, door: DOOR, sealed: "sd" })).status, 403, "only its maker");
  await call(env, dan, "/v1/lists/put", { id: L, add: [song(1)] });
  assert.equal((await call(env, dan, "/v1/lists/door", { id: L, door: DOOR, sealed: "sd" })).status, 200);
  assert.equal((await call(env, dan, "/v1/lists/get", { id: L })).door, "sd"); assert.equal((await call(env, mei, "/v1/lists/get", { id: L })).door, undefined);
  assert.ok(!JSON.stringify(env.DB.db.prepare("SELECT * FROM shared_doors").all()).includes(DOOR), "only a hash is kept");
  // Looked at first: its name still sealed, and not in it yet.
  const peek = await call(env, ola, "/v1/lists/peek", { id: L, door: DOOR });
  assert.deepEqual([peek.head, peek.songs, peek.people, peek.in], ["h", 1, 2, false]); assert.equal((await call(env, ola, "/v1/lists/get", { id: L })).status, 404);
  assert.equal((await call(env, ola, "/v1/lists/peek", { id: L, door: DOOR2 })).status, 404); assert.equal((await join(ola, DOOR2)).status, 404);
  env.rung.length = 0;
  assert.equal((await join(ola)).status, 200); assert.ok(env.rung.includes(dan.key)); assert.equal((await join(ola)).status, 200, "twice is once");
  const got = await call(env, ola, "/v1/lists/get", { id: L });
  assert.deepEqual(got.people.map((p) => p.state), ["in", "in", "in"]); assert.equal(got.people[2].card, "co");
  assert.deepEqual((await call(env, ola, "/v1/lists/mine")).lists.map((l) => [l.state, l.sealed, l.by]), [["in", "ks", ola.key]]);
  // Left, they may come back; taken out, the link is over for everyone.
  await call(env, ola, "/v1/lists/leave", { id: L }); assert.equal((await join(ola)).status, 200);
  await call(env, dan, "/v1/lists/out", { id: L, them: ola.key }); assert.equal((await join(ola)).status, 404); assert.equal((await call(env, dan, "/v1/lists/get", { id: L })).door, undefined);
  // A new one; the old isn't it. Then off.
  await call(env, dan, "/v1/lists/door", { id: L, door: DOOR2, sealed: "s2" }); assert.equal((await join(ola)).status, 404); assert.equal((await join(ola, DOOR2)).status, 200);
  const late = await person(); await call(env, dan, "/v1/lists/door", { id: L, door: null }); assert.equal((await join(late, DOOR2)).status, 404); assert.equal((await call(env, ola, "/v1/lists/get", { id: L })).status, 200, "those in it stay");
});

test("by a link too no more than so many come, all at once or not; one blocked doesn't, one asked is in", async () => {
  const { env, dan, mei, ola } = await shared();
  await call(env, dan, "/v1/lists/door", { id: L, door: DOOR, sealed: "sd" });
  const join = (who) => call(env, who, "/v1/lists/join", { id: L, door: DOOR, sealed: "ks", card: "c" });
  assert.equal((await join(mei)).status, 200); assert.deepEqual((await call(env, mei, "/v1/lists/mine")).lists.map((l) => [l.state, l.sealed]), [["in", "km"]]);
  env.DB.db.prepare("INSERT INTO friend_blocks VALUES (?, ?)").run(dan.key, ola.key); assert.equal((await join(ola)).status, 404);
  const many = await Promise.all(Array.from({ length: MOST_PEOPLE + 3 }, person)); const r = (await Promise.all(many.map(join))).map((a) => a.status);
  assert.equal(r.filter((s) => s === 200).length, MOST_PEOPLE - 2); assert.equal(r.filter((s) => s === 409).length, 5);
  await call(env, dan, "/v1/lists/leave", { id: L }); assert.equal(env.DB.db.prepare("SELECT COUNT(*) AS n FROM shared_doors").get().n, 0);
});
