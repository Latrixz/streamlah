package com.streamlah

import kotlin.test.Test
import kotlin.test.assertEquals

/** The shield on YouTube's pages (AdShield's YouTube part), run in Node with a page stood in for: skipped where Node isn't. */
class YouTubeShieldTest {
    private fun run(host: String, page: String): String? {
        val node = runCatching { ProcessBuilder("node", "--version").start().waitFor() }.getOrNull() ?: return null
        if (node != 0) return null
        val stub = """
var told = [], timers = [];
var location = { hostname: '$host', href: 'https://$host/watch?v=x' };
var vid = { muted: false, playbackRate: 1, duration: 30, currentTime: 2, paused: false };
var player = { querySelector: function() { return vid; } };
var showing = true;
var document = { head: { appendChild: function(){} }, documentElement: { appendChild: function(){} }, getElementById: function() { return null; },
  createElement: function() { return {}; }, addEventListener: function(){},
  querySelector: function(s) { return s.indexOf('ad-showing') >= 0 && showing ? player : null; },
  querySelectorAll: function(s) { return s === 'video' ? [vid] : []; } };
var window = globalThis; window.open = function(){};
function Response(){} Response.prototype.json = function() { return Promise.resolve({}); };
var setInterval = function(f) { timers.push(f); };
var getComputedStyle = function() { return {}; };
"""
        val script = AdShield.script("told.push(k + ' ' + u);", false)
        val f = java.io.File.createTempFile("shield", ".js")
        f.writeText(stub + "\n" + script + "\n" + page)
        val p = ProcessBuilder("node", f.path).redirectErrorStream(true).start()
        return p.inputStream.bufferedReader().readText().trim().also { p.waitFor(); f.delete() }
    }

    @Test fun playerGivenNoAds() {
        val out = run("www.youtube.com", """
var r = JSON.parse('{"playabilityStatus":{"status":"OK"},"adPlacements":[{"a":1}],"playerAds":[{}],"adSlots":[{}],"streamingData":{}}');
var n = JSON.parse('{"playerResponse":{"adPlacements":[{}],"videoDetails":{}}}');
ytInitialPlayerResponse = { adPlacements: [{}], videoDetails: {} };
console.log(JSON.stringify([Object.keys(r), Object.keys(n.playerResponse), Object.keys(ytInitialPlayerResponse), told.length]));
""") ?: return
        assertEquals("""[["playabilityStatus","streamingData"],["videoDetails"],["videoDetails"],3]""", out)
    }

    @Test fun adThatPlaysIsSkipped() {
        val out = run("m.youtube.com", """
timers.forEach(function(t){ t(); });
var during = [vid.muted, vid.playbackRate, vid.currentTime > 29];
showing = false; timers.forEach(function(t){ t(); });
console.log(JSON.stringify([during, vid.muted, vid.playbackRate, told.filter(function(t){ return t.indexOf('ad ') === 0; }).length]));
""") ?: return
        assertEquals("""[[true,16,true],false,1,1]""", out)
    }

    @Test fun otherSitesLeftAlone() {
        val out = run("example.com", """
var r = JSON.parse('{"adPlacements":[1]}'); console.log(JSON.stringify(Object.keys(r)));
""") ?: return
        assertEquals("""["adPlacements"]""", out)
    }
}
