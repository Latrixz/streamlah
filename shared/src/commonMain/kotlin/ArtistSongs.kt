package com.streamlah

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable

/**
 * What an artist's page has beside what its source sends (Turan Parsha, Discord): all their [songs], the most played first, how often each was
 * played ([plays], by [Song.key], where that is known) and who their fans also like. From YouTube Music, by a song of theirs ([YouTubeRadio.artist]);
 * where it isn't sure who they are there, from Deezer, which tells no plays. Kept with the page ([MusicPages]) and asked again after a day.
 */
@Serializable @Immutable data class ArtistMore(val songs: List<Song>, val plays: Map<String, Long> = emptyMap(), val alike: List<MusicItem> = emptyList(), val at: Long = 0) {
    companion object {
        const val FRESH = 24 * 3600_000L

        /**
         * The songs [there] and those the artist's own source lists ([own]), each once: the most played first, then those nobody counts, as they
         * came. One both have is the source's own, so its heart, its download and where it plays from are the same as on the artist's page.
         */
        fun of(own: List<Song>, there: List<Pair<Song, Long?>>, alike: List<MusicItem>, at: Long): ArtistMore {
            val filed = HashMap<String, MutableList<Song>>(); own.forEach { s -> SongMatch.files(s).forEach { filed.getOrPut(it) { ArrayList() } += s } }
            val taken = HashMap<String, MutableList<Song>>(); val songs = ArrayList<Song>(); val plays = HashMap<String, Long>(); val keys = HashSet<String>()
            for ((s, n) in there.sortedByDescending { it.second ?: -1 }) {
                val files = SongMatch.files(s)
                // On an album and by itself: once, as often as the one played more.
                if (files.any { f -> taken[f].orEmpty().any { SongMatch.same(it, s) } }) continue
                files.forEach { taken.getOrPut(it) { ArrayList() } += s }
                val one = files.firstNotNullOfOrNull { f -> filed[f]?.firstOrNull { it.key !in keys && SongMatch.same(it, s) } } ?: s
                if (!keys.add(one.key)) continue
                songs += one; if (n != null) plays[one.key] = n
            }
            return ArtistMore(songs + own.filter { keys.add(it.key) }, plays, alike, at)
        }
    }
}

/** 412,000,000 as 412M, and as 4.1億 where numbers go by ten thousands. */
fun shortCount(n: Long, lang: String = Lang.code): String {
    fun of(unit: Long, sign: String): String { val tenths = n / (unit / 10); return (if (tenths >= 100 || tenths % 10 == 0L) "${tenths / 10}" else "${tenths / 10}.${tenths % 10}") + sign }
    val (most, mid) = when (lang) { "zh" -> "亿" to "万"; "zh-Hant" -> "億" to "萬"; "ja" -> "億" to "万"; "ko" -> "억" to "만"; else -> null to null }
    return if (most != null && mid != null) when { n >= 100_000_000 -> of(100_000_000, most); n >= 10_000 -> of(10_000, mid); else -> "$n" }
    else when { n >= 1_000_000_000 -> of(1_000_000_000, "B"); n >= 1_000_000 -> of(1_000_000, "M"); n >= 1_000 -> of(1_000, "K"); else -> "$n" }
}
internal fun playsSaid(n: Long) = if (n == 1L) tr("{1} play", 1) else tr("{1} plays", shortCount(n))

/** Looks for [ArtistMore] of an artist's page. */
internal class ArtistFinder(private val store: Store, private val tube: YouTubeRadio, private val deezer: DeezerSongs) {
    /** Once for a page, after its source's own songs are there; it goes on when All songs is opened meanwhile. What can't be reached is asked again the next time. */
    fun look(screen: Screen.MusicOf) {
        val item = screen.item; val page = screen.page ?: return
        if (item.kind != MusicKind.Artist || screen.looked || screen.looking) return
        screen.looking = true
        store.scope.launch {
            try {
                val pages = store.music.pages; val now = store.platform.now()
                if (screen.more == null) pages.more(item)?.let { screen.more = it }
                if (screen.more?.let { now - it.at in 0 until ArtistMore.FRESH } == true) { screen.looked = true; return@launch }
                val own = page.tracks.filter { !it.live }
                val got = withTimeoutOrNull(20_000) { find(item, page.item.name.ifBlank { item.name }, own) }
                if (got != null) {
                    val (songs, alike) = got
                    val made = withContext(Dispatchers.Default) { ArtistMore.of(own, songs, alike, now) }
                    // Those of some days ago, shown already, stay as they are: no line moves under a finger. The new ones are there the next time.
                    if (screen.more == null) screen.more = made
                    pages.keep(item, made)
                }
                screen.looked = true
            } catch (e: CancellationException) { throw e } catch (_: Throwable) {} finally { screen.looking = false }
        }
    }

    private suspend fun find(item: MusicItem, name: String, own: List<Song>): Pair<List<Pair<Song, Long?>>, List<MusicItem>>? {
        var failed: Throwable? = null
        try { (if (item.source == YouTubeRadio.ID) item.id else tube.artist(own, name))?.let { at -> tube.whole(at).takeIf { it.first.isNotEmpty() || it.second.isNotEmpty() }?.let { return it } } }
        catch (e: CancellationException) { throw e } catch (e: Throwable) { failed = e }
        val at = if (item.source == DeezerSongs.ID) item.id else own.take(2).firstNotNullOfOrNull { deezer.artistOf(it, name) }
        if (at != null) return deezer.top(at).map { it to null } to runCatching { deezer.alike(at) }.getOrElse { if (it is CancellationException) throw it; emptyList() }
        failed?.let { throw it }
        return null
    }
}

/** What an artist's Play goes through: the songs on their page, then the rest of theirs. */
internal fun artistQueue(songs: List<Song>, more: ArtistMore?): List<Song> = if (more == null) songs else songs.mapTo(HashSet()) { it.key }.let { had -> songs + more.songs.filter { it.key !in had } }

/** All of an artist's songs, the most played first. */
@Composable
fun ArtistSongsScreen(screen: Screen.ArtistSongs, nav: Nav) {
    val store = LocalStore.current; val type = LocalType.current; val m = store.music; val tv = store.platform.isTv; val wide = LocalWide.current
    val of = screen.of; val edge = if (tv) 40.dp else if (wide) 28.dp else 20.dp
    val more = of.more; val songs = more?.songs ?: of.page?.tracks.orEmpty(); val name = of.page?.item?.name ?: of.item.name
    // Put in order before it shows: no line moves under a finger.
    val waits = more == null && of.looking
    val list = rememberLazyListState(); val first = remember { FocusRequester() }
    LaunchedEffect(waits) { if (tv && !waits && songs.isNotEmpty() && !screen.begun) { screen.begun = true; first.take() } }
    Box(Modifier.fillMaxSize().coverLight(name, of.page?.item?.art ?: of.item.art ?: of.page?.banner, .5f)) {
        LazyColumn(Modifier.fillMaxSize().scrollBar(list), list, contentPadding = PaddingValues(bottom = 190.dp)) {
            item(key = "head") {
                val play: @Composable (Modifier) -> Unit = { mod -> PlayShuffle({ m.player.play(songs, 0, from = of.item) }, if (songs.size > 1) ({ m.player.play(songs, 0, shuffle = true, from = of.item) }) else null, true, first, mod) }
                Column(Modifier.fillMaxWidth().clearOfTop().padding(start = if (tv) edge else 14.dp, end = edge, top = if (tv) 24.dp else 12.dp, bottom = 10.dp)) {
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        if (!tv) BackKey(nav, Modifier)
                        Column(Modifier.weight(1f)) {
                            Txt(tr("All songs"), type.title.copy(fontSize = if (tv) 28.sp else 22.sp, lineHeight = if (tv) 34.sp else 28.sp), maxLines = 1)
                            Txt(listOfNotNull(name, tr("Most played first").takeIf { more?.plays?.isNotEmpty() == true }).joinToString(" · "), type.small, maxLines = 2)
                        }
                        if (wide && !waits && songs.isNotEmpty()) play(Modifier.width(360.dp))
                    }
                    if (!wide && !waits && songs.isNotEmpty()) play(Modifier.padding(start = edge - 14.dp, top = 14.dp))
                }
            }
            if (waits) item(key = "busy") { Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) { Busy() } }
            else {
                if (wide && !tv && songs.isNotEmpty()) item(key = "columns") { SongColumns(edge, album = true, plays = more?.plays?.isNotEmpty() == true) }
                itemsIndexed(songs, key = { i, s -> "s$i" + s.key }, contentType = { _, _ -> "song" }) { i, s ->
                    SongLine(s, null, Modifier.padding(horizontal = edge), { songSheet(store, nav, s) }, index = i + 1, ranked = PlayedLine(more?.plays?.get(s.key), more?.plays?.isNotEmpty() == true), onAdd = { addToSheet(store, nav, listOf(s)) }) { m.player.play(songs, i, from = of.item) }
                }
            }
        }
    }
}
