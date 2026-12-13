// node --test friends.test.mjs: against the real schema, in SQLite (node:sqlite), as D1 runs it.
import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { DatabaseSync } from "node:sqlite";
import worker from "./worker.js";
import { handleProblem, cleanHandle, LIMITS, CODE_TTL, KEEP, HOLD, forgetFriends, KINDS, allowed, SLICES } from "./friends.js";
import { FriendWire } from "./wire.js";

/** D1's calls, over SQLite. */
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

const b64 = (b) => Buffer.from(b).toString("base64url");
/** A key, from a seed of 32 bytes (as the app keeps it), or a new one. */
async function person(seed = crypto.getRandomValues(new Uint8Array(32))) {
  const pkcs8 = Buffer.concat([Buffer.from("302e020100300506032b657004220420", "hex"), Buffer.from(seed)]);
  const priv = await crypto.subtle.importKey("pkcs8", pkcs8, { name: "Ed25519" }, true, ["sign"]);
  const jwk = await crypto.subtle.exportKey("jwk", priv);
  return { seed, key: jwk.x, priv };
}
const ORIGIN = "https://streamlah-sync.airroom.workers.dev";
async function call(env, who, path, fields = {}, { at = Date.now(), ip = "1.2.3.4", forge } = {}) {
  const text = JSON.stringify({ key: who.key, at, ...fields });
  const sig = b64(await crypto.subtle.sign({ name: "Ed25519" }, (forge ?? who).priv, new TextEncoder().encode(`streamlah-friends|${path}|${text}`)));
  const r = await worker.fetch(new Request(ORIGIN + path, { method: "POST", headers: { "x-app": "streamlah", "x-sig": sig, "cf-connecting-ip": ip }, body: text }), env);
  return { status: r.status, body: await r.json() };
}
async function get(env, path, ip = "1.2.3.4") {
  const r = await worker.fetch(new Request(ORIGIN + path, { headers: { "x-app": "streamlah", "cf-connecting-ip": ip } }), env);
  return { status: r.status, body: await r.json() };
}

test("handles: what may be one", () => {
  assert.equal(cleanHandle(" @Dan.K "), "dan.k");
  assert.equal(handleProblem("dan.k"), null);
  assert.equal(handleProblem("a_1"), null);
  assert.equal(handleProblem("ab"), "short");
  assert.equal(handleProblem("a".repeat(21)), "long");
  assert.equal(handleProblem("dan-k"), "letters");
  assert.equal(handleProblem("Dan"), "letters");
  assert.equal(handleProblem("dän"), "letters");
  assert.equal(handleProblem(".dan"), "dots");
  assert.equal(handleProblem("dan."), "dots");
  assert.equal(handleProblem("d..an"), "dots");
  for (const h of ["streamlah", "admin", "support", "mod", "s.t.r.e.a.m.l.a.h", "streamlah_tv", "the.streamlah", "ad_min"]) assert.equal(handleProblem(h), "reserved", h);
});

test("a key the app made from a seed signs as WebCrypto does (RFC 8032's first)", async () => {
  const p = await person(Buffer.from("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60", "hex"));
  assert.equal(Buffer.from(p.key, "base64url").toString("hex"), "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a");
  const sig = await crypto.subtle.sign({ name: "Ed25519" }, p.priv, new Uint8Array(0));
  assert.equal(Buffer.from(sig).toString("hex"), "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e065224901555fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b");
  // What FriendsTest signs with the same seed: the app and this server agree.
  const text = '{"key":"11qYAYKxCrfVS_7TyWQHOg7hcvPapiMlrwIaaPcHURo","at":1765000000000,"handle":"dan.k"}';
  const s = await crypto.subtle.sign({ name: "Ed25519" }, p.priv, new TextEncoder().encode(`streamlah-friends|/v1/friends/handle|${text}`));
  assert.equal(b64(s), "2jHrzYvz5wmXX11zxOJuPFMN8srCsQUF6j8657kuybNM_-C4XWMWxxqTfKd_9hUQn837C6GUSQjc5JiiumSACw");
});

test("a handle is claimed first come, changed, found, hidden and given up", async () => {
  const env = { DB: d1() };
  const dan = await person(), mei = await person();
  assert.equal((await get(env, "/v1/friends/handle/dan.k")).body.state, "free");
  const c = await call(env, dan, "/v1/friends/handle", { handle: "@Dan.K" });
  assert.equal(c.status, 200); assert.equal(c.body.handle, "dan.k");
  assert.equal((await call(env, mei, "/v1/friends/handle", { handle: "dan.k" })).status, 409);
  const found = await get(env, "/v1/friends/handle/DAN.K");
  assert.deepEqual([found.body.state, found.body.key], ["found", dan.key]);
  assert.equal((await get(env, "/v1/friends/handle/streamlah")).body.state, "bad");
  assert.equal((await call(env, mei, "/v1/friends/handle", { handle: "admin" })).status, 400);
  // Not to be added by handle: it is only taken.
  await call(env, dan, "/v1/friends/handle", { handle: "dan.k", findable: false });
  assert.deepEqual((await get(env, "/v1/friends/handle/dan.k")).body, { state: "taken", handle: "dan.k" });
  await call(env, dan, "/v1/friends/handle", { handle: "dan.k", findable: true });
  // Changed: the old one stays Dan's a while, and he keeps his "since".
  const since = c.body.since;
  const moved = await call(env, dan, "/v1/friends/handle", { handle: "danny" });
  assert.equal(moved.body.since, since);
  assert.equal((await get(env, "/v1/friends/handle/dan.k")).body.state, "taken");
  assert.equal((await call(env, mei, "/v1/friends/handle", { handle: "dan.k" })).status, 409);
  assert.equal((await call(env, dan, "/v1/friends/handle", { handle: "dan.k" })).status, 200, "his to take back");
  // After the hold, anyone's.
  await call(env, dan, "/v1/friends/handle", { handle: "danny" });
  const later = Date.now() + HOLD + 60_000;
  assert.equal((await call(env, mei, "/v1/friends/handle", { handle: "dan.k" }, { at: later })).status, 401, "the clock is checked: a request from the future is turned away");
  env.DB.db.prepare("UPDATE friend_handles SET released_at = ? WHERE handle = 'dan.k'").run(Date.now() - HOLD - 1);
  assert.equal((await call(env, mei, "/v1/friends/handle", { handle: "dan.k" })).status, 200);
  // Given up.
  await call(env, mei, "/v1/friends/handle", { handle: null });
  assert.equal((await get(env, "/v1/friends/handle/dan.k")).body.state, "taken");
});

test("changing a handle is limited; so is claiming many from one address", async () => {
  const env = { DB: d1() };
  const dan = await person();
  await call(env, dan, "/v1/friends/handle", { handle: "dan0" });
  for (let i = 1; i <= LIMITS.handle[0]; i++) assert.equal((await call(env, dan, "/v1/friends/handle", { handle: "dan" + i })).status, 200);
  const r = await call(env, dan, "/v1/friends/handle", { handle: "dan9" });
  assert.equal(r.status, 429); assert.equal(r.body.what, "handle");
  for (let i = 0; i < LIMITS.claim[0]; i++) assert.equal((await call(env, await person(), "/v1/friends/handle", { handle: "pp" + i }, { ip: "5.5.5.5" })).status, 200);
  assert.equal((await call(env, await person(), "/v1/friends/handle", { handle: "last1" }, { ip: "5.5.5.5" })).status, 429);
  assert.equal((await call(env, await person(), "/v1/friends/handle", { handle: "last2" }, { ip: "6.6.6.6" })).status, 200);
});

test("only the key's owner: unsigned, forged, old and wrong requests are turned away", async () => {
  const env = { DB: d1() };
  const dan = await person(), eve = await person();
  assert.equal((await call(env, dan, "/v1/friends/handle", { handle: "dan" }, { forge: eve })).status, 401);
  assert.equal((await call(env, dan, "/v1/friends/handle", { handle: "dan" }, { at: Date.now() - 11 * 60_000 })).status, 401);
  const r = await worker.fetch(new Request(ORIGIN + "/v1/friends/handle", { method: "POST", headers: { "x-app": "streamlah" }, body: JSON.stringify({ key: dan.key, at: Date.now(), handle: "dan" }) }), env);
  assert.equal(r.status, 401);
  // Signed for one place, sent to another.
  const text = JSON.stringify({ key: dan.key, at: Date.now() });
  const sig = b64(await crypto.subtle.sign({ name: "Ed25519" }, dan.priv, new TextEncoder().encode(`streamlah-friends|/v1/friends/code|${text}`)));
  const moved = await worker.fetch(new Request(ORIGIN + "/v1/friends/forget", { method: "POST", headers: { "x-app": "streamlah", "x-sig": sig }, body: text }), env);
  assert.equal(moved.status, 401);
  assert.equal((await call(env, { ...dan, key: "short" }, "/v1/friends/inbox")).status, 400);
});

test("a code of six digits finds its key for ten minutes; one at a time; tried only so often", async () => {
  const env = { DB: d1() };
  const dan = await person();
  await call(env, dan, "/v1/friends/handle", { handle: "dan.k" });
  const a = await call(env, dan, "/v1/friends/code");
  assert.match(a.body.code, /^\d{6}$/); assert.equal(a.body.expiresIn, CODE_TTL / 1000);
  const f = await get(env, "/v1/friends/code/" + a.body.code);
  assert.deepEqual([f.body.key, f.body.handle], [dan.key, "dan.k"]);
  const b = await call(env, dan, "/v1/friends/code");
  if (b.body.code !== a.body.code) assert.equal((await get(env, "/v1/friends/code/" + a.body.code)).status, 404, "the first is over");
  env.DB.db.prepare("UPDATE friend_codes SET expires_at = ?").run(Date.now() - 1);
  assert.equal((await get(env, "/v1/friends/code/" + b.body.code)).status, 404);
  for (let i = 0; i < LIMITS.code[0]; i++) await get(env, "/v1/friends/code/000000", "7.7.7.7");
  assert.equal((await get(env, "/v1/friends/code/000000", "7.7.7.7")).status, 429);
});

test("messages wait in the inbox until read; blocks; forgetting a profile", async () => {
  const env = { DB: d1() };
  const dan = await person(), mei = await person(), eve = await person();
  const sent = await call(env, dan, "/v1/friends/send", { to: mei.key, id: "m1aaaaaaaa", kind: "request", body: "sealed-bytes" });
  assert.equal(sent.status, 200);
  assert.equal((await call(env, dan, "/v1/friends/send", { to: mei.key, id: "m1aaaaaaaa", kind: "request", body: "again" })).status, 200, "the same id once");
  assert.equal((await call(env, dan, "/v1/friends/send", { to: mei.key, id: "m2aaaaaaaa", kind: "hello", body: "x" })).status, 400);
  // What the app sends: a page asked for and given ("profile"), and words between friends ("say"), too.
  assert.deepEqual([...KINDS], ["request", "accept", "cancel", "remove", "invite", "presence", "profile", "say"]);
  assert.equal((await call(env, dan, "/v1/friends/send", { to: dan.key, id: "m3aaaaaaaa", kind: "request", body: "x" })).status, 400);
  assert.equal((await call(env, dan, "/v1/friends/send", { to: mei.key, id: "m4aaaaaaaa", kind: "accept", body: "x".repeat(7000) })).status, 413);
  // Only Mei reads hers.
  assert.equal((await call(env, eve, "/v1/friends/inbox")).body.messages.length, 0);
  const box = (await call(env, mei, "/v1/friends/inbox")).body.messages;
  assert.equal(box.length, 1);
  assert.deepEqual({ ...box[0], at: 0 }, { id: "m1aaaaaaaa", from: dan.key, kind: "request", body: "sealed-bytes", at: 0 });
  // Eve can't take it away; Mei can.
  await call(env, eve, "/v1/friends/read", { ids: ["m1aaaaaaaa"] });
  assert.equal((await call(env, mei, "/v1/friends/inbox")).body.messages.length, 1);
  await call(env, mei, "/v1/friends/read", { ids: ["m1aaaaaaaa"] });
  assert.equal((await call(env, mei, "/v1/friends/inbox")).body.messages.length, 0);
  // Blocked: what Eve sent goes, and what she sends goes nowhere, without her knowing.
  await call(env, eve, "/v1/friends/send", { to: mei.key, id: "e1aaaaaaaa", kind: "request", body: "x" });
  await call(env, mei, "/v1/friends/block", { them: eve.key });
  assert.equal((await call(env, mei, "/v1/friends/inbox")).body.messages.length, 0);
  assert.equal((await call(env, eve, "/v1/friends/send", { to: mei.key, id: "e2aaaaaaaa", kind: "request", body: "x" })).status, 200);
  assert.equal((await call(env, mei, "/v1/friends/inbox")).body.messages.length, 0);
  await call(env, mei, "/v1/friends/block", { them: eve.key, blocked: false });
  await call(env, eve, "/v1/friends/send", { to: mei.key, id: "e3aaaaaaaa", kind: "request", body: "x" });
  assert.equal((await call(env, mei, "/v1/friends/inbox")).body.messages.length, 1);
  // Mei's profile taken away: nothing of hers stays.
  await call(env, mei, "/v1/friends/handle", { handle: "mei" });
  await call(env, mei, "/v1/friends/forget");
  for (const t of ["friend_handles", "friend_inbox", "friend_blocks", "friend_codes"]) assert.equal(env.DB.db.prepare(`SELECT COUNT(*) AS n FROM ${t} WHERE ${t === "friend_inbox" ? "to_key" : "key"} = ?`).get(mei.key).n, 0, t);
});

test("a key's wire: opened only by its owner, rung when a message comes for it", async () => {
  // The wires, as Cloudflare's namespace would hand them out: by the key's name; what each was asked.
  const asked = [];
  const WIRE = { idFromName: (n) => n, get: (id) => ({ fetch: async (r, init) => { const req = r instanceof Request ? r : new Request(r, init); asked.push([id, new URL(req.url).pathname, req.headers.get("upgrade")]); return new Response("{}", { status: 200 }); } }) };
  const env = { DB: d1(), WIRE };
  const dan = await person(), mei = await person(), eve = await person();
  async function wire(who, { as = who, at = Date.now(), upgrade = "websocket" } = {}) {
    const text = JSON.stringify({ key: who.key, at });
    const sig = b64(await crypto.subtle.sign({ name: "Ed25519" }, as.priv, new TextEncoder().encode(`streamlah-friends|/v1/friends/wire|${text}`)));
    const r = await worker.fetch(new Request(`${ORIGIN}/v1/friends/wire?b=${encodeURIComponent(text)}&s=${sig}`, { headers: upgrade ? { upgrade } : {} }), env);
    return r.status;
  }
  assert.equal(await wire(mei), 200); assert.deepEqual(asked.pop(), [mei.key, "/open", "websocket"]);
  // Not hers to open, too old, or not a WebSocket: turned away, and no wire is woken.
  assert.equal(await wire(mei, { as: eve }), 401);
  assert.equal(await wire(mei, { at: Date.now() - 11 * 60 * 1000 }), 401);
  assert.equal(await wire(mei, { upgrade: null }), 426);
  assert.equal(asked.length, 0);
  // A message for her rings hers; one that goes nowhere (blocked) rings nothing.
  await call(env, dan, "/v1/friends/send", { to: mei.key, id: "w1aaaaaaaa", kind: "presence", body: "x" });
  assert.deepEqual(asked.pop(), [mei.key, "/ring", null]);
  await call(env, mei, "/v1/friends/block", { them: eve.key });
  await call(env, eve, "/v1/friends/send", { to: mei.key, id: "w2aaaaaaaa", kind: "request", body: "x" });
  assert.equal(asked.length, 0);
  // Without wires (as before they were), sending still works.
  assert.equal((await call({ DB: env.DB }, dan, "/v1/friends/send", { to: mei.key, id: "w3aaaaaaaa", kind: "presence", body: "x" })).status, 200);
  // The wire itself: each open app hears "m", nothing more.
  const heard = [];
  const w = new FriendWire({ getWebSockets: () => [{ send: (t) => heard.push(t) }, { send: () => { throw new Error("gone"); } }], setWebSocketAutoResponse() {} }, {});
  const r = await w.fetch(new Request("https://wire/ring", { method: "POST" }));
  assert.deepEqual(await r.json(), { heard: 1 }); assert.deepEqual(heard, ["m"]);
});

test("friend requests are limited a day; the daily clean-up", async () => {
  const env = { DB: d1() };
  const dan = await person();
  for (let i = 0; i < LIMITS.request[0]; i++) assert.equal((await call(env, dan, "/v1/friends/send", { to: (await person()).key, id: "r" + String(i).padStart(9, "0"), kind: "request", body: "x" })).status, 200);
  assert.equal((await call(env, dan, "/v1/friends/send", { to: (await person()).key, id: "rlastaaaaa", kind: "request", body: "x" })).status, 429);
  const now = Date.now();
  env.DB.db.prepare("UPDATE friend_inbox SET at = ? WHERE id = 'r000000000'").run(now - KEEP - 1);
  await forgetFriends(env, now);
  assert.equal(env.DB.db.prepare("SELECT COUNT(*) AS n FROM friend_inbox").get().n, LIMITS.request[0] - 1);
});

test("limits count in a row a slice, and let go once their window has passed", async () => {
  const env = { DB: d1() };
  const [most, window] = LIMITS.send;
  const t0 = Math.floor(Date.now() / window) * window + 1000;
  for (let i = 0; i < most; i++) assert.equal(await allowed(env, "k", "send", t0 + i), true);
  assert.equal(await allowed(env, "k", "send", t0 + most), false);
  assert.equal(await allowed(env, "other", "send", t0 + most), true); // another key, its own count
  assert.equal(await allowed(env, "k", "mkcode", t0 + most), true); // another limit, its own count
  // One row for all of them, in one slice: a row each time was two rows written.
  assert.equal(env.DB.db.prepare("SELECT COUNT(*) AS n FROM friend_counts WHERE who = 'k' AND what = 'send'").get().n, 1);
  // Still full within the window; free once it, and the slice it began in, have passed.
  assert.equal(await allowed(env, "k", "send", t0 + window - 2000), false);
  assert.equal(await allowed(env, "k", "send", t0 + window + window / SLICES), true);
  // The clean-up takes counts older than any window.
  await forgetFriends(env, t0 + 32 * 24 * 3600 * 1000);
  assert.equal(env.DB.db.prepare("SELECT COUNT(*) AS n FROM friend_counts").get().n, 0);
});

test("the page a friend's QR code opens hands the code to the app", async () => {
  const r = await worker.fetch(new Request(ORIGIN + "/friend"), { DB: d1() });
  assert.equal(r.status, 200);
  const page = await r.text();
  assert.match(page, /streamlah:\/\/friend\?code=/);
  assert.match(page, /match\(\/\\d\/g\)/);
});
