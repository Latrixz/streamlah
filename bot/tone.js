/**
 * Music's sounds and player's looks sent by link: GET /sound/<code> and GET /look/<code>, a page a chat app previews and which opens Streamlah
 * on it (streamlah://sound?code=…, streamlah://look?code=…). All of it is in the code itself, made by the app (ToneCode in MusicTones.kt):
 * "1", a letter that says the rest is whole, the choices, a dot, and the name in base64url. Nothing is kept here.
 */
import { GUIDE, esc as text } from "./telegram.js";
import { plain } from "./party.js";

const esc = (s) => text(s).replace(/"/g, "&quot;").replace(/'/g, "&#39;");
const L = "0123456789abcdefghijklmnopqrstuvwxyz";
/** What each is, on its page. */
const KINDS = { sound: ["A sound for Music", "An equaliser and effect for your songs"], look: ["A look for Music's player", "How the player looks while your songs play"] };

/** Its name, "" where it has none; null where the code isn't whole or isn't one of these. */
export function nameOf(kind, code) {
  if (code.length < 4 || code.length > 400 || !(kind === "sound" ? /^1[0-9a-z][0-9a-z_]{13,15}(-[0-9a-z_]{2,120})?\.[\w-]*$/ : /^1[0-9a-z][0-9a-z_]{4}([0-9a-f]{6})?\.[\w-]*$/).test(code)) return null;
  const rest = code.slice(2); let n = 7; for (const c of rest) n = (n * 31 + c.charCodeAt(0)) & 0xffff;
  if (L[n % 36] !== code[1]) return null;
  try {
    const b = atob(rest.slice(rest.indexOf(".") + 1).replace(/-/g, "+").replace(/_/g, "/"));
    return plain(new TextDecoder("utf-8", { fatal: true }).decode(Uint8Array.from(b, (c) => c.charCodeAt(0))), 60) || "";
  } catch { return null; }
}

/** GET /sound/<code>, GET /look/<code>. */
export function show(kind, rest) {
  const code = rest.replace(/\/+$/, ""), name = nameOf(kind, code), [what, about] = KINDS[kind];
  if (name === null) return new Response("This link isn't whole. Ask for it again.", { status: 404, headers: { "content-type": "text/plain; charset=utf-8" } });
  const head = name || what;
  return new Response(`<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="robots" content="noindex"><meta name="referrer" content="no-referrer">
<title>${esc(head)} · Streamlah</title>
<meta property="og:title" content="${esc(head)}"><meta property="og:description" content="${esc(what)} · Open it in Streamlah"><meta property="og:site_name" content="Streamlah">
<meta property="og:image" content="https://raw.githubusercontent.com/Latrixz/streamlah/main/brand/icon-1024.png"><meta name="theme-color" content="#c6f04e">
<style>body{font:16px system-ui,sans-serif;background:#0b0c0f;color:#f3efe6;display:grid;place-items:center;min-height:100vh;margin:0;text-align:center}
main{padding:24px;max-width:28em}h1{font-size:1.5rem;margin:.4em 0 .2em;overflow-wrap:anywhere}p{color:#a9a69c;line-height:1.5}a{color:#c6f04e}
a.b{display:inline-block;background:#c6f04e;color:#0b0c0f;font-weight:700;text-decoration:none;border-radius:999px;padding:14px 28px;margin:18px 0}</style>
<main><p>${esc(what)}</p><h1>${esc(head)}</h1><p>${esc(about)}</p>
<a class="b" href="streamlah://${kind}?code=${esc(code)}">Open in Streamlah</a>
<p>No Streamlah yet? <a href="${GUIDE}">Get it here</a>, then open this page again.</p></main></html>`, { headers: { "content-type": "text/html; charset=utf-8", "cache-control": "public, max-age=3600" } });
}
