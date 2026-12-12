// node --test worker.test.mjs
import test from "node:test";
import assert from "node:assert/strict";
import worker, { notApp, via } from "./worker.js";

const req = (headers) => new Request("https://x/v1/changes?since=0", { headers });
test("SkyStream Dev's apps are turned away, StreamLah's not", async () => {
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
