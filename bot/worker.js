/**
 * StreamLah Assistant: announces each new StreamLah release (github.com/Latrixz/streamlah) once, in the
 * StreamLah Telegram group and on Discord, and answers /install and /help in Telegram.
 *
 * Every 20 minutes (cron) it looks at the latest release; a tag it hasn't announced is claimed in KV (STATE,
 * key "lastTag") and posted. The cron leaves a release under 15 minutes old to POST /announce, so the two never
 * post the same one. The very first run only remembers what is there.
 * POST /announce (Authorization: Bearer ADMIN_TOKEN) posts the latest now; ?force=1 posts it again;
 * ?only=discord posts Discord's again in place of the one there (Telegram's left as it is); ?only=tidy takes away
 * a second post of it there.
 * GET /preview (same token) shows what would be posted, and posts nothing.
 * GET /read?channel=<id> (same token) reads a channel or thread back, oldest first.
 * Secrets: STREAMLAH_BOT_TOKEN, STREAMLAH_DISCORD_WEBHOOK, ADMIN_TOKEN; for a pinned post on Discord,
 * STREAMLAH_DISCORD_BOT_TOKEN and STREAMLAH_DISCORD_CHANNEL instead of the webhook;
 * STREAMLAH_DISCORD_BUGS (a var) is the bug channel the post points at. Nothing about SkyStream comes here.
 * In Discord, /issues lists that channel's posts not tagged done (discord.js).
 * POST /party, from the app, announces a watch party in the server's watch party channel (party.js).
 * POST /title, from the app, keeps a title to send by link; GET /title/<code> is its page (title.js).
 * GET /sound/<code> and GET /look/<code> are the pages of a sound or a player's look sent by link; all of it is in the code (tone.js).
 * POST /playlist, from the app, keeps a copy of a playlist, sealed; GET /playlist/<code> and GET /fill are links' pages (playlist.js).
 * POST /pack, from the app, keeps a shared set of extensions under a code; GET /pack/<code> is its page (pack.js).
 * POST /later keeps a picture and text to post at a time, on Telegram and Discord (later.js).
 * On Mondays the website's numbers go to the owner's private chat, and /numbers there gives them (counts.js).
 * POST /website-report, from the app when its user presses Send report, posts a website that couldn't be read in #bug-reports (report.js).
 */
import { REPO, PAGE, GUIDE, SHORT, esc, latest, latestTag, linkOf, tg, hookSecret, update } from "./telegram.js";
import { interaction, register } from "./discord.js";
import { party, page } from "./party.js";
import { make as makePack, show as showPack } from "./pack.js";
import { make as makeTitle, show as showTitle, assetLinks } from "./title.js";
import { make as makePlaylist, show as showPlaylist, fill } from "./playlist.js";
import { show as showTone } from "./tone.js";
import { report as websiteReport } from "./report.js";
import { keep, due, waiting, forget } from "./later.js";
import { weekly, asked } from "./counts.js";
const CHAT = "@streamlah";
const ICON = `https://raw.githubusercontent.com/${REPO}/main/brand/icon-1024.png`;

/** A section of the notes ("New", "Fixed"), at most [most] points, as plain lines with **bold** kept. */
export function points(body, heading = "new", most = 12) {
  const lines = String(body || "").split(/\r?\n/);
  const start = lines.findIndex((l) => new RegExp(`^\\*\\*${heading}\\*\\*$`, "i").test(l.trim()));
  if (start < 0 && heading !== "new") return [];
  const out = [];
  for (const raw of lines.slice(start >= 0 ? start + 1 : 0)) {
    const l = raw.trim();
    if (!l) continue;
    if (/^\*\*.+\*\*$/.test(l) && out.length) break;
    if (!/^[-*] /.test(l)) continue;
    out.push(l.slice(2));
    if (out.length >= most) break;
  }
  return out;
}

/** An emoji for a point, by what its bold start is about; the first that matches. */
const EMOJI = [
  [/picture in picture/, "🖼️"], [/(mac|windows|linux).*(mac|windows|linux)|computer/, "💻"], [/linux|flatpak|appimage/, "🐧"],
  [/watch party/, "🍿"], [/windows/, "🪟"], [/\bmac/, "🍎"], [/iphone|ipad/, "📱"], [/\btv\b/, "📺"], [/android/, "🤖"],
  [/phone/, "📱"], [/subtitle/, "💬"], [/player|playback|video/, "▶️"], [/sync|profile/, "🔄"], [/download/, "⬇️"],
  [/import/, "📥"], [/check/, "✅"], [/setting/, "⚙️"], [/search|explore/, "🔍"], [/track|trakt|simkl|anilist/, "📊"],
  [/language|translat/, "🌐"], [/add all|\badd\b(?!-)/, "➕"], [/nuvio|scraper|extension|source|stremio/, "🧩"],
];
export function emojiOf(point, otherwise) {
  const head = (point.match(/^\*\*(.+?)\*\*/)?.[1] || point).toLowerCase();
  return EMOJI.find(([re]) => re.test(head))?.[1] || otherwise;
}

/** A point cut to its bold start and first sentence, as a line of the post. */
const line = (p, otherwise) => `${emojiOf(p, otherwise)} ${p.replace(/^(\*\*[^*]+\*\*[^.]*?\.)\s.*$/, "$1").replace(/\.$/, "")}`;

const LIMIT = 2000;
/**
 * Discord's post, plain as one written by hand: what's new and fixed, a line each, the download and where bugs go.
 * Every point goes: what doesn't fit in one message (2000 characters) goes on in the next, cut between sections,
 * or between lines as "(continued)" where a section is longer than one.
 */
export function post(rel, bugs) {
  const name = /^streamlah/i.test(rel.name || "") ? rel.name : `Streamlah ${rel.tag_name.replace(/^v/, "")}`;
  const intro = String(rel.body || "").split(/\r?\n\r?\n/)[0].trim();
  const [lead, ...after] = intro.split(/(?<=[.!])\s+(?=Already)/);
  const blocks = [[`🎉 **${name} is out!**`, "", lead].join("\n")];
  for (const [title, ps, otherwise] of [["✨ **New**", points(rel.body, "new", Infinity), "🔹"], ["🔧 **Fixed**", points(rel.body, "fixed", Infinity), "🔧"]])
    if (ps.length) blocks.push([title, ...ps.map((p) => line(p, otherwise).slice(0, LIMIT - title.length - 20))].join("\n"));
  blocks.push(["⬇️ **Download**", `<${rel.html_url}>`, ...(after.length ? ["", after.join(" ")] : []), ...(bugs ? ["", `Found a bug? Post it in <#${bugs}> 🐞`] : [])].join("\n"));
  const out = []; let cur = "";
  for (const b of blocks) {
    const add = cur ? cur + "\n\n" + b : b;
    if (add.length <= LIMIT) { cur = add; continue; }
    if (b.length <= LIMIT) { out.push(cur); cur = b; continue; }
    // A section longer than a message: it fills this one and goes on in the next, between its lines.
    const [head, ...rest] = b.split("\n");
    if (cur && (cur + "\n\n" + head).length > LIMIT) { out.push(cur); cur = ""; }
    cur = cur ? cur + "\n\n" + head : head; const sep = "\n";
    for (const l of rest) {
      if ((cur + sep + l).length > LIMIT) { out.push(cur); cur = `${head} (continued)\n${l}`; } else cur += sep + l;
    }
  }
  if (cur) out.push(cur);
  return out;
}

/** What goes out for a release: Telegram's message and album, Discord's post (bugs: the bug channel's id, to point at it). */
export function messages(rel, bugs) {
  const v = rel.tag_name.replace(/^v/, "");
  const new_ = points(rel.body);
  const shots = (rel.assets || []).filter((x) => /^screenshot.*\.(png|jpe?g)$/i.test(x.name)).sort((x, y) => x.name.localeCompare(y.name)).slice(0, 10);
  const telegram = {
    text: [`🎬 <b>Streamlah ${esc(v)}</b> is out`, "", ...new_.map((p) => "• " + esc(p).replace(/\*\*(.+?)\*\*/g, "<b>$1</b>").replace(/`([^`]+)`/g, "<code>$1</code>")), "",
      "Already have Streamlah? It offers the update by itself (Android, Mac, Windows, Linux). New here? Tap Download, or send /install."].join("\n"),
    buttons: [[{ text: "⬇️ Download Streamlah", url: rel.html_url }], [{ text: "🛠 How to install or update", url: GUIDE }], [{ text: "📖 What it does", url: PAGE + "#readme" }]],
    album: shots.map((x) => x.browser_download_url),
  };
  const discord = { username: "Streamlah", avatar_url: ICON, contents: post(rel, bugs), allowed_mentions: { parse: [] } };
  return { tag: rel.tag_name, telegram, discord };
}

/**
 * Discord's post, one message or several in order. With the bot (STREAMLAH_DISCORD_BOT_TOKEN and the channel's id in
 * STREAMLAH_DISCORD_CHANNEL) its first message is pinned, and the bot's older pins there are taken down, so the newest
 * release is the one pinned; posted again (again), the bot's earlier post of the same release is taken away first.
 * Without them it goes through the webhook, which can't pin.
 */
export async function toDiscord(env, card, again = false) {
  const bot = env.STREAMLAH_DISCORD_BOT_TOKEN, ch = env.STREAMLAH_DISCORD_CHANNEL;
  if (!bot || !ch) {
    if (!env.STREAMLAH_DISCORD_WEBHOOK) return false;
    for (const content of card.contents) {
      const r = await fetch(env.STREAMLAH_DISCORD_WEBHOOK, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ username: card.username, avatar_url: card.avatar_url, content, allowed_mentions: card.allowed_mentions }) });
      if (!r.ok) return false;
    }
    return true;
  }
  const api = (path, method = "GET", body) => fetch(`https://discord.com/api/v10/channels/${ch}${path}`, {
    method,
    headers: { authorization: `Bot ${bot}`, "content-type": "application/json", "user-agent": `DiscordBot (https://github.com/${REPO}, 1)` },
    body: body && JSON.stringify(body),
  });
  const first = card.contents[0].split("\n")[0];
  if (again) {
    // The bot's own messages of this release, from its first line on (the latest 50 are enough: it posts nothing else there).
    const recent = await api("/messages?limit=50").then((r) => (r.ok ? r.json() : [])).catch(() => []);
    const me = recent.find((x) => x.content?.split("\n")[0] === first);
    if (me) for (const x of recent) if (x.author?.id === me.author.id && BigInt(x.id) >= BigInt(me.id)) await api(`/messages/${x.id}`, "DELETE").catch(() => {});
  }
  let msg;
  for (const content of card.contents) {
    const sent = await api("/messages", "POST", { content, allowed_mentions: card.allowed_mentions });
    if (!sent.ok) return false;
    msg ??= await sent.json();
  }
  const pins = await api("/pins").then((r) => (r.ok ? r.json() : [])).catch(() => []);
  for (const p of pins) if (p.author?.id === msg.author.id && p.id !== msg.id) await api(`/pins/${p.id}`, "DELETE").catch(() => {});
  await api(`/pins/${msg.id}`, "PUT").catch(() => {});
  return true;
}

/** How long the cron leaves a new release to POST /announce, which tools/publish-release.sh's run sends at once:
 * on 1.1.0 both ran in the same seconds and each posted it. */
export const CRON_WAIT_MS = 15 * 60 * 1000;

/** A release posted twice on Discord (?only=tidy): the bot's later post of it, and what it posted after, taken away; the first pinned. */
export async function tidyDiscord(env, card) {
  const bot = env.STREAMLAH_DISCORD_BOT_TOKEN, ch = env.STREAMLAH_DISCORD_CHANNEL;
  if (!bot || !ch) return { ok: false, error: "no bot on Discord" };
  const api = (path, method = "GET") => fetch(`https://discord.com/api/v10/channels/${ch}${path}`, { method, headers: { authorization: `Bot ${bot}`, "user-agent": `DiscordBot (https://github.com/${REPO}, 1)` } });
  const first = card.contents[0].split("\n")[0];
  const recent = await api("/messages?limit=50").then((r) => (r.ok ? r.json() : [])).catch(() => []);
  const posts = recent.filter((x) => x.content?.split("\n")[0] === first).sort((a, b) => (BigInt(a.id) < BigInt(b.id) ? -1 : 1));
  if (posts.length < 2) return { ok: true, removed: 0, posts: posts.length, channel: ch };
  const [keep, again] = posts, me = keep.author.id;
  let removed = 0;
  for (const x of recent) if (x.author?.id === me && BigInt(x.id) >= BigInt(again.id)) { const r = await api(`/messages/${x.id}`, "DELETE").catch(() => null); if (r?.ok) removed++; }
  await api(`/pins/${keep.id}`, "PUT").catch(() => {});
  return { ok: true, removed, kept: keep.id };
}

export async function announce(env, { force = false, only = null, cron = false, now = Date.now() } = {}) {
  const rel = await latest();
  if (!rel?.tag_name) return { ok: false, error: "GitHub didn't say (no release, or its limit): tried again next time" };
  if (only === "tidy") return { ...await tidyDiscord(env, messages(rel, env.STREAMLAH_DISCORD_BUGS).discord), tag: rel.tag_name };
  const last = await env.STATE.get("lastTag");
  if (!force) {
    if (last === rel.tag_name) return { ok: true, skipped: "already announced " + last };
    if (!last) { await env.STATE.put("lastTag", rel.tag_name); return { ok: true, skipped: "first run: remembered " + rel.tag_name }; }
    const age = now - Date.parse(rel.published_at || "");
    if (cron && age < CRON_WAIT_MS) return { ok: true, skipped: "new, left to /announce for now: " + rel.tag_name };
  }
  // Claimed before anything is posted, so another run in the meantime sees it taken (given back if nothing went out).
  if (only !== "discord") await env.STATE.put("lastTag", rel.tag_name);
  const m = messages(rel, env.STREAMLAH_DISCORD_BUGS);
  // Discord's post again (?only=discord): the one there is taken away and posted whole; Telegram left as it is.
  if (only === "discord") return { ok: await toDiscord(env, m.discord, true).catch(() => false), tag: rel.tag_name };
  if (m.telegram.album.length > 1) await tg(env, "sendMediaGroup", { chat_id: CHAT, media: m.telegram.album.map((u) => ({ type: "photo", media: u })) });
  else if (m.telegram.album.length === 1) await tg(env, "sendPhoto", { chat_id: CHAT, photo: m.telegram.album[0] });
  const t = await tg(env, "sendMessage", { chat_id: CHAT, text: m.telegram.text, parse_mode: "HTML", disable_web_page_preview: true, reply_markup: { inline_keyboard: m.telegram.buttons } });
  const d = await toDiscord(env, m.discord).catch(() => false);
  if (!t.ok && !d && last && last !== rel.tag_name) await env.STATE.put("lastTag", last);
  return { ok: !!t.ok && d, telegram: !!t.ok, discord: d, tag: rel.tag_name };
}

const allowed = (req, env) => env.ADMIN_TOKEN && req.headers.get("authorization") === `Bearer ${env.ADMIN_TOKEN}`;

export default {
  async scheduled(_e, env, ctx) {
    ctx.waitUntil(due(env, CHAT, Math.max(Date.now(), _e?.scheduledTime || 0)).then((r) => r && console.log("later", JSON.stringify(r))));
    ctx.waitUntil(weekly(env).then((r) => r && console.log("numbers", JSON.stringify(r))).catch((e) => console.log("numbers", e?.message)));
    ctx.waitUntil(announce(env, { cron: true }).then((r) => console.log(JSON.stringify(r))));
    // /issues in Discord, set up by itself the first time (what happened is kept in KV "discordReady").
    if (!await env.STATE.get("discordReady")) ctx.waitUntil(register(env, `https://${SHORT}`).catch((e) => ({ ok: false, error: e.message })).then((r) => (r.ok || /already sends/.test(r.error || "")) ? env.STATE.put("discordReady", JSON.stringify({ ...r, at: new Date().toISOString() })) : console.log("discord", JSON.stringify(r))));
  },
  async fetch(req, env, ctx) {
    const url = new URL(req.url);
    const json = (o, s = 200) => new Response(JSON.stringify(o, null, 2), { status: s, headers: { "content-type": "application/json" } });
    // Telegram's updates come with the secret set by setWebhook.
    if (url.pathname === "/telegram" && req.method === "POST") {
      if (req.headers.get("x-telegram-bot-api-secret-token") !== await hookSecret(env)) return new Response("no", { status: 403 });
      // Always 200: anything else makes Telegram send the same update again.
      const u = await req.json().catch(() => ({}));
      if (await asked(env, u.message).catch((e) => console.log("numbers", e?.message))) return new Response("ok");
      await update(env, u).catch((e) => console.log("telegram", e?.message));
      return new Response("ok");
    }
    // Discord's commands (/issues), signed by Discord; and putting them there (once, after deploying).
    if (url.pathname === "/discord" && req.method === "POST") return interaction(env, req, ctx);
    if (url.pathname === "/discord/register" && req.method === "POST") return allowed(req, env) ? json(await register(env, url.origin)) : json({ error: "no" }, 403);
    // A watch party announced in the Discord server's watch party channel, from the app (party.js).
    if (url.pathname === "/party" && req.method === "POST") { const r = await party(env, req); return json(r.body, r.status); }
    // A party's page, from a shared invite: opens the app in the party.
    if (url.pathname.startsWith("/party/") && req.method === "GET") { const html = page(url.pathname.slice(7), url.searchParams.has("listen")); return html ? new Response(html, { headers: { "content-type": "text/html; charset=utf-8" } }) : new Response("No such party code", { status: 404 }); }
    // A shared set of extensions: kept from the app, and its page (or what the app reads of it, .json).
    if (url.pathname === "/pack" && req.method === "POST") { const r = await makePack(env, req); return json(r.body, r.status); }
    // A title sent by link: kept from the app, its page (or what the app reads of it, .json), and Android's leave to open it in the app.
    if (url.pathname === "/title" && req.method === "POST") { const r = await makeTitle(env, req); return json(r.body, r.status); }
    if (url.pathname.startsWith("/title/") && req.method === "GET") return showTitle(env, url.pathname.slice(7));
    for (const kind of ["sound", "look"]) if (url.pathname.startsWith(`/${kind}/`) && req.method === "GET") return showTone(kind, url.pathname.slice(kind.length + 2));
    // A copy of a playlist sent by link, and the invite to fill one together: what opens them is after the link's #, which never comes here.
    if (url.pathname === "/playlist" && req.method === "POST") { const r = await makePlaylist(env, req); return json(r.body, r.status); }
    if (url.pathname.startsWith("/playlist/") && req.method === "GET") return showPlaylist(env, url.pathname.slice(10));
    if (/^\/fill\/?$/.test(url.pathname) && req.method === "GET") return fill();
    if (url.pathname === "/.well-known/assetlinks.json") return json(assetLinks());
    // A website that couldn't be read, reported from the app: a post of its own in #bug-reports (report.js).
    if (url.pathname === "/website-report" && req.method === "POST") { const r = await websiteReport(env, req); return json(r.body, r.status); }
    if (url.pathname.startsWith("/pack/") && req.method === "GET") return showPack(env, url.pathname.slice(6));
    // Short links to the newest file for a device, e.g. /tv for the Downloader app on a TV.
    const short = { "/android": "android", "/tv": "tv", "/android32": "android32", "/mac": "mac", "/windows": "windows", "/linux": "linux", "/linux-arm": "linuxArm", "/flatpak": "flatpak", "/flatpak-arm": "flatpakArm", "/iphone": "iphone" }[url.pathname.replace(/\/$/, "")];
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
    // A text channel made in a category of the server, found by its name (same token): POST /channel?name=tutorial&category=important.
    // The same name already there in that category is given back, not made twice. The bot needs Manage Channels.
    if (url.pathname === "/channel" && req.method === "POST") {
      if (!allowed(req, env)) return json({ error: "no" }, 403);
      const said = (url.searchParams.get("name") || "").trim(), name = url.searchParams.get("raw") === "1" ? said : said.toLowerCase().replace(/\s+/g, "-"), cat = (url.searchParams.get("category") || "").trim().toLowerCase();
      const call = (path, method = "GET", body) => fetch(`https://discord.com/api/v10${path}`, { method, headers: { authorization: `Bot ${env.STREAMLAH_DISCORD_BOT_TOKEN}`, "content-type": "application/json" }, body: body && JSON.stringify(body) });
      // With id: that channel renamed instead (an emoji before its name, as "📖┃tutorial"); raw=1 keeps the name as written (a category's spaces).
      const id = (url.searchParams.get("id") || "").replace(/\D/g, "");
      // With id and parent=<category id>: that channel moved into the category (its name kept unless name is given too).
      const parent = (url.searchParams.get("parent") || "").replace(/\D/g, "");
      if (id && parent) { const r = await call(`/channels/${id}`, "PATCH", { parent_id: parent, ...(name && { name }) }); const c = await r.json().catch(() => ({})); return r.ok ? json({ ok: true, id, name: c.name, parent: c.parent_id }) : json({ error: r.status, why: c }, 502); }
      // With id and remove=1: that channel deleted (for good, Discord keeps no copy).
      if (id && url.searchParams.get("remove") === "1") { const r = await call(`/channels/${id}`, "DELETE"); const c = await r.json().catch(() => ({})); return r.ok ? json({ ok: true, removed: id, name: c.name }) : json({ error: r.status, why: c }, 502); }
      if (id && name) { const r = await call(`/channels/${id}`, "PATCH", { name }); const c = await r.json().catch(() => ({})); return r.ok ? json({ ok: true, id, name: c.name }) : json({ error: r.status, why: c }, 502); }
      if (!name || !cat) return json({ error: "name and category" }, 400);
      const plain = (s) => (s || "").toLowerCase().replace(/[^\p{L}\p{N}]+/gu, " ").trim();
      for (const g of await call("/users/@me/guilds").then((r) => (r.ok ? r.json() : []))) {
        const all = await call(`/guilds/${g.id}/channels`).then((r) => (r.ok ? r.json() : []));
        const parent = all.find((c) => c.type === 4 && plain(c.name) === plain(cat)) || all.find((c) => c.type === 4 && plain(c.name).includes(plain(cat)));
        if (!parent) continue;
        const had = all.find((c) => c.parent_id === parent.id && c.name === name);
        if (had) return json({ ok: true, already: true, id: had.id, name: had.name, category: parent.name });
        // type=forum: a forum channel (each post a thread of its own), as a how-to's.
        const r = await call(`/guilds/${g.id}/channels`, "POST", { name, type: url.searchParams.get("type") === "forum" ? 15 : 0, parent_id: parent.id });
        const made = await r.json().catch(() => ({}));
        return r.ok ? json({ ok: true, id: made.id, name: made.name, category: parent.name }) : json({ error: r.status, why: made }, 502);
      }
      return json({ error: "no such category" }, 404);
    }
    // The server's categories and channels as the bot sees them (same token): GET /channels, each with its id, name, type and category.
    if (url.pathname === "/channels" && req.method === "GET") {
      if (!allowed(req, env)) return json({ error: "no" }, 403);
      const call = (path) => fetch(`https://discord.com/api/v10${path}`, { headers: { authorization: `Bot ${env.STREAMLAH_DISCORD_BOT_TOKEN}` } }).then((r) => (r.ok ? r.json() : []));
      const out = [];
      for (const g of await call("/users/@me/guilds")) out.push({ guild: g.name, channels: (await call(`/guilds/${g.id}/channels`)).map((c) => ({ id: c.id, name: c.name, type: c.type, parent: c.parent_id, position: c.position })) });
      return json(out);
    }
    // A message pinned (or with unpin=1 unpinned) in a channel or thread as the bot (same token): POST /pin?channel=<id>&message=<id>.
    if (url.pathname === "/pin" && req.method === "POST") {
      if (!allowed(req, env)) return json({ error: "no" }, 403);
      const ch = (url.searchParams.get("channel") || "").replace(/\D/g, ""), m = (url.searchParams.get("message") || "").replace(/\D/g, "");
      if (!ch || !m) return json({ error: "channel and message" }, 400);
      const r = await fetch(`https://discord.com/api/v10/channels/${ch}/pins/${m}`, { method: url.searchParams.get("unpin") === "1" ? "DELETE" : "PUT", headers: { authorization: `Bot ${env.STREAMLAH_DISCORD_BOT_TOKEN}` } });
      return r.ok ? json({ ok: true, channel: ch, message: m }) : json({ error: r.status, why: await r.text() }, 502);
    }
    // A post for later (same token): POST /later?at=<ISO time>&channel=<Discord's id> with a form of text and file0, for Telegram's group too;
    // GET /later says what waits and what came of the last one, DELETE /later calls it off.
    if (url.pathname === "/later") {
      if (!allowed(req, env)) return json({ error: "no" }, 403);
      if (req.method === "DELETE") return json(await forget(env));
      if (req.method !== "POST") return json(await waiting(env));
      const r = await keep(env, url.searchParams.get("at"), url.searchParams.get("channel"), await req.formData());
      return json(r.body, r.status);
    }
    // A post with pictures as the bot (same token): POST /post-files?channel=<id>[&title=<a forum post's title>] with a form of
    // text and files (file0, file1…, up to 10, Discord's). In a forum channel, title makes a new post (a thread) of it.
    if (url.pathname === "/post-files" && req.method === "POST") {
      if (!allowed(req, env)) return json({ error: "no" }, 403);
      const ch = (url.searchParams.get("channel") || "").replace(/\D/g, ""), title = (url.searchParams.get("title") || "").trim();
      const form = await req.formData(), content = String(form.get("text") || "").trim();
      const files = [...form.entries()].filter(([k, v]) => /^file\d+$/.test(k) && typeof v !== "string").slice(0, 10).map(([, v]) => v);
      if (!ch || (!content && !files.length)) return json({ error: "channel and text or files" }, 400);
      if (content.length > 2000) return json({ error: "longer than 2000", length: content.length }, 400);
      const message = { content, allowed_mentions: { parse: [] }, attachments: files.map((f, i) => ({ id: i, filename: f.name })) };
      const out = new FormData();
      out.append("payload_json", JSON.stringify(title ? { name: title.slice(0, 100), message } : message));
      files.forEach((f, i) => out.append(`files[${i}]`, f, f.name));
      const r = await fetch(`https://discord.com/api/v10/channels/${ch}/${title ? "threads" : "messages"}`, { method: "POST", headers: { authorization: `Bot ${env.STREAMLAH_DISCORD_BOT_TOKEN}` }, body: out });
      const m = await r.json().catch(() => ({}));
      return r.ok ? json({ ok: true, id: m.id, ...(title && { thread: m.id, message: m.message?.id }) }) : json({ error: r.status, why: m }, 502);
    }
    // A message posted in a channel as the bot (same token): POST /post?channel=<id>[&message=<id> to edit one], its text the body (up to 2000 characters, Discord's).
    if (url.pathname === "/post" && req.method === "POST") {
      if (!allowed(req, env)) return json({ error: "no" }, 403);
      const ch = (url.searchParams.get("channel") || "").replace(/\D/g, ""), content = (await req.text()).trim();
      if (!ch || !content) return json({ error: "channel and text" }, 400);
      if (content.length > 2000) return json({ error: "longer than 2000", length: content.length }, 400);
      // With message: that message of the bot's edited to this text instead.
      const mid = (url.searchParams.get("message") || "").replace(/\D/g, "");
      // With reply=<message id>: posted as a reply to that message (its author not pinged).
      const reply = (url.searchParams.get("reply") || "").replace(/\D/g, "");
      const r = await fetch(`https://discord.com/api/v10/channels/${ch}/messages${mid ? `/${mid}` : ""}`, { method: mid ? "PATCH" : "POST", headers: { authorization: `Bot ${env.STREAMLAH_DISCORD_BOT_TOKEN}`, "content-type": "application/json" }, body: JSON.stringify({ content, allowed_mentions: { parse: [] }, flags: 4, ...(reply && !mid && { message_reference: { message_id: reply, fail_if_not_exists: false } }) }) });
      const m = await r.json().catch(() => ({}));
      return r.ok ? json({ ok: true, id: m.id }) : json({ error: r.status, why: m }, 502);
    }
    // A role's permissions given (same token): POST /role?name=Moderator&add=create-expressions,manage-expressions; without add, the role and the bot's own roles are shown.
    // make=1 makes it where it isn't (no permissions); give=<member's name> gives it to them; color, hoist and top dress it. // Only the permissions named here can be given. The bot needs Manage Roles, a role above that one, and the permissions it gives (Discord's rule).
    if (url.pathname === "/role" && req.method === "POST") {
      if (!allowed(req, env)) return json({ error: "no" }, 403);
      const BITS = { "create-expressions": 1n << 43n, "manage-expressions": 1n << 30n, "manage-messages": 1n << 13n, "manage-threads": 1n << 34n, "moderate-members": 1n << 40n };
      const want = (url.searchParams.get("name") || "").trim().toLowerCase(), add = (url.searchParams.get("add") || "").split(",").map((s) => s.trim().toLowerCase()).filter(Boolean);
      const make = url.searchParams.get("make") === "1", give = (url.searchParams.get("give") || "").trim();
      const bad = add.filter((a) => !BITS[a]);
      if (!want || bad.length) return json({ error: "name, and add of: " + Object.keys(BITS).join(", "), bad }, 400);
      const call = (path, method = "GET", body) => fetch(`https://discord.com/api/v10${path}`, { method, headers: { authorization: `Bot ${env.STREAMLAH_DISCORD_BOT_TOKEN}`, "content-type": "application/json" }, body: body && JSON.stringify(body) });
      const plain = (s) => (s || "").toLowerCase().replace(/[^\p{L}\p{N}]+/gu, " ").trim();
      const has = (p) => Object.keys(BITS).filter((k) => (BigInt(p) & BITS[k]) !== 0n);
      const me = await call("/users/@me").then((r) => r.json()).catch(() => ({}));
      for (const g of await call("/users/@me/guilds").then((r) => (r.ok ? r.json() : []))) {
        const roles = await call(`/guilds/${g.id}/roles`).then((r) => (r.ok ? r.json() : []));
        let role = roles.find((x) => plain(x.name) === plain(want)) || (!make && roles.find((x) => plain(x.name).includes(plain(want))));
        // make=1: a role of that exact name made where none is, with no permissions (a name to wear, as the server's fun roles).
        if (!role && make) {
          const r = await call(`/guilds/${g.id}/roles`, "POST", { name: url.searchParams.get("name").trim(), permissions: "0", mentionable: false, hoist: false });
          role = await r.json().catch(() => ({}));
          if (!r.ok) return json({ error: r.status, why: role }, 502);
          role.made = true;
        }
        if (!role) continue;
        // give=<name>: that member (found by their name on the server) given the role.
        if (give) {
          const found = await call(`/guilds/${g.id}/members/search?query=${encodeURIComponent(give)}&limit=10`).then((r) => (r.ok ? r.json() : []));
          const who = found.find((m) => [m.nick, m.user?.global_name, m.user?.username].some((n) => plain(n) === plain(give))) || (found.length === 1 && found[0]);
          if (!who) return json({ error: "no such member", give, found: found.map((m) => m.user?.global_name || m.user?.username) }, 404);
          const r = await call(`/guilds/${g.id}/members/${who.user.id}/roles/${role.id}`, "PUT");
          return r.ok || r.status === 204 ? json({ ok: true, role: role.name, made: !!role.made, given: who.user.global_name || who.user.username }) : json({ error: r.status, why: await r.text() }, 502);
        }
        // color=<hex>, hoist=1|0 (its own section in the member list), top=1 (just under the bot's own role, the highest it may place one).
        const color = (url.searchParams.get("color") || "").replace(/[^0-9a-f]/gi, ""), hoist = url.searchParams.get("hoist"), top = url.searchParams.get("top") === "1";
        if (color || hoist) {
          const r = await call(`/guilds/${g.id}/roles/${role.id}`, "PATCH", { ...(color && { color: parseInt(color, 16) }), ...(hoist && { hoist: hoist === "1" }) });
          if (!r.ok) return json({ error: r.status, why: await r.text() }, 502);
        }
        if (top) {
          const mine = await call(`/guilds/${g.id}/members/${me.id}`).then((r) => r.json()).catch(() => ({}));
          const highest = Math.max(...roles.filter((x) => (mine.roles || []).includes(x.id)).map((x) => x.position));
          const r = await call(`/guilds/${g.id}/roles`, "PATCH", [{ id: role.id, position: highest - 1 }]);
          if (!r.ok) return json({ error: r.status, why: await r.text() }, 502);
        }
        if (color || hoist || top) {
          const now = await call(`/guilds/${g.id}/roles`).then((r) => r.json());
          return json({ ok: true, role: role.name, roles: now.sort((x, y) => y.position - x.position).map((x) => `${x.position} ${x.name}${x.color ? " #" + x.color.toString(16).padStart(6, "0") : ""}${x.hoist ? " (own section)" : ""}`) });
        }
        if (role.made && !add.length) return json({ ok: true, made: true, role: role.name, id: role.id });
        const mine = await call(`/guilds/${g.id}/members/${me.id}`).then((r) => r.json()).catch(() => ({}));
        const botRoles = roles.filter((x) => (mine.roles || []).includes(x.id)).map((x) => ({ name: x.name, position: x.position, admin: (BigInt(x.permissions) & 8n) !== 0n, manageRoles: (BigInt(x.permissions) & (1n << 28n)) !== 0n }));
        const shown = { server: g.name, role: role.name, position: role.position, has: has(role.permissions), bot: botRoles };
        if (!add.length) return json(shown);
        const perms = add.reduce((p, a) => p | BITS[a], BigInt(role.permissions));
        const r = await call(`/guilds/${g.id}/roles/${role.id}`, "PATCH", { permissions: perms.toString() });
        const done = await r.json().catch(() => ({}));
        return r.ok ? json({ ok: true, ...shown, has: has(done.permissions) }) : json({ error: r.status, why: done, ...shown }, 502);
      }
      return json({ error: "no such role" }, 404);
    }
    // A thread or channel read back, oldest first (same token): a bug's conversation, for whoever works on it.
    // With before=<message id>: the 100 before that one, to read further back.
    if (url.pathname === "/read" && req.method === "GET") {
      if (!allowed(req, env)) return json({ error: "no" }, 403);
      const ch = (url.searchParams.get("channel") || "").replace(/\D/g, "");
      if (!ch) return json({ error: "channel" }, 400);
      const call = (path) => fetch(`https://discord.com/api/v10${path}`, { headers: { authorization: `Bot ${env.STREAMLAH_DISCORD_BOT_TOKEN}` } });
      const info = await call(`/channels/${ch}`).then((r) => r.json()).catch(() => null);
      const before = (url.searchParams.get("before") || "").replace(/\D/g, "");
      const r = await call(`/channels/${ch}/messages?limit=100${before ? `&before=${before}` : ""}`);
      if (!r.ok) return json({ error: r.status, why: await r.text() }, 502);
      // A forwarded message carries its text and files in message_snapshots; a sticker or a reply is said too, so no message reads blank.
      const one = (m) => ({ text: m.content, files: (m.attachments || []).map((x) => x.url), embeds: (m.embeds || []).map((e) => [e.title, e.description, e.url, e.image?.url, e.video?.url].filter(Boolean).join(": ")) });
      const messages = (await r.json()).reverse().map((m) => {
        const own = one(m), fwd = (m.message_snapshots || []).map((x) => one(x.message || {}));
        return { id: m.id, at: m.timestamp, by: m.author?.global_name || m.author?.username, ...own, ...(fwd.length && { forwarded: fwd }), ...(m.sticker_items?.length && { stickers: m.sticker_items.map((x) => x.name) }), ...(m.referenced_message && { replyTo: m.referenced_message.content }), ...(m.type && { type: m.type }), ...(!own.text && !own.files.length && !own.embeds.length && !fwd.length && { holds: Object.keys(m).filter((k) => m[k] && (!Array.isArray(m[k]) || m[k].length) && typeof m[k] === "object" && !["author", "mentions", "mention_roles"].includes(k)) }) };
      });
      // Its text comes only with the Message Content intent (flags 1<<18 or 1<<19): said, so a blank read is understood.
      const app = await call("/applications/@me").then((r) => r.json()).catch(() => null);
      return json({ name: info?.name, app: app && { name: app.name, content: ((app.flags ?? 0) & (3 << 18)) !== 0 }, messages });
    }
    if (url.pathname === "/announce" && req.method === "POST") return allowed(req, env) ? json(await announce(env, { force: url.searchParams.get("force") === "1", only: url.searchParams.get("only") })) : json({ error: "no" }, 403);
    if (url.pathname === "/preview") {
      if (!allowed(req, env)) return json({ error: "no" }, 403);
      const rel = await latest();
      return json(rel ? messages(rel, env.STREAMLAH_DISCORD_BUGS) : { error: "no release yet" });
    }
    return new Response("Streamlah Assistant", { headers: { "content-type": "text/plain" } });
  },
};
