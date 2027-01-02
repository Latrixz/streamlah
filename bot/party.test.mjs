// node --test bot/party.test.mjs
import test from "node:test";
import assert from "node:assert/strict";
import { plain, asked, card, party, channel, page } from "./party.js";

const kv = () => { const m = new Map(); return { m, get: async (k) => m.get(k) ?? null, put: async (k, v) => void m.set(k, v), delete: async (k) => void m.delete(k) }; };
const req = (body, ip = "1.2.3.4") => new Request("https://x/party", { method: "POST", body: JSON.stringify(body), headers: { "cf-connecting-ip": ip } });

test("words lose mentions, links and Markdown, and are cut", () => {
  assert.equal(plain("@everyone **free** [nitro](https://evil.example) discord.gg/abc <@123>", 80), "everyone free nitro 123");
  assert.equal(plain("a\nb\u202ec", 10), "a b c");
  assert.equal([...plain("x".repeat(200), 32)].length, 32);
});

test("what the app sends is held to what may be posted", () => {
  assert.deepEqual(asked({ code: "abc 10O" }).error, "code");
  const a = asked({ code: "q6q-dh4", name: "", title: "Frieren", episode: "E3", poster: "https://evil.example/x.png" });
  assert.equal(a.code, "Q6QDH4"); assert.equal(a.name, "Someone"); assert.equal(a.poster, null);
  assert.equal(asked({ code: "Q6QDH4", poster: "https://image.tmdb.org/t/p/w342/a.jpg" }).poster, "https://image.tmdb.org/t/p/w342/a.jpg");
});

test("the card says who, what and the code, mentions nobody and links the party", () => {
  const c = card(asked({ code: "Q6QDH4", name: "Mark", title: "Frieren", episode: "E3" }));
  assert.equal(c.embeds[0].title, "🍿 Mark is watching Frieren · E3");
  assert.match(c.embeds[0].description, /Q6Q DH4/);
  assert.deepEqual(c.allowed_mentions, { parse: [] });
  assert.equal(c.components[0].components[0].url, "https://streamlah-assistant.airroom.workers.dev/party/Q6QDH4");
  assert.equal(card(asked({ code: "Q6QDH4", name: "Mark" })).embeds[0].title, "🍿 Mark started a watch party");
});

test("posts once per room, finds the channel by name, and holds back", async (t) => {
  const posted = []; const real = globalThis.fetch;
  globalThis.fetch = async (u, init) => {
    u = String(u);
    if (u.endsWith("/users/@me/guilds")) return Response.json([{ id: "g" }]);
    if (u.endsWith("/guilds/g/channels")) return Response.json([{ id: "voice", type: 2, name: "watch-party" }, { id: "gen", type: 0, name: "general" }, { id: "wp", type: 0, name: "🍿│watch-party" }]);
    if (u.includes("/channels/wp/messages")) { posted.push(JSON.parse(init.body)); return Response.json({ id: "m" }); }
    return new Response("?", { status: 500 });
  };
  t.after(() => { globalThis.fetch = real; });
  const env = { STATE: kv(), STREAMLAH_DISCORD_BOT_TOKEN: "t" };
  const there = async (c) => (c === "Q6QDH4" || c === "ABCDEF" ? 200 : 404);
  assert.deepEqual((await party(env, req({ code: "Q6QDH4", name: "Mark" }), there)).body, { ok: true });
  assert.equal(posted.length, 1); assert.equal(await env.STATE.get("partyChannel"), "wp");
  assert.deepEqual((await party(env, req({ code: "Q6QDH4", name: "Mark" }), there)).body, { error: "soon" });
  assert.deepEqual((await party(env, req({ code: "ZZZZZZ", name: "Mark" }), there)).body, { error: "gone" });
  assert.deepEqual((await party(env, req({ code: "nope" }), there)).body, { error: "code" });
  env.STATE.m.set("party:ip:9.9.9.9", "4");
  assert.deepEqual((await party(env, req({ code: "ABCDEF" }, "9.9.9.9"), there)).body, { error: "many" });
  assert.equal(posted.length, 1);
  assert.equal(await channel({ STATE: kv(), STREAMLAH_DISCORD_PARTY: "set" }), "set");
});

test("a party's page opens the app in it, and takes only a code", () => {
  const h = page("q6q-dh4");
  assert.match(h, /href="streamlah:\/\/party\?code=Q6QDH4"/); assert.match(h, /Q6Q DH4/); assert.match(h, /og:title/);
  assert.equal(page("<script>"), null); assert.equal(page("ABC10O"), null);
});

test("the room is asked through the party worker's binding", async () => {
  const asked = [];
  const env = { STATE: kv(), PARTY: { fetch: async (u) => { asked.push(String(u)); return new Response("{}", { status: 404 }); } } };
  assert.deepEqual((await party(env, req({ code: "Q6QDH4" }))).body, { error: "gone" });
  assert.deepEqual(asked, ["https://streamlah-party.airroom.workers.dev/v1/rooms/Q6QDH4"]);
});

test("an invite to listen together says so, and a watch party's is as it was", () => {
  assert.match(page("K7M2QX", true), /Listen together/);
  assert.doesNotMatch(page("K7M2QX", true), /watch party/i);
  assert.match(page("K7M2QX"), /Watch party/);
});

test("a room for listening together has its own card and channel, and only such a room", async (t) => {
  const posted = []; const real = globalThis.fetch; t.after(() => { globalThis.fetch = real; });
  globalThis.fetch = async (u, init) => { posted.push([String(u), JSON.parse(init.body)]); return Response.json({ id: "m" }); };
  const asks = []; const env = { STATE: kv(), STREAMLAH_DISCORD_BOT_TOKEN: "t", STREAMLAH_DISCORD_PARTY: "films", STREAMLAH_DISCORD_LISTEN: "songs",
    PARTY: { fetch: async (u) => { asks.push(String(u)); return Response.json({ kind: String(u).includes("Q6QDH4") ? "music" : "watch" }); } } };
  assert.deepEqual((await party(env, req({ code: "Q6QDH4", name: "Mark", title: "Kopi at Dawn", artist: "@everyone", poster: "https://image.tmdb.org/a.jpg", music: true }))).body, { ok: true });
  assert.match(asks[0], /\?kinds=1$/); assert.match(posted[0][0], /\/channels\/songs\/messages$/);
  const c = posted[0][1]; assert.equal(c.embeds[0].title, "🎧 Mark is listening to Kopi at Dawn · everyone"); assert.equal(c.embeds[0].thumbnail, undefined);
  assert.match(c.components[0].components[0].url, /\/party\/Q6QDH4\?listen$/); assert.deepEqual(c.allowed_mentions, { parse: [] });
  assert.deepEqual((await party(env, req({ code: "ABCDEF", name: "Mark", music: true }))).body, { error: "gone" });
  assert.equal(card(asked({ code: "Q6QDH4", name: "Mark", music: true })).embeds[0].title, "🎧 Mark is listening to music");
  assert.equal(posted.length, 1);
});
