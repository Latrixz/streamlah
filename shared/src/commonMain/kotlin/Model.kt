package com.streamlah

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable @Immutable
data class Repo(val url: String, val name: String, val iconUrl: String? = null, val plugins: List<PluginInfo> = emptyList(), /** What the list says it is. */ val description: String? = null,
    /** Of Tachiyomi (Mihon) manga extensions, or Aniyomi's anime ones ([anime]): the manga host runs both. */ val manga: Boolean = false, /** Of SkyStream's plugins. */ val sky: Boolean = false, /** Of LNReader's plugins (novels). */ val novel: Boolean = false,
    /** Of Aniyomi's anime extensions. */ val anime: Boolean = false,
    /** Of Mangayomi's extensions (manga, anime and novels in one list). */ val myo: Boolean = false,
    /** Of Vega's providers (a manifest.json). */ val vega: Boolean = false,
    /** Of Yorin's extensions (its index.json of manga and media.json of anime, as one list). */ val yorin: Boolean = false,
    /** Of Aidoku's sources (WebAssembly). */ val aidoku: Boolean = false,
    /** Of Sora's modules (a registry of them, or one module's manifest). */ val sora: Boolean = false) {
    /** [p]'s version as its makers write it, one of this list's: the name manga lists give it, "2.4.1" of those kept as one number ([NovelParts.version]), else its number; null where none is said. */
    fun versionOf(p: PluginInfo): String? = when {
        // Mihon's lists and Yorin's put the version's name where a description would be.
        manga || yorin -> p.description?.trim()?.ifEmpty { null } ?: p.version.takeIf { it > 0 }?.toString()
        p.version <= 0 -> null
        novel || myo || vega || sora -> "${p.version / 1_000_000}.${p.version / 1_000 % 1_000}.${p.version % 1_000}"
        else -> p.version.toString()
    }

    /** [versionOf] as a card shows it, "v1.4.52"; a day (Kotatsu's lists go by it) stays as it is. */
    fun versionShown(p: PluginInfo): String? = versionOf(p)?.let { if (it.startsWith("v", true) || (it.length == 10 && it[4] == '-' && it[7] == '-')) it else "v$it" }
}

@Serializable @Immutable
data class PluginInfo(
    val internalName: String, val name: String = internalName, val url: String, val version: Int = 0, val status: Int = 1,
    val description: String? = null, val language: String? = null, val iconUrl: String? = null, val tvTypes: List<String>? = null,
    /** For adults, as its list says (manga extensions). */ val nsfw: Boolean = false,
    /** A manga extension's build for computers and iPhones (keiyoushi's .jar). */ val jar: String? = null,
    /** One of Aniyomi's anime extensions: an .apk the manga host runs everywhere (made JVM classes on computers and iPhones). */ val anime: Boolean = false,
    /** The sites it reads, as its list says (manga, anime and novel extensions): Discover finds it by them. */ val sites: List<String> = emptyList(),
    /** A Mangayomi extension's source, as its list gives it (JSON): what its MProvider is told it is. */ val myo: String? = null,
    /** A Mangayomi extension written in Dart: listed, but it can't be run here. */ val dart: Boolean = false,
    /** One of Yorin's: run as a Mangayomi extension is ([myo] says which kind, and its file's SHA-256). */ val yorin: Boolean = false,
    /** One of Aidoku's: its .aix, run on WebAssembly; its source shown as a Yorin manga source is. */ val aidoku: Boolean = false,
    /** Its list tells sites for adults from those that have some, and says this is the first ([onlyAdults]). */ val adultOnly: Boolean = false,
    /** One of Sora's modules: run as a Mangayomi extension is, over sora.js ([myo] says which kind and where its manifest is). */ val sora: Boolean = false,
) {
    /** For adults: marked so by a manga or anime list, or a CloudStream or SkyStream extension of the kind NSFW. */
    val forAdults get() = nsfw || tvTypes.orEmpty().any { it.equals("NSFW", true) }
    /**
     * For adults and nothing else, as far as its list can say: Mihon's older lists (index.min.json) and others have one mark for
     * that and for a site that merely has some too (AnimePahe, KissKH), so theirs isn't proof.
     */
    val onlyAdults get() = adultOnly || !tvTypes.isNullOrEmpty() && tvTypes.all { it.equals("NSFW", true) }
}

/** A provider of an installed plugin, as last seen: shown before the engine runs. */
@Serializable @Immutable
data class Source(val name: String, val plugin: String, val lang: String? = null, val hasMainPage: Boolean = false, val sections: List<String> = emptyList(), val iconUrl: String? = null, val types: List<String> = emptyList(), /** A Stremio add-on's address. */ val addon: String? = null,
    /** A Tachiyomi (Mihon) source's id, or an Aniyomi one's ([anime]). */ val manga: String? = null, /** What its pictures are asked with. */ val headers: Map<String, String>? = null,
    /** A SkyStream plugin's. */ val sky: Boolean = false, /** One of the person's own media servers, by its id. */ val server: String? = null, /** An LNReader plugin's (novels). */ val novel: Boolean = false,
    /** An Aniyomi source's: its titles are played, not read. */ val anime: Boolean = false,
    /** A Mangayomi extension's: what it is (manga, anime or novels) is in [types]. */ val myo: Boolean = false,
    /** A Vega provider's. */ val vega: Boolean = false,
    /** A Yorin extension's source ([myo] too): its place among its extension's sources. */ val yorin: Int? = null,
    /** What it is known by where that isn't its name: a website renamed keeps the one its titles are kept under. */ val key: String? = null,
    /** Its site, as a CloudStream extension names it (mainUrl): opened in the app's own browser for a check its pages wait behind (issue 34). */ val site: String? = null) {
    val id get() = key ?: "$plugin/$name"
    // What its name says, worked out once ([shorts], [audiobooks]): Home's sources and Extensions' are sorted into categories
    // again at every change, and sync changes something every moment as it takes in 290 extensions (a Mi Box 4 held its
    // screen 2.9 s matching their names again). Not kept nor compared: only what it is made of is.
    internal val namedShorts by lazy(LazyThreadSafetyMode.PUBLICATION) { shortsNamed.containsMatchIn(name) }
    internal val namedBooks by lazy(LazyThreadSafetyMode.PUBLICATION) { booksNamed.containsMatchIn(name) }
}

@Serializable data class Installed(val info: PluginInfo, val path: String, val sources: List<Source> = emptyList(), /** The list it came from; null for ones from before lists were kept apart. */ val repo: String? = null, val key: String = info.internalName, /** It has a settings screen of its own. */ val hasSettings: Boolean = false,
    /** Where its maker takes tips: empty for nowhere, null until it was looked for. */ val tip: String? = null,
    /** What a SkyStream plugin keeps of its own (its getPreference and setPreference). */ val prefs: Map<String, String> = emptyMap(),
    /** A CloudStream extension that makes its own the way out of every request (ByeDPI's proxy): loaded as the app starts, as CloudStream does. */ val network: Boolean = false,
    /** Turned off by the person: kept and synced, but brings nothing to Home, Search, the source picker or a Play; what was saved from it still opens. */ val off: Boolean = false)

/** %3A, %2F and the rest of an address given inside another (a link's ?url=…) as they are. */
internal fun unescaped(x: String): String {
    val out = ArrayList<Byte>(); var i = 0
    while (i < x.length) {
        val hex = if (x[i] == '%' && i + 2 < x.length) x.substring(i + 1, i + 3).toIntOrNull(16) else null
        if (hex != null) { out += hex.toByte(); i += 3 } else { out += x[i].toString().encodeToByteArray().toList(); i++ }
    }
    return out.toByteArray().decodeToString()
}

/**
 * Where a list may be: an address, a cloudstreamrepo:// or cs.repo link, or a CloudStream code (cutt.ly, or py.md with "!").
 * Where it is to be a SkyStream list ([sky]), a code is SkyStream's first (cutt.ly/sky-…), and skystream:// is an address.
 */
fun listAddresses(input: String, sky: Boolean = false): List<String> {
    val t = input.trim()
    if (t.isEmpty()) return emptyList()
    fun home(u: String) = Regex("^https?://(localhost|10\\.|127\\.|192\\.168\\.|172\\.(1[6-9]|2\\d|3[01])\\.|[^/]+\\.local[:/])").containsMatchIn(u)
    // A list is code the app runs: never over plain http, but for one's own network.
    fun safe(u: String) = (if ("://" in u) u else if (home("http://$u")) "http://$u" else "https://$u").let { if (it.startsWith("http://") && !home(it)) "https://" + it.removePrefix("http://") else it }
    // Mihon's and Tachiyomi's links to a list of manga extensions, and Aniyomi's (and its forks') to one of anime extensions; Tsundoku's to one of novel extensions.
    // LNReader's link to a list of its plugins.
    Regex("^lnreader://repo/add\\?url=(.+)$", RegexOption.IGNORE_CASE).find(t)?.let { m -> return listAddresses(m.groupValues[1].replace("%3A", ":").replace("%2F", "/")) }
    // Mihon's own now: mihon://extension-store?url=…; any other of its words after url= ("&name=…") isn't the address.
    Regex("^(tachiyomi|mihon|aniyomi|animetail|anikku|tsundoku|komikku)://(add-repo|extension-store)/?\\?(?:.*&)?url=([^&]+)", RegexOption.IGNORE_CASE).find(t)?.let { m -> return listAddresses(unescaped(m.groupValues[3])) }
    // Sora's (and Luna's, and the like): sora://default_page?url=…, sora://module?url=….
    SoraParts.address(t)?.let { return listAddresses(it) }
    Regex("^skystream://(.+)$", RegexOption.IGNORE_CASE).find(t)?.let { m -> return listAddresses("https://" + m.groupValues[1].removePrefix("https://").removePrefix("http://")) }
    val link = Regex("^(cloudstreamrepo://|https?://cs\\.repo/\\??)").find(t)
    if (link != null) return listOf(safe(t.substring(link.range.last + 1)))
    if (Regex("^!?[A-Za-z0-9_-]+$").matches(t)) {
        fun short(c: String) = if (c.startsWith("!")) "https://py.md/${c.drop(1)}" else "https://cutt.ly/$c"
        // Codes mind their capitals; keyboards add one at the start.
        val own = listOf(short(t), short(t.lowercase()))
        return (if (sky && !t.startsWith("!")) listOf("https://cutt.ly/sky-$t", "https://cutt.ly/sky-${t.lowercase()}") + own else own).distinct()
    }
    // The old list of manga extensions, beside which the new one is.
    if (t.endsWith("/index.min.json")) return listOf(safe(t.removeSuffix("index.min.json") + "index.pb"), safe(t))
    // A list of a Kotatsu plugin's sites, or where its sources are written: the plugin.
    KotatsuParts.plugin(t)?.let { return listOf(it) }
    return listOf(safe(t))
}

/**
 * Whether two addresses are the same list of manga extensions: its index.pb, its index.min.json or the folder they're in (as a
 * Mihon backup says it), and GitHub's file by any of its addresses (raw, refs/heads, github.com's raw or blob, jsDelivr).
 */
fun sameMangaList(a: String, b: String) = mangaListKey(a) == mangaListKey(b)
internal fun mangaListKey(url: String): String {
    var u = url.trim().substringBefore('?').substringBefore('#').substringAfter("://").trimEnd('/').lowercase()
    for (end in listOf("/index.pb", "/index.min.json", "/index.json")) if (u.endsWith(end)) { u = u.removeSuffix(end); break }
    val p = u.split('/')
    fun gh(owner: String, repo: String, rest: List<String>): String {
        val r = if (rest.firstOrNull() == "refs" && rest.getOrNull(1) == "heads") rest.drop(2) else rest
        return (listOf("gh", owner, repo) + r).joinToString("/")
    }
    return when {
        p[0] == "raw.githubusercontent.com" && p.size >= 3 -> gh(p[1], p[2], p.drop(3))
        p[0] == "github.com" && p.size >= 4 && p[3] in setOf("raw", "blob") -> gh(p[1], p[2], p.drop(4))
        p[0] == "cdn.jsdelivr.net" && p.getOrNull(1) == "gh" && p.size >= 4 -> p[3].split('@').let { gh(p[2], it[0], listOfNotNull(it.getOrNull(1)) + p.drop(4)) }
        else -> u
    }
}

/**
 * Whether [now], read where [had] was, is only what was left there as the list moved or closed ("Outdated App", "Update to
 * Mihon"): a few extensions, none of them any it had. What was had stays then, rather than every extension of it going.
 */
fun leftBehind(had: Repo, now: Repo): Boolean {
    if (!had.manga || !now.manga || now.plugins.size > 3 || had.plugins.size <= now.plugins.size) return false
    val names = had.plugins.mapTo(HashSet()) { it.internalName }
    return now.plugins.none { it.internalName in names }
}

/** A list of Tachiyomi (Mihon) manga extensions, or of Aniyomi's anime ones (named alike), by its address. */
fun isMangaList(url: String) = url.substringBefore('?').let { it.endsWith(".pb") || it.endsWith("/index.min.json") }

@Serializable @Immutable
data class Title(
    val name: String, val url: String, val source: String, val poster: String? = null, val posterHeaders: Map<String, String>? = null,
    val type: String? = null, val year: Int? = null, val score: Double? = null, val quality: String? = null,
    /** "Dubbed", "Subbed" or both. */
    val dub: List<String>? = null,
    /**
     * What a Mihon extension keeps with it for itself (extensions-lib 1.6's memo: the name its page goes by), given back
     * whenever it is asked about the title: NovelSourcery's Kayn Scans can't open one without (GitHub issue 51).
     */
    val memo: JsonObject? = null,
    /** Its name as its site writes it, where the source gives [name] cut short: "Tantara (2026) Season 1 (P.1 - P.3) NetFlix : Dual-Audio (Hindi-Korean)…" (issue 53). */
    val full: String? = null,
) {
    val key get() = "$source|$url"
    /** Its name as its site writes it, as far as that is known. */
    val whole get() = full ?: name
}

private val linkIn = Regex("\"(?:url|link|href|page)\"\\s*:\\s*\"(https?://[^\"]+)\"")
/**
 * Its page on the site its source takes it from, to open in the browser: its address there, or where an extension keeps that inside more (JSON), the link in it.
 * Only an extension's titles: see [Store.sitePage].
 */
val Title.siteAddress: String? get() = url.takeIf { it.startsWith("https://") || it.startsWith("http://") }
    ?: linkIn.find(url)?.groupValues?.get(1)?.replace("\\/", "/")

/** CloudStream's names for how good a copy is, as short as it shows them. */
fun qualityTag(q: String?): String? = when (q) {
    null, "" -> null
    "FourK", "UHD" -> "4K"; "HD", "HQ" -> "HD"; "BlueRay" -> "BLURAY"; "WebRip" -> "WEB"; "HdCam" -> "HDCAM"
    "Cam", "CamRip", "Telesync", "Telecine", "WorkPrint" -> "CAM"
    else -> q.uppercase()
}
fun dubTag(dub: List<String>?): String? = listOfNotNull("DUB".takeIf { dub?.contains("Dubbed") == true }, "SUB".takeIf { dub?.contains("Subbed") == true }).joinToString(" · ").ifEmpty { null }

@Serializable @Immutable data class Row(val name: String, val items: List<Title>, val section: String? = null, val more: Boolean = false)
/** Rows of one name told apart ("Movies", "Movies (2)"), as Home finds each by its name and two of one close the app: two libraries of a Plex server, a source's own two. */
fun List<Row>.apart(): List<Row> {
    if (distinctBy { it.name }.size == size) return this
    val taken = mapTo(HashSet()) { it.name }; val seen = HashSet<String>()
    return map { r -> if (seen.add(r.name)) r else { var n = 2; while (!taken.add("${r.name} ($n)")) n++; r.copy(name = "${r.name} ($n)") } }
}

@Immutable data class Episode(val name: String?, val season: Int?, val number: Int?, val data: String, val poster: String?, val plot: String?, val dub: String?,
    /** When its source put it up (ms), where it says: a chapter's, which the library's Latest chapter goes by. */
    val date: Long? = null) {
    val label get() = name?.takeIf { it.isNotBlank() } ?: number?.let { tr("Episode {1}", it) } ?: tr("Play")
}

/** One of a title's cast; [id] is TMDB's, where the title is TMDB's; [voice], who speaks for [name] where that is a character. */
@Immutable data class Person(val name: String, val picture: String?, val role: String?, val id: String? = null, val voice: String? = null) {
    /** The one who played it. */
    val actor get() = voice ?: name
}

@Immutable data class Details(
    val title: Title, val plot: String?, val background: String?, val tags: List<String>, val minutes: Int?,
    val movieData: String?, val episodes: List<Episode>, val related: List<Title>, val cast: List<Person> = emptyList(),
    val status: String? = null, val airsNext: Boolean = false, val ids: Map<String, String> = emptyMap(),
    /** Who it is for, as its country rates it ("TV-MA", "M18", "PG-13"); its logo, the name as drawn for it. Where the source says. */
    val rating: String? = null, val logo: String? = null,
    /** Its trailers where its source names them: YouTube's pages, or videos' own addresses. */
    val trailers: List<String> = emptyList(),
    /** More that is known of it, each said as it is shown ("Studios" to "MAPPA"): AniList's, of an anime or a manga. */
    val facts: List<Pair<String, String>> = emptyList(),
    /** Its own other parts and stories (a sequel, a prequel, what it was made from), each with how it is related. */
    val family: List<Pair<String, Title>> = emptyList(),
    /** Not a title but a list of them (a website's service's, person's or category's page): opened as a page of them, its first page's. */
    val listing: List<Title>? = null,
) {
    /** The source says it is over, and announces nothing more. */
    val ended get() = status == "Completed" && !airsNext
}

@Serializable @Immutable data class Stream(val name: String, val url: String, val quality: Int, val type: String, val headers: Map<String, String>, val drm: Boolean,
    /** A torrent's file, by its name, where the add-on says which. */ val file: String? = null,
    /** Its sound in files of their own, beside the picture (Aniyomi's audio tracks, CloudStream's audioTracks), asked with the same headers. */ val audio: List<AudioFile> = emptyList(),
    /** What gave it, as the list of streams is narrowed by: an add-on, a scraper, an extension's server; null where none says. */ val from: String? = null,
    /** ClearKey's keys of a [drm] stream that comes with them (CloudStream's DrmExtractorLink: SkTech's live DASH), by their KID, both as hex. */ val keys: Map<String, String> = emptyMap(),
    /** How long its server took to give its list when last asked, in ms, where the source keeps that (a TVBox link's services); 0 where it doesn't say. */ val waits: Int = 0,
    /** A recording in HLS whose list any player may read once and keep (a TVBox link's): mpv is given the list as the app read it, not its address to read twice more. */ val wholeList: Boolean = false,
    /** An address of its own (caught in the Browser, pasted), not an extension's: kept without the engine being asked what an extension does to its requests. */ val plain: Boolean = false,
    /** Which of the person's sources gave it ([FirstSource.id]), where that is told apart: two may have one name. Null for a title's own source. */ val by: String? = null,
    /** Its file's size as its add-on says it beside the name (Stremio's videoSize); 0 where it doesn't. */ val bytes: Long = 0,
    /** Its name in the lines its add-on wrote it in ([linesSaid]), to be shown so where names are as given; null where it is one line, or [name] has them itself. All that is read from a name is read from [name]. */ val lines: String? = null)
@Serializable @Immutable data class AudioFile(val lang: String, val url: String)

private const val CLEARKEY = "e2719d58-a985-b3c9-781a-b030af78d30e"
/**
 * A link's ClearKey key by its KID, both as hex, from CloudStream's DrmExtractorLink (kid and key in base64, as its player's
 * ClearKey asks for them, or hex): played as SkyStream and CloudStream play it. Empty where it has no key or is another kind
 * (Widevine, PlayReady, from a licence server): no player here asks one.
 *
 * CloudStream's player writes the two into ClearKey's JSON as they are ({"kty":"oct","k":"<key>","kid":"<kid>"}), so an extension
 * gives several keys in one by writing the JSON between them into its key (CNCVerse's JioTV Plus: a channel's five, its video's
 * and its sound's): read as CloudStream's player reads them, every one.
 */
fun clearKeys(kid: String?, key: String?, uuid: String?): Map<String, String> {
    if (!uuid.isNullOrBlank() && !uuid.equals(CLEARKEY, true)) return emptyMap()
    if (key != null && ('"' in key || '"' in kid.orEmpty())) {
        val keys = runCatching {
            kotlinx.serialization.json.Json.parseToJsonElement("""{"keys":[{"kty":"oct","k":"$key","kid":"${kid.orEmpty()}"}]}""")
                .let { it as kotlinx.serialization.json.JsonObject }["keys"] as kotlinx.serialization.json.JsonArray
        }.getOrNull().orEmpty().mapNotNull { e ->
            fun field(n: String) = ((e as? kotlinx.serialization.json.JsonObject)?.get(n) as? kotlinx.serialization.json.JsonPrimitive)?.content
            val k = field("k")?.let(::keyHex) ?: return@mapNotNull null
            (field("kid")?.let(::keyHex) ?: "") to k
        }.toMap()
        if (keys.isNotEmpty()) return keys
    }
    val k = key?.let(::keyHex) ?: return emptyMap()
    return mapOf((kid?.let(::keyHex) ?: "") to k)
}
/** 16 bytes, written as hex (with or without dashes, as a UUID) or base64 (URL-safe or not, padded or not), as hex. */
@OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
internal fun keyHex(s: String): String? {
    val plain = s.trim().replace("-", "")
    if (plain.length == 32 && plain.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return plain.lowercase()
    val b64 = s.trim().replace('+', '-').replace('/', '_').trimEnd('=')
    val bytes = runCatching { kotlin.io.encoding.Base64.UrlSafe.withPadding(kotlin.io.encoding.Base64.PaddingOption.ABSENT_OPTIONAL).decode(b64) }.getOrNull() ?: return null
    if (bytes.size == 32) return bytes.decodeToString().takeIf { h -> h.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' } }?.lowercase()
    return bytes.takeIf { it.size == 16 }?.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
}
/**
 * A name as a site wrote it for its own page: "English &nbsp; <i class="fa fa-check"></i> 5" becomes "English 5".
 * Tags go, the commonest entities are read, and spaces are tidied.
 */
fun plainLabel(s: String): String {
    if ('<' !in s && '&' !in s) return s.trim()
    val text = entities(s.replace(Regex("<[^>]*>"), " "))
    return text.replace(Regex("\\s+"), " ").trim().ifEmpty { s.trim() }
}

private val MARKED = Regex("[\\\\*_`~#>\\[]|(?m)^\\s*[-=+]")
private val ESCAPED = Regex("\\\\([\\\\`*_{}\\[\\]()#+\\-.!|~<>=:&])")
private val MARKDOWN = listOf(
    // A picture, a link (its words stay), a line drawn across, a heading's marks, a quote's, a list's.
    Regex("!\\[[^\\]\\n]*\\]\\([^)\\s]*\\)") to "", Regex("\\[([^\\]\\n]+)\\]\\([^)\\s]*(?: \"[^\"\\n]*\")?\\)") to "$1",
    Regex("(?m)^[ \\t]*(?:(?:-[ \\t]*){3,}|(?:\\*[ \\t]*){3,}|(?:_[ \\t]*){3,}|={3,}[ \\t]*)$") to "",
    Regex("(?m)^[ \\t]*#{1,6}[ \\t]+") to "", Regex("(?m)^[ \\t]*>[ \\t]+") to "", Regex("(?m)^[ \\t]*[-*+][ \\t]+") to "• ",
    // Bold, struck, slanted, code: only where a pair holds words, so "5 * 3 * 2" and a_name_so stay.
    Regex("\\*\\*(?=\\S)([^\\n]+?)(?<=\\S)\\*\\*") to "$1", Regex("(?<!\\w)__(?=\\S)([^\\n]+?)(?<=\\S)__(?!\\w)") to "$1", Regex("~~(?=\\S)([^\\n]+?)(?<=\\S)~~") to "$1",
    Regex("(?<![\\w*])\\*(?=[^\\s*])([^*\\n]+?)(?<=\\S)\\*(?![\\w*])") to "$1", Regex("(?<!\\w)_(?=[^\\s_])([^_\\n]+?)(?<=\\S)_(?!\\w)") to "$1", Regex("`([^`\\n]+)`") to "$1",
)
/** [s] without Markdown's marks, its words as they are: Mihon's extensions write their descriptions so ("**Type:** Web Novel", GitHub issue 51). */
fun unmarked(s: String): String {
    if (!MARKED.containsMatchIn(s)) return s
    // What is escaped is a letter of its own: held aside in characters no text has.
    val held = s.replace("\r\n", "\n").replace(ESCAPED) { m -> (0xE000 + m.groupValues[1][0].code).toChar().toString() }
    val read = MARKDOWN.fold(held) { t, (mark, words) -> t.replace(mark, words) }
    return buildString(read.length) { for (c in read) append(if (c.code in 0xE000..0xE07F) (c.code - 0xE000).toChar() else c) }.trim()
}

/** HTML's commonest entities read: &amp; as &, &nbsp; as a space, &#233; as é. */
fun entities(s: String): String = if ('&' !in s) s else s
    .replace(Regex("&(nbsp|#160|#xa0);", RegexOption.IGNORE_CASE), " ")
    .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">")
    .replace(Regex("&#(\\d+);")) { m -> m.groupValues[1].toIntOrNull()?.takeIf { it in 32..0xFFFF }?.toChar()?.toString() ?: "" }
    .replace("&amp;", "&")

/**
 * A title's story as an extension gives it, HTML as CloudStream reads it: a line break ("<br>", a paragraph) as one,
 * kept as a new line (blank ones and the spaces around it gone); other tags go and entities are read
 * (LiveSports' "Category: Cricket<br>Event: …" shows Category and Event on lines of their own).
 */
fun plainPlot(s: String): String {
    val lines = if ('<' in s || '&' in s) s.replace(Regex("<\\s*(br|/p|/div|/li)\\s*/?>", RegexOption.IGNORE_CASE), "\n").split('\n').joinToString("\n") { plainLabel(it) } else s
    return lines.trim().replace(Regex("[ \\t]*\\n\\s*"), "\n")
}

@Serializable @Immutable data class Subtitle(val lang: String, val url: String, val headers: Map<String, String> = emptyMap(), val kind: String? = null, val note: String? = null,
    /** The stream it was given with, where an add-on says so: made for that file. */ val of: String? = null,
    /** Made for the stream about to play, as [forStream] judges: before the video's own tracks, which come before the rest. */ @kotlinx.serialization.Transient val near: Boolean = false)
@Immutable data class Streams(val links: List<Stream>, val subtitles: List<Subtitle>, /** There are others to look in, not asked yet. */ val more: Boolean = false,
    /** Where the person's own server says it was left (in its other apps); 0 for the start. */ val resumeMs: Long = 0)

@Serializable @Immutable
data class Progress(val title: Title, val data: String, val episode: String? = null, val positionMs: Long, val durationMs: Long, val at: Long,
    val season: Int? = null, val number: Int? = null, val art: String? = null,
    val caughtUp: Boolean = false, val newEpisode: Boolean = false, val statusKnown: Boolean = false, val checkedAt: Long = 0,
    /** A manga's page taller than the screen: how far down it (0 to 1) it was left. */
    val within: Float = 0f,
    /** The title's own wide picture (its page's background), beside [art], the episode's, which comes first where there is one. */
    val backdrop: String? = null,
    /** The category it was started in from Explore ([Media]'s name): its Keep watching is that one's, whatever its source's ([Store.mediaOf]). */
    val media: String? = null,
    /** The subtitle the person picked for this title, by its name ("" is off): on again whenever it is gone on with, whatever their language is; null: as set. */
    val subtitle: String? = null,
    /** Its chapter's (or episode's) address at its source, brought from a backup, until its page is seen ([unplaced], [placed]). */
    val address: String? = null)

@Serializable
data class Saved(
    val addons: List<Addon> = emptyList(), val nuvio: List<NuvioList> = emptyList(),
    val checkedAt: Long = 0,
    val repos: List<Repo> = emptyList(), val installed: List<Installed> = emptyList(), val currentSource: String? = null,
    val library: List<Title> = emptyList(), val history: List<Progress> = emptyList(),
    /** The person's own lists, besides My list. */
    val collections: List<OwnList> = emptyList(),
    /** My list's planners: All ("mine") and each category ("mine:Films"), its order and how it opens, once the person chose ([myPlan]). */
    val plans: List<OwnList> = emptyList(),
    /** How far into each episode, by title and episode: 1 is watched. */
    val marks: Map<String, Map<String, Float>> = emptyMap(),
    /** What was searched for, newest first. */
    val searches: List<String> = emptyList(),
    /** Sources known to have categories. */
    val categorised: Set<String> = emptySet(),
    /** Whose the list and history here are; the others' are in files of their own. */
    val profiles: List<Profile> = emptyList(), val profile: String = MAIN, val askProfile: Boolean = true,
    val prefs: Prefs = Prefs(), val keys: Keys = Keys(),
    /** Which title a person said this is, by title key: for its subtitles and skips. */
    val matches: Map<String, Match> = emptyMap(),
    /** Sharper posters found for titles of My list ([Store.findCovers]), by title key: TMDB's or AniList's; "" where none is surely the same title. This device's. */
    val covers: Map<String, String> = emptyMap(),
    /** Which way of looking [covers]' "" were found none by ([COVERS_ASKED]): those of an older one are looked for again, once. */
    val coversAsked: Int = 0,
    /** Titles whose source's own poster the person keeps, by title key, rather than a sharper one. */
    val ownCovers: Set<String> = emptySet(),
    /** The person's own media servers (Jellyfin, Emby, Plex, shares): each a source. Their passwords are kept apart. */
    val servers: List<MediaServer> = emptyList(),
    /** TVs and computers this person's phones control, added with their code ([RemoteScreen]), by their line. Those of their own sync need none. */
    val remotes: Map<String, RemoteScreen> = emptyMap(),
    /** Live TV's playlists (.m3u), by address or kept from a file. */
    val playlists: List<Playlist> = emptyList(),
    /** The channels of Favourites and the person's groups as they were last seen, by title key: one its playlist no longer lists stays ([LiveTv.keptHere]). */
    val liveKept: Map<String, Channel> = emptyMap(),
    /** The profile's music: liked songs, playlists, artists, played lately. */
    val music: MusicSaved = MusicSaved(),
    /** Lists of music sources added by address, and the sources turned on from them. */
    val musicLists: List<MusicList> = emptyList(), val musicPlugins: List<MusicPlugin> = emptyList(),
    /** This device's own name for what it counts of watching ([watched]): made here, never taken from a backup. */
    val here: String = "",
    /** The stream each title last played with, by "profile|title key", for the next episode to go for ([sameAs]): its name and quality, never its link. */
    val picks: Map<String, Picked> = emptyMap(),
    /** What each profile has finished (Completed), by "profile|title key": films seen to the end or marked watched, shows to their last episode or marked completed. */
    val done: Map<String, Done> = emptyMap(),
    /** Each profile's bookmarks, by "profile|title key|place" ([bookmarkPlace]): a manga's page, a novel's paragraph, a moment of a video. */
    val bookmarks: Map<String, Bookmark> = emptyMap(),
    /** Each profile's novels' glossaries, a word each, by "profile|title key|place" ([termPlace]). */
    val glossary: Map<String, Term> = emptyMap(),
    /** What each profile said of a title For you suggested ([ForYou]), by "profile|title key": not interested, or more like it. */
    val taste: Map<String, Taste> = emptyMap(),
    /** What each profile said of a source's title for one looked for ([PlaceMark]), by "profile|the title ([filmKey])|the source's title": another film, the right one. */
    val placeMarks: Map<String, PlaceMark> = emptyMap(),
    /** The profiles that turned For you off (Settings, Home rows): nothing is suggested to them, nor TMDB and AniList asked. On by default. */
    val forYouOff: Set<String> = emptySet(),
    /** The profiles that closed Home's card to rate what they watched (Rate.kt): it stays closed. */
    val rateAway: Set<String> = emptySet(),
    /** How long each profile has watched, in milliseconds, by "profile|device": each device counts its own, so none overwrites another's. */
    val watched: Map<String, Long> = emptyMap(),
    /** How long each profile has listened (music, radio, audiobooks), in milliseconds, by "profile|device", as [watched]. */
    val listened: Map<String, Long> = emptyMap(),
    /** What each profile has done that frames count, by "profile|device", as [watched] (Frames.kt). */
    val tallies: Map<String, FrameTally> = emptyMap(),
    /** Each profile's frame and moving picture, and those it has got and been told of, by profile. */
    val looks: Map<String, FrameLook> = emptyMap(),
    /** The StreamLah team as the server last said (a friend key to "founder" or "moderator"), and each profile's own key here:
     * a cache of this device's, not synced, for team frames to be checked without the network. */
    val team: Map<String, String> = emptyMap(), val ownKeys: Map<String, String> = emptyMap(),
    /** Frames the server says were given by hand (a friend key to their ids), as last heard: this device's, not synced;
     * once got they are in [looks], which is. */
    val given: Map<String, List<String>> = emptyMap(),
    /** The other profiles' own settings ([own]: how each watches and reads, its Home, its language), by profile, as each was left; the one in use's are [prefs]. */
    val ownPrefs: Map<String, String> = emptyMap(),
    /** The other profiles' own part of Live TV ([liveOwn]: their favourites, groups and row on Home), by profile, as each was left; the one in use's is in [prefs]. */
    val ownLive: Map<String, String> = emptyMap(),
    /** The Browser's tabs open on this device, by profile (BrowserTabs.kt): back as they were when the Browser opens again. */
    val tabs: Map<String, OpenTabs> = emptyMap(),
    /** The tabs open on the profiles' other devices, as sync last said ([tabsKey] to [tabsEntry]'s words): listed, never opened by themselves. */
    val tabsElsewhere: Map<String, String> = emptyMap(),
    /** The parts of the app that are off on this device ([Feature]'s names; one this app doesn't know stays): in its backups, never synced. */
    val featuresOff: Set<String> = emptySet(),
)

/** A stream a title played with, as the next episode looks for it on any device ([Saved.picks]): what its name and quality say, and when. */
/** [from]: the other source it was found in ([Store.elsewhere]), where it wasn't the title's own; asked first for the next episode. [chosen]: the person picked it; false too for one kept before this was known. */
@Serializable data class Picked(val name: String, val quality: Int = 0, val torrent: Boolean = false, val at: Long = 0, val from: String? = null, val chosen: Boolean = false) {
    /** To be matched against a list ([sameAs]): it has no address of its own. */
    fun stream() = Stream(name, "", quality, if (torrent) TORRENT else "VIDEO", emptyMap(), false)
}
/**
 * A title finished ([Saved.done]): itself as it was, so it shows where it is in no list; when it was last finished, how many times,
 * how many episodes it had (0 for a film), and whether the show was still airing then (caught up: Up to date).
 */
@Serializable data class Done(val title: Title, val at: Long, val times: Int = 1, val episodes: Int = 0, val airing: Boolean = false) {
    val film get() = episodes == 0
}
/** A title and what the profile said of it ([Saved.taste]): [like] it likes it, else it didn't or isn't interested; when. */
@Serializable data class Taste(val title: Title, val at: Long, val like: Boolean = false,
    /** Neither liked nor not (Skip, in [Screen.Rate]): only not asked about again. Kept with [like], so an app from before this doesn't take it for not liked. */ val skip: Boolean = false)
/** The most [Saved.taste] kept: the newest. */
const val TASTE_MOST = 2000
/**
 * A place kept ([Saved.bookmarks]): the title as it was, the chapter or episode ([data], its [name], [season] and [number]) and where in it:
 * a manga's [page] (0 the first) and how far down it ([within]); a novel's paragraph ([page]), how far into the chapter that is ([within]) and its first [words];
 * a video's moment ([ms]). The person's own [note]; when it was made ([at]) and last changed ([changed]: the newest wins).
 */
@Serializable data class Bookmark(
    val title: Title, val data: String, val name: String? = null, val season: Int? = null, val number: Int? = null,
    val page: Int = 0, val within: Float = 0f, val ms: Long = 0, val words: String? = null,
    val note: String = "", val at: Long = 0, val changed: Long = 0,
    /** A novel's words highlighted, from [page]'s paragraph on: [words] are theirs then. None: the paragraph kept alone. */ val mark: MarkedWords? = null,
) {
    val manga get() = title.type == MangaParts.KIND
    val novel get() = title.type == NovelParts.KIND
    val video get() = !manga && !novel
    /** Its chapter or episode, to be opened. */
    fun episode() = Episode(name, season, number, data, null, null, null)
}
/** Words highlighted: from the character [from] of the bookmark's paragraph up to [to] of paragraph [last] (the same one, or one after it). */
@Serializable data class MarkedWords(val from: Int, val last: Int, val to: Int, /** Its pen's colour ([Pen.key]): none, the first, as all were before there were more. */ val ink: String = "")
/** Where a bookmark is, within its title: its chapter or episode and its page, paragraph or second. Two kept at the same place are one. */
fun bookmarkPlace(b: Bookmark) = md5(b.data).take(12) + "@" + if (b.video) "${b.ms / 1000}s" else b.mark?.let { "${b.page}:${it.from}-${it.last}:${it.to}" } ?: "${b.page}"
/** The most [Saved.bookmarks] kept: the newest. */
const val BOOKMARKS_MOST = 3000
/** The most [Saved.done] kept: the newest. */
const val DONE_MOST = 3000
/** The most [Saved.picks] kept: the newest. */
const val PICKS_MOST = 400
