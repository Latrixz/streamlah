/**
 * Titles sent by link: POST /title from the app keeps what a person shares of one film, show, manga or novel (its name, year,
 * kind and poster, where it is on its source, and the list its extension comes from) under a code of six letters; GET
 * /title/<code> is its page, which a chat app previews and which opens Streamlah on the title (streamlah://title?code=…), and
 * GET /title/<code>.json what the app reads.
 *
 * Anyone can make one (the app carries no secret), so what comes is held short, as a shared set's is (pack.js). The same title
 * gives the same code. Kept a year after it was last shared.
 */
import { GUIDE, SHORT, esc as text } from "./telegram.js";
import { plain } from "./party.js";
import { codeFor, codeOf } from "./pack.js";

export const MADE_MOST = 60; // an hour
export const BODY_MOST = 8 * 1024;
/** As words of the page or inside an attribute's quotes. */
const esc = (s) => text(s).replace(/"/g, "&quot;").replace(/'/g, "&#39;");
const KEPT = 365 * 24 * 3600; // s
/** The app's kinds of title that can be shared, and what each is called on its page. */
const TYPES = { Movie: "Film", AnimeMovie: "Anime film", TvSeries: "Series", AsianDrama: "Drama", Anime: "Anime", OVA: "Anime", Cartoon: "Cartoon", Documentary: "Documentary", Manga: "Manga", Novel: "Novel" };
/** The app the links open by themselves on Android, and the certificate its releases are signed with (public: it is in every APK). */
const APP = "com.streamlah.app";
const CERTIFICATE = "CA:E5:5B:88:D1:BA:FD:58:75:51:0D:24:E1:27:94:DF:DF:53:92:3F:4D:72:C2:A5:D0:59:24:AD:F4:51:35:52";

export const link = (code) => `https://${SHORT}/title/${code}`;
export const deep = (code) => `streamlah://title?code=${code}`;

/** A web address with no spaces or sign-in in it, not too long; else null. */
function address(u, most) {
  const s = String(u ?? "").trim();
  if (!s || s.length > most || /\s/.test(s)) return null;
  try { const a = new URL(s); return /^https?:$/.test(a.protocol) && !a.username && !a.password ? s : null; } catch { return null; }
}
/** A word of the source's own (its name, a title's place on it): as it is, or null where it can't be one. */
const word = (s, most) => { const t = typeof s === "string" ? s.trim() : ""; return t && t.length <= most && !/[\u0000-\u001f\u007f]/.test(t) ? t : null; };
/** A title's place on its source: never a file of a device, nor a torrent. */
const place = (s) => { const t = word(s, 2000); return t && !/^(file|content|magnet|javascript|data):/i.test(t) && !/^[a-z]:[\\/]/i.test(t) ? t : null; };

/** What the app sent, held to what may be kept; or { error }. */
export function asked(o) {
  const name = plain(o?.name, 160);
  if (!name) return { error: "title" };
  const t = { v: 1, name };
  if (Number.isInteger(o.year) && o.year >= 1800 && o.year <= 3000) t.year = o.year;
  if (Object.hasOwn(TYPES, o.type)) t.type = o.type;
  const poster = address(o.poster, 600), url = place(o.url), source = word(o.source, 120), site = address(o.site, 300);
  if (poster) t.poster = poster;
  // Where it is: only with its source, as neither says anything alone.
  if (url && source) {
    t.url = url; t.source = source;
    if (o.byId === true) { t.byId = true; if (/^tt\d{1,12}$/.test(o.imdb)) t.imdb = o.imdb; }
    if (site) t.site = site;
    const repo = address(o.repo, 500), plugin = word(o.plugin, 200);
    if (repo && plugin) { t.repo = repo; t.plugin = plugin; }
  }
  return t;
}

/** POST /title: a title → { code, link } or { error: title | large | many }. */
export async function make(env, req) {
  const raw = await req.text().catch(() => "");
  if (raw.length > BODY_MOST) return { status: 413, body: { error: "large" } };
  let o; try { o = JSON.parse(raw); } catch { return { status: 400, body: { error: "title" } }; }
  const t = asked(o);
  if (t.error) return { status: 400, body: t };
  const ipKey = `title:ip:${req.headers.get("cf-connecting-ip") || "?"}`, times = Number(await env.STATE.get(ipKey)) || 0;
  if (times >= MADE_MOST) return { status: 429, body: { error: "many" } };
  const kept = JSON.stringify(t);
  for (let salt = 0; salt < 6; salt++) {
    const code = await codeFor(kept, salt), had = await env.STATE.get(`title:${code}`);
    if (had && had !== kept) continue;
    await env.STATE.put(`title:${code}`, kept, { expirationTtl: KEPT });
    await env.STATE.put(ipKey, String(times + 1), { expirationTtl: 3600 });
    return { status: 200, body: { code, link: link(code) } };
  }
  return { status: 503, body: { error: "title" } };
}

/** What it is in a few words: "Drama · 2024". */
export const says = (t) => [TYPES[t.type], t.year].filter(Boolean).join(" · ");

/** GET /title/<code>: its poster and name, a button that opens it in the app, and where to get the app; with a preview for chat apps. */
export function page(code, t) {
  const head = t.year ? `${t.name} (${t.year})` : t.name, about = [TYPES[t.type], "Open it in Streamlah"].filter(Boolean).join(" · ");
  const poster = t.poster?.startsWith("https://") ? t.poster : null;
  const picture = poster ?? "https://raw.githubusercontent.com/Latrixz/streamlah/main/brand/icon-1024.png";
  return `<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="robots" content="noindex"><meta name="referrer" content="no-referrer">
<title>${esc(head)} · Streamlah</title>
<meta property="og:title" content="${esc(head)}"><meta property="og:description" content="${esc(about)}"><meta property="og:site_name" content="Streamlah">
<meta property="og:image" content="${esc(picture)}"><meta name="theme-color" content="#c6f04e">
<style>body{font:16px system-ui,sans-serif;background:#0b0c0f;color:#f3efe6;display:grid;place-items:center;min-height:100vh;margin:0;text-align:center}
main{padding:24px;max-width:28em}img{width:180px;border-radius:14px;background:#17181d}h1{font-size:1.5rem;margin:.8em 0 .2em;overflow-wrap:anywhere}
a.b{display:inline-block;background:#c6f04e;color:#0b0c0f;font-weight:600;text-decoration:none;padding:14px 26px;border-radius:26px;margin-top:.6em}
p{color:#a7a9b0;line-height:1.5}p a{color:#c6f04e}</style>
<main>${poster ? `<img src="${esc(poster)}" alt="">` : ""}<h1>${esc(t.name)}</h1><p>${esc(says(t))}</p>
<a class="b" href="${deep(code)}">Open in Streamlah</a>
<p>No Streamlah yet? <a href="${GUIDE}">Get it here</a>, then open this page again.${t.source && t.repo ? `<br>It is on ${esc(plain(t.source, 80))}: Streamlah offers to install it where it is missing.` : ""}</p></main></html>`;
}

/** GET /title/<code> and /title/<code>.json. */
export async function show(env, rest) {
  const json = rest.endsWith(".json"), code = codeOf((json ? rest.slice(0, -5) : rest).replace(/\/+$/, ""));
  const kept = code && await env.STATE.get(`title:${code}`);
  if (!kept) return new Response(json ? JSON.stringify({ error: "gone" }) : "No such title, or its link is over", { status: 404, headers: { "content-type": json ? "application/json" : "text/plain; charset=utf-8" } });
  if (json) return new Response(JSON.stringify({ code, ...JSON.parse(kept) }), { headers: { "content-type": "application/json", "cache-control": "public, max-age=300" } });
  return new Response(page(code, JSON.parse(kept)), { headers: { "content-type": "text/html; charset=utf-8" } });
}

/** GET /.well-known/assetlinks.json: Android opens a title's link in the app at once, not its page, where the app is installed. */
export const assetLinks = () => [{ relation: ["delegate_permission/common.handle_all_urls"], target: { namespace: "android_app", package_name: APP, sha256_cert_fingerprints: [CERTIFICATE] } }];
