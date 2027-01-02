package com.streamlah

import kotlin.test.*

class LinksTest {
    @Test fun read() {
        assertEquals(Link(Gives.List, "cloudstreamrepo://a.b/repo.json"), parseLink("cloudstreamrepo://a.b/repo.json"))
        assertEquals(Link(Gives.List, "https://a.b/r.json"), parseLink("streamlah://repo?url=https%3A%2F%2Fa.b%2Fr.json"))
        assertEquals(Link(Gives.List, "csasian"), parseLink("streamlah://repo/?url=csasian"))
        assertEquals(Link(Gives.List, "https://a.b/r.json", listOf("Kisskh", "KokoTV")), parseLink("StreamLah://install?repo=https://a.b/r.json&plugin=Kisskh,%20KokoTV"))
        assertTrue(parseLink("streamlah://install?repo=csasian&plugin=all")!!.all)
        assertEquals(Link(Gives.Sync, "393770"), parseLink("streamlah://sync?code=393770")); assertEquals(Link(Gives.Pair, "123456"), parseLink("streamlah://pair?pin=123%20456"))
        assertNull(parseLink("streamlah://sync?code=12345")); assertNull(parseLink("streamlah://pair?pin=abcdef"))
        assertEquals(Gives.Addon, parseLink("stremio://a.b/manifest.json")!!.gives); assertEquals(Gives.Nuvio, parseLink("nuvio://a.b")!!.gives); assertEquals(Gives.List, parseLink("https://cs.repo/?a.b/r.json")!!.gives)
        assertEquals("中", parseLink("streamlah://install?repo=a&plugin=%E4%B8%AD")!!.plugins[0])
        for (bad in listOf("", "https://a.b/r.json", "streamlah://", "streamlah://install?plugin=a", "streamlah://repo?url=", "streamlah://delete?url=a", "streamlah://repo?url=file:///etc/x", "streamlah://repo?url=javascript:x", "streamlah://repo?url=a%20b", "intent://x")) assertNull(parseLink(bad), bad)
    }
    @Test fun playlists() {
        val key = "k".repeat(43); val fill = "plabc12345.$key." + "d".repeat(22)
        assertEquals(Link(Gives.Playlist, "ABC234.$key"), parseLink("$ASSISTANT/playlist/abc234#$key")); assertEquals(Link(Gives.Fill, fill), parseLink("$ASSISTANT/fill#$fill")); assertEquals(Link(Gives.Fill, fill), parseLink("streamlah://fill?code=$fill"))
        for (cut in listOf("$ASSISTANT/playlist/ABC234", "$ASSISTANT/playlist/ABC234#short", "$ASSISTANT/fill#plabc12345.$key", "streamlah://playlist?code=ABC234", "streamlah://fill?code=")) assertNull(parseLink(cut), cut)
    }
    @Test fun tips() {
        assertEquals("https://buymeacoffee.com/latrixz", tipLink("\u0000\u0018buymeacoffee.com/latrixz\u0000x")); assertEquals("https://ko-fi.com/ann_b", tipLink("see https://www.ko-fi.com/ann_b."))
        assertEquals("https://github.com/sponsors/x1", tipLink("https://github.com/sponsors/x1\u0000")); assertNull(tipLink("https://github.com/Latrixz")); assertNull(tipLink("https://ko-fi.com/widget\u0000 patreon.com/ "))
    }
    @Test fun named() {
        val all = listOf(PluginInfo("Kisskh", "Kisskh Asia", "u"), PluginInfo("KokoTvProvider", "KokoTV", "u"), PluginInfo("Off", "Off", "u", status = 0))
        fun of(vararg n: String) = named(all, Link(Gives.List, "", n.toList())).map { it.internalName }
        assertEquals(listOf("Kisskh"), of("kisskh")); assertEquals(listOf("KokoTvProvider"), of("koko tv")); assertEquals(listOf("Kisskh"), of("Kisskh", "kisskh asia")); assertEquals(emptyList(), of("no")); assertEquals(listOf("Kisskh", "KokoTvProvider"), of("all"))
    }
    @Test fun music() {
        val l = parseLink("streamlah://music?url=https%3A%2F%2Fexample.org%2Fmusic%2Flist.json&source=archive,Free%20Radio")!!
        assertEquals(Gives.Music, l.gives); assertEquals("https://example.org/music/list.json", l.address); assertEquals(listOf("archive", "Free Radio"), l.plugins)
        assertEquals(emptyList(), parseLink("streamlah://music?url=https://example.org/l.json")!!.plugins)
        assertNull(parseLink("streamlah://music?url=javascript:alert(1)"))
    }
}
