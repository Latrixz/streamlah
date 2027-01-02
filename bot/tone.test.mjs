// node --test bot/tone.test.mjs
import test from "node:test";
import assert from "node:assert/strict";
import { nameOf, show } from "./tone.js";

// As the app makes them: MusicTonesTest.byLink has the same two.
const SOUND = "1y0369cfiloo41t.S29waSAmIOWknA", LOOK = "1y12217b5cd6.4K6u4K604K-I";
/** A code of any name, its letter right. */
const made = (body, name) => { const rest = body + "." + Buffer.from(name).toString("base64url"); let n = 7; for (const c of rest) n = (n * 31 + c.charCodeAt(0)) & 0xffff; return "1" + "0123456789abcdefghijklmnopqrstuvwxyz"[n % 36] + rest; };

test("the app's codes are read, each as its own kind", () => {
  assert.equal(nameOf("sound", SOUND), "Kopi & 夜"); assert.equal(nameOf("look", LOOK), "மழை"); assert.equal(nameOf("sound", "1b0369cfiloo41tg.S29waSAmIOWknA"), "Kopi & 夜"); assert.equal(nameOf("sound", "1n0369cfiloo41tcf.S29waSAmIOWknA"), "Kopi & 夜");
  // Several effects, a curve of one's own and a side: a part more, as MusicTonesTest.moreInALink makes it.
  assert.equal(nameOf("sound", "18789abcdefg014ec-e50ze200s1tcp00k002p0dch07pffko14.RnJlZQ"), "Free"); assert.equal(nameOf("sound", made("0369cfiloo41tcf-" + "e50z".repeat(11) + "s1tc" + "p00k002".repeat(8), "x")), "x");
  assert.equal(nameOf("look", SOUND), null); assert.equal(nameOf("sound", LOOK), null);
});
test("one cut short or changed has no page", async () => {
  for (const c of ["", "1", SOUND.slice(0, -1), SOUND.replace("0369", "0368"), "../../x", "x".repeat(900)]) assert.equal(show("sound", c).status, 404, c);
});
test("its page has its name and opens the app on it", async () => {
  const r = show("sound", SOUND + "/"); assert.equal(r.status, 200); const h = await r.text();
  assert.match(h, /og:title" content="Kopi &amp; 夜"/); assert.ok(h.includes(`href="streamlah://sound?code=${SOUND}"`));
  assert.ok((await show("look", LOOK).text()).includes("streamlah://look?code="));
});
test("a name is never HTML", async () => {
  const h = await show("look", made("1221", `"><script>x</script>`)).text(); assert.ok(!h.includes("<script>")); assert.ok(!h.includes(`content=""><`));
});
