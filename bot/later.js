/**
 * One post with a picture, kept until its time and then sent once to Telegram and a Discord channel (a greeting at midnight).
 * The cron (every 20 minutes, on the minute) sends it, so a time at :00, :20 or :40 is kept to.
 * Kept in KV: "later" (what, when, where it still has to go) and "later:pic" (the picture); "laterDone" is what came of the last one.
 */
const TRIES = 3;

/** Keeps [form]'s text and file0 for [at] (ISO time), in place of one already waiting. */
export async function keep(env, at, channel, form, now = Date.now()) {
  const time = Date.parse(at || ""), text = String(form.get("text") || "").trim(), pic = form.get("file0");
  const ch = String(channel || "").replace(/\D/g, "");
  if (!(time > now)) return { status: 400, body: { error: "at: a time to come, as 2027-01-01T00:00:00+08:00" } };
  if (!ch || !text || !pic || typeof pic === "string") return { status: 400, body: { error: "channel, text and file0" } };
  if (text.length > 1024) return { status: 400, body: { error: "longer than 1024 (Telegram's, under a picture)", length: text.length } };
  const post = { at: new Date(time).toISOString(), text, channel: ch, name: pic.name || "picture.png", type: pic.type || "image/png", left: ["telegram", "discord"], tries: 0 };
  await env.STATE.put("later:pic", await pic.arrayBuffer());
  await env.STATE.put("later", JSON.stringify(post));
  return { status: 200, body: { ok: true, ...post } };
}

export const waiting = async (env) => ({ waiting: JSON.parse(await env.STATE.get("later") || "null"), last: JSON.parse(await env.STATE.get("laterDone") || "null") });
export async function forget(env) { await env.STATE.delete("later"); await env.STATE.delete("later:pic"); return { ok: true }; }

async function send(env, to, post, pic, chat) {
  const form = new FormData(), file = new Blob([pic], { type: post.type });
  let r;
  if (to === "telegram") {
    form.append("chat_id", chat); form.append("caption", post.text); form.append("photo", file, post.name);
    r = await fetch(`https://api.telegram.org/bot${env.STREAMLAH_BOT_TOKEN}/sendPhoto`, { method: "POST", body: form });
  } else {
    form.append("payload_json", JSON.stringify({ content: post.text, allowed_mentions: { parse: [] }, attachments: [{ id: 0, filename: post.name }] }));
    form.append("files[0]", file, post.name);
    r = await fetch(`https://discord.com/api/v10/channels/${post.channel}/messages`, { method: "POST", headers: { authorization: `Bot ${env.STREAMLAH_DISCORD_BOT_TOKEN}` }, body: form });
  }
  const m = await r.json().catch(() => ({}));
  return r.ok ? { ok: true, id: m.id || m.result?.message_id } : { ok: false, status: r.status, why: m.description || m.message };
}

/** Sends what is due. One that was refused is tried again at the next runs; one whose answer never came isn't, as it may have gone out. */
export async function due(env, chat, now = Date.now()) {
  const post = JSON.parse(await env.STATE.get("later") || "null");
  if (!post || Date.parse(post.at) > now) return null;
  const pic = await env.STATE.get("later:pic", "arrayBuffer");
  await env.STATE.delete("later"); // claimed before anything is sent
  if (!pic) { await env.STATE.put("laterDone", JSON.stringify({ at: post.at, error: "no picture" })); return null; }
  const came = Object.fromEntries(await Promise.all(post.left.map(async (to) => [to, await send(env, to, post, pic, chat).catch((e) => ({ ok: false, unsure: true, why: e.message }))])));
  const left = post.left.filter((to) => !came[to].ok && !came[to].unsure), tries = post.tries + 1;
  const results = { ...post.results, ...came };
  await env.STATE.put("laterDone", JSON.stringify({ at: post.at, sent: new Date(now).toISOString(), tries, results }));
  if (left.length && tries < TRIES) await env.STATE.put("later", JSON.stringify({ ...post, left, tries, results }));
  else await env.STATE.delete("later:pic");
  return results;
}
