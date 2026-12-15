// node --test bot/announce.test.mjs
import test from "node:test";
import assert from "node:assert/strict";
import { announce, CRON_WAIT_MS } from "./worker.js";

const kv = (m = new Map()) => ({ m, get: async (k) => m.get(k) ?? null, put: async (k, v) => void m.set(k, v), delete: async (k) => void m.delete(k) });
const at = Date.parse("2026-12-13T21:54:32Z");
const rel = { tag_name: "v1.1.0", html_url: "https://github.com/Latrixz/streamlah/releases/tag/v1.1.0", body: "**New**\n- **A:** b", assets: [], published_at: "2026-12-13T21:54:32Z" };

// GitHub answers with the release; Telegram's messages are counted, each taking a moment as a real post does.
function world() {
  const sent = [];
  globalThis.fetch = async (u) => {
    u = String(u);
    if (u.includes("api.github.com")) return new Response(JSON.stringify(rel));
    if (u.includes("api.telegram.org")) { if (u.endsWith("/sendMessage")) sent.push(u); await new Promise((r) => setTimeout(r, 20)); return new Response(JSON.stringify({ ok: true, result: {} })); }
    return new Response("{}", { status: 404 });
  };
  return { sent, env: { STATE: kv(new Map([["lastTag", "v1.0.0"]])), STREAMLAH_BOT_TOKEN: "t" } };
}

test("the cron leaves a release just out to /announce", async () => {
  const { sent, env } = world();
  const r = await announce(env, { cron: true, now: at + 6 * 60 * 1000 });
  assert.match(r.skipped, /left to \/announce/);
  assert.equal(sent.length, 0);
  assert.equal(await env.STATE.get("lastTag"), "v1.0.0");
});

test("an /announce while the cron is still posting doesn't post it again (as 1.1.0 was posted twice)", async () => {
  const { sent, env } = world();
  const cron = announce(env, { cron: true, now: at + CRON_WAIT_MS + 1 });
  await new Promise((r) => setTimeout(r, 10));
  const r = await announce(env, { now: at + CRON_WAIT_MS + 1 });
  await cron;
  assert.match(r.skipped, /already announced/);
  assert.equal(sent.length, 1);
  assert.equal(await env.STATE.get("lastTag"), "v1.1.0");
});

test("the cron posts one nobody announced, once it has waited", async () => {
  const { sent, env } = world();
  await announce(env, { cron: true, now: at + CRON_WAIT_MS + 1 });
  await announce(env, { cron: true, now: at + 2 * CRON_WAIT_MS });
  assert.equal(sent.length, 1);
});

test("nothing sent gives the claim back, for the next run", async () => {
  const { env } = world();
  const real = globalThis.fetch;
  globalThis.fetch = async (u) => (String(u).includes("api.telegram.org") ? new Response(JSON.stringify({ ok: false })) : real(u));
  const r = await announce(env, { now: at });
  assert.equal(r.ok, false);
  assert.equal(await env.STATE.get("lastTag"), "v1.0.0");
});

test("?only=tidy takes away the second post of a release on Discord and keeps the first pinned", async () => {
  const card = { contents: ["**StreamLah 1.1.0** is out\nmore", "part 2"] };
  const me = { id: "9" }, other = { id: "5" };
  const msgs = [ // newest first, as Discord gives them
    { id: "108", author: other, content: "nice!" },
    { id: "107", author: me, content: "part 2" },
    { id: "106", author: me, content: "**StreamLah 1.1.0** is out\nmore" },
    { id: "105", author: me, content: "part 2" },
    { id: "104", author: me, content: "**StreamLah 1.1.0** is out\nmore" },
    { id: "103", author: me, content: "**StreamLah 1.0.0** is out" },
  ];
  const gone = [], pinned = [];
  globalThis.fetch = async (u, o = {}) => {
    u = String(u);
    if (u.endsWith("/messages?limit=50")) return new Response(JSON.stringify(msgs));
    if (o.method === "DELETE") { gone.push(u.split("/").pop()); return new Response(null, { status: 204 }); }
    if (o.method === "PUT") { pinned.push(u.split("/").pop()); return new Response(null, { status: 204 }); }
    return new Response("{}", { status: 404 });
  };
  const { tidyDiscord } = await import("./worker.js");
  const r = await tidyDiscord({ STREAMLAH_DISCORD_BOT_TOKEN: "b", STREAMLAH_DISCORD_CHANNEL: "1" }, card);
  assert.deepEqual(gone.sort(), ["106", "107"]);
  assert.deepEqual(pinned, ["104"]);
  assert.equal(r.removed, 2);
});

test("read from GitHub's pages (its API turned away), the notes come whole: Discord's post lists New once, and Fixed", async () => {
  const notes = "<p>StreamLah 9.9: things. It offers the update by itself.</p>\n<p><strong>New</strong></p>\n<ul>\n<li><strong>A:</strong> does <code>a</code></li>\n<li><strong>B:</strong> b</li>\n</ul>\n<p><strong>Fixed</strong></p>\n<ul>\n<li><strong>C</strong> works</li>\n</ul>\n<p><strong>Privacy:</strong> none <a href=\"https://x.example/p\">here</a>.</p>";
  const esc = (x) => x.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;");
  const page = "https://github.com/Latrixz/streamlah/releases/tag/v9.9.0";
  globalThis.fetch = async (u) => {
    u = String(u);
    if (u.includes("api.github.com")) return new Response("{}", { status: 403 });
    if (u.endsWith("/releases/latest")) return new Response(null, { status: 302, headers: { location: page } });
    if (u.endsWith("/releases.atom")) return new Response(`<feed><entry><updated>2026-12-13T21:54:32Z</updated><link rel="alternate" type="text/html" href="${page}"/><content type="html">${esc(notes)}</content></entry></feed>`);
    return new Response("");
  };
  const { latest } = await import("./telegram.js");
  const { post } = await import("./worker.js");
  const rel = await latest();
  assert.equal(rel.published_at, "2026-12-13T21:54:32Z");
  assert.match(rel.body, /^StreamLah 9\.9: things\./);
  assert.match(rel.body, /\*\*New\*\*\n- \*\*A:\*\* does `a`\n- \*\*B:\*\* b\n\n\*\*Fixed\*\*\n- \*\*C\*\* works/);
  const text = post(rel, null).join("\n");
  assert.equal(text.match(/\*\*A:\*\*/g).length, 1);
  assert.match(text, /🔧 \*\*Fixed\*\*/);
  assert.match(text.split("\n")[2], /^StreamLah 9\.9: things\./);
});
