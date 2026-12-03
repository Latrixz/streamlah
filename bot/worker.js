/**
 * StreamLah Assistant: announces each new StreamLah release (github.com/Latrixz/streamlah) once, in the
 * StreamLah Telegram group and on Discord, and answers /install and /help in Telegram.
 *
 * Every 20 minutes (cron) it looks at the latest release; a tag it hasn't announced is posted, then
 * remembered in KV (STATE, key "lastTag"). The very first run only remembers what is there.
 * POST /announce (Authorization: Bearer ADMIN_TOKEN) posts the latest now; ?force=1 posts it again.
 * GET /preview (same token) shows what would be posted, and posts nothing.
 * Secrets: STREAMLAH_BOT_TOKEN, STREAMLAH_DISCORD_WEBHOOK, ADMIN_TOKEN; for a pinned post on Discord,
 * STREAMLAH_DISCORD_BOT_TOKEN and STREAMLAH_DISCORD_CHANNEL instead of the webhook. Nothing about SkyStream comes here.
 */
import { REPO, PAGE, GUIDE, FILES, esc, latest, fileOf, latestTag, linkOf, tg, hookSecret, update } from "./telegram.js";
const CHAT = "@streamlah";
const ICON = `https://raw.githubusercontent.com/${REPO}/main/brand/icon-1024.png`;

/** The notes' "New" list, at most 12 points, as plain lines with **bold** kept as {b}. */
export function points(body) {
  const lines = String(body || "").split(/\r?\n/);
  const start = lines.findIndex((l) => /^\*\*new\*\*/i.test(l.trim()));
  const out = [];
  for (const raw of lines.slice(start >= 0 ? start + 1 : 0)) {
    const l = raw.trim();
    if (!l) continue;
    if (/^\*\*.+\*\*$/.test(l) && out.length) break;
    if (!/^[-*] /.test(l)) continue;
    out.push(l.slice(2));
    if (out.length >= 12) break;
  }
  return out;
}

/** Each device's file in a release, for Discord's card. */
export function files(assets) {
  const rel = { assets };
  return [
    ["Android phone (most)", fileOf(rel, FILES.android)],
    ["Android TV / older phone (32-bit)", fileOf(rel, FILES.tv)],
    ["Mac", fileOf(rel, FILES.mac)],
    ["Windows (setup)", fileOf(rel, FILES.windows)],
    ["Windows (.zip)", fileOf(rel, FILES.windowsZip)],
    ["Linux (x64)", fileOf(rel, FILES.linux)],
    ["Linux (arm64)", fileOf(rel, FILES.linuxArm)],
    ["Linux Flatpak (x64)", fileOf(rel, FILES.flatpak)],
    ["Linux Flatpak (arm64)", fileOf(rel, FILES.flatpakArm)],
    ["iPhone (sideload)", fileOf(rel, FILES.iphone)],
  ].filter(([, url]) => url);
}

/** What goes out for a release: Telegram's message and album, Discord's card. */
export function messages(rel) {
  const v = rel.tag_name.replace(/^v/, "");
  const new_ = points(rel.body);
  const shots = (rel.assets || []).filter((x) => /^screenshot.*\.(png|jpe?g)$/i.test(x.name)).sort((x, y) => x.name.localeCompare(y.name)).slice(0, 10);
  const got = files(rel.assets);
  const telegram = {
    text: [`🎬 <b>StreamLah ${esc(v)}</b> is out`, "", ...new_.map((p) => "• " + esc(p).replace(/\*\*(.+?)\*\*/g, "<b>$1</b>").replace(/`([^`]+)`/g, "<code>$1</code>")), "",
      "Already have StreamLah? It offers the update by itself (Android, Mac, Windows, Linux). New here? Tap Download, or send /install."].join("\n"),
    buttons: [[{ text: "⬇️ Download StreamLah", url: rel.html_url }], [{ text: "🛠 How to install or update", url: GUIDE }], [{ text: "📖 What it does", url: PAGE + "#readme" }]],
    album: shots.map((x) => x.browser_download_url),
  };
  const discord = {
    username: "StreamLah",
    avatar_url: ICON,
    embeds: [{
      title: `StreamLah ${v} is out`,
      url: rel.html_url,
      color: 0xc7f24a,
      description: [new_.map((p) => "• " + p).join("\n"), "", "Already have it? StreamLah offers the update by itself.", `New here? [How to install or update](${GUIDE})`].join("\n").slice(0, 4000),
      fields: got.length ? [{ name: "Download", value: got.map(([n, u]) => `[${n}](${u})`).join("\n") }] : [],
      image: shots[0] ? { url: shots[0].browser_download_url } : undefined,
    }],
  };
  return { tag: rel.tag_name, telegram, discord };
}

/**
 * Discord's card. With the bot (STREAMLAH_DISCORD_BOT_TOKEN and the channel's id in STREAMLAH_DISCORD_CHANNEL)
 * it is posted and pinned, and the bot's older pins there are taken down, so the newest release is the one pinned.
 * Without them it goes through the webhook, which can't pin.
 */
export async function toDiscord(env, card) {
  const bot = env.STREAMLAH_DISCORD_BOT_TOKEN, ch = env.STREAMLAH_DISCORD_CHANNEL;
  if (!bot || !ch) {
    if (!env.STREAMLAH_DISCORD_WEBHOOK) return false;
    return (await fetch(env.STREAMLAH_DISCORD_WEBHOOK, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify(card) })).ok;
  }
  const api = (path, method = "GET", body) => fetch(`https://discord.com/api/v10/channels/${ch}${path}`, {
    method,
    headers: { authorization: `Bot ${bot}`, "content-type": "application/json", "user-agent": `DiscordBot (https://github.com/${REPO}, 1)` },
    body: body && JSON.stringify(body),
  });
  const sent = await api("/messages", "POST", { embeds: card.embeds, allowed_mentions: { parse: [] } });
  if (!sent.ok) return false;
  const msg = await sent.json();
  const pins = await api("/pins").then((r) => (r.ok ? r.json() : [])).catch(() => []);
  for (const p of pins) if (p.author?.id === msg.author.id && p.id !== msg.id) await api(`/pins/${p.id}`, "DELETE").catch(() => {});
  await api(`/pins/${msg.id}`, "PUT").catch(() => {});
  return true;
}

export async function announce(env, { force = false } = {}) {
  const rel = await latest();
  if (!rel?.tag_name) return { ok: false, error: "GitHub didn't say (no release, or its limit): tried again next time" };
  const last = await env.STATE.get("lastTag");
  if (!force) {
    if (last === rel.tag_name) return { ok: true, skipped: "already announced " + last };
    if (!last) { await env.STATE.put("lastTag", rel.tag_name); return { ok: true, skipped: "first run: remembered " + rel.tag_name }; }
  }
  const m = messages(rel);
  if (m.telegram.album.length > 1) await tg(env, "sendMediaGroup", { chat_id: CHAT, media: m.telegram.album.map((u) => ({ type: "photo", media: u })) });
  else if (m.telegram.album.length === 1) await tg(env, "sendPhoto", { chat_id: CHAT, photo: m.telegram.album[0] });
  const t = await tg(env, "sendMessage", { chat_id: CHAT, text: m.telegram.text, parse_mode: "HTML", disable_web_page_preview: true, reply_markup: { inline_keyboard: m.telegram.buttons } });
  const d = await toDiscord(env, m.discord).catch(() => false);
  if (t.ok || d) await env.STATE.put("lastTag", rel.tag_name);
  return { ok: !!t.ok && d, telegram: !!t.ok, discord: d, tag: rel.tag_name };
}

const allowed = (req, env) => env.ADMIN_TOKEN && req.headers.get("authorization") === `Bearer ${env.ADMIN_TOKEN}`;

export default {
  async scheduled(_e, env, ctx) { ctx.waitUntil(announce(env).then((r) => console.log(JSON.stringify(r)))); },
  async fetch(req, env) {
    const url = new URL(req.url);
    const json = (o, s = 200) => new Response(JSON.stringify(o, null, 2), { status: s, headers: { "content-type": "application/json" } });
    // Telegram's updates come with the secret set by setWebhook.
    if (url.pathname === "/telegram" && req.method === "POST") {
      if (req.headers.get("x-telegram-bot-api-secret-token") !== await hookSecret(env)) return new Response("no", { status: 403 });
      // Always 200: anything else makes Telegram send the same update again.
      await update(env, await req.json().catch(() => ({}))).catch((e) => console.log("telegram", e?.message));
      return new Response("ok");
    }
    // Short links to the newest file for a device, e.g. /tv for the Downloader app on a TV.
    const short = { "/android": "android", "/tv": "tv", "/android32": "tv", "/mac": "mac", "/windows": "windows", "/linux": "linux", "/linux-arm": "linuxArm", "/flatpak": "flatpak", "/flatpak-arm": "flatpakArm", "/iphone": "iphone" }[url.pathname.replace(/\/$/, "")];
    if (short) {
      const to = linkOf(await latestTag(), short);
      return Response.redirect(to, 302);
    }
    if (url.pathname === "/install") return Response.redirect(GUIDE, 302);
    // Points the bot's Telegram updates here (once, after deploying).
    if (url.pathname === "/hook" && req.method === "POST") {
      if (!allowed(req, env)) return json({ error: "no" }, 403);
      return json(await tg(env, "setWebhook", { url: `${url.origin}/telegram`, secret_token: await hookSecret(env), allowed_updates: ["message", "callback_query", "chat_member"] }));
    }
    if (url.pathname === "/announce" && req.method === "POST") return allowed(req, env) ? json(await announce(env, { force: url.searchParams.get("force") === "1" })) : json({ error: "no" }, 403);
    if (url.pathname === "/preview") {
      if (!allowed(req, env)) return json({ error: "no" }, 403);
      const rel = await latest();
      return json(rel ? messages(rel) : { error: "no release yet" });
    }
    return new Response("StreamLah Assistant", { headers: { "content-type": "text/plain" } });
  },
};
