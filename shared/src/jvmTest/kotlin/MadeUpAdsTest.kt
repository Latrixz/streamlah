package com.streamlah

import kotlin.test.*

/** Ads from servers whose names are made up every few hours (sweetfox.st, the owner's photo): known by their address's shape. */
class MadeUpAdsTest {
    private val made = listOf("https://45.iioi9qtoo76131en6h1.cfd/kAbcD12efGh34/MWLvM", "https://q5k256ybw5pm59w.4k7v9pfruoqlg5.rest/kZ9bcD12efGh/MWLvM",
        "https://u.wkxqim9zoiqkb9pkb3n2hzeg.cyou/iAbcD12efGh3/MWL3M", "https://dd133.com/vignette.min.js", "https://llvpn.com/tag.min.js",
        "https://www.anything.example/0123456789abcdef0123456789abcdef/invoke.js")
    private val fine = listOf("https://player.site.cfd/e/abc123XYZ", "https://s1.video.cfd/a1b2c3d4e5f6g7/00001", "https://cdn.video.sbs/hls/a1b2c3d4e5f6/index.m3u8",
        "https://cdn.video.rest/a1b2c3d4e5f6/seg-1.ts", "https://cdn.jsdelivr.net/npm/hls.js/dist/hls.min.js", "https://www.youtube.com/iframe_api", "https://img.site.cyou/abcdefghijklmn/large")

    @Test fun byShape() {
        for (u in made) assertTrue(AdShield.shaped(u, "https://sweetfox.st/"), u)
        for (u in fine) assertFalse(AdShield.shaped(u, "https://sweetfox.st/"), u)
        assertFalse(AdShield.shaped("https://dd133.com/vignette.min.js", "https://www.dd133.com/"))
    }

    /** [page] run in Node after the shield's script, on a page of sweetfox.st: null where Node isn't. */
    private fun run(let: Set<String>, page: String): String? {
        if (runCatching { ProcessBuilder("node", "--version").start().waitFor() }.getOrNull() != 0) return null
        val stub = """
var told = [], failed = [], asked = [];
var location = { hostname: 'sweetfox.st', href: 'https://sweetfox.st/' };
var document = { baseURI: 'https://sweetfox.st/', addEventListener: function(){}, querySelectorAll: function() { return []; } };
var window = globalThis; window.open = function(){}; var setInterval = function(){};
class Element { setAttribute(k, v) { asked.push(v); } dispatchEvent(e) { if (e.type === 'error') failed.push(1); } }
class HTMLScriptElement extends Element { get src() { return this.s || ''; } set src(v) { this.s = v; asked.push(v); } }
"""
        val f = java.io.File.createTempFile("shapes", ".js")
        f.writeText(stub + AdShield.script("told.push(k);", false, emptySet(), let) + page)
        val p = ProcessBuilder("node", f.path).redirectErrorStream(true).start()
        return p.inputStream.bufferedReader().readText().trim().also { p.waitFor(); f.delete() }
    }
    private fun list(a: List<String>) = a.joinToString(",", "[", "]") { "'$it'" }
    private fun page(u: List<String>) = "\n${list(u)}.forEach(function(u) { new HTMLScriptElement().src = u; new HTMLScriptElement().setAttribute('src', u); }); setTimeout(function() { console.log([asked.length, told.length, failed.length].join(' ')); }, 20);"

    @Test fun neverAskedByThePage() {
        assertEquals("0 12 12", run(emptySet(), page(made)) ?: return)
        assertEquals("14 0 0", run(emptySet(), page(fine)))
        assertEquals("12 0 0", run(setOf("sweetfox.st"), page(made)))
    }
}
