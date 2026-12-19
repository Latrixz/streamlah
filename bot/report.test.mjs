// node --test bot/report.test.mjs
import test from "node:test";
import assert from "node:assert/strict";
import { siteOf, line, held, card, tagOf, report } from "./report.js";

const kv = () => { const m = new Map(); return { m, get: async (k) => m.get(k) ?? null, put: async (k, v) => void m.set(k, v), delete: async (k) => void m.delete(k) }; };
const sent = (o) => JSON.stringify({
  format: 1, site: "https://user:pw@Archive.org/details/feature_films?token=abc#x", madeAt: "2026-12-18 16:00", appVersion: "1.3.0",
  stages: { "The site opens": "Done", Search: "None: None found", Rows: "None: None on its first page", Episodes: "None", Video: "None: Not caught out of sight: it may want a press", Extra: "dropped" },
  result: { source: "false", rows: "0", secret: "dropped" },
  fingerprint: { systems: ["Next.js"], forms: ["GET /search q"], paths: ["/details/{id}", "/x?session=abcdef"], requestPaths: ["/advancedsearch.php?q=1&rows=50", "/cdn/video.m3u8", "/api/" + "a".repeat(40)] },
  ...o,
});
const req = (body, ip = "1.2.3.4") => new Request("https://x/website-report", { method: "POST", body, headers: { "cf-connecting-ip": ip } });

test("the site's address loses its user, query and fragment; only http(s)", () => {
  assert.deepEqual(siteOf("https://user:pw@Archive.org/details/x?token=1#y"), { host: "archive.org", address: "https://archive.org/details/x" });
  assert.equal(siteOf("javascript:alert(1)"), null);
  assert.equal(siteOf("https://localhost/"), null);
  assert.equal(siteOf("https://a.example/").address, "https://a.example");
});

test("fingerprint lines lose query values, secrets and video addresses", () => {
  assert.equal(line("/search?q=frieren&page=2"), "/search?q={redacted}&page={redacted}");
  assert.equal(line("/cdn/a.m3u8"), null);
  assert.equal(line("/api/" + "x".repeat(40)), null);
});

test("only the report's own shape is kept", () => {
  const r = held(sent());
  assert.equal(r.site, "https://archive.org/details/feature_films"); assert.equal(r.host, "archive.org");
  assert.deepEqual(Object.keys(r.stages), ["The site opens", "Search", "Rows", "Episodes", "Video"]);
  assert.deepEqual(r.result, { source: "false", rows: "0" });
  assert.deepEqual(r.fingerprint.requestPaths, ["/advancedsearch.php?q={redacted}&rows={redacted}"]);
  assert.deepEqual(r.fingerprint.paths, ["/details/{id}", "/x?session={redacted}"]);
  assert.equal(held("x".repeat(20_000)).error, "big");
  assert.equal(held("{}").error, "site"); assert.equal(held("[]").error, "shape");
  // As the app writes it: no format (1, its default) and no empty lists.
  const { format, fingerprint, ...bare } = JSON.parse(sent()); assert.equal(held(JSON.stringify(bare)).site, "https://archive.org/details/feature_films");
  assert.equal(held(sent({ format: 2 })).error, "shape");
  assert.equal(held(sent({ site: "ftp://a.example" })).error, "site");
});

test("the card shows each step, mentions nobody, and never links the site", () => {
  const c = card(held(sent()), new Date(0));
  const e = c.embeds[0];
  assert.equal(e.title, "🌐 archive.org couldn't be read");
  assert.match(e.description, /^`https:\/\/archive.org\/details\/feature_films`/);
  assert.match(e.description, /✅ \*\*The site opens\*\*/);
  assert.match(e.description, /❌ \*\*Search\*\* · None found/);
  assert.deepEqual(c.allowed_mentions, { parse: [] });
  assert.equal(card(held(sent({ result: { source: "false", wall: "true" } }))).embeds[0].title, "🧱 archive.org checks for robots");
  assert.equal(held(sent({ stages: { Search: "None: @everyone see https://spam.example" } })).stages.Search, "None: everyone see");
});

test("a forum's tag: a websites one, else a bug one only where the forum asks for a tag", () => {
  assert.deepEqual(tagOf({ available_tags: [{ id: "1", name: "Bug" }, { id: "2", name: "Website" }] }), ["2"]);
  assert.deepEqual(tagOf({ available_tags: [{ id: "1", name: "Bug" }] }), []);
  assert.deepEqual(tagOf({ flags: 16, available_tags: [{ id: "9", name: "Idea" }, { id: "1", name: "Bug" }] }), ["1"]);
});

test("a site's first report is a post of its own, the next a reply in it; held back when too many", async (t) => {
  const calls = []; const real = globalThis.fetch;
  globalThis.fetch = async (u, init = {}) => {
    u = String(u); calls.push({ u, method: init.method || "GET", body: init.body });
    if (u.endsWith("/channels/forum")) return Response.json({ id: "forum", type: 15, flags: 0, available_tags: [{ id: "w", name: "Website" }] });
    if (u.endsWith("/channels/forum/threads")) return Response.json({ id: "thread1" });
    if (u.endsWith("/channels/thread1/messages")) return Response.json({ id: "m2" });
    return new Response("?", { status: 500 });
  };
  t.after(() => { globalThis.fetch = real; });
  const env = { STATE: kv(), STREAMLAH_DISCORD_BOT_TOKEN: "t", STREAMLAH_DISCORD_BUGS: "forum" };

  const a = await report(env, req(sent()));
  assert.deepEqual(a, { status: 200, body: { ok: true, thread: "thread1" } });
  const post = calls.find((c) => c.u.endsWith("/threads"));
  const payload = JSON.parse(post.body.get("payload_json"));
  assert.equal(payload.name, "🌐 archive.org"); assert.deepEqual(payload.applied_tags, ["w"]);
  assert.equal(payload.message.attachments[0].filename, "website-report-archive.org.json");
  const file = JSON.parse(await post.body.get("files[0]").text());
  assert.equal(file.site, "https://archive.org/details/feature_films"); assert.equal(file.host, undefined);

  // The same site again at once: held back.
  assert.equal((await report(env, req(sent()))).body.error, "soon");
  // Later: a reply in its post.
  env.STATE.m.delete("wr:site:archive.org");
  assert.equal((await report(env, req(sent()))).body.thread, "thread1");
  assert.ok(calls.some((c) => c.u.endsWith("/channels/thread1/messages") && c.method === "POST"));

  // One address, five an hour.
  for (let i = 0; i < 3; i++) assert.equal((await report(env, req(sent({ site: `https://s${i}.example/` })))).status, 200);
  assert.equal((await report(env, req(sent({ site: "https://s9.example/" })))).body.error, "many");
  assert.equal((await report(env, req(sent({ site: "https://s9.example/" }), "5.6.7.8"))).status, 200);
});

test("a post taken away: the next report makes a new one", async (t) => {
  const real = globalThis.fetch;
  globalThis.fetch = async (u) => {
    u = String(u);
    if (u.endsWith("/channels/gone/messages")) return new Response("Unknown Channel", { status: 404 });
    if (u.endsWith("/channels/forum")) return Response.json({ id: "forum", type: 15 });
    if (u.endsWith("/channels/forum/threads")) return Response.json({ id: "fresh" });
    return new Response("?", { status: 500 });
  };
  t.after(() => { globalThis.fetch = real; });
  const env = { STATE: kv(), STREAMLAH_DISCORD_BOT_TOKEN: "t", STREAMLAH_DISCORD_BUGS: "forum" };
  await env.STATE.put("wr:thread:forum:archive.org", "gone");
  assert.equal((await report(env, req(sent()))).body.thread, "fresh");
  assert.equal(await env.STATE.get("wr:thread:forum:archive.org"), "fresh");
});

test("in a text channel: a message, a thread started on it, the next report in that thread", async (t) => {
  const calls = []; const real = globalThis.fetch;
  globalThis.fetch = async (u, init = {}) => {
    u = String(u); calls.push({ u, method: init.method || "GET", body: init.body });
    if (u.endsWith("/channels/web")) return Response.json({ id: "web", type: 0 });
    if (u.endsWith("/channels/web/messages")) return Response.json({ id: "m1" });
    if (u.endsWith("/channels/web/messages/m1/threads")) return Response.json({ id: "t1" });
    if (u.endsWith("/channels/t1/messages")) return Response.json({ id: "m2" });
    return new Response("?", { status: 500 });
  };
  t.after(() => { globalThis.fetch = real; });
  const env = { STATE: kv(), STREAMLAH_DISCORD_BOT_TOKEN: "t", STREAMLAH_DISCORD_BUGS: "forum", STREAMLAH_DISCORD_WEBSITES: "web" };
  assert.deepEqual((await report(env, req(sent()))).body, { ok: true, thread: "t1" });
  assert.equal(JSON.parse(calls.find((c) => c.u.endsWith("/m1/threads")).body).name, "🌐 archive.org");
  assert.ok(!calls.some((c) => c.u.includes("/channels/forum")));
  env.STATE.m.delete("wr:site:archive.org");
  assert.equal((await report(env, req(sent()))).body.thread, "t1");
  assert.ok(calls.some((c) => c.u.endsWith("/channels/t1/messages") && c.method === "POST"));
});
