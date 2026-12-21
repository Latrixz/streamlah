package com.streamlah

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/*
 * The Browser's tabs, as Chrome has them, on computers and phones (a television's Browser shows one site at a time): each tab a page,
 * or the start page where it is new ([OpenTab.url] empty). They are kept on the device ([Saved.tabs]) and come back when the Browser
 * opens again, the one that was in front loaded and the others asleep until they are chosen; they are listed on the profile's other
 * devices ([Saved.tabsElsewhere]), never opened there by themselves. A private space's are its own, in memory only.
 */

/** A tab: its page ([url], "" for a new tab's start page), its name and picture as the page gives them, and the pages before it (Back, the last first to go to);
 *  [pinned]: as Chrome's, small (its picture alone) and first, before the others. */
@Serializable @Immutable data class OpenTab(val id: Long, val url: String = "", val name: String = "", val pic: String? = null, val back: List<String> = emptyList(), val pinned: Boolean = false) {
    val fresh get() = url.isEmpty()
}

/** The tabs open, in the person's order; the one in front ([at], a tab's id); those closed lately, the newest last, for Bring back the closed tab. */
@Serializable @Immutable data class OpenTabs(val tabs: List<OpenTab> = emptyList(), val at: Long = 0, val closed: List<OpenTab> = emptyList()) {
    val front get() = tabs.firstOrNull { it.id == at } ?: tabs.lastOrNull()
}

/** As many bookmarks as are kept, and how many pages back each tab remembers. */
const val MARKS_MOST = 500
private const val BACK_MOST = 20
private const val CLOSED_MOST = 25

/** What is held of the tabs while the app runs: the pages awake, a private space's tabs, and whether the person closed the Browser with its cross. */
object BrowserSession {
    /** A private space's tabs: in memory only. */
    var privateTabs by mutableStateOf(OpenTabs())
    /** Each awake tab's page (its view), by the tab's id. */
    private val holders = HashMap<Long, Screen.Site>()
    /** The tabs woken, the longest ago first: the oldest go to sleep when there are more than a device keeps. */
    private val woken = ArrayList<Long>()
    /** Tabs whose page plays sound now (a 🔊 on the tab): kept awake. */
    val sounding = mutableStateMapOf<Long, Boolean>()
    /** Sites muted (Mute site), as [siteOf] knows them: every tab of theirs silent, while the app runs. */
    val muted = androidx.compose.runtime.mutableStateListOf<String>()
    /** A computer's menu of a tab (right-clicked or held on the strip): which, and where its tab is drawn. */
    var tabMenu by mutableStateOf<Pair<Long, androidx.compose.ui.geometry.Rect>?>(null)
    /** The Browser was closed with its cross: its start is shown when its tab is chosen again, not its tabs, until a site is opened. */
    var left by mutableStateOf(false)
    /** The tab switcher (a phone's) or the bookmarks page is open over the tabs: 0 none, 1 the tabs, 2 the bookmarks. */
    var over by mutableStateOf(0)
    /** The last id given: ids are the time they were made, each after the last. */
    private var last = 0L

    fun newId(now: Long): Long { last = maxOf(now, last + 1); return last }
    fun holder(t: OpenTab): Screen.Site = holders.getOrPut(t.id) { Screen.Site(t.url, t.id).also { it.earlier = t.back } }
    fun awake(id: Long) = holders[id]?.view != null
    /** [id] is in front: woken, and the oldest of the others put to sleep past [most] (not one playing sound). */
    fun woke(id: Long, most: Int) {
        woken.remove(id); woken.add(id)
        while (woken.size > most) { val old = woken.firstOrNull { it != id && sounding[it] != true } ?: break; sleep(old) }
    }
    fun sleep(id: Long) { woken.remove(id); sounding.remove(id); holders.remove(id)?.let { h -> h.view?.close(); h.view = null } }
    /** Every page let go (the Browser left, a space opened or locked): the tabs stay, asleep. */
    fun sleepAll() { holders.keys.toList().forEach(::sleep) }
    /** A space opened or locked: its tabs gone, and the profile's asleep. */
    fun privately() { privateTabs = OpenTabs(); sleepAll(); over = 0; tabMenu = null }
}

/** A new tab, after the one in front (or at the end), in front itself unless [behind] (a link opened with ⌘ or a middle click). */
fun Store.openTab(url: String = "", behind: Boolean = false): Long {
    val id = BrowserSession.newId(platform.now())
    keepTabs { o ->
        val t = OpenTab(id, url, hostIn(url)?.removePrefix("www.").orEmpty())
        val tabs = o.tabs.toMutableList().apply { add(placeAfter(o), t) }
        o.copy(tabs = tabs, at = if (behind && o.tabs.isNotEmpty()) o.at else id)
    }
    BrowserSession.left = false
    return id
}
fun Store.chooseTab(id: Long) = keepTabs { o -> if (o.tabs.any { it.id == id }) o.copy(at = id) else o }
/** The tab [by] after the one in front (-1 the one before), round from the last to the first. */
fun Store.nextTab(by: Int) = keepTabs { o -> val i = o.tabs.indexOfFirst { it.id == o.at }; if (o.tabs.isEmpty()) o else o.copy(at = o.tabs[((i + by) % o.tabs.size + o.tabs.size) % o.tabs.size].id) }
/** Tab [n] (from 0); the last for 8 or more, as ⌘9 is in Chrome. */
fun Store.tabNumber(n: Int) = keepTabs { o -> if (o.tabs.isEmpty()) o else o.copy(at = (if (n >= 8) o.tabs.last() else o.tabs.getOrNull(n) ?: return@keepTabs o).id) }
/** Closed: kept a while to bring back (not a new tab's start); the one beside it comes in front, as Chrome's does. */
fun Store.closeTab(id: Long) {
    BrowserSession.sleep(id)
    keepTabs { o ->
        val i = o.tabs.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: return@keepTabs o
        val t = o.tabs[i]; val rest = o.tabs - t
        val at = if (o.at != id) o.at else (rest.getOrNull(i) ?: rest.getOrNull(i - 1))?.id ?: 0
        o.copy(tabs = rest, at = at, closed = if (t.fresh) o.closed else (o.closed + t).takeLast(CLOSED_MOST))
    }
}
fun Store.closeTabs(which: (Int, OpenTab) -> Boolean) {
    val o = openTabs; val gone = o.tabs.filterIndexed(which)
    gone.forEach { BrowserSession.sleep(it.id) }
    keepTabs { x -> val left = x.tabs.filter { t -> gone.none { it.id == t.id } }; x.copy(tabs = left, at = if (left.any { it.id == x.at }) x.at else left.lastOrNull()?.id ?: 0, closed = (x.closed + gone.filter { !it.fresh }).takeLast(CLOSED_MOST)) }
}
/** The tab closed last, back where it was asked (after the one in front), its pages before it too. */
fun Store.reopenTab(): Boolean {
    val t = openTabs.closed.lastOrNull() ?: return false
    val id = BrowserSession.newId(platform.now())
    keepTabs { o ->
        val back = t.copy(id = id)
        o.copy(tabs = o.tabs.toMutableList().apply { if (back.pinned) add(o.tabs.count { it.pinned }, back) else add(placeAfter(o), back) }, at = id, closed = o.closed.dropLast(1))
    }
    BrowserSession.left = false
    return true
}
fun Store.duplicateTab(id: Long) { val t = openTabs.tabs.firstOrNull { it.id == id } ?: return; chooseTab(id); val n = openTab(t.url); keepTabs { o -> o.copy(tabs = o.tabs.map { if (it.id == n) it.copy(name = t.name, pic = t.pic, back = t.back) else it }) } }
/** Where a new tab goes: after the one in front, or after the pinned where that is one of them (or at the end where none is). */
private fun placeAfter(o: OpenTabs): Int {
    val i = o.tabs.indexOfFirst { it.id == o.at }
    return if (i < 0) o.tabs.size else maxOf(i + 1, o.tabs.count { it.pinned })
}
/** The tabs in the order the person arranged ([ids], as their ids are said: the pinned or the others), the pinned still first. */
fun Store.arrangeTabs(ids: List<String>) = keepTabs { o -> val by = o.tabs.associateBy { it.id.toString() }; o.copy(tabs = (ids.mapNotNull { by[it] } + o.tabs.filter { it.id.toString() !in ids }).sortedBy { !it.pinned }) }
/** Pinned (last of the pinned) or not (first of the others), as Chrome's. */
fun Store.pinTab(id: Long, on: Boolean) = keepTabs { o ->
    val t = o.tabs.firstOrNull { it.id == id } ?: return@keepTabs o
    val rest = o.tabs - t; val n = rest.count { it.pinned }
    o.copy(tabs = rest.toMutableList().apply { add(n, t.copy(pinned = on)) })
}

/** Every tab of [url]'s site silent, or heard again: those awake now at once, the others as their pages load ([MUTE]). */
fun muteSite(url: String, on: Boolean) {
    val site = siteOf(url) ?: return
    if (on) { if (site !in BrowserSession.muted) BrowserSession.muted += site } else BrowserSession.muted -= site
}
fun siteMuted(url: String) = siteOf(url)?.let { it in BrowserSession.muted } == true

/** Its videos and sounds silent, those that start later too; [UNMUTE] heard again (only those it silenced). */
const val MUTE = "(function(){window.__slMute=true;function m(e){var t=e&&e.target||e;if(t&&t.muted===false){t.muted=true;t.__slm=1}}" +
    "if(!window.__slMH){window.__slMH=1;document.addEventListener('play',function(e){if(window.__slMute)m(e)},true);document.addEventListener('volumechange',function(e){if(window.__slMute)m(e)},true)}" +
    "document.querySelectorAll('video,audio').forEach(m);return 'm'})()"
const val UNMUTE = "(function(){window.__slMute=false;document.querySelectorAll('video,audio').forEach(function(t){if(t.__slm){t.__slm=0;t.muted=false}});return 'u'})()"
/** Where a tab's page has gone, its name and picture; the pages before it, as its page knows them. */
fun Store.tabWent(id: Long, url: String, name: String, back: List<String>, pic: String? = null) {
    val t = openTabs.tabs.firstOrNull { it.id == id } ?: return
    val now = t.copy(url = url, name = name.take(160), pic = pic ?: if (pageOf(url) == pageOf(t.url)) t.pic else null, back = back.takeLast(BACK_MOST))
    if (now != t) keepTabs { o -> o.copy(tabs = o.tabs.map { if (it.id == id) now else it }) }
}

/** The page [url] is bookmarked (as [pageOf] knows a page, however its address came). */
fun Store.marked(url: String) = pageOf(url).let { p -> marks.any { pageOf(it.url) == p } }
/** Bookmarked, first in the list where it is new; or taken out. */
fun Store.mark(url: String, name: String, pic: String?, on: Boolean) {
    if (!url.startsWith("http")) return
    val p = pageOf(url)
    keepMarks { l -> if (on) (if (l.any { pageOf(it.url) == p }) l else listOf(SitePin(url, name.take(160).ifBlank { hostIn(url)?.removePrefix("www.").orEmpty() }, pic)) + l) else l.filter { pageOf(it.url) != p } }
}
/** Bookmarks in the order arranged ([urls]). */
fun Store.arrangeMarks(urls: List<String>) = keepMarks { l -> val by = l.associateBy { it.url }; urls.mapNotNull { by[it] } + l.filter { it.url !in urls } }
fun Store.renameMark(url: String, name: String) = keepMarks { l -> l.map { if (it.url == url && name.isNotBlank()) it.copy(name = name.trim().take(160)) else it } }

/** A device's tabs of a profile, as sync's entry: "" where it has none (taken away from the others' lists). */
fun tabsKey(profile: String, device: String) = "SLTabs|$profile|$device"
fun tabsEntry(device: String, t: OpenTabs?): String {
    val pages = t?.tabs.orEmpty().filter { it.url.startsWith("http") }
    if (pages.isEmpty()) return ""
    return JsonObject(mapOf("n" to JsonPrimitive(device), "t" to JsonArray(pages.map { JsonArray(listOf(JsonPrimitive(it.url), JsonPrimitive(it.name))) }))).toString()
}
/** The tabs of [profile] open on its other devices than [me]: each device's name and its pages. */
fun tabsThere(all: Map<String, String>, profile: String, me: String): List<Pair<String, List<SitePin>>> = all.filterKeys { it.startsWith("SLTabs|$profile|") && !it.endsWith("|$me") }.values.mapNotNull { v ->
    runCatching {
        val o = kotlinx.serialization.json.Json.parseToJsonElement(v).jsonObject
        val pages = o["t"]!!.jsonArray.mapNotNull { (it as? JsonArray)?.let { a -> SitePin(a[0].jsonPrimitive.content, a.getOrNull(1)?.jsonPrimitive?.contentOrNull.orEmpty()) } }
        (o["n"]?.jsonPrimitive?.contentOrNull ?: "") to pages
    }.getOrNull()?.takeIf { it.second.isNotEmpty() }
}
