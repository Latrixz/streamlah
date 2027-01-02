package com.streamlah

import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/*
 * A television's own home screen (Android TV's): Keep watching in the row it has for that (Watch Next), and rows of Streamlah's
 * own. The app works out what each shows ([tvShelf]) while it is open, and the platform hands it to the TV's home screen
 * ([Platform.showHomeRows]). Never what is in a private space, of a locked profile or NSFW: anyone in the room sees it.
 */

/** A row on the TV's home screen; which are on is this device's own ([Turning.tvRows]). */
enum class TvRow(val word: String) { Watching("Keep watching"), Library("Library"), New("New episodes"), ForYou("For you"); val label get() = tr(word) }

/** How many titles a row is given. */
const val TV_ROW_TITLES = 20

/** A title in a row of the TV's home screen. */
@Serializable data class TvCard(val title: Title, /** What is said under its name: its episode. */ val line: String? = null, val poster: String? = null, /** Keep watching's: its wide picture. */ val wide: String? = null,
    val season: Int? = null, val number: Int? = null, val positionMs: Long = 0, val durationMs: Long = 0,
    /** When it was last watched. */ val at: Long = 0, /** The next episode, not yet begun. */ val next: Boolean = false)

/** The rows that are on, each with its titles (none: it is emptied), and what each is called in the app's language. */
@Serializable data class TvShelf(val rows: Map<TvRow, List<TvCard>>, val names: Map<TvRow, String>)

/** Something to watch: not read or listened to, nor a channel. */
private fun seenOnTv(t: Title) = !t.read && !t.spoken && t.type != "Live" && t.type != "Music" && t.type != "Torrent"

/** What the TV's home screen shows now. Null while a private space is open: it keeps what it had. */
fun Store.tvShelf(): TvShelf? {
    if (space != null) return null
    val on = prefs.turning.tvRows; val names = on.associateWith { it.label }
    if (profile.locked) return TvShelf(on.associateWith { emptyList() }, names)
    val adult = saved.installed.filter { it.info.forAdults }.flatMapTo(HashSet()) { i -> i.sources.map { it.id } }
    fun fits(t: Title) = seenOnTv(t) && t.source !in adult && opensHere(t)
    fun card(t: Title, line: String? = null) = TvCard(t, line, coverOf(t) ?: t.poster)
    return TvShelf(on.associateWith { row -> when (row) {
        // One caught up has nothing to go on with until its next episode is out.
        TvRow.Watching -> keepWatching().filter { fits(it.title) && (!it.caughtUp || it.newEpisode) }.take(TV_ROW_TITLES).map { p ->
            val next = p.newEpisode || p.positionMs <= 0 || p.durationMs <= 0
            TvCard(p.title, p.episode?.takeIf { it != p.title.name }, coverOf(p.title) ?: p.title.poster, p.art ?: p.backdrop, p.season, p.number, if (next) 0 else p.positionMs, if (next) 0 else p.durationMs, p.at, next) }
        TvRow.Library -> (saved.library + saved.collections.filter { !it.hidden }.flatMap { it.items }).distinctBy { it.key }.filter(::fits).take(TV_ROW_TITLES).map { card(it) }
        // Said by its number, not "Out today": the row stays as it is while the app is closed.
        TvRow.New -> justOut(theirs(), airing, platform.now()).filter { fits(it.title) }.take(TV_ROW_TITLES).map { card(it.title, it.episodesWord()) }
        TvRow.ForYou -> { val films = forYou.of(false).all; val anime = forYou.of(true).all
            // Films and shows, and anime, by turns: each is ranked by itself.
            (0 until maxOf(films.size, anime.size)).asSequence().flatMap { i -> listOfNotNull(films.getOrNull(i), anime.getOrNull(i)) }.filter { !it.adult && fits(it.title) }.take(TV_ROW_TITLES).map { card(it.title) }.toList() }
    } }, names)
}

private const val TV_FILE = "tv-rows.json"
private val tvJson = Json { ignoreUnknownKeys = true }

/** The title of [key] on the TV's home screen, as it was last given: a suggestion is in no list of the person's. */
suspend fun Store.onTvHome(key: String): Title? = withContext(Dispatchers.Default) {
    runCatching { platform.read(TV_FILE)?.let { tvJson.decodeFromString(ListSerializer(Title.serializer()), it) } }.getOrNull()?.firstOrNull { it.key == key }
}

/** [shelf] given to the TV's home screen, its titles kept for when one is pressed there. */
internal suspend fun Store.giveTvHome(shelf: TvShelf) {
    withContext(Dispatchers.Default) { platform.write(TV_FILE, tvJson.encodeToString(ListSerializer(Title.serializer()), shelf.rows.values.flatten().map { it.title }.distinctBy { it.key })) }
    platform.showHomeRows(shelf)
}

/** The TV's home screen kept as the app has things, a while after they changed (a video's place is kept as it plays). */
@Composable
fun FollowTvHome(store: Store) {
    if (!store.platform.hasHomeRows || !store.entered) return
    val on = store.prefs.turning.tvRows; val s = store.saved
    if (TvRow.ForYou in on) FollowForYou()
    var was by remember { mutableStateOf<TvShelf?>(null) }; var chosen by remember { mutableStateOf(on) }
    LaunchedEffect(on, s.history, s.library, s.collections, s.profile, store.profile.locked, s.installed.size, store.space == null, store.airing, store.forYou.films, store.forYou.anime, store.forYouOn, Lang.code) {
        // The app's own Home comes first as it opens; a row just turned on is made at once.
        delay(if (chosen != on) 300 else if (was == null) 8_000 else 3_000); chosen = on
        val shelf = withContext(Dispatchers.Default) { store.tvShelf() } ?: return@LaunchedEffect
        if (shelf != was) { was = shelf; store.giveTvHome(shelf) }
    }
}
