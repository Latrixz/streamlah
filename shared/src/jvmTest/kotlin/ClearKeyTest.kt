package com.streamlah

import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

/**
 * A CloudStream link protected by ClearKey with its key given (SkTech's live DASH, anandver on Discord: "No streams found"
 * where SkyStream plays it) is kept with its key, for the players to open with; one needing a licence server (Widevine) isn't.
 */
class ClearKeyTest {
    private val pool = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + pool)
    private val dir = File.createTempFile("clearkey", "").let { it.delete(); it.mkdirs(); it }
    private val files = java.util.concurrent.ConcurrentHashMap<String, String>()
    @AfterTest fun end() { scope.cancel(); dir.deleteRecursively() }

    @Test fun keysReadAsHex() {
        // As SkTech gives them (its "kid:key" in hex, sent as base64url without padding), and as hex, a UUID's dashes or not.
        assertEquals("3630a97ffaca4d3c0583544bea59ceab", keyHex("NjCpf_rKTTwFg1RL6lnOqw"))
        assertEquals("3630a97ffaca4d3c0583544bea59ceab", keyHex("NjCpf/rKTTwFg1RL6lnOqw=="))
        assertEquals("3630a97ffaca4d3c0583544bea59ceab", keyHex("3630A97F-FACA-4D3C-0583-544BEA59CEAB"))
        assertNull(keyHex("not a key"))
        assertEquals(mapOf("3630a97ffaca4d3c0583544bea59ceab" to "de1207365f0e033854e6320284c46436"),
            clearKeys("NjCpf_rKTTwFg1RL6lnOqw", "3hIHNl8OAzhU5jIChMRkNg", "e2719d58-a985-b3c9-781a-b030af78d30e"))
        // Widevine's, from its licence server: no key to play with.
        assertEquals(emptyMap(), clearKeys("NjCpf_rKTTwFg1RL6lnOqw", null, "edef8ba9-79d6-4ace-a3c8-27dcd51d21ed"))
        assertEquals(emptyMap(), clearKeys("NjCpf_rKTTwFg1RL6lnOqw", "3hIHNl8OAzhU5jIChMRkNg", "edef8ba9-79d6-4ace-a3c8-27dcd51d21ed"))
    }

    /**
     * CNCVerse's JioTV Plus (Cyansnowy on Discord: "No streams found" on Windows, CloudStream plays it) gives a channel's keys in one,
     * the JSON between them written into its key as CloudStream's player puts the key in its JSON: every one is read, and mpv given them by KID.
     */
    @Test fun severalKeysInOne() {
        val key = "qqqqqqqqqqqqqqqqqqqqqg\",\"kid\":\"EREREREREREREREREREREQ\"},{\"kty\":\"oct\",\"k\":\"u7u7u7u7u7u7u7u7u7u7uw\",\"kid\":\"IiIiIiIiIiIiIiIiIiIiIg\"},{\"kty\":\"oct\",\"k\":\"zMzMzMzMzMzMzMzMzMzMzA"
        val keys = clearKeys("MzMzMzMzMzMzMzMzMzMzMw", key, "e2719d58-a985-b3c9-781a-b030af78d30e")
        assertEquals(mapOf("1".repeat(32) to "a".repeat(32), "2".repeat(32) to "b".repeat(32), "3".repeat(32) to "c".repeat(32)), keys)
        val s = Stream("Star Sports 1 Hindi HD", "https://cdn/index.mpd", 0, "DASH", emptyMap(), true, keys = keys)
        val byKid = "${"1".repeat(32)}=${"a".repeat(32)}:${"2".repeat(32)}=${"b".repeat(32)}:${"3".repeat(32)}=${"c".repeat(32)}"
        assertEquals("$LAVF_OPTIONS,cenc_decryption_key=${"a".repeat(32)},decryption_key=${"a".repeat(32)},cenc_decryption_keys=[$byKid],decryption_keys=[$byKid]", lavfOptions(s))
        // Broken JSON in it: none read, so the link is left out as before rather than played with a wrong key.
        assertEquals(emptyMap(), clearKeys("MzMzMzMzMzMzMzMzMzMzMw", "qqqqqqqqqqqqqqqqqqqqqg\",\"kid", null))
    }

    @Test fun keptWithItsKey() = runBlocking {
        withContext(pool) {
            val real = DesktopPlatform(dir, dir, scope)
            val p = object : Platform by real {
                override suspend fun read(name: String) = files[name]
                override suspend fun write(name: String, text: String) { files[name] = text }
                override suspend fun engine(request: String): String = when (Regex("\"method\":\"([^\"]+)\"").find(request)!!.groupValues[1]) {
                    "loadPlugin" -> """{"id":1,"result":{"providers":[{"name":"Live Events","hasMainPage":false,"sections":[]}]}}"""
                    "loadLinks" -> """{"id":1,"result":{"links":[
                        {"name":"WILLOW","url":"https://cdn/cenc.mpd","type":"DASH","drm":{"kid":"NjCpf_rKTTwFg1RL6lnOqw","key":"3hIHNl8OAzhU5jIChMRkNg","uuid":"e2719d58-a985-b3c9-781a-b030af78d30e","licenseUrl":null}},
                        {"name":"Licensed","url":"https://cdn/wv.mpd","type":"DASH","drm":{"kid":null,"key":null,"uuid":"edef8ba9-79d6-4ace-a3c8-27dcd51d21ed","licenseUrl":"https://licence"}},
                        {"name":"Open","url":"https://cdn/open.m3u8","type":"M3U8"}],"subtitles":[]}}"""
                    else -> """{"id":1,"result":{}}"""
                }
                override suspend fun download(url: String, name: String) = File(dir, name).apply { writeText("dex") }.path
            }
            val s = Store(p, scope); s.start().join()
            s.toggleInstall(PluginInfo("SKTechProvider", "SKTechProvider", "u1", 1), Repo("r", "R")).join()
            val src = s.sources.first { it.name == "Live Events" }
            val got = s.links(Title("India vs Sri Lanka", "t", src.id, type = "Live"), "d").links
            assertEquals(listOf("WILLOW", "Open"), got.map { it.name })
            val w = got.first()
            assertTrue(w.drm)
            assertEquals(mapOf("3630a97ffaca4d3c0583544bea59ceab" to "de1207365f0e033854e6320284c46436"), w.keys)
            // mpv (Mac, Windows, iPhone, Android's second player) is given the key for DASH and for an MP4.
            assertEquals("$LAVF_OPTIONS,cenc_decryption_key=de1207365f0e033854e6320284c46436,decryption_key=de1207365f0e033854e6320284c46436", lavfOptions(w))
            assertEquals(LAVF_OPTIONS, lavfOptions(got[1]))
        }
    }
}
