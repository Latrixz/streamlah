package com.streamlah

import kotlin.test.Test
import kotlin.test.assertEquals

class PlaylistTest {
    @Test fun reads() {
        val text = """
            #EXTM3U x-tvg-url="http://e.pg"
            #EXTINF:-1 tvg-id="cnn" tvg-logo="https://l.png" group-title="News;World",CNN, Headlines
            #EXTVLCOPT:http-user-agent=Box/1
            #EXTVLCOPT:http-referrer=https://site/
            https://a.example/live/cnn/index.m3u8
            #EXTINF:-1 group-title="Undefined",Bare
            http://b.example/live/123|User-Agent=Kodi%2F20&Referer=https://r/
            #EXTINF:-1,Not a stream
            notes.txt
            http://c.example/film.ts
        """.trimIndent()
        val c = parseM3u(text, "u", "List")
        assertEquals(listOf("CNN, Headlines", "Bare", "film"), c.map { it.title.name })
        assertEquals("News", c[0].group); assertEquals("https://l.png", c[0].title.poster); assertEquals("", c[1].group)
        val s0 = directStreams(c[0].title.url).links[0]
        assertEquals("M3U8", s0.type); assertEquals("Box/1", s0.headers["User-Agent"]); assertEquals("https://site/", s0.headers["Referer"])
        val s1 = directStreams(c[1].title.url).links[0]
        assertEquals("http://b.example/live/123", s1.url); assertEquals("M3U8", s1.type); assertEquals("Kodi/20", s1.headers["User-Agent"]); assertEquals("https://r/", s1.headers["Referer"])
        assertEquals("VIDEO", directStreams(c[2].title.url).links[0].type)
        assertEquals(LIVE, c[0].title.source); assertEquals("Live", c[0].title.type)
    }

    /** Kodi's #KODIPROP, as live40's Singapore channels give them: ClearKey's keys in each of its ways, headers, the kind. */
    @Test fun kodiProps() {
        val text = """
            #EXTM3U
            #EXTINF:-1 tvg-id="Ch.5.(HD).sg" group-title="Mediacorp SG",Channel 5 HD
            #KODIPROP:inputstreamaddon=inputstream.adaptive
            #KODIPROP:inputstream.adaptive.manifest_type=dash
            #KODIPROP:inputstream.adaptive.license_type=org.w3.clearkey
            #KODIPROP:inputstream.adaptive.license_key=176b0ec5458e446889fa61de42830e73:e0c9be2da2493753d8cc8d8b557bd19f
            https://d33avy946ydc0p.cloudfront.net/prod/ch5v4/manifest.mpd
            #EXTINF:-1 group-title="Mediacorp SG",Two keys
            #KODIPROP:inputstream.adaptive.license_type=clearkey
            #KODIPROP:inputstream.adaptive.license_key={"560e2a97335148708010f6abc6e01ff9":"004327cdad8609155073663a7e404df6","00000000000000000000000000000001":"00000000000000000000000000000002"}
            https://a.example/two/manifest.mpd
            #EXTINF:-1,Key set
            #KODIPROP:inputstream.adaptive.license_type=clearkey
            #KODIPROP:inputstream.adaptive.license_key={ "keys":[ { "kty":"oct", "k":"cmMEcIxCn2E+wtxTYZ1vdg", "kid":"4+G+lObBk/oheHzoQ122EA" } ], "type":"temporary" }
            #KODIPROP:inputstream.adaptive.manifest_type=mpd
            #KODIPROP:inputstream.adaptive.stream_headers=referer=https://astrogo.astro.com.my//&user-agent=Mozilla/5.0 (Linux; Android 10)
            https://b.example/live/stream
            #EXTINF:-1,Widevine
            #KODIPROP:inputstream.adaptive.license_type=com.widevine.alpha
            #KODIPROP:inputstream.adaptive.license_key=https://licence.example/wv
            https://c.example/wv/manifest.mpd
            #EXTINF:-1,Plain
            https://d.example/live/index.m3u8
        """.trimIndent()
        val s = parseM3u(text, "u", "live40").map { directStreams(it.title.url).links[0] }
        assertEquals(mapOf("176b0ec5458e446889fa61de42830e73" to "e0c9be2da2493753d8cc8d8b557bd19f"), s[0].keys)
        assertEquals("DASH", s[0].type); assertEquals(true, s[0].drm); assertEquals("https://d33avy946ydc0p.cloudfront.net/prod/ch5v4/manifest.mpd", s[0].url)
        assertEquals(2, s[1].keys.size); assertEquals("004327cdad8609155073663a7e404df6", s[1].keys["560e2a97335148708010f6abc6e01ff9"])
        assertEquals(mapOf("e3e1be94e6c193fa21787ce8435db610" to "726304708c429f613ec2dc53619d6f76"), s[2].keys)
        assertEquals("DASH", s[2].type); assertEquals("https://astrogo.astro.com.my//", s[2].headers["Referer"]); assertEquals("Mozilla/5.0 (Linux; Android 10)", s[2].headers["User-Agent"])
        assertEquals(emptyMap(), s[3].keys); assertEquals(false, s[3].drm)
        assertEquals(emptyMap(), s[4].keys); assertEquals(false, s[4].drm); assertEquals("M3U8", s[4].type)
        // The last one's keys don't stay with the next.
        assertEquals("https://d.example/live/index.m3u8", parseM3u(text, "u", "live40")[4].title.url)
    }

    @Test fun flags() {
        assertEquals("\uD83C\uDDF8\uD83C\uDDEC", flagOf("sg")); assertEquals(flagOf("GB"), flagOf("uk")); assertEquals("", flagOf("x1"))
        assertEquals("sg", iptvCountry(IPTV_ORG + "sg.m3u")); assertEquals(null, iptvCountry("https://a/b.m3u"))
    }
}
