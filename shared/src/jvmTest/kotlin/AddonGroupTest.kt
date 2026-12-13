package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
/**
 * Add-ons put together in a group of the person's (as a user asked on Discord): one source on Home with the rows of all of them,
 * the add-ons in it no longer on their own; its rows, and an add-on's, moved and hidden, and searched and paged through their own add-on.
 */
class AddonGroupTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private fun manifest(id: String, name: String, vararg rows: String) =
        """{"id":"$id","name":"$name","version":"1","resources":["catalog","meta"],"types":["movie"],"catalogs":[${rows.joinToString(",") { """{"type":"movie","id":"$it","name":"${it.replaceFirstChar(Char::uppercase)}","extra":[{"name":"search"},{"name":"skip"}]}""" }}]}"""
    private fun platform(asked: MutableList<String> = ArrayList()): Platform {
        val real = DesktopPlatform(File("/tmp/none"), File("/tmp/none"), scope)
        return object : Platform by real {
            override suspend fun read(name: String): String? = null
            override suspend fun write(name: String, text: String) {}
            override suspend fun fetch(url: String): String { asked += url; return when {
                url.endsWith("manifest.json") && "a.x" in url -> manifest("a", "Alpha", "popular", "new")
                url.endsWith("manifest.json") && "b.x" in url -> manifest("b", "Beta", "popular", "kdrama")
                "/catalog/" in url -> { val who = if ("a.x" in url) "a" else "b"; val row = url.substringAfter("/catalog/movie/").substringBefore('/').substringBefore(".json")
                    """{"metas":[{"id":"tt$who$row","type":"movie","name":"$who $row"}]}""" }
                else -> "{}"
            } }
        }
    }
    @Test fun group() = runComposeUiTest {
        val asked = ArrayList<String>(); val p = platform(asked)
        val s = Store(p, scope); val nav = Nav()
        runBlocking { s.start().join(); assertTrue(s.addAddon("https://a.x").await()); assertTrue(s.addAddon("https://b.x").await()) }
        assertEquals(listOf("Alpha", "Beta"), s.homeSources.map { it.name })
        val id = s.newAddonGroup("Mine"); s.toggleInGroup(id, "https://a.x"); s.toggleInGroup(id, "https://b.x")
        // One source, the two add-ons in it; still sources for their titles.
        val g = s.homeSources.single(); assertEquals("Mine", g.name); assertEquals(ADDON_GROUP + id, g.addon)
        assertTrue(s.sources.any { it.addon == "https://a.x" }); assertTrue(s.sources.none { it.addon == g.addon })
        fun home(on: Source = g): List<Row> { s.choose(on); runBlocking { while (s.homeLoading || s.rows.isEmpty()) delay(10) }; return s.rows }
        // A name twice says whose.
        assertEquals(listOf("Popular", "New", "Popular · Beta", "Kdrama"), home().map { it.name })
        assertEquals("stremio/Beta", home()[2].items.single().source)
        // Moved and hidden.
        s.moveShelf(g.addon!!, "https://b.x|movie|kdrama", -3); s.hideShelf(g.addon!!, "https://a.x|movie|new", true)
        assertEquals(listOf("Kdrama", "Popular", "Popular · Beta"), home().map { it.name })
        // A row's next page from its own add-on.
        val pager = s.pages(home()[0])!!; runBlocking { pager.next()?.join() }
        assertTrue(asked.any { it.startsWith("https://b.x/catalog/movie/kdrama/skip=1") })
        // Searched in both.
        val found = runBlocking { s.search(g, "x") }!!.items.map { it.source }.toSet(); assertEquals(setOf("stremio/Alpha", "stremio/Beta"), found)
        // Its page: the add-ons in it, its rows in their order.
        setContent { CompositionLocalProvider(LocalStore provides s, LocalType provides rememberType(), LocalWide provides false) { Box(Modifier.size(390.dp, 900.dp).background(Ink.base)) { ShelvesScreen(remember { Screen.Shelves(ADDON_GROUP + id) }, nav) } } }
        waitForIdle()
        onNodeWithText("3 of 4 rows shown").assertExists(); onNodeWithText("Add-ons in it").assertExists(); onAllNodesWithText("Alpha  ·  Films").assertCountEquals(2)
        System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "addon-group.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        // Renamed, Home stays on it; deleted, the add-ons are on their own again.
        s.renameAddonGroup(id, "Ours"); assertEquals("Ours", s.current?.name)
        s.deleteAddonGroup(id); assertEquals(listOf("Alpha", "Beta"), s.homeSources.map { it.name }); assertTrue(s.prefs.catalogs.isEmpty())
        // An add-on's own rows arranged too.
        s.hideShelf("https://a.x", "movie|popular", true); assertEquals(listOf("New"), home(s.homeSources[0]).map { it.name })
    }
    /** Its page and the Stremio tab on a phone, in a long language and in Chinese: nothing cut. */
    /** Rows of the same name all show, as a user found half of theirs gone from a group (an add-on's "Popular" of films, series and anime, beside another's). */
    @Test fun sameNames() {
        val a = Addon("https://a.x", "Alpha"); val b = Addon("https://b.x", "Beta")
        fun names(many: Boolean, vararg rows: AddonRow): List<String> { val shown = ArrayList<Pair<AddonRow, String>>(); for (r in rows) shown += r to rowName(r, shown, many); return shown.map { it.second } }
        fun row(of: Addon, type: String, name: String = "Popular") = AddonRow(of, AddonCatalog(type, name.lowercase(), name), of.base + "|" + type + "|" + name)
        assertEquals(listOf("Popular", "Popular · Series", "Popular · Anime", "Popular · Beta", "Popular · Beta · Series", "Popular · Beta · Anime", "New"),
            names(true, row(a, "movie"), row(a, "series"), row(a, "anime"), row(b, "movie"), row(b, "series"), row(b, "anime"), row(b, "movie", "New")))
        // On its own, an add-on's as it was; one of a kind twice is numbered.
        assertEquals(listOf("Popular", "Popular · Series", "Popular · Films", "Popular · Films · 2"), names(false, row(a, "movie"), row(a, "series"), row(a, "movie"), row(a, "movie")))
    }
    @Test fun looks() { for (lang in listOf("en", "ta", "zh")) runComposeUiTest {
        val s = Store(platform(), scope); val nav = Nav()
        runBlocking { s.start().join(); s.addAddon("https://a.x").await(); s.addAddon("https://b.x").await(); Lang.use(lang) }
        val id = s.newAddonGroup("Asian dramas", listOf("https://a.x")); s.hideShelf(ADDON_GROUP + id, "https://a.x|movie|new", true)
        var page by mutableStateOf<Screen>(Screen.Shelves(ADDON_GROUP + id))
        setContent { CompositionLocalProvider(LocalStore provides s, LocalType provides rememberType(), LocalWide provides false) { Box(Modifier.size(390.dp, 844.dp).background(Ink.base)) {
            when (val x = page) { is Screen.Shelves -> ShelvesScreen(x, nav); is Screen.Extensions -> ExtensionsScreen(x, nav); else -> {} } } } }
        waitForIdle(); onNodeWithText(tr("Add-ons in it")).assertExists()
        fun shot(name: String) = System.getenv("LOOKS")?.let { dir -> File(dir).mkdirs(); File(dir, "$name-$lang.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        shot("addon-group")
        page = Screen.Extensions(Kind.Stremio); waitForIdle(); onNodeWithText(tr("New group of add-ons")).assertExists(); shot("addon-groups")
    }; runBlocking { Lang.use("en") } }
}
