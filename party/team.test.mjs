// node --test team.test.mjs: Founder and Moderator are worn in a party only when proven by the key on the team list.
import test from "node:test";
import assert from "node:assert/strict";
import { teamLook, forgetTeam } from "./team.js";
import { take, newRoom, join } from "./room.js";

const b64u = (b) => Buffer.from(b).toString("base64url");
async function person() {
  const pair = await crypto.subtle.generateKey({ name: "Ed25519" }, true, ["sign", "verify"]);
  const key = b64u(await crypto.subtle.exportKey("raw", pair.publicKey));
  const sign = async (text) => b64u(await crypto.subtle.sign({ name: "Ed25519" }, pair.privateKey, new TextEncoder().encode(text)));
  return { key, sign };
}
const envWith = (list) => { let asked = 0; return { asked: () => asked, SYNC: { fetch: async (url, init) => { asked++; assert.equal(init.headers["x-app"], "streamlah"); assert.match(url, /\/v1\/support\/team$/); return new Response(JSON.stringify({ team: list })); } } }; };

test("a team frame proven by its key is worn; any other is taken off; other frames pass as they are", async () => {
  forgetTeam();
  const owner = await person(), mod = await person(), other = await person();
  const env = envWith({ [owner.key]: "founder", [mod.key]: "moderator" });
  const look = async (p, f, code = "ABC123", signCode = code) => teamLook({ f, p: "cat", k: p.key, s: await p.sign(`streamlah-team|${signCode}|${f}`) }, code, env);
  assert.equal((await look(owner, "founder")).f, "founder");
  assert.equal((await look(mod, "moderator")).f, "moderator");
  assert.equal((await look(mod, "founder")).f, null, "a moderator isn't the founder");
  assert.equal((await look(other, "moderator")).f, null, "not on the list");
  assert.equal((await look(owner, "founder", "ABC123", "ZZZ999")).f, null, "a proof from another room");
  assert.equal((await look(owner, "founder")).p, "cat", "the picture stays");
  assert.equal((await teamLook({ f: "founder", k: owner.key, s: "AAAA" }, "ABC123", env)).f, null, "a bad signature");
  assert.equal((await teamLook({ f: "founder" }, "ABC123", env)).f, null, "no proof at all");
  assert.deepEqual(await teamLook({ f: "gold", p: null }, "ABC123", env), { f: "gold", p: null });
  assert.equal(env.asked(), 1, "the list is asked once in a while, not each time");
});

test("the list can't be reached: no team frame is worn", async () => {
  forgetTeam();
  const owner = await person();
  const env = { SYNC: { fetch: async () => { throw new Error("down"); } } };
  assert.equal((await teamLook({ f: "founder", k: owner.key, s: await owner.sign("streamlah-team|ABC123|founder") }, "ABC123", env)).f, null);
});

test("nobody is told someone just got a team frame", () => {
  const room = newRoom("host", 1000);
  join(room, "a", { name: "Sam", avatar: 1, host: "host" }, 1000);
  assert.equal(take(room, "a", { t: "earned", f: "founder" }, 2000).chat, undefined);
  assert.equal(take(room, "a", { t: "earned", f: "moderator" }, 2000).chat, undefined);
  assert.ok(take(room, "a", { t: "earned", f: "gold" }, 2000).chat);
});
