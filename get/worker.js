// StreamLah's downloads: GET /v<version>/<file> from R2 (byte ranges too, for a download that goes on where it stopped),
// else GitHub's copy of it; / and anything else, the latest release's page. Only files: nothing is listed or written here.
export const REPO = "https://github.com/Latrixz/streamlah/releases";
const FILE = /^\/(v\d+\.\d+\.\d+(?:-[0-9A-Za-z.]+)?)\/([0-9A-Za-z][0-9A-Za-z._-]*)$/;

/** The R2 key and GitHub's address of a release's file, or null for a path that isn't one. */
export function fileOf(path) {
  const m = FILE.exec(path);
  return m && !m[2].includes("..") ? { key: `${m[1]}/${m[2]}`, github: `${REPO}/download/${m[1]}/${m[2]}` } : null;
}

const kinds = { apk: "application/vnd.android.package-archive", zip: "application/zip", dmg: "application/x-apple-diskimage", exe: "application/vnd.microsoft.portable-executable", ipa: "application/octet-stream", txt: "text/plain; charset=utf-8", png: "image/png", jpg: "image/jpeg" };

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (request.method !== "GET" && request.method !== "HEAD") return new Response(null, { status: 405, headers: { allow: "GET, HEAD" } });
    const f = fileOf(url.pathname);
    if (!f) return Response.redirect(`${REPO}/latest`, 302);
    let o = null;
    try {
      o = request.method === "HEAD" ? await env.FILES.head(f.key) : await env.FILES.get(f.key, { range: request.headers, onlyIf: request.headers });
    } catch (e) { console.log(`r2 ${f.key}: ${e}`); }
    if (!o) return Response.redirect(f.github, 302);
    const name = f.key.split("/")[1];
    const h = new Headers();
    o.writeHttpMetadata?.(h);
    h.set("etag", o.httpEtag);
    h.set("accept-ranges", "bytes");
    h.set("cache-control", "public, max-age=31536000, immutable");
    h.set("content-type", kinds[name.split(".").pop()] || "application/octet-stream");
    if (!/\.(txt|png|jpg)$/.test(name)) h.set("content-disposition", `attachment; filename="${name}"`);
    if (request.method === "HEAD") { h.set("content-length", String(o.size)); return new Response(null, { headers: h }); }
    if (!("body" in o)) return new Response(null, { status: 304, headers: h }); // onlyIf said it hasn't changed
    const r = o.range;
    if (r && request.headers.has("range")) {
      // R2 names all three (offset, length, suffix), those that don't apply undefined: "in" would take every range for a suffix.
      const start = r.suffix !== undefined ? o.size - r.suffix : (r.offset ?? 0);
      const length = r.suffix !== undefined ? r.suffix : (r.length ?? o.size - start);
      h.set("content-range", `bytes ${start}-${start + length - 1}/${o.size}`);
      h.set("content-length", String(length));
      return new Response(o.body, { status: 206, headers: h });
    }
    h.set("content-length", String(o.size));
    return new Response(o.body, { headers: h });
  },
};
