// What a line of the phone remote's may do, free of Cloudflare so it can be tested alone.

/** A line's id is a hash of a secret the server never sees: 32 hex digits. */
export const LINE = /^[0-9a-f]{32}$/;
export const WHO = /^[A-Za-z0-9._-]{4,80}$/;
export const ROLES = new Set(['screen', 'phone']);
export const MAX_MESSAGE = 48 * 1024;
export const MAX_EACH = 12;
export const MOST = 300;
export const WITHIN_MS = 10_000;

/**
 * The network someone is on: an IPv4 address whole, an IPv6 one by its first four groups (what a home is given). Two on
 * the same are in the same home, near enough; anything not understood is on a network of its own.
 */
export function networkOf(ip) {
  if (typeof ip !== 'string') return null;
  if (/^\d{1,3}(\.\d{1,3}){3}$/.test(ip)) return ip;
  if (!/^[0-9a-f:]+$/i.test(ip) || !ip.includes(':')) return null;
  const [head, tail] = ip.toLowerCase().split('::');
  const a = head ? head.split(':') : [];
  if (tail !== undefined) {
    const b = tail ? tail.split(':') : [];
    while (a.length + b.length < 8) a.push('0');
    a.push(...b);
  }
  return a.length === 8 ? a.slice(0, 4).map((g) => g.replace(/^0+(?=.)/, '')).join(':') : null;
}
export const near = (a, b) => a != null && a === b;

/** One more message from [tag] at [now]: what is kept of it, and whether it is passed on. */
export function counted(tag, now) {
  const fresh = now - (tag.since ?? 0) > WITHIN_MS;
  const count = fresh ? 1 : (tag.count ?? 0) + 1;
  return [{ ...tag, since: fresh ? now : tag.since, count }, count <= MOST];
}

/** A message as sent: to whom (null: all on the other side) and its sealed body; null when it is none. */
export function parcel(data) {
  if (typeof data !== 'string' || data.length > MAX_MESSAGE) return null;
  let m;
  try { m = JSON.parse(data); } catch { return null; }
  if (typeof m?.b !== 'string' || !m.b) return null;
  if (m.to != null && !WHO.test(m.to)) return null;
  return { to: m.to ?? null, b: m.b };
}
