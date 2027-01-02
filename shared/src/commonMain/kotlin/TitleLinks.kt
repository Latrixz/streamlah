package com.streamlah

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import androidx.compose.ui.unit.dp

/**
 * A title sent by link, to anyone in any chat app: what it is, and where it is, so that it opens at its page on the other's
 * device. [source]: its source's name, the same everywhere; [repo] and [plugin]: the list its extension came from and its name
 * there, for one who hasn't it to install it. [byId]: a Stremio add-on's or Nuvio's, [url] its kind and id ("movie|tt123"),
 * [imdb] its IMDb id where that is another. [site]: the website it is on, one added by its address.
 * Kept by StreamLah Assistant under a code of six letters (bot/title.js).
 */
@Serializable data class TitleLink(
    val name: String = "", val year: Int? = null, val type: String? = null, val poster: String? = null, val url: String = "", val source: String = "",
    val repo: String? = null, val plugin: String? = null, val byId: Boolean = false, val imdb: String? = null, val site: String? = null,
) {
    /** What an install or an add-on's lookup asks about it, as a watch party's title is. */
    fun media() = PartyMedia(name, source, url, "", year, poster, type == "Movie" || type == "AnimeMovie", repo = repo, plugin = plugin, byId = byId, imdb = imdb)
    fun title(at: String = url, on: String = source) = Title(name, at, on, poster, type = type, year = year)
}

/** A shared title's code from its link, or as it is; null for anything else. */
fun titleCode(raw: String?): String? = packCode(raw?.trim()?.let { t -> val i = t.indexOf("/title/", ignoreCase = true); if (i >= 0) t.drop(i + 7).substringBefore('#') else t })

/** Whether [t] can be sent by link: not a channel, a file or an address of the person's own, nor anything in a private space. */
fun shareable(store: Store, t: Title) = store.space == null && t.name.isNotBlank() && t.type != "Live" && t.source != DIRECT && !t.ownBook && t.source != LIVE && t.source != TRAILER

/** Where an add-on's posters may be sent from: elsewhere their address may carry the person's own key (a rating-poster service's). */
private val openPosters = setOf("image.tmdb.org", "images.metahub.space", "live.metahub.space", "s4.anilist.co", "media.kitsu.io", "media.kitsu.app", "cdn.myanimelist.net", "m.media-amazon.com")

/** What a link says of [t]: of one on the person's own media server only its name, year and kind, as its address and pictures are theirs alone. */
fun Store.titleLink(t: Title): TitleLink {
    val bare = TitleLink(t.name, t.year, t.type)
    val poster = t.poster?.takeIf { (it.startsWith("https://") || it.startsWith("http://")) && !mayHoldKeys(it) }
    if (t.explored) return bare.copy(poster = poster, url = t.url, source = t.source)
    val s = source(t.source) ?: return bare
    if (s.server != null) {
        val m = saved.servers.firstOrNull { it.id == s.server && it.kind == ServerKind.Website } ?: return bare
        return if (mayHoldKeys(m.address)) bare else bare.copy(poster = poster, url = t.url, source = s.name, site = m.address)
    }
    if (s.addon != null) return bare.copy(poster = poster?.takeIf { it.substringAfter("://").substringBefore('/') in openPosters }, url = t.url, source = s.name, byId = true, imdb = imdbOf(t))
    val from = saved.installed.firstOrNull { it.key == s.plugin }
    val repo = from?.repo?.takeIf { !mayHoldKeys(it) }
    return bare.copy(poster = poster, url = t.url, source = s.name, repo = repo, plugin = from?.info?.internalName?.takeIf { repo != null })
}

/** The title a link says, on a source of this device's; null where it has none of them. */
fun Store.linkedHere(l: TitleLink): Title? {
    if (l.url.isEmpty()) return null
    if (l.source == TMDB || l.source == ANILIST || l.source == BAKA) return l.title()
    if (l.byId) return byIdHere(l.media()).firstOrNull()?.let { l.title(it.url, it.source) }
    if (l.site != null) return servers.firstOrNull { it.kind == ServerKind.Website && it.address.trimEnd('/') == l.site.trimEnd('/') }?.let { l.title(on = it.sourceId) }
    // Two extensions may each have a source of that name: the one it was sent from first.
    val named = sources.filter { it.addon == null && it.server == null && it.name == l.source }
    val s = named.firstOrNull { s -> l.plugin != null && saved.installed.any { it.key == s.plugin && it.info.internalName == l.plugin } } ?: named.firstOrNull() ?: return null
    return l.title(on = s.id)
}

object TitleLinks {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false; encodeDefaults = false }
    fun link(code: String) = "$ASSISTANT/title/$code"
    /** What is sent: its name, then the link alone on a line, as chat apps make a link of it only so. */
    fun message(l: TitleLink, code: String) = (if (l.year != null) "${l.name} (${l.year})" else l.name) + "\n" + link(code)

    /** The title kept by StreamLah Assistant: its code, or why it couldn't be. */
    suspend fun make(platform: Platform, l: TitleLink): Pair<String?, String?> = answered(tr("The link couldn't be made. Try again")) {
        val a = platform.send("$ASSISTANT/title", mapOf("content-type" to "application/json"), json.encodeToString(l))
        val o = runCatching { Json.parseToJsonElement(a.text).jsonObject }.getOrNull()
        val code = titleCode(o?.get("code")?.jsonPrimitive?.contentOrNull)
        if (a.ok && code != null) code to null
        else null to if (a.code == 429) tr("Too many links made from here. Try again in an hour") else tr("The link couldn't be made. Try again")
    }
    /** The title kept under [code], or why it can't be had. */
    suspend fun read(platform: Platform, code: String): Pair<TitleLink?, String?> = answered(tr("The title can't be reached. Try again")) {
        val a = platform.send("$ASSISTANT/title/$code.json", emptyMap(), null)
        if (a.code == 404) null to tr("That link is over, or isn't whole. Ask for it again")
        else runCatching { json.decodeFromString<TitleLink>(a.text) }.getOrNull()?.takeIf { a.ok && it.name.isNotBlank() }?.let { it to null } ?: (null to tr("The title can't be reached. Try again"))
    }
    private suspend fun <T> answered(failed: String, ask: suspend () -> Pair<T?, String?>): Pair<T?, String?> =
        try { withTimeout(20_000) { ask() } } catch (_: TimeoutCancellationException) { null to failed } catch (e: CancellationException) { throw e } catch (_: Throwable) { null to failed }
}

/** Sends [t] by link: with the phone's own way of sharing, copied on a computer, as a picture to scan on a television. */
fun shareTitle(store: Store, nav: Nav, t: Title) {
    store.scope.launch {
        val l = store.titleLink(t)
        val making = tr("Making the link").also { store.notice = it }
        val (code, why) = TitleLinks.make(store.platform, l)
        if (store.notice == making) store.notice = null
        if (code == null) { store.notice = why; return@launch }
        val said = TitleLinks.message(l, code)
        if (store.platform.sharesText && store.platform.shareText(said)) return@launch
        if (!store.platform.isTv && store.platform.copy(said)) { store.notice = tr("Link copied"); return@launch }
        nav.sheet = scanTitle(t.name, code)
    }
}

/** A title's link as a picture for a phone's camera, where nothing can be sent or copied: a television. */
internal fun scanTitle(name: String, code: String) = menuOf(name, tr("Scan it with a phone to send it on"), listOf(Doing(tr("Done"), Icons.check) {}), main = true) { QrPicture(TitleLinks.link(code), 148.dp) }

/** A title's link followed: its page where its source is here, else a question whether to install the extension it is on, or a search for its name. */
fun openTitleLink(store: Store, nav: Nav, code: String) {
    store.scope.launch {
        val (l, why) = TitleLinks.read(store.platform, code)
        if (l == null) store.notice = why else showLinked(store, nav, l)
    }
}

internal fun showLinked(store: Store, nav: Nav, l: TitleLink) {
    fun open(): Boolean {
        val t = store.linkedHere(l) ?: return false
        if ((nav.stack.lastOrNull() as? Screen.DetailsOf)?.title?.key != t.key) nav.push(Screen.DetailsOf(t))
        return true
    }
    if (open()) return
    val repo = l.repo
    // Nothing of it to install: its name looked for on every source.
    if (repo == null || l.plugin == null) { nav.searchEverywhere(store, l.name); return }
    nav.sheet = menuOf(l.name, listOfNotNull(l.type?.let(::typeName), l.year?.toString()).joinToString("  ·  ").ifEmpty { null }, listOf(
        Doing(tr("Install {1} and open it", l.source), Icons.download) {
            store.scope.launch {
                val doing = tr("Installing {1}", l.source).also { store.notice = it }
                val failed = store.installForParty(l.media(), guarded = true)
                if (store.notice == doing) store.notice = null
                if (failed != null) store.notice = failed else if (!open()) nav.searchEverywhere(store, l.name)
            }
        },
        Doing(tr("Search every source"), Icons.search) { nav.searchEverywhere(store, l.name) },
    ), main = true, over = tr("Shared with you"), note = tr("{1} isn't on your sources. It comes from {2}; install only what you trust.", l.name, listPlace(repo)), art = posterArt(l.title()))
}
