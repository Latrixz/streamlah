package com.streamlah

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

/** One call to an extension's script: what it is run over, its code, the call, and what answers its own asking. */
typealias MornyeRun = suspend (setup: List<String>, code: String, call: String, ask: ScriptAsk) -> String

/**
 * Mornye's extensions (github.com/mornyeapp/Mornye-Extension: SoundCloud, JioSaavn, Jellyfin, YouTube Music) as music sources
 * of a list: its registry.json is read as a [MusicList], each extension (.sflx: a zip of manifest.json and index.js) run
 * over mornye.js, which is StreamLah's own. They are written to download a song; the address they would download is what plays.
 *
 * Spotify, Bugs, Melon and Genie have no sound: Mornye plays their songs from its other sources, and so does this
 * ([SongFinder]). Tidal, Deezer, Amazon and Apple Music have theirs from Mornye's own server, for its own app, which
 * isn't asked ([OWN_SERVER]): what they list is their sites', and plays the same way. Qobuz and Beatport
 * have their search from there too, and aren't listed.
 */
class Mornye(private val platform: Platform, private val servers: () -> List<MediaServer>) {
    private var env: String? = null
    /** What each keeps of its own (SoundCloud's key to its site), while the app runs. */
    private val kept = HashMap<String, Map<String, JsonElement>>()

    suspend fun call(nuvio: String, code: String, id: String, fn: String, args: JsonArray, run: MornyeRun): String {
        val js = env ?: com.streamlah.res.Res.readBytes("files/mornye.js").decodeToString().also { env = it }
        val setup = listOf(nuvio.replace("__NUVIO_SCRAPER_ID__", "\"mornye\"").replace("__NUVIO_SETTINGS__", "{}").replace("__NUVIO_TMDB_KEY__", "\"\""), js)
        val server = if (id == JELLYFIN && fn != "about") servers().firstOrNull { it.kind == ServerKind.Jellyfin && !it.userId.isNullOrEmpty() } ?: throw MusicError(tr("Add your Jellyfin server in Settings, Media servers")) else null
        val token = server?.let { platform.secret("server-${it.id}")?.ifEmpty { null } ?: throw MusicError(tr("Sign in to {1} again in Settings, Media servers", it.name)) }
        val given = buildJsonObject {
            put("kept", JsonObject(kept[id].orEmpty()))
            // Its Home for where the person is; its sound as every device's player can play it (iPhone's has no WebM).
            if (id == YOUTUBE) putJsonObject("settings") { deviceCountry()?.let { put("homeCountry", it.uppercase()) }; put("preferredFormat", "m4a") }
            if (server != null) {
                val base = server.address.trimEnd('/'); val user = server.user.ifBlank { "me" }
                putJsonObject("settings") { put("server_url", base); put("username", user) }
                // Signed in already, under Media servers: it is told so, and never given the token itself ([own] puts it in).
                putJsonObject("session") { put("key", base + "|" + user.lowercase()); put("token", TOKEN); put("userId", server.userId); put("name", user) }
            }
        }
        val text = run(setup, code, "__mornye_call(${JsonPrimitive(fn)}, $args, $given);") { what, x ->
            val o = x as? JsonObject
            if (what != "fetch" || o == null) null else if (server != null) own(o, server.address.trimEnd('/'), token!!) else refused(o)
        }
        val o = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return text
        (o["prefs"] as? JsonObject)?.takeIf { it.isNotEmpty() }?.let { set -> kept[id] = (kept[id].orEmpty() + set).filterValues { it !is JsonNull } }
        val song = (o["value"] as? JsonObject)?.takeIf { token != null && fn == "stream" } ?: return text
        // The address and headers of a song on the person's server, with its token now.
        val headers = (song["headers"] as? JsonObject).orEmpty().mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }.toMap()
        return buildJsonObject { putJsonObject("value") { put("url", withToken(song.musicText("url").orEmpty(), token!!)); putJsonObject("headers") { signed(headers, token).forEach { (k, v) -> put(k, v) } } } }.toString()
    }

    /** Mornye's own server isn't StreamLah's to ask; anything else is the web's (null). */
    private fun refused(o: JsonObject): String? = if (hostOf(o.musicText("url").orEmpty()).let { it == OWN_SERVER || it.endsWith(".$OWN_SERVER") }) error("Not asked by Streamlah") else null

    /**
     * What Jellyfin's extension asks: of the person's own server alone, which may be on this network (other scripts can't
     * reach that), and only read from.
     */
    private suspend fun own(o: JsonObject, base: String, token: String): String {
        val url = o.musicText("url").orEmpty()
        if (!url.startsWith("$base/") || o.musicText("method") != "GET") return error("Only your own server is asked")
        val headers = (o["headers"] as? JsonObject).orEmpty().mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }.toMap()
        val a = try { platform.send(withToken(url, token), signed(headers, token), null, "GET") } catch (e: CancellationException) { throw e } catch (e: Throwable) { return error(e.message ?: "It can't be reached") }
        return buildJsonObject { put("ok", a.ok); put("status", a.code); put("url", url); put("body", if ("Range" in headers) "" else a.text) }.toString()
    }
    /** The token as every Jellyfin takes it: the ways the extension has (api_key, X-Emby-Token) are refused from Jellyfin 12 on. */
    private fun withToken(url: String, token: String) = url.replace("api_key=$TOKEN", "ApiKey=$token").replace(TOKEN, token)
    private fun signed(headers: Map<String, String>, token: String) = headers.filterKeys { !it.equals("X-Emby-Token", true) && !it.equals("Authorization", true) } + ("Authorization" to "MediaBrowser Token=\"$token\"")
    private fun error(why: String) = buildJsonObject { put("__nuvioError", why) }.toString()

    companion object {
        const val JELLYFIN = "jellyfin"
        const val YOUTUBE = "ytmusic-spotiflac"
        private const val OWN_SERVER = "zarz.moe"
        /** Said to the extension for the server's token. */
        private const val TOKEN = "streamlah-session"
        private const val HOME = "https://raw.githubusercontent.com/mornyeapp/Mornye-Extension/"
        /** Those whose sound is Mornye's own server's to give: here, catalogues. */
        private val ITS_OWN = setOf("tidal-web", "deezer", "amazon", "apple-music")
        /** Nothing found in them without that server. */
        private val NOTHING = setOf("qobuz-web", "beatport")

        /** Its registry has no icon for some: their services' own, as the App Store shows them. */
        private const val STORE = "https://is1-ssl.mzstatic.com/image/thumb/"
        private val icons = mapOf(
            "spotify-web" to "Purple221/v4/b6/7e/e9/b67ee97c-2d08-5e8d-b010-730e05436421/AppIcon-0-0-1x_U007epad-0-1-0-0-85-220.png",
            "amazon" to "Purple211/v4/9b/28/31/9b2831d5-36cd-f50d-9059-ebc8d746347f/AppIcon-0-0-1x_U007epad-0-1-0-85-220.png",
            "apple-music" to "Purple221/v4/ef/cf/1e/efcf1ef2-c20a-0363-c9eb-4f1de6bad7ec/musicValkyrie-0-0-1x_U007epad-0-1-0-85-220.png",
            "soundcloud" to "Purple211/v4/2b/5e/00/2b5e007f-3651-939c-6b10-19cb6a0f0a14/AppIcon-0-0-1x_U007epad-0-1-0-85-220.png",
            "deezer" to "Purple221/v4/fe/43/7d/fe437df6-f392-40c6-9fcf-9776bb1da799/AppIcon-0-0-1x_U007epad-0-11-0-0-85-220.png",
            "tidal-web" to "Purple211/v4/ae/7a/16/ae7a16f3-7a22-bcf5-f93a-440a31369d34/AppIcon-0-0-1x_U007epad-0-1-0-85-220.png",
        )
        /** The icon shown for [info]: its list's, else the service's where it is one of Mornye's; null for its first letter. */
        fun iconOf(info: MusicSourceInfo): String? = info.icon ?: icons[info.id]?.takeIf { isFile(info.url) }?.let { "$STORE$it/256x256bb.png" }

        fun isFile(path: String) = path.substringBefore('?').endsWith(".sflx", true)
        private fun hostOf(u: String) = u.substringAfter("://", "").takeWhile { it !in "/?#" }.substringAfterLast('@').substringBefore(':').lowercase()

        /** A version in words as a number that grows with it: "2.4.11" is 2004011. */
        fun versionOf(v: String?): Int = v.orEmpty().split('.').map { p -> p.takeWhile { it.isDigit() }.toIntOrNull()?.coerceIn(0, 999) ?: 0 }.let { p -> (0..2).fold(0) { n, i -> n * 1000 + (p.getOrNull(i) ?: 0) } }

        /** Mornye's registry at [url] as a list of music sources, those that can be used here; null where [o] isn't one. */
        fun list(url: String, o: JsonObject): MusicList? {
            val all = (o["extensions"] as? JsonArray)?.mapNotNull { it as? JsonObject }?.filter { isFile(it.musicText("download_url").orEmpty()) } ?: return null
            if (all.isEmpty()) return null
            val plays = all.mapNotNull { e ->
                val id = e.musicText("id") ?: return@mapNotNull null; val at = e.musicText("download_url")!!
                val silent = e.musicText("category") == "integration"
                if (!silent && e.musicText("category") != "download" || e.musicText("runtime").let { it != null && it != "javascript" } || id in NOTHING || !at.startsWith("https://")) return@mapNotNull null
                // The person's server is for Mornye's own Jellyfin alone, not for any that takes its name.
                if (id == JELLYFIN && !(at.startsWith(HOME) && url.startsWith(HOME))) return@mapNotNull null
                MusicSourceInfo(id, e.musicText("display_name") ?: id, at, versionOf(e.musicText("version")), icon = e.musicText("icon_url"), about = e.musicText("description"), catalogue = silent || id in ITS_OWN)
            }.distinctBy { it.id }
            return MusicList(url, "Mornye", plays)
        }

        /** An extension's file as the script that is run: its manifest, whether it is a catalogue (its sound Mornye's server's, or none), then its code; null where it is neither. */
        fun code(files: List<Pair<String, ByteArray>>): String? {
            val all = files.associate { (n, b) -> n.substringAfterLast('/') to b.decodeToString() }
            val m = runCatching { Json.parseToJsonElement(all["manifest.json"] ?: return null).jsonObject }.getOrNull() ?: return null
            val does = (m["type"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            val catalogue = m["signedSession"] is JsonObject || "download_provider" !in does
            if (catalogue && "metadata_provider" !in does) return null
            return "globalThis.extension = null; globalThis.__mornye_manifest = $m; globalThis.__mornye_catalogue = $catalogue;\n" + (all["index.js"]?.takeIf { it.isNotBlank() } ?: return null)
        }
    }
}
