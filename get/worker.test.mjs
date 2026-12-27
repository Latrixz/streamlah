// node --test worker.test.mjs
import test from "node:test";
import assert from "node:assert/strict";
import worker, { fileOf, REPO } from "./worker.js";

const bytes = new TextEncoder().encode("0123456789");
// R2 as the Worker sees it: get (with a range) and head, for the one file it has.
const FILES = {
  async head(key) { return key === "v1.0.0/streamlah-android-arm64-v8a-v1.0.0.apk" ? { size: bytes.length, httpEtag: '"e"' } : null; },
  async get(key, { range } = {}) {
    if (key !== "v1.0.0/streamlah-android-arm64-v8a-v1.0.0.apk") return null;
    const m = /bytes=(\d+)-(\d*)/.exec(range?.get?.("range") || "");
    const offset = m ? +m[1] : 0, end = m && m[2] ? +m[2] + 1 : bytes.length;
    return { size: bytes.length, httpEtag: '"e"', body: new Blob([bytes.slice(offset, end)]).stream(), range: m ? { offset, length: end - offset, suffix: undefined } : undefined };
  },
};
const get = (path, headers = {}, method = "GET") => worker.fetch(new Request(`https://get.example${path}`, { method, headers }), { FILES });

test("only a release's files are files", () => {
  assert.deepEqual(fileOf("/v1.0.0/streamlah-macos-arm64-v1.0.0.zip"), { key: "v1.0.0/streamlah-macos-arm64-v1.0.0.zip", github: `${REPO}/download/v1.0.0/streamlah-macos-arm64-v1.0.0.zip` });
  assert.ok(fileOf("/v0.9.0-beta.13/SHA256SUMS.txt"));
  for (const p of ["/", "/v1.0.0/", "/v1.0.0/../x", "/v1.0.0/a/b", "/x/a.apk", "/v1.0.0/.env", "//evil.com/a"]) assert.equal(fileOf(p), null, p);
});

test("a file in R2 comes from there, whole or a part of it", async () => {
  const r = await get("/v1.0.0/streamlah-android-arm64-v8a-v1.0.0.apk");
  assert.equal(r.status, 200);
  assert.equal(await r.text(), "0123456789");
  assert.equal(r.headers.get("content-length"), "10");
  assert.equal(r.headers.get("content-type"), "application/vnd.android.package-archive");
  assert.match(r.headers.get("content-disposition"), /streamlah-android-arm64-v8a-v1\.0\.0\.apk/);
  const p = await get("/v1.0.0/streamlah-android-arm64-v8a-v1.0.0.apk", { range: "bytes=4-" });
  assert.equal(p.status, 206);
  assert.equal(await p.text(), "456789");
  assert.equal(p.headers.get("content-range"), "bytes 4-9/10");
  const piece = await get("/v1.0.0/streamlah-android-arm64-v8a-v1.0.0.apk", { range: "bytes=2-4" });
  assert.equal(await piece.text(), "234");
  assert.equal(piece.headers.get("content-range"), "bytes 2-4/10");
  const h = await get("/v1.0.0/streamlah-android-arm64-v8a-v1.0.0.apk", {}, "HEAD");
  assert.equal(h.status, 200);
  assert.equal(h.headers.get("content-length"), "10");
});

test("a file not in R2 is GitHub's, anything else the latest release", async () => {
  const r = await get("/v1.0.0/streamlah-windows-x64-v1.0.0.zip");
  assert.equal(r.status, 302);
  assert.equal(r.headers.get("location"), `${REPO}/download/v1.0.0/streamlah-windows-x64-v1.0.0.zip`);
  assert.equal((await get("/")).headers.get("location"), `${REPO}/latest`);
  assert.equal((await get("/v1.0.0/x.apk", {}, "POST")).status, 405);
  const broken = await worker.fetch(new Request("https://get.example/v1.0.0/streamlah-android-arm64-v8a-v1.0.0.apk"), { FILES: { get() { throw new Error("down"); } } });
  assert.equal(broken.status, 302);
});
