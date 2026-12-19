/**
 * Website reports: POST /website-report from the app, sent only when the person presses Send report, puts what
 * StreamLah found on a website that couldn't be read in #website-discovery-failure (STREAMLAH_DISCORD_WEBSITES, else
 * #bug-reports): one post for each site and a reply there for each report after it, the report attached as JSON for
 * reproducing it. In a forum, a post of its own; in a text channel, a message with a thread started on it.
 *
 * Anyone can send (the app carries no secret), so what comes is held short: at most 16 KB, the app's report shape
 * only (anything else dropped), the site's address without its query, user or fragment, words without mentions,
 * links or Markdown, anything that looks like a key, token or video address dropped; one address at most 5 times
 * an hour, one site at most once in 10 minutes. Nothing of the person or their device is asked for or posted.
 * The bot (STREAMLAH_DISCORD_BOT_TOKEN) needs to post, start threads and reply in them there, and attach files.
 */
import { REPO } from "./telegram.js";
import { plain } from "./party.js";

const API = "https://discord.com/api/v10";
export const MOST_BYTES = 16_000;
export const ADDRESS_MOST = 5; // an hour
export const SITE_EVERY = 600; // s
const STEPS = ["The site opens", "Search", "Rows", "Episodes", "Video"];
const RESULTS = ["source", "rendered", "search", "rows", "episodes", "kind", "wall"];
const LISTS = ["systems", "forms", "paths", "requestPaths"];
/** Words that look like a secret, or an address of a video itself. */
const SECRET = /[A-Za-z0-9+/_=-]{32,}|(token|auth|session|cookie|signature|password|secret|apikey|api_key)=[^&\s{]/i;
const MEDIA = /\.(m3u8|mp4|mpd|m4s|ts|mkv|webm)(\b|$)/i;

/** An address as it may be shown: http(s) only, no user, query or fragment; null for anything else. */
export function siteOf(s) {
  let u; try { u = new URL(String(s ?? "")); } catch { return null; }
  if (u.protocol !== "https:" && u.protocol !== "http:") return null;
  const host = u.hostname.toLowerCase();
  if (!/^[a-z0-9.-]+$/.test(host) || !host.includes(".")) return null;
  const path = decodeURI(u.pathname).replace(/[^\p{L}\p{N}/._~%-]/gu, "").slice(0, 120);
  return { host, address: `${u.protocol}//${host}${path === "/" ? "" : path}` };
}

/** A line of the fingerprint as it may be kept: no query values, nothing secret or playable, at most 200 characters. */
export function line(s) {
  const t = String(s ?? "").replace(/[\u0000-\u001f\u007f]/g, " ").replace(/([?&][^=&\s]+)=[^&\s]*/g, "$1={redacted}").trim();
  if (!t || SECRET.test(t) || MEDIA.test(t)) return null;
  return t.slice(0, 200);
}

/** What the app sent, held to what may be posted; or the reason it can't be. */
export function held(text) {
  if (typeof text !== "string" || text.length > MOST_BYTES) return { error: "big" };
  let o; try { o = JSON.parse(text); } catch { return { error: "shape" }; }
  // The app leaves out what is as it always is (format 1, empty lists): a missing format is 1.
  if (!o || typeof o !== "object" || Array.isArray(o) || (o.format ?? 1) !== 1) return { error: "shape" };
  const site = siteOf(o.site);
  if (!site) return { error: "site" };
  const stages = {};
  for (const k of STEPS) if (typeof o.stages?.[k] === "string") stages[k] = plain(o.stages[k], 160);
  if (!Object.keys(stages).length) return { error: "shape" };
  const result = {};
  for (const k of RESULTS) if (typeof o.result?.[k] === "string") result[k] = plain(o.result[k], 40);
  const fingerprint = {};
  for (const k of LISTS) {
    const all = Array.isArray(o.fingerprint?.[k]) ? o.fingerprint[k] : [];
    fingerprint[k] = [...new Set(all.slice(0, 60).map(line).filter(Boolean))].slice(0, 40);
  }
  return { format: 1, site: site.address, host: site.host, appVersion: plain(o.appVersion, 30) || "?", stages, result, fingerprint };
}

const mark = (v) => (/^done/i.test(v) ? "✅" : /^none/i.test(v) ? "❌" : "⏳");
/** The post: which steps found something and which didn't, the systems seen, the app's version. */
export function card(r, at = new Date()) {
  const steps = STEPS.filter((k) => r.stages[k]).map((k) => {
    const note = r.stages[k].replace(/^(done|none|running|waiting)\s*:?\s*/i, "");
    return `${mark(r.stages[k])} **${k}**${note ? ` · ${note}` : ""}`;
  });
  const found = RESULTS.filter((k) => r.result[k] != null).map((k) => `${k} ${r.result[k]}`).join(" · ");
  const systems = r.fingerprint.systems.join(", ") || "none seen";
  const embed = {
    color: 0xf0a24e,
    // A site that answers with a check for robots (Anubis, Cloudflare's): told apart, as it is opened as a website, not taught.
    title: (r.result.wall === "true" ? `🧱 ${r.host} checks for robots` : `🌐 ${r.host} couldn't be read`).slice(0, 256),
    // The address as code: shown, never a link the bot makes.
    description: [`\`${r.site.replace(/`/g, "")}\``, "", ...steps].join("\n").slice(0, 4000),
    fields: [
      { name: "Systems", value: systems.slice(0, 1000), inline: true },
      { name: "App", value: r.appVersion, inline: true },
      ...(found ? [{ name: "Found", value: found.slice(0, 1000) }] : []),
    ],
    footer: { text: "Sent from Streamlah when its user pressed Send report · the report is attached" },
    timestamp: at.toISOString(),
  };
  return { embeds: [embed], allowed_mentions: { parse: [] } };
}

const bot = (env, path, init = {}) => fetch(API + path, {
  ...init,
  headers: { authorization: `Bot ${env.STREAMLAH_DISCORD_BOT_TOKEN}`, "user-agent": `DiscordBot (https://github.com/${REPO}, 1)`, ...(init.headers || {}) },
});
/** A message with the report attached (Discord's multipart form). */
export function withFile(payload, r) {
  const form = new FormData();
  const { host, ...kept } = r;
  const attachments = [{ id: 0, filename: `website-report-${host}.json` }];
  // A new forum post carries its first message inside it: the file is listed there.
  form.append("payload_json", JSON.stringify(payload.message ? { ...payload, message: { ...payload.message, attachments } } : { ...payload, attachments }));
  form.append("files[0]", new Blob([JSON.stringify(kept, null, 2)], { type: "application/json" }), `website-report-${host}.json`);
  return form;
}

/** The forum's tag for these: one named for websites or scrapers, else (where the forum asks for one) a bug's, else none. */
export function tagOf(forum) {
  const tags = forum?.available_tags || [];
  const t = tags.find((t) => /web\s*site|scrap/i.test(t.name)) || ((forum?.flags ?? 0) & 16 ? tags.find((t) => /bug/i.test(t.name)) || tags[0] : null);
  return t ? [t.id] : [];
}

/** POST /website-report: the app's report → { ok, thread } or { error: big | shape | site | soon | many | discord }. */
export async function report(env, req) {
  const r = held(await req.text().catch(() => null));
  if (r.error) return { status: 400, body: r };
  const ip = req.headers.get("cf-connecting-ip") || "?";
  const siteKey = `wr:site:${r.host}`, ipKey = `wr:ip:${ip}`, threadKey = `wr:thread:${env.STREAMLAH_DISCORD_WEBSITES || env.STREAMLAH_DISCORD_BUGS}:${r.host}`;
  if (await env.STATE.get(siteKey)) return { status: 429, body: { error: "soon" } };
  const times = Number(await env.STATE.get(ipKey)) || 0;
  if (times >= ADDRESS_MOST) return { status: 429, body: { error: "many" } };
  const channelId = env.STREAMLAH_DISCORD_WEBSITES || env.STREAMLAH_DISCORD_BUGS;
  if (!env.STREAMLAH_DISCORD_BOT_TOKEN || !channelId) return { status: 502, body: { error: "discord" } };
  const c = card(r);
  // The site's post already there: this report a reply in it (an archived post opens again).
  let thread = await env.STATE.get(threadKey);
  if (thread) {
    const a = await bot(env, `/channels/${thread}/messages`, { method: "POST", body: withFile(c, r) });
    if (!a.ok) { console.log("website-report reply", a.status, (await a.text()).slice(0, 300)); thread = null; await env.STATE.delete(threadKey); }
  }
  if (!thread) {
    const where = await bot(env, `/channels/${channelId}`).then((x) => (x.ok ? x.json() : null)).catch(() => null);
    const name = `${r.result.wall === "true" ? "🧱" : "🌐"} ${r.host}`.slice(0, 100);
    const failed = async (what, x) => { console.log("website-report", what, x.status, (await x.text().catch(() => "")).slice(0, 300)); return { status: 502, body: { error: "discord" } }; };
    if (where?.type === 15 || where?.type === 16) {
      // A forum (or media channel): a post of its own, the report its first message.
      const made = await bot(env, `/channels/${channelId}/threads`, { method: "POST", body: withFile({ name, applied_tags: tagOf(where), message: c }, r) });
      if (!made.ok) return failed("post", made);
      thread = (await made.json()).id;
    } else {
      // A text channel: the report as a message, and a thread started on it for the site's reports after it.
      const sent = await bot(env, `/channels/${channelId}/messages`, { method: "POST", body: withFile(c, r) });
      if (!sent.ok) return failed("message", sent);
      const m = await sent.json();
      const t = await bot(env, `/channels/${channelId}/messages/${m.id}/threads`, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ name, auto_archive_duration: 10080 }) });
      // No thread (the bot can't start one there): the next report is a message of its own again.
      thread = t.ok ? (await t.json()).id : null;
      if (!t.ok) console.log("website-report thread", t.status, (await t.text().catch(() => "")).slice(0, 300));
    }
    if (!thread) { await env.STATE.put(siteKey, "1", { expirationTtl: SITE_EVERY }); await env.STATE.put(ipKey, String(times + 1), { expirationTtl: 3600 }); return { status: 200, body: { ok: true, thread: null } }; }
    await env.STATE.put(threadKey, thread, { expirationTtl: 90 * 86400 });
  }
  await env.STATE.put(siteKey, "1", { expirationTtl: SITE_EVERY });
  await env.STATE.put(ipKey, String(times + 1), { expirationTtl: 3600 });
  return { status: 200, body: { ok: true, thread } };
}
