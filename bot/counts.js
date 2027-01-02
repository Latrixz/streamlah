/**
 * The website's numbers, for the owner alone: on Monday from 9:00 in Singapore, the week before, in a private Telegram chat; /numbers there gives this week's.
 * They are read from the site's database (COUNTS, site/counts.sql), which has only a day, a thing, where people came from and how many.
 * Whose chat it is: the one that opened t.me/<the bot>?start=numbers-<code> with the code kept in KV ("numbersCode"), which works once.
 */
import { tg } from "./telegram.js";
const DAY = 86400e3, SG = 8 * 3600e3;
const NAMES = { android: "Android", tv: "Android TV", iphone: "iPhone", mac: "Mac", windows: "Windows", linux: "Linux" };
const PLACES = { discord: "Discord", telegram: "Telegram", google: "Google", reddit: "Reddit", github: "GitHub", youtube: "YouTube", x: "X", facebook: "Facebook", tiktok: "TikTok", search: "other search engines", other: "other sites", direct: "typed, or not known" };
const day = (t) => new Date(t).toISOString().slice(0, 10);
const said = (d) => { const [, m, n] = d.split("-"); return `${+n} ${["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"][m - 1]}`; };
const num = (n) => n.toLocaleString("en-US");

/** Monday of the week [now] is in, in Singapore, as midnight of that date. */
export function monday(now) { const t = Math.floor((now + SG) / DAY) * DAY; return t - ((new Date(t).getUTCDay() + 6) % 7) * DAY; }

async function read(env, from, to) {
  const { results } = await env.COUNTS.prepare("SELECT what, came, SUM(n) AS n FROM counts WHERE day >= ? AND day <= ? GROUP BY what, came").bind(day(from), day(to)).all();
  const by = {}, came = {};
  for (const r of results) { by[r.what] = (by[r.what] || 0) + r.n; if (r.what === "visit") came[r.came] = (came[r.came] || 0) + r.n; }
  return { by, came };
}
const list = (o, names) => Object.entries(o).filter(([k, n]) => names[k] && n).sort((a, b) => b[1] - a[1]).map(([k, n]) => `${names[k]} ${num(n)}`).join(" · ");

/** The week from [start]; [now] when it isn't over. */
export async function summary(env, start, now = 0) {
  const end = start + 6 * DAY, [w, b] = await Promise.all([read(env, start, end), read(env, start - 7 * DAY, start - DAY)]);
  const v = w.by.visit || 0, was = b.by.visit || 0, got = Object.keys(NAMES).reduce((s, k) => s + (w.by[k] || 0), 0);
  const lines = [`📊 <b>Streamlah's website</b>, ${now ? `this week so far (from ${said(day(start))})` : `${said(day(start))} to ${said(day(end))}`}`, ""];
  lines.push(`<b>Visits:</b> ${num(v)}${was ? now ? ` (all of last week: ${num(was)})` : ` (the week before: ${num(was)}, ${v >= was ? "+" : "−"}${Math.round(Math.abs(v - was) / was * 100)}%)` : ""}`);
  if (v) lines.push(`From: ${list(w.came, PLACES)}`);
  lines.push("", `<b>Download buttons pressed:</b> ${num(got)}`);
  if (got) lines.push(list(w.by, NAMES));
  lines.push("", `<b>Film:</b> opened ${num(w.by.film || 0)}, watched to the end ${num(w.by["film-end"] || 0)}`);
  return lines.join("\n");
}
const send = (env, chat, text) => tg(env, "sendMessage", { chat_id: chat, text, parse_mode: "HTML" });

/** Monday's message, once; one that didn't go is tried again at the next run. */
export async function weekly(env, now = Date.now()) {
  const start = monday(now), key = day(start);
  if (now + SG < start + 9 * 3600e3) return null;
  const chat = await env.STATE.get("numbersChat");
  if (!chat || (await env.STATE.get("numbersSent") || "") >= key) return null;
  const r = await send(env, chat, await summary(env, start - 7 * DAY));
  if (r.ok) await env.STATE.put("numbersSent", key);
  return { ok: !!r.ok, week: key };
}

/** A private message about the numbers, answered; false for any other, and for anybody else's. */
export async function asked(env, m, now = Date.now()) {
  if (m?.chat?.type !== "private" || m.from?.is_bot) return false;
  const text = (m.text || "").trim(), id = String(m.chat.id), code = /^\/start numbers-(\w{16,})$/.exec(text)?.[1];
  if (code) {
    if (code !== await env.STATE.get("numbersCode")) return false;
    await env.STATE.delete("numbersCode"); await env.STATE.put("numbersChat", id);
    await env.STATE.put("numbersSent", day(monday(now)));
    await send(env, id, "✅ The website's numbers come to this chat every Monday at 9:00 in the morning. Send /numbers for this week's so far.");
    await send(env, id, await summary(env, monday(now), now));
    return true;
  }
  if (!/^\/numbers\b/i.test(text) || id !== await env.STATE.get("numbersChat")) return false;
  await send(env, id, await summary(env, monday(now), now));
  return true;
}
