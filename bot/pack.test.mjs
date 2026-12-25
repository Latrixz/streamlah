// node --test bot/pack.test.mjs
import test from "node:test";
import assert from "node:assert/strict";
import { asked, make, show, codeFor, says, MADE_MOST } from "./pack.js";

const kv = () => { const m = new Map(); return { m, get: async (k) => m.get(k) ?? null, put: async (k, v) => void m.set(k, v), delete: async (k) => void m.delete(k) }; };
const req = (body, ip = "1.2.3.4") => new Request("https://x/pack", { method: "POST", body: typeof body === "string" ? body : JSON.stringify(body), headers: { "cf-connecting-ip": ip } });
const set = {
  name: "Mark's <b>set</b>",
  lists: [{ url: "https://raw.githubusercontent.com/x/y/main/repo.json", name: "Asian", kind: "CloudStream", plugins: [{ id: "Kisskh", name: "Kisskh" }] },
    { url: "javascript:alert(1)", name: "bad" }, { url: "https://k.example/index.min.json", name: "Aidoku list", kind: "Weird", plugins: [] }],
  addons: [{ url: "https://v3-cinemeta.strem.io/manifest.json", name: "Cinemeta" }],
  music: [{ url: "https://m.example/list.json", name: "Tunes", plugins: [{ id: "a", name: "A" }] }],
  live: [{ url: "file:///etc/passwd", name: "no" }],
};
const site = { url: "https://cinezo.example/", name: "Cinezo", site: { search: "https://cinezo.example/search?q={q}", works: true, rendered: "yes", popups: true, kind: "Movie", icon: "javascript:x",
  rows: [{ name: "Films", url: "https://cinezo.example/movies", choices: [{ name: "Action", url: "https://cinezo.example/genre/action" }, { name: "x", url: "data:x" }] }, { name: "bad", url: "javascript:alert(1)" }], extra: "no" } };

test("only addresses are kept, names are plain and kinds known", () => {
  const p = asked(set);
  assert.equal(p.lists.length, 2);
  assert.equal(p.lists[1].kind, "CloudStream");
  assert.equal(asked({ lists: [{ url: "https://github.com/x/UMA/releases/latest/download/uma.jar", name: "UMA", kind: "Kotatsu", plugins: [] }] }).lists[0].kind, "Kotatsu");
  assert.equal(p.name, "Mark's bset/b");
  assert.equal(p.live.length, 0);
  assert.equal(asked({ lists: [{ url: "ftp://x" }] }).error, "empty");
  assert.equal(asked(null).error, "pack");
});

test("a set is kept under a code; the same set gives the same code; its page and its json", async () => {
  const env = { STATE: kv() };
  const a = await make(env, req(set));
  assert.equal(a.status, 200); assert.match(a.body.code, /^[A-HJ-NP-Z2-9]{6}$/);
  assert.equal(a.body.link, `https://streamlah-assistant.airroom.workers.dev/pack/${a.body.code}`);
  const b = await make(env, req(set));
  assert.equal(b.body.code, a.body.code);
  const j = await show(env, a.body.code.toLowerCase() + ".json");
  assert.equal(j.status, 200);
  const o = await j.json();
  assert.equal(o.code, a.body.code); assert.equal(o.lists[0].plugins[0].id, "Kisskh");
  const h = await (await show(env, a.body.code)).text();
  assert.match(h, /streamlah:\/\/pack\?code=/); assert.match(h, /Kisskh/); assert.doesNotMatch(h, /<b>set/);
  assert.equal((await show(env, "ZZZZZZ")).status, 404);
  assert.equal((await show(env, "nope")).status, 404);
});

test("another set at the same code is never overwritten", async () => {
  const env = { STATE: kv() };
  const text = JSON.stringify(asked(set));
  env.STATE.m.set(`pack:${await codeFor(text)}`, "{\"other\":1}");
  const a = await make(env, req(set));
  assert.equal(a.status, 200); assert.notEqual(a.body.code, await codeFor(text));
});

test("one address makes at most so many an hour; too large and not JSON are refused", async () => {
  const env = { STATE: kv() };
  for (let i = 0; i < MADE_MOST; i++) assert.equal((await make(env, req({ ...set, name: "n" + i }))).status, 200);
  assert.equal((await make(env, req({ ...set, name: "over" }))).body.error, "many");
  assert.equal((await make(env, req({ ...set, name: "n0" }))).status, 200, "one already made is given again");
  assert.equal((await make(env, req("x".repeat(100 * 1024), "5.5.5.5"))).body.error, "large");
  assert.equal((await make(env, req("{", "5.5.5.5"))).body.error, "pack");
});

test("what a set has, in a few words", () => {
  assert.equal(says(asked(set)), "3 lists, 2 extensions, 1 Stremio add-on");
});

test("a website goes with what was found of it, held to web addresses", async () => {
  const p = asked({ websites: [site, { url: "file:///x", name: "no" }, { url: "https://plain.example", name: "Plain" }] });
  assert.equal(p.websites.length, 2);
  const w = p.websites[0].site;
  assert.deepEqual(w, { rows: [{ name: "Films", url: "https://cinezo.example/movies", choices: [{ name: "Action", url: "https://cinezo.example/genre/action" }] }],
    search: "https://cinezo.example/search?q={q}", works: true, kind: "Movie" });
  assert.equal(p.websites[1].site, undefined);
  assert.equal(says(p), "2 websites");
  const env = { STATE: kv() };
  const a = await make(env, req({ websites: [site] }));
  assert.equal(a.status, 200);
  assert.match(await (await show(env, a.body.code)).text(), /Cinezo/);
  assert.equal((await (await show(env, a.body.code + ".json")).json()).websites[0].site.search, "https://cinezo.example/search?q={q}");
});

test("settings go in a set: known parts, plain values and no addresses; alone too; where sources were put", async () => {
  const p = asked({ name: "Mine", settings: { colours: { room: "Navy", accent: "Pink", theme: null, themes: [{ id: "t", name: "Sakura", base: 1, accent: 2 }], evil: "https://x.example/a" }, player: { a: 1 }, controls: { step: 10, playerBars: { top: ["back"], v: 1 } }, language: "ta" },
    placed: { "Kisskh/Kisskh": ["Shorts", "Nope", "Shorts"], x: "Shorts" } });
  assert.deepEqual(p.settings, { colours: { room: "Navy", accent: "Pink", theme: null, themes: [{ id: "t", name: "Sakura", base: 1, accent: 2 }] }, controls: { step: 10, playerBars: { top: ["back"], v: 1 } } });
  assert.deepEqual(p.placed, { "Kisskh/Kisskh": ["Shorts"] });
  assert.equal(says(p), "2 kinds of settings");
  assert.equal(asked({ settings: { nope: { a: 1 } } }).error, "empty");
  assert.equal(asked({ settings: { colours: { themes: Array.from({ length: 200 }, () => ({ name: "x".repeat(80), id: "y".repeat(80) })) } } }).error, "empty", "too big");
  assert.equal("settings" in asked(set), false, "a set of extensions alone is as it was, and keeps its code");
  const env = { STATE: kv() }; const a = await make(env, req({ settings: { colours: { room: "Navy" } } }));
  assert.equal(a.status, 200);
  assert.match(await (await show(env, a.body.code)).text(), /<h2>Settings<\/h2><ul><li>Theme<\/li>/);
});
