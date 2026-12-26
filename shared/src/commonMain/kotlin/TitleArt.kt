package com.streamlah

import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException

/**
 * The picture a title's page is drawn with: its wide one, its source's or TMDB's, there from the start where it is known from before;
 * else its poster at once, and the wide one fading in over it, once, when it has come (the owner: a blink, then a blank room, were
 * both wrong). Nothing else takes its place while the page is open, and the room it has on a phone stays as it was opened.
 */
@Stable
class TitleArt(known: String?, poster: String?, /** Its page seldom has a wide one (a book's): the taller room, for its poster. */ still: Boolean) {
    /** Its wide picture; null: none, or not known yet ([settled]). */
    var wide by mutableStateOf(known); private set
    /** Its wide picture is there, or it is known to have none. */
    var settled by mutableStateOf(known != null); private set
    /** The poster it opened with: its source's page often names another copy than its row did. */
    var poster by mutableStateOf(poster); private set
    /** Known as it opened: shown from the start, with no poster before it. */
    val first = known != null
    val tall = still && known == null

    fun settle(found: String?, poster: String?) {
        if (this.poster == null) this.poster = poster
        if (wide == null) wide = found?.takeIf { it.isNotBlank() }
        settled = true
    }

    fun light(t: Title, whole: Boolean): Light? = (wide ?: poster ?: t.poster)?.let { Light(t, it, whole, spare = poster ?: t.poster) }
}

/** [find]: its wide picture where its source gives none, by its details, or by its name alone (null) while they still come. */
@Composable
fun rememberTitleArt(screen: Screen.DetailsOf, d: Details?, failed: Boolean, find: (suspend (Details?) -> String?)? = null): TitleArt {
    val store = LocalStore.current; val start = screen.title
    // In a private space its name is asked of no one else, and nothing of it is kept.
    val private = store.space != null
    // Opened from Search, it looks as it did there whichever source it is at: the poster pressed, and TMDB's wide picture of it before the
    // source's own, which on many sites is another poster (the owner's iPhone, films found by their Chinese names).
    val pressed = screen.places?.title?.takeIf { it.explored }?.poster; val found = screen.places?.title?.takeIf { it.source == TMDB && !private && store.explore.hasKey }
    val pictures = coil3.compose.LocalPlatformContext.current
    val art = remember(screen) {
        if (found != null) return@remember TitleArt(store.explore.backdropKnown(found), pressed ?: start.poster, still = false)
        val own = (screen.details ?: store.known(start))?.background?.takeIf { it.isNotBlank() && (start.source == TMDB || Shapes.wide[it] == true) }
        TitleArt(own ?: if (private) null else store.explore.logos.pictureOf(start.key) ?: store.explore.backdropKnown(start), pressed ?: start.poster,
            still = start.read && !start.explored || start.type == "Live")
    }
    suspend fun look(of: Details?): String? = try { find?.invoke(of) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
    val poster by rememberUpdatedState(pressed ?: d?.title?.poster ?: start.poster)
    if (found != null) LaunchedEffect(art) { if (!art.settled) (try { store.explore.backdropOf(found) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null })?.let { art.settle(it, poster) } }
    // By its name beside its source, whose page can take seconds; only with its year, as what is found stays.
    LaunchedEffect(art) {
        if (found != null || art.settled || private || d != null || start.year == null || !store.prefs.matchNames || !store.earlyOnPages || store.platform.metered) return@LaunchedEffect
        look(null)?.let { art.settle(it, poster) }
    }
    LaunchedEffect(art, d, failed) {
        if (d == null) { if (failed) art.settle(null, poster); return@LaunchedEffect }
        if (found != null) {
            if (art.settled) return@LaunchedEffect
            val theirs = try { store.explore.backdropOf(found) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
            if (theirs != null) { art.settle(theirs, poster); return@LaunchedEffect }
        }
        // Its source's, looked at first: some give another poster, upright and with the name on it, which would lie huge across a wide screen.
        val got = d.background?.takeIf { it.isNotBlank() && (start.source == TMDB || Shapes.measure(pictures, d.title, it) != false) } ?: if (private) null else look(d)
        art.settle(got, poster)
        // For the next visit: there at once. Not one whose address runs out.
        if (!private && got != null && got != d.title.poster && '?' !in got) store.explore.logos.keepPicture(start.key, got)
    }
    return art
}
