// node --test bot/title.test.mjs
import test from "node:test";
import assert from "node:assert/strict";
import { asked, make, show, assetLinks, MADE_MOST } from "./title.js";

const kv = () => { const m = new Map(); return { m, get: async (k) => m.get(k) ?? null, put: async (k, v) => void m.set(k, v), delete: async (k) => void m.delete(k) }; };
const req = (body, ip = "1.2.3.4") => new Request("https://x/title", { method: "POST", body: typeof body === "string" ? body : JSON.stringify(body), headers: { "cf-connecting-ip": ip } });
const drama = { name: "Queen of Tears", year: 2024, type: "AsianDrama", poster: "https://i.example/q.jpg", url: "https://k.example/Drama/9", source: "Kisskh", repo: "https://raw.githubusercontent.com/x/y/main/repo.json", plugin: "Kisskh" };

test("what the app sends is held to what may be kept", () => {
  assert.deepEqual(asked({ ...drama, extra: 1 }), { v: 1, name: "Queen of Tears", year: 2024, type: "AsianDrama", poster: drama.poster, url: drama.url, source: "Kisskh", repo: drama.repo, plugin: "Kisskh" });
  assert.equal(asked({}).error, "title"); assert.equal(asked(null).error, "title");
  const bad = asked({ ...drama, type: "constructor", year: "2024", poster: "javascript:x", repo: "https://me:pw@x.example/r.json" });
  assert.deepEqual(bad, { v: 1, name: "Queen of Tears", url: drama.url, source: "Kisskh" });
  for (const url of ["file:///etc/passwd", "content://x", "magnet:?x", "C:\\x.mkv"]) assert.equal(asked({ ...drama, url }).url, undefined);
  assert.equal(asked({ ...drama, url: undefined }).repo, undefined);
  const film = asked({ name: "Dune", type: "Movie", url: "movie|tmdb:1", source: "Cinemeta", byId: true, imdb: "tt1160419" });
  assert.equal(film.byId, true); assert.equal(film.imdb, "tt1160419");
});

test("a title is kept under a code, the same one each time; its page and its json", async () => {
  const env = { STATE: kv() };
  const a = await make(env, req(drama)); assert.equal(a.status, 200); assert.match(a.body.code, /^[A-HJ-NP-Z2-9]{6}$/);
  assert.equal(a.body.link, `https://streamlah-assistant.airroom.workers.dev/title/${a.body.code}`);
  assert.equal((await make(env, req(drama))).body.code, a.body.code);
  const o = await (await show(env, a.body.code.toLowerCase() + ".json")).json(); assert.equal(o.code, a.body.code); assert.equal(o.plugin, "Kisskh");
  const h = await (await show(env, a.body.code)).text();
  assert.ok(h.includes(`og:title" content="Queen of Tears (2024)"`)); assert.ok(h.includes(`og:image" content="https://i.example/q.jpg"`)); assert.ok(h.includes(`streamlah://title?code=${a.body.code}`));
  assert.equal((await show(env, "ABC234")).status, 404); assert.equal((await show(env, "x.json")).status, 404);
});

test("nothing sent is written into the page as HTML", async () => {
  const env = { STATE: kv() };
  const { body } = await make(env, req({ ...drama, name: `A "b" <script>x</script>`, poster: `https://i.example/a.jpg?"onerror="x`, source: "<img src=x>" }));
  const h = await (await show(env, body.code)).text();
  assert.ok(!h.includes("<script>")); assert.ok(!h.includes(`"onerror="`)); assert.ok(!h.includes("<img src=x>"));
});

test("held back: too many from one address, too much at once", async () => {
  const env = { STATE: kv() };
  for (let i = 0; i < MADE_MOST; i++) assert.equal((await make(env, req({ name: `T ${i}` }))).status, 200);
  assert.equal((await make(env, req({ name: "One more" }))).status, 429); assert.equal((await make(env, req({ name: "One more" }, "5.6.7.8"))).status, 200);
  assert.equal((await make(env, req("x".repeat(9000)))).status, 413); assert.equal((await make(env, req("{"))).status, 400);
});

test("Android is told the app may open the links", () => { const [a] = assetLinks(); assert.equal(a.target.package_name, "com.streamlah.app"); assert.match(a.target.sha256_cert_fingerprints[0], /^([0-9A-F]{2}:){31}[0-9A-F]{2}$/); });
