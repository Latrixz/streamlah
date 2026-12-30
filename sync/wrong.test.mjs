// node --test wrong.test.mjs: reports of wrong films, against the real schema, in SQLite (node:sqlite), as D1 runs it.
import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { DatabaseSync } from "node:sqlite";
import worker from "./worker.js";
import { wrong, forgetWrong, ENOUGH, KEEP, PER_ADDRESS } from "./wrong.js";

function d1() {
  const db = new DatabaseSync(":memory:");
  db.exec(readFileSync(new URL("./schema.sql", import.meta.url), "utf8"));
  const stmt = (sql, args = []) => ({
    bind: (...a) => stmt(sql, a),
    first: async () => db.prepare(sql).get(...args) ?? null,
    all: async () => ({ results: db.prepare(sql).all(...args) }),
    run: async () => db.prepare(sql).run(...args),
  });
  return { db, prepare: (sql) => stmt(sql), batch: async (list) => { for (const s of list) await s.run(); } };
}
const U = "https://streamlah-sync.airroom.workers.dev/v1/wrong";
const dev = (n) => String(n).padStart(32, "0"), CODE = "a".repeat(32);
const post = (body, ip, path = "", app = "streamlah") => new Request(U + path, { method: "POST", headers: { "x-app": app, "cf-connecting-ip": ip }, body: JSON.stringify(body) });
const tell = (env, n, more = {}, ip = `10.0.0.${n}`, now) => wrong(post({ shelf: "ab", code: CODE, device: dev(n), say: 1, ...more }, ip), env, now);
const codes = async (env, shelf = "ab", now) => (await (await wrong(new Request(`${U}?shelf=${shelf}`, { headers: { "x-app": "streamlah" } }), env, now)).json()).codes;

test("three devices are enough, two aren't, and one counts once", async () => {
  const env = { DB: d1() };
  for (let i = 1; i < ENOUGH; i++) { await tell(env, i); await tell(env, i); }
  assert.deepEqual(await codes(env), []);
  await tell(env, ENOUGH);
  assert.deepEqual(await codes(env), [CODE]);
  assert.deepEqual(await codes(env, "ac"), []);
});

test("one who says it's the right film weighs against, and what is taken back is gone", async () => {
  const env = { DB: d1() };
  for (let i = 1; i <= 3; i++) await tell(env, i);
  await tell(env, 4, { say: -1 });
  assert.deepEqual(await codes(env), []);
  await tell(env, 4, { say: 0 });
  assert.deepEqual(await codes(env), [CODE]);
  assert.equal((await wrong(post({ device: dev(1) }, "10.0.0.1", "/back"), env)).status, 200);
  assert.deepEqual(await codes(env), []);
  assert.equal(env.DB.db.prepare("SELECT COUNT(*) AS n FROM wrong").get().n, 2);
});

test("one address can't pass for three devices, nor send without end", async () => {
  const env = { DB: d1() };
  for (let i = 1; i <= 5; i++) assert.equal((await tell(env, i, {}, "9.9.9.9")).status, 200);
  assert.deepEqual(await codes(env), []);
  for (let i = 1; i < PER_ADDRESS; i++) assert.equal((await tell(env, 1, { code: i.toString(16).padStart(32, "0") }, "9.9.9.9")).status, 200);
  assert.equal((await tell(env, 1, { code: "f".repeat(32) }, "9.9.9.9")).status, 429);
  // Taking back still goes through.
  assert.equal((await tell(env, 1, { say: 0 }, "9.9.9.9")).status, 200);
});

test("reports go after half a year, who sent after a day, and neither address nor device is kept", async () => {
  const env = { DB: d1() }, now = Date.now();
  for (let i = 1; i <= 3; i++) await tell(env, i, {}, undefined, now - KEEP - 1000);
  assert.deepEqual(await codes(env, "ab", now), []);
  const kept = JSON.stringify([env.DB.db.prepare("SELECT * FROM wrong").all(), env.DB.db.prepare("SELECT * FROM wrong_sends").all()]);
  assert.ok(!kept.includes("10.0.0.1") && !kept.includes(dev(1)));
  await forgetWrong(env, now);
  assert.equal(env.DB.db.prepare("SELECT COUNT(*) AS n FROM wrong").get().n, 0);
  assert.equal(env.DB.db.prepare("SELECT COUNT(*) AS n FROM wrong_sends").get().n, 0);
});

test("only Streamlah's, and only what is whole", async () => {
  const env = { DB: d1() };
  assert.equal((await wrong(post({}, "1.1.1.1", "", "other"), env)).status, 403);
  for (const bad of [{ shelf: "zz" }, { code: "x" }, { device: "me" }, { say: 2 }, { say: "1" }]) assert.equal((await tell(env, 1, bad)).status, 400);
  assert.equal((await wrong(new Request(U, { headers: { "x-app": "streamlah" } }), env)).status, 400);
  // By the worker's own way in.
  assert.equal((await worker.fetch(new Request(`${U}?shelf=ab`, { headers: { "x-app": "streamlah" } }), env)).status, 200);
  assert.equal((await worker.fetch(post({ device: dev(1) }, "1.1.1.1", "/back"), env)).status, 200);
});
