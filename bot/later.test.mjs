// node --test bot/later.test.mjs
import test from "node:test";
import assert from "node:assert/strict";
import { keep, due, waiting, forget } from "./later.js";

const kv = (m = new Map()) => ({ get: async (k) => m.get(k) ?? null, put: async (k, v) => void m.set(k, v), delete: async (k) => void m.delete(k) });
const at = "2027-01-01T00:00:00+08:00", T = Date.parse(at);
const form = (text = "Happy new year & <hi>") => { const f = new FormData(); f.append("text", text); f.append("file0", new Blob([new Uint8Array([1, 2, 3])], { type: "image/png" }), "a.png"); return f; };
function world(answer = () => new Response(JSON.stringify({ ok: true, id: "9", result: { message_id: 7 } }))) {
  const sent = [];
  globalThis.fetch = async (u, o) => { const to = String(u).includes("telegram") ? "telegram" : "discord"; sent.push({ to, u: String(u), body: o.body }); return answer(to, sent.length); };
  return { sent, env: { STATE: kv(), STREAMLAH_BOT_TOKEN: "t", STREAMLAH_DISCORD_BOT_TOKEN: "d" } };
}

test("waits for its time, then goes to both once", async () => {
  const { sent, env } = world();
  assert.equal((await keep(env, at, "123", form(), T - 1000)).status, 200);
  await due(env, "@c", T - 1); assert.equal(sent.length, 0);
  await due(env, "@c", T); await due(env, "@c", T + 1200e3);
  assert.deepEqual(sent.map((s) => s.to).sort(), ["discord", "telegram"]);
  const t = sent.find((s) => s.to === "telegram").body, d = sent.find((s) => s.to === "discord");
  assert.equal(t.get("caption"), "Happy new year & <hi>"); assert.equal(t.get("chat_id"), "@c"); assert.equal(t.get("photo").size, 3);
  assert.match(d.u, /channels\/123\/messages$/); assert.equal(d.body.get("files[0]").size, 3);
  const w = await waiting(env); assert.equal(w.waiting, null); assert.ok(w.last.results.telegram.ok && w.last.results.discord.ok);
});
test("only the refused one is tried again, three times at most", async () => {
  const { sent, env } = world((to) => to === "discord" ? new Response("{}", { status: 500 }) : new Response(JSON.stringify({ ok: true, result: {} })));
  await keep(env, at, "123", form(), T - 1);
  for (let i = 0; i < 5; i++) await due(env, "@c", T + i * 1200e3);
  assert.deepEqual([sent.filter((s) => s.to === "telegram").length, sent.filter((s) => s.to === "discord").length], [1, 3]);
});
test("one whose answer never came isn't sent twice", async () => {
  const { sent, env } = world(() => { throw new Error("lost"); });
  await keep(env, at, "123", form(), T - 1); await due(env, "@c", T); await due(env, "@c", T + 1200e3);
  assert.equal(sent.length, 2);
});
test("called off, past times and long texts", async () => {
  const { sent, env } = world();
  await keep(env, at, "123", form(), T - 1); await forget(env); await due(env, "@c", T); assert.equal(sent.length, 0);
  assert.equal((await keep(env, at, "123", form(), T + 1)).status, 400);
  assert.equal((await keep(env, at, "123", form("x".repeat(1025)), T - 1)).status, 400);
});
