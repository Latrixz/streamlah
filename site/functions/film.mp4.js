// The film in parts: Safari and iPhones play a video only from a server that answers "bytes=…", which Pages' own files don't.
export async function onRequest({ request, env }) {
  if (request.method !== "GET" && request.method !== "HEAD") return new Response(null, { status: 405 });
  const whole = await env.ASSETS.fetch(new Request(request.url));
  const h = new Headers(whole.headers);
  h.set("accept-ranges", "bytes");
  h.set("content-type", "video/mp4");
  h.delete("content-encoding");
  const m = /^bytes=(\d*)-(\d*)$/.exec(request.headers.get("range") || "");
  if (!whole.ok || !m || (!m[1] && !m[2])) return new Response(request.method === "HEAD" ? null : whole.body, { status: whole.status, headers: h });
  const all = await whole.arrayBuffer(), size = all.byteLength;
  const start = m[1] ? +m[1] : Math.max(0, size - +m[2]);
  const end = m[1] && m[2] ? Math.min(+m[2], size - 1) : size - 1;
  if (start >= size || start > end) return new Response(null, { status: 416, headers: { "content-range": `bytes */${size}` } });
  h.set("content-range", `bytes ${start}-${end}/${size}`);
  h.set("content-length", String(end - start + 1));
  return new Response(request.method === "HEAD" ? null : new Uint8Array(all, start, end - start + 1), { status: 206, headers: h });
}
