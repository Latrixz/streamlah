package com.streamlah

import androidx.compose.runtime.Composable
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.File
import kotlin.test.*

class SyncTest {
    /** A profile's look goes with it to its other devices, and one from a version that says none leaves the look here as it was. */
    @Test fun profileLookTravels() {
        val look = LookCode.write(Prefs().copy(compact = true, corners = Corners.Round, names = Names.On))
        val p = Profile("p1", "Ann", room = Room.Ink, accent = Accent.Lime, look = look)
        val back = profile(form(p), null)
        assertEquals(look, back?.look)
        val bare = buildJsonObject { form(p).forEach { (k, v) -> if (k != "streamlah") put(k, v) } }
        assertEquals(look, profile(bare, p)?.look)
        // Glass on another theme is in the look: it goes with the profile, and a code from before it reads as none.
        assertEquals(true, LookCode.read(LookCode.write(Prefs().copy(room = Room.Navy, glassy = true)))?.glassy)
        assertEquals(false, LookCode.read(look)?.glassy)
        // A theme of their own, with any of its colours set by hand, and the newer letters: a longer code; a plain look keeps the short one.
        val own = OwnTheme("t1", "Sakura", 0x2A1030, 0xFF7EB6, mute = 0x7A5A74, glowB = 0x123456)
        val long = LookCode.write(Prefs().copy(room = Room.Custom, theme = own, letters = AppLetters.Hand, glassy = true))
        assertTrue(long.length > 9); assertEquals(9, look.length)
        val got = LookCode.read(long.lowercase().replace("-", " "))!!
        assertEquals(Room.Custom, got.room); assertTrue(got.theme!!.sameAs(own)); assertEquals(AppLetters.Hand, got.letters); assertTrue(got.glassy)
        assertEquals(AppLetters.Rounded, LookCode.read(LookCode.write(Prefs().copy(letters = AppLetters.Rounded)))?.letters)
        assertEquals(AppLetters.Pixel, LookCode.read(LookCode.write(Prefs().copy(letters = AppLetters.Pixel)))?.letters)
        // Every poster size goes in the short code, the largest (200 %, for small TVs) too.
        for (s in codedSizes) assertEquals(s, LookCode.read(LookCode.write(Prefs().copy(posterSize = s)))?.posterSize)
        assertTrue(posterSizes.containsAll(codedSizes)); assertEquals(8, codedSizes.size)
        // Those newer than the code go as the nearest it can say.
        assertEquals(150, LookCode.read(LookCode.write(Prefs().copy(posterSize = 160)))?.posterSize); assertEquals(200, LookCode.read(LookCode.write(Prefs().copy(posterSize = 180)))?.posterSize)
        assertNull(LookCode.read(long.dropLast(1) + (if (long.last() == 'A') 'B' else 'A')))
        // Kept among Your themes: it comes back as it is kept there, named.
        assertEquals("Sakura", LookCode.apply(Prefs(themes = listOf(own)), got).theme?.name)
        // The look's settings aren't in the settings that go to every profile sharing extensions.
        val sent = Json.parseToJsonElement(personal(Prefs().copy(compact = true, names = Names.On))).jsonObject
        assertFalse("compact" in sent || "names" in sent)
    }

    /** As sync-worker/worker.js does it. */
    internal class Server {
        class E(val kind: String, val key: String, val at: Long, val deleted: Boolean, val data: JsonElement?, val seq: Long)
        val spaces = HashMap<String, LinkedHashMap<String, E>>(); val seqs = HashMap<String, Long>(); val pins = HashMap<String, String?>(); var down = false; var asked = 0
            /** The devices of each space, and those removed from it (told so when they next ask, till they join again). */
            val devices = HashMap<String, LinkedHashSet<String>>(); val removed = HashSet<String>()
        fun answer(url: String, h: Map<String, String>, body: String?): Answer {
            asked++; if (down) throw java.io.IOException("down")
            val code = h["authorization"]?.removePrefix("Bearer "); val path = url.substringAfter("workers.dev")
            fun a(s: String, c: Int = 200) = Answer(c, s.encodeToByteArray())
            val from = h["x-device-id"].orEmpty()
            if (code != null && path != "/v1/spaces" && !path.startsWith("/v1/pair")) {
                if (path == "/v1/changes?since=0") removed -= "$code|$from" else if ("$code|$from" in removed) return a("""{"error":"removed"}""", 404)
                if (code in spaces && from.isNotEmpty()) devices.getOrPut(code) { LinkedHashSet() } += from
                // Only DELETE has no body and names a device; the list is asked for without one.
                if (path == "/v1/devices") return a(buildJsonObject { put("devices", buildJsonArray { for (d in devices[code].orEmpty()) if ("$code|$d" !in removed) add(buildJsonObject { put("id", d); put("name", ""); put("lastSeen", 1) }) }) }.toString())
                if (path.startsWith("/v1/devices/")) { val d = path.substringAfterLast('/'); removed += "$code|$d"; return a("{}") }
            }
            if (path == "/v1/spaces") { spaces.getOrPut(code!!) { LinkedHashMap() }; seqs.putIfAbsent(code, 0); return a("{}") }
            if (path == "/v1/pair") { pins["123456"] = null; return a("""{"pin":"123456"}""") }
            if (path.startsWith("/v1/pair/")) { val p = path.substringAfterLast('/'); if (p !in pins) return a("{}", 404); if (body != null) { pins[p] = code; return a("{}") }; return a(pins[p]?.let { """{"code":"$it"}""" } ?: """{"waiting":true}""") }
            val space = spaces[code] ?: return a("{}", 404)
            if (path.startsWith("/v1/changes")) { val since = path.substringAfter("since=").toLong(); return a(buildJsonObject { put("seq", seqs[code]!!); put("entries", buildJsonArray { for (e in space.values.filter { it.seq > since }.sortedBy { it.seq }) add(buildJsonObject { put("kind", e.kind); put("key", e.key); put("updatedAt", e.at); put("deleted", e.deleted); put("data", e.data ?: JsonNull) }) }) }.toString()) }
            if (path == "/v1/push") { val seq = seqs[code]!! + 1; seqs[code!!] = seq; for (x in Json.parseToJsonElement(body!!).jsonObject["entries"]!!.jsonArray.map { it.jsonObject }) put(code, x["kind"]!!.jsonPrimitive.content, x["key"]!!.jsonPrimitive.content, x["updatedAt"]!!.jsonPrimitive.long, x["data"].takeIf { x["deleted"]!!.jsonPrimitive.boolean.not() }, seq); return a("{}") }
            return a("{}", 404)
        }
        /** The most one entry may be. The server's is 256 KB since 23 December 2026 (sync/worker.js, MAX_DATA); what is cut in pieces still stays under its 16 KB of before. */
        var most = 16 * 1024
        /** As the server does: an entry bigger than [most] is passed over, and the push still answers well. */
        fun put(code: String, kind: String, key: String, at: Long, data: JsonElement?, seq: Long = (seqs[code]!! + 1).also { seqs[code] = it }) { val s = spaces[code]!!; if (data != null && data.toString().length > most) return; if ((s["$kind|$key"]?.at ?: 0) < at) s["$kind|$key"] = E(kind, key, at, data == null, data, seq) }
        fun get(code: String, id: String) = spaces[code]!![id]
    }
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private class Device(real: Platform, val server: Server, val files: HashMap<String, String> = HashMap()) : Platform by real {
        /** What the web answers. */
        val pages = HashMap(web)
        override suspend fun read(name: String) = files[name]
        /** Taken for a phone: no window of its own. */
        var phone = false; private val window = real.hasWindow
        override val hasWindow get() = window && !phone
        /** Notifications shown (heading | text | the title a tap opens). */
        val shown = ArrayList<String>()
        override val hasNotifications get() = true
        override fun notify(id: Int, heading: String, text: String, open: String?): Boolean { shown += "$heading|$text|$open"; return true }
        var onWrite: ((String, String) -> Unit)? = null
        override suspend fun write(name: String, text: String) { onWrite?.invoke(name, text); files[name] = text }
        /** The sync server slow to answer. */
        var sendWait = 0L
        /** A call that can't be cut short, on a connection that died (Android's, come back to the app): ends when the test says. */
        var dead: CompletableDeferred<Unit>? = null; var hung = 0
        override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?): Answer { dead?.let { d -> hung++; withContext(NonCancellable) { d.await() }; throw java.io.IOException("dead") }; if (sendWait > 0) delay(sendWait); return server.answer(url, headers, body) }
        /** The web stuck (an iPhone put away as it installs): nothing comes back. */
        var stuck = false
        override suspend fun fetch(url: String): String { if (stuck) kotlinx.coroutines.awaitCancellation(); return pages[url] ?: "{}" }
        override suspend fun follow(url: String) = url to fetch(url)
        /** A phone's finger or face: what it has set up, whether the next prompt is the person's, how many were shown, and what is kept behind it. */
        var bio: Biometric? = null; var bioYes = true; var prompts = 0
        val faced = HashMap<String, String>()
        override fun biometric() = bio
        override suspend fun askBiometric(title: String, back: String): Boolean { if (bio == null) return false; prompts++; return bioYes }
        override suspend fun keepBehindBiometric(name: String, text: String?, title: String, back: String): Boolean {
            if (text == null) { faced.remove(name); return true }
            if (bio?.strong == null) return false
            prompts++; if (!bioYes) return false
            faced[name] = text; return true
        }
        override suspend fun takeBehindBiometric(name: String, title: String, back: String): String? { if (bio?.strong == null) return null; prompts++; return if (bioYes) faced[name] else null }
        val secrets = HashMap<String, String>()
        override suspend fun secret(name: String) = secrets[name]
        override suspend fun keepSecret(name: String, text: String?) { if (text == null) secrets.remove(name) else secrets[name] = text }
        /** How long a download takes, where a test wants it slow; how many went at once, and how many the engine was given at once. */
        var downloadWait = 0L
        val downloading = java.util.concurrent.atomic.AtomicInteger(); val mostDownloading = java.util.concurrent.atomic.AtomicInteger()
        val loading = java.util.concurrent.atomic.AtomicInteger(); val mostLoading = java.util.concurrent.atomic.AtomicInteger(); val loads = java.util.concurrent.atomic.AtomicInteger()
        /** Whether the extension says it has a settings screen. */
        var settingsScreen = false
        private val settings get() = if (settingsScreen) ""","hasSettings":true""" else ""
        /** What the engine was asked of extensions' files, in order. */
        val askedOfFiles = java.util.concurrent.CopyOnWriteArrayList<String>()
        override var converts = false
        override suspend fun engine(request: String): String {
            Regex("\"method\":\"(\\w+Plugin)\"").find(request)?.let { askedOfFiles += it.groupValues[1] }
            val load = "loadPlugin" in request
            if (load) { loads.incrementAndGet(); mostLoading.accumulateAndGet(loading.incrementAndGet(), ::maxOf) }
            try { if (load && downloadWait > 0) delay(5)
                if (load && strict) Regex("\"path\":\"([^\"]+)\"").find(request)?.groupValues?.get(1)?.let { if (it !in disk) throw EngineError("$it (No such file or directory)") }
                return """{"id":1,"result":{"providers":[{"name":"Kisskh Asia","hasMainPage":true,"sections":[]}]$settings}}""" } finally { if (load) loading.decrementAndGet() }
        }
        /** Files kept as bytes, where a test wants them (an extension from "https://x/", in "/disk/plugins"). */
        val disk = HashMap<String, ByteArray>()
        /** A stream's video comes at once and fast enough, for Check sources. */
        override suspend fun pace(stream: Stream, most: Int, bytes: Long): Pace? = Pace(100, 20_000_000, 0)
        override suspend fun download(url: String, name: String): String {
            mostDownloading.accumulateAndGet(downloading.incrementAndGet(), ::maxOf)
            try { if (downloadWait > 0) delay(downloadWait); return downloaded(url, name) } finally { downloading.decrementAndGet() }
        }
        private fun downloaded(url: String, name: String) = if (url.startsWith("https://kt/")) "$pluginDir/$name".also { disk[it] = "KOTATSU $url".encodeToByteArray() } else if (url.startsWith("https://aidoku/")) "$pluginDir/$name".also { disk[it] = aidokuSource() } else if (url.startsWith("https://vega/")) "$pluginDir/$name".also { disk[it] = VEGA_POSTS.encodeToByteArray() } else if (url.startsWith("https://yorin/")) "$pluginDir/$name".also { disk[it] = YORIN_EXT.encodeToByteArray() } else if (url.startsWith("https://sora/")) "$pluginDir/$name".also { disk[it] = SORA_JS.encodeToByteArray() } else if (url.startsWith("https://myo/")) "$pluginDir/$name".also { disk[it] = MYO_EXT.encodeToByteArray() } else if (url.startsWith("https://x/")) "$pluginDir/$name".also { disk[it] = "PLUGIN $url".encodeToByteArray() } else if (url.startsWith("https://m/")) "m:$url" else if (url == anime) anime else "p"
        /** A music source's file: docs/music's example, whatever its address. */
        override suspend fun readBytes(path: String) = if (path.startsWith("m:") && path.endsWith(".sflx")) mornyeFile() else if (path.startsWith("m:")) java.io.File("../docs/music/archive.js").readBytes() else disk[path]
        override suspend fun writeBytes(path: String, bytes: ByteArray) { disk[path] = bytes }
        override suspend fun delete(path: String) { disk.remove(path) }
        /** Where this device keeps extensions' files: another device's may be elsewhere (a Mac's and an iPhone's). */
        var pluginRoot = "/disk/plugins"
        override val pluginDir get() = pluginRoot
        /** The engine can't load a file that isn't there, as a real one can't. */
        var strict = false
        override suspend fun filesIn(dir: String) = disk.keys.filter { it.startsWith("$dir/") }
        override fun fileThere(path: String) = path in disk
        override suspend fun deleteTree(dir: String) { disk.keys.removeAll { it.startsWith("$dir/") } }
        override suspend fun tip(path: String) = ""
        // A manga extension with one source.
        var canRead = true
        override val reads get() = canRead
        val mangaAsked = ArrayList<String>()
        /** What the host answers: an Aniyomi extension's sources where the request names one ([anime]'s path). */
        var anime = "o.apk"
        /** Its extensions loaded are IReader's ([ireader]). */
        var ireader = false
        override suspend fun manga(request: String): String { mangaAsked += request
            // A Kotatsu plugin of two sources: its index, and the one asked for of them (all, where none is).
            if ("\"index\"" in request && "\"kotatsu\":true" in request) return """{"result":{"name":"UMA","kotatsu":true,"extensions":[""" +
                """{"package":"kotatsu.uma.asurascans","name":"Asura Scans","apk":"https://kt/uma.jar","jar":"https://kt/uma.jar","version":7,"lang":"en","kotatsu":true},""" +
                """{"package":"kotatsu.uma.flamecomics","name":"Flame Comics","apk":"https://kt/uma.jar","jar":"https://kt/uma.jar","version":7,"lang":"en","kotatsu":true}]}}"""
            if ("/kotatsu-" in request) {
                val asura = """{"id":"20","name":"Asura Scans","lang":"en","latest":true,"settings":true}"""; val flame = """{"id":"21","name":"Flame Comics","lang":"en","latest":true,"settings":true}"""
                val said = if ("kotatsu.uma.asurascans" in request) asura else if ("kotatsu.uma.flamecomics" in request) flame else "$asura,$flame"
                return """{"result":{"name":"uma","kotatsu":true,"sources":[$said]}}"""
            }
            // IReader's list (two of its extensions, as the host reads it), and one of them loaded.
            if ("https://ir/index.pb" in request) return """{"error":"HTTP 404"}"""
            if ("\"index\"" in request && "https://ir/" in request) return """{"result":{"name":"IReader","extensions":[""" +
                """{"novel":true,"package":"ireader.lunox.en","name":"Lunox","apk":"https://ir/apk/ireader-en-lunox-v2.1.apk","jar":"https://ir/jar/ireader-en-lunox-v2.1.jar","version":1,"lang":"en"},""" +
                """{"novel":true,"package":"ireader.armtl.ar","name":"Armtl","apk":"https://ir/apk/ireader-ar-armtl-v2.2.apk","jar":"https://ir/jar/ireader-ar-armtl-v2.2.jar","version":2,"lang":"ar"}]}}"""
            if (ireader && "\"load\"" in request) return """{"result":{"name":"Lunox","novel":true,"ireader":true,"sources":[{"id":"30","name":"Lunox","lang":"en","latest":false,"novel":true}]}}"""
            if ("\"index\"" in request && "/y/" in request) return """{"result":{"name":"Y","anime":true,"extensions":[{"package":"eu.kanade.tachiyomi.animeextension.all.onsen","name":"Onsen","apk":"o.apk","version":0,"lang":"all"}]}}"""
            return if (anime in request) """{"result":{"name":"Onsen","anime":true,"sources":[{"id":"7","name":"AnimeOnsen","lang":"all","anime":true,"latest":false,"settings":true}]}}"""
            else """{"result":{"name":"Asura","sources":[{"id":"9","name":"Asura Scans","lang":"en","latest":true}]}}""" }
        /** The engine's stores of preferences; [running]: what is set waits for its next start, as on a computer. */
        val prefs = HashMap<String, Map<String, String>>(); var running = false; val waiting = HashMap<String, Map<String, String?>>()
        override suspend fun extensionPrefs() = prefs.mapValues { (s, m) -> m.toMutableMap().also { n -> waiting[s]?.forEach { (k, v) -> if (v == null) n.remove(k) else n[k] = v } } }
        override suspend fun setExtensionPrefs(store: String, values: Map<String, String?>): Boolean {
            if (running) { waiting[store] = waiting[store].orEmpty() + values; return false }
            prefs[store] = prefs[store].orEmpty().toMutableMap().also { n -> values.forEach { (k, v) -> if (v == null) n.remove(k) else n[k] = v } }; return true
        }
        var clock = 1_000_000L
        override fun now() = clock
    }
    private val list = Repo("https://l/repo.json", "L")
    companion object {
        const val MYO_EXT = """
            class DefaultExtension extends MProvider {
              async getPopular(page) { return { list: [], hasNextPage: false }; }
              getSourcePreferences() { return [{ key: "group", listPreference: { title: "Group", summary: "", valueIndex: 1, entries: ["First", "Second"], entryValues: ["g1", "g2"] } }]; }
            }
        """
        /** A Yorin manga extension as its build makes one (__extension's default), with a setting. */
        const val YORIN_EXT = """var __extension = { default: { api: 2, sources: [{}],
            describe: function () { return JSON.stringify({ name: "Test", lang: "en", baseUrl: "https://example.com", supportsLatest: true, id: "1", client: { rateLimits: [] },
              preferences: [{ type: "list", key: "q", title: "Q", summary: null, entries: [{ title: "A", value: "a" }, { title: "B", value: "b" }], default: "a" }], hasImageTransform: false }); },
            invoke: function (i, m, a, cb) { cb(null, JSON.stringify({ mangas: [], hasNextPage: false })); } } };"""
        private val YORIN_ENTRY = """{"name":"Test","pkg":"en.test","versionCode":1,"versionName":"2.1","lang":"en","nsfw":false,"api":2,"file":"en.test.js","sha256":"${sha256Hex(YORIN_EXT.encodeToByteArray())}","icon":"icon/en.test.png","sources":[{"name":"Test","lang":"en","id":"1","baseUrl":"https://example.com"}]}"""
        /** An Aidoku source as its .aix is: a zip of its source.json, a setting, and a main.wasm that only starts. */
        /** An extension of Mornye's that does nothing but be there. */
        fun mornyeFile(): ByteArray = java.io.ByteArrayOutputStream().also { o -> java.util.zip.ZipOutputStream(o).use { z ->
            listOf("manifest.json" to """{"name":"soundcloud","type":["download_provider"]}""", "index.js" to "registerExtension({ download: function () { return { success: false }; } });").forEach { (n, t) -> z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() }
        } }.toByteArray()
        fun aidokuSource(): ByteArray {
            val wasm = byteArrayOf(0, 0x61, 0x73, 0x6d, 1, 0, 0, 0, 1, 4, 1, 0x60, 0, 0, 3, 2, 1, 0, 7, 9, 1, 5, 0x73, 0x74, 0x61, 0x72, 0x74, 0, 0, 10, 4, 1, 2, 0, 0x0b)
            val out = java.io.ByteArrayOutputStream()
            java.util.zip.ZipOutputStream(out).use { z ->
                for ((n, b) in listOf("Payload/source.json" to """{"info":{"id":"en.test","name":"Test","version":1,"url":"https://example.com"}}""".encodeToByteArray(),
                    "Payload/settings.json" to """[{"type":"switch","key":"q","title":"Q","default":false}]""".encodeToByteArray(), "Payload/main.wasm" to wasm)) {
                    z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(b); z.closeEntry()
                }
            }
            return out.toByteArray()
        }
        /** A Sora module: its functions in the open. */
        const val SORA_JS = """async function searchResults(k) { return JSON.stringify([{ title: "One", image: "", href: "https://site/1" }]); }
            async function extractEpisodes(u) { return JSON.stringify([{ href: u + "/e1", number: 1 }]); }
            async function extractStreamUrl(u) { return "https://cdn/v.m3u8"; }"""
        const val VEGA_POSTS = """exports.getPosts = async function () { return [{ title: "One", link: "https://site/1", image: "" }]; };"""
        private const val VEGA_SETTINGS = """exports.getSettingsSchema = async function () { return [{ key: "q", type: "select", label: "Q", options: [{ label: "A", value: "a" }, { label: "B", value: "b" }], defaultValue: "a" }]; };"""
        private const val MYO_ENTRY = """{"name":"Test","id":123,"baseUrl":"https://example.com","lang":"en","iconUrl":"","isNsfw":false,"hasCloudflare":false,"sourceCodeUrl":"https://myo/test.js","apiUrl":"","version":"0.1.2","itemType":0,"sourceCodeLanguage":1,"notes":""}"""
        val web = mapOf("https://vega/manifest.json" to """[{"display_name":"Test","value":"t","version":"1.2","icon":"","type":"global","disabled":false}]""",
            "https://vega/dist/t/catalog.js?v=1002000" to """exports.catalog = [{ title: "Latest", filter: "/l" }]; exports.genres = [];""",
            "https://vega/dist/t/meta.js?v=1002000" to """exports.getMeta = async function () { return { title: "One", type: "movie", linkList: [{ title: "1080p", directLinks: [{ title: "Movie", link: "https://site/f" }] }] }; };""",
            "https://vega/dist/t/stream.js?v=1002000" to """exports.getStream = async function () { return [{ server: "Main", link: "https://cdn/v.m3u8", type: "m3u8", quality: "1080" }]; };""",
            "https://vega/dist/t/settings.js?v=1002000" to VEGA_SETTINGS,
            "https://yorin/index.json" to "[$YORIN_ENTRY]",
            "https://sora/modules.json" to """{"repo":"https://raw.githubusercontent.com/me/mods","modules":[{"id":"test","name":"Test","category":"anime","manifestUrl":"https://sora/test.json"},{"id":"test-eclipse","name":"Test","category":"anime","manifestUrl":"https://sora/test-eclipse.json"}]}""",
            "https://sora/test.json" to """{"sourceName":"Test","iconUrl":"https://sora/i.png","version":"1.0.0","language":"English","baseUrl":"https://site/","scriptUrl":"https://sora/test.js","type":"anime","asyncJS":true}""",
            "https://aidoku/index.min.json" to """{"name":"Test sources","sources":[{"id":"en.test","name":"Test","version":1,"iconURL":"icons/en.test.png","downloadURL":"sources/en.test-v1.aix","languages":["en"],"contentRating":0,"baseURL":"https://example.com","minAppVersion":"0.7.1"}]}""",
            "https://myo/index.json" to "[$MYO_ENTRY, ${MYO_ENTRY.replace("\"id\":123", "\"id\":124").replace("test.js", "test.dart").replace("\"sourceCodeLanguage\":1", "\"sourceCodeLanguage\":0")}]",
            "https://l/repo.json" to """{"name":"L","pluginLists":["https://l/plugins.json"]}""", "https://x/repo.json" to """{"name":"X","pluginLists":["https://x/plugins.json"]}""", "https://x/plugins.json" to """[{"internalName":"Cableav","name":"CableAV","url":"c","version":1,"tvTypes":["NSFW"]},{"internalName":"Dramas","name":"Dramas","url":"d","version":1}]""", "https://l/plugins.json" to """[{"internalName":"Kisskh","name":"Kisskh","url":"u","version":1}]""",
            "https://add.on/manifest.json" to """{"id":"a","name":"Add","version":"1","resources":["stream"],"types":["movie"]}""", "https://n/list.json" to """{"name":"N","scrapers":[{"id":"x","name":"X","filename":"x.js"},{"id":"y","name":"Y","filename":"y.js"}]}""",
            "https://m/list.json" to """{"name":"M","music":[{"id":"archive","name":"Internet Archive","url":"archive.js","version":1}]}""")
    }
    private suspend fun device(server: Server, files: HashMap<String, String> = HashMap(), install: Boolean = true, scope: CoroutineScope = this.scope): Pair<Store, Device> {
        val d = Device(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope), server, files); val s = Store(d, scope); s.start().join()
        if (install) s.toggleInstall(PluginInfo("Kisskh", "Kisskh", "u"), list).join()
        return s to d
    }
    private val t = Title("A drama", "https://k/1", "Kisskh/Kisskh Asia", poster = "p.jpg", type = "AsianDrama")

    /**
     * A device removed on another stops syncing for good (a user's cousin's went on getting the profile's changes, only its line gone
     * from the list): what it has stays, nothing goes either way, and it is asked what becomes of it. Kept, it is a copy of its own.
     */
    @Test fun removedDeviceStops() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, db) = device(server)
        assertNull(a.sync.create()); a.sync.run()
        assertNull(b.sync.join(a.sync.state.code!!)); b.sync.run()
        val his = b.sync.state.device
        assertTrue(a.sync.devices().any { it.id == his }); assertTrue(a.sync.forget(his)); assertFalse(a.sync.devices().any { it.id == his })
        // It asks once more, is told, and stops.
        b.sync.run()
        assertFalse(b.sync.on); assertTrue(b.sync.state.removed); assertNull(b.sync.state.code); assertTrue(b.sync.state.copies.isNotEmpty())
        val home = b.prefs.homeStyle; val other = HomeStyle.entries.first { it != home }
        a.setPrefs { it.copy(homeStyle = other) }; a.sync.run(); b.sync.run()
        assertEquals(home, b.prefs.homeStyle, "what changed after it was removed still came"); assertTrue(b.saved.installed.isNotEmpty())
        // The same at the next start, till it is answered.
        val (again, _) = device(server, db.files, install = false); assertTrue(again.sync.state.removed)
        b.sync.keepHere(); assertFalse(b.sync.state.removed); assertFalse(b.sync.on)
        // Joined again on purpose, it is back, and no copy any more.
        assertNull(b.sync.join(a.sync.state.code!!)); b.sync.run(); assertTrue(b.sync.on); assertTrue(b.sync.state.copies.isEmpty())
        // The server away: it isn't said to be removed.
        server.down = true; assertFalse(a.sync.forget(b.sync.state.device)); server.down = false
    }

    /**
     * A safe start (Android's page after a run that closed, Open safely): Home's source isn't opened and no extension is loaded
     * by itself; Open it loads it; the next start, not safe, opens it as usual. Nothing chosen is changed.
     */
    @Test fun safeStart() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server)
        a.choose(a.sources.single { it.name == "Kisskh Asia" }); withTimeout(5000) { while (a.homeLoading) delay(10) }
        val home = a.current!!.id; assertTrue(da.loads.get() > 0)
        try {
            SafeStart.asked = true
            val (b, db) = device(server, da.files, install = false); delay(200)
            assertEquals(home, b.current?.id); assertEquals(home, b.skippedHome)
            assertEquals(0, db.loads.get()); assertTrue(b.rows.isEmpty()); assertFalse(b.homeLoading)
            assertTrue("Kisskh Asia" in b.homeError.orEmpty(), b.homeError)
            b.openSkippedHome(); withTimeout(5000) { while (b.homeLoading || db.loads.get() == 0) delay(10) }
            assertNull(b.skippedHome); assertTrue(db.loads.get() > 0)
            assertFalse("closed last time" in b.homeError.orEmpty(), b.homeError)
        } finally { SafeStart.asked = false }
        val (c, dc) = device(server, da.files, install = false)
        assertNull(c.skippedHome); withTimeout(5000) { while (dc.loads.get() == 0) delay(10) }
        assertEquals(home, c.current?.id)
    }
    private fun ep(n: Int) = Episode("Ep $n", 1, n, """{"id":$n}""", null, null, null)
    private val provider = "cs3:" + sha1("https://l/repo.json").take(10) + "/Kisskh/Kisskh Asia"

    /**
     * A Nuvio collection: imported on one device, the same rows on the other, its text in sealed pieces the server can't read;
     * another imported in its place, that one there too; taken away, gone there as well. A backup carries it.
     */
    @Test fun nuvioCollection() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
        fun folder(i: Int) = """{"id":"f$i","title":"Studio $i","tileShape":"LANDSCAPE","coverImageUrl":"https://art.example/$i/cover.png","sources":[{"title":"Recent","provider":"tmdb","mediaType":"MOVIE","tmdbSourceType":"COMPANY","tmdbId":${40000 + i},"sortBy":"primary_release_date.desc","filters":{"withOriginalLanguage":"en","voteCountGte":10}},{"title":"Shows","provider":"tmdb","mediaType":"TV","tmdbSourceType":"DISCOVER","filters":{"withNetworks":${i * 3}},"sortBy":"popularity.desc"}]}"""
        // Big enough for several pieces, as a whole collection of Kaptain's is.
        val big = "[" + (1..30).joinToString(",") { r -> """{"id":"r$r","title":"Row $r","folders":[""" + (1..40).joinToString(",") { folder(r * 100 + it) } + "]}" } + "]"
        val small = """[{"id":"s","title":"A24 and more","folders":[${folder(7)}]}]"""
        assertNull(a.importNuvio("#EXTM3U")); assertTrue(a.nuvio.isEmpty())
        val rows = a.importNuvio(big)!!
        assertEquals(1200, a.nuvio.folders()); assertTrue(da.files[nuvioFile(MAIN)]!!.length > 16 * 1024)
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertTrue(server.spaces[code]!!.values.count { it.key.startsWith("SLf|") } > 1)
        assertFalse(server.spaces[code]!!.values.any { "Studio" in it.data.toString() || "art.example" in it.data.toString() })
        assertNull(b.sync.join(code)); b.sync.run(); b.takeNow(); b.loadNuvio()
        assertEquals(rows, b.nuvio)
        // Explore's own chosen on one, in place of the collection: the same on the other.
        da.clock += 1000; a.setPrefs { it.copy(exploreFrom = "explore") }; a.sync.run(); b.sync.run(); b.takeNow()
        assertEquals("explore", b.prefs.exploreFrom)
        // The add-ons' catalogs chosen: the same.
        da.clock += 1000; a.setPrefs { it.copy(exploreFrom = "addons") }; a.sync.run(); b.sync.run(); b.takeNow()
        assertEquals("addons", b.prefs.exploreFrom)
        // The collection chosen again: the same.
        da.clock += 1000; a.setPrefs { it.copy(exploreFrom = "nuvio") }; a.sync.run(); b.sync.run(); b.takeNow()
        assertEquals("nuvio", b.prefs.exploreFrom)
        // Explore's catalogs turned on, and the person's own lists in them off, on one: the same on the other.
        assertFalse(Catalog.Simkl in b.prefs.catalogsOn()); assertTrue(b.prefs.explorer.mine)
        da.clock += 1000; a.setPrefs { it.withCatalog(Catalog.Simkl, true).let { p -> p.copy(explorer = p.explorer.copy(mine = false)) } }; a.sync.run(); b.sync.run(); b.takeNow()
        assertEquals(a.prefs.explorer, b.prefs.explorer); assertTrue(Catalog.Simkl in b.prefs.catalogsOn()); assertFalse(b.prefs.explorer.mine)
        // Swipe through every Shorts source at first; Home's only chosen on one, the same on the other, and every one again.
        assertFalse(b.prefs.swipeOne)
        da.clock += 1000; a.setPrefs { it.copy(swipeOne = true) }; a.sync.run(); b.sync.run(); b.takeNow()
        assertTrue(b.prefs.swipeOne)
        da.clock += 1000; a.setPrefs { it.copy(swipeOne = false) }; a.sync.run(); b.sync.run(); b.takeNow()
        assertFalse(b.prefs.swipeOne)
        // The downloading bar and a download done said, both turned off on one: the same on the other, and on again.
        da.clock += 1000; a.setPrefs { it.copy(downloadsBar = false, downloadsSay = false) }; a.sync.run(); b.sync.run(); b.takeNow()
        assertFalse(b.prefs.downloadsBar); assertFalse(b.prefs.downloadsSay)
        da.clock += 1000; a.setPrefs { it.copy(downloadsBar = true, downloadsSay = true) }; a.sync.run(); b.sync.run(); b.takeNow()
        assertTrue(b.prefs.downloadsBar); assertTrue(b.prefs.downloadsSay)
        // Another in its place.
        da.clock += 1000; a.importNuvio(small); a.sync.run(); b.sync.run(); b.takeNow()
        assertEquals(listOf("A24 and more"), b.nuvio.map { it.name })
        // Taken away on one: gone from the other.
        da.clock += 1000; a.dropNuvio(); a.sync.run(); b.sync.run(); b.takeNow()
        assertTrue(b.nuvio.isEmpty()); assertEquals("", db.files[nuvioFile(MAIN)])
        // In a backup, and back from it on a device that has none.
        a.importNuvio(small)
        val (c, _) = device(Server(), install = false)
        c.restore(c.planRestore(a.backup())!!, true); c.loadNuvio(true)
        assertEquals(listOf("Studio 7"), c.nuvio.single().folders.map { it.name })
    }
    /**
     * The person's own font for subtitles: chosen on one device, the same letters on the other, its file in sealed pieces; one too
     * big for sync stays on its device, the other knowing it isn't there; StreamLah's own fonts written for the players; a backup carries it.
     */
    @Test fun subtitleFont() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
        val hand = File("src/commonMain/composeResources/font/hand_400.ttf").readBytes()
        assertEquals("That isn't a TTF or OTF font", a.keepOwnFont("Not a font at all".encodeToByteArray()))
        assertNull(a.keepOwnFont(hand)); assertEquals(Letters.Own, a.prefs.font)
        val family = fontFamilyName(hand)!!; assertEquals(family, a.ownFont?.second)
        a.subFont!!.let { assertEquals(family, it.family); assertContentEquals(hand, da.disk[it.regular]) }
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertTrue(server.spaces[code]!!.values.count { it.key.startsWith("SLf|") } > 10)
        assertFalse(server.spaces[code]!!.values.any { family in it.data.toString() })
        assertNull(b.sync.join(code)); b.sync.run(); b.takeNow()
        assertEquals(Letters.Own, b.prefs.font); assertEquals(family, b.ownFont?.second); assertTrue(b.ownFontHere)
        b.readySubFont(b.prefs.font); assertContentEquals(hand, db.disk[b.subFont!!.regular])
        // StreamLah's own: each one's files written for the players, a bold one where it has one.
        for (l in Letters.entries.filter { bundledSubFont(it) != null }) { a.readySubFont(l); val f = a.subFont!!; assertTrue(f.regular in da.disk && f.bold in da.disk && f.family.isNotBlank(), "$l") }
        da.clock += 1000; a.setPrefs { it.copy(font = Letters.Pixel) }; a.readySubFont(a.prefs.font)
        a.subFont!!.let { assertNotEquals(it.regular, it.bold); assertTrue(it.regular.startsWith(it.dir + "/")); assertEquals(1, da.disk.keys.count { k -> "/own/" in k }) }
        // Each font a folder of its own, for mpv reads one once.
        assertEquals(Letters.entries.count { bundledSubFont(it) != null }, da.disk.keys.filter { "/subfonts/" in it && "/own/" !in it }.map { it.substringBeforeLast('/') }.toSet().size)
        a.sync.run(); b.sync.run(); b.takeNow(); assertEquals(Letters.Pixel, b.prefs.font)
        // Too big for sync: kept and used here; chosen on the other, which knows it hasn't it and keeps to plain letters.
        da.clock += 1000; assertNull(a.keepOwnFont(hand + ByteArray(SUB_FONT_MOST)))
        assertEquals(1, da.disk.keys.count { "/own/" in it })
        a.sync.run(); b.sync.run(); b.takeNow()
        assertEquals(Letters.Own, b.prefs.font); assertFalse(b.ownFontHere); b.readySubFont(b.prefs.font); assertNull(b.subFont)
        assertFalse(server.spaces[code]!!.values.any { it.key.startsWith("SLf|") && !it.deleted })
        // In a backup, and back from it.
        val (c, dc) = device(Server(), install = false)
        c.restore(c.planRestore(a.backup())!!, true)
        assertEquals(Letters.Own, c.prefs.font); c.readySubFont(c.prefs.font); assertEquals(SUB_FONT_MOST + hand.size, dc.disk[c.subFont!!.regular]!!.size)
    }
    /** The person's own mpv files: on every device and in a backup, but used only where that is turned on; changed, taken away, and too big for sync. */
    @Test fun mpvFiles() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
        val script = "-- hello\n" + "mp.msg.info('a long one')\n".repeat(4000)
        a.ownMpv.change { it + mapOf("mpv.conf" to "deband=yes\nvo=gpu", "scripts/hello.lua" to script) }; a.ownMpv.use(true)
        try {
            val r = OwnMpvNow.ready!!; assertEquals("deband=yes\n", da.disk[r.dir + "/mpv.conf"]!!.decodeToString()); assertEquals(script, da.disk[r.dir + "/scripts/hello.lua"]!!.decodeToString())
            OwnMpvNow.ready = null
            assertNull(a.sync.create()); val code = a.sync.state.code!!
            assertTrue(server.spaces[code]!!.values.count { it.key.startsWith("SLf|") } > 1); assertFalse(server.spaces[code]!!.values.any { "deband" in it.data.toString() })
            assertNull(b.sync.join(code)); b.sync.run(); b.takeNow()
            assertEquals(a.ownMpv.files, b.ownMpv.files); assertFalse(b.ownMpv.on, "a script from another device runs by itself"); assertNull(OwnMpvNow.ready); assertTrue(db.disk.keys.none { "/$MPV_DIR/" in it })
            // Changed there, back here.
            db.clock = maxOf(da.clock, db.clock) + 1000; b.ownMpv.change { it + ("input.conf" to "g cycle deband") }; b.sync.run(); a.sync.run(); a.takeNow()
            assertEquals("g cycle deband", a.ownMpv.files["input.conf"]); assertEquals(3, a.ownMpv.files.size)
            val (c, _) = device(Server(), install = false); c.restore(c.planRestore(a.backup())!!, true); assertEquals(a.ownMpv.files, c.ownMpv.files); assertFalse(c.ownMpv.on)
            da.clock = maxOf(da.clock, db.clock) + 1000; a.ownMpv.change { it + ("shaders/big.glsl" to "x".repeat(MPV_MOST * 2)) }; assertTrue(a.ownMpv.tooBig); a.sync.run(); b.sync.run(); b.takeNow()
            assertEquals(3, b.ownMpv.files.size)
            da.clock += 1000; a.ownMpv.change { emptyMap() }; a.sync.run(); b.sync.run(); b.takeNow(); assertTrue(b.ownMpv.files.isEmpty())
        } finally { OwnMpvNow.ready = null }
    }
    /** Novels' letters, as Lims asked: a font for reading, or a file of the person's own beside the subtitles' own; synced and backed up, a broken file refused, the one before it kept. */
    @Test fun novelFont() = runBlocking<Unit> {
        fun font(n: String) = File("src/commonMain/composeResources/font/$n.ttf").readBytes()
        assertEquals(BookLetters.Serif, Prefs().bookLetters); assertEquals(BookLetters.Plain, Prefs(bookSerif = false).bookLetters)
        assertEquals(BookLetters.Plain, Prefs().withBookLetters(BookLetters.Lora).withBookLetters(BookLetters.Plain).bookLetters)
        val server = Server(); val (a, da) = device(server, install = false); val (b, _) = device(server, install = false)
        val hand = font("hand_400"); val other = font("rounded_400")
        assertEquals("That isn't a TTF or OTF font", a.keepBookFont("Not a font at all".encodeToByteArray())); assertEquals(BookLetters.Serif, a.prefs.bookLetters)
        assertNull(a.keepBookFont(hand)); assertEquals(BookLetters.Own, a.prefs.bookLetters); assertNotNull(a.bookFamily)
        // Begins as a font does, but is cut short.
        val family = fontFamilyName(hand)!!
        assertEquals("That isn't a TTF or OTF font", a.keepBookFont(byteArrayOf(0, 1, 0, 0) + ByteArray(400))); assertEquals(family, a.bookFont.font?.second)
        a.readyBookFamily(); assertNotNull(a.bookFamily, "the one before is drawn with again")
        // The subtitles' own is another file, and both go to the other device.
        assertNull(a.keepOwnFont(other)); assertEquals(family, a.bookFont.font?.second)
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.sync.run(); b.takeNow()
        assertEquals(BookLetters.Own, b.prefs.bookLetters); assertEquals(family, b.bookFont.font?.second); assertTrue(b.bookFont.here); assertEquals(fontFamilyName(other), b.ownFont?.second)
        b.readyBookFamily(); assertNotNull(b.bookFamily)
        // The same file for both: its pieces are one.
        da.clock += 1000; assertNull(a.keepBookFont(other)); a.sync.run(); b.sync.run(); b.takeNow()
        assertEquals(fontFamilyName(other), b.bookFont.font?.second); assertTrue(b.bookFont.here && b.ownFontHere)
        // One of the app's.
        da.clock += 1000; a.setPrefs { it.withBookLetters(BookLetters.Literata) }; a.sync.run(); b.sync.run(); b.takeNow(); assertEquals(BookLetters.Literata, b.prefs.bookLetters)
        // Too big for sync: kept here, the other says to choose it there, and reads in serif.
        da.clock += 1000; assertNull(a.keepBookFont(hand + ByteArray(SUB_FONT_MOST))); a.sync.run(); b.sync.run(); b.takeNow()
        assertEquals(BookLetters.Own, b.prefs.bookLetters); assertFalse(b.bookFont.here); b.readyBookFamily(); assertNull(b.bookFamily); assertTrue(b.ownFontHere)
        val (c, _) = device(Server(), install = false)
        c.restore(c.planRestore(a.backup())!!, true)
        assertEquals(BookLetters.Own, c.prefs.bookLetters); assertEquals(family, c.bookFont.font?.second); assertEquals(fontFamilyName(other), c.ownFont?.second)
    }
    /**
     * The collection StreamLah comes with: a profile that never had one has it, without writing, syncing or backing it up; one
     * imported is in its place; one taken away stays away, there and on the other devices, as it does after a restart.
     */
    @Test fun builtInNuvio() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
        a.loadNuvio(true); val built = a.builtInNuvio()
        assertTrue(built.folders() > 50); assertEquals(built, a.nuvio); assertNull(da.files[nuvioFile(MAIN)])
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertFalse(server.spaces[code]!!.values.any { it.key.startsWith("SLM|") && it.data.toString().isNotEmpty() })
        assertNull(b.sync.join(code)); b.sync.run(); b.takeNow(); b.loadNuvio(true); assertEquals(built, b.nuvio)
        // The person's own in its place, on both.
        da.clock += 1000; a.importNuvio("""[{"id":"s","title":"Mine","folders":[{"id":"f","title":"F","sources":[{"title":"R","provider":"tmdb","mediaType":"MOVIE","tmdbSourceType":"DISCOVER","filters":{}}]}]}]""")
        a.sync.run(); b.sync.run(); b.takeNow(); assertEquals(listOf("Mine"), b.nuvio.map { it.name })
        // Taken away: none, not StreamLah's back, here, there and after a restart.
        da.clock += 1000; a.dropNuvio(); a.sync.run(); b.sync.run(); b.takeNow()
        assertTrue(a.nuvio.isEmpty()); assertTrue(b.nuvio.isEmpty()); a.loadNuvio(true); b.loadNuvio(true); assertTrue(a.nuvio.isEmpty()); assertTrue(b.nuvio.isEmpty())
        assertFalse(plainBackup(a.backup())!!.contains("nuvio1:"))
    }
    /** A TV added with its code (Remote.kt): on this person's other devices too, gone from them once taken away; in a backup only where it has a password. */
    @Test fun screensAdded() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server, install = false); val (b, db) = device(server, install = false); val (c, _) = device(server, install = false)
        val s = RemoteScreen("ab".repeat(16), "me", newRemoteKey(), "Bravia", true, 5); a.keepRemote(s)
        val open = plainBackup(a.backup())!!; assertFalse(s.key in open); assertFalse(s.room in open); val plan = c.planRestore(unlockBackup(a.backup("hunter2"), "hunter2")!!.backup!!); c.restore(plan, true); assertEquals(mapOf(s.room to s), c.saved.remotes, "restored")
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); repeat(20) { if (b.saved.remotes.isEmpty()) { a.sync.run(); b.sync.run(); b.takeKit(); delay(50) } }
        assertEquals(mapOf(s.room to s), b.saved.remotes)
        assertFalse(server.spaces.values.any { sp -> sp.values.any { s.key in it.toString() || "Bravia" in it.toString() } })
        db.clock += 5000; b.removeRemote(s); b.sync.run(); a.sync.run(); a.takeKit()
        assertTrue(a.saved.remotes.isEmpty())
    }
    /** The link a title last played with: played at once on the other device too, sealed on the server; its own first; not a short's, nor from a private space, nor where Watching isn't synced, nor in a backup. */
    @Test fun lastLinksTravel() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server, install = false); val (b, _) = device(server, install = false)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        val x = Title("X", "https://k/x", "src", null, null, "TvSeries", 2024); val short = x.copy(name = "S", url = "https://k/s", type = "Shorts")
        val local = Stream("VidBolt", "http://127.0.0.1:5000/g/a", 1080, "M3U8", emptyMap(), false); val far = Stream("Castle", "https://castle/x.m3u8?key=secret", 1080, "M3U8", mapOf("Cookie" to "c=1"), false)
        a.playedWith(x, "x-1", far, listOf(Subtitle("English", "https://x/en.srt"))); a.playedWith(x, "x-2", local, emptyList()); a.playedWith(short, "s-1", far, emptyList()); delay(300)
        val sent = a.lastLinks.travelling(); assertTrue("src|x-1" in sent); assertFalse("x-2" in sent, "only on that device"); assertEquals(a.mediaOf(short) == Media.Shorts, "s-1" !in sent)
        a.lastLinks.standsFor("src|x-2", local.url, OutThere("https://far/2.m3u8")); a.sync.linksChanged(a.lastLinks.travelling()); a.sync.run(); b.sync.run()
        val got = b.lastLink(x, "x-1")!!; assertEquals(far, got.links.single()); assertEquals(listOf("English"), got.subtitles.map { it.lang }); assertEquals("https://far/2.m3u8", b.lastLink(x, "x-2")!!.links.single().url)
        assertFalse(server.spaces.values.any { sp -> sp.values.any { "castle" in it.toString() } }); assertFalse("castle" in plainBackup(a.backup())!!)
        assertTrue(a.sync.linksOfOthers().isEmpty(), "its own aren't another's")
        // Another picked since: that one is looked for. Its own goes before the others'; one that didn't play here isn't given again.
        b.pickedFor(x, Stream("Other", "https://o/1", 720, "VIDEO", emptyMap(), false)); assertNull(b.lastLink(x, "x-1")); b.pickedFor(x, far)
        b.playedWith(x, "x-1", far.copy(url = "https://castle/own"), emptyList()); delay(300); assertEquals("https://castle/own", b.lastLink(x, "x-1")!!.links.single().url)
        b.lastLinkFailed(x, "x-1"); delay(300); assertNotNull(b.lastLink(x, "x-1")); b.lastLinkFailed(x, "x-1"); delay(300); assertNull(b.lastLink(x, "x-1"))
        b.pickedFor(x, local); assertNotNull(b.lastLink(x, "x-2")); b.setPrefs { it.copy(reuseLinks = false) }; assertNull(b.lastLink(x, "x-2"))
        assertEquals(SyncPart.Watching, partOf("k|" + linksKey("d")))
    }
    /** Music's lists and the sources turned on from them: added on one device, fetched and turned on by the other; taken away there, here too. */
    @Test fun musicLists() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
        assertNull(a.music.addList("https://m/list.json")); val l = a.saved.musicLists.single()
        a.music.install(l.sources.single(), l)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        // What B fetches by itself, after the entries came.
        repeat(20) { if (b.saved.musicPlugins.isEmpty()) { b.takeKit(); delay(50) } }
        assertEquals(listOf("https://m/list.json"), b.saved.musicLists.map { it.url })
        assertEquals(listOf("archive"), b.saved.musicPlugins.map { it.info.id })
        assertTrue(b.music.sources.all().any { it.name == "Internet Archive" })
        // Turned off on B: off on A too; the list taken away on A: gone from B.
        db.clock += 5000; b.music.uninstall(b.saved.musicPlugins.single()); b.sync.run(); a.sync.run(); a.takeKit()
        assertTrue(a.saved.musicPlugins.isEmpty()); assertEquals(1, a.saved.musicLists.size)
        da.clock += 9000; a.music.removeList(a.saved.musicLists.single()); a.sync.run(); b.sync.run(); b.takeKit()
        assertTrue(b.saved.musicLists.isEmpty())
    }

    /** Mornye's registry, a list as any other: there on the other device, with what was put in of it, by its address. */
    @Test fun mornyeLists() = runBlocking<Unit> {
        val at = "https://m/registry.json"
        val server = Server(); val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
        listOf(da, db).forEach { it.pages[at] = """{"version":1,"extensions":[{"id":"soundcloud","display_name":"SoundCloud","version":"1.0.16","download_url":"https://m/soundcloud.sflx","category":"download"},{"id":"tidal-web","display_name":"Tidal","version":"1.0.0","download_url":"https://m/tidal.sflx","category":"download"}]}""" }
        assertNull(a.music.addList(at)); val l = a.saved.musicLists.single(); assertEquals(listOf("soundcloud", "tidal-web"), l.sources.map { it.id })
        for (x in l.sources) a.music.install(x, l)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        repeat(20) { if (b.saved.musicPlugins.size < 2) { b.takeKit(); delay(50) } }
        assertEquals(listOf(at), b.saved.musicLists.map { it.url }); assertEquals(mapOf("soundcloud" to false, "tidal-web" to true), b.saved.musicPlugins.associate { it.info.id to it.info.catalogue })
    }
    /** A source turned on there that the copy of the list kept here doesn't have yet (the owner: "my phone, it does not have the same sources from the mac"): the list is read again, and it is on here too. */
    @Test fun musicListGrown() = runBlocking<Unit> {
        val at = "https://m/registry.json"
        fun source(id: String) = """{"id":"$id","display_name":"$id","version":"1.0.0","download_url":"https://m/$id.sflx","category":"download"}"""
        val server = Server(); val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
        listOf(da, db).forEach { it.pages[at] = """{"version":1,"extensions":[${source("soundcloud")}]}""" }
        assertNull(a.music.addList(at)); a.saved.musicLists.single().let { a.music.install(it.sources.single(), it) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        repeat(20) { if (b.saved.musicPlugins.isEmpty()) { b.takeKit(); delay(50) } }
        assertEquals(listOf("soundcloud"), b.saved.musicLists.single().sources.map { it.id })
        // The list has two more now; read again on A only, and both turned on there.
        listOf(da, db).forEach { it.pages[at] = """{"version":1,"extensions":[${listOf("soundcloud", "tidal-web", "deezer").joinToString(",") { source(it) }}]}""" }
        da.clock += 5000; a.music.refreshLists(); a.saved.musicLists.single().let { l -> for (x in l.sources.drop(1)) a.music.install(x, l) }
        a.sync.run(); b.sync.run(); b.takeKit()
        assertEquals(setOf("soundcloud", "tidal-web", "deezer"), b.saved.musicPlugins.map { it.info.id }.toSet()); assertEquals(3, b.saved.musicLists.single().sources.size)
    }

    /** A music source's newer version comes by itself, as other extensions' do (YouTube changes under it); not where updates are off, nor again at once. */
    @Test fun musicSourcesRenewed() = runBlocking<Unit> {
        val at = "https://m/registry.json"
        fun listed(v: String) = """{"version":1,"extensions":[{"id":"ytmusic-spotiflac","display_name":"YouTube Music","version":"$v","download_url":"https://m/yt.sflx","category":"download"}]}"""
        val (a, da) = device(Server(), install = false); da.pages[at] = listed("2.4.9")
        assertNull(a.music.addList(at)); a.saved.musicLists.single().let { a.music.install(it.sources.single(), it) }
        val was = a.saved.musicPlugins.single(); da.pages[at] = listed("2.4.12")
        a.setPrefs { it.copy(autoUpdate = false) }; a.keepUpdated(); assertEquals(was, a.saved.musicPlugins.single())
        a.setPrefs { it.copy(autoUpdate = true) }; a.keepUpdated()
        assertEquals(Mornye.versionOf("2.4.12"), a.saved.musicPlugins.single().info.version); assertEquals(was.id, a.saved.musicPlugins.single().id)
        da.pages[at] = listed("2.4.13"); a.keepUpdated(); assertEquals(Mornye.versionOf("2.4.12"), a.saved.musicPlugins.single().info.version)
        da.clock += 7 * 3_600_000; a.keepUpdated(); assertEquals(Mornye.versionOf("2.4.13"), a.saved.musicPlugins.single().info.version)
    }

    /** The sounds and the player's looks they saved, and the look chosen, on their other device, sealed; which sound is on stays with each. */
    @Test fun soundsAndLooks() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
        val ta = a.music.tones; val tb = b.music.tones
        val sound = ta.save("Kopi at night", SongSound(effect = "Slowed", strong = 40, pitch = 3, speed = 110, also = listOf(SoundPart("Wide", 20)), free = true, points = listOf(SoundPoint(300, 4)), side = 10)); ta.use(sound); ta.flow { MusicFlow(true, 6, true, similar = false) }; ta.here { it.copy(words = 3) }
        val look = ta.save(OwnLook(base = PlayerLook.Record.name), "Sunday record")
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        assertTrue(server.spaces.values.single().values.none { "Kopi" in it.data.toString() || "Sunday" in it.data.toString() })
        assertEquals(listOf(sound), tb.sounds); assertEquals(listOf(look), tb.looks); assertEquals(look.id, tb.chosen); assertTrue(ta.now.on); assertFalse(tb.now.on); assertEquals(MusicFlow(true, 6, true, similar = false), tb.flow); assertEquals(1, tb.here.words, "Its size is each device's own")
        // Renamed and another look chosen on b; a sound deleted on a.
        db.clock += 5000; tb.rename(tb.sounds.single(), "Teh"); tb.look("Cassette"); b.sync.run(); a.sync.run()
        assertEquals("Teh", ta.sounds.single().name); assertEquals("Cassette", ta.chosen); assertEquals(3, ta.sounds.single().pitch); assertEquals(110, ta.sounds.single().speed)
        da.clock += 9000; ta.remove(ta.sounds.single()); ta.look("Melt"); ta.remove(ta.looks.single()); a.sync.run(); b.sync.run()
        assertTrue(tb.sounds.isEmpty()); assertTrue(tb.looks.isEmpty()); assertEquals("", tb.chosen)
    }

    /** Liked songs, playlists (their order, a song taken out, one deleted), artists followed and what was played lately go both ways. */
    @Test fun music() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
        fun song(n: Int) = Song("$n", "Song $n", "audius", "Artist", "a1")
        a.music.like(song(1)); a.music.like(song(2))
        val road = a.music.newList("Road trip", listOf(song(3), song(4), song(5)))
        a.music.follow(MusicItem(MusicKind.Artist, "a1", "Artist", "audius")); a.music.follow(MusicItem(MusicKind.Album, "al", "An album", "audius"))
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        // Nothing readable on the server.
        assertTrue(server.spaces.values.single().values.none { "Road trip" in it.data.toString() || "Song 1" in it.data.toString() })
        assertEquals(listOf("1", "2").toSet(), b.saved.music.liked.map { it.id }.toSet())
        assertEquals(listOf("3", "4", "5"), b.saved.music.lists.single { it.id == road }.songs.map { it.id }); assertEquals("Road trip", b.saved.music.lists.single().name)
        assertEquals(1, b.saved.music.following.size); assertEquals(1, b.saved.music.kept.size)
        // Changed on b: a song out, two moved, renamed, one unliked, a new list; back on a.
        db.clock += 5000; b.music.removeFrom(road, 0); b.music.moveIn(road, 1, 0); b.music.rename(road, "Long drive"); b.music.like(song(1), false); val other = b.music.newList("Gym"); b.sync.run(); a.sync.run()
        assertEquals(listOf("5", "4"), a.saved.music.lists.single { it.id == road }.songs.map { it.id }); assertEquals("Long drive", a.saved.music.lists.single { it.id == road }.name)
        assertEquals(listOf("2"), a.saved.music.liked.map { it.id }); assertTrue(a.saved.music.lists.any { it.id == other })
        // Deleted on a, gone on b; played on a, there on b.
        da.clock += 9000; a.music.deleteList(road); a.music.player.play(listOf(song(9))); a.sync.run(); b.sync.run()
        assertFalse(b.saved.music.lists.any { it.id == road })
    }

    /**
     * Songs from the Browser go to the other device with where they came from (the file's link, its page), so it can download them too;
     * a list kept downloaded and the choices of how songs come go both ways, and come undone both ways.
     */
    @Test fun musicFromOtherDevices() = runBlocking<Unit> {
        val server = Server().apply { most = 256 * 1024 }; val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
        val web = WebSound.songOf("https://cdn.site.com/Lofi%20Kaki%20-%20Night%20Market.mp3", "https://site.com/p/9", null, "https://site.com/c.jpg")
        a.music.keptFromBrowser(web); a.music.keepDownloaded(LIKED, true); a.music.choose { it.copy(fromBrowser = false) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        assertTrue(server.spaces.values.single().values.none { "site.com" in it.data.toString() || "Night Market" in it.data.toString() })
        val came = b.saved.music.lists.single { it.id == BROWSER_LIST }.songs.single()
        assertEquals(web, came); assertEquals("https://site.com/p/9", came.page); assertEquals("Lofi Kaki", came.artist)
        assertEquals(listOf(LIKED), b.saved.music.keptDown); assertFalse(b.saved.music.choices.fromBrowser); assertTrue(b.saved.music.choices.fromOthers)
        assertEquals(listOf(web.key), b.music.wanted().map { it.key })
        // Changed there: the songs of other devices turned off, Liked no longer kept; and the Browser's back as they began.
        db.clock += 5000; b.music.choose { it.copy(fromOthers = false) }; b.music.keepDownloaded(LIKED, false); b.sync.run(); a.sync.run()
        assertFalse(a.saved.music.choices.fromOthers); assertTrue(a.saved.music.keptDown.isEmpty())
        // How Songs, Albums and Artists are shown goes along too.
        val asCovers = YoursView.of(null, YoursTab.Songs).copy(sort = YoursSort.Newest, only = YoursOnly.Offline)
        db.clock += 1000; b.music.view(YoursTab.Songs, asCovers); b.sync.run(); a.sync.run()
        assertEquals(asCovers, a.music.viewOf(YoursTab.Songs))
        // A song's words pasted there, moved in time here.
        db.clock += 1000; b.music.setWords(web, "[00:01.00]Pasted here", null); b.sync.run(); a.sync.run()
        assertEquals("[00:01.00]Pasted here", a.saved.music.wordsFor(web)?.text); assertTrue(server.spaces.values.single().values.none { "Pasted here" in it.data.toString() })
        da.clock += 9000; a.music.setWords(web, "[00:01.00]Pasted here", null, 500); a.sync.run(); b.sync.run(); assertEquals(500, b.saved.music.wordsFor(web)?.shift)
        da.clock += 9000; a.music.setWords(web, null, null); a.sync.run(); b.sync.run(); assertTrue(b.saved.music.words.isEmpty())
        // What the person says a song is, with a cover of their own: there too, wherever the song is, the server none the wiser; and taken back.
        val pic = kotlin.io.encoding.Base64.encode(ByteArray(40_000) { it.toByte() })
        da.clock += 9000; a.music.like(web); a.music.edit(web, SongDetails("Night Market (Rain)", "Lofi Kaki", "Hawker Tapes", 2021, 3, pickAddress(pic), pic, web)); a.sync.run(); b.sync.run()
        for (x in listOf(a, b)) { val d = x.saved.music.detailsFor(web)!!; assertEquals(listOf("Hawker Tapes", 2021, 3, pic), listOf(d.album, d.year, d.track, d.picture))
            assertEquals("Night Market (Rain)", x.saved.music.liked.single { it.key == web.key }.title); assertEquals("Hawker Tapes", x.saved.music.lists.single { it.id == BROWSER_LIST }.songs.single().album) }
        assertTrue(server.spaces.values.single().values.none { "Hawker" in it.data.toString() })
        db.clock += 200_000; b.music.edit(web, null); b.sync.run(); a.sync.run()
        for (x in listOf(a, b)) { assertTrue(x.saved.music.details.isEmpty()); assertEquals(web, x.saved.music.lists.single { it.id == BROWSER_LIST }.songs.single()); assertEquals(web, x.saved.music.liked.single { it.key == web.key }) }
        da.clock += 400_000; a.music.choose { MusicChoices() }; a.sync.run(); b.sync.run()
        assertEquals(MusicChoices(), b.saved.music.choices)
        // A playlist kept downloaded and deleted: no longer kept, on either.
        val mine = a.music.newList("Mine"); a.music.keepDownloaded(mine, true); a.sync.run(); b.sync.run()
        assertEquals(listOf(mine), b.saved.music.keptDown)
        da.clock += 9000; a.music.deleteList(mine); a.sync.run(); b.sync.run()
        assertTrue(b.saved.music.keptDown.isEmpty())
    }

    /** Played lately: a song taken out on one device is out on the other, and cleared there when cleared here. */
    @Test fun musicPlayedLatelyRemoved() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
        fun song(n: Int) = Song("$n", "Song $n", "audius", "Artist", "a1")
        a.changeMusic { it.copy(recent = listOf(song(1), song(2), song(3))) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        assertEquals(listOf("1", "2", "3"), b.saved.music.recent.map { it.id })
        db.clock += 5000; b.music.forgetRecent(setOf(song(2).key)); b.sync.run(); a.sync.run()
        assertEquals(listOf("1", "3"), a.saved.music.recent.map { it.id })
        da.clock += 9000; a.music.clearRecent(); a.sync.run(); b.sync.run()
        assertTrue(b.saved.music.recent.isEmpty())
    }

    /** Languages chosen as a new device first starts don't go over the ones the person has on their others; nor is it asked again. A profile's own go to the others. */
    @Test fun languagesJoining() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server, install = false)
        a.setPrefs { it.copy(language = "th", subtitleLang = "Thai") }; assertNull(a.sync.create())
        b.chooseLanguages(Languages("ms", "Malay")); b.languagesChosen()
        assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit(); repeat(40) { if (b.prefs.language != "th") delay(50) }; b.joined()
        assertEquals(Languages("th", "Thai"), b.prefs.languages); assertFalse(b.asksLanguages)
        a.saveProfile(null, "Ann", 5, Room.Pink, Accent.Pink, null, false, languages = Languages("zh", "Chinese"))
        val ann = a.profiles.first { it.name == "Ann" }
        assertEquals(Languages("zh", "Chinese"), a.languagesOfProfile(ann.id)); assertEquals(Languages("th", "Thai"), a.prefs.languages)
        a.saveProfile(ann, "Ann", 5, Room.Pink, Accent.Pink, null, false, languages = Languages("zh", null))
        assertEquals(null, a.languagesOfProfile(ann.id).subs)
        a.sync.turn(); b.sync.turn(); b.takeKit(); repeat(40) { if (b.languagesOfProfile(ann.id).app != "zh") delay(50) }
        assertEquals(Languages("zh", null), b.languagesOfProfile(ann.id))
    }

    /** A device that joins shows what comes, and then asks who's watching: a profile with a PIN isn't simply opened. One open to all is entered at once. */
    @Test fun joiningAsksWho() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server, install = false); b.languagesChosen()
        a.watched(t, ep(3), 300_000, 1_000_000); a.toggleSaved(t); a.saveProfile(null, "Ann", 5, Room.Pink, Accent.Pink, "1234", true)
        assertNull(a.sync.create())
        b.enter(b.profile.id); assertTrue(b.entered); assertFalse(b.joining)
        assertNull(b.sync.join(a.sync.state.code!!))
        assertTrue(b.joining); assertEquals(2, b.profiles.size); assertTrue(b.profiles.any { it.locked })
        assertTrue(b.sync.came.profiles >= 1, "${b.sync.came}"); assertTrue(b.sync.came.titles >= 1, "${b.sync.came}")
        // Its extension, brought here as the screen waits.
        b.takeKit(); repeat(20) { if (b.kitTaking) delay(50) }
        assertFalse(b.kitTaking); assertNull(b.kitStep); assertEquals(listOf("Kisskh"), b.saved.installed.map { it.info.internalName })
        b.joined(); assertFalse(b.joining); assertFalse(b.entered)
        // Creating a sync is no joining.
        val (c, _) = device(Server(), install = false); assertNull(c.sync.create()); assertFalse(c.joining)
        // One profile, open to all: straight in.
        val s2 = Server(); val (d, _) = device(s2); val (e, _) = device(s2, install = false); e.languagesChosen()
        assertNull(d.sync.create()); assertNull(e.sync.join(d.sync.state.code!!)); assertTrue(e.joining)
        e.joined(); assertTrue(e.entered)
    }

    /** A device with extensions of its own, joining others that have some it lacks, is asked first (Neko Daioh, Discord); until then nothing goes nor comes. */
    @Test fun joiningAsksAboutExtensions() = runBlocking<Unit> {
        val server = Server(); val both = """[{"internalName":"Kisskh","name":"Kisskh","url":"u","version":1},{"internalName":"Other","name":"Other","url":"u","version":1},{"internalName":"Mine","name":"Mine","url":"u","version":1}]"""
        suspend fun with(install: Boolean): Store { val (s, d) = device(server, install = install); d.pages["https://l/plugins.json"] = both; return s }
        val a = with(true); a.toggleInstall(PluginInfo("Other", "Other", "u"), list).join(); a.watched(t, ep(3), 300_000, 1_000_000)
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        suspend fun own(): Store { val b = with(false); b.toggleInstall(PluginInfo("Mine", "Mine", "u"), list).join(); return b }
        fun names(s: Store) = s.saved.installed.map { it.info.internalName }.sorted()
        // Left without an answer: not joined, and nothing of it there.
        val left = own(); assertNull(left.sync.join(code)); val q = left.sync.asking!!
        assertEquals(listOf("Kisskh", "Other"), q.more.map { it.name }.sorted()); assertEquals(listOf("Mine"), q.mine.map { it.name })
        assertTrue(left.joining); assertFalse(left.sync.on); left.sync.notNow(); assertFalse(left.joining); assertFalse(left.sync.on); assertNull(left.sync.asking)
        a.sync.run(); a.takeKit(); assertEquals(listOf("Kisskh", "Other"), names(a)); repeat(40) { if (a.sync.devices().size > 1) delay(50) }; assertEquals(1, a.sync.devices().size)
        // Its own kept: neither theirs here nor its own there, the rest synced; brought back later, put together.
        val keeps = own(); assertNull(keeps.sync.join(code)); keeps.sync.answer(false)!!.join(); assertTrue(keeps.sync.on); assertTrue(keeps.joining); keeps.takeKit()
        assertEquals(setOf(SyncPart.Sources), keeps.sync.state.off); assertEquals(listOf("Mine"), names(keeps)); assertEquals(1, keeps.saved.history.size)
        a.sync.run(); a.takeKit(); assertEquals(listOf("Kisskh", "Other"), names(a))
        // Put together: the same on both.
        val adds = own(); assertNull(adds.sync.join(code)); adds.sync.answer(true)!!.join(); adds.takeKit(); repeat(40) { if (adds.kitTaking) delay(50) }
        assertEquals(listOf("Kisskh", "Mine", "Other"), names(adds)); assertTrue(adds.sync.state.off.isEmpty())
        a.sync.run(); a.takeKit(); repeat(40) { if (a.kitTaking) delay(50) }; assertEquals(listOf("Kisskh", "Mine", "Other"), names(a))
        // Not asked: none here, or nothing here that the others lack the other way round.
        val (none, _) = device(server, install = false); assertNull(none.sync.join(code)); assertNull(none.sync.asking); assertTrue(none.sync.on)
        val same = adds; same.sync.stop(); assertNull(same.sync.join(code)); assertNull(same.sync.asking); assertTrue(same.sync.on)
    }

    @Test fun twoDevices() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        a.watched(t, ep(3), 300_000, 1_000_000); a.toggleSaved(t); a.saveProfile(null, "Ann", 5, Room.Pink, Accent.Pink, "1234", true); a.setKeys { it.copy(subdl = "secret-key") }
        assertNull(a.sync.create()); val code = a.sync.state.code!!; assertEquals(20, code.length)
        // Nothing readable of a key is on the server, nor the code.
        assertFalse(server.get(code, "k|player_subdl_key")!!.data.toString().contains("secret"))
        assertEquals("That code wasn't found. Check it and try again", b.sync.join("AAAA-AAAA-AAAA-AAAA-AAAA")); assertFalse(b.sync.on)
        assertNull(b.sync.join(prettyCode(code).lowercase()))
        assertEquals(listOf(300_000L), b.saved.history.map { it.positionMs }); assertEquals(3, b.saved.history[0].number); assertEquals("""{"id":3}""", b.saved.history[0].data); assertTrue(b.isSaved(t)); assertEquals(.3f, b.marks(t)["1:3"]!!, .02f)
        assertEquals("secret-key", b.saved.keys.subdl); val ann = b.profiles[1]; assertEquals("Ann", ann.name); assertTrue(ann.opens("1234")); assertEquals(Room.Pink, ann.room)
        // On from there, and back.
        db.clock += 5000; b.watched(t, ep(4), 100_000, 1_000_000); b.sync.run(); da.clock += 6000; a.sync.run()
        assertEquals(4, a.saved.history.single().number); assertEquals(setOf("1:3", "1:4"), a.marks(t).keys)
        // The older of two changes gives way.
        server.down = true; db.clock += 1000; b.watched(t, ep(5), 10_000, 1_000_000); b.sync.run(); assertNotNull(b.sync.error)
        // Offline, Sync's page asks for the devices: none, rather than what is thrown, which closed the app on a Mac.
        assertEquals(emptyList(), b.sync.devices()); server.down = false
        da.clock = db.clock + 1000; a.watched(t, ep(6), 20_000, 1_000_000); a.sync.run(); b.sync.run(); a.sync.run(); assertNull(b.sync.error)
        assertEquals(6, a.saved.history.single().number); assertEquals(6, b.saved.history.single().number)
        // Removed on one, gone on both; nothing sent for nothing.
        db.clock = da.clock + 1000; b.forget(t); b.toggleSaved(t); b.sync.run(); a.sync.run(); assertTrue(a.saved.history.isEmpty()); assertFalse(a.isSaved(t))
        val asked = server.asked; a.sync.run(); assertEquals(asked + 1, server.asked)
        // While the app is open: a minute apart when there is nothing to send, at once when there is; a place in what plays waits two minutes.
        a.sync.turn(); val turned = server.asked; da.clock += 20_000; a.sync.turn(); assertEquals(turned, server.asked)
        a.watched(t, ep(2), 10_000, 1_000_000); a.sync.turn(); assertEquals(turned, server.asked); assertTrue(a.sync.state.pending.isNotEmpty())
        da.clock += PLACES_EVERY - 20_000; a.sync.turn(); assertTrue(server.asked > turned); assertTrue(a.sync.state.pending.isEmpty())
        val kept = server.asked; da.clock += 1000; a.toggleSaved(t); a.sync.turn(); assertTrue(server.asked > kept); assertTrue(a.sync.state.pending.isEmpty())
        a.toggleSaved(t); a.sync.run()
        val sent = server.asked; da.clock += 61_000; a.sync.turn(); assertEquals(sent + 1, server.asked)
        // While the player is open: places and the time watched wait a quarter of an hour (only asking for what came, a minute apart); leaving sends them.
        // (The day's first minute goes at once: it is a frame's tally too, not only a count.)
        a.sync.playing = 1; a.addWatched(60_000, t); a.sync.turn(); assertTrue(a.sync.state.pending.isEmpty())
        da.clock += 61_000; a.watched(t, ep(3), 10_000, 1_000_000); a.addWatched(60_000, t)
        assertTrue(a.sync.state.pending.keys.any { it.startsWith("k|SLz|") }, "${a.sync.state.pending.keys}"); assertTrue(a.sync.state.pending.keys.all { onlyPlace(it) }, "${a.sync.state.pending.keys}")
        val played = server.asked; a.sync.turn(); assertEquals(played + 1, server.asked); assertTrue(a.sync.state.pending.isNotEmpty())
        da.clock += PLACES_EVERY; a.addWatched(60_000, t); a.sync.turn(); assertEquals(played + 2, server.asked); assertTrue(a.sync.state.pending.isNotEmpty())
        da.clock += 20_000; a.sync.turn(); assertEquals(played + 2, server.asked)
        da.clock += PLAYING_EVERY; a.sync.turn(); assertTrue(a.sync.state.pending.isEmpty())
        da.clock += 61_000; a.watched(t, ep(3), 70_000, 1_000_000); a.sync.turn(); assertTrue(a.sync.state.pending.isNotEmpty())
        a.sync.playing = 0; a.sync.run(); assertTrue(a.sync.state.pending.isEmpty())
        da.clock += 1000; b.sync.run(); assertEquals(70_000, b.saved.history.single().positionMs)
        a.forget(t); a.sync.run()
        // Another profile's things go to that profile.
        db.clock += 1000; b.enter(ann.id); withTimeout(3000) { while (b.profile.id != ann.id) delay(5) }
        b.watched(t, ep(1), 50_000, 1_000_000); b.sync.run(); a.sync.run(); assertTrue(a.saved.history.isEmpty()); assertEquals(1, a.shelfOf(ann.id).history.single().number)
        db.clock += 1000; b.setPrefs { it.copy(room = Room.Forest) }; b.sync.run(); a.sync.run(); assertEquals(Room.Forest, a.profiles[1].room)
        db.clock += 1000; b.removeProfile(ann.id); withTimeout(3000) { while (b.profiles.size > 1) delay(5) }; b.sync.run(); a.sync.run(); assertEquals(1, a.profiles.size)
        // Started again it goes on where it was.
        delay(100); val (c, _) = device(server, db.files, install = false); assertTrue(c.sync.on); assertEquals(b.sync.state.cursor, c.sync.state.cursor)
        // Stopped, it keeps what it has.
        a.watched(t, ep(2), 10_000, 1_000_000); a.sync.stop(); assertEquals(1, a.saved.history.size); a.forget(t); b.sync.run()
    }
    /** Manga goes between StreamLah devices in entries of their own, sealed, whole: SkyStream Dev never sees it. */
    @Test fun manga() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        val books = Repo("https://k/index.pb", "K", manga = true); val ext = PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga"), jar = "a.jar")
        a.toggleInstall(ext, books).join(); b.toggleInstall(ext, books).join()
        val m = Title("Overgeared", "/series/overgeared", "asura/Asura Scans", "c.jpg", type = "Manga")
        val ch = Episode("Chapter 3", null, 3, """{"url":"/c/3"}""", null, null, null)
        a.watched(m, ch, 5, 13); a.toggleSaved(m)
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        // Nothing of it in SkyStream Dev's entries, nor readable anywhere.
        assertFalse(server.spaces[code]!!.values.any { "overgeared" in it.data.toString().lowercase() })
        assertNull(b.sync.join(code))
        val p = b.saved.history.single(); assertEquals("Manga", p.title.type); assertEquals(5L to 13L, p.positionMs to p.durationMs); assertEquals(ch.data, p.data)
        assertTrue(b.isSaved(m)); assertEquals(5 / 13f, b.marks(m)["1:3"]!!, .02f)
        // Read on, and back; removed on one, gone on both.
        db.clock += 5000; b.watched(m, ch, 9, 13); b.sync.run(); da.clock += 6000; a.sync.run(); assertEquals(9L, a.saved.history.single().positionMs)
        db.clock = da.clock + 1000; b.forget(m); b.toggleSaved(m); b.sync.run(); a.sync.run(); assertTrue(a.saved.history.isEmpty()); assertFalse(a.isSaved(m))
    }
    /** Titles an older app dropped from a full Keep watching (80 of all categories) come back once from sync; not those removed or finished since. */
    @Test fun pushedOutComeBack() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server)
        val books = Repo("https://k/index.pb", "K", manga = true); a.toggleInstall(PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga"), jar = "a.jar"), books).join()
        fun show(n: Int) = t.copy(name = "Show $n", url = "https://k/show/$n")
        fun book(n: Int) = Title("Book $n", "/b/$n", "asura/Asura Scans", type = "Manga")
        val all = (1..70).map(::show) + (1..70).map(::book)
        assertNull(a.sync.create())
        for (x in all) { da.clock += 1000; a.watched(x, ep(1), 10_000, 1_000_000) }
        assertEquals(140, a.saved.history.size); a.sync.run(); assertTrue(a.sync.state.wide)
        // One removed, one finished since: they stay away.
        da.clock += 100_000; a.forget(book(3)); a.setCompleted(show(3), Details(show(3), null, null, emptyList(), null, null, listOf(ep(1)), emptyList()), true); a.sync.run()
        // As the app before left it: the newest 80, the rest standing at the server alone.
        a.changeForTests { it.copy(history = it.history.filter { p -> p.title.key != show(3).key }.take(80)) }
        val was = a.sync.state; delay(200)
        da.files[SYNC_FILE] = Json.encodeToString(SyncState.serializer(), was.copy(wide = false))
        val (b, _) = device(server, da.files, install = false); assertEquals(80, b.saved.history.size); assertFalse(b.sync.state.wide)
        b.sync.run()
        assertEquals((all.map { it.key } - show(3).key - book(3).key).toSet(), b.saved.history.map { it.title.key }.toSet())
        assertEquals(b.saved.history.sortedByDescending { it.at }.map { it.title.key }, b.saved.history.map { it.title.key }); assertEquals(10_000, b.progress(show(1))!!.positionMs)
        // Once: one gone from here since isn't looked for again, nor does anything go up for it.
        assertTrue(b.sync.state.wide); assertTrue(b.sync.state.pending.isEmpty())
        b.changeForTests { it.copy(history = it.history.dropLast(1)) }; b.sync.run(); assertEquals(137, b.saved.history.size)
    }
    /** Where a title from Kototoro was left goes to the other device until its chapters are known (issue 49), of a source not here and of a CloudStream one. */
    @Test fun importedPlace() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        val gone = Title("Novel", "/n/1", goneMihonSource("TSUNDOKU_7", "Novel Site"), type = "Novel"); val drama = Title("Drama", "https://k/1", a.sources.first().id)
        val (k, v) = KotoPlace(77, 0, .5f, 10).asMark("TSUNDOKU_7")
        a.toggleSaved(gone); a.toggleSaved(drama)
        a.changeForTests { it.copy(marks = mapOf(gone.key to mapOf(k to v), drama.key to mapOf(k to v))) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        for (t in listOf(gone, drama)) { val (key, p) = b.saved.marks[t.key]!!.entries.single().let { placeOf(it.key, it.value)!! }; assertEquals("TSUNDOKU_7", key); assertEquals(77L to 10, p.chapter to p.chapters); assertEquals(.5f, p.percent, .01f) }
    }
    /** Collections of one's own go between StreamLah devices, sealed: names, titles in and out, renamed, deleted. */
    @Test fun collections() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        val t2 = t.copy(name = "A film", url = "https://k/2", type = "Movie")
        val id = a.newCollection("Weekend", t); a.toggleIn(id, t2)
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertFalse(server.spaces[code]!!.values.any { "Weekend" in it.data.toString() })
        assertNull(b.sync.join(code))
        assertEquals(listOf("Weekend"), b.saved.collections.map { it.name }); assertEquals(setOf(t.key, t2.key), b.saved.collections[0].items.map { it.key }.toSet())
        // Out, renamed, a new one, on the other.
        db.clock += 1000; b.toggleIn(id, t); b.renameCollection(id, "Films"); val id2 = b.newCollection("Later", t2); b.sync.run(); a.sync.run()
        assertEquals(listOf("Films" to listOf(t2.key), "Later" to listOf(t2.key)), a.saved.collections.map { it.name to it.items.map { x -> x.key } })
        // Deleted on one, gone on both.
        da.clock = db.clock + 1000; a.deleteCollection(id); a.sync.run(); b.sync.run()
        assertEquals(listOf(id2), b.saved.collections.map { it.id })
        // What was only in it stays saved, on both.
        db.clock += 1000; val id3 = b.newCollection("Only", t); if (b.isSaved(t)) b.toggleSaved(t); assertFalse(b.isSaved(t)); b.deleteCollection(id3); assertTrue(b.isSaved(t)); b.sync.run(); a.sync.run(); assertTrue(a.isSaved(t))
        // Deleted with its titles: out of My list on both; one also in another collection stays there.
        db.clock += 1000; val t3 = t.copy(name = "Three", url = "https://k/3"); val id4 = b.newCollection("Backup's", t); b.toggleIn(id4, t3); b.toggleIn(id2, t3); if (!b.isSaved(t3)) b.toggleSaved(t3)
        b.watched(t, ep(1), 50_000, 1_000_000); b.watched(t3, ep(1), 50_000, 1_000_000)
        b.sync.run(); a.sync.run(); assertTrue(a.isSaved(t) && a.isSaved(t3)); assertEquals(setOf(t.key, t3.key), a.saved.history.map { it.title.key }.toSet())
        db.clock += 1000; b.deleteCollection(id4, titles = true); assertFalse(b.isSaved(t) || b.isSaved(t3)); b.sync.run(); a.sync.run()
        assertFalse(a.isSaved(t)); assertFalse(a.isSaved(t3)); assertEquals(listOf(id2), a.saved.collections.map { it.id }); assertTrue(a.saved.collections[0].items.any { it.key == t3.key })
        // Out of Keep watching too, so not followed (Discord: notifications of a deleted list's titles); one still in a collection stays.
        assertEquals(listOf(t3.key), b.saved.history.map { it.title.key }); assertEquals(listOf(t3.key), a.saved.history.map { it.title.key })
        // A category of My list taken out at once, on both.
        db.clock += 1000; b.toggleSaved(t); b.toggleSaved(t3); b.sync.run(); a.sync.run(); assertTrue(a.isSaved(t) && a.isSaved(t3))
        db.clock += 1000; b.watched(t, ep(2), 50_000, 1_000_000); b.sync.run(); a.sync.run()
        db.clock += 1000; b.unsave(listOf(t, t3)); b.leaveWatching(listOf(t, t3)); b.sync.run(); a.sync.run(); assertFalse(a.isSaved(t) || a.isSaved(t3))
        assertEquals(listOf(t3.key), a.saved.history.map { it.title.key })
    }
    /** Many chosen in the Library at once (Select): added to, moved to, removed from here or from everywhere, on both devices. */
    @Test fun manyAtOnce() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        val t2 = t.copy(name = "Two", url = "https://k/2"); val t3 = t.copy(name = "Three", url = "https://k/3")
        for (x in listOf(t, t2, t3)) a.toggleSaved(x)
        val k = a.newCollection("Korean"); val w = a.newCollection("Weekend", t3)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        fun Store.inIt(id: String) = saved.collections.first { it.id == id }.items.map { it.key }.toSet()
        // Added: still in My list, now in Korean too; one already there not twice.
        da.clock += 1000; a.addTitles(k, listOf(t, t2)); a.addTitles(k, listOf(t2)); a.sync.run(); b.sync.run()
        assertEquals(setOf(t.key, t2.key), b.inIt(k)); assertTrue(b.isSaved(t) && b.isSaved(t2)); assertEquals(2, b.saved.collections.first { it.id == k }.items.size)
        // Moved to Weekend: out of My list and Korean, only there.
        da.clock += 1000; a.moveTo(w, listOf(t, t2)); a.sync.run(); b.sync.run()
        assertFalse(b.isSaved(t) || b.isSaved(t2)); assertTrue(b.inIt(k).isEmpty()); assertEquals(setOf(t.key, t2.key, t3.key), b.inIt(w))
        // Moved back to My list: out of every collection.
        da.clock += 1000; a.moveTo(null, listOf(t)); a.sync.run(); b.sync.run()
        assertTrue(b.isSaved(t)); assertFalse(t.key in b.inIt(w))
        // Out of Weekend alone; then out of everywhere.
        da.clock += 1000; a.removeFrom(w, listOf(t2)); a.sync.run(); b.sync.run(); assertEquals(setOf(t3.key), b.inIt(w)); assertTrue(b.isSaved(t3))
        da.clock += 1000; a.removeEverywhere(listOf(t, t3)); a.sync.run(); b.sync.run()
        assertFalse(b.isSaved(t) || b.isSaved(t3)); assertTrue(b.inIt(w).isEmpty())
        // One that fills itself keeps out those taken out of it.
        da.clock += 1000; val f = a.newCollection("Filled"); a.setFill(f, FILL_ANIME); a.addTitles(f, listOf(t2)); a.removeFrom(f, listOf(t2))
        assertTrue(md5(t2.key) in a.saved.collections.first { it.id == f }.left)
    }
    /** A collection's Up next (the person's order) and how it opens (Planner or All titles) go between devices too, and into a backup. */
    @Test fun collectionOrder() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        val t2 = t.copy(name = "Two", url = "https://k/2"); val t3 = t.copy(name = "Three", url = "https://k/3"); val t4 = t.copy(name = "Four", url = "https://k/4")
        val id = a.newCollection("Korean dramas", t); a.toggleIn(id, t2); a.toggleIn(id, t3)
        fun order(s: Store) = s.saved.collections.single { it.id == id }.planned.map { it.name }
        // The first saved first, as it opens; moved, it stays where it was put.
        assertEquals(listOf(t.name, "Two", "Three"), order(a))
        a.moveIn(id, t3, -1); a.showGrid(id, true)
        assertEquals(listOf(t.name, "Three", "Two"), order(a))
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertFalse(server.spaces[code]!!.values.any { "Korean" in it.data.toString() })
        assertNull(b.sync.join(code)); b.sync.run()
        assertEquals(listOf(t.name, "Three", "Two"), order(b)); assertTrue(b.saved.collections.single().grid)
        // Moved on the other, and opened as a planner again: the same here.
        db.clock += 1000; b.moveIn(id, t2, -2); b.showGrid(id, false); b.sync.run(); a.sync.run()
        assertEquals(listOf("Two", t.name, "Three"), order(a)); assertFalse(a.saved.collections.single().grid)
        // A new one goes last, on both; one taken out leaves the rest in order.
        da.clock = db.clock + 1000; a.toggleIn(id, t4); a.toggleIn(id, t); a.sync.run(); b.sync.run()
        assertEquals(listOf("Two", "Three", "Four"), order(b))
        // In a backup.
        assertEquals(listOf("Two", "Three", "Four"), parseBackup(b.backup())!!.saved.collections.single().planned.map { it.name })
    }
    /** The kind a collection was made in (GitHub issue 43: an empty one shows only in that kind's Library) goes to the other device and into a backup. */
    @Test fun collectionKind() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        a.setPrefs { it.copy(media = Media.Novels) }
        val id = a.newCollection("To read")
        assertEquals(Media.Novels.name, a.saved.collections.single { it.id == id }.media)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.sync.run()
        assertEquals(Media.Novels.name, b.saved.collections.single { it.id == id }.media)
        assertEquals(Media.Novels.name, parseBackup(b.backup())!!.saved.collections.single { it.id == id }.media)
        // Made with a title in it, it is that title's kind, wherever it was made.
        val dramas = a.newCollection("Dramas", t)
        assertEquals(Media.Films.name, a.saved.collections.single { it.id == dramas }.media)
    }
    /** A big library's dates: the longest ago first, so its end is asked too; a source that hangs or fails holds up none of the rest; AniList's "wait" leaves them for later; cut short, what was found is kept. */
    @Test fun everyShowsDates() = runBlocking<Unit> {
        val day0 = 20_000 * DAY_MS
        val (a, d) = device(Server()); d.clock = day0; val shows = (1..60).map { t.copy(name = "Show $it", url = "https://k/s$it") }
        val asked = ArrayList<String>(); val found: suspend (Title, Long) -> AiringOf = { x, now -> asked += x.name; AiringOf(now) }
        assertTrue(a.refreshAiring(shows, found)); d.clock += 21 * 3_600_000L
        // A day later the first 24 are due again: those never asked come before them.
        assertTrue(a.refreshAiring(shows, found)); d.clock += 21 * 3_600_000L; a.refreshAiring(shows, found)
        assertEquals(shows.map { it.name }, asked.take(60)); assertEquals("Show 1", asked[60])
        // One fails, one's own time runs out: the rest are asked.
        val (b, db) = device(Server()); db.clock = day0; val five = shows.take(5); val got = ArrayList<String>()
        b.refreshAiring(five, { x, now -> if (x === five[0]) error("down"); if (x === five[1]) withTimeout(1) { awaitCancellation() }; got += x.name; AiringOf(now) })
        assertEquals(five.drop(2).map { it.name }, got)
        // Those two again in an hour, and only those.
        got.clear(); db.clock += 90 * 60_000L; b.refreshAiring(five, { x, now -> got += x.name; AiringOf(now) }); assertEquals(five.take(2).map { it.name }, got)
        // Asked to wait: nothing more is asked till then, then from the one refused on.
        val (c, dc) = device(Server()); dc.clock = day0; got.clear()
        assertTrue(c.refreshAiring(five, { x, now -> if (got.size == 2) throw Explore.AskedToWait(60); got += x.name; AiringOf(now) }))
        assertTrue(c.refreshAiring(five, { _, _ -> error("asked too soon") })); dc.clock += 61_000
        assertFalse(c.refreshAiring(five, { x, now -> got += x.name; AiringOf(now) })); assertEquals(five.map { it.name }, got)
        // Ended in the middle (an iPhone's half minute): what was found is kept, and the one it ended at isn't first again.
        val (e, de) = device(Server()); de.clock = day0; got.clear(); val there = CompletableDeferred<Unit>()
        val cut = launch { e.refreshAiring(five, { x, now -> if (x === five[1]) { there.complete(Unit); awaitCancellation() }; AiringOf(now) }) }
        there.await(); cut.cancelAndJoin()
        assertTrue(five[0].key in de.files.getValue(AIRING_FILE))
        e.refreshAiring(five, { x, now -> got += x.name; AiringOf(now) }); assertEquals(five.drop(2).map { it.name }, got)
    }
    /** New episodes since last time: nothing the first time (what is out is known), then what came out since, once; said, not again on this device. */
    @Test fun newSinceLastTime() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server)
        val show = t.copy(name = "Queen of Tears", url = "https://k/q"); a.toggleSaved(show)
        val day = dayNow(da.clock)
        a.airing = mapOf(show.key to AiringOf(da.clock, listOf(Aired(9, 1, (day - 1) * DAY_MS))))
        a.arrivals.look(); assertTrue(a.arrivals.since.isEmpty())
        delay(200)
        // Opened again a day later: episode 10 is out.
        da.clock += DAY_MS; a.arrivals.looked = false
        a.airing = mapOf(show.key to AiringOf(da.clock, listOf(Aired(9, 1, (day - 1) * DAY_MS), Aired(10, 1, da.clock - 3_600_000))))
        a.arrivals.look(); assertEquals(listOf(10), a.arrivals.since.map { it.aired.episode })
        a.arrivals.said(); delay(200)
        // Again: nothing newer, nothing said.
        a.arrivals.looked = false; a.arrivals.look(); assertTrue(a.arrivals.since.isEmpty())
    }
    /**
     * The library as Mihon's: a collection hidden from All, and the library's order and what it shows only, go to the other
     * device and into a backup; how often it is updated and whether new chapters download are each device's own, kept in a backup.
     */
    @Test fun libraryLikeMihon() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        val id = a.newCollection("NSFW", t)
        a.setHidden(id, true)
        a.setPrefs { it.copy(librarySort = LibrarySort.Unread, libraryOnly = setOf(LibraryOnly.Unread, LibraryOnly.Downloaded), libraryEvery = 6, librarySkipEnded = false, downloadNew = NewDownloads.All).narrow(LibraryOnly.Started, Narrow.Hide).narrow(LibraryOnly.Finished, Narrow.Only) }
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.sync.run(); b.takeKit()
        assertTrue(b.saved.collections.single { it.id == id }.hidden)
        assertEquals(LibrarySort.Unread, b.prefs.librarySort); assertEquals(setOf(LibraryOnly.Unread, LibraryOnly.Downloaded), b.prefs.libraryOnly)
        assertEquals(Narrow.Hide, b.prefs.narrowed(LibraryOnly.Started)); assertEquals(Narrow.Only, b.prefs.narrowed(LibraryOnly.Finished))
        assertEquals(24, b.prefs.libraryEvery); assertTrue(b.prefs.librarySkipEnded); assertEquals(NewDownloads.Off, b.prefs.downloadNew)
        // Shown again on the other: here too.
        db.clock += 1000; b.setHidden(id, false); b.sync.run(); a.sync.run()
        assertFalse(a.saved.collections.single { it.id == id }.hidden)
        da.clock = db.clock + 1000; a.setHidden(id, true)
        val back = parseBackup(a.backup())!!.saved
        assertTrue(back.collections.single { it.id == id }.hidden); assertEquals(6, back.prefs.libraryEvery); assertEquals(NewDownloads.All, back.prefs.downloadNew)
    }
    /** The Library's shelves hidden and put in order, and one Library for every kind (Silent Monarch, Discord): on the other device and in a backup; a private space's collections never named in the settings. */
    @Test fun libraryShelves() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        val x = a.newCollection("One", t); val y = a.newCollection("Two", t)
        a.arrangeShelves(listOf(y, "done", "media:Anime", x)); a.showShelf(x, false); a.showShelf("tracker:anilist", false); a.showShelf(ALL_SHELF, false); a.showShelf(mainShelf(Media.Manga), false); a.setOneLibrary(true)
        a.setPrefs { it.copy(orders = it.orders.copy(updatesCount = false)) }
        assertEquals(setOf("done", "media:Anime"), a.prefs.orders.shelfPlaces.keys)
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.sync.run(); b.takeKit()
        fun placed(s: Store) = shelvesInOrder(s.prefs.orders, s.saved.collections, listOf("media:Anime", "media:Manga", "done", x, y))
        for (s in listOf(a, b)) {
            assertEquals(listOf(y, "done", "media:Anime", x, "media:Manga"), placed(s)); assertTrue(s.saved.collections.first { it.id == x }.away)
            assertEquals(setOf("tracker:anilist", "all", "own:Manga"), s.prefs.orders.shelvesOff); assertTrue(s.prefs.orders.oneLibrary); assertFalse(s.prefs.orders.updatesCount, "the bell without its count")
            assertTrue(outOfHidden(listOf(t), s.saved.collections).isEmpty(), "a hidden shelf's titles are out of All")
        }
        db.clock += 1000; b.showShelf(x, true); b.sync.run(); a.sync.run()
        assertFalse(a.saved.collections.first { it.id == x }.away); assertEquals(4, a.saved.collections.first { it.id == x }.place)
        da.clock = db.clock + 1000; a.showShelf(y, false)
        val back = parseBackup(a.backup())!!.saved
        assertTrue(back.collections.first { it.id == y }.away); assertEquals(1, back.collections.first { it.id == y }.place); assertTrue(back.prefs.orders.oneLibrary); assertFalse(back.prefs.orders.updatesCount); assertTrue("all" in back.prefs.orders.shelvesOff)
    }
    /** All is hidden only while a collection shows; what is in none of those that show is kept in sight (Silent Monarch, Discord). */
    @Test fun allHidden() {
        val o = Orders(shelvesOff = setOf("all", "own:Manga")); val u = t.copy(name = "Other", url = "/other"); val with = OwnList("x", "Reading", listOf(t))
        assertFalse(mainOff(o, null, emptyList()), "no collection: All stays"); assertTrue(mainOff(o, null, listOf(with)))
        assertFalse(mainOff(o, null, listOf(with.copy(away = true))), "the last one hidden: All is back")
        assertTrue(mainOff(o, Media.Manga, listOf(with))); assertFalse(mainOff(o, Media.Novels, listOf(with)), "each kind's own"); assertFalse(mainOff(Orders(), null, listOf(with)))
        assertEquals(listOf(u), looseOf(listOf(t, u), listOf(with)))
    }
    /** A kind's own Library begins with that kind whatever else was moved there (Lims, Discord: Manga went after the collections). */
    @Test fun ownKindStaysFirst() {
        val mine = listOf(OwnList("x", "Reading", place = 2), OwnList("y", "Paused", place = 1)); val none = Orders(shelfPlaces = mapOf("done" to 3))
        assertEquals(listOf("media:Manga", "y", "x", "done"), shelvesInOrder(none, mine, listOf("media:Manga", "done", "x", "y"), Media.Manga))
        // Then one Library for every kind: kinds first still, until one of them is moved.
        assertEquals(listOf("media:Anime", "media:Manga", "y", "x"), shelvesInOrder(none, mine, listOf("media:Anime", "media:Manga", "x", "y")))
        // Moved there, it is where it was put; its own Library begins with it all the same.
        val moved = Orders(shelfPlaces = mapOf("media:Manga" to 3)); val ids = listOf("media:Manga", "x", "y")
        assertEquals(listOf("y", "x", "media:Manga"), shelvesInOrder(moved, mine, ids)); assertEquals(listOf("media:Manga", "y", "x"), shelvesInOrder(moved, mine, ids, Media.Manga))
        assertEquals(ids, shelvesInOrder(Orders(), emptyList(), ids, Media.Manga), "nothing moved: as it was")
    }
    /**
     * Newest first on a manga's page (Discord: it went back to oldest on leaving): kept for every manga, not for shows; on the other
     * device and in a backup, and taken back to oldest there too.
     */
    @Test fun newestFirstKept() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        a.setPrefs { it.copy(orders = Orders(newestFirst = setOf(Media.Manga), trackers = false, trackManga = true, cleanShorts = true, surf = false, surfDesk = true, listNumbers = true, askPlace = true)) }
        a.setOffCalendar(t, true)
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.sync.run(); b.takeKit()
        assertEquals(setOf(Media.Manga), b.prefs.orders.newestFirst)
        // Trackers' titles out of Keep watching (Discord "Duplication in continue watching"): on the other device and in a backup.
        assertTrue(b.prefs.orders.cleanShorts); assertTrue(parseBackup(a.backup())!!.saved.prefs.orders.cleanShorts)
        assertFalse(b.prefs.orders.surf); assertTrue(b.prefs.orders.surfDesk && b.prefs.orders.listNumbers); assertTrue(parseBackup(a.backup())!!.saved.prefs.orders.let { !it.surf && it.surfDesk && it.listNumbers })
        // A show hidden from the calendar.
        assertTrue(b.offCalendar(t)); assertEquals(a.prefs.orders.offCalendar, parseBackup(a.backup())!!.saved.prefs.orders.offCalendar)
        assertTrue(b.prefs.orders.askPlace); assertTrue(parseBackup(a.backup())!!.saved.prefs.orders.askPlace)
        assertTrue(b.prefs.orders.trackManga); assertFalse(b.prefs.orders.trackers); assertFalse(parseBackup(a.backup())!!.saved.prefs.orders.trackers)
        assertEquals(setOf(Media.Manga), parseBackup(a.backup())!!.saved.prefs.orders.newestFirst)
        db.clock += 1000; b.setPrefs { it.copy(orders = Orders()) }; b.sync.run(); a.sync.run()
        assertEquals(emptySet(), a.prefs.orders.newestFirst)
        // Completed's order from an app before it moved: an older device's entry, a profile's own kept from then; what is chosen here stays.
        val mine = Prefs().copy(orders = Orders(newestFirst = setOf(Media.Anime)))
        assertEquals(mine.orders, withPersonal(mine, """{"doneSort":"Name"}""").orders) // each profile's, as it was: not in the shared entry
        assertEquals(Orders(DoneSort.Oldest, setOf(Media.Anime)), withOwn(mine, """{"doneSort":"Oldest","size":90}""").orders)
        assertEquals(Orders(DoneSort.Score), withOwn(mine, own(Prefs().copy(orders = Orders(DoneSort.Score)))).orders)
        assertFalse("doneSort" in personal(mine) || "doneSort" in own(mine))
    }
    /** Issue 45: a source's own name on its title's page goes with a profile's own settings and its backup, off at first. */
    @Test fun sourceOwnNames() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, db) = device(server)
        assertFalse(Prefs().posters.siteNames); assertFalse(Prefs().posters.nameTags)
        a.setPrefs { it.copy(posters = it.posters.copy(siteNames = true, nameTags = true)) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.sync.run(); b.takeKit()
        assertTrue(b.prefs.posters.siteNames); assertTrue(b.prefs.posters.nameTags)
        assertTrue(parseBackup(a.backup())!!.saved.prefs.posters.siteNames)
        db.clock += 1000; b.setPrefs { it.copy(posters = it.posters.copy(siteNames = false)) }; b.sync.run(); a.sync.run()
        assertFalse(a.prefs.posters.siteNames)
    }
    /** Ambient light and what glass is made of (Discord, KnightX) go with a profile's own settings and its backup; the pages' light and the glass in its look too. */
    @Test fun lightAndGlass() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, db) = device(server)
        val lights = Lights(PageLight(LightLook.Own, LightDials(140, 85, 35, 60, 180, 0x35C4D7)), BarLight(true, 55, 20, 30, 90, 0xFF5A5A, Follows.NoDelay), GlassStyle(GlassLook.Clear, moves = false, player = false))
        a.setPrefs { it.withLights { lights } }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.sync.run(); b.takeKit()
        assertEquals(lights, b.prefs.lights); assertEquals(lights, parseBackup(a.backup())!!.saved.prefs.lights)
        db.clock += 1000; b.setPrefs { it.withLights { l -> l.copy(pages = PageLight(LightLook.Off)) } }; b.sync.run(); a.sync.run(); a.takeKit()
        assertEquals(LightLook.Off, a.prefs.lights.pages.look); assertTrue(a.prefs.lights.bars.on); assertEquals(GlassLook.Clear, a.prefs.lights.glass.look)
    }
    /** How episodes are laid out on a title's page (Discord, jeckson) goes with a profile's own settings and its backup. */
    @Test fun episodeLayout() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        assertEquals(EpisodeLayout.Automatic, Prefs().posters.episodes)
        a.setPrefs { it.copy(posters = it.posters.copy(episodes = EpisodeLayout.Cards)) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.sync.run(); b.takeKit()
        assertEquals(EpisodeLayout.Cards, b.prefs.posters.episodes)
        assertEquals(EpisodeLayout.Cards, parseBackup(a.backup())!!.saved.prefs.posters.episodes)
    }
    /** How watched titles' posters look (Discord, Zaidu Baidu) goes the same way. */
    @Test fun watchedLook() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        assertEquals(SeenLook.Grey, Prefs().posters.seen)
        a.setPrefs { it.copy(posters = it.posters.copy(seen = SeenLook.Tick)) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.sync.run(); b.takeKit()
        assertEquals(SeenLook.Tick, b.prefs.posters.seen)
        assertEquals(SeenLook.Tick, parseBackup(a.backup())!!.saved.prefs.posters.seen)
    }
    /** Seasons in words rather than posters (Discord, genome) goes the same way. */
    @Test fun seasonsInWords() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        assertTrue(Prefs().posters.seasons)
        a.setPrefs { it.copy(posters = it.posters.copy(seasons = false)) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.sync.run(); b.takeKit()
        assertFalse(b.prefs.posters.seasons)
        assertFalse(parseBackup(a.backup())!!.saved.prefs.posters.seasons)
    }
    /** Issue 37: the trailer's language and clips go with a profile's own settings, as its sound and wait did; an older app's "trailerSound" and "trailerWait" are read into them. */
    @Test fun trailerLanguage() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, db) = device(server)
        a.setPrefs { it.copy(trailer = it.trailer.copy(dubbed = false, clips = false)) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.sync.run(); b.takeKit()
        assertEquals(TrailerLook(dubbed = false, clips = false), b.prefs.trailer)
        assertEquals(TrailerLook(dubbed = false, clips = false), parseBackup(a.backup())!!.saved.prefs.trailer)
        db.clock += 1000; b.setPrefs { it.copy(trailer = it.trailer.copy(dubbed = true)) }; b.sync.run(); a.sync.run()
        assertTrue(a.prefs.trailer.dubbed); assertFalse(a.prefs.trailer.clips)
        val mine = Prefs().copy(trailer = TrailerLook(clips = false))
        assertEquals(TrailerLook(sound = true, wait = 5, clips = false), withOwn(mine, """{"trailerSound":true,"trailerWait":5,"size":90}""").trailer)
        assertEquals(TrailerLook(sound = true, clips = false), withOwn(mine, """{"trailerSound":true,"trailerWait":null}""").trailer)
        assertEquals(mine.trailer, withPersonal(mine, """{"trailerSound":true}""").trailer) // each profile's: not in the shared entry
        assertFalse("trailerSound" in own(mine) || "trailerWait" in personal(mine)); assertTrue("\"trailer\"" in own(mine))
    }
    /**
     * A list imported (anandver on Discord): a spreadsheet written out on one device brings its titles back as they were into a
     * collection on another, and those go on to the first through sync; the library's new orders (First saved, Year) go there too.
     */
    @Test fun listImported() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        val dune = Title("Dune, Part Two", "movie/693134", TMDB, type = "Movie", year = 2024); val dark = Title("Dark", "tv/70523", TMDB, type = "TvSeries", year = 2017)
        val csv = listAsCsv(listOf(dark, dune))
        val id = a.newCollection("From a friend")
        a.setPrefs { it.copy(librarySort = LibrarySort.Year) }
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.sync.run(); b.takeKit()
        assertEquals(LibrarySort.Year, b.prefs.librarySort)
        val (found, missed) = b.takeList(id, readTitleList(csv))
        assertEquals(setOf(dune.key, dark.key), found.map { it.key }.toSet()); assertTrue(missed.isEmpty())
        // Again: nothing twice.
        b.takeList(id, readTitleList(csv)); assertEquals(2, b.saved.collections.single { it.id == id }.items.size)
        b.sync.run(); a.sync.run(); a.takeKit()
        assertEquals(setOf(dune, dark), a.saved.collections.single { it.id == id }.items.toSet())
        assertEquals(2, parseBackup(a.backup())!!.saved.collections.single { it.id == id }.items.size)
    }
    /** A collection that fills itself: what is saved of its goes in, one taken out stays out; how it fills and what was taken out go to the other device and into a backup. */
    @Test fun fillByCountry() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        // Anime as the Library sorts it: by its source's kind, an anime source's.
        val frieren = Title("Frieren", "https://h/f", "x/HiAnime", type = "Anime"); val dan = Title("Dandadan", "https://h/d", "x/HiAnime", type = "Anime")
        a.toggleSaved(frieren); a.toggleSaved(t)
        val id = a.newCollection("Anime"); a.setFill(id, FILL_ANIME); a.fillCollections()
        fun names(s: Store) = s.saved.collections.single { it.id == id }.items.map { it.name }.toSet()
        // Anime alone: the drama stays out.
        assertEquals(setOf("Frieren"), names(a))
        a.toggleSaved(dan); a.fillCollections(); assertEquals(setOf("Frieren", "Dandadan"), names(a))
        // Taken out by the person: not put back.
        a.toggleIn(id, dan); a.fillCollections(); assertEquals(setOf("Frieren"), names(a))
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.sync.run()
        val there = b.saved.collections.single { it.id == id }
        assertEquals(FILL_ANIME, there.fill); assertEquals(listOf(md5(dan.key)), there.left)
        b.fillCollections(); assertEquals(setOf("Frieren"), names(b))
        // Stopped on the other: here too.
        db.clock += 1000; b.setFill(id, null); b.sync.run(); a.sync.run()
        assertNull(a.saved.collections.single { it.id == id }.fill)
        db.clock += 1000; a.setFill(id, FILL_ANIME)
        assertEquals(FILL_ANIME, parseBackup(a.backup())!!.saved.collections.single { it.id == id }.fill)
    }
    /** A collection's goal: episodes a week and a day to finish by; each episode watched to the end counts once this week. It goes to the other device, and into a backup. */
    @Test fun collectionGoal() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        val id = a.newCollection("Weekend", t)
        a.setGoal(id, 5, a.thisDay() + 6)
        fun goal(s: Store) = s.saved.collections.single { it.id == id }.goal
        val e1 = Episode("Episode 1", 1, 1, "e1", null, null, null); val e2 = Episode("Episode 2", 1, 2, "e2", null, null, null)
        // Partway isn't watched; to the end is, once however often it is told.
        a.watched(t, e1, 600_000, 3_600_000); assertEquals(0, goal(a)!!.seenIn(mondayOf(a.thisDay())))
        repeat(3) { a.watched(t, e1, 3_600_000, 3_600_000) }; a.watched(t, e2, 3_600_000, 3_600_000)
        assertEquals(2, goal(a)!!.seenIn(mondayOf(a.thisDay())))
        // Next week starts again.
        assertEquals(0, goal(a)!!.seenIn(mondayOf(a.thisDay()) + 7))
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.sync.run()
        assertEquals(5, goal(b)!!.perWeek); assertEquals(a.thisDay() + 6, goal(b)!!.by); assertEquals(2, goal(b)!!.seenIn(mondayOf(b.thisDay())))
        assertEquals(goal(a), parseBackup(a.backup())!!.saved.collections.single { it.id == id }.goal)
        // Taken away on the other: here too.
        db.clock += 1000; b.setGoal(id, 0, 0); assertNull(goal(b)); b.sync.run(); a.sync.run()
        assertNull(goal(a))
        da.clock += 1000
    }
    /** Next to watch kept sorted (A to Z), a collection's and My list's: the sort goes to the other device and into a backup; a title moved by hand keeps its place, one added later falls in by the sort. */
    @Test fun plannerSort() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, db) = device(server)
        val kim = t.copy(name = "Kim's Convenience", url = "https://k/kim"); val alice = t.copy(name = "Alice in Borderland", url = "https://k/al"); val the = t.copy(name = "The Glory", url = "https://k/gl")
        val id = a.newCollection("Dramas", kim); a.toggleIn(id, alice); a.toggleIn(id, the)
        fun c(s: Store) = s.saved.collections.single { it.id == id }
        fun names(s: Store) = planSorted(c(s).items.asReversed(), c(s).sort, c(s).order, s.planFacts()).map { it.name }
        a.sortPlan(id, PlanSort.Az, c(a).planned)
        assertEquals(listOf("Alice in Borderland", "The Glory", "Kim's Convenience"), names(a))
        listOf(t, kim).forEach { a.toggleSaved(it) }; a.sortPlan(MY_PLAN, PlanSort.Za, emptyList())
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.sync.run()
        assertEquals("az", c(b).sort); assertEquals(names(a), names(b)); assertEquals("za", b.myPlan(MY_PLAN).sort); assertFalse(b.myPlan(MY_PLAN).grid)
        assertEquals("az", parseBackup(a.backup())!!.saved.collections.single { it.id == id }.sort)
        // Moved by hand there: kept, and a new one falls in by name around it.
        db.clock += 1000; b.arrangeIn(id, listOf(kim.key, alice.key, the.key)); b.sync.run(); a.sync.run()
        assertEquals(listOf("Kim's Convenience", "Alice in Borderland", "The Glory"), names(a))
        val bee = t.copy(name = "Beef", url = "https://k/beef"); a.toggleIn(id, bee)
        assertEquals(listOf("Kim's Convenience", "Alice in Borderland", "Beef", "The Glory"), names(a))
        // Sorted again: it starts over. The person's own order: as it showed, kept.
        a.sortPlan(id, PlanSort.Az, c(a).planned); assertEquals(listOf("Alice in Borderland", "Beef", "The Glory", "Kim's Convenience"), names(a))
        val shown = planSorted(c(a).items.asReversed(), c(a).sort, c(a).order, a.planFacts())
        a.sortPlan(id, null, shown); assertNull(c(a).sort); assertEquals(shown.map { it.name }, c(a).planned.map { it.name })
    }
    /** A collection filled from a tracker's list: what is on that list goes in (not manga, nor what can't be opened); one taken out stays out. */
    @Test fun fillFromTracker() = runBlocking<Unit> {
        val (a, _) = device(Server())
        val frieren = Title("Frieren", "1", ANILIST, type = "Anime"); val dan = Title("Dandadan", "2", ANILIST, type = "Anime")
        val manga = Title("Berserk", "3", ANILIST, type = MangaParts.KIND); val done = Title("Mushishi", "4", ANILIST, type = "Anime")
        a.trackers.lists.all = mapOf(Tracker.AniList to listOf(Listed(frieren, OnList.Watching), Listed(dan, OnList.Watching), Listed(manga, OnList.Watching, manga = true), Listed(done, OnList.Completed)))
        val id = a.newCollection("Watching"); a.setFill(id, trackerFillCode(Tracker.AniList, OnList.Watching)); a.fillCollections()
        fun names() = a.saved.collections.single { it.id == id }.items.map { it.name }.toSet()
        assertEquals(setOf("Frieren", "Dandadan"), names())
        assertEquals("Watching on AniList", fillLabel(a.saved.collections.single { it.id == id }.fill!!))
        a.toggleIn(id, dan); a.fillCollections(); assertEquals(setOf("Frieren"), names())
        // Signed out there: nothing more comes, nothing goes.
        a.trackers.lists.all = emptyMap(); a.fillCollections(); assertEquals(setOf("Frieren"), names())
    }
    /** My list's planners, All's and a category's: how each opens and its order go to the other device, and into a backup. */
    @Test fun myListPlanner() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, db) = device(server)
        val t2 = t.copy(name = "Two", url = "https://k/2"); val t3 = t.copy(name = "Three", url = "https://k/3")
        listOf(t, t2, t3).forEach { a.toggleSaved(it) }
        fun order(s: Store, id: String) = myNext(s.saved.library, s.myPlan(id).order, s::progress) { false }.map { it.name }
        // Opens on its posters, the first saved first in Next to watch.
        assertTrue(a.myPlan(MY_PLAN).grid); assertEquals(listOf(t.name, "Two", "Three"), order(a, MY_PLAN))
        a.showMyGrid(MY_PLAN, false); a.moveInMine(MY_PLAN, myNext(a.saved.library, emptyList(), a::progress) { false }, t3, -2)
        a.showMyGrid("$MY_PLAN:Films", false); a.showMyGrid("tracker:anilist", false)
        assertEquals(listOf("Three", t.name, "Two"), order(a, MY_PLAN))
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.sync.run()
        assertFalse(b.myPlan(MY_PLAN).grid); assertFalse(b.myPlan("$MY_PLAN:Films").grid); assertTrue(b.myPlan("$MY_PLAN:Anime").grid); assertFalse(b.myPlan("tracker:anilist").grid)
        assertEquals(listOf("Three", t.name, "Two"), order(b, MY_PLAN))
        // Back to its posters on the other: the same here.
        db.clock += 1000; b.showMyGrid("$MY_PLAN:Films", true); b.sync.run(); a.sync.run()
        assertTrue(a.myPlan("$MY_PLAN:Films").grid)
        val back = parseBackup(a.backup())!!.saved.plans
        assertEquals(setOf(MY_PLAN, "$MY_PLAN:Films", "tracker:anilist"), back.map { it.id }.toSet()); assertFalse(back.single { it.id == MY_PLAN }.grid)
    }
    /** My list's Next to watch: the person's order, then what is partway (the latest first), then what isn't started; what was watched through and what isn't watched are left out. */
    @Test fun myNextLeavesOutTheWatched() {
        val a = t.copy(name = "A", url = "https://k/a"); val b = t.copy(name = "B", url = "https://k/b"); val c = t.copy(name = "C", url = "https://k/c")
        val d = t.copy(name = "D", url = "https://k/d"); val manga = t.copy(name = "M", url = "https://k/m", type = "Manga")
        val going = mapOf(b.key to 5L, c.key to 9L)
        fun p(x: Title) = going[x.key]?.let { Progress(x, "e", "E", 0, 0, it) }
        // Saved newest first, as My list keeps them; D watched through.
        val saved = listOf(manga, d, c, b, a)
        assertEquals(listOf("C", "B", "A"), myNext(saved, emptyList(), ::p) { it.key == d.key }.map { it.name })
        assertEquals(listOf("A", "C", "B"), myNext(saved, listOf(md5(a.key)), ::p) { it.key == d.key }.map { it.name })
    }
    /**
     * An extension turned off is kept: off on the person's other devices too (one installing it there has it off), and in a backup;
     * it brings nothing to the sources, but what was saved from it still opens. On again, on everywhere.
     */
    @Test fun extensionTurnedOff() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
        assertTrue(a.addRepo("https://l/repo.json").await()); val repo = a.saved.repos.single(); a.toggleInstall(repo.plugins.single(), repo).join()
        val id = a.sources.first { it.name == "Kisskh Asia" }.id
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertFalse(b.saved.installed.single().off)
        db.clock += 1000; b.turnExtensions(listOf(b.saved.installed.single().key), true); b.sync.run(); a.sync.run(); a.takeKit()
        assertTrue(a.saved.installed.single().off); assertTrue(a.sources.none { it.id == id }); assertTrue(a.homeSources.none { it.id == id }); assertEquals(id, a.source(id)?.id)
        // A device installing it now has it off; a backup restores it off.
        val (c, _) = device(server, install = false); assertNull(c.sync.join(a.sync.state.code!!)); c.takeKit(); assertTrue(c.saved.installed.single().off)
        val (d, _) = device(server, install = false); d.restore(d.planRestore(a.backup())!!, true); assertTrue(d.saved.installed.single().off)
        // On again on one, on the other too.
        da.clock = db.clock + 1000; a.turnExtensions(listOf(a.saved.installed.single().key), false); a.sync.run(); b.sync.run(); b.takeKit()
        assertFalse(b.saved.installed.single().off); assertTrue(b.sources.any { it.id == id })
    }
    /** A website turned off: off on the other device and in a backup, out of the sources, its saved titles still opening; on again, on there too. */
    @Test fun websiteTurnedOff() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        val site = MediaServer("site-off", ServerKind.Website, "watchsite.example", "https://watchsite.example/", site = SiteMap(search = "https://watchsite.example/?s={q}", rows = listOf(SiteRow("Latest", "https://watchsite.example/#0")), works = true))
        a.keepServer(site, null)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertTrue(b.sources.any { it.server == site.id })
        db.clock += 1000; b.turnWebsites(listOf(site.id), true); b.sync.run(); a.sync.run(); a.takeKit()
        assertTrue(a.websites.all.single().off); assertTrue(a.sources.none { it.server == site.id }); assertEquals(site.id, a.source(site.sourceId)?.server)
        assertTrue(parseBackup(a.backup())!!.saved.servers.single().off)
        da.clock = db.clock + 1000; a.turnWebsites(listOf(site.id), false); a.sync.run(); b.sync.run(); b.takeKit()
        assertFalse(b.websites.all.single().off); assertTrue(b.sources.any { it.server == site.id })
    }
    /** The Browser's bookmarks go with the profile, and are backed up; the tabs open on a device are listed on the others (never opened
     *  there), gone from them when closed; a private space's bookmarks are its own. */
    /** The Browser's Let pages be inspected is each device's own: a profile's settings go without it, and come without taking it away. */
    @Test fun inspectStaysOnItsDevice() {
        val here = Prefs().copy(browser = BrowserPrefs(inspect = true, marksBar = false))
        val sent = own(here)
        val there = withOwn(Prefs(), sent)
        assertFalse(there.browser.inspect); assertFalse(there.browser.marksBar)
        assertTrue(withOwn(here, own(Prefs())).browser.inspect)
    }

    /** Sites whose ads the person let through (the shield's panel) go with the profile to its other devices, and are backed up. */
    @Test fun adsAllowedSites() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        a.setPrefs { it.copy(browser = it.browser.copy(adsAllowed = listOf("donghua-ar.me"))) }
        a.sync.run(); b.sync.run(); b.takeKit()
        assertEquals(listOf("donghua-ar.me"), b.prefs.browser.adsAllowed)
        assertEquals(listOf("donghua-ar.me"), parseBackup(a.backup())!!.saved.prefs.browser.adsAllowed)
        FilterLists.allowed = b.prefs.browser.adsAllowed.toSet()
        assertTrue(FilterLists.offOn("https://www.donghua-ar.me/series/x")); assertTrue(FilterLists.offOn("donghua-ar.me")); assertFalse(FilterLists.offOn("https://news.example/"))
        FilterLists.allowed = emptySet()
    }

    @Test fun browserTabsAndBookmarks() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        a.mark("https://news.example/a", "A story", null, true)
        a.openTab("https://news.example/a"); a.openTab("https://video.example/watch?v=1")
        a.sync.run(); b.sync.run(); b.takeKit()
        assertEquals(listOf("https://news.example/a"), b.marks.map { it.url })
        assertEquals(listOf("https://news.example/a", "https://video.example/watch?v=1"), b.tabsElsewhere.single().second.map { it.url })
        assertTrue(b.openTabs.tabs.isEmpty())
        // Taken out on the other: gone here too.
        db.clock += 1000; b.mark("https://news.example/a", "", null, false); b.sync.run(); a.sync.run(); a.takeKit()
        assertTrue(a.marks.isEmpty())
        da.clock = db.clock + 1000; a.closeTabs { _, _ -> true }; a.sync.run(); b.sync.run(); b.takeKit()
        assertTrue(b.tabsElsewhere.isEmpty())
        assertEquals(listOf("https://news.example/a"), a.openTabs.closed.map { it.url }.take(1))
        a.mark("https://news.example/b", "Another", null, true)
        assertEquals(listOf("https://news.example/b"), parseBackup(a.backup())!!.saved.prefs.browser.marks.map { it.url })
    }
    /** What brings titles goes between StreamLah devices: lists, the extensions installed from them, add-ons, Nuvio lists, playlists and keys; added, changed and taken away. */
    @Test fun extensions() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
        assertTrue(a.addRepo("https://l/repo.json").await()); val repo = a.saved.repos.single(); a.toggleInstall(repo.plugins.single(), repo).join()
        assertTrue(a.addAddon("https://add.on").await()); assertTrue(a.addNuvio("https://n/list.json").await()); a.turn(a.saved.nuvio.single(), a.saved.nuvio.single().scrapers[1])
        a.setPlaylists { it + Playlist("https://tv/x.m3u", "TV") }; a.setKeys { it.copy(rd = "rd-secret") }
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertFalse(server.spaces[code]!!.values.any { "add.on" in it.data.toString() || "rd-secret" in it.data.toString() })
        // B had a list of its own: both end with both.
        db.pages["https://m/repo.json"] = """{"name":"M","pluginLists":["https://m/p.json"]}"""; db.pages["https://m/p.json"] = "[]"; da.pages["https://m/repo.json"] = db.pages["https://m/repo.json"]!!; da.pages["https://m/p.json"] = "[]"
        assertTrue(b.addRepo("https://m/repo.json").await())
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals(setOf("https://l/repo.json", "https://m/repo.json"), b.saved.repos.map { it.url }.toSet()); assertEquals(listOf("Kisskh"), b.saved.installed.map { it.info.internalName }); assertEquals("https://l/repo.json", b.saved.installed[0].repo)
        assertEquals(listOf("https://add.on"), b.saved.addons.map { it.base }); assertEquals(listOf("y"), b.saved.nuvio.single().turned); assertEquals(listOf("TV"), b.saved.playlists.map { it.name }); assertEquals("rd-secret", b.saved.keys.rd)
        assertTrue(b.sources.any { it.name == "Kisskh Asia" })
        a.sync.run(); a.takeKit(); assertEquals(2, a.saved.repos.size)
        // Changed on one, the same on the other; nothing comes back that wasn't changed.
        db.clock += 1000; b.turnAddon(b.saved.addons.single()); b.turn(b.saved.nuvio.single(), b.saved.nuvio.single().scrapers[0]); b.setPlaylists { l -> l.map { it.copy(name = "Telly") } }
        // The scrapers put first, in the person's order, too.
        b.pinScrapers(b.saved.nuvio.single(), listOf("x", "y"), listOf("y", "x")); b.sync.run(); a.sync.run(); a.takeKit()
        assertTrue(a.saved.addons.single().off); assertEquals(setOf("x", "y"), a.saved.nuvio.single().turned.toSet()); assertEquals("Telly", a.saved.playlists.single().name); assertEquals(listOf("y", "x"), a.saved.nuvio.single().pinned)
        // And into a backup.
        val (c, _) = device(server, install = false); c.restore(c.planRestore(a.backup())!!, true); assertEquals(listOf("y", "x"), c.saved.nuvio.single().pinned)
        val pending = a.sync.state.pending.size; a.takeKit(); assertEquals(pending, a.sync.state.pending.size)
        // Taken away on one, gone from the other.
        da.clock = db.clock + 1000; a.forgetExtensions(a.saved.installed.toList()).join(); assertTrue(a.saved.installed.isEmpty()); a.removeRepo(a.saved.repos.first { it.url == "https://m/repo.json" }, false).join(); a.removeAddon(a.saved.addons.single()); a.removeNuvio(a.saved.nuvio.single()); a.setPlaylists { emptyList() }
        a.sync.run(); b.sync.run(); b.takeKit()
        assertTrue(b.saved.installed.isEmpty()); assertEquals(listOf("https://l/repo.json"), b.saved.repos.map { it.url }); assertTrue(b.saved.addons.isEmpty()); assertTrue(b.saved.nuvio.isEmpty()); assertTrue(b.saved.playlists.isEmpty())
        // Put back on the other, back here too.
        db.clock = da.clock + 1000; val r = b.saved.repos.single(); b.toggleInstall(r.plugins.single(), r).join(); b.sync.run(); a.sync.run(); a.takeKit(); assertEquals(listOf("Kisskh"), a.saved.installed.map { it.info.internalName })
    }
    /** A Mangayomi list, a source installed from it and a setting of its own: on the other device, and in a backup; one written in Dart is not installed. */
    @Test fun mangayomi() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server, install = false); val (b, _) = device(server, install = false); val (c, _) = device(server, install = false)
        assertTrue(a.addRepo("https://myo/index.json").await())
        val repo = a.saved.repos.single(); assertTrue(repo.myo); assertEquals(listOf(false, true), repo.plugins.map { it.dart })
        a.toggleInstall(repo.plugins.single { !it.dart }, repo).join()
        val src = a.sources.single { it.myo }; assertEquals("Test", src.name)
        a.setMangaSetting(src, "group", JsonPrimitive("g1"))
        val prefs = a.saved.installed.single().prefs; assertTrue(prefs.isNotEmpty())
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.takeKit()
        assertTrue(b.saved.repos.single().myo); assertEquals(listOf("myo-manga-123"), b.saved.installed.map { it.info.internalName }); assertEquals(prefs, b.saved.installed.single().prefs)
        assertTrue(b.sources.any { it.myo && it.name == "Test" })
        c.restore(c.planRestore(a.backup())!!, true)
        assertTrue(c.saved.repos.single().myo); assertEquals(prefs, c.saved.installed.single().prefs); assertTrue(c.sources.any { it.myo })
    }
    /** A Yorin list, its extension and what it keeps (its source's settings): synced, and back from a backup. */
    @Test fun yorin() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server, install = false); val (b, _) = device(server, install = false); val (c, _) = device(server, install = false)
        assertTrue(a.addRepo("https://yorin/index.json").await())
        val repo = a.saved.repos.single(); assertTrue(repo.yorin); assertFalse(repo.myo)
        a.toggleInstall(repo.plugins.single(), repo).join()
        val i = a.saved.installed.single(); assertTrue(i.hasSettings); assertTrue(i.path.endsWith(".js")); assertTrue(i.info.yorin)
        val src = a.sources.single { it.yorin != null }; assertEquals("Test", src.name); assertTrue(src.myo)
        a.setMangaSetting(src, "q", JsonPrimitive("b"))
        val prefs = a.saved.installed.single().prefs; assertEquals(mapOf("y0:q" to "\"b\""), prefs)
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.takeKit()
        assertTrue(b.saved.repos.single().yorin); assertEquals(listOf("yrn-en.test"), b.saved.installed.map { it.info.internalName }); assertEquals(prefs, b.saved.installed.single().prefs)
        assertTrue(b.sources.any { it.yorin == 0 && it.name == "Test" })
        assertEquals("b", b.mangaSettings(b.sources.single { it.yorin != null }).single().value?.jsonPrimitive?.content, "its settings as they were set")
        c.restore(c.planRestore(a.backup())!!, true)
        assertTrue(c.saved.repos.single().yorin); assertEquals(prefs, c.saved.installed.single().prefs); assertTrue(c.sources.any { it.yorin != null })
    }
    /** An Aidoku list, its source and what it keeps (its settings): synced, and back from a backup. */
    @Test fun aidoku() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server, install = false); val (b, _) = device(server, install = false); val (c, _) = device(server, install = false)
        assertTrue(a.addRepo("https://aidoku/index.min.json").await(), a.notice)
        val repo = a.saved.repos.single(); assertTrue(repo.aidoku); assertFalse(repo.myo); assertEquals("Test sources", repo.name)
        assertEquals("https://aidoku/sources/en.test-v1.aix", repo.plugins.single().url)
        a.toggleInstall(repo.plugins.single(), repo).join()
        val i = a.saved.installed.single(); assertTrue(i.hasSettings); assertTrue(i.path.endsWith(".aix")); assertTrue(i.info.aidoku)
        val src = a.sources.single { it.myo }; assertEquals("Test", src.name)
        a.setMangaSetting(src, "q", JsonPrimitive(true))
        val prefs = a.saved.installed.single().prefs; assertTrue(prefs["q"] != null, "kept: $prefs")
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.takeKit()
        assertTrue(b.saved.repos.single().aidoku); assertEquals(listOf("adk-en.test"), b.saved.installed.map { it.info.internalName }); assertEquals(prefs, b.saved.installed.single().prefs)
        assertEquals("true", b.mangaSettings(b.sources.single { it.myo }).single().value?.jsonPrimitive?.content, "its settings as they were set")
        c.restore(c.planRestore(a.backup())!!, true)
        assertTrue(c.saved.repos.single().aidoku); assertEquals(prefs, c.saved.installed.single().prefs); assertTrue(c.sources.any { it.myo })
    }
    /**
     * A Kotatsu plugin: its list and the sources chosen of it synced, installed by the other device from the one file they
     * share (fetched once); a source's setting set there too; one removed leaves the file to the other, the last takes it away.
     * Where the host doesn't run (Android 6 and 7), kept and not installed. Back from a backup.
     */
    @Test fun kotatsu() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
        val (c, dc) = device(server, install = false); val (e, de) = device(server, install = false); de.canRead = false
        assertTrue(a.addRepo("https://kt/uma.jar").await(), a.notice)
        val repo = a.saved.repos.single(); assertTrue(repo.kotatsu); assertEquals("UMA", repo.name); assertEquals(2, repo.plugins.size)
        repo.plugins.forEach { a.toggleInstall(it, repo).join() }
        assertEquals(2, a.saved.installed.size); assertEquals(1, a.saved.installed.map { it.path }.distinct().size, "one file for both")
        assertEquals(1, da.disk.keys.count { "kotatsu-" in it })
        val asura = a.sources.single { it.manga == "20" }; assertEquals("Asura Scans", asura.name); assertTrue(a.sources.any { it.manga == "21" })
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.takeKit()
        a.setMangaSetting(asura, "domain", JsonPrimitive("asuracomic.net")); a.sync.run(); db.mangaAsked.clear(); b.sync.run(); b.takeKit()
        assertTrue(b.saved.repos.single().kotatsu)
        assertEquals(setOf("kotatsu.uma.asurascans", "kotatsu.uma.flamecomics"), b.saved.installed.map { it.info.internalName }.toSet())
        assertEquals(1, b.saved.installed.map { it.path }.distinct().size); assertEquals(1, db.disk.keys.count { "kotatsu-" in it })
        assertTrue(db.mangaAsked.any { "\"setting\"" in it && "domain" in it && "asuracomic.net" in it }, "its setting, set there")
        // Not run on Android 6 and 7: kept, not installed.
        assertNull(e.sync.join(code)); e.takeKit()
        assertTrue(e.saved.installed.none { it.info.kotatsu }, "${e.saved.installed}")
        assertTrue(de.disk.keys.none { "kotatsu-" in it }, "${de.disk.keys}")
        // One removed: the other keeps the file; the last removed takes it.
        a.removeExtension(a.saved.installed.single { it.info.internalName == "kotatsu.uma.asurascans" }).join()
        assertEquals(1, da.disk.keys.count { "kotatsu-" in it }); assertTrue(a.sources.none { it.manga == "20" })
        a.removeExtension(a.saved.installed.single()).join()
        assertTrue(da.disk.keys.none { "kotatsu-" in it }, "${da.disk.keys}")
        // Installed again: fetched anew, not the file taken away.
        a.toggleInstall(repo.plugins.first(), repo).join(); assertEquals(1, da.disk.keys.count { "kotatsu-" in it }); assertTrue(da.fileThere(a.saved.installed.single().path))
        c.restore(c.planRestore(b.backup())!!, true)
        assertTrue(c.saved.repos.single().kotatsu); assertEquals(2, c.saved.installed.size); assertEquals(1, dc.disk.keys.count { "kotatsu-" in it })
    }
    /**
     * IReader's list and one of its extensions (GitHub issue 30): kept with the novels', its titles novels; the other devices
     * have both, Android 6 and 7 keep them without installing, and a backup brings them back.
     */
    @Test fun ireader() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
        val (c, dc) = device(server, install = false); val (e, de) = device(server, install = false); de.canRead = false
        listOf(da, db, dc, de).forEach { it.ireader = true }
        assertTrue(a.addRepo("https://ir/index.min.json").await(), a.notice)
        val repo = a.saved.repos.single(); assertTrue(repo.ireader && repo.hostNovel, "$repo"); assertEquals(2, repo.plugins.size)
        assertEquals("https://ir/index.min.json", repo.url, "its list as it is (it has no index.pb)")
        assertEquals(Kind.Novels, kindOfList(repo)); assertTrue(repo.plugins.all { it.tvTypes == listOf(NovelParts.KIND) })
        a.toggleInstall(repo.plugins.first { it.internalName == "ireader.lunox.en" }, repo).join()
        val lunox = a.sources.single { it.manga == "30" }; assertTrue(lunox.hostNovel); assertEquals(setOf(Media.Novels), lunox.mediaCan())
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.takeKit()
        assertTrue(b.saved.repos.single().ireader); assertEquals(listOf("ireader.lunox.en"), b.saved.installed.map { it.info.internalName })
        assertTrue(b.sources.any { it.manga == "30" && it.hostNovel })
        // Not run on Android 6 and 7: kept, not installed.
        assertNull(e.sync.join(code)); e.takeKit()
        assertTrue(e.saved.installed.none { it.info.ireader }, "${e.saved.installed}")
        c.restore(c.planRestore(b.backup())!!, true)
        assertTrue(c.saved.repos.single().ireader); assertEquals(listOf("ireader.lunox.en"), c.saved.installed.map { it.info.internalName })
    }
    /** A file that isn't the one its Yorin list names isn't installed. */
    @Test fun yorinChecked() = runBlocking<Unit> {
        val server = Server(); val (a, d) = device(server, install = false)
        d.pages["https://yorin/index.json"] = d.pages["https://yorin/index.json"]!!.replace(Regex("\"sha256\":\"[0-9a-f]+\""), "\"sha256\":\"00\"")
        assertTrue(a.addRepo("https://yorin/index.json").await())
        a.toggleInstall(a.saved.repos.single().plugins.single(), a.saved.repos.single()).join()
        assertTrue(a.saved.installed.isEmpty()); assertTrue(d.disk.keys.none { it.endsWith(".js") }, "its file is gone")
    }
    /** A registry of Sora's modules and a module installed from it: synced, and back from a backup; a script that isn't a module not kept. */
    @Test fun sora() = runBlocking<Unit> {
        val server = Server(); val (a, d) = device(server, install = false); val (b, _) = device(server, install = false); val (c, _) = device(server, install = false)
        assertTrue(a.addRepo("https://sora/modules.json").await(), a.notice)
        val repo = a.saved.repos.single(); assertTrue(repo.sora); assertFalse(repo.myo); assertEquals("me", repo.name)
        // The one kept for another app (Eclipse's) beside it isn't offered.
        assertEquals(listOf("Test"), repo.plugins.map { it.name })
        a.toggleInstall(repo.plugins.single(), repo).join()
        val i = a.saved.installed.single(); assertTrue(i.path.endsWith(".js")); assertTrue(i.info.sora)
        val src = a.sources.single { it.myo }; assertEquals("Test", src.name)
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.takeKit()
        assertTrue(b.saved.repos.single().sora); assertEquals(listOf(i.info.internalName), b.saved.installed.map { it.info.internalName })
        assertTrue(b.sources.any { it.myo && it.name == "Test" })
        c.restore(c.planRestore(a.backup())!!, true)
        assertTrue(c.saved.repos.single().sora); assertEquals(listOf(i.info.internalName), c.saved.installed.map { it.info.internalName })
        // A script that isn't a module: refused, its file gone.
        val (e, ed) = device(server, install = false)
        ed.pages["https://sora/test.json"] = ed.pages["https://sora/test.json"]!!.replace("https://sora/test.js", "https://x/not.js")
        assertTrue(e.addRepo("https://sora/modules.json").await())
        e.toggleInstall(e.saved.repos.single().plugins.single(), e.saved.repos.single()).join()
        assertTrue(e.saved.installed.isEmpty())
    }
    /** A Vega list, its provider and what it keeps (its settings): synced, and back from a backup. */
    @Test fun vega() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server, install = false); val (b, _) = device(server, install = false); val (c, _) = device(server, install = false)
        assertTrue(a.addRepo("https://vega/manifest.json").await())
        val repo = a.saved.repos.single(); assertTrue(repo.vega); assertEquals("vega", repo.name)
        a.toggleInstall(repo.plugins.single(), repo).join()
        val i = a.saved.installed.single(); assertTrue(i.hasSettings); assertTrue(i.path.endsWith(".vega"))
        val src = a.sources.single { it.vega }; assertEquals("Test", src.name)
        a.setMangaSetting(src, "q", JsonPrimitive("b"))
        val prefs = a.saved.installed.single().prefs; assertEquals(mapOf("q" to "\"b\""), prefs)
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.takeKit()
        assertTrue(b.saved.repos.single().vega); assertEquals(listOf("vega-t"), b.saved.installed.map { it.info.internalName }); assertEquals(prefs, b.saved.installed.single().prefs)
        assertTrue(b.sources.any { it.vega && it.name == "Test" })
        assertEquals("b", b.mangaSettings(b.sources.single { it.vega }).single().value?.jsonPrimitive?.content, "its settings as they were set")
        c.restore(c.planRestore(a.backup())!!, true)
        assertTrue(c.saved.repos.single().vega); assertEquals(prefs, c.saved.installed.single().prefs); assertTrue(c.sources.any { it.vega })
    }
    /** A Vega provider is checked as CloudStream's sources are (a user asked which of Zenda-Cross's work): its catalog's row, a title on it, its links. */
    @Test fun vegaChecked() = runBlocking<Unit> {
        val (a, _) = device(Server(), install = false)
        assertTrue(a.addRepo("https://vega/manifest.json").await())
        val repo = a.saved.repos.single(); a.toggleInstall(repo.plugins.single(), repo).join()
        val src = a.sources.single { it.vega }
        assertEquals(listOf(src.id), a.checkable.filter { it.vega }.map { it.id })
        a.checkAll(a.checkable.filter { it.vega })
        val c = a.checks[src.id]!!
        assertEquals(Store.Health.Working, c.health, c.note); assertEquals(tr("Links found: {1}", 1), c.note)
    }
    /** Many extensions come at once: downloaded several at a time, given to the engine one at a time, all installed and counted. */
    @Test fun manyExtensions() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
        val plugins = (1..12).joinToString(",", "[", "]") { """{"internalName":"P$it","name":"P$it","url":"u$it","version":1}""" }
        for (d in listOf(da, db)) { d.pages["https://z/repo.json"] = """{"name":"Z","pluginLists":["https://z/p.json"]}"""; d.pages["https://z/p.json"] = plugins }
        assertTrue(a.addRepo("https://z/repo.json").await()); val repo = a.saved.repos.single()
        for (p in repo.plugins) a.toggleInstall(p, repo).join()
        assertEquals(12, a.saved.installed.size)
        assertNull(a.sync.create()); db.downloadWait = 40
        val steps = ArrayList<Int>(); val watch = launch(Dispatchers.Default) { while (true) { b.kitStep?.second?.let { if (steps.lastOrNull() != it) steps += it }; delay(2) } }
        assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit(); repeat(100) { if (b.kitTaking) delay(50) }; watch.cancel()
        assertEquals((1..12).map { "P$it" }.toSet(), b.saved.installed.map { it.info.internalName }.toSet())
        assertTrue(db.mostDownloading.get() > 1, "downloads went one at a time"); assertTrue(db.mostDownloading.get() <= 6)
        // Their sources came with them: none was loaded to install it (one may be, as Home shows it).
        assertTrue(db.loads.get() <= 1, "${db.loads.get()} loaded"); assertTrue(b.busy.isEmpty())
        assertTrue(steps.isNotEmpty()); assertEquals(steps.sorted(), steps)
        assertEquals("12 extensions added", b.notice)
        // Of another version than was sent: each loaded to name its sources, still one at a time.
        val (c, dc) = device(server, install = false)
        dc.pages["https://z/repo.json"] = da.pages["https://z/repo.json"]!!; dc.pages["https://z/p.json"] = plugins.replace("\"version\":1", "\"version\":2"); dc.downloadWait = 40
        assertNull(c.sync.join(a.sync.state.code!!)); c.takeKit(); repeat(100) { if (c.kitTaking) delay(50) }
        assertEquals(12, c.saved.installed.size); assertEquals(12, dc.loads.get()); assertEquals(1, dc.mostLoading.get())
    }
    /**
     * A CloudStream extension's sources go with it: another device with the same version only downloads it and lists them at once,
     * loading it when one is first used; a backup does the same. Its settings screen is known before it loads.
     */
    /** Many updates are converted gently, each before the one in use is let go; one by hand, and where nothing is converted, straight. */
    @Test fun updatesConvertGently() = runBlocking<Unit> {
        suspend fun asked(converts: Boolean, go: suspend (Store) -> Unit): List<String> {
            val (a, da) = device(Server(), install = false); da.converts = converts
            assertTrue(a.addRepo("https://l/repo.json").await()); val repo = a.saved.repos.single(); a.toggleInstall(repo.plugins.single(), repo).join()
            runCatching { a.details(t) }
            // As an older version of it: the list has a newer one.
            a.changeForTests { s -> s.copy(repos = s.repos.map { r -> r.copy(plugins = r.plugins.map { it.copy(version = it.version + 1) }) }) }
            da.askedOfFiles.clear(); go(a)
            assertEquals(0, a.updates); return da.askedOfFiles.toList()
        }
        val v = asked(true) { it.updateAll().join() }
        assertEquals(listOf("convertPlugin", "unloadPlugin", "loadPlugin"), v)
        assertEquals(listOf("unloadPlugin", "loadPlugin"), asked(true) { s -> s.updateOne(s.saved.installed.single(), s.saved.repos.single()).join() })
        assertEquals(listOf("unloadPlugin", "loadPlugin"), asked(false) { it.updateAll().join() })
    }
    @Test fun extensionsListedAtOnce() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
        // The same extension on both: Home may load it on the second before it is looked at below, and what it says then is kept.
        da.settingsScreen = true; db.settingsScreen = true
        assertTrue(a.addRepo("https://l/repo.json").await()); val repo = a.saved.repos.single(); a.toggleInstall(repo.plugins.single(), repo).join()
        assertTrue(a.saved.installed.single().hasSettings)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        val i = b.saved.installed.single()
        assertEquals(listOf("Kisskh Asia"), i.sources.map { it.name }); assertEquals("Kisskh", i.sources.single().plugin); assertTrue(i.sources.single().hasMainPage); assertTrue(i.hasSettings)
        assertTrue(b.sources.any { it.name == "Kisskh Asia" }); assertTrue(db.loads.get() <= 1, "${db.loads.get()} loaded")
        // Used, it is loaded (once).
        runCatching { b.details(t) }; assertEquals(1, db.loads.get())
        // From a backup, the same.
        val (c, dc) = device(server, install = false); c.restore(c.planRestore(a.backup())!!, true)
        assertEquals(listOf("Kisskh Asia"), c.saved.installed.single().sources.map { it.name }); assertTrue(dc.loads.get() <= 1)
    }
    /** A private space opened while sync installs the profile's extensions: those under way end in the profile, the rest wait till it
     *  locks; none lands in the space (as an iPhone showed "Installing Kubb, 4 of 37" inside one). */
    @Test fun spaceWhileInstalling() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
        val plugins = (1..12).joinToString(",", "[", "]") { """{"internalName":"P$it","name":"P$it","url":"u$it","version":1}""" }
        for (d in listOf(da, db)) { d.pages["https://z/repo.json"] = """{"name":"Z","pluginLists":["https://z/p.json"]}"""; d.pages["https://z/p.json"] = plugins }
        assertTrue(a.addRepo("https://z/repo.json").await()); val repo = a.saved.repos.single()
        for (p in repo.plugins) a.toggleInstall(p, repo).join()
        // Slow enough that the space opens while they come: they are only downloaded, their sources came with them.
        assertNull(a.sync.create()); db.downloadWait = 250
        assertNull(b.sync.join(a.sync.state.code!!))
        val taking = launch(Dispatchers.Default) { b.takeKit() }
        withTimeout(5000) { while (b.kitStep == null) delay(5) }
        assertTrue(b.openSpace("hunter22", again = true))
        assertFalse(b.kitTaking); assertTrue(b.saved.installed.isEmpty(), "the profile's extensions went into the space")
        taking.join(); delay(200); assertTrue(b.saved.installed.isEmpty())
        b.lockSpace()
        val some = b.saved.installed.size; assertTrue(some in 1..11, "$some")
        b.takeKit(); assertEquals(12, b.saved.installed.size)
    }
    /** Live TV: a playlist kept from a file goes in pieces and is put together whole; the row on Home, its order and what is left out, as last set. */
    @Test fun live() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
        val m3u = "#EXTM3U\n" + (1..900).joinToString("") { "#EXTINF:-1 group-title=\"News\",Channel $it 中文\nhttp://tv.example/$it.m3u8\n" }
        assertTrue(m3u.length > 50_000)
        assertEquals("900 channels", a.live.addFile(m3u)); val kept = a.saved.playlists.single()
        a.setPrefs { it.copy(livePinned = listOf("live|http://tv.example/3.m3u8", "live|http://tv.example/1.m3u8"), liveHidden = setOf("live|http://tv.example/2.m3u8"), liveOff = setOf("x/y")) }
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertTrue(server.spaces[code]!!.keys.count { it.startsWith("k|SLf|") } >= 3); assertFalse(server.spaces[code]!!.values.any { "Channel 5" in it.data.toString() })
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals(listOf(kept), b.saved.playlists); assertEquals(m3u, db.files[kept.url.removePrefix("kept:")])
        assertEquals(a.prefs.livePinned, b.prefs.livePinned); assertEquals(setOf("live|http://tv.example/2.m3u8"), b.prefs.liveHidden); assertEquals(setOf("x/y"), b.prefs.liveOff)
        assertTrue(db.files.filterKeys { it.startsWith("syncpart-") }.values.all { it.isEmpty() })
        // Its pieces don't go up again from there.
        val asked = server.asked; b.sync.run(); assertEquals(asked + 1, server.asked)
        // Moved on one, the same on the other.
        db.clock += 1000; b.setPrefs { it.copy(livePinned = it.livePinned.reversed(), liveHome = false) }; b.sync.run(); a.sync.run(); a.takeKit()
        assertEquals(listOf("live|http://tv.example/1.m3u8", "live|http://tv.example/3.m3u8"), a.prefs.livePinned); assertFalse(a.prefs.liveHome)
        // Round channels are the person's look: chosen on one, the same on the other, and in a backup.
        db.clock += 1000; b.setPrefs { it.copy(liveRound = true) }; b.sync.run(); a.sync.run(); a.takeKit()
        assertTrue(a.prefs.liveRound); assertTrue(parseBackup(b.backup())!!.saved.prefs.liveRound)
        // A theme of their own, in use and among Your themes, with fancy letters: the same on the other, and in a backup.
        val mine = OwnTheme("t1", "Sakura", 0x2A1030, 0xFF7EB6, text = 0xFFEEDD)
        db.clock += 1000; b.setPrefs { it.copy(room = Room.Custom, theme = mine, themes = listOf(mine), letters = AppLetters.Pixel, glassy = true) }; b.sync.run(); a.sync.run(); a.takeKit()
        assertEquals(Room.Custom, a.prefs.room); assertTrue(a.prefs.theme!!.sameAs(mine)); assertEquals(listOf(mine), a.prefs.themes); assertEquals(AppLetters.Pixel, a.prefs.letters); assertTrue(a.prefs.glassy)
        assertEquals(listOf(mine), parseBackup(b.backup())!!.saved.prefs.themes)
        db.clock += 1000; b.setPrefs { it.copy(room = Room.Ink, letters = AppLetters.Own, glassy = false) }; b.sync.run(); a.sync.run(); a.takeKit()
        // A group of the person's own, chosen for the row: there on the other, the row its channels in its order.
        da.clock = db.clock + 1000; a.live.start(); while (a.live.channels.isEmpty() || a.live.loading) delay(20)
        val ch = a.live.channels.first { it.title.name == "Channel 7 中文" }; val id = a.live.newGroup("My fave channels", ch)
        a.live.toggleIn(id, a.live.channels.first { it.title.name == "Channel 2 中文" }); a.setPrefs { it.copy(liveRowFrom = id) }
        assertEquals(listOf("Channel 7 中文", "Channel 2 中文"), a.live.row().map { it.title.name })
        a.sync.run(); b.sync.run(); b.takeKit()
        assertEquals(a.prefs.liveGroups, b.prefs.liveGroups); assertEquals(id, b.prefs.liveRowFrom)
        assertFalse(server.spaces[code]!!.values.any { "My fave channels" in it.data.toString() })
        // Its channels as they are, so one its playlist drops stays on both; sealed, in a backup too, and the settings' part of sync.
        assertEquals(setOf("Channel 7 中文", "Channel 2 中文"), a.saved.liveKept.values.map { it.title.name }.filter { it in listOf("Channel 7 中文", "Channel 2 中文") }.toSet()); assertEquals(a.saved.liveKept, b.saved.liveKept)
        assertTrue(server.spaces[code]!!.keys.any { it.startsWith("k|SLK|") }); assertFalse(server.spaces[code]!!.values.any { "Channel 7" in it.data.toString() })
        assertEquals(SyncPart.Settings, partOf("k|" + liveKeptKey(ch.title.key))); assertEquals(b.saved.liveKept, parseBackup(b.backup())!!.saved.liveKept)
        // From the one device to the other, not only read from the playlist by each: a name given to one.
        da.clock += 1000; a.live.rename(a.saved.liveKept[ch.title.key]!!, "Seven"); a.sync.run(); b.sync.run(); b.takeKit()
        assertEquals("Seven", b.saved.liveKept[ch.title.key]?.title?.name)
        // Arranged on the other: the group's order, not what is kept on Home.
        db.clock = da.clock + 1000; b.live.arrange(b.prefs.liveGroups.single().keys.reversed()); b.sync.run(); a.sync.run(); a.takeKit()
        assertEquals(listOf("Channel 2 中文", "Channel 7 中文"), a.live.row().map { it.title.name }); assertEquals(listOf("live|http://tv.example/1.m3u8", "live|http://tv.example/3.m3u8"), a.prefs.livePinned)
        // An entry from a version without groups leaves them be.
        assertNull(liveGroupsOf(Json.parseToJsonElement("{\"home\":true,\"pinned\":[]}").jsonObject)); assertEquals(a.prefs.liveGroups, liveGroupsOf(Json.parseToJsonElement(liveEntry(a.prefs)).jsonObject))
        // The guide: off or on, the person's own guide addresses and the guide chosen by hand for a channel (or none), the same on the other and in a backup.
        db.clock = da.clock + 2000; b.setPrefs { it.copy(liveGuide = false, liveGuides = listOf("https://epg.example/guide.xml.gz"), liveGuideOf = mapOf("live|http://tv.example/1.m3u8" to "cnn.us", "live|http://tv.example/3.m3u8" to "")) }
        b.sync.run(); a.sync.run(); a.takeKit()
        assertFalse(a.prefs.liveGuide); assertEquals(listOf("https://epg.example/guide.xml.gz"), a.prefs.liveGuides); assertEquals(mapOf("live|http://tv.example/1.m3u8" to "cnn.us", "live|http://tv.example/3.m3u8" to ""), a.prefs.liveGuideOf)
        assertFalse(server.spaces[code]!!.values.any { "epg.example" in it.data.toString() })
        parseBackup(b.backup())!!.saved.prefs.let { assertEquals(b.prefs.liveGuides, it.liveGuides); assertEquals(b.prefs.liveGuideOf, it.liveGuideOf); assertFalse(it.liveGuide) }
        // Removed on one: gone from the other.
        db.clock += 1000; b.setPrefs { it.copy(liveGuide = true, liveGuides = emptyList(), liveGuideOf = emptyMap()) }; b.sync.run(); a.sync.run(); a.takeKit()
        assertTrue(a.prefs.liveGuide); assertTrue(a.prefs.liveGuides.isEmpty()); assertTrue(a.prefs.liveGuideOf.isEmpty())
        // Deleted on one: gone from the other, and its row back to what is kept on Home.
        da.clock = db.clock + 1000; a.live.deleteGroup(id); a.sync.run(); b.sync.run(); b.takeKit()
        assertTrue(b.prefs.liveGroups.isEmpty()); assertEquals("", b.prefs.liveRowFrom)
        assertFalse(ch.title.key in a.saved.liveKept); assertEquals(a.saved.liveKept, b.saved.liveKept)
        // Taken away on one: gone from the other, its file and pieces with it.
        da.clock = db.clock + 1000; a.live.remove(kept); a.sync.run(); b.sync.run(); b.takeKit()
        assertTrue(b.saved.playlists.isEmpty()); assertEquals("", db.files[kept.url.removePrefix("kept:")]); assertTrue(server.spaces[code]!!.values.filter { it.key.startsWith("SLf|") }.all { it.deleted })
    }
    /**
     * A profile's own picture: its file goes in sealed pieces and is put together whole on the other device; changed on one, the
     * other's too, the old one's file and pieces gone; taken away, the built-in picture again. A backup carries it.
     */
    @Test fun photos() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
        fun Store.wear(photo: String?) { val p = profile; val (r, c) = lookOf(p); saveProfile(p, "Sam", 7, r, c, null, p.pin != null, p.password, null, photo) }
        // As large as a moving GIF may be: in many pieces.
        val gif = kotlin.io.encoding.Base64.encode(ByteArray(GIF_MOST) { (it * 31 % 251).toByte() })
        val first = a.keepPhoto(gif)!!; a.wear(first)
        assertEquals(first, a.profile.photo); assertEquals(gif, da.files[photoFile(first)])
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        // Pieces go one at a time.
        repeat(30) { a.sync.run() }
        assertTrue(server.spaces[code]!!.keys.count { it.startsWith("k|SLf|") } >= 10); assertFalse(server.spaces[code]!!.values.any { gif.take(40) in it.data.toString() })
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals(first, b.profile.photo); assertEquals(gif, db.files[photoFile(first)]); assertEquals("Sam", b.profile.name)
        assertTrue(db.files.filterKeys { it.startsWith("syncpart-") }.values.all { it.isEmpty() })
        // Its pieces don't go up again from there.
        val asked = server.asked; b.sync.run(); assertEquals(asked + 1, server.asked)
        // Another chosen there: here too, and the first's file and pieces go.
        db.clock = da.clock + 1000; val second = b.keepPhoto("c21hbGw=")!!; b.wear(second); b.sync.run(); b.sync.run()
        a.sync.run(); a.takeKit()
        assertEquals(second, a.profile.photo); assertEquals("c21hbGw=", da.files[photoFile(second)])
        delay(100); assertEquals("", da.files[photoFile(first)]); assertEquals("", db.files[photoFile(first)])
        assertTrue(server.spaces[code]!!.values.filter { it.key.startsWith("SLf|" + md5(photoUrl(first))) }.all { it.deleted })
        // Taken away here: the picture of its number there.
        da.clock = db.clock + 1000; a.wear(null); a.sync.run(); b.sync.run(); b.takeKit()
        assertNull(b.profile.photo); assertEquals(7, b.profile.avatar)
        // A backup carries it, with its file.
        a.wear(a.keepPhoto(gif)); val (c, dc) = device(server, install = false)
        c.restore(c.planRestore(a.backup())!!, true)
        assertEquals(gif, dc.files[photoFile(first)]); assertEquals(first, c.profile.photo)
    }
    /** Time watched: each device counts its own under its own name, so neither overwrites the other; the profile's page adds them up. A backup carries it. */
    @Test fun searchStaysWithItsProfile() = runBlocking<Unit> {
        val (a, _) = device(Server(), install = false)
        a.saveProfile(null, "Kid", 7, Room.Ink, Accent.Lime, null, false); withTimeout(3000) { while (a.profiles.none { it.name == "Kid" }) delay(5) }; val kid = a.profiles.first { it.name == "Kid" }
        withTimeout(3000) { while (a.saved.profile != kid.id) { a.enter(kid.id); delay(5) } }
        // Searched on one profile: neither its search page nor its earlier searches are the main one's, as a user saw.
        a.searched("corn"); a.finder.run("corn", emptyList()); assertEquals("corn", a.finder.query)
        withTimeout(3000) { while (a.saved.profile != MAIN) { a.enter(MAIN); delay(5) } }
        assertEquals("", a.finder.query); assertTrue(a.finder.results.isEmpty()); assertFalse("corn" in a.saved.searches)
        withTimeout(3000) { while (a.saved.profile != kid.id) { a.enter(kid.id); delay(5) } }
        assertEquals(listOf("corn"), a.saved.searches)
    }
    /** Searched in a private space, the search is forgotten as it locks, and the box's words with it ([Finder.cleared] tells the page), as a user found. */
    @Test fun spaceSearchForgottenWhenLocked() = runBlocking<Unit> {
        val (a, _) = device(Server())
        assertTrue(a.openSpace("hunter22", again = true))
        a.finder.run("secret", emptyList()); a.titles.find("secret", "x", emptyList(), emptyList()); assertEquals("secret", a.finder.query); val was = a.finder.cleared
        a.lockSpace()
        assertEquals("", a.finder.query); assertTrue(a.finder.cleared > was); assertNull(a.titles.run)
    }
    /** What plays on as a private space is opened or locked keeps its place with whose it is (Du5ht, Discord): the profile's own waits until
     *  the space locks and is never in it; a space's is never in the profile's Keep watching. */
    @Test fun playedOnKeepsWithItsOwn() = runBlocking<Unit> {
        val (a, _) = device(Server())
        val e = Episode("Episode 1", 1, 1, "e1", null, null, null)
        fun play(n: String) = Screen.Play(Title(n, "u-$n", "Kisskh/Kisskh Asia", type = "AsianDrama"), listOf(e), 0, 0).also { it.whose = a.whose }
        val cricket = play("Cricket"); a.openedIn(cricket, e); a.watchedIn(cricket, e, 60_000, 1_200_000)
        assertTrue(a.openSpace("hunter22", again = true))
        a.watchedIn(cricket, e, 300_000, 1_200_000); a.watchedIn(cricket, e, 600_000, 1_200_000)
        assertTrue(a.saved.history.isEmpty(), "The profile's video is in the space's Keep watching")
        val secret = play("Secret"); a.openedIn(secret, e); a.watchedIn(secret, e, 60_000, 1_200_000)
        assertEquals(listOf("Secret"), a.saved.history.map { it.title.name })
        a.lockSpace(); delay(50)
        assertEquals(listOf("Cricket"), a.saved.history.map { it.title.name }); assertEquals(600_000, a.saved.history[0].positionMs)
        a.openedIn(secret, e); a.watchedIn(secret, e, 120_000, 1_200_000)
        assertEquals(listOf("Cricket"), a.saved.history.map { it.title.name }, "The space's video is in the profile's Keep watching")
        assertTrue(a.openSpace("hunter22")); assertEquals(60_000, a.saved.history.single().positionMs)
        a.lockSpace(); assertEquals("Cricket", a.saved.history.single().title.name)
    }
    @Test fun watchTime() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
        a.addWatched(60_000); assertEquals(60_000, a.watchedMs(MAIN))
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals(60_000, b.watchedMs(MAIN))
        // Both watch at once: each count goes, and both have the sum.
        db.clock = da.clock + 1000; b.addWatched(120_000); a.addWatched(30_000)
        b.sync.run(); a.sync.run(); a.takeKit(); b.sync.run(); b.takeKit()
        assertEquals(210_000, a.watchedMs(MAIN)); assertEquals(210_000, b.watchedMs(MAIN))
        assertNotEquals(a.saved.here, b.saved.here)
        // An older count of its own coming back doesn't take any away.
        a.addWatched(10_000); a.takeKit(); assertEquals(220_000, a.watchedMs(MAIN))
        // Another profile's time is its own, and goes with it.
        a.saveProfile(null, "Kid", 7, Room.Ink, Accent.Lime, null, false); withTimeout(3000) { while (a.profiles.none { it.name == "Kid" }) delay(5) }; val kid = a.profiles.first { it.name == "Kid" }
        withTimeout(3000) { while (a.saved.profile != kid.id) { a.enter(kid.id); delay(5) } }; a.addWatched(5_000)
        assertEquals(5_000, a.watchedMs(kid.id)); assertEquals(220_000, a.watchedMs(MAIN))
        a.sync.run(); b.sync.run(); b.takeKit(); assertEquals(5_000, b.watchedMs(kid.id))
        // Not counted while history is off.
        a.setPrefs { it.copy(history = false) }; a.addWatched(9_000); assertEquals(5_000, a.watchedMs(kid.id)); a.setPrefs { it.copy(history = true) }
        withTimeout(3000) { while (a.saved.profile != MAIN) { a.enter(MAIN); delay(5) } }
        da.clock += 1000; a.removeProfile(kid.id); withTimeout(3000) { while (a.profiles.any { it.id == kid.id }) delay(5) }
        assertEquals(0, a.watchedMs(kid.id)); a.sync.run(); b.sync.run(); b.takeKit(); assertEquals(0, b.watchedMs(kid.id))
        // A backup: the counts come, the device's own name doesn't.
        val (c, _) = device(server, install = false)
        c.restore(c.planRestore(a.backup())!!, true)
        assertEquals(220_000, c.watchedMs(MAIN)); assertNotEquals(a.saved.here, c.saved.here)
        c.addWatched(1_000); assertEquals(221_000, c.watchedMs(MAIN)); assertEquals(220_000, a.watchedMs(MAIN))
    }
    /** Time listened: apart from the time watched, added up over devices, by the same rules, in a backup; its frames are its own, and no rank is got by it. */
    /** Statistics: counted here, on the other devices too; taken away, cleared, backed up. */
    @Test fun playsSync() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
        val rain = Song("1", "After the Rain", "yt", "Tom Arden", album = "Roads", ms = 200_000); val low = Song("2", "Low Tide", "yt", "June Okada", ms = 300_000)
        suspend fun hear(s: Store, d: Device, x: Song, ms: Long, stop: Boolean = true) { s.plays.started(x); var left = ms; while (left > 0) { val n = minOf(left, 5_000); d.clock += n; s.plays.heard(n, x, x.ms, 1f); left -= n }; if (stop) s.plays.heard(0, x, x.ms, 1f); /* Kept and told, by now. */ s.plays.of(MAIN) }
        suspend fun of(s: Store) = PlayHistory(s.plays.of(MAIN))
        suspend fun plays(s: Store) = of(s).plays.map { it.song.t }
        suspend fun all() { da.clock = maxOf(da.clock, db.clock) + 1000; db.clock = da.clock; a.sync.run(); b.sync.run(); b.takeKit(); b.sync.run(); a.sync.run(); a.takeKit() }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit(); db.clock = da.clock
        // Half of it counts; less doesn't, but is time.
        hear(a, da, rain, 200_000); hear(a, da, low, 100_000); assertEquals(listOf("After the Rain"), plays(a)); assertEquals(300_000, of(a).days.values.sum())
        // A station is time alone; a file opened from elsewhere or an audiobook neither.
        hear(a, da, Song("r", "Radio", "radio", live = true), 600_000); a.plays.other(); a.plays.heard(90_000, low, 300_000, 1f); assertEquals(900_000, of(a).days.values.sum()); assertEquals(1, plays(a).size)
        all(); assertEquals(listOf("After the Rain"), plays(b)); assertEquals(900_000, of(b).days.values.sum())
        assertFalse(server.spaces[a.sync.state.code!!]!!.values.any { "Rain" in it.data.toString() })
        // Both devices together; each writes only its own.
        hear(b, db, low, 300_000); all(); assertEquals(listOf("After the Rain", "Low Tide"), plays(a)); assertEquals(plays(a), plays(b)); assertEquals(1_200_000, of(a).days.values.sum())
        // The next week, and the app opened again: a new box, the old one told.
        da.clock += 8 * DAY_MS; db.clock = da.clock; hear(a, da, rain, 120_000); assertEquals(3, plays(a).size); assertEquals(3, a.plays.entries().size, a.plays.entries().toString()); all(); assertEquals(3, plays(b).size, "${b.plays.entries()} ${a.sync.state.kits.filterKeys { "SLPlays" in it }} ${b.sync.state.kits.filterKeys { "SLPlays" in it }} ${a.sync.state.pending.keys}")
        // One of the other device's taken away here: gone on both, with its time.
        val x = of(a).plays.first { it.song.t == "Low Tide" }; da.clock += 1000; a.plays.remove(MAIN, x.box, x.play.at); assertEquals(2, plays(a).size); all(); assertEquals(2, plays(b).size); assertEquals(1_020_000, of(b).days.values.sum()); assertEquals(1_020_000, of(a).days.values.sum())
        // History off, or a private space: nothing.
        a.setPrefs { it.copy(history = false) }; hear(a, da, low, 300_000); a.setPrefs { it.copy(history = true) }; assertEquals(2, plays(a).size)
        assertTrue(a.openSpace("hunter22", again = true)); hear(a, da, low, 300_000); a.lockSpace(); assertEquals(2, plays(a).size)
        // From another app: on both, in the place of what came before; no time listened, no frames.
        a.plays.bring(MAIN, MUSICOLET_BOX, mapOf(MUSICOLET_BOX to PlayBox(undated = listOf(Undated(PlaySong("Old", "Sol", ms = 3_600_000), 400))))); all()
        assertTrue(b.plays.hasImported(MAIN)); assertEquals(400, of(b).undated.single().plays); assertEquals(0, a.listenedMs(MAIN)); a.frames.earn(); assertEquals(emptySet(), a.frames.look().earned.keys)
        // A backup has it all, added to what is there.
        val (c, dc) = device(Server(), install = false); dc.clock = da.clock; hear(c, dc, low, 300_000); val t = a.backup(); c.restore(c.planRestore(t)!!, true); assertEquals(setOf("After the Rain", "Low Tide"), plays(c).toSet()); assertEquals(3, plays(c).size); assertEquals(400, of(c).undated.single().plays)
        // Only the imported; then all, also what the other heard and hadn't told yet, but not what came after.
        a.plays.clear(MAIN, imported = true); all(); assertTrue(of(b).undated.isEmpty()); assertEquals(2, plays(b).size)
        db.clock += 1000; hear(b, db, low, 300_000, stop = false); da.clock = db.clock + 60_000; a.plays.clear(MAIN); assertTrue(of(a).empty); all(); assertTrue(plays(b).isEmpty(), plays(b).toString())
        hear(b, db, rain, 200_000); all(); assertEquals(listOf("After the Rain"), plays(a))
        assertTrue(a.sync.state.pending.isEmpty())
    }
    @Test fun listenTime() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server, install = false); val (b, _) = device(server, install = false)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        // A minute at a time, and what is left of one as it rests.
        a.music.heard(59_000); assertEquals(0, a.listenedMs(MAIN)); a.music.heard(2_000); assertEquals(61_000, a.listenedMs(MAIN)); a.music.heard(4_000); a.music.heard(0); assertEquals(65_000, a.listenedMs(MAIN)); assertEquals(0, a.watchedMs(MAIN))
        b.addListened(35_000); b.sync.run(); a.sync.run(); a.takeKit(); b.sync.run(); b.takeKit()
        assertEquals(100_000, a.listenedMs(MAIN)); assertEquals(100_000, b.listenedMs(MAIN))
        // Music alone playing sends nothing for a quarter of an hour; a place read with it goes as places do.
        a.sync.turn(); da.clock += PLACES_EVERY + 1000; a.addListened(60_000); assertTrue(a.sync.state.pending.keys.all(::onlyHeard)); a.sync.turn(); assertTrue(a.sync.state.pending.isNotEmpty())
        da.clock += PLAYING_EVERY; a.sync.turn(); assertTrue(a.sync.state.pending.isEmpty())
        // History off, or in a private space: not counted; begun in the space, it isn't the profile's once that locks.
        a.setPrefs { it.copy(history = false) }; a.addListened(9_000); a.setPrefs { it.copy(history = true) }; assertEquals(160_000, a.listenedMs(MAIN))
        a.music.heard(30_000); assertTrue(a.openSpace("hunter22", again = true)); a.music.heard(50_000); a.music.heard(50_000); a.music.heard(30_000); a.lockSpace(); a.music.heard(0); assertEquals(160_000, a.listenedMs(MAIN))
        // 50 hours: two frames of listening, none of the ranks, and none put on.
        a.addListened(50 * 3_600_000L); a.frames.earn()
        assertEquals(setOf("vinyl", "headphones"), a.frames.look().earned.keys); assertNull(a.frames.look().shownFrame); assertEquals(0, a.frames.facts().hours); assertEquals(50, a.frames.facts().heard)
        val (c, _) = device(server, install = false); c.restore(c.planRestore(a.backup())!!, true); assertEquals(a.listenedMs(MAIN), c.listenedMs(MAIN))
        // A profile's own, gone with it.
        a.saveProfile(null, "Kid", 7, Room.Ink, Accent.Lime, null, false); withTimeout(3000) { while (a.profiles.none { it.name == "Kid" }) delay(5) }; val kid = a.profiles.first { it.name == "Kid" }
        withTimeout(3000) { while (a.saved.profile != kid.id) { a.enter(kid.id); delay(5) } }; a.addListened(5_000); assertEquals(5_000, a.listenedMs(kid.id))
        withTimeout(5000) { while (a.saved.profile != MAIN) { a.enter(MAIN); delay(20) } }
        da.clock += 1000; a.removeProfile(kid.id); withTimeout(3000) { while (a.profiles.any { it.id == kid.id }) delay(5) }; assertEquals(0, a.listenedMs(kid.id))
    }
    /**
     * Frames: what each device counts of a profile (days, sources, parties hosted) goes to the others and adds up, none counted twice;
     * what a profile wears and has got is the newest choice and all that either got; a rank got is put on; a profile taken away takes its own; a backup carries them.
     */
    @Test fun frames() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.takeKit()
        // Watched on two days here and one there, from two sources; a party hosted on each.
        a.addWatched(60_000, t); da.clock += 86_400_000L; a.addWatched(60_000, t.copy(source = "Other/Other"))
        db.clock = da.clock; b.addWatched(60_000, t); a.tally { it.copy(hosted = it.hosted + "P1") }; b.tally { it.copy(hosted = it.hosted + "P2") }
        a.sync.run(); b.sync.run(); b.takeKit(); a.sync.run(); a.takeKit()
        for (s in listOf(a, b)) { val f = s.frames.facts(); assertEquals(2, f.days); assertEquals(2, f.sources); assertEquals(2, f.hosted) }
        // Ten hours: Bronze is got, and put on, as nothing was chosen; then told of.
        a.addWatched(10 * 3_600_000L, t); a.frames.earn()
        assertTrue("bronze" in a.frames.look().earned); assertEquals("bronze", a.frames.look().shownFrame); assertEquals("bronze", a.frames.putOn)
        assertEquals(listOf("bronze"), a.frames.untold.map { it.id }.filter { it == "bronze" })
        a.frames.told(listOf("bronze")); assertTrue(a.frames.untold.none { it.id == "bronze" })
        // There: the same frame worn, got and told of.
        a.sync.run(); b.sync.run(); b.takeKit()
        assertEquals("bronze", b.frames.look().shownFrame); assertTrue("bronze" in b.frames.look().seen)
        // A new device: what it got from the hours that came isn't told of before the others' word of it has come, and then isn't told.
        val (n, _) = device(server, install = false); assertFalse(n.framesHeard)
        assertNull(n.sync.join(code)); n.takeKit(); assertTrue(n.framesHeard); n.frames.earn(); assertTrue(n.frames.untold.none { it.id == "bronze" })
        // Chosen there later (none): that stands here; what either got stays got.
        db.clock = da.clock + 5000; b.frames.wear(""); b.look { it.copy(earned = it.earned + ("host" to db.clock)) }
        b.sync.run(); a.sync.run(); a.takeKit()
        assertNull(a.frames.look().shownFrame); assertEquals(setOf("bronze", "host"), a.frames.look().earned.keys.filter { it == "bronze" || it == "host" }.toSet())
        // A higher rank isn't put on over none chosen.
        a.addWatched(40 * 3_600_000L, t); a.frames.earn(); assertTrue("silver" in a.frames.look().earned); assertNull(a.frames.look().shownFrame)
        // A backup carries them.
        val (c, _) = device(server, install = false)
        c.restore(c.planRestore(a.backup())!!, true)
        assertEquals(2, c.frames.facts().hosted); assertTrue("silver" in c.frames.look().earned)
        // Another profile's are its own, and go with it.
        a.saveProfile(null, "Kid", 7, Room.Ink, Accent.Lime, null, false); withTimeout(3000) { while (a.profiles.none { it.name == "Kid" }) delay(5) }; val kid = a.profiles.first { it.name == "Kid" }
        withTimeout(3000) { while (a.saved.profile != kid.id) { a.enter(kid.id); delay(5) } }; a.tally { it.copy(hosted = it.hosted + "K") }; a.look { it.copy(frame = "") }
        assertEquals(1, a.frames.facts(kid.id).hosted); assertEquals(2, a.frames.facts(MAIN).hosted)
        // (A switch asked while the last is still going is let be: asked again.)
        withTimeout(5000) { while (a.saved.profile != MAIN) { a.enter(MAIN); delay(20) } }
        da.clock += 1000; a.removeProfile(kid.id); withTimeout(3000) { while (a.profiles.any { it.id == kid.id }) delay(5) }
        assertTrue(a.saved.tallies.keys.none { it.startsWith(kid.id + "|") }); assertNull(a.saved.looks[kid.id])
    }
    /** A backup carries a playlist kept from a file with its text, and the row on Home as it was. */
    @Test fun backup() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server, install = false); val (c, dc) = device(server, install = false)
        val m3u = "#EXTM3U\n#EXTINF:-1,One\nhttp://tv.example/1.m3u8\n"
        a.live.addFile(m3u); val kept = a.saved.playlists.single(); a.setPrefs { it.copy(livePinned = listOf("live|http://tv.example/1.m3u8"), liveGroups = listOf(LiveGroup("g1", "News", listOf("live|http://tv.example/1.m3u8"))), liveRowFrom = "g1", autoSkip = setOf(SkipKind.Recap)) }
        val plan = c.planRestore(a.backup())!!; c.restore(plan, false)
        assertEquals(listOf(kept), c.saved.playlists); assertEquals(m3u, dc.files[kept.url.removePrefix("kept:")]); assertEquals(listOf("live|http://tv.example/1.m3u8"), c.prefs.livePinned)
        assertEquals(a.prefs.liveGroups, c.prefs.liveGroups); assertEquals("g1", c.prefs.liveRowFrom); assertEquals(setOf(SkipKind.Recap), c.prefs.autoSkip)
        // Another profile's own channels come as its own; from a backup before each had its own, with what all had.
        val kids = liveOwn(Prefs(livePinned = listOf("live|kids"))); val kid = Profile("kid", "Kid", createdAt = 5)
        val cartoon = Channel(Title("Cartoons", "kids", "live", type = "Live"), "", kept.url, "One")
        a.changeForTests { it.copy(profiles = it.profiles + kid, ownLive = mapOf("kid" to kids), liveKept = mapOf("live|kids" to cartoon)) }
        val (d, _) = device(server, install = false); d.restore(d.planRestore(a.backup())!!, false)
        assertEquals(kids, d.saved.ownLive["kid"]); assertEquals(listOf("live|http://tv.example/1.m3u8"), d.prefs.livePinned); assertTrue("live|kids" in d.saved.liveKept)
        a.changeForTests { it.copy(ownLive = emptyMap()) }
        val (e, _) = device(server, install = false); e.restore(e.planRestore(a.backup())!!, false); assertEquals(liveOwn(a.prefs), e.saved.ownLive["kid"])
    }
    /** Locked with a password: nothing readable in it, the sign-ins inside, and another profile's own extensions installed into its file. */
    @Test fun lockedBackup() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server, install = false); val (c, dc) = device(server, install = false)
        da.secrets["trackers-main"] = "trakt-token"
        a.saveProfile(null, "Kid", 7, Room.Ink, Accent.Lime, null, false, kits = Kits.Fresh); withTimeout(3000) { while (a.profiles.none { it.name == "Kid" }) delay(5) }; val kid = a.profiles.first { it.name == "Kid" }
        a.enter(kid.id); withTimeout(3000) { while (a.profile.id != kid.id) delay(5) }
        assertTrue(a.addRepo("https://l/repo.json").await()); val r = a.saved.repos.single(); a.toggleInstall(r.plugins.single(), r).join()
        a.enter(MAIN); withTimeout(3000) { while (a.profile.id != MAIN) delay(5) }
        assertTrue(a.saved.installed.isEmpty())
        val keys = Keys("os-key", "os-me", "os-pw", "subdl-key", "subsource-key", "tmdb-key", "rd-key", "ad-key", "torbox-key", "idb-key"); a.setKeys { keys }
        // Without a password, no sign-ins, and of the keys only TMDB's.
        val open = plainBackup(a.backup())!!; assertTrue(parseBackup(open)!!.secrets.isEmpty()); assertEquals(Keys(tmdb = "tmdb-key"), parseBackup(open)!!.saved.keys)
        assertFalse(listOf("os-key", "os-me", "os-pw", "subdl-key", "subsource-key", "rd-key", "ad-key", "torbox-key", "idb-key").any { it in open }); assertTrue(a.signedIn())
        assertEquals(keys, a.saved.keys)
        val text = a.backup("hunter2")
        assertTrue(lockedBackup(text)); assertNull(parseBackup(text)); assertFalse("trakt-token" in text || "Kisskh" in text || "os-pw" in text)
        assertNull(plainBackup(text, "wrong"))
        val plan = c.planRestore(plainBackup(text, "hunter2")!!)!!; assertEquals(listOf("Kisskh"), plan.elsewhere)
        c.restore(plan, true)
        assertEquals("trakt-token", dc.secrets["trackers-main"]); assertEquals(keys, c.saved.keys)
        val theirs = c.profiles.first { it.name == "Kid" }; assertTrue(theirs.ownExtensions); assertTrue(c.saved.installed.isEmpty())
        c.enter(theirs.id); withTimeout(3000) { while (c.profile.id != theirs.id) delay(5) }
        assertEquals(listOf("Kisskh"), c.saved.installed.map { it.info.internalName })
    }
    /**
     * A profile with extensions of its own, entered while the shared ones are still being installed from the other device (Who's
     * watching as the app starts): they stay the shared ones', not the profile's, and come once the shared profile is back.
     */
    @Test fun ownKitWhileInstalling() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, db) = device(server, install = false)
        assertNull(a.sync.create())
        b.saveProfile(null, "Kid", 7, Room.Ink, Accent.Lime, null, false, kits = Kits.Fresh); withTimeout(3000) { while (b.profiles.none { it.name == "Kid" }) delay(5) }
        val kid = b.profiles.first { it.name == "Kid" }
        db.downloadWait = 400
        assertNull(b.sync.join(a.sync.state.code!!))
        withTimeout(3000) { while (b.kitStep == null) delay(5) }
        b.enter(kid.id); withTimeout(3000) { while (b.profile.id != kid.id) delay(5) }
        delay(100); withTimeout(5000) { while (b.kitTaking) delay(10) }
        assertTrue(b.saved.installed.isEmpty(), "the shared extension went into the Kid's own")
        b.enter(MAIN); withTimeout(5000) { while (b.profile.id != MAIN || b.saved.installed.isEmpty()) delay(20) }
        assertEquals(listOf("Kisskh"), b.saved.installed.map { it.info.internalName })
    }
    /** Put away and come back to: a locked profile asks its PIN again only where it says so, after as long as it says; the others never. It goes to the other devices. */
    @Test fun lockedAgainWhenBack() = runBlocking<Unit> {
        val server = Server(); val (s, ds) = device(server, install = false); val (b, db) = device(server, install = false)
        s.languagesChosen(); s.enter(MAIN); assertTrue(s.entered)
        assertFalse(s.cameBack(120 * 60_000L)); assertTrue(s.entered) // not locked
        var me = s.profile; s.saveProfile(me, me.name, me.avatar, Room.Ink, Accent.Lime, "1234", true); withTimeout(3000) { while (!s.profile.locked) delay(5) }
        assertFalse(s.cameBack(120 * 60_000L)); assertTrue(s.entered) // locked, but only as the app starts
        me = s.profile; ds.clock += 1000; s.saveProfile(me, me.name, me.avatar, Room.Ink, Accent.Lime, null, true, lockAgain = 5); withTimeout(3000) { while (s.profile.lockAgain != 5) delay(5) }
        assertTrue(s.profile.locked)
        assertFalse(s.cameBack(5 * 60_000L - 1)); assertTrue(s.entered)
        assertTrue(s.cameBack(5 * 60_000L)); assertTrue(s.asked); assertFalse(s.entered)
        s.enter(MAIN); assertTrue(s.entered)
        // The other device has it too; a lock taken away takes it with it.
        assertNull(s.sync.create()); assertNull(b.sync.join(s.sync.state.code!!)); b.sync.run()
        withTimeout(3000) { while (b.profile.lockAgain != 5) { delay(20); b.sync.run() } }
        me = s.profile; ds.clock += 1000; s.saveProfile(me, me.name, me.avatar, Room.Ink, Accent.Lime, null, false); assertEquals(0, s.profile.lockAgain)
        assertEquals(0, profile(form(s.profiles.first { it.id == MAIN }.copy(pin = "x", lockAgain = 30)), null)!!.copy(pin = null).let { profile(form(it), null)!!.lockAgain })
        assertEquals(30, profile(form(Profile(MAIN, pin = "x", lockAgain = 30)), null)!!.lockAgain)
    }
    /** The category a title was started in from Explore goes with where it was left: in SkyStream Dev's form and in StreamLah's own. */
    @Test fun startedIn() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        val film = Title("A film", "movie|tt0133093", "stremio/Cinemeta", "p.jpg", type = "Movie")
        a.startIn(t, Media.Anime); a.startIn(film, Media.Anime)
        a.watched(t, ep(3), 300_000, 1_000_000); a.watched(film, Episode(null, null, null, "tt0133093", null, null, null), 60_000, 600_000)
        assertEquals("Anime", a.progress(t)!!.media)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        assertEquals("Anime", b.progress(t)!!.media); assertEquals("Anime", b.progress(film)!!.media)
        assertEquals(Media.Anime, b.mediaOf(t)); assertEquals(Media.Anime, b.mediaOf(film))
    }
    /** The subtitle picked for a title goes with where it was left, off too, in both forms; and stays through its next episodes. */
    @Test fun subtitlePicked() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        val film = Title("A film", "movie|tt0133093", "stremio/Cinemeta", "p.jpg", type = "Movie")
        a.opened(t, ep(3)); a.keepSubtitle(t, "Thai"); a.watched(t, ep(3), 300_000, 1_000_000); a.opened(t, ep(4))
        a.watched(film, Episode(null, null, null, "tt0133093", null, null, null), 60_000, 600_000); a.keepSubtitle(film, "")
        assertEquals("Thai", a.progress(t)!!.subtitle); assertEquals(4, a.progress(t)!!.number)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        assertEquals("Thai", b.progress(t)!!.subtitle); assertEquals("", b.progress(film)!!.subtitle)
    }
    /** Titles of what SkyStream Dev has no name for (a Stremio add-on, a media server) go whole in StreamLah's own entries: where it was left, My list, episodes' marks. */
    @Test fun otherSources() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        val film = Title("A film", "movie|tt0133093", "stremio/Cinemeta", "p.jpg", type = "Movie")
        val show = Title("A show", "/items/9", "server-abc/Home", type = "TvSeries")
        a.watched(film, Episode(null, null, null, "tt0133093", null, null, null), 60_000, 600_000); a.watched(show, ep(2), 30_000, 1_000_000); a.toggleSaved(film)
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertFalse(server.spaces[code]!!.values.any { "A film" in it.data.toString() || "tt0133093" in it.data.toString() })
        assertNull(b.sync.join(code))
        assertEquals(setOf(film.key, show.key), b.saved.history.map { it.title.key }.toSet()); assertEquals(60_000L, b.progress(film)!!.positionMs); assertTrue(b.isSaved(film)); assertEquals(.03f, b.marks(show)["1:2"]!!, .01f)
        // Gone on one, gone on the other.
        db.clock += 1000; b.forget(film); b.toggleSaved(film); b.sync.run(); a.sync.run()
        assertNull(a.progress(film)); assertFalse(a.isSaved(film)); assertNotNull(a.progress(show))
    }
    /** The rest goes between StreamLah devices too: media servers and their passwords, sign-ins, the person's settings, extensions' own, searches, matches, own extensions. */
    @Test fun pauseDetailsAndRating() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        a.setPrefs { it.copy(pauseDetails = false, openingStreams = false, startRating = false, startAdvice = false, heroTrailers = false, hideSidePoster = false, trailer = TrailerLook(sound = true, wait = 5, dubbed = false, clips = false), sayElsewhere = false) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertFalse(b.prefs.pauseDetails); assertFalse(b.prefs.openingStreams); assertFalse(b.prefs.startRating); assertFalse(b.prefs.startAdvice); assertFalse(b.prefs.heroTrailers); assertFalse(b.prefs.hideSidePoster); assertEquals(TrailerLook(true, 5, false, false), b.prefs.trailer); assertFalse(b.prefs.sayElsewhere)
        val kept = parseBackup(a.backup())!!.saved.prefs
        assertFalse(kept.pauseDetails); assertFalse(kept.openingStreams); assertFalse(kept.startRating); assertFalse(kept.startAdvice); assertFalse(kept.heroTrailers); assertFalse(kept.hideSidePoster); assertEquals(TrailerLook(true, 5, false, false), kept.trailer); assertFalse(kept.sayElsewhere)
    }
    /** A TV's channels change like a television's at first, for who comes from 1.5.2 too, whose sync wrote "off" though nobody had chosen it; a computer's don't; turned off here, it stays so. Streamlah TV's Search is without its keys the same way. */
    @Test fun channelsAtFirst() {
        val j = Json { ignoreUnknownKeys = true }
        assertTrue(Orders().surf); assertFalse(Orders().surfDesk)
        val from152 = j.decodeFromString(Prefs.serializer(), """{"orders":{"surf":false,"surfDesk":false,"listNumbers":true,"tvKeys":true}}""")
        assertTrue(from152.orders.surf); assertFalse(from152.orders.surfDesk); assertTrue(from152.orders.listNumbers); assertFalse(from152.orders.tvKeys)
        val off = from152.copy(orders = from152.orders.copy(surf = false))
        for (all in listOf(true, false)) assertFalse(Json { encodeDefaults = all; ignoreUnknownKeys = true }.let { it.decodeFromString(Prefs.serializer(), it.encodeToString(Prefs.serializer(), off)) }.orders.surf)
    }
    /** What testers of Streamlah TV asked for, on the person's other devices too and in a backup: its keys and categories, when a pause's details come, the clock, no poster ever, and a bigger one. */
    @Test fun tvAsked() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        a.setPrefs { it.copy(orders = it.orders.copy(homeKinds = true, tvKeys = true, pauseAfter = 120, adviceLook = AdviceLook.Pill, openingArt = false, endsAt = false, videoCard = false), app = it.app.copy(clock = ClockWay.Twelve), posters = it.posters.copy(noPoster = true, sizes = mapOf("tv" to 160), watchSize = 180, gridSize = 200, across = mapOf("x/Wide" to true)), trailer = it.trailer.copy(wait = 20)) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        for (p in listOf(b.prefs, parseBackup(a.backup())!!.saved.prefs)) {
            assertTrue(p.orders.homeKinds); assertTrue(p.orders.tvKeys); assertEquals(120, p.orders.pauseAfter); assertEquals(AdviceLook.Pill, p.orders.adviceLook); assertFalse(p.orders.openingArt); assertFalse(p.orders.endsAt); assertFalse(p.orders.videoCard); assertEquals(ClockWay.Twelve, p.app.clock)
            assertTrue(p.posters.noPoster); assertEquals(180, p.posters.watchSize); assertEquals(200, p.posters.gridSize); assertEquals(mapOf("x/Wide" to true), p.posters.across); assertEquals(mapOf("tv" to 160), p.posters.sizes); assertEquals(20, p.trailer.wait)
        }
    }
    /** Notifications of what is new, turned off, are off on the person's other devices too, and in a backup. */
    @Test fun notifyNew() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        assertTrue(b.prefs.notifyNew)
        a.setPrefs { it.copy(notifyNew = false) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertFalse(b.prefs.notifyNew)
        assertFalse(parseBackup(a.backup())!!.saved.prefs.notifyNew)
    }
    /**
     * What is new said once: a caught-up show's next episode and a manga's new chapters, each a notification opening its title;
     * the same again says nothing, nor a show again within a day by the other way (its dates); nothing while turned off, nor
     * inside a private space. Many at once are one notification.
     */
    @Test fun notifiedOnce() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server)
        val manga = Title("Solo", "/s", "m/Asura", type = MangaParts.KIND)
        val was = Progress(t, ep(3).data, "Ep 3", 1, 1, 0, season = 1, number = 3, caughtUp = true)
        val next = episodeNoteOf(was, was.copy(data = ep(4).data, episode = "Ep 4", number = 4, newEpisode = true))!!
        assertNull(episodeNoteOf(was, was.copy(checkedAt = 5)))
        a.notifier.tell(listOf(next) + chapterNotes(listOf(manga to listOf(Episode("Chapter 5", null, 5, "c5", null, null, null)))))
        assertEquals(listOf("A drama|New episode: E4|${t.key}", "Solo|New chapter: Chapter 5|${manga.key}"), da.shown)
        a.notifier.tell(listOf(next)); assertEquals(2, da.shown.size)
        // The same show by its dates (another episode's numbering) within the day: not again; a day on, yes.
        val dated = NewNote("${t.key}|1|9", t, episodeNote(1, 9, null), true)
        a.notifier.tell(listOf(dated)); assertEquals(2, da.shown.size)
        da.clock += AGAIN_MS; a.notifier.tell(listOf(dated)); assertEquals("A drama|New episode: E9|${t.key}", da.shown.last())
        // Turned off: nothing.
        a.setPrefs { it.copy(notifyNew = false) }
        a.notifier.tell(chapterNotes(listOf(manga to listOf(Episode("Chapter 6", null, 6, "c6", null, null, null))))); assertEquals(3, da.shown.size)
        a.setPrefs { it.copy(notifyNew = true) }
        // Five titles at once: one notification, their names in it.
        val many = (1..5).map { i -> Title("M$i", "/m$i", "m/Asura", type = MangaParts.KIND) to listOf(Episode("Chapter 1", null, 1, "x$i", null, null, null)) }
        a.notifier.tell(chapterNotes(many))
        assertEquals("New episodes and chapters|M1, M2, M3, M4, M5|null", da.shown.last())
    }
    /** Home's style (Spotlight) is the person's: it goes to their other devices, and into a backup. */
    @Test fun homeStyle() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        a.setPrefs { it.copy(homeStyle = HomeStyle.Spotlight) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertEquals(HomeStyle.Spotlight, b.prefs.homeStyle)
        assertEquals(HomeStyle.Spotlight, parseBackup(a.backup())!!.saved.prefs.homeStyle)
        // Back to Standard on one, Standard on the other.
        a.setPrefs { it.copy(homeStyle = HomeStyle.Standard) }; a.sync.run(); b.sync.run(); b.takeKit()
        assertEquals(HomeStyle.Standard, b.prefs.homeStyle)
    }
    /** Search as it was before (a row for each source), chosen instead of each title once: on the person's other devices, back again too, and in a backup. */
    @Test fun rowsSearch() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        assertFalse(a.prefs.orders.rowsSearch); a.setPrefs { it.copy(orders = it.orders.copy(rowsSearch = true)) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit(); assertTrue(b.prefs.orders.rowsSearch)
        assertTrue(parseBackup(a.backup())!!.saved.prefs.orders.rowsSearch)
        db.clock = da.clock + 1000; b.setPrefs { it.copy(orders = it.orders.copy(rowsSearch = false)) }; b.sync.run(); a.sync.run(); a.takeKit(); assertFalse(a.prefs.orders.rowsSearch)
    }
    /** How the phone's remote feels is the person's: on their other devices and in a backup. */
    @Test fun remoteFeel() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        assertEquals(RemoteFeel(), a.prefs.orders.remote)
        val mine = RemoteFeel(pad = true, buzz = Buzz.Firm, click = true, volumeKeys = false); a.setPrefs { it.copy(orders = it.orders.copy(remote = mine)) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit(); assertEquals(mine, b.prefs.orders.remote)
        assertEquals(mine, parseBackup(a.backup())!!.saved.prefs.orders.remote)
        db.clock = da.clock + 1000; b.setPrefs { it.copy(orders = it.orders.copy(remote = RemoteFeel())) }; b.sync.run(); a.sync.run(); a.takeKit(); assertEquals(RemoteFeel(), a.prefs.orders.remote)
    }
    /** Home's My list row: hidden, moved and on a collection, the same on another device and in a backup; nothing an app from before it can't read. */
    @Test fun homeMyList() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        assertTrue(a.prefs.orders.homeMine)
        val lines = a.prefs.homeLines("src", listOf("A", "B")); val at = lines.indexOf(HomeLine.Mine); assertEquals(HomeLine.Part(HomePart.Watching), lines[at - 1])
        // Put in order before there was one: after Keep watching all the same. Moved: where it was put.
        val was = Prefs(homeMix = mapOf("src" to (lines - HomeLine.Mine).reversed().map { it.key })).homeLines("src", listOf("A", "B")); assertEquals(HomeLine.Part(HomePart.Watching), was[was.indexOf(HomeLine.Mine) - 1])
        val moved = lines - HomeLine.Mine + HomeLine.Mine
        a.setPrefs { it.withLines("src", moved).let { p -> p.copy(orders = p.orders.copy(homeMine = false, homeShelf = "c1")) } }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        for (p in listOf(b.prefs, parseBackup(a.backup())!!.saved.prefs)) { assertFalse(p.orders.homeMine); assertEquals("c1", p.orders.homeShelf); assertEquals(moved, p.homeLines("src", listOf("A", "B"))); assertTrue(p.hidden("src", HomeLine.Mine)) }
        assertTrue(a.prefs.homeRows.all { it in HomePart.entries } && a.prefs.homeOff.isEmpty())
        db.clock = da.clock + 1000; b.setPrefs { it.copy(orders = it.orders.copy(homeMine = true)) }; b.sync.run(); a.sync.run(); a.takeKit(); assertTrue(a.prefs.orders.homeMine)
    }
    /** A source said to have another film under a title's name, and what the person chose of reports: on their other devices and in a backup; taken back, everywhere. */
    @Test fun placeMarks() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        val film = Title("Mother Bhumi", "movie/1", TMDB, type = "Movie", year = 2025); val x = Title("Mother Bhumi", "m", "P/A", type = "Movie"); val y = x.copy(source = "P/B")
        a.setPlaceMark(film, x, PlaceMark.WRONG); a.setPlaceMark(film, y, PlaceMark.SETTLED); a.setPrefs { it.copy(orders = it.orders.copy(reports = ReportChoice(use = false, asked = true))) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertEquals(PlaceMark.WRONG, b.placeMark(film, x)?.say); assertEquals(PlaceMark.SETTLED, b.placeMark(film, y)?.say); assertNull(b.placeMark(film.copy(url = "movie/2"), x))
        assertEquals(ReportChoice(use = false, asked = true), b.prefs.orders.reports)
        assertEquals(2, parseBackup(a.backup())!!.saved.placeMarks.size)
        db.clock = da.clock + 1000; b.setPlaceMark(film, x, null); b.sync.run(); a.sync.run(); a.takeKit(); assertNull(a.placeMark(film, x)); assertNotNull(a.placeMark(film, y))
        // Newest wins; no more than so many are kept, the newest.
        val old = mapOf("k" to PlaceMark(PlaceMark.WRONG, 5)); assertEquals(old, placeMarksWith(old, placeMarkEntries(mapOf("k" to PlaceMark(PlaceMark.RIGHT, 4)))))
        val many = placeMarksWith(emptyMap(), placeMarkEntries((1..PLACE_MARKS_MOST + 20).associate { "k$it" to PlaceMark(PlaceMark.WRONG, it.toLong()) })); assertEquals(PLACE_MARKS_MOST, many.size); assertFalse("k20" in many); assertTrue("k21" in many)
    }
    /** Search at the top of Home is each profile's own: on its other devices and in a backup, not another profile's; off at first. */
    @Test fun homeSearch() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server); val (c, _) = device(server)
        suspend fun Store.go(id: String) = withTimeout(3000) { while (saved.profile != id) { enter(id); delay(5) } }
        a.saveProfile(null, "Kid", 7, Room.Ink, Accent.Lime, null, false); withTimeout(3000) { while (a.profiles.none { it.name == "Kid" }) delay(5) }; val kid = a.profiles.first { it.name == "Kid" }.id
        assertFalse(a.prefs.orders.homeSearch)
        a.setPrefs { it.copy(orders = it.orders.copy(homeSearch = true)) }
        a.go(kid); a.setPrefs { it.copy(audio = "Korean", orders = it.orders.copy(homeSearch = false)) }; a.go(MAIN)
        assertTrue(a.prefs.orders.homeSearch, "another profile's choice changed this one's")
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertTrue(b.prefs.orders.homeSearch); b.go(kid); assertFalse(b.prefs.orders.homeSearch)
        // Turned on for Kid on one device: Kid's on the other too. Turned off for the first: Kid's stays.
        db.clock = da.clock + 1000; b.setPrefs { it.copy(orders = it.orders.copy(homeSearch = true)) }; b.sync.run(); a.sync.run(); a.takeKit()
        da.clock = db.clock + 1000; a.setPrefs { it.copy(orders = it.orders.copy(homeSearch = false)) }; a.go(kid); assertTrue(a.prefs.orders.homeSearch); a.go(MAIN)
        a.sync.run(); b.sync.run(); b.takeKit()
        assertTrue(b.prefs.orders.homeSearch); b.go(MAIN); assertFalse(b.prefs.orders.homeSearch)
        // In a backup, each profile's.
        c.restore(c.planRestore(a.backup())!!, true)
        assertFalse(c.prefs.orders.homeSearch); c.go(kid); assertTrue(c.prefs.orders.homeSearch)
    }
    /** Snow at Christmas is the person's: turned off on one device, off on the others too, and in a backup. */
    @Test fun snow() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        assertTrue(a.prefs.snow)
        a.setPrefs { it.copy(snow = false) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertFalse(b.prefs.snow)
        assertFalse(parseBackup(a.backup())!!.saved.prefs.snow)
        a.setPrefs { it.copy(snow = true) }; a.sync.run(); b.sync.run(); b.takeKit()
        assertTrue(b.prefs.snow)
    }
    /** The app's icon is the person's (GitHub issue 27): chosen on one device, the others show it, and a backup keeps it. At Christmas Classic is the Reindeer where it can be. */
    @Test fun appIcon() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        assertEquals(AppIcon.Classic, a.prefs.appIcon)
        a.setPrefs { it.copy(app = it.app.copy(icon = AppIcon.Ocean)) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertEquals(AppIcon.Ocean, b.prefs.appIcon)
        assertEquals(AppIcon.Ocean, parseBackup(a.backup())!!.saved.prefs.appIcon)
        assertEquals("ocean", shownIcon(AppIcon.Ocean, "2026-12-20", christmas = true))
        assertEquals(CHRISTMAS_ICON, shownIcon(AppIcon.Classic, "2026-12-01", christmas = true))
        assertEquals(CHRISTMAS_ICON, shownIcon(AppIcon.Classic, "2026-12-25", christmas = true))
        assertEquals("classic", shownIcon(AppIcon.Classic, "2026-12-26", christmas = true))
        assertEquals("classic", shownIcon(AppIcon.Classic, "2026-11-30", christmas = true))
        assertEquals("classic", shownIcon(AppIcon.Classic, "2026-12-20", christmas = false))
    }
    /**
     * Issue 41: the opening animation is the person's, as the icon is (not a profile's): turned off on one device, the others open without
     * it, and a backup keeps it. An older app's "appIcon" (before [AppLook]) is read into the new place, in its settings, sync and backups.
     */
    @Test fun openingAnimation() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, db) = device(server)
        assertTrue(a.prefs.app.opening)
        a.setPrefs { it.copy(app = it.app.copy(opening = false)) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.sync.run(); b.takeKit()
        assertFalse(b.prefs.app.opening)
        assertFalse(parseBackup(a.backup())!!.saved.prefs.app.opening)
        db.clock += 1000; b.setPrefs { it.copy(app = it.app.copy(opening = true)) }; b.sync.run(); a.sync.run(); a.takeKit()
        assertTrue(a.prefs.app.opening)
        // An older app's: its own settings file, and its sync entry over this one's (whose opening stays).
        assertEquals(AppIcon.Ocean, Json { ignoreUnknownKeys = true }.decodeFromString(Prefs.serializer(), """{"appIcon":"Ocean","snow":false}""").appIcon)
        val mine = Prefs().copy(app = AppLook(opening = false))
        assertEquals(AppLook(AppIcon.Sunset, opening = false), withPersonal(mine, """{"appIcon":"Sunset"}""").app)
        assertEquals(AppLook(AppIcon.Ivory), withPersonal(mine, """{"appIcon":"Sunset","app":{"icon":"Ivory","opening":true}}""").app)
        assertFalse("appIcon" in personal(mine)); assertTrue("\"app\"" in personal(mine)); assertFalse("\"app\"" in own(mine))
    }
    /**
     * Fallingsky (Discord): subtitles' lines kept to the middle, wrapped where they would go wider ([SubtitleLook.width]). A profile's own, as the rest of their look:
     * it syncs and backs up. The outline's thickness moved in beside it (Prefs had no room): an older app's "outline" is read into it, in its settings and its sync entry.
     */
    @Test fun subtitleWidth() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        assertEquals(100, a.prefs.subtitles.width)
        a.setPrefs { it.copy(subtitles = it.subtitles.copy(width = 60, outline = 150)) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.sync.run(); b.takeKit()
        assertEquals(SubtitleLook(150, 60), b.prefs.subtitles)
        assertEquals(SubtitleLook(150, 60), parseBackup(a.backup())!!.saved.prefs.subtitles)
        assertEquals(SubtitleLook(), a.prefs.plainText().subtitles)
        // Forced subtitles and sound descriptions sync and back up with them; "Back to how they were" is for the look, and leaves them.
        a.setPrefs { it.copy(subtitles = it.subtitles.copy(forced = true, noSounds = true, knows = listOf("Hindi"))) }; a.sync.run(); b.sync.run(); b.takeKit()
        assertEquals(SubtitleLook(150, 60, forced = true, noSounds = true, knows = listOf("Hindi")), b.prefs.subtitles)
        assertEquals(SubtitleLook(150, 60, forced = true, noSounds = true, knows = listOf("Hindi")), parseBackup(a.backup())!!.saved.prefs.subtitles)
        assertEquals(SubtitleLook(forced = true, noSounds = true, knows = listOf("Hindi")), a.prefs.plainText().subtitles)
        // An older app's: its own settings file, and its entry over this one's (whose width stays).
        assertEquals(SubtitleLook(outline = 200), Json { ignoreUnknownKeys = true }.decodeFromString(Prefs.serializer(), """{"outline":200,"snow":false}""").subtitles)
        val mine = Prefs().copy(subtitles = SubtitleLook(width = 70))
        assertEquals(SubtitleLook(250, 70), withOwn(mine, """{"outline":250}""").subtitles)
        Json.parseToJsonElement(own(mine)).jsonObject.let { assertFalse("outline" in it); assertTrue("subtitles" in it) }
        // mpv's margins: its own 25 across the whole width; a wide window's 60% leaves a fifth of its 1280 (720 high) on each side.
        assertEquals(25, subtitleMargin(100, 1920, 1080))
        assertEquals(256, subtitleMargin(60, 1920, 1080))
    }
    /** Skip filler is the person's: it syncs and backs up. */
    @Test fun skipFiller() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        assertFalse(a.prefs.skipFiller)
        a.setPrefs { it.copy(skipFiller = true) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertTrue(b.prefs.skipFiller)
        assertTrue(parseBackup(a.backup())!!.saved.prefs.skipFiller)
    }
    /** Christmas is the person's: the touches turned off, the look offered and the greeting said sync and back up; a look of the season steps back on the 26th. */
    @Test fun christmas() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        assertTrue(a.prefs.christmas)
        a.tryChristmasLook(christmasLooks[1])
        assertEquals(Room.Cranberry, a.prefs.room); assertEquals(Accent.Orange, a.prefs.accent)
        assertEquals(Room.Ink, a.prefs.roomBack); assertEquals(Accent.Lime, a.prefs.accentBack); assertTrue(a.prefs.christmasOffered)
        a.setPrefs { it.copy(christmas = false, greetedYear = 2026) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertFalse(b.prefs.christmas); assertTrue(b.prefs.christmasOffered); assertEquals(2026, b.prefs.greetedYear)
        assertEquals(Room.Ink, b.prefs.roomBack)
        val kept = parseBackup(a.backup())!!.saved.prefs
        assertFalse(kept.christmas); assertEquals(2026, kept.greetedYear); assertEquals(Room.Ink, kept.roomBack)
        // The 26th: the look from before comes back, and nothing is held to go back to.
        a.endChristmasLook()
        assertEquals(Room.Ink, a.prefs.room); assertEquals(Accent.Lime, a.prefs.accent); assertNull(a.prefs.roomBack); assertNull(a.prefs.accentBack)
        // Nothing of the season on: going back changes nothing.
        a.setPrefs { it.copy(accent = Accent.Blue) }; a.endChristmasLook(); assertEquals(Accent.Blue, a.prefs.accent)
    }

    /** How manga are read (fit, background, filters, margins cut, volume keys, tap zones, brightness…) is the person's: it goes to their other devices, and into a backup. */
    @Test fun readerLook() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, db) = device(server); val (c, _) = device(server, install = false)
        val look = ReaderLook(fit = PageFit.Whole, ground = PageGround.Gray, filter = PageFilter.Invert, tint = PageTint.Blue, tintStrength = 60, crop = true, stripWhenLong = true,
            pageNumber = false, pull = false, speed = 7, volumeKeys = true, volumeInverted = true, awake = false, fullScreen = false, light = 30, tapZones = TapZones.Ends, clock = ReadClock(on = true, clear = true), turn = PageTurn.None, panels = true, otherPanels = OtherPanels.Hidden)
        a.setPrefs { it.copy(reader = look) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertEquals(look, b.prefs.reader)
        db.clock += 1000; b.setPrefs { it.copy(reader = it.reader.copy(crop = false)) }; b.sync.run(); a.sync.run(); a.takeKit()
        assertFalse(a.prefs.reader.crop)
        assertEquals(a.prefs.reader, parseBackup(a.backup())!!.saved.prefs.reader)
        c.restore(c.planRestore(a.backup())!!, true); assertEquals(a.prefs.reader, c.prefs.reader)
    }
    /** The player's video effects (a look and its dials) are the person's: they go to their other devices, and into a backup. */
    @Test fun videoEffects() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, db) = device(server); val (c, _) = device(server, install = false)
        val fx = VideoEffects(VideoLook.DeepBlack, brightness = 10, contrast = -5, saturation = 20, gamma = 30, depth = 45, strength = 60, saved = listOf(VideoPreset("Old anime", VideoLook.Vivid, contrast = 10, upscale = "AA best 80")))
        a.setPrefs { it.copy(effects = fx, upscale = Upscaling(Upscale.C)) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertEquals(fx, b.prefs.effects); assertEquals(Upscaling(), b.prefs.upscale, "The upscaling on is each device's own")
        db.clock += 1000; b.setPrefs { it.copy(effects = VideoEffects()) }; b.sync.run(); a.sync.run(); a.takeKit()
        assertEquals(VideoEffects(), a.prefs.effects, "Back to none, there too")
        a.setPrefs { it.copy(effects = fx) }
        assertEquals(fx, parseBackup(a.backup())!!.saved.prefs.effects)
        c.restore(c.planRestore(a.backup())!!, true); assertEquals(fx, c.prefs.effects)
    }
    /** The novel reader's own: how fast it scrolls by itself, the screen kept on, the volume keys, its tap zones, its tint. Synced and backed up. */
    @Test fun novelReading() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server); val (c, _) = device(server, install = false)
        a.setPrefs { it.copy(bookSpeed = 8, bookAwake = false, bookVolumeKeys = true, bookVolumeInverted = true, bookTint = PageTint.Red, bookTintStrength = 50, bookPages = true, bookTapZones = TapZones.Off, ambience = it.ambience.copy(clock = ReadClock(on = true, clear = true), turn = PageTurn.Slide)) }
        assertFalse(a.prefs.reader.clock.on, "Manga's time is its own")
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertEquals(listOf(8, 50), listOf(b.prefs.bookSpeed, b.prefs.bookTintStrength)); assertEquals(PageTint.Red, b.prefs.bookTint)
        assertFalse(b.prefs.bookAwake); assertTrue(b.prefs.bookVolumeKeys && b.prefs.bookVolumeInverted && b.prefs.bookPages); assertEquals(TapZones.Off, b.prefs.bookTapZones); assertEquals(ReadClock(true, true), b.prefs.ambience.clock); assertEquals(PageTurn.Slide, b.prefs.ambience.turn); assertEquals(PageTurn.Curl, b.prefs.reader.turn, "Manga's is its own")
        c.restore(c.planRestore(a.backup())!!, true); assertEquals(PageTint.Red, c.prefs.bookTint); assertEquals(8, c.prefs.bookSpeed); assertTrue(c.prefs.bookPages); assertEquals(TapZones.Off, c.prefs.bookTapZones); assertEquals(ReadClock(true, true), c.prefs.ambience.clock); assertEquals(PageTurn.Slide, c.prefs.ambience.turn)
    }
    /** Novels' margins, left and right and above and below, as Lims asked: synced and backed up; put back, the screen's own again. */
    @Test fun novelMargins() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, _) = device(server); val (c, _) = device(server, install = false)
        assertEquals(22, Prefs().bookSidesOf(false)); assertEquals(40, Prefs().bookSidesOf(true)); assertEquals(0, Prefs().bookEnds)
        a.setPrefs { it.copy(bookSides = 6, bookEnds = 48) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertEquals(6, b.prefs.bookSidesOf(true)); assertEquals(48, b.prefs.bookEnds)
        c.restore(c.planRestore(a.backup())!!, false); assertEquals(6, c.prefs.bookSides); assertEquals(48, c.prefs.bookEnds)
        da.clock += 1000; a.setPrefs { it.copy(bookSides = -1, bookEnds = 0) }; a.sync.run(); b.sync.run(); b.takeNow()
        assertEquals(22, b.prefs.bookSidesOf(false)); assertEquals(0, b.prefs.bookEnds)
    }
    /** Novels' room between paragraphs, as Lims asked: synced and backed up beside the sounds it is kept with, which stay as they are; an older app's settings have it as it was. */
    @Test fun novelParagraphs() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, _) = device(server); val (c, _) = device(server, install = false)
        assertEquals(9, Prefs().bookGap); assertEquals(19 * .9f, Prefs().bookGapDp, .01f)
        assertEquals(9, kotlinx.serialization.json.Json.decodeFromString(Prefs.serializer(), """{"ambience":{"on":true}}""").bookGap)
        a.setPrefs { it.copy(ambience = Ambience(gap = 20).with(Scene.Sea)) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertEquals(20, b.prefs.bookGap); assertEquals(Scene.Sea, b.prefs.ambience.now)
        c.restore(c.planRestore(a.backup())!!, false); assertEquals(20, c.prefs.bookGap)
        da.clock += 1000; a.setPrefs { it.copy(ambience = it.ambience.copy(gap = 0)) }; a.sync.run(); b.sync.run(); b.takeNow()
        assertEquals(0, b.prefs.bookGap); assertTrue(b.prefs.ambience.on)
    }
    /** The sounds behind a novel (Lims): the scene, on or off, and one's own mix. Synced and backed up; an older app's settings have none. */
    @Test fun novelAmbience() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, _) = device(server); val (c, _) = device(server, install = false)
        val own = Ambience().with(Scene.Sea).with(NatureSound.Rain, 25); a.setPrefs { it.copy(ambience = own.with(Scene.Storm)) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertEquals(a.prefs.ambience, b.prefs.ambience); assertTrue(b.prefs.ambience.on); assertEquals(Scene.Storm, b.prefs.ambience.now); assertEquals(own.mix, b.prefs.ambience.own)
        c.restore(c.planRestore(a.backup())!!, false); assertEquals(a.prefs.ambience, c.prefs.ambience)
        da.clock += 1000; a.setPrefs { it.copy(ambience = it.ambience.copy(on = false)) }; a.sync.run(); b.sync.run(); b.takeNow(); assertFalse(b.prefs.ambience.on); assertEquals(own.mix, b.prefs.ambience.own)
    }
    /** Translation as one reads: manga pages and novels on or off, into which language, the own AI's style and instructions, and manga read online by Google Lens. Synced and backed up. */
    @Test fun translation() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server); val (c, _) = device(server, install = false)
        a.setPrefs { it.copy(mangaTranslate = true, novelTranslate = true, translateTo = "ar", aiStyle = "literary", aiPrompt = "Keep honorifics", pagesOnline = true) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertTrue(b.prefs.mangaTranslate && b.prefs.novelTranslate && b.prefs.pagesOnline); assertEquals("ar", b.prefs.translateTo); assertEquals("literary", b.prefs.aiStyle); assertEquals("Keep honorifics", b.prefs.aiPrompt)
        c.restore(c.planRestore(a.backup())!!, false); assertTrue(c.prefs.mangaTranslate && c.prefs.pagesOnline); assertEquals("ar", c.prefs.translateTo); assertEquals("literary", c.prefs.aiStyle); assertEquals("Keep honorifics", c.prefs.aiPrompt)
    }
    /**
     * Translating on the device (a Qwen model): the choice is the person's, so it goes to their other devices and into a backup;
     * the model itself is each device's (its file, and which one is chosen there), never sent. Where none is here, Google translates.
     */
    @Test fun translateOnThisDevice() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, _) = device(server); val (c, _) = device(server, install = false)
        a.setPrefs { it.copy(translator = DEVICE) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertEquals(DEVICE, b.prefs.translator)
        assertTrue(b.models.here.isEmpty()); assertNull(ownAiOf(b.prefs, b.saved.keys))
        c.restore(c.planRestore(a.backup())!!, false); assertEquals(DEVICE, c.prefs.translator)
        assertFalse("qwen" in plainBackup(a.backup())!!.lowercase())
        da.clock += 1000; a.setPrefs { it.copy(translator = "") }; a.sync.run(); b.sync.run(); b.takeNow()
        assertEquals("", b.prefs.translator)
    }
    /** The words for streams to play first and last, and choosing the stream oneself, are the person's: they go to their other devices, and into a backup. */
    @Test fun playFirstAndLast() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, db) = device(server); val (c, _) = device(server, install = false)
        a.setPrefs { it.copy(playFirst = "RD+, /\\b2160p\\b/", playLast = "CAM", chooseStream = true, orders = it.orders.copy(startPaused = true)) }
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        // Sealed, never as written: "RD+" alone can come up by chance in sealed letters, a comma and a space can't.
        assertFalse(server.spaces[code]!!.values.any { "RD+, " in it.data.toString() })
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals("RD+, /\\b2160p\\b/", b.prefs.playFirst); assertEquals("CAM", b.prefs.playLast)
        assertTrue(b.prefs.chooseStream); assertTrue(b.prefs.orders.startPaused)
        // Cleared on one, cleared on the other.
        db.clock += 1000; b.setPrefs { it.copy(playLast = "") }; b.sync.run(); a.sync.run(); a.takeKit()
        assertEquals("", a.prefs.playLast); assertEquals("RD+, /\\b2160p\\b/", a.prefs.playFirst)
        c.restore(c.planRestore(a.backup())!!, true); assertEquals("RD+, /\\b2160p\\b/", c.prefs.playFirst); assertTrue(c.prefs.chooseStream); assertTrue(c.prefs.orders.startPaused)
    }
    /** The sources and the size of file put first are the person's: they go to their other devices, sealed, and into a backup. */
    @Test fun sourcesFirst() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, db) = device(server); val (c, _) = device(server, install = false)
        val two = listOf(FirstSource("A:org.harbour|Harbour, one", "Harbour, one"), FirstSource("P/A", "A"))
        a.setPrefs { it.copy(orders = it.orders.copy(first = two, fileSize = FileSize.Largest)) }
        assertNull(a.sync.create()); val code = a.sync.state.code!!; assertFalse(server.spaces[code]!!.values.any { "Harbour, one" in it.data.toString() })
        assertNull(b.sync.join(code)); b.takeKit(); assertEquals(two, b.prefs.orders.first); assertEquals(FileSize.Largest, b.prefs.orders.fileSize)
        db.clock += 1000; b.setPrefs { it.copy(orders = it.orders.copy(first = two.reversed().take(1), fileSize = FileSize.Auto)) }; b.sync.run(); a.sync.run(); a.takeKit()
        assertEquals(listOf("P/A"), a.prefs.orders.first.map { it.id }); assertEquals(FileSize.Auto, a.prefs.orders.fileSize)
        b.setPrefs { it.copy(orders = it.orders.copy(fileSize = FileSize.Smallest)) }
        c.restore(c.planRestore(b.backup())!!, true); assertEquals(listOf("P/A"), c.prefs.orders.first.map { it.id }); assertEquals(FileSize.Smallest, c.prefs.orders.fileSize)
    }
    /** Watch on's order, as the person arranged it, is theirs: it goes to their other devices, and into a backup. */
    @Test fun watchOrder() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, db) = device(server); val (c, _) = device(server, install = false)
        a.arrangeWatch(listOf(STREMIO_ID, "P/A", NUVIO_ID))
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals(listOf(STREMIO_ID, "P/A", NUVIO_ID), b.prefs.watchOrder)
        db.clock += 1000; b.arrangeWatch(listOf(NUVIO_ID, STREMIO_ID)); b.sync.run(); a.sync.run(); a.takeKit()
        assertEquals(listOf(NUVIO_ID, STREMIO_ID, "P/A"), a.prefs.watchOrder)
        c.restore(c.planRestore(a.backup())!!, true); assertEquals(listOf(NUVIO_ID, STREMIO_ID, "P/A"), c.prefs.watchOrder)
    }
    /** The stream a title last played with goes to the person's other devices, by its name and quality alone (never its link), and into a backup; newest wins. */
    @Test fun streamPicked() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server); val (c, _) = device(server, install = false)
        a.pickedFor(t, Stream("Cno • 1080p", "https://cdn.example/secret-ep1.m3u8", 1080, "M3U8", emptyMap(), false))
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertFalse(server.spaces[code]!!.values.any { "secret-ep1" in it.data.toString() })
        assertNull(b.sync.join(code)); b.takeKit()
        val p = b.picked(t)!!
        assertEquals("Cno • 1080p", p.name); assertEquals(1080, p.quality); assertFalse(p.torrent)
        assertEquals(0, sameAs(listOf(Stream("Cno • 1080p", "https://cdn.example/ep2.m3u8", 1080, "M3U8", emptyMap(), false)), p.stream()))
        // Another stream played on the other: it is the one on both.
        db.clock = da.clock + 60_000; b.pickedFor(t, Stream("KissKH", "https://k.example/2", 720, "VIDEO", emptyMap(), false), "P/Kisskh"); b.sync.run(); a.sync.run(); a.takeKit()
        assertEquals("KissKH", a.picked(t)?.name); assertEquals("P/Kisskh", a.picked(t)?.from)
        c.restore(c.planRestore(a.backup())!!, true); assertEquals("KissKH", c.picked(t)?.name); assertEquals("P/Kisskh", c.picked(t)?.from)
    }
    /** What a profile finished (Completed) goes to its other devices and into a backup, with how often; taken back on one, it is on neither. */
    @Test fun completed() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server); val (c, _) = device(server, install = false)
        val film = Title("Dune: Part Two", "d", "P/S", type = "Movie")
        a.setFilmWatched(film, "m1", true)
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals(listOf("Dune: Part Two"), b.completed().map { it.title.name }); assertTrue(b.completed().single().film)
        // Watched to the end in the player on the other: twice now, said once the player is left.
        db.clock = da.clock + 60_000; val e = Episode(film.name, null, null, "m1", null, null, null)
        b.opened(film, e); b.watched(film, e, 5_900_000, 6_000_000); b.watched(film, e, 5_950_000, 6_000_000)
        assertEquals(2, b.done(film)?.times); assertNull(b.finishedNote); b.leftPlayer(film); assertEquals(film.key, b.finishedNote?.title?.key)
        b.sync.run(); a.sync.run(); a.takeKit(); assertEquals(2, a.done(film)?.times)
        c.restore(c.planRestore(a.backup())!!, true); assertEquals(2, c.done(film)?.times)
        // Taken back on one: gone from the other.
        da.clock = db.clock + 60_000; a.setFilmWatched(film, "m1", false); a.sync.run(); b.sync.run(); b.takeKit()
        assertNull(b.done(film)); assertTrue(b.completed().isEmpty())
    }
    /** A novel's glossary goes to the other devices and into a backup, each word by itself, the newest change first; one taken away goes from both. A space's is its own. */
    @Test fun glossary() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server); val (c, _) = device(server, install = false)
        val n = Title("The Ninth Sword", "n", "P/S", type = NovelParts.KIND); val o = Title("Another", "n2", "P/S", type = NovelParts.KIND)
        fun words(s: Store, t: Title = n) = s.terms(t).map { it.second.word to it.second.said }
        a.keepTerm(n, Term(" Wen ", TermWay.Say, "Wen Li", "the innkeeper")); a.keepTerm(n, Term("Hollow", TermWay.Keep)); a.keepTerm(o, Term("Wen", TermWay.Note, note = "a town")); a.swapTerms(n, true)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertEquals(listOf("Hollow" to "", "Wen" to "Wen Li"), words(b)); assertEquals("the innkeeper", b.terms(n).last().second.note); assertTrue(b.swapsTerms(n)); assertFalse(b.swapsTerms(o)); assertEquals(1, b.terms(o).size)
        // Changed on the other, its word too: in the old one's place, on both.
        db.clock = da.clock + 60_000; b.terms(n).last().let { (k, x) -> b.keepTerm(n, x.copy(word = "Old Wen", said = "Uncle Wen"), k) }; b.sync.run(); a.sync.run(); a.takeKit()
        assertEquals(listOf("Hollow" to "", "Old Wen" to "Uncle Wen"), words(a))
        assertFalse("innkeeper" in server.toString()); c.restore(c.planRestore(a.backup())!!, true); assertEquals(words(a), words(c)); assertTrue(c.swapsTerms(n))
        da.clock = db.clock + 60_000; a.removeTerm(a.terms(n).first().first); a.sync.run(); b.sync.run(); b.takeKit(); assertEquals(listOf("Old Wen" to "Uncle Wen"), words(b))
        // A private space has its own, kept through its lock, and says nothing of the profile's nor to it.
        assertTrue(a.openSpace("hunter22", again = true)); assertTrue(a.terms(n).isEmpty()); a.keepTerm(n, Term("Wen", TermWay.Say, "Secret")); a.lockSpace(); delay(50)
        assertEquals(listOf("Old Wen" to "Uncle Wen"), words(a)); assertFalse("Secret" in a.backup()); assertTrue(a.openSpace("hunter22")); assertEquals(listOf("Wen" to "Secret"), words(a)); a.lockSpace()
    }
    /** Bookmarks (a manga's page, a novel's paragraph, a video's moment) go to the other devices and into a backup, with their notes; one taken away goes from both. */
    @Test fun bookmarks() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server); val (c, _) = device(server, install = false)
        val manga = Title("Blue Horizon", "m", "P/S", type = MangaParts.KIND); val novel = Title("The Ninth Sword", "n", "P/S", type = NovelParts.KIND)
        val show = Title("Moonlit Harbor", "s", "P/S", type = "TvSeries")
        assertEquals(true, a.toggleBookmark(Bookmark(manga, "ch42", "Chapter 42", null, 42, page = 6, within = .3f)))
        assertEquals(true, a.toggleBookmark(Bookmark(novel, "c118", "Chapter 118", null, 118, page = 12, within = .34f, words = "\"We leave tonight,\" Wen said")))
        assertEquals(true, a.toggleBookmark(Bookmark(show, "e5", "The Lighthouse", 1, 5, ms = 1_122_000)))
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals(6, b.bookmarks(manga).single().second.page)
        assertEquals("\"We leave tonight,\" Wen said", b.bookmarks(novel).single().second.words)
        assertEquals(1_122_000, b.bookmarks(show).single().second.ms)
        assertEquals(3, b.bookmarks().size)
        // Words highlighted (issue 64), in the same paragraph as a bookmark: by themselves, with where they begin and end; a wider choice in their place, with their note.
        val some = Bookmark(novel, "c118", "Chapter 118", null, 118, page = 12, within = .34f, words = "We leave", mark = MarkedWords(1, 12, 9))
        da.clock += 1000; val key = a.highlight(some)!!; a.noteBookmark(key, "so soon"); a.sync.run(); b.sync.run(); b.takeKit()
        assertEquals(MarkedWords(1, 12, 9), b.bookmarks(novel).single { it.second.mark != null }.second.mark); assertEquals(2, b.bookmarks(novel).size)
        da.clock += 1000; a.highlight(some.copy(words = "We leave tonight", mark = MarkedWords(1, 13, 4)), listOf(key)); a.sync.run(); b.sync.run(); b.takeKit()
        val wider = b.bookmarks(novel).single { it.second.mark != null }; assertEquals(MarkedWords(1, 13, 4), wider.second.mark); assertEquals("so soon", wider.second.note)
        da.clock += 1000; a.removeBookmark(a.bookmarks(novel).single { it.second.mark != null }.first); a.sync.run(); b.sync.run(); b.takeKit(); assertEquals(1, b.bookmarks(novel).size)
        // A note written on the other comes back; and goes into a backup.
        db.clock = da.clock + 60_000; b.noteBookmark(b.bookmarks(show).single().first, "  the confession  ")
        b.sync.run(); a.sync.run(); a.takeKit(); assertEquals("the confession", a.bookmarks(show).single().second.note)
        c.restore(c.planRestore(a.backup())!!, true); assertEquals("the confession", c.bookmarks(show).single().second.note); assertEquals(3, c.bookmarks().size)
        // Pressed again at the same place: taken away, on the other too.
        da.clock = db.clock + 60_000; assertEquals(false, a.toggleBookmark(Bookmark(manga, "ch42", "Chapter 42", null, 42, page = 6)))
        a.sync.run(); b.sync.run(); b.takeKit()
        assertTrue(b.bookmarks(manga).isEmpty()); assertEquals(2, b.bookmarks().size)
        // Each opens where it was kept.
        val r = openBookmark(b.bookmarks(novel).single().second) as Screen.Novel; assertEquals(.34f, r.startWithin)
        val p = openBookmark(b.bookmarks(show).single().second) as Screen.Play; assertEquals(1_122_000, p.startMs); assertEquals("e5", p.opening)
    }
    /** What a profile told For you (Not interested) goes to its other devices and into a backup; Start over forgets it there too. */
    @Test fun forYouTaste() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server); val (c, _) = device(server, install = false)
        val contact = Title("Contact", "movie/686", TMDB, "p", type = "Movie")
        a.setTaste(contact, false)
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals(listOf(contact.key), b.notInterested().map { it.key }); assertEquals(false, b.taste(contact)?.like)
        c.restore(c.planRestore(a.backup())!!, true); assertEquals(listOf(contact.key), c.notInterested().map { it.key })
        da.clock = db.clock + 60_000; a.forgetTaste(); a.sync.run(); b.sync.run(); b.takeKit()
        assertTrue(b.notInterested().isEmpty())
    }
    /** What was skipped in Rate what you watched isn't asked again on another device, nor after a backup, and is neither liked nor not; Home's card closed stays so on both. */
    @Test fun rateSkippedAndClosed() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server); val (c, _) = device(server, install = false)
        val contact = Title("Contact", "movie/686", TMDB, "p", type = "Movie", year = 1997)
        for (s in listOf(a, b)) s.setFilmWatched(contact, contact.url, true)
        assertEquals(listOf(contact.key), a.toRate().map { it.title.key })
        a.rate(contact, null); a.closeRateCard(); assertTrue(a.toRate().isEmpty())
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.takeKit()
        for (s in listOf(a, b)) { assertTrue(s.taste(contact)!!.skip); assertNull(s.saidOf(contact)); assertTrue(s.notInterested(true).isEmpty() && s.notInterested().isEmpty()) }
        assertTrue(b.toRate().isEmpty()); assertTrue(b.saved.profile in b.saved.rateAway)
        c.restore(c.planRestore(a.backup())!!, true); assertTrue(c.taste(contact)!!.skip); assertTrue(c.saved.profile in c.saved.rateAway)
        // Taken back on one, it is asked again on the other.
        da.clock = db.clock + 60_000; a.setTaste(contact, null); a.sync.run(); b.sync.run(); b.takeKit()
        assertEquals(listOf(contact.key), b.toRate().map { it.title.key })
    }
    /** A title moved to another source moves on the person's other devices, its place, marks and lists with it; undone, it comes back there too, though it was taken away in between. */
    @Test fun movedToAnotherSource() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        val old = Title("Blue Harbour", "https://old/blue", "Old/Nest", "p", type = "Manga"); val new = old.copy(url = "https://new/blue", source = "New/Ink")
        a.changeForTests { it.copy(library = listOf(old), history = listOf(Progress(old, "o148", "Chapter 148", 40, 100, da.clock - 90_000, number = 148)), marks = mapOf(old.key to mapOf("1:147" to 1f)),
            collections = listOf(OwnList("c1", "Sea", listOf(old))), taste = mapOf(it.profile + "|" + old.key to Taste(old, da.clock - 80_000, true)), done = mapOf(it.profile + "|" + old.key to Done(old, da.clock - 80_000, episodes = 9)),
            bookmarks = Bookmark(old, "o147", "Chapter 147", null, 147, page = 3, at = da.clock - 80_000, changed = da.clock - 80_000).let { b -> mapOf(it.profile + "|" + old.key + "|" + bookmarkPlace(b) to b) }) }
        // (What was read only adds up between devices: the other goes on knowing it of the one left, which is in none of its lists.)
        fun along(s: Store, at: Title, not: Title, who: String) {
            assertEquals(listOf(at.key), s.saved.collections.single { it.id == "c1" }.items.map { it.key }, who)
            assertEquals(at.key, s.taste(at)?.title?.key, "$who: liked"); assertNull(s.taste(not), "$who: liked"); assertNotNull(s.done(at), "$who: done"); assertNull(s.done(not), "$who: done")
            assertEquals(listOf(147), s.bookmarks(at).map { it.second.number }, "$who: bookmark"); assertTrue(s.bookmarks(not).isEmpty(), "$who: bookmark")
        }
        assertNull(a.sync.create()); a.sync.run(); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertEquals(listOf(old.key), b.saved.library.map { it.key }); assertNotNull(b.progress(old))
        suspend fun over() { da.clock += 60_000; db.clock = da.clock; a.sync.run(); b.sync.run(); b.takeKit() }
        val d = Details(new, null, null, emptyList(), null, null, (147..150).map { Episode("Chapter $it", null, it, "n$it", null, null, null) }, emptyList())
        da.clock += 60_000; val m = a.move(listOf(a.planMove(old, new, d, null)))!!; over()
        assertEquals(listOf(new.key), b.saved.library.map { it.key }); assertEquals("n148", b.progress(new)!!.data); assertNull(b.progress(old)); assertEquals(1f, b.marks(new)["1:147"])
        along(a, new, old, "a moved"); along(b, new, old, "b moved")
        da.clock += 60_000; a.undoMove(m); over()
        for (s in listOf(a, b)) { assertEquals(listOf(old.key), s.saved.library.map { it.key }); assertEquals("o148", s.progress(old)?.data); assertNull(s.progress(new)); assertEquals(1f, s.marks(old)["1:147"]) }
        along(a, old, new, "a back"); along(b, old, new, "b back")
    }
    /** For you turned off is the profile's: its other devices and a backup have it off too, and on again where it is turned on. */
    @Test fun forYouOff() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server); val (c, _) = device(server, install = false)
        assertTrue(a.forYouOn)
        a.setForYou(false); assertFalse(a.forYouOn)
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.takeKit()
        assertFalse(b.forYouOn); assertSame(Picks.None, b.forYou.of(false))
        c.restore(c.planRestore(a.backup())!!, true); assertFalse(c.forYouOn)
        da.clock = db.clock + 60_000; a.setForYou(true); a.sync.run(); b.sync.run(); b.takeKit()
        assertTrue(b.forYouOn)
    }
    /** A film finished in the player leaves Keep watching for Completed; Undo puts it back as it was. A show's every episode marked is Completed, Up to date while it airs. */
    @Test fun finishedUndo() = runBlocking<Unit> {
        val (a, _) = device(Server())
        val film = Title("Parasite", "p", "P/S", type = "Movie"); val e = Episode(film.name, null, null, "m2", null, null, null)
        a.opened(film, e); a.watched(film, e, 600_000, 7_000_000); assertNotNull(a.progress(film)); assertNull(a.done(film))
        a.watched(film, e, 6_900_000, 7_000_000); a.leftPlayer(film)
        val f = a.finishedNote!!; assertNotNull(a.done(film)); assertTrue(a.filmWatched(film))
        a.undoFinish(f); assertNull(a.done(film)); assertEquals(600_000, a.progress(film)?.positionMs); assertFalse(a.filmWatched(film)); assertNull(a.finishedNote)
        // A show: every episode, Up to date as it airs; one episode taken back takes it out.
        val show = Title("Frieren", "f", "P/S", type = "Anime"); val eps = (1..3).map { Episode("E$it", 1, it, "f$it", null, null, null) }
        val d = Details(show, null, null, emptyList(), 24, null, eps, emptyList(), status = "Ongoing")
        a.setCompleted(show, d, true); assertTrue(a.done(show)!!.airing); assertEquals(3, a.done(show)!!.episodes)
        a.setWatched(show, eps.take(1), false, d); assertNull(a.done(show))
        a.setWatched(show, eps, true, d.copy(status = "Completed")); assertFalse(a.done(show)!!.airing)
        // Manga read to the end isn't Completed.
        val manga = Title("Berserk", "b", "P/S", type = MangaParts.KIND)
        a.setWatched(manga, eps, true, d.copy(title = manga)); assertNull(a.done(manga))
    }
    /** The languages and qualities streams are wanted in are the person's: they go to their other devices, and into a backup. */
    @Test fun streamsWanted() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, db) = device(server); val (c, _) = device(server, install = false)
        a.setPrefs { it.copy(streamLangs = listOf("Malay", MULTI), streamLikeSound = true, streamQualities = listOf(2160, 1080), streamHideOthers = false) }
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals(listOf("Malay", MULTI), b.prefs.streamLangs); assertTrue(b.prefs.streamLikeSound)
        assertEquals(listOf(2160, 1080), b.prefs.streamQualities); assertFalse(b.prefs.streamHideOthers)
        // Cleared on one, cleared on the other.
        db.clock += 1000; b.setPrefs { it.copy(streamQualities = emptyList()) }; b.sync.run(); a.sync.run(); a.takeKit()
        assertEquals(emptyList(), a.prefs.streamQualities); assertEquals(listOf("Malay", MULTI), a.prefs.streamLangs)
        c.restore(c.planRestore(a.backup())!!, true); assertEquals(listOf("Malay", MULTI), c.prefs.streamLangs); assertTrue(c.prefs.streamLikeSound)
    }
    /** The speed videos start at is the person's: it goes to their other devices, and into a backup. */
    @Test fun startSpeed() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        a.setPrefs { it.copy(speeds = Speeds(films = 1.5f)) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertEquals(1.5f, b.prefs.speeds.films)
        assertEquals(1.5f, parseBackup(a.backup())!!.saved.prefs.speeds.films)
        assertEquals(1f, withPersonal(Prefs(), "{}").speeds.films)
    }
    /** Subtitles' colours picked by hue and shade (letters, edge, box) are the person's: they go to their other devices, and into a backup; a version before gets the nearest of its few, and one changed there stands. */
    @Test fun subtitleColours() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        val teal = SubHue.Teal.shades[4]; val pink = SubHue.Pink.shades[7]; val grey = SubHue.Grey.shades[4]
        a.setPrefs { it.withText(teal).copy(edgeRgb = pink, edgeSolid = 60).withBox(grey) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        b.prefs.let { assertEquals(teal, it.textColour); assertEquals(pink, it.edgeColour); assertEquals(60, it.edgeSolid); assertEquals(grey, it.boxColour) }
        parseBackup(a.backup())!!.saved.prefs.let { assertEquals(teal, it.textColour); assertEquals(pink, it.edgeArgb and 0xFFFFFF) }
        // As a version before sees them, and changes them.
        assertEquals(Tint.Cyan, a.prefs.text); assertEquals(Tint.Grey, a.prefs.boxTint)
        assertEquals(0xFFEB3B, a.prefs.copy(text = Tint.Yellow).textColour)
        Prefs().let { assertEquals(0xFFFFFF, it.textColour); assertEquals(0, it.edgeColour); assertEquals(0xFFFFFFFF.toInt(), it.textArgb); assertEquals(0, it.boxColour) }
        assertEquals(0xFFFFFF, Prefs(text = Tint.Black).edgeColour)
        assertEquals(-1, withPersonal(Prefs(), "{}").textRgb)
        assertEquals(Prefs().textRgb, a.prefs.plainText().textRgb)
        // Eleven shades, 0% to 100% light (Fallingsky): black and white are every hue's, the one they were taken from kept.
        SubHue.entries.forEach { h -> assertEquals(11, h.shades.size); assertEquals(0, h.shades.first()); assertEquals(0xFFFFFF, h.shades.last())
            h.shades.forEachIndexed { i, c -> assertEquals(h to i, SubHue.of(c, h)); if (i in 1..9) assertEquals(h to i, SubHue.of(c)) } }
        assertEquals(SubHue.Grey to 0, SubHue.of(0)); assertEquals(tr("Black"), SubHue.Red.label(0)); assertEquals(tr("White"), SubHue.Blue.label(0xFFFFFF))
    }
    /** Streams' names whole, as their sources write them, is the person's choice: it goes to their other devices, and into a backup. */
    @Test fun wholeStreamNames() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        a.setPrefs { it.copy(wholeStreamNames = true) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertTrue(b.prefs.wholeStreamNames)
        assertTrue(parseBackup(a.backup())!!.saved.prefs.wholeStreamNames)
        assertFalse(withPersonal(Prefs(), "{}").wholeStreamNames)
    }
    /** Names on the player's buttons is the person's choice: it goes to their other devices, and into a backup. Off unless chosen. */
    @Test fun buttonNames() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        a.setPrefs { it.copy(buttonNames = true) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertTrue(b.prefs.buttonNames)
        assertTrue(parseBackup(a.backup())!!.saved.prefs.buttonNames)
        assertFalse(withPersonal(Prefs(), "{}").buttonNames)
    }
    /** How the player's controls look (Settings → Player → Controls) is each profile's own, the same on its every device (the owner): the shading,
     *  the glass and names on the buttons and one set of bars, each device leaving out what it can't show; in a backup too; none chosen, the app's. */
    @Test fun controlsLook() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server); val (c, _) = device(server, install = false)
        val mine = Bars(listOf(Ctl.Minimise, Ctl.Lock), listOf(Ctl.Play), listOf(Ctl.Time, Ctl.Rewind, Ctl.Ahead, Ctl.Subtitles, Ctl.More))
        a.setPrefs { it.copy(controlShade = Shade.Own, shadeLevel = 25, buttonGround = ButtonGround.Grouped, buttonNames = true).withBars(mine, BarsKind.Touch) }
        assertNotNull(PlayerStyle.read(a.profile.player))
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertEquals(Shade.Own, b.prefs.controlShade); assertEquals(25, b.prefs.shadeLevel); assertEquals(ButtonGround.Grouped, b.prefs.buttonGround); assertTrue(b.prefs.buttonNames)
        assertEquals(mine, barsOf(b.prefs, BarsKind.Touch, true))
        // One set for phones and televisions: a computer has its own, the app's until arranged on one; a television its one bottom bar,
        // without what it can't do (Minimise, Lock).
        assertEquals(barsOf(b.prefs.copy(playerBars = null), BarsKind.Desk, true), barsOf(b.prefs, BarsKind.Desk, true))
        assertEquals(listOf(Ctl.Play, Ctl.Time, Ctl.Rewind, Ctl.Ahead, Ctl.Subtitles, Ctl.More), barsOf(b.prefs, BarsKind.Tv, false).bottom)
        // Arranged on the television: the order it shows and what it took off go back to the phone; the phone's top bar and middle stay.
        db.clock = da.clock + 1000
        b.setPrefs { it.withBars(Bars(emptyList(), emptyList(), listOf(Ctl.Play, Ctl.Subtitles, Ctl.Time, Ctl.More)), BarsKind.Tv, false) }
        val arranged = Bars(listOf(Ctl.Minimise, Ctl.Lock), listOf(Ctl.Play), listOf(Ctl.Subtitles, Ctl.Time, Ctl.More))
        assertEquals(arranged, barsOf(b.prefs, BarsKind.Touch, true))
        b.sync.run(); a.sync.run(); a.takeKit()
        withTimeout(3000) { while (barsOf(a.prefs, BarsKind.Touch, true) != arranged) delay(5) }
        // Another profile has its own: turned to, it has its own; turned back, the first one's.
        da.clock = db.clock + 1000
        a.saveProfile(null, "Kid", 7, Room.Ink, Accent.Lime, null, false); withTimeout(3000) { while (a.profiles.none { it.name == "Kid" }) delay(5) }; val kid = a.profiles.first { it.name == "Kid" }
        withTimeout(3000) { while (a.saved.profile != kid.id) { a.enter(kid.id); delay(5) } }
        da.clock += 1000
        a.setPrefs { it.copy(controlShade = Shade.None, buttonNames = false).withControls(ControlsKind.Minimal, BarsKind.Touch, true) }
        withTimeout(3000) { while (a.saved.profile != MAIN) { a.enter(MAIN); delay(5) } }
        assertEquals(Shade.Own, a.prefs.controlShade); assertTrue(a.prefs.buttonNames); assertEquals(arranged, barsOf(a.prefs, BarsKind.Touch, true))
        withTimeout(3000) { while (a.saved.profile != kid.id) { a.enter(kid.id); delay(5) } }
        assertEquals(Shade.None, a.prefs.controlShade); assertFalse(a.prefs.buttonNames); assertEquals(ControlsKind.Minimal, controlsKindOf(a.prefs, BarsKind.Touch))
        // The kid's goes to the other device with the kid, and the main profile there keeps its own.
        a.sync.run(); b.sync.run(); b.takeKit()
        assertEquals(Shade.Own, b.prefs.controlShade)
        assertEquals(Shade.None, PlayerStyle.read(b.profiles.first { it.id == kid.id }.player)?.shade)
        // Backed up and restored with the profiles.
        withTimeout(3000) { while (a.saved.profile != MAIN) { a.enter(MAIN); delay(5) } }
        c.restore(c.planRestore(a.backup())!!, true)
        assertEquals(arranged, barsOf(c.prefs, BarsKind.Touch, true)); assertEquals(ButtonGround.Grouped, c.prefs.buttonGround)
        assertEquals(Shade.None, PlayerStyle.read(c.profiles.first { it.id == kid.id }.player)?.shade)
        // A profile from before says nothing of it, and keeps the one it had; none at all, the app's.
        val p = a.profile; assertEquals(p.player, profile(form(p.copy(player = null)), p)?.player); assertEquals(p.player, profile(form(p), null)?.player)
        assertEquals(PlayerStyle(), PlayerStyle.read("{}")); assertNull(PlayerStyle.read("not a style"))
        assertNull(Prefs().playerBars)
        // Bars kept by each kind of device, as a version before kept them, are left: the app's, not empty ones.
        val before = Json { ignoreUnknownKeys = true }.decodeFromString(Prefs.serializer(), """{"controlBars":{"Touch":{"top":["Lock"],"bottom":["Time"]}}}""")
        assertNull(before.playerBars); assertEquals(ControlsKind.Full, controlsKindOf(before, BarsKind.Touch))
    }
    /** Each profile has its own settings of how it watches and reads (the owner: one profile's audio language changed every profile's): its own on
     *  every device of it, in a backup, and a new profile starts with those in use, NSFW off. An older version's shared settings leave them. */
    @Test fun ownSettings() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server); val (c, _) = device(server, install = false)
        a.setPrefs { it.copy(audio = "Japanese", subtitleLang = "Malay", speeds = Speeds(films = 1.25f), adult = true, stillAsk = 5, language = "ms") }
        a.saveProfile(null, "Kid", 7, Room.Ink, Accent.Lime, null, false); withTimeout(3000) { while (a.profiles.none { it.name == "Kid" }) delay(5) }; val kid = a.profiles.first { it.name == "Kid" }
        withTimeout(3000) { while (a.saved.profile != kid.id) { a.enter(kid.id); delay(5) } }
        // Started with those in use, NSFW off.
        assertEquals("Japanese", a.prefs.audio); assertEquals(1.25f, a.prefs.speeds.films); assertFalse(a.prefs.adult)
        da.clock += 1000; a.setPrefs { it.copy(audio = "Korean", subtitleLang = "Korean", stillAsk = 0, language = "ko") }
        withTimeout(3000) { while (a.saved.profile != MAIN) { a.enter(MAIN); delay(5) } }
        assertEquals("Japanese", a.prefs.audio); assertEquals("Malay", a.prefs.subtitleLang); assertTrue(a.prefs.adult); assertEquals(5, a.prefs.stillAsk); assertEquals("ms", a.prefs.language)
        withTimeout(3000) { while (a.saved.profile != kid.id) { a.enter(kid.id); delay(5) } }
        assertEquals("Korean", a.prefs.audio); assertEquals(0, a.prefs.stillAsk); assertEquals("ko", a.prefs.language)
        // On another device: each profile its own there too.
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        withTimeout(3000) { while (b.saved.profile != MAIN) { b.enter(MAIN); delay(5) } }
        assertEquals("Japanese", b.prefs.audio); assertTrue(b.prefs.adult)
        withTimeout(3000) { while (b.saved.profile != kid.id) { b.enter(kid.id); delay(5) } }
        assertEquals("Korean", b.prefs.audio); assertFalse(b.prefs.adult)
        // Changed on one device, the profile's other device has it; the other profile's stay.
        db.clock = da.clock + 1000; b.setPrefs { it.copy(subtitleLang = "Thai") }; b.sync.run(); a.sync.run(); a.takeKit()
        assertEquals("Thai", a.prefs.subtitleLang)
        withTimeout(3000) { while (a.saved.profile != MAIN) { a.enter(MAIN); delay(5) } }
        assertEquals("Malay", a.prefs.subtitleLang)
        // Not in the settings every profile shares; an older version's say of them leaves them.
        val shared = Json.parseToJsonElement(personal(a.prefs)).jsonObject
        assertFalse("audio" in shared || "subtitleLang" in shared || "speed" in shared || "language" in shared || "adult" in shared)
        assertTrue("dns" in shared || "hints" in shared)
        assertEquals("Japanese", withPersonal(a.prefs, """{"audio":"French","hints":false}""").audio)
        // In a backup, each profile's.
        c.restore(c.planRestore(a.backup())!!, true)
        assertEquals("Japanese", c.prefs.audio)
        withTimeout(3000) { while (c.saved.profile != kid.id) { c.enter(kid.id); delay(5) } }
        assertEquals("Thai", c.prefs.subtitleLang); assertEquals("Korean", c.prefs.audio)
        // A profile taken away: its settings go, on the others too.
        da.clock = db.clock + 5000; a.removeProfile(kid.id); withTimeout(3000) { while (a.profiles.any { it.id == kid.id }) delay(5) }
        assertFalse(kid.id in a.saved.ownPrefs); a.sync.run()
        assertTrue(server.get(a.sync.state.code!!, "k|" + profilePrefsKey(kid.id))?.deleted == true)
    }
    /** A phone's navigation bar, its style and Hide while scrolling, is each profile's own (a user with four profiles: one's changed them all): on its other
     *  phones too, and a television's or computer's untouched one never takes its place. A profile left before that keeps the bar all had. */
    @Test fun barOfEachProfile() = runBlocking<Unit> {
        suspend fun Store.to(id: String) = withTimeout(5000) { while (saved.profile != id) { enter(id); delay(5) } }
        val server = Server(); val (a, da) = device(server); val (tv, dt) = device(server); val (b, db) = device(server); da.phone = true; db.phone = true
        a.setPrefs { it.copy(dock = Dock.Expanded, dockHides = false) }
        a.saveProfile(null, "Kid", 7, Room.Ink, Accent.Lime, null, false); withTimeout(3000) { while (a.profiles.none { it.name == "Kid" }) delay(5) }; val kid = a.profiles.first { it.name == "Kid" }.id
        a.setPrefs { it.copy(dock = Dock.Islands, dockHides = true) }
        a.to(kid); assertEquals(Dock.Expanded, a.prefs.dock); assertFalse(a.prefs.dockHides)
        da.clock += 1000; a.setPrefs { it.copy(dock = Dock.Wheel) }; a.to(MAIN); assertEquals(Dock.Islands, a.prefs.dock); assertTrue(a.prefs.dockHides)
        // A computer's, with a bar never touched, changes something else in both: the phone keeps its bars.
        assertNull(a.sync.create()); val code = a.sync.state.code!!; assertNull(tv.sync.join(code)); tv.takeKit()
        dt.clock = da.clock + 1000; tv.setPrefs { it.copy(audio = "Thai", dock = Dock.Classic) }; tv.to(kid); tv.setPrefs { it.copy(audio = "Korean", dock = Dock.Classic) }
        tv.sync.run(); a.sync.run(); a.takeKit()
        assertEquals("Thai", a.prefs.audio); assertEquals(Dock.Islands, a.prefs.dock); a.to(kid); assertEquals("Korean", a.prefs.audio); assertEquals(Dock.Wheel, a.prefs.dock)
        // Another phone has each profile's, and what it changes comes back.
        assertNull(b.sync.join(code)); b.takeKit(); b.to(MAIN); assertEquals(Dock.Islands, b.prefs.dock); b.to(kid); assertEquals(Dock.Wheel, b.prefs.dock)
        db.clock = dt.clock + 5000; b.setPrefs { it.copy(dock = Dock.Adaptive) }; b.sync.run(); a.sync.run(); a.takeKit(); assertEquals(Dock.Adaptive, a.prefs.dock)
        a.to(MAIN); assertEquals(Dock.Islands, a.prefs.dock)
        // Left before each had its own: the bar all had, whatever another profile chooses since; one said without a bar leaves it.
        val before = JsonObject(Json.parseToJsonElement(own(Prefs(audio = "Hindi"))).jsonObject - setOf("dock", "dockHides")).toString()
        val s = barsApart(Saved(prefs = Prefs(dock = Dock.Expanded, dockHides = false), ownPrefs = mapOf("kid" to before)))
        withOwn(Prefs(dock = Dock.Wheel), s.ownPrefs["kid"]!!).let { assertEquals(Dock.Expanded, it.dock); assertFalse(it.dockHides); assertEquals("Hindi", it.audio) }
        assertEquals(before, barOfOthers(own(Prefs(audio = "Hindi")), null)); assertEquals(Dock.Wheel, withOwn(Prefs(dock = Dock.Wheel), before).dock)
    }
    /** One set for every profile, as before (Watching and history, Shared): a change in any profile is every profile's, on every device. Back to each their own, each starts from that set. */
    @Test fun sharedSettings() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        a.saveProfile(null, "Kid", 7, Room.Ink, Accent.Lime, null, false); withTimeout(3000) { while (a.profiles.none { it.name == "Kid" }) delay(5) }; val kid = a.profiles.first { it.name == "Kid" }
        withTimeout(3000) { while (a.saved.profile != kid.id) { a.enter(kid.id); delay(5) } }
        a.setPrefs { it.copy(audio = "Korean") }
        withTimeout(3000) { while (a.saved.profile != MAIN) { a.enter(MAIN); delay(5) } }
        da.clock += 1000; a.setPrefs { it.copy(profileSettings = false, audio = "Hindi") }
        withTimeout(3000) { while (a.saved.profile != kid.id) { a.enter(kid.id); delay(5) } }
        assertEquals("Hindi", a.prefs.audio)
        da.clock += 1000; a.setPrefs { it.copy(speeds = Speeds(films = 2f)) }
        withTimeout(3000) { while (a.saved.profile != MAIN) { a.enter(MAIN); delay(5) } }
        assertEquals(2f, a.prefs.speeds.films)
        // Another device follows the choice, whichever profile it is on.
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertFalse(b.prefs.profileSettings)
        withTimeout(3000) { while (b.saved.profile != kid.id) { b.enter(kid.id); delay(5) } }
        assertEquals("Hindi", b.prefs.audio); assertEquals(2f, b.prefs.speeds.films)
        db.clock = da.clock + 1000; b.setPrefs { it.copy(audio = "Tamil") }; b.sync.run(); a.sync.run(); a.takeKit()
        assertEquals("Tamil", a.prefs.audio)
        // Each their own again: each starts from the one set.
        da.clock = db.clock + 1000; a.setPrefs { it.copy(profileSettings = true) }
        withTimeout(3000) { while (a.saved.profile != kid.id) { a.enter(kid.id); delay(5) } }
        assertEquals("Tamil", a.prefs.audio)
        a.setPrefs { it.copy(audio = "Malay") }
        withTimeout(3000) { while (a.saved.profile != MAIN) { a.enter(MAIN); delay(5) } }
        assertEquals("Tamil", a.prefs.audio)
    }
    /** Live TV's favourites are each profile's own on every device; a version from before that still has the first profile's, and what it changes comes. */
    @Test fun liveOfEachProfile() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        suspend fun Store.to(id: String) = withTimeout(5000) { while (saved.profile != id) { enter(id); delay(5) } }
        a.setPrefs { it.copy(livePinned = listOf("live|one")) }
        a.saveProfile(null, "Kid", 7, Room.Ink, Accent.Lime, null, false); withTimeout(3000) { while (a.profiles.none { it.name == "Kid" }) delay(5) }; val kid = a.profiles.first { it.name == "Kid" }.id
        assertNull(a.sync.create()); val code = a.sync.state.code!!; assertNull(b.sync.join(code)); b.takeKit()
        assertEquals(listOf("live|one"), b.prefs.livePinned); b.to(kid); b.takeKit(); assertTrue(b.prefs.livePinned.isEmpty())
        // Changed in one profile: its own on the other device, whichever is in use there.
        db.clock = da.clock + 1000; b.setPrefs { it.copy(livePinned = listOf("live|kids"), liveGroups = listOf(LiveGroup("g", "Cartoons", listOf("live|kids")))) }; b.sync.run(); a.sync.run(); a.takeKit()
        assertEquals(listOf("live|one"), a.prefs.livePinned); a.to(kid); a.takeKit(); assertEquals(listOf("live|kids"), a.prefs.livePinned); assertEquals("Cartoons", a.prefs.liveGroups.single().name)
        assertFalse(server.spaces[code]!!.values.any { "Cartoons" in it.data.toString() })
        // What versions before read is the first profile's, not the one in use's.
        assertEquals(liveEntry(Prefs(livePinned = listOf("live|one"))), liveEntry(a.saved))
        assertEquals(SyncPart.Settings, partOf("k|" + liveKey(kid)))
        // One removed: its entry goes.
        a.to(MAIN); da.clock = db.clock + 5000; a.removeProfile(kid); withTimeout(3000) { while (a.profiles.any { it.id == kid }) delay(5) }
        a.sync.run(); assertFalse(kid in a.saved.ownLive); assertTrue(server.get(code, "k|" + liveKey(kid))?.deleted == true)
    }
    /** What syncs (the owner, from Discord): a part left out on a device neither goes nor comes there; back, what came is taken and what changed
     *  here goes, newest winning either way, one taken away here staying away. Everything to Choose and back with nothing left out sends nothing. */
    @Test fun whatSyncs() = runBlocking<Unit> {
        // Which part each entry is of; profiles, friends' keys and frames always go.
        assertEquals(SyncPart.Settings, partOf("k|" + PREFS_ENTRY)); assertEquals(SyncPart.Settings, partOf("k|" + profilePrefsKey("main"))); assertNull(partOf("k|" + nameKey("d1")))
        assertEquals(SyncPart.Sources, partOf("k|" + extKey("main", "r", "n"))); assertEquals(SyncPart.Sources, partOf("k|" + serverKey("s"))); assertEquals(SyncPart.Sources, partOf("k|player_subdl_key"))
        assertEquals(SyncPart.Sources, partOf("k|" + secretKey("trackers-main"))); assertNull(partOf("k|" + secretKey(friendSecret("main")), setOf(secretKey(friendSecret("main")))))
        assertEquals(SyncPart.Sources, partOf("k|" + pluginKey("main", "r", "n"))); assertNull(partOf("k|" + lookKey("main")))
        assertEquals(SyncPart.Watching, partOf("h|x")); assertEquals(SyncPart.Watching, partOf("b|x")); assertEquals(SyncPart.Watching, partOf("k|" + doneKey("main|t")))
        assertNull(partOf("k|" + chatKey("main", "f", "1"))); assertEquals(SyncPart.Watching, partOf("k|" + listKey("main", "l"))); assertNull(partOf("p|main"))
        assertNull(partOf("k|" + tallyKey("main|d1"))); assertEquals(SyncPart.Sources, partOf("k|" + musicSourceKey("u", "x")))

        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        a.toggleSaved(t)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertTrue(b.isSaved(t))
        // Settings and watching left out on the second device.
        b.sync.setPart(SyncPart.Settings, false); b.sync.setPart(SyncPart.Watching, false)
        // Changed on the first: not taken on the second.
        da.clock += 1000; a.setPrefs { it.copy(audio = "Japanese", subtitleLang = "Malay") }; a.watched(t, ep(2), 100_000, 1_000_000); a.sync.run()
        db.clock = da.clock + 1000; b.sync.run(); b.takeKit()
        assertNull(b.prefs.audio); assertTrue(b.saved.history.isEmpty())
        // Changed on the second: not sent. The subtitles' language later than the first's; My list's title taken away.
        db.clock += 1000; b.setPrefs { it.copy(speeds = Speeds(films = 1.5f), subtitleLang = "Thai") }; b.toggleSaved(t); assertFalse(b.isSaved(t)); b.sync.run()
        da.clock = db.clock + 1000; a.sync.run(); a.takeKit()
        assertEquals(1f, a.prefs.speeds.films); assertTrue(a.isSaved(t))
        assertTrue(b.sync.state.held.isNotEmpty()); assertTrue(b.sync.state.heldIn.isNotEmpty())
        // Sources still go: a server added on the second reaches the first.
        val jelly = MediaServer("abc", ServerKind.entries.first(), "Home", "http://192.168.1.5:8096", "me")
        db.clock = da.clock + 1000; b.keepServer(jelly, "pa55"); b.sync.run(); a.sync.run(); a.takeKit(); assertEquals(listOf(jelly), a.saved.servers)
        // Back on: what came is taken (the audio, the episode), what changed here goes (speed, Thai, newer than Malay; the title taken away).
        db.clock = da.clock + 1000
        b.sync.everything().forEach { it.join() }; b.takeKit()
        assertTrue(b.sync.state.off.isEmpty()); assertTrue(b.sync.state.held.isEmpty()); assertTrue(b.sync.state.heldIn.isEmpty())
        assertEquals("Japanese", b.prefs.audio); assertEquals("Thai", b.prefs.subtitleLang); assertEquals(1.5f, b.prefs.speeds.films)
        assertEquals(2, b.saved.history.single().number); assertFalse(b.isSaved(t))
        da.clock = db.clock + 1000; a.sync.run(); a.takeKit()
        assertEquals(1.5f, a.prefs.speeds.films); assertEquals("Thai", a.prefs.subtitleLang); assertEquals("Japanese", a.prefs.audio); assertFalse(a.isSaved(t))
        // Changed here while left out, then changed later elsewhere: the later one wins on both.
        b.sync.setPart(SyncPart.Settings, false)
        db.clock = da.clock + 1000; b.setPrefs { it.copy(subtitleLang = "Hindi") }
        da.clock = db.clock + 1000; a.setPrefs { it.copy(subtitleLang = "Tamil") }; a.sync.run()
        db.clock = da.clock + 1000; b.sync.run()
        b.sync.setPart(SyncPart.Settings, true)?.join(); b.takeKit()
        assertEquals("Tamil", b.prefs.subtitleLang)
        a.sync.run(); a.takeKit(); assertEquals("Tamil", a.prefs.subtitleLang)
        // Everything to Choose and back, nothing left out: nothing sent.
        val asked = server.asked; assertTrue(b.sync.everything().isEmpty()); assertEquals(asked, server.asked); assertTrue(b.sync.state.pending.isEmpty())
        // Left out stays so when sync is stopped and joined again: it is this device's choice.
        b.sync.setPart(SyncPart.Sources, false); b.sync.stop(); assertEquals(setOf(SyncPart.Sources), b.sync.state.off)
    }
    /** A phone's time and battery is on any bar as a button is (asked on Discord): first on the top where it was switched on, moved anywhere,
     *  taken off by the switch or by putting it on no bar; on the profile's bars, so another phone has it where it was put. Not on a TV or computer. */
    @Test fun clockOnAnyBar() = runBlocking<Unit> {
        assertFalse(Ctl.Clock in barsOf(Prefs(), BarsKind.Touch, true).all)
        val on = Prefs().withClock(true)
        assertEquals(Ctl.Clock, barsOf(on, BarsKind.Touch, true).top.first())
        for (k in listOf(BarsKind.Tv, BarsKind.Desk)) assertFalse(Ctl.Clock in barsOf(on, k, true).all)
        // Bars arranged before it could be on one: it is still first on the top.
        val mine = on.copy(playerBars = Bars(listOf(Ctl.Lock), listOf(Ctl.Play), listOf(Ctl.Time, Ctl.More)).stored())
        assertEquals(listOf(Ctl.Clock, Ctl.Lock), barsOf(mine, BarsKind.Touch, true).top)
        // Moved to the bottom, it is there and nowhere else, on another phone of the profile too.
        val moved = mine.withBars(barsOf(mine, BarsKind.Touch, true).moved(Ctl.Clock, ControlBar.Bottom), BarsKind.Touch, true)
        assertEquals(listOf(Ctl.Lock), barsOf(moved, BarsKind.Touch, true).top); assertEquals(Ctl.Clock, barsOf(moved, BarsKind.Touch, true).bottom.last())
        assertEquals(Ctl.Clock, barsOf(Prefs().withStyle(moved.playerStyle()), BarsKind.Touch, true).bottom.last())
        // A television arranging its bar leaves it where it is.
        val tv = moved.withBars(barsOf(moved, BarsKind.Tv, false), BarsKind.Tv, false)
        assertEquals(Ctl.Clock, barsOf(tv, BarsKind.Touch, true).bottom.last()); assertTrue(tv.playerClock)
        // Put on no bar, it stays off (it isn't in More); the switch takes it off too.
        val off = moved.withBars(barsOf(moved, BarsKind.Touch, true).moved(Ctl.Clock, ControlBar.Off), BarsKind.Touch, true)
        assertFalse(Ctl.Clock in barsOf(off, BarsKind.Touch, true).all); assertTrue(Ctl.Clock in hiddenOf(barsOf(off, BarsKind.Touch, true), BarsKind.Touch, true))
        assertFalse(Ctl.Clock in barsOf(moved.withClock(false), BarsKind.Touch, true).all)
        assertFalse(Ctl.Clock in barsOf(on.withClock(false), BarsKind.Touch, true).all)
        // The person's bars go to their other devices, the clock on them.
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        a.setPrefs { it.withClock(true) }; a.setPrefs { q -> q.withBars(barsOf(q, BarsKind.Touch, true).moved(Ctl.Clock, ControlBar.Bottom), BarsKind.Touch, true) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertEquals(Ctl.Clock, barsOf(b.prefs, BarsKind.Touch, true).bottom.last())
    }
    /** The bars as drawn: each button once, only those the device has, Play and More always somewhere (the rest of a hidden one is in More). */
    /** A computer's bars are its own (the owner: a phone's play and seeking were gone, its bars made My own on the Mac): started or arranged
     *  on a computer, a phone keeps the app's or its own, and arranged on a phone, a computer keeps its own; both go with the profile. */
    @Test fun computerBarsItsOwn() = runBlocking<Unit> {
        val seeking = listOf(Ctl.Rewind, Ctl.Play, Ctl.Ahead)
        // Started on a computer: the computer as it was, the phone the app's.
        val own = Prefs().withControls(ControlsKind.Own, BarsKind.Desk, true)
        assertEquals(ControlsKind.Own, controlsKindOf(own, BarsKind.Desk))
        assertEquals(barsOf(Prefs(), BarsKind.Desk, true), barsOf(own, BarsKind.Desk, true)); assertEquals(barsOf(Prefs(), BarsKind.Touch, true), barsOf(own, BarsKind.Touch, true))
        // Arranged freely on a computer: play dragged along its bottom bar, seeking in its middle; the phone untouched.
        val d = barsOf(own, BarsKind.Desk, true)
        val desk = d.with(ControlBar.Bottom, d.bottom.drop(1) + Ctl.Play).moved(Ctl.Rewind, ControlBar.Middle).moved(Ctl.Bookmark, ControlBar.Off)
        val arranged = own.withBars(desk, BarsKind.Desk, true)
        assertEquals(desk, barsOf(arranged, BarsKind.Desk, true)); assertEquals(barsOf(Prefs(), BarsKind.Touch, true), barsOf(arranged, BarsKind.Touch, true))
        // Arranged on a phone: the computer keeps its own, and the phone has no Previous or Next the computer has.
        val t = barsOf(arranged, BarsKind.Touch, true)
        val phone = arranged.withBars(t.moved(Ctl.Lock, ControlBar.Off), BarsKind.Touch, true)
        assertEquals(desk, barsOf(phone, BarsKind.Desk, true)); assertEquals(seeking, barsOf(phone, BarsKind.Touch, true).middle)
        assertFalse(Ctl.Lock in barsOf(phone, BarsKind.Touch, true).all); assertFalse(Ctl.Previous in barsOf(phone, BarsKind.Touch, true).all)
        // Arranged on a phone first, a computer has the app's.
        val first = Prefs().withBars(barsOf(Prefs(), BarsKind.Touch, true).moved(Ctl.Lock, ControlBar.Off), BarsKind.Touch, true)
        assertEquals(barsOf(Prefs(), BarsKind.Desk, true), barsOf(first, BarsKind.Desk, true))
        // The time and battery switched off keeps the computer's.
        assertEquals(desk, barsOf(phone.withClock(false), BarsKind.Desk, true))
        // Kept before, made on a computer (as the owner's): the computer as it was, the phone with play and seeking in its middle again;
        // moved off by the phone now, they stay off.
        val before = Prefs(playerBars = ButtonBars(listOf("Minimise", "Lock"), emptyList(), listOf("Play", "Previous", "Rewind", "Ahead", "Next", "Time", "More", "Volume", "Full")))
        assertEquals(seeking, barsOf(before, BarsKind.Touch, true).middle)
        assertEquals(listOf(Ctl.Play, Ctl.Previous, Ctl.Rewind, Ctl.Ahead, Ctl.Next, Ctl.Time, Ctl.More, Ctl.Volume, Ctl.Full), barsOf(before, BarsKind.Desk, true).bottom)
        val pb = barsOf(before, BarsKind.Touch, true)
        val off = before.withBars(Bars(pb.top, emptyList(), seeking + pb.bottom), BarsKind.Touch, true)
        assertEquals(emptyList(), barsOf(off, BarsKind.Touch, true).middle); assertTrue(barsOf(off, BarsKind.Touch, true).bottom.containsAll(seeking))
        assertEquals(barsOf(before, BarsKind.Desk, true), barsOf(off, BarsKind.Desk, true))
        // Kept with the profile's look, and synced with it to another device.
        assertEquals(desk, barsOf(Prefs().withStyle(PlayerStyle.read(phone.playerStyle().code())!!), BarsKind.Desk, true))
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        a.setPrefs { it.withBars(desk, BarsKind.Desk, true) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertEquals(desk, barsOf(b.prefs, BarsKind.Desk, true)); assertEquals(seeking, barsOf(b.prefs, BarsKind.Touch, true).middle)
    }
    @Test fun barsFitted() {
        val p = Prefs().withBars(Bars(listOf(Ctl.Lock, Ctl.Volume), listOf(Ctl.Lock, Ctl.Minimise), emptyList()), BarsKind.Touch)
        val b = barsOf(p, BarsKind.Touch, false)
        assertEquals(listOf(Ctl.Lock, Ctl.Minimise), b.top); assertEquals(listOf(Ctl.Play), b.middle); assertEquals(listOf(Ctl.More), b.bottom)
        // More may be hidden while another button opens the panel it is a tab of, on every kind and after a sync's round; with the last of those gone it is back.
        for (k in BarsKind.entries) { val q = Prefs().withBars(barsOf(Prefs(), k, true).moved(Ctl.More, ControlBar.Off), k); val h = barsOf(Prefs().withStyle(PlayerStyle.read(q.playerStyle().code())!!), k, true)
            assertTrue(Ctl.More !in h.all && Ctl.More in hiddenOf(h, k, true) && h.mayHide(Ctl.More) && !h.mayHide(Ctl.Play), "$k")
            val none = listOf(Ctl.Subtitles, Ctl.Audio, Ctl.Sources, Ctl.Quality).fold(h) { x, c -> x.moved(c, ControlBar.Off) }
            barsOf(Prefs().withBars(none, k), k, true).let { assertTrue(Ctl.More in it.all && !it.mayHide(Ctl.More), "$k: no way to More") } }
        // The 85 seconds' skip is on no bar until put on one, on every kind.
        for (k in BarsKind.entries) assertTrue(Ctl.Skip !in barsOf(Prefs(), k, true).all && Ctl.Skip in hiddenOf(barsOf(Prefs(), k, true), k, true))
        // Speed is on every kind's bar, just before the picture's fit, as the bar had it before; moved, it stays where the person put it.
        for (k in BarsKind.entries) barsOf(Prefs(), k, true).bottom.let { b -> assertEquals(b.indexOf(Ctl.Fit) - 1, b.indexOf(Ctl.Speed)) }
        val fast = Prefs().withBars(Bars(emptyList(), listOf(Ctl.Play), listOf(Ctl.Time, Ctl.Speed, Ctl.More)), BarsKind.Touch)
        assertEquals(listOf(Ctl.Time, Ctl.Speed, Ctl.More), barsOf(fast, BarsKind.Touch, true).bottom); assertEquals(Ctl.Speed, barsOf(fast, BarsKind.Tv, false).bottom.firstOrNull { it == Ctl.Speed })
        assertEquals(Icons.speed, Ctl.Speed.icon(10)); assertEquals(1, keysOf(Ctl.Speed, BarActs(10, true, {}, {}, {}, false, false, {}, false, speed = {})).size)
        assertEquals("1.5x", keysOf(Ctl.Speed, BarActs(10, true, {}, {}, {}, false, false, {}, false, speed = {}, speedNow = 1.5f)).single().label)
        assertTrue(Ctl.Subtitles in hiddenOf(b, BarsKind.Touch, false)); assertFalse(Ctl.Volume in hiddenOf(b, BarsKind.Touch, false))
        // A television has only its bottom bar.
        assertEquals(listOf(Ctl.Lock, Ctl.Play, Ctl.More).filter { it.on(BarsKind.Tv, false) }, barsOf(p.withBars(Bars(listOf(Ctl.Lock), emptyList(), emptyList()), BarsKind.Tv), BarsKind.Tv, false).bottom)
        // The app's, as they always were: Minimal's few, a TV's previous and next only where chosen.
        assertEquals(listOf(Ctl.Play), standardBars(BarsKind.Touch, true, true).middle)
        assertFalse(Ctl.Previous in standardBars(BarsKind.Tv, false, false).bottom)
        assertEquals(ControlsKind.Own, controlsKindOf(Prefs().withControls(ControlsKind.Own, BarsKind.Desk, true), BarsKind.Desk))
        assertEquals(ControlsKind.Minimal, controlsKindOf(p.withControls(ControlsKind.Minimal, BarsKind.Touch, true), BarsKind.Touch))
    }
    /** Private space's line in Settings, shown outside it, is the person's: on their other devices too, and in a backup. */
    @Test fun spaceLine() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        a.setPrefs { it.copy(spaceLine = true) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertTrue(b.prefs.spaceLine)
        assertTrue(parseBackup(a.backup())!!.saved.prefs.spaceLine)
        assertFalse(withPersonal(Prefs(), "{}").spaceLine)
    }
    /** Colour by media and each category's own colour are the person's: on their other devices too, and in a backup. */
    @Test fun mediaColours() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        a.setPrefs { it.copy(mediaColours = true, mediaTints = mapOf(Media.Films.name to 0xFF6CB8FF)) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertTrue(b.prefs.mediaColours); assertEquals(0xFF6CB8FF, b.prefs.mediaTints[Media.Films.name])
        parseBackup(a.backup())!!.saved.prefs.let { assertTrue(it.mediaColours); assertEquals(0xFF6CB8FF, it.mediaTints[Media.Films.name]) }
        withPersonal(Prefs(), "{}").let { assertFalse(it.mediaColours); assertTrue(it.mediaTints.isEmpty()) }
    }
    /** Groups of Stremio add-ons and how their rows are arranged are the person's: on every device, and in a backup. */
    @Test fun addonGroups() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, db) = device(server); val (c, _) = device(server, install = false)
        val id = a.newAddonGroup("Asian dramas", listOf("https://a.x", "https://b.x"))
        a.setPrefs { it.copy(catalogs = mapOf(ADDON_GROUP + id to RowsLayout(listOf("https://b.x|movie|top"), setOf("https://a.x|movie|new")))) }
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertFalse(server.spaces[code]!!.values.any { "Asian dramas" in it.data.toString() })
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals(a.prefs.addonGroups, b.prefs.addonGroups); assertEquals(a.prefs.catalogs, b.prefs.catalogs)
        // Deleted on one, gone on the other.
        db.clock += 1000; b.deleteAddonGroup(id); b.sync.run(); a.sync.run(); a.takeKit()
        assertTrue(a.prefs.addonGroups.isEmpty()); assertTrue(a.prefs.catalogs.isEmpty())
        a.newAddonGroup("Films", listOf("https://a.x"))
        c.restore(c.planRestore(a.backup())!!, true); assertEquals(listOf("Films"), c.prefs.addonGroups.map { it.name })
    }
    /** Discover's directory is the person's choice: it goes to their other devices, and into a backup. */
    @Test fun directory() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, db) = device(server); val (c, _) = device(server, install = false)
        a.setPrefs { it.copy(directory = "https://dir.example/lists.json", picksClosed = "Kisskh,AniKoto") }
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertFalse(server.spaces[code]!!.values.any { "dir.example" in it.data.toString() })
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals("https://dir.example/lists.json", b.prefs.directory); assertEquals("Kisskh,AniKoto", b.prefs.picksClosed)
        // Back to the usual on one, the usual on the other.
        db.clock += 1000; b.setPrefs { it.copy(directory = "") }; b.sync.run(); a.sync.run(); a.takeKit()
        assertEquals("", a.prefs.directory)
        a.setPrefs { it.copy(directory = "https://dir.example/other.json") }
        assertEquals("https://dir.example/other.json", parseBackup(a.backup())!!.saved.prefs.directory)
        c.restore(c.planRestore(a.backup())!!, true); assertEquals("https://dir.example/other.json", c.prefs.directory)
    }
    /** The two languages for the sound are the person's: on every device and in a backup. */
    @Test fun soundLanguages() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server); val (c, _) = device(server)
        a.setPrefs { it.copy(audio = "Hindi", audioToo = "English") }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertEquals("Hindi", b.prefs.audio); assertEquals("English", b.prefs.audioToo)
        assertEquals(listOf("Hindi", "English"), soundsOf(b.prefs))
        c.restore(c.planRestore(a.backup())!!, true); assertEquals("English", c.prefs.audioToo)
    }
    /** Subtitle 2's language is the person's: on every device and in a backup, and taken off on all. */
    @Test fun secondSubtitles() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, db) = device(server); val (c, _) = device(server)
        a.setPrefs { it.copy(subtitleLang = "English", subtitleToo = "Chinese") }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertEquals("Chinese", b.prefs.subtitleToo)
        c.restore(c.planRestore(a.backup())!!, true); assertEquals("Chinese", c.prefs.subtitleToo)
        db.clock += 5000; b.setPrefs { it.copy(subtitleToo = null) }; b.sync.run(); a.sync.run(); a.takeKit()
        assertNull(a.prefs.subtitleToo)
    }
    /** Keep watching as posters is the device's, as its screen is: not synced, so a television keeps wide cards while a phone has posters; a backup keeps it. */
    @Test fun watchCards() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        a.setPrefs { it.copy(watchCards = WatchCards.Posters) }
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertNull(b.prefs.watchCards)
        assertFalse("watchCards" in personal(a.prefs))
        // The title's own picture is kept beside the episode's.
        val p = Progress(Title("T", "u", "s"), "d", null, 5, 10, 1, 1, 1, "still", backdrop = "wide")
        assertEquals(p, Json.decodeFromString(Progress.serializer(), Json.encodeToString(Progress.serializer(), p)))
        assertEquals(WatchCards.Posters, parseBackup(a.backup())!!.saved.prefs.watchCards)
        assertNull(withPersonal(Prefs(), "{}").watchCards)
        // Not chosen: posters on a phone or tablet, the episode's picture on a computer (or television); chosen, as chosen.
        val phone = object : Platform by a.platform { override val isTv = false; override val hasWindow = false }
        assertEquals(WatchCards.Posters, Prefs().cards(phone)); assertEquals(WatchCards.Wide, Prefs().cards(a.platform))
        assertEquals(WatchCards.Wide, Prefs(watchCards = WatchCards.Wide).cards(phone))
    }
    /** The category in use, those put away, each one's source, where a source shows and which come first: the person's, on every device and in a backup. */
    @Test fun categories() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, _) = device(server)
        a.setPrefs { it.copy(media = Media.Anime, hiddenMedia = setOf(Media.Novels), mediaSource = mapOf("Anime" to "x/HiAnime", "Films" to "x/Kisskh"),
            placed = mapOf("x/Kisskh" to listOf("Anime", "Films")), mediaOrder = mapOf("Anime" to listOf("x/Gogo", "x/HiAnime"))) }
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals(Media.Anime, b.prefs.media); assertEquals(setOf(Media.Novels), b.prefs.hiddenMedia)
        assertEquals(a.prefs.mediaSource, b.prefs.mediaSource); assertEquals(a.prefs.placed, b.prefs.placed); assertEquals(a.prefs.mediaOrder, b.prefs.mediaOrder)
        val back = parseBackup(a.backup())!!.saved.prefs
        assertEquals(Media.Anime, back.media); assertEquals(a.prefs.placed, back.placed); assertEquals(a.prefs.mediaOrder, back.mediaOrder)
        // Categories turned off (one Home, as before them) goes too.
        da.clock += 1000; a.setPrefs { it.copy(categories = false) }; a.sync.run(); b.sync.run(); b.takeKit()
        assertFalse(b.prefs.categories); assertFalse(parseBackup(a.backup())!!.saved.prefs.categories)
    }
    /** Explore's language and country, kept as the person chose them: on every device and in a backup. */
    /** Shorts: chosen and hidden it goes to the others and into a backup, with the profile's own settings; an older version's settings leave it. */
    @Test fun shortsCategory() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, _) = device(server)
        a.setPrefs { it.copy(media = Media.Shorts, hiddenMedia = setOf(Media.Novels)).exploring(Exploring.Shorts) }
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals(Media.Shorts, b.prefs.media); assertEquals(setOf(Media.Novels), b.prefs.hiddenMedia); assertEquals(Exploring.Shorts, b.prefs.exploring)
        assertEquals(Media.Shorts, parseBackup(a.backup())!!.saved.prefs.media)
        da.clock += 1000; a.setPrefs { it.copy(hiddenMedia = setOf(Media.Shorts)) }; a.sync.run(); b.sync.run(); b.takeKit()
        assertEquals(setOf(Media.Shorts), b.prefs.hiddenMedia)
        // The category chosen and those hidden are each profile's own now (Sync.kt, OWN): not in the settings every profile shares, and an older version's say leaves them.
        val sent = Json.parseToJsonElement(personal(Prefs(media = Media.Shorts, hiddenMedia = setOf(Media.Shorts, Media.Music)))).jsonObject
        assertFalse("media" in sent || "hiddenMedia" in sent || "mediaNew" in sent)
        withPersonal(Prefs(media = Media.Shorts, hiddenMedia = setOf(Media.Shorts)), """{"media":"Anime","hiddenMedia":["Music"],"mediaNew":"Films"}""").let { assertEquals(Media.Shorts, it.media); assertEquals(setOf(Media.Shorts), it.hiddenMedia) }
    }
    /** Audiobooks, newer than some apps that sync, as Shorts is; and how fast books are heard, the person's. */
    @Test fun audiobooksCategory() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, _) = device(server)
        a.setPrefs { it.copy(media = Media.Audiobooks, listenSpeed = 1.75f) }
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals(Media.Audiobooks, b.prefs.media); assertEquals(1.75f, b.prefs.listenSpeed)
        parseBackup(a.backup())!!.saved.prefs.let { assertEquals(Media.Audiobooks, it.media); assertEquals(1.75f, it.listenSpeed) }
        da.clock += 1000; a.setPrefs { it.copy(hiddenMedia = setOf(Media.Audiobooks), listenSpeed = 1f) }; a.sync.run(); b.sync.run(); b.takeKit()
        assertEquals(setOf(Media.Audiobooks), b.prefs.hiddenMedia); assertEquals(1f, b.prefs.listenSpeed)
        // Each profile's own, as Shorts is.
        assertFalse("media" in Json.parseToJsonElement(personal(Prefs(media = Media.Audiobooks))).jsonObject)
    }
    /** How far a novel's chapter saved as sound is heard goes to the other devices and into a backup, by the novel's name and source; its file, and the list of what is saved, stay here. */
    @Test fun spokenBookTravels() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, _) = device(server)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        val book = spokenOf(Title("Martial Peak", "/n/peak", "lnr/Novel Bin", type = "Novel"))
        da.clock += 1000; a.watched(book, Episode("Chapter 12", null, 12, "/c/12", null, null, null), 60_000, 600_000); a.sync.run(); b.sync.run(); b.takeKit()
        val at = b.progress(book)!!; assertEquals(60_000, at.positionMs); assertEquals("/c/12", at.data); assertTrue(at.title.spoken)
        assertEquals("lnr/Novel Bin", novelOf(at.title).source); assertEquals("/n/peak", novelOf(at.title).url)
        assertTrue(parseBackup(a.backup())!!.saved.history.any { it.title.key == book.key })
    }
    @Test fun exploreMadeIn() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        a.setPrefs { it.copy(exploreLanguage = "th", exploreCountry = "TH") }
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals("th", b.prefs.exploreLanguage); assertEquals("TH", b.prefs.exploreCountry)
        assertEquals("TH", parseBackup(a.backup())!!.saved.prefs.exploreCountry)
        // Asking for Thai BL: the country and topic go to TMDB, anime's AniList has neither.
        val s = Seek(topic = "Boys' love").of(Exploring.Films, b.prefs)
        assertEquals(Seek(language = "th", country = "TH", topic = "Boys' love"), s); assertEquals(Seek(topic = "Boys' love"), s.of(Exploring.Anime, b.prefs)) // AniList tags Boys' Love too
    }
    /** A source's poster size beside the others' is the person's, on every device; how big posters are on this screen stays here. Both in a backup. */
    @Test fun posterSizes() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        a.setPrefs { it.copy(posterSize = 130, posterSizes = mapOf("x/Asura" to 80)) }
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals(mapOf("x/Asura" to 80), b.prefs.posterSizes); assertEquals(100, b.prefs.posterSize)
        val back = parseBackup(a.backup())!!.saved.prefs
        assertEquals(130, back.posterSize); assertEquals(mapOf("x/Asura" to 80), back.posterSizes)
    }
    /** Poster size is each kind of device's: a small TV's 200% goes to the other TVs, not to a phone, whose own goes to phones; in a backup too. */
    @Test fun posterSizeByDevice() = runBlocking<Unit> {
        val server = Server(); val (tv, dt) = device(server); val (phone, dp) = device(server)
        val phoneish = object : Platform by phone.platform { override val isTv = false; override val hasWindow = false }
        val tvish = object : Platform by tv.platform { override val isTv = true; override val hasWindow = false }
        tv.setPrefs { it.withPosterSize(tvish, 200) }
        assertNull(tv.sync.create()); assertNull(phone.sync.join(tv.sync.state.code!!)); phone.takeKit()
        assertEquals(200, phone.prefs.posterSizeOn(tvish)); assertEquals(100, phone.prefs.posterSizeOn(phoneish))
        dp.clock += 5000; phone.setPrefs { it.withPosterSize(phoneish, 90) }; phone.sync.run(); tv.sync.run(); tv.takeKit()
        assertEquals(200, tv.prefs.posterSizeOn(tvish)); assertEquals(90, tv.prefs.posterSizeOn(phoneish))
        assertEquals(mapOf("tv" to 200, "phone" to 90), parseBackup(tv.backup())!!.saved.prefs.posters.sizes)
        // One set before there were kinds stays the size of every kind not set yet; a friend's look tried here is this kind's.
        assertEquals(130, Prefs(posterSize = 130).posterSizeOn(phoneish))
        val tried = LookCode.tried(tv.prefs, Prefs(posterSize = 115), phoneish)
        assertEquals(115, tried.posterSizeOn(phoneish)); assertEquals(200, tried.posterSizeOn(tvish))
    }
    /** Sharper posters on or off, and the titles that keep their source's own poster, on every device and in a backup; the posters found stay on each device. */
    @Test fun sharperPosters() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, db) = device(server)
        val other = t.copy(name = "Another", url = "https://k/2")
        a.setPrefs { it.copy(hdCovers = false) }; a.keepOwnCover(t, true); a.keepOwnCover(other, true)
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.takeKit()
        assertFalse(b.prefs.hdCovers); assertEquals(setOf(t.key, other.key), b.saved.ownCovers)
        // Given up on one: given up on the other.
        db.clock += 1000; b.keepOwnCover(t, false); b.setPrefs { it.copy(hdCovers = true) }
        b.sync.run(); a.sync.run(); a.takeKit()
        assertTrue(a.prefs.hdCovers); assertEquals(setOf(other.key), a.saved.ownCovers)
        assertEquals(setOf(other.key), parseBackup(a.backup())!!.saved.ownCovers)
    }
    @Test fun everythingElse() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        val jelly = MediaServer("abc", ServerKind.entries.first(), "Home", "http://192.168.1.5:8096", "me")
        a.keepServer(jelly, "pa55"); da.secrets["trackers-main"] = "{\"trakt\":1}"
        a.setPrefs { it.copy(subtitleLang = "Malay", timeBySpeech = true, size = 130, bookSize = 22, hiddenTabs = setOf(Tab.Explore), readingOf = mapOf("asura|/x" to Reading.entries.last()), quality = 720, reuseLinks = false, reuseHours = 168, streamWait = 3, sendSkips = true, autoSkip = setOf(SkipKind.Intro, SkipKind.Credits)).exploring(Exploring.Novels) }
        a.sky.keep("Kisskh", mapOf("domain" to "kisskh.co")); a.searched("Moving"); a.setMatch(t, Match("tt123", "A drama"))
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertFalse(server.spaces[code]!!.values.any { "pa55" in it.data.toString() || "Malay" in it.data.toString() || "192.168" in it.data.toString() })
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals(listOf(jelly), b.saved.servers); assertEquals("pa55", db.secrets["server-abc"]); assertEquals("{\"trakt\":1}", db.secrets["trackers-main"])
        assertEquals("Malay", b.prefs.subtitleLang); assertTrue(b.prefs.timeBySpeech); assertEquals(130, b.prefs.size); assertEquals(22, b.prefs.bookSize); assertEquals(setOf(Tab.Explore), b.prefs.hiddenTabs); assertEquals(a.prefs.readingOf, b.prefs.readingOf)
        assertFalse(b.prefs.reuseLinks); assertEquals(168, b.prefs.reuseHours); assertEquals(3, b.prefs.streamWait); assertEquals(Exploring.Novels, b.prefs.exploring); assertTrue(b.prefs.sendSkips); assertEquals(setOf(SkipKind.Intro, SkipKind.Credits), b.prefs.autoSkip)
        assertEquals(Exploring.Novels, parseBackup(a.backup())!!.saved.prefs.exploring)
        assertEquals(0, b.prefs.quality)
        assertEquals(mapOf("domain" to "kisskh.co"), b.saved.installed.single().prefs); assertEquals(listOf("Moving"), b.saved.searches); assertEquals("tt123", b.saved.matches[t.key]?.imdb)
        // Changed and taken away on the other, the same here.
        db.clock += 1000; b.setPrefs { it.copy(subtitleLang = "English") }; b.removeServer(jelly).join(); b.clearSearches()
        db.secrets.remove("trackers-main"); b.trackers.onSecret("trackers-main"); delay(50)
        b.sync.run(); a.sync.run(); a.takeKit()
        assertEquals("English", a.prefs.subtitleLang); assertEquals(720, a.prefs.quality); assertTrue(a.saved.servers.isEmpty()); assertTrue(a.saved.searches.isEmpty()); assertNull(da.secrets["trackers-main"])
        // A profile given extensions of its own on one has them on the other.
        da.clock = db.clock + 1000; a.saveProfile(null, "Kid", 7, Room.Ink, Accent.Lime, null, false, kits = Kits.Fresh); withTimeout(3000) { while (a.profiles.none { it.name == "Kid" }) delay(5) }
        a.sync.run(); b.sync.run(); b.takeKit(); withTimeout(3000) { while (b.profiles.firstOrNull { it.name == "Kid" }?.ownExtensions != true) { delay(20); b.takeKit() } }
    }
    /**
     * A new profile that starts empty has nothing on Home (the owner: it opened on a website of the first one's, in the category it was
     * at): websites and media servers go with a profile's own extensions, synced and in backups; a copy has them too, and one removed in
     * one profile stays in the others.
     */
    @Test fun emptyProfileIsEmpty() = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it).apply { isDaemon = true } }.asCoroutineDispatcher().let { one -> runBlocking<Unit>(one) {
        // One thread, as the app's own: two changes at once lost one.
        val scope = CoroutineScope(one)
        val server = Server(); val (a, da) = device(server, scope = scope); val (b, _) = device(server, install = false, scope = scope)
        suspend fun until(f: () -> Boolean) = withTimeout(5000) { while (!f()) delay(10) }
        suspend fun to(s: Store, id: String) = until { s.enter(id); s.profile.id == id }
        suspend fun made(name: String, kits: Kits): Profile { a.saveProfile(null, name, 7, Room.Ink, Accent.Lime, null, false, kits = kits); until { a.profiles.any { it.name == name } }; return a.profiles.first { it.name == name } }
        fun site(id: String) = MediaServer(id, ServerKind.Website, "$id.example", "https://$id.example/", site = SiteMap(search = "https://$id.example/?s={q}", rows = listOf(SiteRow("Latest", "https://$id.example/#0")), works = true))
        val jelly = MediaServer("jf", ServerKind.Jellyfin, "Home", "http://nas:8096", "me")
        // One from before: every profile's.
        a.changeForTests { it.copy(servers = listOf(site("old"))) }
        a.keepServer(site("one"), null); a.keepServer(jelly, "token")
        a.setPrefs { it.copy(media = Media.Shorts, mediaSource = mapOf("Films" to "server/old.example"), size = 130) }
        val kid = made("Kid", Kits.Fresh)
        assertEquals(setOf("old", "one", "jf"), a.servers.map { it.id }.toSet())
        to(a, kid.id)
        assertTrue(a.servers.isEmpty()); assertTrue(a.sources.isEmpty()); assertTrue(a.homeSources.isEmpty()); assertNull(a.current); assertTrue(a.websites.all.isEmpty())
        assertEquals(Prefs().media, a.prefs.media); assertTrue(a.prefs.mediaSource.isEmpty()); assertEquals(130, a.prefs.size)
        // What it adds is its own.
        a.keepServer(site("kids"), null); assertEquals(listOf("kids"), a.servers.map { it.id })
        to(a, MAIN); assertEquals(setOf("old", "one", "jf"), a.servers.map { it.id }.toSet()); assertEquals(Media.Shorts, a.prefs.media)
        // A copy has them; taken away in it, they stay here, the sign-in too.
        val ann = made("Ann", Kits.Copy); to(a, ann.id); assertEquals(setOf("old", "one", "jf"), a.servers.map { it.id }.toSet())
        a.removeServer(a.servers.first { it.id == "jf" }).join(); a.removeServer(a.servers.first { it.id == "old" }).join(); assertEquals(listOf("one"), a.servers.map { it.id })
        to(a, MAIN); assertEquals(setOf("old", "one", "jf"), a.servers.map { it.id }.toSet()); assertEquals("token", da.secrets["server-jf"])
        // The same on another device, and out of a backup.
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.sync.run(); withTimeout(5000) { while (b.profiles.count { it.ownExtensions } != 2) { b.takeKit(); delay(20) } }
        assertEquals(setOf("old", "one", "jf"), b.servers.map { it.id }.toSet()); to(b, kid.id); until { b.servers.map { it.id } == listOf("kids") }
        to(b, ann.id); assertEquals(listOf("one"), b.servers.map { it.id })
        val (c, _) = device(server, install = false, scope = scope); c.restore(c.planRestore(a.backup())!!, false)
        assertEquals(setOf("old", "one", "jf"), c.servers.map { it.id }.toSet()); to(c, kid.id); assertEquals(listOf("kids"), c.servers.map { it.id })
        // Gone with the profile, and those everyone has stay.
        a.removeProfile(kid.id); until { a.saved.servers.none { it.id == "kids" } }; assertEquals(setOf("old", "one", "jf"), a.servers.map { it.id }.toSet())
        // Shared again: its own go, the shared ones are there.
        to(a, ann.id); a.saveProfile(a.profile, "Ann", 7, Room.Ink, Accent.Lime, null, false, kits = Kits.Shared); until { !a.profile.ownExtensions }
        assertEquals(setOf("old", "one", "jf"), a.servers.map { it.id }.toSet())
    } }
    /** The Browser's: its tab put away, the search engine (one's own address too), suggestions off, the sites pinned and opened lately: on the other device, and in a backup. */
    @Test fun browser() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        val pins = listOf(SitePin("https://news.example/", "News")); val recent = listOf(SitePin("https://shop.example/item/1", "An item"), SitePin("https://news.example/today", "Today"))
        a.setPrefs { it.copy(browser = BrowserPrefs(tab = false, engine = "own", own = "https://find.example/?q=%s", suggest = false, pins = pins, recent = recent,
            offerVideos = false, offerTranslate = false, autoTranslate = AutoTranslate.Chosen, alwaysTranslate = listOf("ja"), neverOffer = listOf("ms"), neverOfferSites = listOf("myseed.sbs"))) }
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.takeKit()
        assertFalse(b.prefs.browser.tab); assertEquals("own", b.prefs.browser.engine); assertEquals("https://find.example/?q=%s", b.prefs.browser.own); assertFalse(b.prefs.browser.suggest)
        assertEquals(pins, b.prefs.browser.pins); assertEquals(recent, b.prefs.browser.recent)
        assertEquals(pins, parseBackup(a.backup())!!.saved.prefs.browser.pins)
        // Its translating: the offer off, Japanese always translated, Malay and a site never offered.
        b.prefs.browser.let { assertFalse(it.offerVideos); assertFalse(it.offerTranslate); assertEquals(AutoTranslate.Chosen, it.autoTranslate); assertEquals(listOf("ja"), it.alwaysTranslate); assertEquals(listOf("ms"), it.neverOffer); assertEquals(listOf("myseed.sbs"), it.neverOfferSites) }
        parseBackup(a.backup())!!.saved.prefs.browser.let { assertFalse(it.offerVideos); assertEquals(listOf("ja"), it.alwaysTranslate); assertEquals(listOf("myseed.sbs"), it.neverOfferSites) }
        // Changed on the other: Google again, its pins gone, the tab back.
        db.clock = da.clock + 1000; b.setPrefs { it.copy(browser = it.browser.copy(tab = true, engine = "google", pins = emptyList())) }
        b.sync.run(); a.sync.run(); a.takeKit()
        assertTrue(a.prefs.browser.tab); assertEquals("google", a.prefs.browser.engine); assertTrue(a.prefs.browser.pins.isEmpty())
    }
    /** A website added by its address (what was found on it, its pop-ups let through) and the fallback's switch go to the other device and into a backup. */
    @Test fun websites() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        val site = MediaServer("site-1", ServerKind.Website, "watchsite.example", "https://watchsite.example/", site = SiteMap(search = "https://watchsite.example/?s={q}", rows = listOf(SiteRow("Latest", "https://watchsite.example/#0")), works = true, popups = true, api = TrpcSite.API))
        a.keepServer(site, null); a.setPrefs { it.copy(lookOnPage = false) }
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals(listOf(site), b.saved.servers); assertEquals(listOf(site), b.websites.all); assertFalse(b.prefs.lookOnPage)
        assertEquals(listOf(site), parseBackup(a.backup())!!.saved.servers)
        // Removed on one, gone from the other.
        db.clock += 1000; b.websites.remove(site); delay(50)
        b.sync.run(); a.sync.run(); a.takeKit()
        assertTrue(a.websites.all.isEmpty())
    }
    /** A website of comics (webtoons.com's), Manga's: so on the other device too, its source in Manga there, and in a backup; its kind chosen again on the other, back on this one. */
    @Test fun websiteOfComics() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        val site = MediaServer("site-c", ServerKind.Website, "webtoons", "https://www.webtoons.com/en/", site = SiteMap(search = "https://www.webtoons.com/en/search?keyword={q}", rows = listOf(SiteRow("Daily", "https://www.webtoons.com/en/#1")), works = true, kind = MangaParts.KIND))
        a.keepServer(site, null)
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals(MangaParts.KIND, b.websites.all.single().site?.kind)
        val there = b.library.sources().single { it.server == site.id }
        assertEquals(setOf(Media.Manga), b.prefs.mediaOf(there))
        assertEquals(MangaParts.KIND, parseBackup(a.backup())!!.saved.servers.single().site?.kind)
        // Made a site of films on the other: so here too.
        db.clock = da.clock + 1000; b.keepServer(b.websites.all.single().let { it.copy(site = it.site!!.copy(kind = "Movie")) }, null)
        b.sync.run(); a.sync.run(); a.takeKit()
        assertEquals("Movie", a.websites.all.single().site?.kind)
    }
    /** A website read through its own API (Atsumaru's): so on the other device and in a backup, read the same way there. */
    @Test fun websiteByItsApi() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        val site = MediaServer("site-atsu", ServerKind.Website, "atsu.moe", "https://atsu.moe/", site = SiteMap(search = "https://atsu.moe/explore?search={q}", rows = AtsuSite.rows("https://atsu.moe/"), works = true, kind = MangaParts.KIND, api = AtsuSite.API))
        a.keepServer(site, null)
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals(listOf(site), b.websites.all)
        assertTrue(b.library.shelf(b.library.sources().single { it.server == site.id }) is AtsuShelf)
        assertEquals(AtsuSite.API, parseBackup(a.backup())!!.saved.servers.single().site?.api)
    }
    /** AnimeZone, read through its API: the same on the other device and in a backup. */
    @Test fun animeZoneByItsApi() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        val site = MediaServer("site-az", ServerKind.Website, "animezone.pl", "https://animezone.pl/pl", site = SiteMap(rows = AnimeZoneSite.rows("https://animezone.pl/pl"), works = true, kind = "Anime", api = AnimeZoneSite.API))
        a.keepServer(site, null)
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals(listOf(site), b.websites.all)
        assertTrue(b.library.shelf(b.library.sources().single { it.server == site.id }) is AnimeZoneShelf)
        assertEquals(site, parseBackup(a.backup())!!.saved.servers.single())
    }
    /** A TVBox link's services come to the other device and are in a backup and a shared set; two links of one host stay two, named apart. */
    @Test fun tvBoxLinks() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        fun site(id: String, name: String, at: String) = MediaServer(id, ServerKind.Website, name, at, site = SiteMap(works = true, rows = TvBox.rows(at), api = TvBox.API, boxes = listOf(BoxService("豪华", "https://h.example/api.php/provide/vod/", true, 9))))
        val one = site("site-t1", "TVBox swhtv", "https://raw.githubusercontent.com/swhtv/box/main/a.json"); val two = site("site-t2", "TVBox swhtv 2", "https://raw.githubusercontent.com/swhtv/box/main/b.json")
        a.keepServer(one, null); a.keepServer(two, null)
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals(setOf(one, two), b.websites.all.toSet())
        assertTrue(b.library.shelf(b.library.sources().first { it.server == one.id }) is TvBoxShelf)
        assertEquals(setOf(one, two), parseBackup(a.backup())!!.saved.servers.toSet())
        assertTrue(b.websites.has(one.address)); assertFalse(b.websites.has("https://raw.githubusercontent.com/other/x/main/c.json")); assertFalse(b.websites.has(one.address, box = false))
        val (c, _) = device(Server())
        for (w in a.saved.pack { emptyList() }.websites) assertTrue(c.websites.take(w))
        assertEquals(listOf(one.site, two.site), c.websites.all.map { it.site }); assertFalse(c.websites.take(a.saved.pack { emptyList() }.websites.first()))
    }
    /**
     * A website signed in to (a members' site): its sign-in is its secret, sealed as it goes to the other device, which reads
     * the site with it; renamed or its pop-ups let through, it stays; in a backup only when locked; signed out on one, on both.
     */
    @Test fun websiteSignIn() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        val site = MediaServer("site-2", ServerKind.Website, "members.example", "https://www.members.example/", site = SiteMap(works = true))
        val signIn = SiteSignIn(mapOf("session" to "s3cr3t-cookie", "uid" to "42"), "Mozilla/5.0 Test")
        a.keepServer(site, signIn.text())
        withTimeout(3000) { while (a.websites.signedIn["site-2"] != true) delay(10) }
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertFalse(server.spaces[code]!!.values.any { "s3cr3t-cookie" in it.data.toString() }, "sealed")
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals(signIn, SiteSignIn.of(db.secrets["server-site-2"]))
        withTimeout(3000) { while (b.websites.signedIn["site-2"] != true) delay(10) }
        // Its pages asked for with it, the browser's name it was given to with them.
        val asked = SitePasses.of("https://www.members.example/movie/1")!!
        assertEquals("session=s3cr3t-cookie; uid=42", asked["Cookie"]); assertEquals("Mozilla/5.0 Test", asked["User-Agent"])
        assertEquals(mapOf("Cookie" to "session=s3cr3t-cookie; uid=42"), SiteSignIns.cookie("https://cdn.members.example/v.mp4"))
        assertTrue(SiteSignIns.cookie("https://other.example/v.mp4").isEmpty())
        // Renamed, its pop-ups let through: still signed in.
        b.websites.rename(b.websites.all.single(), "Members"); b.websites.popups(b.websites.all.single(), true)
        assertEquals(signIn, SiteSignIn.of(db.secrets["server-site-2"]))
        // In a backup only when it is locked.
        assertTrue(parseBackup(a.backup())!!.secrets.isEmpty())
        assertEquals(signIn, SiteSignIn.of(parseBackup(plainBackup(a.backup("pw"), "pw")!!)!!.secrets["server-site-2"]))
        // Signed out on one: on the other too, and its pages asked for without it.
        db.clock = da.clock + 1000; b.websites.signOut(b.websites.all.single())
        withTimeout(3000) { while (db.secrets["server-site-2"] != null) delay(10) }
        b.sync.run(); a.sync.run(); a.takeKit()
        assertNull(da.secrets["server-site-2"])
        withTimeout(3000) { while (a.websites.signedIn["site-2"] == true) delay(10) }
        assertNull(SitePasses.of("https://www.members.example/movie/1"))
    }
    /** Friends, a handle and the key come at each sync, not after the extensions are installed: a phone put away mid-install (iPhone) began them again each time and showed one friend of three. */
    @Test fun friendsBeforeExtensions() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server, install = false)
        val me = a.friends.identity(make = true)!!
        // B's install of A's extension never ends.
        db.stuck = true
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        withTimeout(3000) { while (b.kitStep == null && !b.kitTaking) delay(10) }
        da.clock = db.clock + 1000
        a.friends.change { it.copy(me = FriendMe("latrix"), contacts = listOf(Contact("k1", Bond.Friend, "jeckson", since = 9), Contact("k2", Bond.Friend, "sakura", since = 10), Contact("k3", Bond.Friend, "mukesh", since = 11))) }
        a.sync.run()
        // takeKit is still on the extension: they come anyway.
        b.sync.run(); withTimeout(3000) { while (b.friends.book().friends.size < 3) delay(10) }
        assertTrue(b.kitTaking); assertTrue(b.saved.installed.isEmpty())
        assertEquals("latrix", b.friends.book().me.handle); assertEquals(me.key, b.friends.identity()!!.key)
        assertEquals(a.friends.book(), b.friends.book())
    }
    /** Friends: a profile's key (a secret), its handle and settings, its friends, requests and blocks, on every device; a backup has them, the key only when locked. */
    @Test fun friends() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
        val me = a.friends.identity(make = true)!!
        a.friends.change { it.copy(me = FriendMe("dan.k", "anime at 2am", findable = false, showWatching = false), contacts = listOf(Contact("k1", Bond.Friend, "mei", "Mei", 3, since = 9), Contact("k2", Bond.Received, "kai"))) }
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertFalse(server.spaces[code]!!.values.any { "anime at 2am" in it.data.toString() || "mei" in it.data.toString() || me.secret() in it.data.toString() }, "sealed")
        assertNull(b.sync.join(code)); b.takeKit()
        assertEquals(me.key, b.friends.identity()!!.key, "the same key: the same person")
        assertEquals(a.friends.book(), b.friends.book())
        // Changed on one: a nickname, a request accepted, someone blocked; the other has it.
        db.clock = da.clock + 1000
        b.friends.change { bk -> bk.copy(contacts = listOf(Contact("k1", Bond.Friend, "mei", "Mei", 3, nickname = "Mei-mei", since = 9), Contact("k2", Bond.Friend, "kai", since = 10), Contact("k3", Bond.Blocked))) }
        b.sync.run(); a.sync.run(); a.takeKit()
        assertEquals(b.friends.book(), a.friends.book())
        // Removed there: gone here, and not sent back.
        da.clock = db.clock + 1000; a.friends.change { bk -> bk.copy(contacts = bk.contacts.filter { it.key != "k2" }) }
        a.sync.run(); b.sync.run(); b.takeKit()
        assertEquals(listOf("k1", "k3"), b.friends.book().contacts.map { it.key }.sorted())
        val asked = server.asked; b.sync.run(); assertEquals(asked + 1, server.asked)
        // A profile taken away on one: its friends and key go from the other too.
        a.saveProfile(null, "Kid", 7, Room.Ink, Accent.Lime, null, false); withTimeout(3000) { while (a.profiles.none { it.name == "Kid" }) delay(5) }; val kid = a.profiles.first { it.name == "Kid" }
        a.friends.identity(kid.id, make = true); a.friends.change(kid.id) { it.copy(contacts = listOf(Contact("k9", Bond.Friend))) }
        a.sync.run(); b.sync.run(); b.takeKit(); assertEquals(1, b.friends.book(kid.id).contacts.size); assertNotNull(db.secrets[friendSecret(kid.id)])
        da.clock += 1000; a.removeProfile(kid.id); withTimeout(3000) { while (a.profiles.any { it.id == kid.id }) delay(5) }; delay(50)
        assertNull(da.secrets[friendSecret(kid.id)]); a.sync.run(); b.sync.run(); b.takeKit()
        assertNull(db.secrets[friendSecret(kid.id)]); assertEquals(FriendBook(), b.friends.book(kid.id))
        // A backup: the friends; the key only in one locked with a password.
        val (c, dc) = device(server, install = false)
        val open = plainBackup(a.backup())!!; assertFalse(me.secret() in open); assertTrue(a.signedIn())
        c.restore(c.planRestore(open)!!, false)
        assertEquals(a.friends.book(), c.friends.book()); assertNull(dc.secrets[friendSecret(MAIN)])
        val (e, de) = device(server, install = false)
        e.restore(e.planRestore(plainBackup(a.backup("pw"), "pw")!!)!!, false)
        assertEquals(me.secret(), de.secrets[friendSecret(MAIN)]); assertEquals(a.friends.book(), e.friends.book())
        // A key made here since stays: friends have that one now.
        val (f, df) = device(server, install = false); val own = f.friends.identity(make = true)!!
        f.restore(f.planRestore(plainBackup(a.backup("pw"), "pw")!!)!!, false); assertEquals(own.secret(), df.secrets[friendSecret(MAIN)])
    }
    /** A person's own IntroDB key, for the skip times they send: sealed, on every device, and taken away from all. */
    @Test fun introDbKey() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        assertNull(a.sync.create()); val code = a.sync.state.code!!; assertNull(b.sync.join(code))
        da.clock += 1000; a.setKeys { it.copy(introDb = "idb_mine") }; a.sync.run()
        assertFalse(server.spaces[code]!!.values.any { "idb_mine" in it.data.toString() })
        b.sync.run(); assertEquals("idb_mine", b.saved.keys.introDb)
        db.clock = da.clock + 1000; b.setKeys { it.copy(introDb = "") }; b.sync.run(); a.sync.run()
        assertEquals("", a.saved.keys.introDb)
    }
    /**
     * A device in sync from before the debrid keys and OpenSubtitles' account went with it: kept, never sent. After the update
     * they go up once, as older than anything, so the others get what they lack and keep a key of their own changed since.
     */
    @Test fun keysFromBefore() = runBlocking<Unit> {
        val server = Server(); val fa = HashMap<String, String>(); val (a, da) = device(server, fa); val (b, db) = device(server)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        db.clock += 1000; b.setKeys { it.copy(torbox = "B-TORBOX") }; b.sync.run()
        a.sync.run(); delay(100)
        // What the app before wrote: the keys in its file, sync on, and nothing said of keysSent.
        fa["saved.json"] = Json.parseToJsonElement(fa["saved.json"]!!).jsonObject.let { o -> JsonObject(o + ("keys" to JsonObject(mapOf(
            "rd" to JsonPrimitive("A-RD"), "osName" to JsonPrimitive("me"), "osPassword" to JsonPrimitive("pw"), "torbox" to JsonPrimitive("A-OLD"))))) }.toString()
        fa["sync.json"] = Json.parseToJsonElement(fa["sync.json"]!!).jsonObject.let { o -> JsonObject(o - "keysSent") }.toString()
        val a2 = Store(da, scope); a2.start().join()
        assertEquals("A-RD", a2.saved.keys.rd)
        a2.sync.run(); b.sync.run()
        assertEquals("A-RD", b.saved.keys.rd); assertEquals("me", b.saved.keys.osName); assertEquals("pw", b.saved.keys.osPassword)
        // B's own, changed since, stands on both.
        assertEquals("B-TORBOX", b.saved.keys.torbox); assertEquals("B-TORBOX", a2.saved.keys.torbox)
        // Sent once: not again at the next sync.
        val code = a2.sync.state.code!!; val seq = server.seqs[code]; a2.sync.run(); assertEquals(seq, server.seqs[code])
    }
    /**
     * Channels kept with Favourites came to a device whose app didn't know them yet (the owner's iPhone): noted as had, passed over.
     * After its update they are read again, once.
     */
    @Test fun passedOverByAnOlderApp() = runBlocking<Unit> {
        val server = Server(); val fb = HashMap<String, String>(); val (a, da) = device(server); val (b, db) = device(server, fb)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        val c = Channel(Title("Channel 5", "http://tv.example/5.mpd", LIVE, type = "Live"), "", "https://tv.example/x.m3u", "x")
        da.clock += 1000; a.keepLive { it + (c.title.key to c) }; a.sync.run(); b.sync.run(); b.takeKit(); delay(100)
        assertEquals(setOf(c.title.key), b.saved.liveKept.keys)
        // What the app before wrote: known of, but not what it says.
        val key = liveKeptKey(c.title.key)
        fb["saved.json"] = Json.parseToJsonElement(fb["saved.json"]!!).jsonObject.let { o -> JsonObject(o - "liveKept") }.toString()
        fb["sync.json"] = Json.parseToJsonElement(fb["sync.json"]!!).jsonObject.let { o -> assertTrue("k|$key" in o["at"]!!.jsonObject); JsonObject(o - "kinds" + ("kits" to JsonObject(o["kits"]!!.jsonObject - key))) }.toString()
        val b2 = Store(db, scope); b2.start().join(); assertTrue(b2.saved.liveKept.isEmpty())
        b2.sync.run(); b2.takeKit()
        assertEquals(c, b2.saved.liveKept[c.title.key]); assertEquals(a.saved.liveKept, b2.saved.liveKept)
        // Read again once: then only what is new.
        val at = b2.sync.state.cursor; assertTrue(at > 0); b2.sync.run(); assertEquals(at, b2.sync.state.cursor)
    }
    /** Extensions' own settings: only what the person changed in a CloudStream extension's screen goes, not what it keeps by itself; a Mihon source's as set. */
    @Test fun extensionSettings() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        val books = Repo("https://k/index.pb", "K", manga = true); val ext = PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga"), jar = "a.jar")
        a.toggleInstall(ext, books).join(); b.toggleInstall(ext, books).join()
        da.prefs["StreamPlay"] = mapOf("show_providers_v1" to "s:[1]", "provider_stats_v3" to "s:{}"); db.prefs["StreamPlay"] = mapOf("show_providers_v1" to "s:[1]", "provider_stats_v3" to "s:{other}")
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        // Nothing of theirs goes before it is changed: what each has stays.
        b.takeKit(); assertEquals("s:{other}", db.prefs["StreamPlay"]!!["provider_stats_v3"])
        // Changed in its screen on one; what changed by itself meanwhile isn't the person's... unless the screen changed it.
        val i = a.saved.installed.first { it.info.internalName == "Kisskh" }
        a.openSettings(i).join(); da.prefs["StreamPlay"] = mapOf("show_providers_v1" to "s:[1,2]", "provider_concurrency" to "i:4", "provider_stats_v3" to "s:{}"); da.onSettingsClosed!!.invoke(i.path); delay(50)
        a.sync.run(); db.running = true; b.sync.run(); b.takeKit()
        // A computer's engine takes them at its next start; until then they show as set.
        assertEquals("s:[1]", db.prefs["StreamPlay"]!!["show_providers_v1"]); assertEquals(mapOf("show_providers_v1" to "s:[1,2]", "provider_concurrency" to "i:4"), db.waiting["StreamPlay"])
        assertEquals("s:{other}", b.platform.extensionPrefs()!!["StreamPlay"]!!["provider_stats_v3"])
        // Not done again at the next sync.
        db.waiting.clear(); b.sync.run(); b.takeKit(); assertTrue(db.waiting.isEmpty())
        // A Mihon source's setting, set on the other through the source.
        val asura = a.sources.first { it.manga == "9" }
        a.setMangaSetting(asura, "quality", JsonPrimitive("high")); a.sync.run(); db.mangaAsked.clear(); b.sync.run(); b.takeKit()
        assertTrue(db.mangaAsked.any { "\"setting\"" in it && "quality" in it && "high" in it })
    }
    /**
     * Aniyomi's anime extensions go as manga's do: its list and the extension, installed by the other device itself;
     * what was watched, whole in StreamLah's own sealed entries (SkyStream Dev can't name its source); a source's own
     * setting, set on the other through it. Where the host doesn't run (Android 6 and 7), kept and not shown.
     */
    @Test fun anime() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server); val (c, dc) = device(server)
        dc.canRead = false
        val shows = Repo("https://y/index.min.json", "Y", manga = true, anime = true)
        val ext = PluginInfo("eu.kanade.tachiyomi.animeextension.all.onsen", "Onsen", "o.apk", tvTypes = listOf("Anime"), anime = true)
        a.toggleInstall(ext, shows).join()
        val onsen = a.sources.first { it.manga == "7" }; assertTrue(onsen.anime)
        val f = Title("Frieren", "/f", onsen.id, "f.jpg", type = "Anime")
        val ep = Episode("Episode 3", null, 3, """{"url":"/f/3","name":"Episode 3","number":3.0}""", null, null, null)
        a.watched(f, ep, 60_000, 1_400_000); a.toggleSaved(f)
        assertNull(a.sync.create()); val code = a.sync.state.code!!
        assertFalse(server.spaces[code]!!.values.any { "frieren" in it.data.toString().lowercase() })
        assertNull(b.sync.join(code)); b.sync.answer(true)?.join(); b.takeKit()
        val got = b.saved.installed.single { it.info.internalName == ext.internalName }
        assertTrue(got.info.anime); assertTrue(got.sources.single().anime)
        val p = b.saved.history.single(); assertEquals("Anime", p.title.type); assertEquals(ep.data, p.data); assertEquals(60_000L, p.positionMs)
        assertTrue(b.isSaved(f)); assertTrue(b.opensHere(f))
        // A setting of the source's own.
        a.setMangaSetting(onsen, "preferred_subLang", JsonPrimitive("fr")); a.sync.run(); db.mangaAsked.clear(); b.sync.run(); b.takeKit()
        assertTrue(db.mangaAsked.any { "\"setting\"" in it && "preferred_subLang" in it && "fr" in it })
        // Where it can't run: neither installed nor shown, and not taken away from the others.
        assertNull(c.sync.join(code)); c.sync.answer(true)?.join(); c.takeKit()
        assertTrue(c.saved.installed.none { it.info.anime }); assertFalse(c.opensHere(f)); assertTrue(c.keepWatching().isEmpty())
        c.sync.run(); a.sync.run(); a.takeKit(); assertTrue(a.saved.installed.any { it.info.anime })
    }
    /** Android 6 and 7 read no manga: what comes of it is left as it is (not installed, not taken away elsewhere), and its titles kept but not shown. */
    @Test fun noManga() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, db) = device(server)
        db.canRead = false
        val books = Repo("https://k/index.pb", "K", manga = true); val ext = PluginInfo("asura", "Asura", "a.apk", tvTypes = listOf("Manga"), jar = "a.jar")
        a.toggleInstall(ext, books).join()
        val m = Title("Overgeared", "/series/overgeared", "asura/Asura Scans", "c.jpg", type = "Manga")
        a.watched(m, Episode("Chapter 3", null, 3, """{"url":"/c/3"}""", null, null, null), 5, 13); a.toggleSaved(m)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        assertTrue(b.saved.installed.none { it.info.internalName == "asura" }); assertTrue(db.mangaAsked.isEmpty())
        assertEquals(listOf(m.key), b.saved.history.map { it.title.key }); assertTrue(b.keepWatching().isEmpty()); assertFalse(b.opensHere(m))
        // Nothing of it goes away from the first.
        b.sync.run(); a.sync.run(); a.takeKit(); assertTrue(a.saved.installed.any { it.info.internalName == "asura" }); assertEquals(listOf(m.key), a.keepWatching().map { it.title.key })
    }
    /** The episode's picture a phone found goes with where it was left: a television that never opened the title's page showed its poster. */
    @Test fun episodePictureSyncs() = runBlocking<Unit> {
        val server = Server(); val code = newCode(); server.answer("https://workers.dev/v1/spaces", mapOf("authorization" to "Bearer $code"), "{}")
        val t = Title("A drama", "https://k/1", "Kisskh/Kisskh Asia", "https://k/p.jpg", type = "TvSeries")
        val (a, da) = device(server); da.clock = 500_000; a.putLooks(t, Store.Looks(1, mapOf((1 to 7) to EpisodeLook(null, "https://tmdb/7.jpg", null))))
        a.watched(t, ep(7), 1000, 5000); assertNull(a.sync.join(code)); a.sync.run()
        val (b, db) = device(server); db.clock = 600_000; assertNull(b.sync.join(code)); b.sync.run()
        val p = b.saved.history.single { it.title.url == t.url }
        assertNull(b.looks(t)); assertEquals("https://tmdb/7.jpg", p.art); assertEquals("https://tmdb/7.jpg", b.watchPictures(p, false, false).first { it != null })
        // The next episode, whose picture nobody has: not the last one's.
        da.clock = 700_000; a.watched(t, ep(8), 1000, 5000); a.sync.run(); db.clock = 710_000; b.sync.run()
        val q = b.saved.history.single { it.title.url == t.url }; assertEquals(8, q.number); assertNotEquals("https://tmdb/7.jpg", b.watchPictures(q, false, false).first { it != null })
    }
    /** Entries as SkyStream Dev writes them. */
    @Test fun skystream() = runBlocking<Unit> {
        val server = Server(); val code = newCode(); server.answer("https://workers.dev/v1/spaces", mapOf("authorization" to "Bearer $code"), "{}")
        fun main(ep: Int, at: Long, vararg more: Pair<String, JsonElement>) = JsonObject(mapOf("title" to JsonPrimitive("A drama"), "url" to JsonPrimitive("https://k/1"), "posterUrl" to JsonPrimitive("p.jpg"), "bannerUrl" to JsonPrimitive("b.jpg"), "description" to JsonPrimitive("Story"), "contentType" to JsonPrimitive("series"), "provider" to JsonPrimitive("cs3:0123456789/Kisskh/Kisskh Asia"), "tmdbId" to JsonPrimitive(77), "imdbId" to JsonNull, "source" to JsonNull, "position" to JsonPrimitive(200_000), "duration" to JsonPrimitive(1_000_000),
            "lastStreamUrl" to JsonPrimitive("https://old"), "lastEpisodeUrl" to JsonPrimitive(token("""{"id":$ep}""")), "season" to JsonPrimitive(1), "episode" to JsonPrimitive(ep), "episodeTitle" to JsonPrimitive("Ep $ep"), "timestamp" to JsonPrimitive(at), "status" to JsonPrimitive("ongoing"), "caughtUp" to JsonPrimitive(false)) + more)
        server.put(code, "h", "https://k/1", 500, main(7, 500)); server.put(code, "h", "EP_" + token("""{"id":6}"""), 400, main(6, 400, "position" to JsonPrimitive(990_000)))
        server.put(code, "h", "https://other/9", 450, main(1, 450, "provider" to JsonPrimitive("cs3:0123456789/Other/Other"), "url" to JsonPrimitive("https://other/9"))); server.put(code, "h", "nuvio:1", 460, main(1, 460, "provider" to JsonPrimitive("nuvio")))
        server.put(code, "b", "https://k/2", 300, buildJsonObject { put("title", "Liked"); put("url", "https://k/2"); put("posterUrl", ""); put("type", "movie"); put("provider", "cs3:0123456789/Kisskh/Kisskh Asia") })
        server.put(code, "p", "main", 600, buildJsonObject { put("id", "main"); put("name", "Sam"); put("avatar", 33); put("createdAt", 0); put("updatedAt", 600) })
        server.put(code, "p", "abc", 610, buildJsonObject { put("id", "abc"); put("name", "Kid"); put("avatar", 40); put("pin", pinHash("abc", "0000")); put("createdAt", 5); put("updatedAt", 610) })
        val (s, d) = device(server); s.setPrefs { it.copy(room = Room.Plum) }; d.clock = 700_000
        s.watched(Title("Mine", "https://k/3", "Kisskh/Kisskh Asia", type = "Movie"), Episode(null, null, null, "m3", null, null, null), 1000, 5000)
        assertNull(s.sync.join(code))
        val p = s.saved.history.first { it.title.url == "https://k/1" }
        assertEquals(listOf<Any?>(7, 1, 200_000L, "Ep 7", "Kisskh/Kisskh Asia", "b.jpg"), listOf(p.number, p.season, p.positionMs, p.episode, p.title.source, p.art)); assertEquals(1f, s.marks(p.title)["1:6"])
        assertEquals(setOf("https://k/1", "https://k/3"), s.saved.history.map { it.title.url }.toSet()); assertEquals(listOf("Liked"), s.saved.library.map { it.name })
        // Its profile's name and picture, with the colours chosen here.
        assertEquals("Sam", s.profile.name); assertEquals(33, s.profile.avatar); assertEquals(Room.Plum, s.prefs.room); assertTrue(s.profiles[1].opens("0000"))
        // What goes back is what SkyStream Dev reads, with what is only its own left as it was, under its own name for the source.
        d.clock = 800_000; s.watched(p.title, ep(8), 111_000, 1_000_000); s.sync.run()
        val o = server.get(code, "h|https://k/1")!!.data!!.jsonObject
        assertEquals("cs3:0123456789/Kisskh/Kisskh Asia", o.text("provider")); assertEquals(77, o["tmdbId"]!!.jsonPrimitive.int); assertEquals("Story", o.text("description")); assertEquals("ongoing", o.text("status")); assertEquals("series", o.text("contentType"))
        assertEquals(token("""{"id":8}"""), o.text("lastEpisodeUrl")); assertEquals(JsonNull, o["lastStreamUrl"]); assertEquals(8, o["episode"]!!.jsonPrimitive.int); assertEquals(800_000L, o["timestamp"]!!.jsonPrimitive.long)
        for (k in listOf("position", "duration", "season", "episode", "timestamp")) assertTrue(Regex("\\d+").matches(o[k].toString()), k)
        assertEquals(111_000, server.get(code, "h|EP_" + token("""{"id":8}"""))!!.data!!.jsonObject["position"]!!.jsonPrimitive.int)
        // Every entry of the main list has the time SkyStream Dev sorts by.
        for (e in server.spaces[code]!!.values.filter { it.kind == "h" && !it.deleted && !it.key.startsWith("EP_") }) assertNotNull(e.data!!.jsonObject["timestamp"])
        // What is another app's alone is left alone.
        assertEquals(460, server.get(code, "h|nuvio:1")!!.at); assertEquals(450, server.get(code, "h|https://other/9")!!.at)
        // A source that comes later brings its titles.
        assertTrue(s.saved.history.none { it.title.url == "https://other/9" })
        // A film seen to the end doesn't come back.
        server.put(code, "h", "https://k/4", 900_000, main(1, 900_000, "url" to JsonPrimitive("https://k/4"), "contentType" to JsonPrimitive("movie"), "position" to JsonPrimitive(990_000))); s.sync.run(); assertTrue(s.saved.history.none { it.title.url == "https://k/4" })
    }
    /** LIVE_SYNC=new starts one on the real server, LIVE_SYNC=<code> joins it. */
    @Test fun real() = runBlocking<Unit> {
        val code = System.getenv("LIVE_SYNC") ?: return@runBlocking
        val desktop = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        class Real(val d: Device) : Platform by d { override suspend fun send(url: String, headers: Map<String, String>, body: String?, method: String?) = desktop.send(url, headers, body, method); override val deviceName get() = "Test"; override fun now() = System.currentTimeMillis() }
        suspend fun one(): Store { val s = Store(Real(Device(desktop, Server())), scope); s.start().join(); s.toggleInstall(PluginInfo("Kisskh", "Kisskh", "u"), list).join(); return s }
        val a = one()
        if (code == "new") { a.watched(t, ep(3), 300_000, 1_000_000); assertNull(a.sync.create()) } else assertNull(a.sync.join(code))
        println("LIVE code ${prettyCode(a.sync.state.code!!)} devices ${a.sync.devices().map { it.name }} history ${a.saved.history.map { it.title.name + " " + it.number }} list ${a.saved.library.map { it.name }} profiles ${a.profiles.map { it.label + " " + it.room }}")
        val b = one(); val pin = b.sync.pin()!!; assertEquals(false, b.sync.checkPin(pin)); assertTrue(a.sync.approve(pin)); assertEquals(true, b.sync.checkPin(pin))
        println("LIVE second history ${b.saved.history.map { it.title.name + " " + it.number }} devices ${b.sync.devices().size}"); b.watched(t, ep(4), 100_000, 1_000_000); b.sync.run(); assertNull(b.sync.error); a.sync.run(); println("LIVE first now ${a.saved.history.map { it.title.name + " " + it.number }}"); assertEquals(4, a.saved.history.first { it.title.url == t.url }.number)
    }
    @Test fun pins() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (tv, _) = device(server); a.sync.create()
        val pin = tv.sync.pin()!!; assertEquals(false, tv.sync.checkPin(pin)); assertTrue(a.sync.approve("123 456")); assertEquals(true, tv.sync.checkPin(pin)); assertEquals(a.sync.state.code, tv.sync.state.code); assertNull(tv.sync.checkPin("999999"))
    }
    /** The device that syncs shows six digits; the new one types them, and has the code. */
    /** A device renamed on one is so on all of them, and says so itself; empty gives back its own; forgotten, its name goes. */
    @Test fun renamed() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        val tv = b.sync.state.device; a.sync.rename(tv, "  Living room TV  "); a.sync.run(); b.sync.run(); b.takeKit()
        assertEquals("Living room TV", b.sync.nameOf(tv, "Android TV")); assertEquals("Android TV", b.sync.nameOf("other", "Android TV"))
        assertEquals("Living room TV", parseBackup(a.backup())!!.saved.prefs.deviceNames[tv])
        a.sync.rename(tv, ""); assertEquals("Android", a.sync.nameOf(tv, "Android"))
        a.sync.rename(tv, "TV"); a.sync.forget(tv); assertTrue(a.prefs.deviceNames.isEmpty())
    }
    /** A name given on one stays when another, which hadn't heard of it yet, changes a setting of its own: it came undone before. */
    @Test fun renameStays() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, db) = device(server)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        val tv = b.sync.state.device; a.sync.rename(tv, "Living room TV"); a.sync.run()
        db.clock += 5000; b.setPrefs { it.copy(autoNext = !it.autoNext) }; b.sync.run(); b.takeKit(); a.sync.run(); a.takeKit()
        assertEquals("Living room TV", a.sync.nameOf(tv, "Android TV")); assertEquals("Living room TV", b.sync.nameOf(tv, "Android TV"))
        assertEquals(b.prefs.autoNext, a.prefs.autoNext)
        db.clock += 5000; b.sync.rename(tv, ""); b.sync.run(); a.sync.run(); a.takeKit(); assertEquals("Android TV", a.sync.nameOf(tv, "Android TV"))
    }
    @Test fun offered() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, _) = device(server); val (c, _) = device(server)
        assertNull(c.sync.offer()); a.sync.create()
        val six = a.sync.offer()!!; assertEquals(6, six.length)
        assertNotNull(b.sync.join("999 999")); assertFalse(b.sync.on)
        assertNull(b.sync.join(six.take(3) + " " + six.drop(3))); assertEquals(a.sync.state.code, b.sync.state.code)
        assertEquals("A code has 6 digits, or 20 letters and digits", c.sync.join("12345"))
    }
    @Test fun sealing() {
        val c = newCode(); assertEquals("héllo", unseal(c, seal(c, "héllo"))); assertNull(unseal(newCode(), seal(c, "x")))
        assertEquals("h", syncKey("h")); assertEquals(32, syncKey("x".repeat(251)).length); assertEquals("""{"a":"中"}""", untoken(token("""{"a":"中"}"""))); assertNull(untoken("https://x")); assertEquals("a" to "https://x/y", split("@a/https://x/y")); assertEquals(MAIN to "https://x", split("https://x"))
        assertEquals("ABCD2345", plainCode("https://skystream-sync.airroom.workers.dev/join#abcd-2345")); assertEquals("a9993e3647", sha1("abc").take(10))
    }

    /**
     * An extension marked NSFW in the profile itself (from before there were spaces, or from another device): outside a space it
     * stays installed, but nothing of it is on Home, in the source picker or searched; inside, it is there. As the owner found:
     * out of the space, CableAV's banner still on Home.
     */
    /**
     * The home screen's Continue widget (Widgets.kt): Keep watching's titles, newest first, at most twelve, each with what its
     * card says; never one of an extension marked NSFW, and nothing at all of a private space (null while it is open: the
     * widget keeps what it had), the profile's own again once it is locked.
     */
    @Test fun homeWidget() = runBlocking<Unit> {
        val (a, _) = device(Server())
        a.toggleInstall(PluginInfo("Cableav", "CableAV", "c", tvTypes = listOf("NSFW")), list).join()
        val kiss = a.saved.installed.first { it.info.internalName == "Kisskh" }.sources.first().id
        val adult = a.saved.installed.first { it.info.internalName == "Cableav" }.sources.first().id
        val ep = Episode("Pilot", 1, 3, "d", null, null, null)
        for (i in 1..14) a.opened(Title("Show $i", "u$i", kiss), ep)
        a.watched(Title("Show 14", "u14", kiss), ep, 600_000, 1_200_000)
        a.opened(Title("Hidden", "h", adult), ep)
        val shelf = a.widgetShelf()!!
        assertEquals(WIDGET_TITLES, shelf.titles.size)
        assertTrue(shelf.titles.none { it.name == "Hidden" }, "An NSFW extension's title on the home screen")
        assertEquals(listOf("Show 14", "Show 13"), shelf.titles.take(2).map { it.name })
        assertEquals(listOf("S1 E3", "10 min left"), shelf.titles[0].lines); assertEquals(.5f, shelf.titles[0].part)
        assertEquals("Keep watching", shelf.words["watching"])
        // A private space: nothing of it, while it is open or after.
        assertTrue(a.openSpace("hunter22", again = true))
        assertNull(a.widgetShelf())
        a.opened(Title("Space show", "s", kiss), ep)
        a.lockSpace(); delay(50)
        assertTrue(a.widgetShelf()!!.titles.none { it.name == "Space show" }); assertEquals("Show 14", a.widgetShelf()!!.titles[0].name)
    }

    /**
     * The TV's home screen (TvRows.kt): Keep watching at first, the other rows once turned on, each TV's own. Nothing to read, of an
     * NSFW extension, a hidden collection, a locked profile or a private space; one caught up has nothing to go on with.
     */
    @Test fun tvHomeScreen() = runBlocking<Unit> {
        val server = Server(); val (a, d) = device(server)
        a.toggleInstall(PluginInfo("Cableav", "CableAV", "c", tvTypes = listOf("NSFW")), list).join()
        val kiss = a.saved.installed.first { it.info.internalName == "Kisskh" }.sources.first().id
        val adult = a.saved.installed.first { it.info.internalName == "Cableav" }.sources.first().id
        fun show(n: String, source: String = kiss, type: String = "AsianDrama") = Title(n, "u-$n", source, poster = "https://p/$n.jpg", type = type)
        val ep = Episode("Pilot", 1, 3, "d", null, null, null)
        a.opened(show("Next up"), ep); a.opened(show("Hidden", adult), ep); a.opened(show("Manga", type = MangaParts.KIND), ep); a.watched(show("Halfway"), ep, 600_000, 1_200_000)
        assertEquals(setOf(TvRow.Watching), a.tvShelf()!!.rows.keys)
        val on = a.tvShelf()!!.rows.getValue(TvRow.Watching)
        assertEquals(listOf("Halfway", "Next up"), on.map { it.title.name }); assertEquals(listOf(false, true), on.map { it.next })
        assertEquals(600_000L to 1_200_000L, on[0].positionMs to on[0].durationMs); assertEquals(1 to 3, on[0].season to on[0].number)
        // The others, turned on.
        a.setPrefs { it.copy(turning = it.turning.copy(tvRows = TvRow.entries.toSet())) }
        a.toggleSaved(show("Saved manga", type = MangaParts.KIND)); a.toggleSaved(show("Saved NSFW", adult)); a.toggleSaved(show("Saved"))
        a.newCollection("Mine", show("In a list")); a.setHidden(a.newCollection("Quiet", show("In a hidden list")), true)
        val now = d.now(); a.airing = mapOf(show("Saved").key to AiringOf(now, listOf(Aired(8, 1, now - 3_600_000, timed = true))))
        val film = Title("Contact", "movie/686", TMDB, type = "Movie"); val anime = Title("Frieren", "154587", ANILIST, type = "Anime")
        a.forYou.fix(Picks(listOf(Suggestion(film, 1.0, emptyList()), Suggestion(film.copy(name = "For adults", url = "movie/1"), .9, emptyList(), adult = true)), emptyList(), emptyMap(), emptyList()) { false }, Picks(listOf(Suggestion(anime, 1.0, emptyList())), emptyList(), emptyMap(), emptyList()) { false })
        val all = a.tvShelf()!!
        fun names(r: TvRow) = all.rows.getValue(r).map { it.title.name }
        assertEquals(listOf("Saved", "In a list"), names(TvRow.Library)); assertEquals(listOf("Contact", "Frieren"), names(TvRow.ForYou))
        assertEquals(listOf("Saved"), names(TvRow.New)); assertEquals("Episode 8", all.rows.getValue(TvRow.New)[0].line)
        // A suggestion pressed there is found again, though it is in no list.
        a.giveTvHome(all); assertNull(a.followed(film.key)); assertEquals(film, a.onTvHome(film.key)); assertNull(a.onTvHome("nothing"))
        // Each TV's own: not sent to the others, nor taken from a phone's backup.
        assertFalse("tvRows" in personal(a.prefs)); assertFalse("tvRows" in own(a.prefs))
        assertEquals(TvRow.entries.toSet(), Prefs().takenOn(a.prefs, same = false).turning.tvRows); assertEquals(setOf(TvRow.Watching), Prefs().takenOn(a.prefs, same = true).turning.tvRows)
        // A private space: it keeps what it had. A locked profile: emptied.
        assertTrue(a.openSpace("hunter22", again = true)); assertNull(a.tvShelf()); a.lockSpace(); delay(50)
        a.saveProfile(a.profile, "Me", 5, Room.Pink, Accent.Pink, "1234", true)
        assertEquals(TvRow.entries.toSet(), a.tvShelf()!!.rows.keys); assertTrue(a.tvShelf()!!.rows.values.all { it.isEmpty() })
    }

    @Test fun nsfwOnlyInsideASpace() = runBlocking<Unit> {
        val (a, _) = device(Server())
        a.toggleInstall(PluginInfo("Cableav", "CableAV", "c", tvTypes = listOf("NSFW")), list).join()
        assertEquals(listOf("Kisskh", "Cableav"), a.saved.installed.map { it.info.internalName })
        assertTrue(a.sources.none { it.id.startsWith("Cableav/") }); assertTrue(a.homeSources.none { it.id.startsWith("Cableav/") })
        assertTrue(a.homeSources.any { it.id.startsWith("Kisskh/") })
        assertTrue(a.openSpace("hunter22", again = true))
        assertTrue(a.adultSources.isEmpty())
        a.moveIn(a.outsideExtensions.filter { it.info.forAdults }); delay(50)
        assertTrue(a.homeSources.any { it.id.startsWith("Cableav/") })
        // Its rows lead Explore in the space: it alone, not the space's others.
        assertEquals(listOf("Cableav"), a.adultSources.map { it.plugin }.distinct())
        a.lockSpace(); delay(50)
        assertTrue(a.adultSources.isEmpty())
        assertTrue(a.homeSources.none { it.id.startsWith("Cableav/") }); assertTrue(a.current?.id?.startsWith("Kisskh/") == true)
        // Installed in the profile again: kept there through a space opened and locked, and still not shown.
        a.toggleInstall(PluginInfo("Cableav", "CableAV", "c", tvTypes = listOf("NSFW")), list).join()
        assertTrue(a.openSpace("hunter22")); assertTrue(a.adult)
        a.lockSpace(); delay(50)
        assertTrue(a.homeSources.none { it.id.startsWith("Cableav/") }); assertEquals(2, a.saved.installed.size)
        // A link to install it, followed outside a space: the others it names are installed, not it.
        val (c, _) = device(Server(), install = false)
        c.accept(parseLink("streamlah://install?repo=https%3A%2F%2Fx%2Frepo.json&plugin=all")!!).join()
        assertEquals(listOf("Dramas"), c.saved.installed.map { it.info.internalName })
        c.accept(parseLink("streamlah://install?repo=https%3A%2F%2Fx%2Frepo.json&plugin=Cableav")!!).join()
        assertEquals("CableAV is NSFW, so it isn't installed here", c.notice); assertEquals(1, c.saved.installed.size)
        assertTrue(c.openSpace("hunter22", again = true))
        c.accept(parseLink("streamlah://install?repo=https%3A%2F%2Fx%2Frepo.json&plugin=Cableav")!!).join()
        assertEquals(listOf("Cableav"), c.saved.installed.map { it.info.internalName })
    }

    /**
     * A private space: made by its password typed twice, opened by it alone; inside, its own extensions and My list, and nothing
     * of it in the saved file, nor sent as itself (sync waits while it is open). Locked, the profile's own come back; it goes to the
     * other devices sealed, and opens there with the same password. One left empty goes; a backup without a password has none.
     */
    /** A space opened while a sync turn is under way (Cruezxsp): what it brings is the profile's, never the space's, and isn't lost from the profile. */
    @Test fun spaceWhileSyncing() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        val other = Title("A drama of theirs", "https://k/8", "Kisskh/Kisskh Asia", poster = "p.jpg", type = "AsianDrama")
        a.toggleSaved(other); da.clock += 5000; a.sync.run()
        db.sendWait = 300; db.clock += 5000
        val turn = launch { b.sync.run() }
        withTimeout(5000) { while (!b.sync.busy) delay(5) }
        assertTrue(b.openSpace("hunter22", again = true)); assertNotNull(b.space)
        turn.join(); delay(50)
        assertTrue(b.saved.library.none { it.key == other.key }, "the profile's title went into the space")
        b.lockSpace(); delay(50)
        assertTrue(b.saved.library.any { it.key == other.key }, "the profile's title was lost")
    }
    /** Shadow Monarch, 1.5.1 on Android: away and back, the space's password opened nothing. Sync's call hung, and opening waited for it. */
    @Test fun spaceOpensWhileSyncHangs() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, db) = device(server)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        assertTrue(b.openSpace("hunter22", again = true)); b.toggleSaved(Title("One", "https://k/1", "Kisskh/Kisskh Asia", type = "AsianDrama")); b.lockSpace()
        db.clock += 5000; db.dead = CompletableDeferred(); db.hung = 0
        val turn = launch { b.sync.run() }
        withTimeout(5000) { while (db.hung == 0) delay(5) }
        assertTrue(withTimeout(5000) { b.openSpace("hunter22") }); assertEquals(1, b.saved.library.size)
        withTimeout(1000) { turn.join() }; assertNull(b.sync.error)
        db.dead!!.complete(Unit); db.dead = null; b.lockSpace(); assertFalse(b.spaceComing)
        // Sync goes on as before.
        val other = Title("Later", "https://k/8", "Kisskh/Kisskh Asia", type = "AsianDrama")
        db.clock += 5000; a.toggleSaved(other); a.sync.run(); b.sync.run(); assertTrue(b.saved.library.any { it.key == other.key })
    }
    /** The same while it still locks, asking what the others did: it opens again with all it had, and nothing either device did is lost. */
    @Test fun spaceOpensWhileItLocks() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        fun later(ms: Long) { da.clock += ms; db.clock = da.clock }
        fun title(n: Int) = Title("T$n", "https://k/$n", "Kisskh/Kisskh Asia", type = "AsianDrama")
        assertTrue(a.openSpace("hunter22", again = true)); a.toggleSaved(title(1)); a.lockSpace()
        later(5000); a.sync.run(); b.sync.run(); b.takeKit()
        // Open on both; the other adds one and locks, then this one, with one of its own, on a dead connection.
        assertTrue(a.openSpace("hunter22")); assertTrue(b.openSpace("hunter22"))
        a.toggleSaved(title(2)); later(5000); a.lockSpace(); later(5000); a.sync.run()
        b.toggleSaved(title(3)); later(5000)
        suspend fun lockingDead() = CompletableDeferred<Unit>().let { d -> db.dead = d; db.hung = 0; val l = launch { b.lockSpace() }; withTimeout(5000) { while (db.hung == 0) delay(5) }; l to d }
        val (locking, dead) = lockingDead()
        // The app come back to doesn't call the lock off halfway.
        locking.cancel()
        assertTrue(withTimeout(5000) { b.openSpace("hunter22") }); assertEquals(setOf("T1", "T3"), b.saved.library.map { it.name }.toSet())
        dead.complete(Unit); db.dead = null
        b.toggleSaved(title(4)); later(5000); b.lockSpace()
        val all = setOf("T1", "T2", "T3", "T4")
        assertTrue(b.openSpace("hunter22")); assertEquals(all, b.saved.library.map { it.name }.toSet())
        // Asked for and called off: sync is told all the same, once it answers.
        b.toggleSaved(title(5)); later(5000); val (again, dead2) = lockingDead()
        val asked = launch { b.openSpace("hunter22") }; delay(700); asked.cancelAndJoin(); assertNull(b.space)
        dead2.complete(Unit); db.dead = null; again.join(); delay(300); assertFalse(b.spaceComing); assertFalse(b.spaceGoing)
        later(5000); b.sync.run(); a.sync.run(); a.takeKit()
        assertTrue(a.openSpace("hunter22")); assertEquals(all + "T5", a.saved.library.map { it.name }.toSet())
    }
    /** Nor does an extension the others have, stuck on its way, hold it shut; it comes once the space is locked. */
    @Test fun spaceOpensWhileAnExtensionHangs() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
        for (d in listOf(da, db)) { d.pages["https://z/repo.json"] = """{"name":"Z","pluginLists":["https://z/p.json"]}"""; d.pages["https://z/p.json"] = """[{"internalName":"P1","name":"P1","url":"u1","version":1}]""" }
        assertTrue(a.addRepo("https://z/repo.json").await()); val repo = a.saved.repos.single(); a.toggleInstall(repo.plugins.single(), repo).join()
        assertNull(a.sync.create()); db.downloadWait = 60_000; assertNull(b.sync.join(a.sync.state.code!!))
        val taking = launch(Dispatchers.Default) { b.takeKit() }
        withTimeout(5000) { while (db.downloading.get() == 0) delay(5) }
        assertTrue(withTimeout(5000) { b.openSpace("hunter22", again = true) }); withTimeout(1000) { taking.join() }
        db.downloadWait = 0; assertTrue(b.saved.installed.isEmpty()); b.lockSpace(); b.takeKit(); assertEquals(1, b.saved.installed.size)
    }
    /** Locked, a space keeps its own and never the profile's (Cruezxsp, one device): its file was sealed again with the profile's lists and extensions as they came back. */
    @Test fun spaceKeepsItsOwnWhenLocked() = runBlocking<Unit> {
        val (a, da) = device(Server())
        val mine = Title("The profile's own", "https://k/7", "Kisskh/Kisskh Asia", poster = "p.jpg", type = "AsianDrama")
        val secret = Title("A secret show", "https://k/9", "Kisskh/Kisskh Asia", poster = "p.jpg", type = "AsianDrama")
        a.toggleSaved(mine)
        assertTrue(a.openSpace("hunter22", again = true)); a.toggleSaved(secret); delay(50)
        val key = a.space!!.key; val id = a.space!!.file.id
        val sealed = ArrayList<String>()
        da.onWrite = { name, text -> if (name == spaceFileName(id)) sealed += text }
        repeat(30) {
            a.lockSpace(); assertTrue(a.saved.library.any { it.key == mine.key })
            assertTrue(a.openSpace("hunter22")); delay(5)
        }
        a.lockSpace(); delay(100)
        for (text in sealed) { val d = spaceOf(text)!!.open(key)!!; assertTrue(d.shelf.library.none { it.key == mine.key }, "the profile's title was sealed into the space") }
        assertTrue(a.openSpace("hunter22")); assertEquals(listOf(secret.key), a.saved.library.map { it.key })
    }
    /** A private space has its own websites: the profile's aren't shown in it, and one added in it isn't shown, saved, synced or backed
     *  up outside it; media servers stay the same in both. Sealed into it, it goes to the other device and opens there with the space. */
    @Test fun spaceHasItsOwnWebsites() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, _) = device(server)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        fun site(id: String, host: String) = MediaServer(id, ServerKind.Website, host, "https://$host/", site = SiteMap(search = "https://$host/?s={q}", works = true))
        val jelly = MediaServer("jf", ServerKind.Jellyfin, "Home server", "http://192.168.1.5:8096")
        a.keepServer(site("site-out", "outside.example"), null); a.keepServer(jelly, null); delay(50)
        assertTrue(a.openSpace("hunter22", again = true))
        assertEquals(listOf("jf"), a.saved.servers.map { it.id }, "the profile's website was shown in the space")
        a.keepServer(site("site-in", "secretsite.example"), null); delay(100)
        assertEquals(setOf("jf", "site-in"), a.saved.servers.map { it.id }.toSet())
        assertFalse("secretsite" in da.files["saved.json"].orEmpty()); assertTrue("outside.example" in da.files["saved.json"].orEmpty())
        assertFalse(da.files.values.any { "secretsite" in it })
        da.clock += 5000; a.sync.run()
        assertFalse(server.spaces.values.single().values.any { "secretsite" in it.data.toString() || it.key == serverKey("site-in") })
        a.lockSpace(); delay(50)
        assertEquals(setOf("jf", "site-out"), a.saved.servers.map { it.id }.toSet())
        assertFalse(da.files.values.any { "secretsite" in it }); assertFalse("secretsite" in plainBackup(a.backup())!!); assertFalse("secretsite" in plainBackup(a.backup("pw"), "pw")!!)
        // Kept in it, even with nothing else there; on the other device too.
        assertTrue(a.openSpace("hunter22")); assertEquals(setOf("jf", "site-in"), a.saved.servers.map { it.id }.toSet()); a.lockSpace()
        da.clock += 5000; a.sync.run(); b.sync.run(); b.takeKit()
        assertTrue(b.saved.servers.none { it.id == "site-in" }); assertTrue(b.saved.servers.any { it.id == "site-out" })
        assertTrue(b.openSpace("hunter22")); assertTrue(b.saved.servers.any { it.id == "site-in" }); assertTrue(b.saved.servers.none { it.id == "site-out" }); b.lockSpace()
    }
    /** The profile's Completed and bookmarks aren't shown in its private space (Discord: Cruezxsp), and unmarking there takes nothing from them; locked, they are all there. */
    /** NSFW titles moved into the space from inside it (Shadow Monarch) go from the profile on the other device too, and are in the space there. */
    @Test fun nsfwMovedInOnBoth() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        a.toggleInstall(PluginInfo("Kisskh", "Kisskh", "u", tvTypes = listOf("NSFW")), list).join()
        val other = Title("Kept", "/kept", "m/Other", type = MangaParts.KIND)
        a.toggleSaved(t); a.toggleSaved(other); a.newCollection("Mine", t)
        a.sync.run(); b.sync.run(); b.takeKit(); delay(50)
        assertEquals(setOf("A drama", "Kept"), b.saved.library.map { it.name }.toSet())
        da.clock += 5000; db.clock += 5000
        assertTrue(a.openSpace("hunter22", again = true))
        a.bringNsfwIn(); delay(50)
        assertEquals(listOf("A drama"), a.saved.library.map { it.name })
        a.lockSpace(); delay(50)
        assertEquals(listOf("Kept"), a.saved.library.map { it.name })
        a.sync.run(); b.sync.run(); b.takeKit(); delay(50)
        assertEquals(listOf("Kept"), b.saved.library.map { it.name }); assertTrue(b.saved.collections.all { it.items.isEmpty() })
        // Nor back here with the next turn.
        a.sync.run(); assertEquals(listOf("Kept"), a.saved.library.map { it.name })
        assertTrue(b.openSpace("hunter22")); delay(50)
        assertEquals(listOf("A drama"), b.saved.library.map { it.name })
        b.lockSpace()
    }
    /** A private space has bookmarks of its own (Lims, Discord; the owner): sealed with it, synced and backed up in it, and a title's go in and out with it. */
    @Test fun spaceBookmarks() {
        val one = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        try { runBlocking<Unit>(one) {
            val server = Server(); val (a, da) = device(server, install = false); val (b, db) = device(server, install = false)
            assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
            fun later() { da.clock += 5000; db.clock = da.clock }
            suspend fun turn(from: Store, to: Store) { later(); from.sync.run(); to.sync.run(); to.takeKit(); delay(50) }
            val comic = Title("A secret comic", "/secret", "m/Other", type = MangaParts.KIND); val other = Title("Kept", "/kept", "m/Other", type = MangaParts.KIND)
            val novel = Title("A secret novel", "/words", "n/Other", type = NovelParts.KIND)
            a.toggleSaved(comic); a.toggleSaved(other)
            a.toggleBookmark(Bookmark(comic, "c1", "Chapter 1", null, 1, page = 3)); a.noteBookmark(a.bookmarks(comic).single().first, "here")
            a.toggleBookmark(Bookmark(other, "k1", "Chapter 1", null, 1, page = 1))
            turn(a, b); assertEquals(2, b.bookmarks().size)
            // Moved in: its bookmark with it, gone outside on both; the other's isn't shown inside.
            assertTrue(a.openSpace("hunter22", again = true)); a.bringIn(listOf(comic))
            assertEquals(listOf("here"), a.bookmarks().map { it.second.note }); assertEquals(listOf("Kept"), a.saved.bookmarks.values.map { it.title.name })
            // Made in it: kept, highlighted, recoloured, noted, taken away.
            assertTrue(a.toggleBookmark(Bookmark(comic, "c2", "Chapter 2", null, 2, page = 5))); assertTrue(a.toggleBookmark(Bookmark(comic, "c3", "Chapter 3", null, 3)))
            assertFalse(a.toggleBookmark(Bookmark(comic, "c3", "Chapter 3", null, 3)))
            val h = a.highlight(Bookmark(novel, "n1", "Chapter 1", null, 1, page = 2, words = "so soon", mark = MarkedWords(2, 2, 7)))
            a.recolour(listOf(h), Pen.entries.last()); assertEquals(Pen.entries.last(), a.bookmarked[h]!!.mark!!.pen)
            assertTrue(LibraryOnly.Bookmarked in libraryFilters(a))
            assertEquals(3, a.bookmarks().size); assertEquals(1, a.saved.bookmarks.size)
            a.lockSpace(); delay(50); assertEquals(listOf("Kept"), a.bookmarks().map { it.second.title.name })
            turn(a, b); assertEquals(listOf("Kept"), b.bookmarks().map { it.second.title.name })
            // On the other device, in the space there; open on both, what each did is kept.
            assertTrue(b.openSpace("hunter22")); assertEquals(3, b.bookmarks().size); assertTrue(a.openSpace("hunter22"))
            a.toggleBookmark(Bookmark(comic, "c4", "Chapter 4", null, 4)); a.removeBookmark(h); later(); a.lockSpace(); later(); a.sync.run()
            b.toggleBookmark(Bookmark(comic, "c5", "Chapter 5", null, 5)); later(); b.lockSpace(); turn(b, a)
            assertTrue(a.openSpace("hunter22")); assertEquals(setOf(1, 2, 4, 5), a.bookmarks().map { it.second.number }.toSet()); a.lockSpace(); delay(50)
            // Moved to another source inside it: those it has the chapters of go along, and undone they are back.
            assertTrue(a.openSpace("hunter22")); val there = Title("A secret comic", "/there", "m/Third", type = MangaParts.KIND); val before = a.bookmarks().toMap()
            val page = Details(there, null, null, emptyList(), null, null, (1..4).map { Episode("Chapter $it", null, it, "t$it", null, null, null) }, emptyList())
            val m = a.move(listOf(a.planMove(comic, there, page, null)))!!
            assertEquals(setOf(1, 2, 4), a.bookmarks(there).map { it.second.number }.toSet()); assertEquals(listOf(5), a.bookmarks(comic).map { it.second.number })
            a.undoMove(m); assertEquals(before, a.bookmarks().toMap()); assertEquals(1, a.saved.bookmarks.size); a.lockSpace(); delay(50)
            // In a backup, sealed.
            val (c, _) = device(Server(), install = false); c.restore(c.planRestore(a.backup())!!, true); delay(50)
            assertEquals(listOf("Kept"), c.bookmarks().map { it.second.title.name }); assertTrue(c.openSpace("hunter22")); assertEquals(4, c.bookmarks().size); c.lockSpace()
            // Moved out: they are the profile's again, here and there.
            assertTrue(a.openSpace("hunter22")); a.bringOut(listOf(comic)).join(); assertTrue(a.bookmarks().isEmpty()); a.lockSpace(); delay(50)
            assertEquals(5, a.bookmarks().size); assertEquals("here", a.bookmarks(comic).single { it.second.number == 1 }.second.note)
            turn(a, b); assertEquals(5, b.bookmarks().size)
        } } finally { one.close() }
    }
    /** A chapter's start kept on both sides, once as a backup says it: there once, the one with a note. */
    @Test fun joinedBookmarksOnce() {
        val t = Title("T", "/t", "m/S", type = MangaParts.KIND)
        fun at(data: String, note: String = "") = Bookmark(t, data, note = note, changed = 1)
        val raw = "{\"url\":\"/c/1\",\"scanlator\":null}"; val own = "{\"url\":\"/c/1\",\"scanlator\":null,\"date\":5}"
        assertEquals(setOf("own"), joinedBookmarks(mapOf("raw" to at(raw)), mapOf("own" to at(own))).keys)
        assertEquals(setOf("raw"), joinedBookmarks(mapOf("raw" to at(raw, "mine")), mapOf("own" to at(own))).keys)
        assertEquals(setOf("raw", "own"), joinedBookmarks(mapOf("raw" to at(raw).copy(page = 4)), mapOf("own" to at(own))).keys)
    }
    @Test fun spaceHidesCompleted() = runBlocking<Unit> {
        val (a, _) = device(Server())
        val film = Title("Dune: Part Two", "d", "P/S", type = "Movie")
        a.setFilmWatched(film, "m1", true)
        assertEquals(true, a.toggleBookmark(Bookmark(film, "m1", film.name, null, null, ms = 60_000)))
        assertEquals(1, a.completed().size); assertEquals(1, a.bookmarks().size)
        assertTrue(a.openSpace("hunter22", again = true))
        assertTrue(a.completed().isEmpty()); assertNull(a.done(film)); assertFalse(a.filmWatched(film))
        assertTrue(a.bookmarks().isEmpty()); assertTrue(a.bookmarks(film).isEmpty())
        a.setFilmWatched(film, "m1", false); delay(20)
        a.lockSpace(); delay(50)
        assertEquals(listOf("Dune: Part Two"), a.completed().map { it.title.name }); assertEquals(1, a.bookmarks().size)
    }
    @Test fun privateSpace() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        val secret = Title("A secret show", "https://k/9", "Kisskh/Kisskh Asia", poster = "p.jpg", type = "AsianDrama")
        // Typed once, a password that opens nothing asks again; too short, it makes nothing.
        assertFalse(a.openSpace("hunter22")); assertNull(a.space)
        assertFalse(a.openSpace("short", again = true)); assertNull(a.space)
        assertTrue(a.openSpace("hunter22", again = true)); assertTrue(a.adult); assertTrue(a.trackers.hushed())
        // Its own extensions: none yet, the profile's Kisskh waits outside.
        assertTrue(a.saved.installed.isEmpty())
        a.toggleInstall(PluginInfo("Kisskh", "Kisskh", "u"), list).join(); a.toggleSaved(secret)
        delay(50)
        assertFalse("A secret show" in da.files["saved.json"].orEmpty()); assertTrue(da.files["saved.json"].orEmpty().contains("Kisskh"))
        val file = da.files.entries.single { it.key.startsWith("space-") }
        assertFalse("A secret show" in file.value)
        // Sync waits while it is open.
        da.clock += 5000; a.sync.run()
        assertTrue(server.spaces.values.single().values.none { it.key.startsWith("SLV|") })
        a.lockSpace(); delay(50)
        assertNull(a.space); assertFalse(a.adult); assertFalse(a.trackers.hushed())
        assertTrue(a.saved.library.none { it.key == secret.key }); assertEquals(listOf("Kisskh"), a.saved.installed.map { it.info.internalName })
        assertFalse("A secret show" in da.files.values.joinToString())
        // To the other device, sealed; opened there with its password only.
        da.clock += 5000; a.sync.run(); b.sync.run()
        assertTrue(server.spaces.values.single().values.any { it.key.startsWith("SLV|") })
        assertFalse(server.spaces.values.single().values.any { "A secret show" in it.data.toString() })
        b.takeKit()
        assertTrue(db.files.keys.any { it.startsWith("space-") })
        assertFalse(b.openSpace("wrong-one")); assertNull(b.space)
        assertTrue(b.openSpace("hunter22")); assertTrue(b.saved.library.any { it.key == secret.key })
        b.lockSpace()
        // One that holds nothing goes when it locks.
        val before = da.files.count { it.key.startsWith("space-") && it.value.isNotEmpty() }
        assertTrue(a.openSpace("another1", again = true)); a.lockSpace()
        assertEquals(before, da.files.count { it.key.startsWith("space-") && it.value.isNotEmpty() })
        // Every backup has it, sealed: with a password or without, nothing of what is in it can be read there.
        plainBackup(a.backup())!!.let { assertTrue("space-" in it); assertFalse("A secret show" in it) }; assertTrue(plainBackup(a.backup("pw"), "pw")!!.contains("space-"))
        // Switching profiles, or going back to choose one, locks it.
        assertTrue(a.openSpace("hunter22")); a.askAgain(); delay(50); assertNull(a.space)
        // Opened by searching for its password, once that is its way: not before, nor by another word; and the way stays when it locks.
        assertFalse(a.openSpaceBySearch("hunter22"))
        assertTrue(a.openSpace("hunter22")); a.setSpace(way = SpaceWay.Search); a.lockSpace()
        assertEquals(SpaceWay.Search, a.spaceWay)
        assertFalse(a.openSpaceBySearch("frieren")); assertNull(a.space)
        assertTrue(a.openSpaceBySearch("hunter22")); assertNotNull(a.space); a.lockSpace()
        // One with nothing in it yet, but its way in chosen: kept, and opened by that way.
        assertTrue(b.openSpace("emptyone", again = true)); b.setSpace(way = SpaceWay.Search); b.lockSpace()
        assertTrue(b.openSpaceBySearch("emptyone")); b.lockSpace()
        // Pausing what plays when the app is left: on at first, and kept turned off once turned off (in its sealed file).
        assertTrue(b.openSpace("emptyone")); assertTrue(b.pausesAway); b.setSpace(pauseAway = false); b.lockSpace(); assertFalse(b.pausesAway)
        assertTrue(b.openSpace("emptyone")); assertFalse(b.pausesAway); b.lockSpace()
    }
    /** A private space's own speed and Secure DNS (Du5ht): over the profile's while it is open, sealed in it, on every device and in backups; outside, nothing of it. */
    @Test fun spaceOwnSettings() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        val film = Title("A film", "https://k/1", "Some source", type = "Movie")
        a.setPrefs { it.copy(speeds = Speeds(films = 2f), dns = Resolver.Quad9) }
        // It starts at 1x, whatever the speed outside, and with the DNS of outside.
        assertTrue(a.openSpace("hunter22", again = true))
        assertEquals(1f, a.startSpeed(film)); assertEquals(Resolver.Quad9, a.netPrefs.dns)
        a.setSpace(own = SpaceOwn(1.25f, Resolver.Custom, "https://dns.example/dns-query"))
        assertEquals(1.25f, a.startSpeed(film)); assertEquals(Resolver.Custom to "https://dns.example/dns-query", a.netPrefs.let { it.dns to it.dnsUrl })
        // Neither is among the profile's settings, open or locked.
        assertEquals(2f, a.prefs.speeds.films); assertEquals(Resolver.Quad9, a.prefs.dns); assertFalse("dns.example" in personal(a.prefs))
        a.lockSpace()
        assertEquals(2f, a.startSpeed(film)); assertEquals(Resolver.Quad9, a.netPrefs.dns)
        assertTrue(a.openSpace("hunter22")); assertEquals(1.25f, a.startSpeed(film)); assertEquals(Resolver.Custom, a.netPrefs.dns); a.lockSpace()
        // On the other device, and out of a backup.
        da.clock += 5000; db.clock = da.clock; a.sync.run(); b.sync.run(); b.takeKit()
        assertEquals(Resolver.Off, b.netPrefs.dns)
        assertTrue(b.openSpace("hunter22")); assertEquals(1.25f, b.startSpeed(film)); assertEquals(Resolver.Custom, b.netPrefs.dns); b.lockSpace(); assertEquals(Resolver.Off, b.netPrefs.dns)
        val (c, dc) = device(server, install = false); dc.strict = true
        val text = plainBackup(a.backup())!!; assertFalse("dns.example" in text)
        c.restore(c.planRestore(text)!!, true); assertTrue(c.openSpace("hunter22")); assertEquals(1.25f, c.startSpeed(film)); assertEquals(Resolver.Custom, c.netPrefs.dns); c.lockSpace()
        // Open on two: the speed changed on one and the DNS on the other are both kept.
        val base = SpaceData(own = SpaceOwn(1f)); val m = base.copy(own = SpaceOwn(1.5f)).mergedWith(base, base.copy(own = SpaceOwn(1f, Resolver.Google)))
        assertEquals(SpaceOwn(1.5f, Resolver.Google), m.own)
    }
    /** Each type of video starts at its own speed, 1x until one is chosen; a speed from before, one for all, is each type's; an older app's too. */
    @Test fun speedByType() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, _) = device(server)
        assertEquals(Speeds(1f, 1f, 1f), Prefs().speeds)
        val film = Title("A film", "https://k/1", "Some source", type = "Movie"); val anime = Title("An anime", "https://k/2", "Some source", type = "Anime")
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        da.clock += 1000; a.setPrefs { it.withSpeed(Media.Films, 1.5f) }
        assertEquals(1.5f, a.startSpeed(film)); assertEquals(1f, a.startSpeed(anime)); assertEquals(1f, a.prefs.listenSpeed)
        assertEquals(1f, a.startSpeed(Title("Channel", "c", LIVE)))
        a.sync.run(); b.sync.run(); b.takeKit(); assertEquals(Speeds(films = 1.5f), b.prefs.speeds)
        assertEquals(Speeds(films = 1.5f), parseBackup(a.backup())!!.saved.prefs.speeds)
        // Saved, synced or shared by an app from before.
        assertEquals(Speeds(1.75f, 1.75f, 1.75f), Json.decodeFromString(Prefs.serializer(), """{"speed":1.75}""").speeds)
        assertEquals(Speeds(2f, 2f, 2f), withOwn(Prefs(), """{"speed":2.0}""").speeds)
        assertEquals(Speeds(films = 1.5f), withOwn(Prefs(speeds = Speeds(films = 1.5f)), """{"audio":"Hindi"}""").speeds)
        assertEquals(Speeds(1.5f, 1.5f, 1.5f), withSetup(Prefs(), mapOf("playing" to Json.parseToJsonElement("""{"speed":1.5}""").jsonObject)).speeds)
    }
    /**
     * A space open on two devices at once (the owner: a way of opening chosen on the phone came back as it was from a Mac that
     * had it open): the one locked last puts its own together with what the other sealed meanwhile, not over it.
     */
    @Test fun spaceOpenOnTwo() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        // The two devices' clocks go on together, as real ones set from the network do.
        fun later(ms: Long) { da.clock += ms; db.clock = da.clock }
        val first = Title("First", "https://k/1", "Kisskh/Kisskh Asia", type = "AsianDrama")
        val phone = Title("From the phone", "https://k/2", "Kisskh/Kisskh Asia", type = "AsianDrama")
        val mac = Title("From the Mac", "https://k/3", "Kisskh/Kisskh Asia", type = "AsianDrama")
        assertTrue(a.openSpace("hunter22", again = true)); a.toggleSaved(first); a.lockSpace()
        later(5000); a.sync.run(); b.sync.run(); b.takeKit()
        // Open on both: the phone (a) changes how it opens, adds one and takes the first away, and locks first.
        assertTrue(b.openSpace("hunter22")); assertTrue(a.openSpace("hunter22"))
        a.setSpace(way = SpaceWay.Version); a.toggleSaved(phone); a.toggleSaved(first); later(5000); a.lockSpace()
        later(5000); a.sync.run(); b.sync.run(); b.takeKit()
        // The Mac (b), open all along, adds its own and locks later.
        assertNotNull(b.space); b.toggleSaved(mac); later(60_000); b.lockSpace()
        assertEquals(SpaceWay.Version, b.spaceWay)
        assertTrue(b.openSpace("hunter22")); assertEquals(setOf(phone.key, mac.key), b.saved.library.map { it.key }.toSet()); b.lockSpace()
        // And back on the phone, all of it.
        later(5000); b.sync.run(); a.sync.run(); a.takeKit()
        assertEquals(SpaceWay.Version, a.spaceWay)
        assertTrue(a.openSpace("hunter22")); assertEquals(setOf(phone.key, mac.key), a.saved.library.map { it.key }.toSet()); a.lockSpace()
        // A password changed on one while the other had it open stays changed: the old one doesn't come back with the other's copy.
        assertTrue(b.openSpace("hunter22")); assertTrue(a.openSpace("hunter22")); a.respace("newpass99"); later(5000); a.lockSpace()
        later(5000); a.sync.run(); later(60_000); b.lockSpace()
        assertFalse(b.openSpace("hunter22")); assertTrue(b.openSpace("newpass99")); assertEquals(setOf(phone.key, mac.key), b.saved.library.map { it.key }.toSet()); b.lockSpace()
    }
    @Test fun spaceMergeByItem() {
        // Added on each, taken away on one, changed on both (this device's wins), changed there and taken away here (theirs stays).
        val base = listOf("a" to 1, "b" to 1, "c" to 1, "d" to 1)
        val mine = listOf("e" to 1, "a" to 2, "b" to 1, "c" to 2)
        val theirs = listOf("f" to 1, "a" to 3, "c" to 1, "d" to 2)
        assertEquals(listOf("f" to 1, "d" to 2, "e" to 1, "a" to 2, "c" to 2), mergedList(base, mine, theirs, { it.first }))
        assertEquals(SpaceWay.Search, merged(SpaceWay.Hold, SpaceWay.Hold, SpaceWay.Search))
        assertEquals(SpaceWay.Version, merged(SpaceWay.Hold, SpaceWay.Version, SpaceWay.Search))
        assertEquals(mapOf("x" to 2, "z" to 1), mergedMap(mapOf("x" to 1, "y" to 1), mapOf("x" to 2), mapOf("x" to 1, "y" to 1, "z" to 1)))
    }
    /** A private space's PIN: this device's alone (never synced nor in a backup, in its secret store), four digits opening it with
     *  Use PIN; five wrong forget it, a changed password drops it, and a profile with none is told the same as one with. */
    @Test fun spacePin() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        val secret = Title("A secret show", "https://k/9", "Kisskh/Kisskh Asia", poster = "p.jpg", type = "AsianDrama")
        // No space, no PIN: wrong, and after five, the same as where there is one.
        repeat(SPACE_PIN_TRIES - 1) { assertEquals(PinOpened.Wrong, a.openSpaceByPin("1234")) }
        assertEquals(PinOpened.Forgotten, a.openSpaceByPin("1234")); assertNull(a.space)
        assertTrue(a.openSpace("hunter22", again = true)); a.toggleSaved(secret)
        a.setSpacePin("1234"); delay(50)
        val id = a.space!!.file.id
        assertEquals(setOf(id), a.spacePinIds)
        a.lockSpace(); delay(50)
        // In its secret store, sealed: not in its files, nor what syncs, nor a backup.
        val pins = da.secrets[spacePinSecret(a.saved.profile)]!!
        assertFalse("1234" in pins)
        assertTrue(da.files.values.none { "space-pins" in it || pins in it })
        da.clock += 5000; a.sync.run()
        assertTrue(server.spaces.values.single().values.none { pins in it.data.toString() })
        assertFalse(pins in plainBackup(a.backup())!!); assertFalse(pins in plainBackup(a.backup("pw"), "pw")!!)
        // A wrong one, then the right one: opened, its own inside.
        assertEquals(PinOpened.Wrong, a.openSpaceByPin("0000")); assertNull(a.space)
        assertEquals(PinOpened.Opened, a.openSpaceByPin("1234")); assertTrue(a.saved.library.any { it.key == secret.key })
        a.lockSpace(); delay(50)
        // The other device has the space, not the PIN.
        b.sync.run(); b.takeKit()
        assertEquals(PinOpened.Wrong, b.openSpaceByPin("1234")); assertNull(b.space)
        assertTrue(b.openSpace("hunter22")); b.lockSpace()
        // Five wrong in a row forget it; the password still opens, and the right PIN then doesn't.
        repeat(SPACE_PIN_TRIES - 1) { assertEquals(PinOpened.Wrong, a.openSpaceByPin("9999")) }
        assertEquals(PinOpened.Forgotten, a.openSpaceByPin("9999")); assertTrue(a.spacePinIds.isEmpty())
        assertEquals(PinOpened.Wrong, a.openSpaceByPin("1234")); assertNull(a.space)
        assertTrue(a.openSpace("hunter22"))
        // Right ones in between start the count again.
        a.setSpacePin("2468"); a.lockSpace(); delay(50)
        repeat(3) { assertEquals(PinOpened.Wrong, a.openSpaceByPin("0000")) }
        assertEquals(PinOpened.Opened, a.openSpaceByPin("2468")); a.lockSpace(); delay(50)
        repeat(3) { assertEquals(PinOpened.Wrong, a.openSpaceByPin("0000")) }
        assertEquals(PinOpened.Opened, a.openSpaceByPin("2468"))
        // Its password changed here: the PIN goes with the old key.
        a.respace("newpass1"); delay(50); assertTrue(a.spacePinIds.isEmpty()); a.lockSpace(); delay(50)
        assertEquals(PinOpened.Wrong, a.openSpaceByPin("2468"))
        // Changed on another device: the PIN here says so, and goes.
        assertTrue(a.openSpace("newpass1")); a.setSpacePin("1357"); a.lockSpace(); delay(50)
        da.clock += 5000; a.sync.run(); b.sync.run(); b.takeKit()
        db.clock = da.clock + 5000
        assertTrue(b.openSpace("newpass1")); b.respace("other123"); delay(50); b.lockSpace(); delay(50)
        db.clock += 5000; b.sync.run(); da.clock += 5000; a.sync.run(); a.takeKit()
        assertEquals(PinOpened.Changed, a.openSpaceByPin("1357")); assertTrue(a.spacePinIds.isEmpty()); assertNull(a.space)
        assertTrue(a.openSpace("other123")); assertTrue(a.saved.library.any { it.key == secret.key })
        // Taken away, its PIN goes too.
        a.setSpacePin("1111"); a.removeSpace(); assertTrue(a.spacePinIds.isEmpty()); assertNull(da.secrets[spacePinSecret(a.saved.profile)])
    }
    /** A phone's finger or face (the owner's choices, 2026-12-21): this device's alone, never synced nor in a backup; a profile
     *  opens with it once turned on (asked for first), offered once after its PIN; a space's key kept behind it opens the space,
     *  and the box is told the same of a miss whether a space opens so here or not; a changed password, a removed space or
     *  profile, and it is gone. A phone with only a weak face opens profiles, not the space. */
    @Test fun biometricUnlock() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        val secret = Title("A secret show", "https://k/9", "Kisskh/Kisskh Asia", poster = "p.jpg", type = "AsianDrama")
        a.saveProfile(null, "Ann", 5, Room.Pink, Accent.Pink, "1234", true); delay(50)
        val ann = a.profiles.first { it.name == "Ann" }
        // None set up: nothing offered, nothing opens.
        a.pinOpened(ann); delay(50); assertNull(a.bioOffer); assertFalse(a.openProfileByBiometric(ann))
        da.bio = Biometric(BioKind.Fingerprint, BioKind.Fingerprint)
        // Offered once after the PIN, never again however answered.
        a.pinOpened(ann); delay(50); val offer = a.bioOffer!!; assertEquals(ann.id, offer.profile)
        a.offerShown(offer); delay(50); assertNull(a.bioOffer)
        a.pinOpened(ann); delay(50); assertNull(a.bioOffer)
        // Not the person's: not turned on. Theirs: it opens Ann, and only while it is.
        da.bioYes = false; assertFalse(a.bioProfile(ann.id, true)); assertFalse(a.openProfileByBiometric(ann))
        da.bioYes = true; assertTrue(a.bioProfile(ann.id, true)); assertTrue(a.openProfileByBiometric(ann))
        da.bioYes = false; assertFalse(a.openProfileByBiometric(ann)); da.bioYes = true
        // A space: Use fingerprint with none here asks all the same and opens nothing.
        val asked = da.prompts; assertFalse(a.openSpaceByBiometric()); assertEquals(asked + 1, da.prompts); assertNull(a.space)
        assertTrue(a.openSpace("hunter22", again = true)); a.toggleSaved(secret)
        a.spacePinOpened(); delay(50); assertNotNull(a.bioOffer?.space)
        assertTrue(a.setSpaceBiometric(true)); assertTrue(a.spaceByFace)
        val id = a.space!!.file.id
        a.lockSpace(); delay(50)
        assertTrue(a.openSpaceByBiometric()); assertEquals(id, a.space?.file?.id); assertTrue(a.saved.library.any { it.key == secret.key })
        a.lockSpace(); delay(50)
        da.bioYes = false; assertFalse(a.openSpaceByBiometric()); assertNull(a.space); da.bioYes = true
        // This device's alone: not in its files, nor what syncs, nor a backup; the other device has the space, not the finger.
        val kept = da.faced[spaceFaceSecret(a.saved.profile)]!!; val here = da.secrets[BIO_SECRET]!!
        assertTrue(da.files.values.none { kept in it || here in it })
        da.clock += 5000; a.sync.run()
        assertTrue(server.spaces.values.all { sp -> sp.values.none { kept in it.data.toString() || here in it.data.toString() } })
        assertFalse(kept in plainBackup(a.backup())!!); assertFalse(kept in plainBackup(a.backup("pw"), "pw")!!); assertFalse(here in plainBackup(a.backup("pw"), "pw")!!)
        db.bio = Biometric(BioKind.FaceId, BioKind.FaceId); b.sync.run(); b.takeKit(); b.takeNow()
        assertFalse(b.openSpaceByBiometric()); assertNull(b.space)
        assertFalse(b.openProfileByBiometric(b.profiles.first { it.name == "Ann" }))
        // Its password changed: what was kept goes with the old key.
        assertTrue(a.openSpace("hunter22")); a.respace("newpass1"); delay(50); assertFalse(a.spaceByFace); assertNull(da.faced[spaceFaceSecret(a.saved.profile)])
        a.lockSpace(); delay(50); assertFalse(a.openSpaceByBiometric()); assertNull(a.space)
        // Only a weak face: profiles, not the space; and none asked.
        da.bio = Biometric(BioKind.Face, null)
        assertTrue(a.openSpace("newpass1")); assertFalse(a.setSpaceBiometric(true)); a.lockSpace(); delay(50)
        val before = da.prompts; assertFalse(a.openSpaceByBiometric()); assertEquals(before, da.prompts)
        assertTrue(a.openProfileByBiometric(ann))
        // Removed, it goes: the space, then the profile.
        da.bio = Biometric(BioKind.Fingerprint, BioKind.Fingerprint)
        assertTrue(a.openSpace("newpass1")); assertTrue(a.setSpaceBiometric(true)); a.removeSpace(); delay(50)
        assertNull(da.faced[spaceFaceSecret(a.saved.profile)]); assertTrue(a.bioHere.spaces.isEmpty())
        a.removeProfile(ann.id); delay(100); assertFalse(ann.id in a.bioHere.profiles)
    }
    /** A backup restored on another device, with or without a password, brings the private space as it was: opened with its password
     *  there, its titles in it and its extension fetched again and working; one already there is left as it is. */
    @Test fun spaceInEveryBackup() = runBlocking<Unit> {
        val secret = Title("A secret show", "https://k/9", "Kisskh/Kisskh Asia", poster = "p.jpg", type = "AsianDrama")
        for (pw in listOf<String?>(null, "pw")) {
            val server = Server(); val (a, _) = device(server)
            assertTrue(a.openSpace("hunter22", again = true))
            a.toggleInstall(PluginInfo("Hentai Haven", "HentaiHaven", "https://x/hen"), list).join(); a.toggleSaved(secret)
            a.lockSpace()
            val text = a.backup(pw).let { if (pw == null) it else plainBackup(it, pw)!! }
            val (c, dc) = device(server, install = false); dc.strict = true
            c.restore(c.planRestore(text)!!, true)
            // Outside it, nothing of it shows.
            assertTrue(c.saved.library.none { it.key == secret.key }); assertTrue(c.saved.installed.none { it.info.url == "https://x/hen" })
            assertFalse(c.openSpace("wrong-one")); assertNull(c.space)
            assertTrue(c.openSpace("hunter22")); assertTrue(c.saved.library.any { it.key == secret.key })
            val here = c.saved.installed.single { it.info.url == "https://x/hen" }
            c.choose(c.sources.single { it.plugin == here.key }); withTimeout(5000) { while (c.homeLoading) delay(10) }
            assertFalse("No such file" in c.homeError.orEmpty(), c.homeError)
            assertTrue(dc.fileThere(here.path))
            c.toggleSaved(Title("Kept here", "https://k/10", "Kisskh/Kisskh Asia", type = "AsianDrama")); c.lockSpace()
            // Restored again over it: the space here stays as it is.
            c.restore(c.planRestore(text)!!, true)
            assertTrue(c.openSpace("hunter22")); assertTrue(c.saved.library.any { it.name == "Kept here" }); c.lockSpace()
        }
    }
    /** A private space's extension files are sealed while it is locked, named so they say nothing, and opened with it; its downloads
     *  are listed only inside it, their list sealed and kept here (not synced); taken away with the space. */
    @Test fun spaceFiles() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server)
        assertTrue(a.openSpace("hunter22", again = true)); val id = a.space!!.file.id
        a.toggleInstall(PluginInfo("Hentai Haven", "HentaiHaven", "https://x/hen"), list).join()
        val path = a.saved.installed.single { it.info.url == "https://x/hen" }.path
        assertFalse("Hentai" in path); assertTrue(Regex("/disk/plugins/sp[0-9a-f]{16}\\.cs3").matches(path))
        // A download inside: listed there, its file as any download's.
        val dl = Download("d1", t, "Ep 1", 1, 1, "x", state = Saved2.Done, dir = "/disk/dl/d1", path = "/disk/dl/d1/A drama S01E01.mp4")
        a.downloads.enter(id, listOf(dl)); assertEquals(listOf("d1"), a.downloads.all.map { it.id })
        a.lockSpace()
        // Locked: no extension file to read, only a sealed one whose name and bytes say nothing; no download listed, nor in downloads.json.
        assertFalse(da.fileThere(path))
        val sealed = da.disk.keys.filter { it.endsWith(".slp") }; assertEquals(1, sealed.size)
        assertFalse("PLUGIN" in da.disk[sealed[0]]!!.decodeToString(throwOnInvalidSequence = false))
        assertTrue(a.downloads.all.isEmpty()); assertFalse("A drama" in da.files["downloads.json"].orEmpty())
        assertTrue(da.files.filterKeys { it.startsWith("space-") }.values.none { "A drama" in it || "Hentai" in it })
        // Opened: the file as it was, and the download.
        assertFalse(SpacePictures.hushed)
        assertTrue(a.openSpace("hunter22")); assertEquals("PLUGIN https://x/hen", da.disk[path]!!.decodeToString())
        // While open: pictures not written to disk, and no watch party.
        assertTrue(SpacePictures.hushed); assertEquals(tr("Not in the private space: lock it first"), a.party.start("A", 0))
        assertEquals(listOf("d1"), a.downloads.all.map { it.id })
        // Taken away: its extension's files and its downloads go with it.
        da.disk["/disk/dl/d1/A drama S01E01.mp4"] = byteArrayOf(1)
        a.removeSpace(); delay(50)
        assertFalse(da.fileThere(path)); assertTrue(da.disk.keys.none { it.endsWith(".slp") }); assertTrue(da.disk.keys.none { it.startsWith("/disk/dl/") })
        assertTrue(a.openSpace("hunter22", again = true)); assertTrue(a.downloads.all.isEmpty()); a.lockSpace(); assertFalse(SpacePictures.hushed)
    }

    /** The app stopped while a space is open, as Android does (a user's manga there: "extension no more" at every start, till installed
     *  again): what was installed in it is there the next time, out of the copy sealed as it was installed; without one (from before),
     *  it is fetched again as it is used, manga's too. */
    @Test fun spaceKilledWhileOpen() = runBlocking<Unit> {
        // Each store on one thread, this one, as the app's is: what it launches never changes it beside what is asked here.
        val server = Server(); val one = CoroutineScope(coroutineContext + kotlinx.coroutines.SupervisorJob())
        // What was changed is written: nothing more for a moment.
        suspend fun settled(d: Device) { var was = emptyMap<String, String>(); while (true) { delay(400); val now = HashMap(d.files); if (now == was) break; was = now } }
        val da = Device(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), one), server); val a = Store(da, one); a.start().join()
        assertTrue(a.openSpace("hunter22", again = true))
        assertTrue(a.addRepo("https://myo/index.json").await()); assertTrue(a.addRepo("https://kt/uma.jar").await())
        val myo = a.saved.repos.single { it.myo }; val uma = a.saved.repos.single { !it.myo }
        a.toggleInstall(myo.plugins.single { !it.dart }, myo).join(); a.toggleInstall(uma.plugins.first(), uma).join()
        val paths = a.saved.installed.map { it.path }; assertEquals(2, paths.size, a.notice); assertTrue(paths.all { da.fileThere(it) }); settled(da)
        suspend fun again(disk: Map<String, ByteArray>, files: Map<String, String>): Pair<Store, Device> {
            val d = Device(DesktopPlatform(File("/tmp/none"), File("/tmp/none"), one), server, HashMap(files)); d.disk.putAll(disk)
            val s = Store(d, one); s.start().join(); assertTrue(paths.none { d.fileThere(it) }, "left open"); assertTrue(s.openSpace("hunter22")); return s to d
        }
        val (b, db) = again(HashMap(da.disk), HashMap(da.files))
        assertEquals(paths, b.saved.installed.map { it.path }); assertTrue(paths.all { db.fileThere(it) })
        // Nothing sealed: both fetched again as they are used, and there after the next stop.
        val (c, dc) = again(da.disk.filterKeys { !it.endsWith(".slp") }, HashMap(da.files))
        assertTrue(paths.none { dc.fileThere(it) })
        for (src in c.sources.filter { it.myo || it.manga != null }) { c.choose(src); withTimeout(20_000) { while (c.saved.installed.any { it.key == src.plugin && it.path in paths } || c.homeLoading) delay(10) } }
        val now = c.saved.installed.map { it.path }; assertEquals(2, now.size); assertTrue(now.none { it in paths }); assertTrue(now.all { dc.fileThere(it) })
        assertTrue(dc.mangaAsked.any { "\"load\"" in it && now.any { p -> p in it } })
        settled(dc); val (e, de) = again(HashMap(dc.disk), HashMap(dc.files))
        assertEquals(now, e.saved.installed.map { it.path }); assertTrue(now.all { de.fileThere(it) })
        e.lockSpace(); assertTrue(now.none { de.fileThere(it) }, "still open: $now, ${de.disk.keys}")
        assertTrue(e.openSpace("hunter22"), "didn't open: ${de.files.keys}"); assertTrue(now.all { de.fileThere(it) }, "not opened again: $now, ${e.saved.installed.map { it.path }}, ${de.disk.keys}")
        one.cancel()
    }

    /** A space's extension installed on one device opens on another that keeps its files elsewhere (a Mac's, then an iPhone's):
     *  fetched again into this one's folder, not looked for at the first one's path. */
    @Test fun spaceFilesElsewhere() = runBlocking<Unit> {
        val server = Server(); val (a, _) = device(server); val (b, db) = device(server)
        db.pluginRoot = "/phone/plugins"; db.strict = true
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        assertTrue(a.openSpace("hunter22", again = true))
        a.toggleInstall(PluginInfo("Hentai Haven", "HentaiHaven", "https://x/hen"), list).join()
        val there = a.saved.installed.single { it.info.url == "https://x/hen" }.path
        a.lockSpace(); a.sync.run(); b.sync.run(); b.takeKit()
        assertTrue(b.openSpace("hunter22"))
        val here = b.saved.installed.single { it.info.url == "https://x/hen" }
        assertEquals("/phone/plugins/" + there.substringAfterLast('/'), here.path)
        b.choose(b.sources.single { it.plugin == here.key }); withTimeout(5000) { while (b.homeLoading) delay(10) }
        assertFalse("No such file" in b.homeError.orEmpty(), b.homeError)
        assertTrue(db.fileThere(here.path))
        b.lockSpace(); assertFalse(db.fileThere(here.path))
    }

    /** In a private space: its extensions' settings are its own (gone from the engine when it locks, back when it opens, never synced), watch time isn't counted, and a forgotten password takes the profile's spaces away unopened. */
    @Test fun spaceKeepsItsOwn() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        assertTrue(a.openSpace("hunter22", again = true))
        a.toggleInstall(PluginInfo("Hentai Haven", "HentaiHaven", "https://x/hen"), list).join()
        val i = a.saved.installed.single { it.info.url == "https://x/hen" }
        a.openSettings(i).join(); da.prefs["HentaiHaven"] = mapOf("quality" to "s:1080"); da.onSettingsClosed!!.invoke(i.path); delay(50)
        val watched = a.saved.watched; a.addWatched(60_000); assertEquals(watched, a.saved.watched)
        a.lockSpace(); assertNull(da.prefs["HentaiHaven"]?.get("quality"))
        a.sync.run(); b.sync.run(); b.takeKit(); assertNull(db.prefs["HentaiHaven"])
        assertTrue(a.openSpace("hunter22")); assertEquals("s:1080", da.prefs["HentaiHaven"]!!["quality"]); a.lockSpace()
        // Out of it, time counts again.
        a.addWatched(60_000); assertTrue(a.saved.watched.values.sum() >= 60_000)
        // Forgotten: gone, and the password makes a new, empty one.
        a.forgetSpaces(); delay(50)
        assertFalse(a.openSpace("hunter22")); assertTrue(a.openSpace("hunter22", again = true)); assertTrue(a.saved.installed.none { it.info.url == "https://x/hen" }); a.lockSpace()
    }
    /** A TMDB sign-in goes with the profile's other sign-ins, and is read there with its account's number. */
    @Test fun tmdbSignIn() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, db) = device(server)
        da.secrets["trackers-main"] = """{"Tmdb":{"token":"S1","user":"42"}}"""
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!)); b.takeKit()
        b.trackers.load(); assertEquals("42", b.trackers.logins.getValue(Tracker.Tmdb).user); assertEquals("S1", b.trackers.logins.getValue(Tracker.Tmdb).token)
        val back = parseBackup(plainBackup(a.backup("pw"), "pw")!!)!!; assertEquals(da.secrets["trackers-main"], back.secrets["trackers-main"])
    }
    /** What was saved here lost (a phone dead of a flat battery as it was written), sync's own place kept: all of it comes again, and nothing goes from the others. */
    @Test fun lostHereComesBack() = runBlocking<Unit> {
        val server = Server(); val (a, da) = device(server); val (b, _) = device(server)
        assertNull(a.sync.create()); assertNull(b.sync.join(a.sync.state.code!!))
        a.toggleSaved(t); a.sync.run(); b.sync.run(); b.takeKit(); assertTrue(b.saved.library.any { it.name == t.name })
        delay(100); a.sync.keepNow()
        val files = HashMap(da.files); files["saved.json"] = ""; files.remove("saved.last.json")
        val (c, _) = device(server, files, install = false); assertTrue(c.sync.on); assertTrue(c.saved.library.isEmpty())
        c.sync.run(); c.takeKit(); delay(100)
        assertTrue(c.saved.installed.any { it.info.name == "Kisskh" }); assertTrue(c.saved.library.any { it.name == t.name })
        b.sync.run(); b.takeKit(); assertTrue(b.saved.library.any { it.name == t.name }); assertTrue(b.saved.installed.any { it.info.name == "Kisskh" })
    }
}
