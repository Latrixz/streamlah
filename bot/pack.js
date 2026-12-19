/**
 * Shared sets of extensions: POST /pack from the app keeps what a person chose to share (the addresses of their lists of
 * extensions of every kind, the extensions they installed from each, Stremio add-ons, Nuvio lists, music sources, Live TV
 * playlists and websites with what the app found of them) under a code of six letters; GET /pack/<code> is its page, which opens StreamLah on it
 * (streamlah://pack?code=…), and GET /pack/<code>.json what the app reads.
 *
 * Anyone can make one (the app carries no secret), so what comes is held short: addresses only (http, https), names cut
 * and plain, at most so many of each, one address at most [MADE_MOST] an hour. The same set gives the same code (from its
 * hash), so sharing it again makes nothing new. Kept with no end, as a link sent to family should still work next year.
 */
import { GUIDE, SHORT, esc } from "./telegram.js";
import { plain } from "./party.js";

const CODE = /^[A-HJ-NP-Z2-9]{6}$/;
const LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
export const MADE_MOST = 20; // an hour
export const BODY_MOST = 96 * 1024;
const KINDS = new Set(["CloudStream", "SkyStream", "Manga", "Aniyomi", "Novels", "Mangayomi", "Vega", "Yorin", "Aidoku", "Kotatsu"]);

export const link = (code) => `https://${SHORT}/pack/${code}`;
export const deep = (code) => `streamlah://pack?code=${code}`;
export const pretty = (code) => code.slice(0, 3) + " " + code.slice(3);
export const codeOf = (raw) => { const c = String(raw ?? "").toUpperCase().replace(/[\s-]/g, ""); return CODE.test(c) ? c : null; };

/** An address as it may be kept: http or https, no spaces, not too long; else null. */
function address(u) {
  const s = String(u ?? "").trim();
  if (s.length > 1000 || /\s/.test(s) || !/^https?:\/\/[^/]+/i.test(s)) return null;
  try { new URL(s); return s; } catch { return null; }
}
const named = (o, most = 80) => { const url = address(o?.url); return url ? { url, name: plain(o?.name, most) } : null; };
const ids = (all, most) => (Array.isArray(all) ? all : []).slice(0, most)
  .map((p) => ({ id: String(p?.id ?? "").trim().slice(0, 160), name: plain(p?.name, 80) })).filter((p) => p.id && !/[\u0000-\u001f]/.test(p.id));

/** What the app found of a website (its search, rows and kind), held to what may be kept: web addresses only, names plain. */
const SITE_KINDS = new Set(["Anime", "TvSeries", "Movie", "AsianDrama"]);
function siteOf(m) {
  if (!m || typeof m !== "object") return undefined;
  const row = (r, choices) => { const url = address(r?.url); if (!url) return null;
    const o = { name: plain(r?.name, 80), url };
    if (choices) { const c = (Array.isArray(r.choices) ? r.choices : []).slice(0, 120).map((x) => row(x, false)).filter(Boolean); if (c.length) o.choices = c; }
    return o; };
  const search = typeof m.search === "string" && m.search.includes("{q}") ? address(m.search.replaceAll("{q}", "QQ"))?.replaceAll("QQ", "{q}") : null;
  const icon = address(m.icon);
  const o = { rows: (Array.isArray(m.rows) ? m.rows : []).slice(0, 60).map((r) => row(r, true)).filter(Boolean) };
  if (search) o.search = search;
  if (icon) o.icon = icon;
  for (const k of ["rendered", "works", "walled", "episodes"]) if (m[k] === true) o[k] = true;
  if (SITE_KINDS.has(m.kind)) o.kind = m.kind;
  return o;
}

/** What the app sent, held to what may be kept; or { error }. */
export function asked(o) {
  if (!o || typeof o !== "object") return { error: "pack" };
  const lists = (Array.isArray(o.lists) ? o.lists : []).slice(0, 100).map((l) => {
    const n = named(l); if (!n) return null;
    return { ...n, kind: KINDS.has(l.kind) ? l.kind : "CloudStream", plugins: ids(l.plugins, 400) };
  }).filter(Boolean);
  const plainList = (all, most) => (Array.isArray(all) ? all : []).slice(0, most).map((x) => named(x)).filter(Boolean);
  const music = (Array.isArray(o.music) ? o.music : []).slice(0, 40).map((l) => { const n = named(l); return n && { ...n, plugins: ids(l.plugins, 200) }; }).filter(Boolean);
  const websites = (Array.isArray(o.websites) ? o.websites : []).slice(0, 40).map((w) => { const n = named(w); if (!n) return null; const site = siteOf(w.site); return site ? { ...n, site } : n; }).filter(Boolean);
  const p = { v: 1, name: plain(o.name, 60), lists, addons: plainList(o.addons, 100), nuvio: plainList(o.nuvio, 40), music, live: plainList(o.live, 60) };
  if (websites.length) p.websites = websites;
  if (!lists.length && !p.addons.length && !p.nuvio.length && !music.length && !p.live.length && !websites.length) return { error: "empty" };
  return p;
}

/** Six letters from the set's hash ([salt] another try where that code holds another set). */
export async function codeFor(text, salt = 0) {
  const h = new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(salt ? `${salt}|${text}` : text)));
  let c = ""; for (let i = 0; i < 6; i++) c += LETTERS[h[i] % 32];
  return c;
}

/** POST /pack: a set → { code, link } or { error: pack | empty | large | many }. */
export async function make(env, req) {
  const raw = await req.text().catch(() => "");
  if (raw.length > BODY_MOST) return { status: 413, body: { error: "large" } };
  let o; try { o = JSON.parse(raw); } catch { return { status: 400, body: { error: "pack" } }; }
  const p = asked(o);
  if (p.error) return { status: 400, body: p };
  const text = JSON.stringify(p);
  const ip = req.headers.get("cf-connecting-ip") || "?";
  for (let salt = 0; salt < 6; salt++) {
    const code = await codeFor(text, salt);
    const had = await env.STATE.get(`pack:${code}`);
    if (had === text) return { status: 200, body: { code, link: link(code) } };
    if (had) continue;
    const ipKey = `pack:ip:${ip}`, times = Number(await env.STATE.get(ipKey)) || 0;
    if (times >= MADE_MOST) return { status: 429, body: { error: "many" } };
    await env.STATE.put(`pack:${code}`, text);
    await env.STATE.put(ipKey, String(times + 1), { expirationTtl: 3600 });
    return { status: 200, body: { code, link: link(code) } };
  }
  return { status: 503, body: { error: "pack" } };
}

/** The set kept under [raw], or null. */
export async function kept(env, raw) {
  const code = codeOf(raw);
  if (!code) return null;
  const t = await env.STATE.get(`pack:${code}`);
  return t ? { code, pack: JSON.parse(t) } : null;
}

/** What the set has, as a few words for a chat app's preview: "3 lists, 24 extensions, 2 Stremio add-ons". */
export function says(p) {
  const n = (k, one, many) => (k ? `${k} ${k === 1 ? one : many}` : null);
  const ext = p.lists.reduce((a, l) => a + l.plugins.length, 0) + p.music.reduce((a, l) => a + l.plugins.length, 0);
  return [n(p.lists.length + p.music.length, "list", "lists"), n(ext, "extension", "extensions"), n(p.addons.length, "Stremio add-on", "Stremio add-ons"),
    n(p.nuvio.length, "Nuvio list", "Nuvio lists"), n(p.live.length, "Live TV playlist", "Live TV playlists"), n((p.websites ?? []).length, "website", "websites")].filter(Boolean).join(", ");
}

/** GET /pack/<code>: what the set has, a button that opens it in the app, and where to get the app; with a preview for chat apps. */
export function page(code, p) {
  const title = p.name ? `${p.name} · Streamlah extensions` : "Streamlah extensions to install";
  const about = `${says(p)}. Open in Streamlah to choose and install them.`;
  const group = (head, rows) => rows.length ? `<h2>${esc(head)}</h2><ul>${rows.map((r) => `<li>${r}</li>`).join("")}</ul>` : "";
  const lists = p.lists.map((l) => `<b>${esc(l.name || l.url)}</b> <i>${esc(l.kind)}</i>${l.plugins.length ? `<br><small>${esc(l.plugins.map((x) => x.name || x.id).join(", "))}</small>` : ""}`);
  const music = p.music.map((l) => `<b>${esc(l.name || l.url)}</b>${l.plugins.length ? `<br><small>${esc(l.plugins.map((x) => x.name || x.id).join(", "))}</small>` : ""}`);
  const names = (all) => all.map((x) => esc(x.name || x.url));
  return `<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>${esc(title)}</title>
<meta property="og:title" content="${esc(title)}"><meta property="og:description" content="${esc(about)}"><meta property="og:site_name" content="Streamlah">
<meta property="og:image" content="https://raw.githubusercontent.com/Latrixz/streamlah/main/brand/icon-1024.png"><meta name="theme-color" content="#c6f04e">
<style>body{font:16px system-ui,sans-serif;background:#0b0c0f;color:#f3efe6;margin:0;display:flex;justify-content:center}
main{padding:28px 22px;max-width:34em;width:100%}h1{font-size:1.5rem;margin:0 0 .3em}.c{font-size:2rem;font-weight:700;letter-spacing:.2em;margin:.3em 0 .7em}
a.b{display:inline-block;background:#c6f04e;color:#0b0c0f;font-weight:600;text-decoration:none;padding:14px 26px;border-radius:26px}
h2{font-size:.85rem;color:#a7a9b0;font-weight:600;margin:1.6em 0 .4em}ul{list-style:none;padding:0;margin:0}li{background:#17181d;border-radius:12px;padding:10px 14px;margin:6px 0;overflow-wrap:anywhere}
i{color:#c6f04e;font-style:normal;font-size:.8rem;margin-left:.4em}small{color:#a7a9b0}p{color:#a7a9b0;line-height:1.5}p a{color:#c6f04e}</style>
<main><h1>🧩 ${esc(p.name || "Extensions to install")}</h1><p>${esc(says(p))}</p><div class="c">${pretty(code)}</div>
<a class="b" href="${deep(code)}">Open in Streamlah</a>
<p>No Streamlah yet? <a href="${GUIDE}">Get it here</a>, then open this page again.<br>In Streamlah you can also enter the code under Settings → Share extensions.</p>
${group("Lists of extensions", lists)}${group("Stremio add-ons", names(p.addons))}${group("Nuvio lists", names(p.nuvio))}${group("Music sources", music)}${group("Live TV playlists", names(p.live))}${group("Websites", names(p.websites ?? []))}
</main></html>`;
}

/** GET /pack/<code> and /pack/<code>.json. */
export async function show(env, rest) {
  const json = rest.endsWith(".json");
  const k = await kept(env, json ? rest.slice(0, -5) : rest);
  if (!k) return new Response(json ? JSON.stringify({ error: "gone" }) : "No such code", { status: 404, headers: { "content-type": json ? "application/json" : "text/plain; charset=utf-8" } });
  if (json) return new Response(JSON.stringify({ code: k.code, ...k.pack }), { headers: { "content-type": "application/json", "cache-control": "public, max-age=300" } });
  return new Response(page(k.code, k.pack), { headers: { "content-type": "text/html; charset=utf-8" } });
}
