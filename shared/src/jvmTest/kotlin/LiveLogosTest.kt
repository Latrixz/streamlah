package com.streamlah

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class LiveLogosTest {
    private val channels = """[
        {"id":"Channel5.sg","name":"Channel 5","alt_names":[],"country":"SG","closed":null},
        {"id":"Channel5.uk","name":"Channel 5","alt_names":["5"],"country":"UK","closed":null},
        {"id":"CNA.sg","name":"CNA","alt_names":["Channel NewsAsia"],"country":"SG","closed":null},
        {"id":"FX.us","name":"FX","alt_names":[],"country":"US","closed":null},
        {"id":"Gone.sg","name":"Gone TV","alt_names":[],"country":"SG","closed":"2020-01-01"},
        {"id":"Bare.sg","name":"Bare","alt_names":[],"country":"SG","closed":null}
    ]"""
    private val logos = """[
        {"channel":"Channel5.sg","feed":null,"in_use":true,"width":960,"format":"PNG","url":"https://l/ch5sg-wide.png"},
        {"channel":"Channel5.sg","feed":null,"in_use":false,"width":2000,"format":"PNG","url":"https://l/ch5sg-old.png"},
        {"channel":"Channel5.sg","feed":"HD","in_use":true,"width":3000,"format":"PNG","url":"https://l/ch5sg-feed.png"},
        {"channel":"Channel5.uk","feed":null,"in_use":true,"width":500,"format":"PNG","url":"https://l/ch5uk.png"},
        {"channel":"CNA.sg","feed":null,"in_use":true,"width":500,"format":"SVG","url":"https://l/cna.svg"},
        {"channel":"CNA.sg","feed":null,"in_use":true,"width":100,"format":"PNG","url":"https://l/cna.png"},
        {"channel":"FX.us","feed":null,"in_use":true,"width":100,"format":"PNG","url":"https://l/fx.png"},
        {"channel":"Gone.sg","feed":null,"in_use":true,"width":100,"format":"PNG","url":"https://l/gone.png"}
    ]"""

    @Test fun found() {
        val i = logoIndex(channels, logos, 0)
        // The channel's own logo, in use, before an old one or a feed's, however wide; all three kept, in that order; no SVG.
        assertEquals(listOf("https://l/ch5sg-wide.png", "https://l/ch5sg-old.png", "https://l/ch5sg-feed.png"), i.logosOf("Channel 5 HD", "Ch.5.(HD).sg", null))
        assertEquals("https://l/cna.png", i.logosOf("CNA", null, null)?.first())
        assertEquals("https://l/cna.png", i.logosOf("Channel NewsAsia HD", null, null)?.first())
        // Two called Channel 5: the country says which, the playlist's id's, the name's, else the device's.
        assertEquals("https://l/ch5uk.png", i.logosOf("UK: Channel 5 FHD", null, "sg")?.first())
        assertEquals("https://l/ch5sg-wide.png", i.logosOf("Channel 5", null, "sg")?.first())
        assertEquals(null, i.logosOf("Channel 5", null, "de"))
        // By iptv-org's own id; a country before the name.
        assertEquals("https://l/fx.png", i.logosOf("Whatever", "FX.us@SD", null)?.first())
        assertEquals("https://l/fx.png", i.logosOf("USA - FX HD", null, "sg")?.first())
        assertEquals("https://l/fx.png", i.logosOf("(US) FX", null, null)?.first())
        // Closed, without a logo, unknown: none.
        assertEquals(null, i.logosOf("Gone TV", null, "sg"))
        assertEquals(null, i.logosOf("Bare", null, "sg"))
        assertEquals(null, i.logosOf("Nothing like it", null, "sg"))
        // Kept and read again as it was.
        val again = Json.decodeFromString(LogoIndex.serializer(), Json.encodeToString(LogoIndex.serializer(), i))
        assertEquals(i.logosOf("USA - FX HD", null, "sg"), again.logosOf("USA - FX HD", null, "sg"))
    }

    /** Against iptv-org's real lists and a device's live.json: LOGOS_DIR (channels.json, logos.json), LIVE_JSON. */
    @Test fun real() {
        val dir = System.getenv("LOGOS_DIR") ?: return; val live = System.getenv("LIVE_JSON") ?: return
        val i = logoIndex(java.io.File(dir, "channels.json").readText(), java.io.File(dir, "logos.json").readText(), 0)
        val all = Json { ignoreUnknownKeys = true }.decodeFromString<List<Channel>>(java.io.File(live).readText())
        val without = all.filter { it.title.poster == null || "starhubgo" in it.title.poster!! }
        val got = without.mapNotNull { c -> i.logosOf(c.title.name, c.guide, "sg")?.let { c.title.name to it } }
        println("LOGOS ${all.size} channels, ${without.size} without a working logo, ${got.size} found; index ${i.ids.size} ids, ${i.names.size} names, ${Json.encodeToString(LogoIndex.serializer(), i).length / 1024} KB")
        got.filter { it.first.contains("Celestial", true) || it.first.startsWith("Channel 5") || it.first == "CNA" }.distinct().take(8).forEach { println("LOGOS  $it") }
    }
}
