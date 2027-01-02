package com.streamlah

enum class Gives { List, Addon, Nuvio, Party, Music, Sync, Pair, Friend, Pack, Remote, Title, /** A copy of a playlist, and an invite to fill one together: all in the link, or its key ([PlaylistLinks]). */ Playlist, Fill, /** A sound for songs, and a look of Music's player: settings alone, all in the link ([ToneCode]). */ Sound, Look }
/** What a link asks for: a list (and extensions of it, "all" for every one), an add-on, or a list of scrapers. */
data class Link(val gives: Gives, val address: String, val plugins: List<String> = emptyList()) {
    val all get() = plugins.any { it.equals("all", true) }
    val question get() = when (gives) {
        Gives.Party -> tr("Join with this code?")
        Gives.Sync -> tr("Sync this device with your others?")
        Gives.Pair -> tr("Let that device sync with this one?")
        Gives.Friend -> tr("Send a friend request with this code?")
        Gives.Pack -> tr("Open this set of extensions?")
        Gives.Title, Gives.Playlist, Gives.Fill -> tr("Open")
        Gives.Sound, Gives.Look -> tr("Add {1}?", (if (gives == Gives.Sound) ToneCode.sound(address)?.let { it.name.ifEmpty { it.said } } else ToneCode.look(address)?.let { it.name.ifEmpty { it.style.scene.label } }).orEmpty())
        Gives.Remote -> tr("Control that screen from this phone?")
        Gives.Addon -> tr("Add this Stremio add-on?")
        Gives.Nuvio -> tr("Add this Nuvio list?")
        Gives.Music -> if (plugins.isEmpty()) tr("Add this list of music sources?") else tr("Add {1} to Music?", plugins.joinToString(", "))
        Gives.List -> if (all) tr("Install everything in this list?") else if (plugins.isEmpty()) tr("Add this list?") else tr("Install {1}?", plugins.joinToString(", "))
    }
    /** What is said under the question: what is in it, where that is more than its address. */
    val under get() = when (gives) { Gives.Sound -> ToneCode.sound(address)?.let(::soundSaid).orEmpty(); Gives.Look -> ToneCode.look(address)?.let(::lookSaid).orEmpty(); else -> address }
    val yes get() = if (gives == Gives.Sound || gives == Gives.Look) tr("Try it") else if (gives == Gives.Party || gives == Gives.Sync) tr("Join") else if (gives == Gives.Pair || gives == Gives.Remote) tr("Add") else if (gives == Gives.Friend) tr("Send request") else if (plugins.isEmpty()) tr("Add it") else tr("Install")
}

private fun plain(x: String): String {
    val out = ArrayList<Byte>(); var i = 0
    while (i < x.length) {
        val c = x[i]
        val hex = if (c == '%' && i + 2 < x.length) x.substring(i + 1, i + 3).toIntOrNull(16) else null
        if (hex != null) { out += hex.toByte(); i += 3 } else { out += (if (c == '+') " " else c.toString()).encodeToByteArray().toList(); i++ }
    }
    return out.toByteArray().decodeToString()
}

/**
 * streamlah://repo?url=…, streamlah://install?repo=…&plugin=A,B (or all), streamlah://addon?url=…, streamlah://nuvio?url=…,
 * streamlah://music?url=…&source=A,B (a list of music sources, and those to turn on: by id or name, or all),
 * streamlah://sync?code=123456 (a code a device that syncs shows, for this one to join with), streamlah://pair?pin=123456 (a device asking to be let in),
 * streamlah://friend?code=123456 or [FRIEND_LINK]123456 (a profile's code to be added as a friend),
 * streamlah://pack?code=ABC234 or StreamLah Assistant's /pack/ABC234 (a shared set of extensions, [Pack]),
 * streamlah://title?code=ABC234 or its /title/ABC234 (a title someone sent, [TitleLink]),
 * streamlah://playlist?code=ABC234&k=… or its /playlist/ABC234#… (a copy of a playlist), streamlah://fill?code=… or its /fill#… (an invite to fill one together: [PlaylistLinks]),
 * streamlah://sound?code=… and streamlah://look?code=…, or its /sound/… and /look/… (a sound for songs, a look of Music's player: [ToneCode]),
 * and the links of others: cloudstreamrepo://, https://cs.repo/, stremio://, nuvio://. Null for anything else.
 */
fun parseLink(raw: String): Link? {
    val t = raw.trim()
    val scheme = t.substringBefore("://", "").lowercase()
    when {
        scheme == "cloudstreamrepo" || Regex("^https?://cs\\.repo/.+", RegexOption.IGNORE_CASE).matches(t) -> return if (listAddresses(t).isEmpty()) null else Link(Gives.List, t)
        // Mihon's and Tachiyomi's links to a list of manga extensions: the address as given, what is beside it looked for as it is read.
        scheme in listOf("mihon", "tachiyomi", "aniyomi", "animetail", "anikku", "tsundoku", "komikku") && (t.contains("add-repo", true) || t.contains("extension-store", true)) -> return listAddresses(t).lastOrNull()?.let { Link(Gives.List, it) }
        // LNReader's to a list of its plugins.
        scheme == "lnreader" && t.contains("repo/add", true) -> return listAddresses(t).firstOrNull()?.let { Link(Gives.List, it) }
        scheme == "stremio" -> return Link(Gives.Addon, t)
        scheme == "nuvio" -> return Link(Gives.Nuvio, t)
        t.startsWith(FRIEND_LINK, true) -> return t.substringAfter('#').filter { it.isDigit() }.takeIf { it.length == 6 }?.let { Link(Gives.Friend, it) }
        "/p#" in t && (t.startsWith(PARTY_SERVER) || t.startsWith(OLD_PARTY_SERVER)) || t.startsWith("$ASSISTANT/party/") -> return partyCode(t)?.let { Link(Gives.Party, it) }
        t.startsWith("$ASSISTANT/pack/", true) -> return packCode(t)?.let { Link(Gives.Pack, it) }
        t.startsWith("$ASSISTANT/title/", true) -> return titleCode(t)?.let { Link(Gives.Title, it) }
        t.startsWith("$ASSISTANT/playlist/", true) -> return copyAddress(t.substringAfter("/playlist/").substringBefore('#'), t.substringAfter('#', ""))?.let { Link(Gives.Playlist, it) }
        t.startsWith("$ASSISTANT/fill#", true) -> return fillAddress(t.substringAfter('#'))?.let { Link(Gives.Fill, it) }
        t.startsWith("$ASSISTANT/sound/", true) -> return toneLink(Gives.Sound, t.substringAfter("/sound/"))
        t.startsWith("$ASSISTANT/look/", true) -> return toneLink(Gives.Look, t.substringAfter("/look/"))
        scheme != "streamlah" -> return null
    }
    val rest = t.substringAfter("://")
    val what = rest.substringBefore('?').trim('/').lowercase()
    val values = rest.substringAfter('?', "").split('&').filter { '=' in it }.associate { it.substringBefore('=').lowercase() to plain(it.substringAfter('=')).trim() }
    if (what == "party") return partyCode(values["code"])?.let { Link(Gives.Party, it) }
    if (what == "pack") return packCode(values["code"])?.let { Link(Gives.Pack, it) }
    if (what == "title") return titleCode(values["code"])?.let { Link(Gives.Title, it) }
    if (what == "playlist") return copyAddress(values["code"], values["k"])?.let { Link(Gives.Playlist, it) }
    if (what == "fill") return fillAddress(values["code"])?.let { Link(Gives.Fill, it) }
    if (what == "sound" || what == "look") return values["code"]?.let { toneLink(if (what == "sound") Gives.Sound else Gives.Look, it) }
    if (what == "friend") return values["code"]?.filter { it.isDigit() }?.takeIf { it.length == 6 }?.let { Link(Gives.Friend, it) }
    if (what == "remote") return values["code"]?.filter { it.isDigit() }?.takeIf { it.length == 6 }?.let { Link(Gives.Remote, it, listOfNotNull(values["k"]?.takeIf { k -> Regex("[A-Za-z0-9]{16,40}").matches(k) })) }
    if (what == "sync" || what == "pair") return (values["code"] ?: values["pin"])?.filter { it.isDigit() }?.takeIf { it.length == 6 }?.let { Link(if (what == "sync") Gives.Sync else Gives.Pair, it) }
    val address = (values["url"] ?: values["repo"])?.takeIf { it.isNotEmpty() } ?: return null
    // Only what can be a list's place: an address or a short code.
    if (Regex("\\s").containsMatchIn(address) || Regex("^(?!https?:|cloudstreamrepo:|stremio:|nuvio:)[a-z][a-z0-9+.-]*:(?!\\d)", RegexOption.IGNORE_CASE).containsMatchIn(address)) return null
    return when (what) {
        "repo", "list" -> Link(Gives.List, address)
        "install" -> Link(Gives.List, address, (values["plugin"] ?: values["plugins"]).orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(40))
        "addon" -> Link(Gives.Addon, address)
        "nuvio" -> Link(Gives.Nuvio, address)
        "music" -> Link(Gives.Music, address, (values["source"] ?: values["sources"]).orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(40))
        else -> null
    }
}

private fun toneLink(g: Gives, code: String): Link? { val c = code.substringBefore('?').substringBefore('#').trimEnd('/'); return Link(g, c).takeIf { (if (g == Gives.Sound) ToneCode.sound(c) else ToneCode.look(c)) != null } }

private fun letters(x: String) = x.lowercase().filter { it.isLetterOrDigit() }
/** The extensions a link names, by their file's name or the one shown. */
fun named(plugins: List<PluginInfo>, link: Link): List<PluginInfo> =
    if (link.all) plugins.filter { it.status != 0 } else link.plugins.mapNotNull { n -> plugins.firstOrNull { it.internalName.equals(n, true) } ?: plugins.firstOrNull { letters(it.name) == letters(n) && letters(n).isNotEmpty() } }.distinctBy { it.internalName }

private val tipPlace = Regex("(?:https?://)?(?:www\\.)?((?:buymeacoffee\\.com|ko-fi\\.com|patreon\\.com|paypal\\.me|buymeacoff\\.ee|saweria\\.co|trakteer\\.id|github\\.com/sponsors)/[A-Za-z0-9_.-]{2,40})")
/** A person's page for tips named in [text], as an address; null where there is none. */
fun tipLink(text: String): String? = tipPlace.findAll(text).map { it.groupValues[1].trimEnd('.', '-') }.firstOrNull { it.substringAfterLast('/').lowercase() !in setOf("www", "api", "widget", "button", "assets", "buttons", "js", "img", "posts", "join", "oauth2") }?.let { "https://$it" }
