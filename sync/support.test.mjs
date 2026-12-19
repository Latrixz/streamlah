// node --test support.test.mjs: tips through Buy Me a Coffee, against the real schema, in SQLite (node:sqlite), as D1 runs it.
import test from "node:test";
import assert from "node:assert/strict";
import { createHmac } from "node:crypto";
import { readFileSync } from "node:fs";
import { DatabaseSync } from "node:sqlite";
import worker from "./worker.js";
import { LIMITS } from "./friends.js";
import { codeIn, emailHash, CODE_ALPHABET } from "./support.js";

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
const SECRET = "bmc-test-secret";
const fresh = () => ({ DB: d1(), BMC_SECRET: SECRET });

const b64 = (b) => Buffer.from(b).toString("base64url");
async function person() {
  const seed = crypto.getRandomValues(new Uint8Array(32));
  const pkcs8 = Buffer.concat([Buffer.from("302e020100300506032b657004220420", "hex"), Buffer.from(seed)]);
  const priv = await crypto.subtle.importKey("pkcs8", pkcs8, { name: "Ed25519" }, true, ["sign"]);
  return { key: (await crypto.subtle.exportKey("jwk", priv)).x, priv };
}
const ORIGIN = "https://streamlah-sync.airroom.workers.dev";
async function call(env, who, path, fields = {}, { ip = "1.2.3.4" } = {}) {
  const text = JSON.stringify({ key: who.key, at: Date.now(), ...fields });
  const sig = b64(await crypto.subtle.sign({ name: "Ed25519" }, who.priv, new TextEncoder().encode(`streamlah-friends|${path}|${text}`)));
  const r = await worker.fetch(new Request(ORIGIN + path, { method: "POST", headers: { "x-app": "streamlah", "x-sig": sig, "cf-connecting-ip": ip }, body: text }), env);
  return { status: r.status, body: await r.json() };
}

let n = 0;
/** A webhook as Buy Me a Coffee sends one (v2). */
function event({ type = "donation.created", id = ++n, email = "fan@example.com", note = "", live = true, eventId = 1000 + n } = {}) {
  return { type, live_mode: live, attempt: 1, created: 1765000000, event_id: eventId, data: { id, amount: 5, currency: "USD", supporter_email: email, supporter_name: "Fan", support_note: note, support_coffees: 1, status: "succeeded" } };
}
async function hook(env, body, { sig, secret = SECRET } = {}) {
  const text = typeof body === "string" ? body : JSON.stringify(body);
  const headers = { "content-type": "application/json", "user-agent": "BMC-Webhooks" };
  const s = sig === undefined ? createHmac("sha256", secret).update(text).digest("hex") : sig;
  if (s !== null) headers["x-signature-sha256"] = s;
  const r = await worker.fetch(new Request(ORIGIN + "/v1/support/bmc", { method: "POST", headers, body: text }), env);
  return { status: r.status, body: await r.json() };
}
const tips = async (env, who) => (await call(env, who, "/v1/support/tips")).body.tips;

test("the webhook: only Buy Me a Coffee's, signed with the secret", async () => {
  const env = fresh();
  assert.equal((await hook(env, event())).status, 200);
  assert.equal((await hook(env, event(), { secret: "wrong" })).status, 401);
  assert.equal((await hook(env, event(), { sig: null })).status, 401);
  assert.equal((await hook(env, event(), { sig: "zz" })).status, 401);
  // Signed, then changed on the way.
  const text = JSON.stringify(event());
  const sig = createHmac("sha256", SECRET).update(text).digest("hex");
  assert.equal((await hook(env, text.replace("fan@", "eve@"), { sig })).status, 401);
  assert.equal((await hook(env, text, { sig: sig.toUpperCase() })).status, 200, "hex either way");
  assert.equal((await hook({ DB: env.DB }, event())).status, 503, "no secret set: nothing is taken");
  assert.equal((await hook(env, "not json")).status, 400);
  assert.equal(env.DB.db.prepare("SELECT COUNT(*) AS n FROM support_tips").get().n, 2);
  // Nothing of the email is kept but its hash.
  const row = env.DB.db.prepare("SELECT * FROM support_tips LIMIT 1").get();
  assert.equal(row.email_hash, await emailHash("fan@example.com"));
  assert.ok(!JSON.stringify(env.DB.db.prepare("SELECT * FROM support_tips").all()).includes("fan@"));
});

test("what counts: a tip, a membership; each once however often it comes", async () => {
  const env = fresh();
  const dan = await person();
  const e = event({ id: 77 });
  assert.equal((await hook(env, e)).body.counted, true);
  assert.equal((await hook(env, { ...e, attempt: 2 })).body.counted, false, "sent again");
  assert.equal((await hook(env, event({ type: "membership.started", id: 77 }))).body.counted, true, "another kind, its own");
  assert.equal((await hook(env, event({ type: "recurring_donation.started" }))).body.counted, true);
  for (const type of ["donation.refunded", "membership.cancelled", "extra_purchase.created", "nonsense"]) {
    const r = await hook(env, event({ type }));
    assert.deepEqual([r.status, r.body.counted], [200, false], String(type));
  }
  assert.equal((await hook(env, event({ live: false }))).body.counted, false, "Buy Me a Coffee's test");
  const { data, ...noData } = event();
  assert.equal((await hook(env, { ...noData, event_id: undefined })).status, 400, "nothing to know it again by");
  assert.deepEqual((await call(env, dan, "/v1/support/claim", { email: "fan@example.com" })).body, { tips: 3 });
});

test("a claim code: the same for the same key, and in a tip's message credits it at once", async () => {
  const env = fresh();
  const dan = await person(), mei = await person();
  const a = (await call(env, dan, "/v1/support/code")).body.code;
  assert.match(a, new RegExp(`^SL-[${CODE_ALPHABET}]{5}$`));
  assert.equal((await call(env, dan, "/v1/support/code")).body.code, a);
  assert.notEqual((await call(env, mei, "/v1/support/code")).body.code, a);
  assert.equal(codeIn(`Love the app! ${a.toLowerCase()}.`), a);
  assert.equal(codeIn(`code ${a.replace("-", " ")}`), a);
  assert.equal(codeIn(`X${a}`), null);
  assert.equal(codeIn(null), null);
  assert.equal(await tips(env, dan), 0);
  assert.equal((await hook(env, event({ note: `for my frame ${a}`, email: "dan@example.com" }))).body.credited, true);
  assert.equal(await tips(env, dan), 1);
  // A code nobody has: waits for a claim.
  assert.equal((await hook(env, event({ note: "SL-ZZZZZ", email: "x@example.com" }))).body.credited, false);
  // Dan's email now leads his next tips to him, without a code.
  await hook(env, event({ email: " DAN@example.com " }));
  assert.equal(await tips(env, dan), 2);
  assert.equal(await tips(env, mei), 0);
  // Codes made only so often from one address.
  for (let i = 0; i < LIMITS.tipcode[0] - 2; i++) assert.equal((await call(env, await person(), "/v1/support/code")).status, 200);
  assert.equal((await call(env, await person(), "/v1/support/code")).status, 429);
  assert.equal((await call(env, dan, "/v1/support/code")).body.code, a, "one already made is still given");
});

test("claiming by email: any case and spaces; none, someone else's, and one's own again", async () => {
  const env = fresh();
  const dan = await person(), mei = await person();
  await hook(env, event({ email: "Fan@Example.com" }));
  await hook(env, event({ email: "fan@example.com" }));
  assert.equal((await call(env, dan, "/v1/support/claim", { email: "nobody@example.com" })).status, 404);
  assert.equal((await call(env, dan, "/v1/support/claim", { email: "not an email" })).status, 400);
  assert.equal((await call(env, dan, "/v1/support/claim", {})).status, 400);
  assert.deepEqual((await call(env, dan, "/v1/support/claim", { email: "  FAN@example.COM " })).body, { tips: 2 });
  assert.equal((await call(env, mei, "/v1/support/claim", { email: "fan@example.com" })).status, 409);
  assert.deepEqual((await call(env, dan, "/v1/support/claim", { email: "fan@example.com" })).body, { tips: 2 }, "his already");
  assert.equal(await tips(env, mei), 0);
  // Only the key's owner: unsigned or forged.
  const r = await worker.fetch(new Request(ORIGIN + "/v1/support/tips", { method: "POST", headers: { "x-app": "streamlah" }, body: JSON.stringify({ key: dan.key, at: Date.now() }) }), env);
  assert.equal(r.status, 401);
  const text = JSON.stringify({ key: dan.key, at: Date.now(), email: "fan@example.com" });
  const sig = b64(await crypto.subtle.sign({ name: "Ed25519" }, mei.priv, new TextEncoder().encode(`streamlah-friends|/v1/support/claim|${text}`)));
  assert.equal((await worker.fetch(new Request(ORIGIN + "/v1/support/claim", { method: "POST", headers: { "x-app": "streamlah", "x-sig": sig }, body: text }), env)).status, 401);
});

test("emails can't be guessed: claims are limited for a key and from an address", async () => {
  const env = fresh();
  const dan = await person();
  for (let i = 0; i < LIMITS.tipclaim[0]; i++) assert.equal((await call(env, dan, "/v1/support/claim", { email: `g${i}@example.com` })).status, 404);
  const r = await call(env, dan, "/v1/support/claim", { email: "g@example.com" });
  assert.deepEqual([r.status, r.body.what], [429, "tipclaim"]);
  // Many keys from one address.
  let left = LIMITS.tipclaimip[0] - LIMITS.tipclaim[0];
  while (left-- > 0) assert.equal((await call(env, await person(), "/v1/support/claim", { email: "h@example.com" })).status, 404);
  const s = await call(env, await person(), "/v1/support/claim", { email: "h@example.com" });
  assert.deepEqual([s.status, s.body.what], [429, "tipclaimip"]);
  assert.equal((await call(env, await person(), "/v1/support/claim", { email: "h@example.com" }, { ip: "9.9.9.9" })).status, 404);
});

test("the team: who wears Founder and Moderator, for anyone to read; only the database sets it", async () => {
  const env = fresh();
  const get = async () => { const r = await worker.fetch(new Request("https://s/v1/support/team", { headers: { "x-app": "streamlah" } }), env); const o = await r.json(); delete o.now; return [r.status, o]; };
  assert.deepEqual(await get(), [200, { team: {}, given: {} }]);
  env.DB.db.prepare("INSERT INTO staff VALUES (?, ?, ?)").run("KEY_OWNER", "founder", 1);
  env.DB.db.prepare("INSERT INTO staff VALUES (?, ?, ?)").run("KEY_MOD", "moderator", 2);
  assert.throws(() => env.DB.db.prepare("INSERT INTO staff VALUES (?, ?, ?)").run("KEY_X", "admin", 3), "no other role");
  assert.deepEqual(await get(), [200, { team: { KEY_OWNER: "founder", KEY_MOD: "moderator" }, given: {} }]);
  const post = await worker.fetch(new Request("https://s/v1/support/team", { method: "POST", headers: { "x-app": "streamlah" }, body: "{}" }), env);
  assert.notEqual(post.status, 200, "nothing changes it from outside");
});

test("frames given by hand: each key's, in the order given, beside the team; only the database sets them", async () => {
  const env = fresh();
  const get = async () => (await (await worker.fetch(new Request("https://s/v1/support/team", { headers: { "x-app": "streamlah" } }), env)).json()).given;
  const give = (key, frame, at) => env.DB.db.prepare("INSERT OR IGNORE INTO given_frames VALUES (?, ?, ?)").run(key, frame, at);
  give("KEY_A", "sakura", 2); give("KEY_A", "christmas", 1); give("KEY_B", "sakura", 3); give("KEY_A", "sakura", 9);
  assert.deepEqual(await get(), { KEY_A: ["christmas", "sakura"], KEY_B: ["sakura"] });
  env.DB.db.prepare("DELETE FROM given_frames WHERE key = ?").run("KEY_B");
  assert.deepEqual(await get(), { KEY_A: ["christmas", "sakura"] });
});

test("the team's answer says the server's time, for apps to take a season by", async () => {
  const env = fresh(); const before = Date.now();
  const o = await (await worker.fetch(new Request("https://s/v1/support/team", { headers: { "x-app": "streamlah" } }), env)).json();
  assert.ok(o.now >= before && o.now <= Date.now());
});
