// The sync server on this computer, over SQLite in memory: node local.mjs [port]. For the app's own tests (SharedListsTest),
// which talk to it as it is; no wires, and nothing of it is kept.
import { createServer } from "node:http";
import { readFileSync } from "node:fs";
import { DatabaseSync } from "node:sqlite";
import worker from "./worker.js";

const db = new DatabaseSync(":memory:");
db.exec(readFileSync(new URL("./schema.sql", import.meta.url), "utf8"));
const stmt = (sql, args = []) => ({
  bind: (...a) => stmt(sql, a),
  first: async () => db.prepare(sql).get(...args) ?? null,
  all: async () => ({ results: db.prepare(sql).all(...args) }),
  run: async () => { const r = db.prepare(sql).run(...args); return { meta: { changes: Number(r.changes) } }; },
});
const env = { DB: { prepare: (sql) => stmt(sql), batch: async (list) => { for (const s of list) await s.run(); } } };

const server = createServer(async (req, res) => {
  const parts = []; for await (const p of req) parts.push(p);
  const body = Buffer.concat(parts);
  try {
    const r = await worker.fetch(new Request("http://127.0.0.1" + req.url, { method: req.method, headers: req.headers, body: body.length ? body : undefined }), env, { waitUntil() {} });
    res.writeHead(r.status, Object.fromEntries(r.headers)); res.end(Buffer.from(await r.arrayBuffer()));
  } catch (e) { console.error(e); res.writeHead(500); res.end(); }
});
server.listen(Number(process.argv[2] || 0), "127.0.0.1", () => console.log("http://127.0.0.1:" + server.address().port));
