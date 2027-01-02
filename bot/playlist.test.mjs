// node --test bot/playlist.test.mjs
import test from "node:test";
import assert from "node:assert/strict";
import { make, show, fill, MADE_MOST, SEALED_MOST } from "./playlist.js";

const kv = () => { const m = new Map(); return { m, get: async (k) => m.get(k) ?? null, put: async (k, v) => void m.set(k, v) }; };
const post = (body, ip = "1.1.1.1") => new Request("https://x/playlist", { method: "POST", body: typeof body === "string" ? body : JSON.stringify(body), headers: { "cf-connecting-ip": ip } });
const SEALED = "ab+/".repeat(30) + "==", KEY = "k".repeat(43);

/** The page's own script, run with what is after the link's #: where its button goes, or null where it is hidden. */
async function opens(r, hash) {
  const html = await r.text(), open = {}, cut = {};
  new Function("location", "document", "addEventListener", /<script>(.*)<\/script>/s.exec(html)[1])({ hash }, { getElementById: (id) => (id === "open" ? open : cut) }, () => {});
  return open.hidden ? null : open.href;
}

test("a copy is kept sealed, read again, and its page opens the app with the key that stayed in the browser", async () => {
  const env = { STATE: kv() }, { status, body } = await make(env, post({ sealed: SEALED }));
  assert.equal(status, 200); assert.match(body.code, /^[A-HJ-NP-Z2-9]{6}$/);
  assert.deepEqual(await (await show(env, body.code + ".json")).json(), { sealed: SEALED });
  assert.equal(await opens(await show(env, body.code.toLowerCase()), "#" + KEY), `streamlah://playlist?code=${body.code}&k=${KEY}`);
  for (const bad of ["", "#short", `#${KEY}"onclick=`]) assert.equal(await opens(await show(env, body.code), bad), null, bad);
  assert.equal((await show(env, "ZZZZZZ.json")).status, 404); assert.equal((await show(env, "<script>")).status, 404);
});
test("nothing but a sealed text, not too long, and only so many an hour", async () => {
  const env = { STATE: kv() };
  for (const bad of ["", "{}", { sealed: 5 }, { sealed: "<script>alert(1)</script>".repeat(5) }]) assert.equal((await make(env, post(bad))).status, 400);
  assert.equal((await make(env, post({ sealed: "a".repeat(SEALED_MOST + 200) }))).status, 413); assert.equal(env.STATE.m.size, 0);
  for (let i = 0; i < MADE_MOST; i++) assert.equal((await make(env, post({ sealed: SEALED + i }))).status, 200);
  assert.equal((await make(env, post({ sealed: SEALED }))).status, 429); assert.equal((await make(env, post({ sealed: SEALED }, "2.2.2.2"))).status, 200);
});
test("the invite's page opens the app with the whole of it", async () => {
  const it = `plabc12345.${KEY}.${"d".repeat(22)}`;
  assert.equal(await opens(fill(), "#" + it), "streamlah://fill?code=" + it); assert.equal(await opens(fill(), "#plabc12345." + KEY), null);
});
