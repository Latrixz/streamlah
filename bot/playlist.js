/**
 * Playlists sent by link. Two kinds, and neither can be read here: what opens them is after the link's #, which a browser
 * keeps to itself and never sends.
 *
 * A copy: POST /playlist { sealed } from the app keeps the playlist as it was then, sealed on the device, under a code of six
 * letters; the link is /playlist/<code>#<key>, its page opens streamlah://playlist?code=…&k=…, and the app reads
 * /playlist/<code>.json. Kept a year.
 * An invite to fill one together: /fill#<list>.<key>.<secret>; nothing of it is kept here (the sync server has the list,
 * sync/lists.js), and its page opens streamlah://fill?code=….
 */
import { GUIDE, SHORT, REPO, esc } from "./telegram.js";
import { codeFor, codeOf } from "./pack.js";

export const MADE_MOST = 20; // an hour, from one address
export const SEALED_MOST = 400 * 1024;
const KEPT = 365 * 24 * 3600; // s

export const link = (code) => `https://${SHORT}/playlist/${code}`;

/** POST /playlist: { sealed } → { code } or { error: playlist | large | many }. */
export async function make(env, req) {
  const raw = await req.text().catch(() => "");
  if (raw.length > SEALED_MOST + 100) return { status: 413, body: { error: "large" } };
  let sealed; try { sealed = JSON.parse(raw)?.sealed; } catch {}
  if (typeof sealed !== "string" || !/^[\w+/=-]{40,}$/.test(sealed)) return { status: 400, body: { error: "playlist" } };
  const ipKey = `playlist:ip:${req.headers.get("cf-connecting-ip") || "?"}`, times = Number(await env.STATE.get(ipKey)) || 0;
  if (times >= MADE_MOST) return { status: 429, body: { error: "many" } };
  for (let salt = 0; salt < 6; salt++) {
    const code = await codeFor(sealed, salt), had = await env.STATE.get(`playlist:${code}`);
    if (had && had !== sealed) continue;
    await env.STATE.put(`playlist:${code}`, sealed, { expirationTtl: KEPT });
    await env.STATE.put(ipKey, String(times + 1), { expirationTtl: 3600 });
    return { status: 200, body: { code } };
  }
  return { status: 503, body: { error: "playlist" } };
}

/** A page whose button opens the app with what is after the link's # ([want], as a pattern; $1 is where it goes in [deep]). */
function page(head, about, want, deep) {
  return new Response(`<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="robots" content="noindex"><meta name="referrer" content="no-referrer">
<title>${esc(head)} · Streamlah</title>
<meta property="og:title" content="${esc(head)}"><meta property="og:description" content="${esc(about)}"><meta property="og:site_name" content="Streamlah">
<meta property="og:image" content="https://raw.githubusercontent.com/${REPO}/main/brand/icon-1024.png"><meta name="theme-color" content="#c6f04e">
<style>body{font:16px system-ui,sans-serif;background:#0b0c0f;color:#f3efe6;display:grid;place-items:center;min-height:100vh;margin:0;text-align:center}
main{padding:24px;max-width:28em}h1{font-size:1.5rem;margin:0 0 .4em}p{color:#a7a9b0;line-height:1.5}p a{color:#c6f04e}
a.b{display:inline-block;background:#c6f04e;color:#0b0c0f;font-weight:600;text-decoration:none;padding:14px 26px;border-radius:26px;margin:.4em 0}[hidden]{display:none!important}</style>
<main><h1>🎵 ${esc(head)}</h1><p>${esc(about)}</p>
<a class="b" id="open" hidden>Open in Streamlah</a><p id="cut">This link isn't whole. Ask for it again.</p>
<p>No Streamlah yet? <a href="${GUIDE}">Get it here</a>, then open this page again. It takes the newest version.</p></main>
<script>function go(){const m=${want}.exec(location.hash),a=document.getElementById("open");a.hidden=!m;document.getElementById("cut").hidden=!!m;if(m)a.href=${JSON.stringify(deep)}+m[1]}go();addEventListener("hashchange",go)</script></html>`,
  { headers: { "content-type": "text/html; charset=utf-8", "cache-control": "public, max-age=3600" } });
}

/** GET /playlist/<code> and /playlist/<code>.json. */
export async function show(env, rest) {
  const json = rest.endsWith(".json"), code = codeOf((json ? rest.slice(0, -5) : rest).replace(/\/+$/, ""));
  const kept = code && await env.STATE.get(`playlist:${code}`);
  if (!kept) return new Response(json ? JSON.stringify({ error: "gone" }) : "No such playlist, or its link is over", { status: 404, headers: { "content-type": json ? "application/json" : "text/plain; charset=utf-8" } });
  if (json) return new Response(JSON.stringify({ sealed: kept }), { headers: { "content-type": "application/json" } });
  return page("A playlist for you", "Open it in Streamlah to have your own copy", "/^#([\\w-]{43})$/", `streamlah://playlist?code=${code}&k=`);
}

/** GET /fill: the invite to a playlist friends fill together. */
export const fill = () => page("Fill a playlist with me", "Open it in Streamlah, and add your songs to it", "/^#([\\w-]{8,40}\\.[\\w-]{43}\\.[\\w-]{16,64})$/", "streamlah://fill?code=");
