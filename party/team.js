import { TEAM } from './room.js';

// The team's frames (Founder, Moderator) are worn only by those on the sync server's list (GET /v1/support/team, through the
// service binding SYNC: a worker can't fetch another of the same account by its address), proven by the profile's key:
// the look carries the key (k) and its Ed25519 signature (s) of "streamlah-team|<room code>|<frame>". Neither goes further
// than here (room.js keeps only f and p), so nobody else can copy them.
let teamList = null, teamAt = 0;
async function team(env, now) {
  if (teamList && now - teamAt < 5 * 60_000) return teamList;
  try {
    const r = await env.SYNC.fetch('https://sync/v1/support/team', { headers: { 'x-app': 'streamlah' } });
    if (r.ok) { teamList = (await r.json()).team ?? {}; teamAt = now; }
  } catch {}
  return teamList ?? {};
}
const unb64 = (s) => Uint8Array.from(atob(s.replace(/-/g, '+').replace(/_/g, '/') + '==='.slice((s.length + 3) % 4)), (c) => c.charCodeAt(0));
/** [look] as it may be worn in room [code]: a team frame not proven is taken off. */
export async function teamLook(look, code, env, now = Date.now()) {
  if (typeof look !== 'object' || look === null || !TEAM.has(look.f)) return look;
  let ok = false;
  try {
    if (typeof look.k === 'string' && typeof look.s === 'string' && code && (await team(env, now))[look.k] === look.f) {
      const key = await crypto.subtle.importKey('raw', unb64(look.k), { name: 'Ed25519' }, false, ['verify']);
      ok = await crypto.subtle.verify({ name: 'Ed25519' }, key, unb64(look.s), new TextEncoder().encode(`streamlah-team|${code}|${look.f}`));
    }
  } catch {}
  return ok ? look : { ...look, f: null };
}
/** For tests: the list forgotten. */
export const forgetTeam = () => { teamList = null; teamAt = 0; };
