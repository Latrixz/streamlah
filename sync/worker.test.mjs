// node --test worker.test.mjs
import test from "node:test";
import assert from "node:assert/strict";
import worker, { notApp, via } from "./worker.js";

const req = (headers) => new Request("https://x/v1/changes?since=0", { headers });
test("SkyStream Dev's apps are turned away, Streamlah's not", async () => {
  assert.equal(notApp(req({ "user-agent": "Dart/3.9 (dart:io)" })), true);
  assert.equal(notApp(req({ "user-agent": "okhttp/4.12.0" })), false);
  assert.equal(notApp(req({ "user-agent": "StreamLah/1 CFNetwork/3826 Darwin/25.0.0" })), false);
  assert.equal(notApp(req({})), false);
  assert.equal(notApp(req({ "user-agent": "Dart/3.9 (dart:io)", "x-app": "streamlah" })), false);
  const r = await worker.fetch(req({ "user-agent": "Dart/3.9 (dart:io)", authorization: "Bearer X" }), {});
  assert.equal(r.status, 403); assert.equal((await r.json()).error, "app");
});

test("which address a device came by", () => {
  assert.equal(via(new Request("https://streamlah-sync.airroom.workers.dev/v1/push")), "new");
  assert.equal(via(new Request("https://skystream-sync.airroom.workers.dev/v1/push")), "old");
});

test("a device's last_seen is written again only when stale, renamed or by another address", async () => {
  const { DatabaseSync } = await import("node:sqlite");
  const { readFileSync } = await import("node:fs");
  const { SEEN_EVERY } = await import("./worker.js");
  const db = new DatabaseSync(":memory:");
  db.exec(readFileSync(new URL("./schema.sql", import.meta.url), "utf8"));
  let writes = 0;
  const stmt = (sql, args = []) => ({
    bind: (...a) => stmt(sql, a),
    first: async () => db.prepare(sql).get(...args) ?? null,
    all: async () => ({ results: db.prepare(sql).all(...args) }),
    run: async () => { const r = db.prepare(sql).run(...args); if (/INTO devices/.test(sql)) writes += Number(r.changes); return { meta: { changes: Number(r.changes) } }; },
  });
  const env = { DB: { prepare: (sql) => stmt(sql), batch: async (list) => { for (const s of list) await s.run(); } } };
  const c = "ABCDEFGHJKMNPQRS2345";
  await worker.fetch(new Request("https://streamlah-sync.x/v1/spaces", { method: "POST", headers: { "x-app": "streamlah", authorization: `Bearer ${c}` } }), env);
  const pull = (name = "Phone", host = "streamlah-sync.x") => worker.fetch(new Request(`https://${host}/v1/changes?since=0`, { headers: { "x-app": "streamlah", authorization: `Bearer ${c}`, "x-device-id": "device-0001", "x-device-name": name } }), env);
  assert.equal((await pull()).status, 200); assert.equal(writes, 1);
  await pull(); await pull(); assert.equal(writes, 1);
  await pull("Tablet"); assert.equal(writes, 2);
  await pull("Tablet", "skystream-sync.x"); assert.equal(writes, 3);
  db.prepare("UPDATE devices SET last_seen = last_seen - ?").run(SEEN_EVERY + 1);
  await pull("Tablet", "skystream-sync.x"); assert.equal(writes, 4);
});

// A store in memory for whole calls: schema.sql in node's SQLite.
async function memoryEnv() {
  const { DatabaseSync } = await import("node:sqlite");
  const { readFileSync } = await import("node:fs");
  const db = new DatabaseSync(":memory:");
  db.exec(readFileSync(new URL("./schema.sql", import.meta.url), "utf8"));
  const stmt = (sql, args = []) => ({
    bind: (...a) => stmt(sql, a),
    first: async () => db.prepare(sql).get(...args) ?? null,
    all: async () => ({ results: db.prepare(sql).all(...args) }),
    run: async () => { const r = db.prepare(sql).run(...args); return { meta: { changes: Number(r.changes) } }; },
  });
  return { db, DB: { prepare: (sql) => stmt(sql), batch: async (list) => { for (const s of list) await s.run(); } } };
}
const code = "ABCDEFGHJKMNPQRS2345";
const call = (env, path, body) => worker.fetch(new Request(`https://streamlah-sync.x${path}`, { method: body ? "POST" : "GET", headers: { "x-app": "streamlah", authorization: `Bearer ${code}`, "content-type": "application/json" }, body: body ? JSON.stringify(body) : undefined }), env);

test("a planner's long order is kept; one too big is said to be skipped, not passed over in silence", async () => {
  const { MAX_DATA } = await import("./worker.js");
  const env = await memoryEnv(); console.log = () => {};
  await call(env, "/v1/spaces", {});
  // 672 titles' md5s, sealed: well over the 16 KB that was.
  const order = { v: "x".repeat(40 * 1024) };
  const r = await (await call(env, "/v1/push", { entries: [{ kind: "k", key: "SLN|p|c1", updatedAt: 5, deleted: false, data: order }] })).json();
  assert.deepEqual(r, { ok: true });
  const got = await (await call(env, "/v1/changes?since=0")).json();
  assert.equal(got.entries.length, 1); assert.equal(got.entries[0].data.v.length, 40 * 1024);
  const big = await (await call(env, "/v1/push", { entries: [{ kind: "k", key: "SLN|p|c2", updatedAt: 6, deleted: false, data: { v: "x".repeat(MAX_DATA) } }] })).json();
  assert.deepEqual(big.skipped, ["k|SLN|p|c2"]);
});

test("more than a page of changes: the next pull begins where the page ended, none skipped", async () => {
  const { PAGE } = await import("./worker.js");
  const env = await memoryEnv(); console.log = () => {};
  await call(env, "/v1/spaces", {});
  const n = PAGE + 700;
  for (let i = 0; i < n; i += 500) {
    const entries = [];
    for (let j = i; j < Math.min(n, i + 500); j++) entries.push({ kind: "k", key: `SLi|p|c|${j}`, updatedAt: 1, deleted: false, data: { v: String(j) } });
    await call(env, "/v1/push", { entries });
  }
  const seen = new Set(); let since = 0;
  for (let pages = 0; pages < 5; pages++) {
    const got = await (await call(env, `/v1/changes?since=${since}`)).json();
    got.entries.forEach((e) => seen.add(e.key)); since = got.seq;
    if (got.entries.length < PAGE) break;
  }
  assert.equal(seen.size, n);
});

test("a removed device stops syncing, whatever its version; the others go on; its code typed there lets it in again", async () => {
  const env = await memoryEnv(); console.log = () => {};
  const as = (device, path, body, method = body ? "POST" : "GET") => worker.fetch(new Request(`https://streamlah-sync.x${path}`, { method, headers: { "x-app": "streamlah", authorization: `Bearer ${code}`, "x-device-id": device, "x-device-name": device }, body: body ? JSON.stringify(body) : undefined }), env);
  const entry = (v, at) => ({ entries: [{ kind: "p", key: "main", updatedAt: at, deleted: false, data: { name: v } }] });
  const mine = "device-mine", theirs = "device-theirs";
  await as(mine, "/v1/spaces", {});
  await as(mine, "/v1/push", entry("Mine", 1)); await as(theirs, "/v1/changes?since=0");
  const list = async () => (await (await as(mine, "/v1/devices")).json()).devices.map((d) => d.id).sort();
  assert.deepEqual(await list(), [mine, theirs]);
  assert.equal((await as(mine, `/v1/devices/${theirs}`, null, "DELETE")).status, 200);
  assert.deepEqual(await list(), [mine]);
  const told = await as(theirs, "/v1/changes?since=1");
  assert.equal(told.status, 404); assert.equal((await told.json()).error, "removed");
  assert.equal((await as(theirs, "/v1/push", entry("Theirs", 9))).status, 404);
  assert.equal((await as(theirs, "/v1/devices")).status, 404);
  assert.equal((await as(theirs, `/v1/devices/${mine}`, null, "DELETE")).status, 404);
  assert.deepEqual(await list(), [mine], "it doesn't come back by asking");
  const kept = await (await as(mine, "/v1/changes?since=0")).json();
  assert.equal(kept.entries[0].data.name, "Mine", "nothing of its was taken");
  assert.equal((await as(mine, "/v1/push", entry("Mine too", 10))).status, 200);
  assert.equal((await as(theirs, "/v1/changes?since=0")).status, 200);
  assert.equal((await as(theirs, "/v1/push", entry("Theirs", 11))).status, 200);
  assert.deepEqual(await list(), [mine, theirs]);
});
