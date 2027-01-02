// node --test counts.test.mjs (in bot/): the website's counts, from the press to Monday's message
import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { DatabaseSync } from "node:sqlite";
import { onRequest, dayOf } from "../site/functions/count.js";
import { monday, summary, weekly, asked } from "./counts.js";

const T = (s) => Date.parse(s + "+08:00");
function world(ok = true) {
  const db = new DatabaseSync(":memory:"); db.exec(readFileSync(new URL("../site/counts.sql", import.meta.url), "utf8"));
  const kv = new Map(), sent = [];
  globalThis.fetch = async (u, o) => { sent.push(JSON.parse(o.body)); return new Response(JSON.stringify({ ok })); };
  const COUNTS = { prepare: (q) => ({ bind: (...a) => ({ run: async () => db.prepare(q).run(...a), all: async () => ({ results: db.prepare(q).all(...a) }) }) }) };
  const put = (day, what, came, n) => db.prepare("INSERT INTO counts VALUES (?,?,?,?)").run(day, what, came, n);
  return { db, kv, sent, put, env: { COUNTS, STREAMLAH_BOT_TOKEN: "t", STATE: { get: async (k) => kv.get(k) ?? null, put: async (k, v) => void kv.set(k, v), delete: async (k) => void kv.delete(k) } } };
}
const press = (env, body, headers = {}, host = "streamlah.pages.dev", method = "POST") => onRequest({ env, request: new Request(`https://${host}/count`, { method, headers: { origin: `https://${host}`, "user-agent": "Mozilla/5.0 Safari", ...headers }, ...(method === "POST" ? { body: typeof body === "string" ? body : JSON.stringify(body) } : {}) }) });
const rows = (w) => w.db.prepare("SELECT * FROM counts ORDER BY what").all().map((r) => ({ ...r }));

test("counts add up, with a day, a thing and a place alone", async () => {
  const w = world();
  for (let i = 0; i < 3; i++) assert.equal((await press(w.env, { what: "visit", from: "discord" })).status, 204);
  await press(w.env, { what: "android", from: "discord" });
  assert.equal((await press(w.env, { what: "android", from: "discord" }, { origin: "null", "sec-fetch-site": "same-origin" })).status, 204); // Safari
  const day = dayOf(Date.now());
  assert.deepEqual(rows(w), [{ day, what: "android", came: "discord", n: 2 }, { day, what: "visit", came: "discord", n: 3 }]);
  assert.equal(dayOf(Date.parse("2027-01-01T17:00:00Z")), "2027-01-02");
});
test("other words, other sites, previews, bots and who asks not to be tracked aren't counted", async () => {
  const w = world(), good = { what: "visit", from: "direct" };
  for (const bad of [{ what: "x'; DROP", from: "direct" }, { what: "visit", from: "evil" }, "null", "{", JSON.stringify(good) + " ".repeat(200)]) assert.equal((await press(w.env, bad)).status, 400);
  assert.equal((await press(w.env, good, { origin: "https://elsewhere.example" })).status, 403);
  assert.equal((await press(w.env, good, { origin: "null" })).status, 403); assert.equal((await press(w.env, good, { origin: "null", "sec-fetch-site": "cross-site" })).status, 403);
  assert.equal((await press(w.env, null, {}, undefined, "GET")).status, 405);
  await press(w.env, good, {}, "abc123.streamlah.pages.dev"); await press(w.env, good, { "sec-gpc": "1" }); await press(w.env, good, { dnt: "1" }); await press(w.env, good, { "user-agent": "Discordbot/2.0" });
  assert.deepEqual(rows(w), []);
});
test("a database that fails doesn't fail the page", async () => {
  assert.equal((await press({ COUNTS: { prepare() { throw new Error("down"); } } }, { what: "visit", from: "direct" })).status, 204);
});
test("a week is Monday to Sunday in Singapore", () => {
  const m = Date.parse("2027-01-04T00:00:00Z");
  assert.equal(monday(T("2027-01-04T00:00:00")), m); assert.equal(monday(T("2027-01-10T23:59:59")), m); assert.equal(monday(T("2027-01-03T23:59:59")), m - 7 * 86400e3);
});
test("Monday at nine, once, the week before", async () => {
  const w = world(); w.kv.set("numbersChat", "42");
  w.put("2026-12-27", "visit", "google", 100); w.put("2026-12-28", "visit", "discord", 1200); w.put("2027-01-03", "visit", "direct", 50); w.put("2027-01-04", "visit", "direct", 999);
  w.put("2027-01-02", "android", "discord", 30); w.put("2027-01-02", "tv", "discord", 12); w.put("2027-01-02", "film", "direct", 9); w.put("2027-01-02", "film-end", "direct", 4);
  await weekly(w.env, T("2027-01-04T08:59:00")); assert.equal(w.sent.length, 0);
  await weekly(w.env, T("2027-01-04T09:00:00")); await weekly(w.env, T("2027-01-04T09:20:00")); await weekly(w.env, T("2027-01-10T23:00:00"));
  assert.equal(w.sent.length, 1); const t = w.sent[0].text; assert.equal(w.sent[0].chat_id, "42");
  for (const s of ["28 Dec to 3 Jan", "1,250 (the week before: 100, +1150%)", "Discord 1,200 · typed, or not known 50", "pressed:</b> 42\nAndroid 30 · Android TV 12", "opened 9, watched to the end 4"]) assert.ok(t.includes(s), s + "\n" + t);
  await weekly(w.env, T("2027-01-11T09:00:00")); assert.equal(w.sent.length, 2);
});
test("one that didn't go is tried again; without a chat nothing goes", async () => {
  const w = world(false); await weekly(w.env, T("2027-01-04T10:00:00")); assert.equal(w.sent.length, 0);
  w.kv.set("numbersChat", "42"); await weekly(w.env, T("2027-01-04T10:00:00")); await weekly(w.env, T("2027-01-04T10:20:00")); assert.equal(w.sent.length, 2);
});
test("only the chat that had the code sees the numbers", async () => {
  const w = world(), code = "abcdefgh12345678", say = (id, text, type = "private") => asked(w.env, { chat: { id, type }, from: {}, text }, T("2027-01-01T12:00:00"));
  w.kv.set("numbersCode", code);
  assert.equal(await say(1, "/start"), false); assert.equal(await say(1, "/start numbers-wrongwrongwrong12"), false); assert.equal(await say(1, "/numbers"), false);
  assert.equal(await say(-5, `/start numbers-${code}`, "supergroup"), false); assert.equal(w.sent.length, 0);
  assert.equal(await say(42, `/start numbers-${code}`), true); assert.equal(w.sent.length, 2); assert.ok(w.sent.every((s) => s.chat_id === "42"));
  assert.equal(await say(7, `/start numbers-${code}`), false); assert.equal(await say(7, "/numbers"), false); assert.equal(await say(42, "/numbers", "group"), false);
  assert.equal(await say(42, "/numbers"), true); assert.match(w.sent[2].text, /so far/);
  await weekly(w.env, T("2027-01-01T12:20:00")); assert.equal(w.sent.length, 3); // the first Monday to come, not at once
  await weekly(w.env, T("2027-01-04T09:00:00")); assert.equal(w.sent.length, 4);
});
