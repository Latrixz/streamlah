package com.streamlah

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** One extension or music source of a shared set: its file's name (or id), and the name it shows. */
@Serializable data class PackName(val id: String = "", val name: String = "")
/** A list of a shared set (of extensions of [kind], of music sources), an add-on, a Nuvio list, a playlist or a website: its address and name; a website's with what was found of it ([site]). */
@Serializable data class PackItem(val url: String, val name: String = "", val kind: String = "", val plugins: List<PackName> = emptyList(), val site: SiteMap? = null)

/**
 * A shared set of extensions (Settings, Share extensions): what one person chose of theirs, for another to install with one
 * link. Only addresses and names: never an extension's own settings, a sign-in or a key. Kept by StreamLah Assistant under a
 * code of six letters ([Packs]); a link to it opens the page where the other chooses what to take ([TakePackPage]).
 */
@Serializable data class Pack(
    val name: String = "", val lists: List<PackItem> = emptyList(), val addons: List<PackItem> = emptyList(), val nuvio: List<PackItem> = emptyList(),
    val music: List<PackItem> = emptyList(), val live: List<PackItem> = emptyList(), val websites: List<PackItem> = emptyList(), val code: String? = null,
) {
    val empty get() = lists.isEmpty() && addons.isEmpty() && nuvio.isEmpty() && music.isEmpty() && live.isEmpty() && websites.isEmpty()
    /** A key for each thing in it that can be chosen ([chosen]). */
    val keys: Set<String> get() = buildSet {
        for (l in lists) { add(packListKey(l.url)); l.plugins.forEach { add(packExtensionKey(l.url, it.id)) } }
        for (l in music) { add(packMusicKey(l.url)); l.plugins.forEach { add(packMusicSourceKey(l.url, it.id)) } }
        addons.forEach { add(packAddonKey(it.url)) }; nuvio.forEach { add(packNuvioKey(it.url)) }; live.forEach { add(packLiveKey(it.url)) }
        websites.forEach { add(packSiteKey(it.url)) }
    }
    /** Only what is in [chosen]: a list with none of its extensions still goes, as a list. */
    fun chosen(chosen: Set<String>) = copy(
        lists = lists.filter { packListKey(it.url) in chosen }.map { l -> l.copy(plugins = l.plugins.filter { packExtensionKey(l.url, it.id) in chosen }) },
        music = music.filter { packMusicKey(it.url) in chosen }.map { l -> l.copy(plugins = l.plugins.filter { packMusicSourceKey(l.url, it.id) in chosen }) },
        addons = addons.filter { packAddonKey(it.url) in chosen }, nuvio = nuvio.filter { packNuvioKey(it.url) in chosen }, live = live.filter { packLiveKey(it.url) in chosen },
        websites = websites.filter { packSiteKey(it.url) in chosen },
    )
    /** How many lists (of every kind, and playlists) and extensions (and add-ons, music sources) it has. */
    val listCount get() = lists.size + nuvio.size + music.size + live.size
    val extensionCount get() = lists.sumOf { it.plugins.size } + music.sumOf { it.plugins.size } + addons.size
    /** In a few words: "3 lists, 24 extensions, 2 websites". */
    val says get() = listOfNotNull(listCount.takeIf { it > 0 }?.let { counted(it, "list") }, extensionCount.takeIf { it > 0 }?.let { counted(it, "extension") },
        websites.size.takeIf { it > 0 }?.let { counted(it, "website") }).joinToString(listComma())
}

fun packListKey(url: String) = "l|$url"
fun packExtensionKey(url: String, id: String) = "e|$url|$id"
fun packMusicKey(url: String) = "m|$url"
fun packMusicSourceKey(url: String, id: String) = "s|$url|$id"
fun packAddonKey(url: String) = "a|$url"
fun packNuvioKey(url: String) = "n|$url"
fun packLiveKey(url: String) = "t|$url"
fun packSiteKey(url: String) = "w|$url"

/** The kind of a list, as the Extensions page has them: a list of Tsundoku's novels (Mihon's kind) is with the novels. */
fun kindOfList(r: Repo) = when { r.kotatsu -> Kind.Kotatsu; r.aidoku -> Kind.Aidoku; r.yorin -> Kind.Yorin; r.sora -> Kind.Sora; r.vega -> Kind.Vega; r.myo -> Kind.Mangayomi; r.anime -> Kind.Aniyomi; r.hostNovel -> Kind.Novels; r.manga -> Kind.Manga; r.novel -> Kind.Novels; r.sky -> Kind.SkyStream; else -> Kind.CloudStream }

/**
 * Everything of this profile's that can be shared: its lists of every kind with the extensions installed from them, its add-ons,
 * Nuvio lists, music sources and playlists by address, and its websites with what was found of them (not whether pop-ups are let through).
 */
fun Saved.pack(installedOf: (Repo) -> List<Installed>) = Pack(
    lists = repos.map { r -> PackItem(r.url, r.name, kindOfList(r).name, installedOf(r).map { PackName(it.info.internalName, it.info.name) }.distinctBy { it.id }) },
    addons = addons.map { PackItem(it.base + "/manifest.json", it.name) },
    nuvio = nuvio.map { PackItem(it.url, it.name) },
    music = musicLists.map { l -> PackItem(l.url, l.name, plugins = musicPlugins.filter { it.list == l.url }.map { PackName(it.info.id, it.info.name) }.distinctBy { it.id }) },
    live = playlists.filter { !it.kept }.map { PackItem(it.url, it.name) },
    websites = servers.filter { it.kind == ServerKind.Website }.map { PackItem(it.address, it.shown, site = it.site?.copy(popups = false)) },
)

/** A shared website's map as it may be kept here: only web addresses in it, no more rows than a site gives. */
fun SiteMap.taken(): SiteMap {
    fun web(u: String?) = u?.takeIf { it.startsWith("https://", true) || it.startsWith("http://", true) }
    fun row(r: SiteRow): SiteRow? = web(r.url)?.let { SiteRow(r.name.take(80), it, r.choices.take(120).mapNotNull { c -> web(c.url)?.let { u -> SiteRow(c.name.take(80), u) } }) }
    return copy(search = web(search), rows = rows.take(60).mapNotNull(::row), icon = web(icon), popups = false, api = api?.takeIf { it == TrpcSite.API })
}

/**
 * Whether an address may carry the person's own settings or keys: a configured Stremio add-on (torrentio's realdebrid=…,
 * AIOStreams' sealed settings), a playlist's username and password, a token. Such are left out of a set unless chosen.
 */
fun mayHoldKeys(url: String): Boolean {
    val u = url.trim()
    val rest = u.substringAfter("://", u)
    val place = rest.substringBefore('/').substringBefore('?')
    if ('@' in place) return true
    val query = rest.substringAfter('?', "").lowercase()
    if (Regex("(^|&)(user(name)?|pass(word)?|token|key|apikey|api_key|auth|secret|sid|session)=").containsMatchIn(query)) return true
    val path = rest.substringAfter('/', "").substringBefore('?').split('/').filter { it.isNotEmpty() && it != "manifest.json" }
    // Settings in its path (a=b|c=d), an account's id (a UUID), or a sealed blob (long, of letters of both cases and digits); not a repository's long-name-with-hyphens.
    return path.any { s -> '=' in s || '|' in s || "%7c" in s.lowercase() || "%3d" in s.lowercase() || Regex("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}").containsMatchIn(s) ||
        (s.length >= 32 && s.any { it.isDigit() } && s.any { it.isUpperCase() } && s.any { it.isLowerCase() }) }
}

/** What is chosen of a set at first, to share: everything but addresses that may carry keys. */
fun Pack.shareFirst() = keys - (lists.filter { mayHoldKeys(it.url) }.map { packListKey(it.url) } + addons.filter { mayHoldKeys(it.url) }.map { packAddonKey(it.url) } +
    nuvio.filter { mayHoldKeys(it.url) }.map { packNuvioKey(it.url) } + music.filter { mayHoldKeys(it.url) }.map { packMusicKey(it.url) } + live.filter { mayHoldKeys(it.url) }.map { packLiveKey(it.url) } +
    websites.filter { mayHoldKeys(it.url) }.map { packSiteKey(it.url) }).toSet()

/** A shared set's code from what was typed or pasted: "ABC 234", its link, or streamlah://pack?code=…; null for anything else. */
fun packCode(raw: String?): String? {
    val t = raw?.trim() ?: return null
    val c = (if ("/pack/" in t) t.substringAfter("/pack/") else if ("code=" in t) t.substringAfter("code=") else t).substringBefore('?').substringBefore('&').removeSuffix(".json").trimEnd('/')
    return c.uppercase().filter { it != ' ' && it != '-' }.takeIf { Regex("[A-HJ-NP-Z2-9]{6}").matches(it) }
}

object Packs {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false; encodeDefaults = false }
    fun link(code: String) = "$ASSISTANT/pack/$code"
    /** The set kept by StreamLah Assistant: its code, or why it couldn't be. */
    suspend fun make(platform: Platform, p: Pack, server: String = ASSISTANT): Pair<String?, String?> = try {
        val a = withTimeout(20_000) { platform.send("$server/pack", mapOf("content-type" to "application/json"), json.encodeToString(p.copy(code = null))) }
        val o = runCatching { Json.parseToJsonElement(a.text).jsonObject }.getOrNull()
        val code = packCode(o?.get("code")?.jsonPrimitive?.contentOrNull)
        if (a.ok && code != null) code to null else null to when (o?.get("error")?.jsonPrimitive?.contentOrNull) {
            "many" -> tr("Too many links made from here. Try again in an hour")
            "large" -> tr("That is too much for one link. Choose fewer")
            "empty" -> tr("Choose something to share first")
            else -> tr("The link couldn't be made. Try again")
        }
    } catch (e: CancellationException) { if (e is kotlinx.coroutines.TimeoutCancellationException) null to tr("The link couldn't be made. Try again") else throw e } catch (_: Throwable) { null to tr("The link couldn't be made. Try again") }

    /** The set kept under [code], or why it can't be had. */
    suspend fun read(platform: Platform, code: String, server: String = ASSISTANT): Pair<Pack?, String?> = try {
        val a = withTimeout(20_000) { platform.send("$server/pack/$code.json", emptyMap(), null) }
        if (a.code == 404) null to tr("That code wasn't found. Check it and try again")
        else runCatching { json.decodeFromString<Pack>(a.text) }.getOrNull()?.takeIf { a.ok && !it.empty }?.let { it to null } ?: (null to tr("The set can't be reached. Try again"))
    } catch (e: CancellationException) { if (e is kotlinx.coroutines.TimeoutCancellationException) null to tr("The set can't be reached. Try again") else throw e } catch (_: Throwable) { null to tr("The set can't be reached. Try again") }

    /** What to send with the link: its name and what it has, then the link alone on a line, as chat apps make a link of it only so. */
    fun message(p: Pack, code: String) = listOf(if (p.name.isNotBlank()) tr("Install {1} in Streamlah: {2}", p.name, p.says) else tr("Install my Streamlah extensions: {1}", p.says), tr("Code of the set: {1}", prettyParty(code)), link(code)).joinToString("\n")
}
