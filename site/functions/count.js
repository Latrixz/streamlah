// Adds one to the day's count of a thing: {"what":"android","from":"discord"}. Only words of these two lists are kept, with the day:
// no address, no device, no cookie, nothing that says who. Who asks not to be tracked (Sec-GPC, DNT) isn't counted.
export const WHAT = ["visit", "film", "film-end", "android", "tv", "iphone", "mac", "windows", "linux"];
export const FROM = ["discord", "telegram", "google", "reddit", "github", "youtube", "x", "facebook", "tiktok", "search", "other", "direct"];
const BOT = /bot|crawl|spider|slurp|preview|headless|lighthouse|curl|wget|python/i;
/** The day it is in Singapore, as the week's summary counts them (bot/counts.js). */
export const dayOf = (now) => new Date(now + 8 * 3600e3).toISOString().slice(0, 10);

export async function onRequest({ request, env }) {
  const done = (status = 204) => new Response(null, { status, headers: { "cache-control": "no-store" } });
  if (request.method !== "POST") return done(405);
  const url = new URL(request.url), h = request.headers;
  // Safari says "null" here, as the page gives no referrer; there the browser's own word for it is asked.
  if (h.get("origin") !== url.origin && !(h.get("origin") === "null" && h.get("sec-fetch-site") === "same-origin")) return done(403);
  if (/^[^.]+\.streamlah\.pages\.dev$/.test(url.hostname)) return done(); // a preview of the site
  if (h.get("sec-gpc") === "1" || h.get("dnt") === "1" || !h.get("user-agent") || BOT.test(h.get("user-agent"))) return done();
  const text = await request.text();
  let said; try { said = text.length < 100 && JSON.parse(text); } catch {}
  if (!WHAT.includes(said?.what) || !FROM.includes(said.from)) return done(400);
  try {
    await env.COUNTS.prepare("INSERT INTO counts (day, what, came, n) VALUES (?, ?, ?, 1) ON CONFLICT DO UPDATE SET n = n + 1").bind(dayOf(Date.now()), said.what, said.from).run();
  } catch (e) { console.log("count", e?.message); }
  return done();
}
