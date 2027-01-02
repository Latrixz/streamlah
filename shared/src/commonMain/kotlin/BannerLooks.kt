package com.streamlah

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * What the banner's slides are drawn with (jeckson, Discord): one picture each, without the title's name on it where there is one
 * (its source's wide picture, else TMDB's; its poster, which has the name on, only where there is neither), and its name as drawn
 * for it, else in words. Each is chosen once as a slide comes and kept while it is up: never one picture and then another before
 * one's eyes. A source's "wide" picture that is another poster, upright, isn't taken for one ([wideHere] looks at it: across a
 * computer's window or a television it was the name again, huge, behind the logo). What isn't known yet is waited for ([WAIT] at most; never a manga's or novel's), and the slide after is looked for ahead.
 */
@Stable
class BannerLooks(private val store: Store, private val wide: Boolean, /** Whether a title's picture is wide, looked at; null: it can't be told. */ private val wideHere: (suspend (Title, String) -> Boolean?)? = null) {
    private val about = mutableStateMapOf<String, Details>()
    private val pictures = mutableStateMapOf<String, String>()
    private val logos = mutableStateMapOf<String, String>()
    /** The sources' wide pictures looked at: whether they are. */
    private val weighed = mutableStateMapOf<String, Boolean>()
    /** Looked for to the end, or waited for long enough. */
    private val done = mutableStateMapOf<String, Boolean>()
    // What each slide up was given: its picture, and its logo ("": its name in words).
    private val art = mutableStateMapOf<String, String>()
    private val named = mutableStateMapOf<String, String>()

    fun details(t: Title): Details? = about[t.key] ?: store.known(t)

    /** Its picture; null while it is looked for ([held]), or where it has none at all. */
    fun picture(t: Title): String? = art[t.key] ?: clean(t) ?: t.poster.takeIf { done[t.key] == true }
    fun held(t: Title) = picture(t) == null && done[t.key] != true

    private fun clean(t: Title): String? =
        // AniList's wide ones are too low for a tall banner.
        if (!wide && (t.source == ANILIST || t.source == BAKA)) t.poster
        // A manga or novel has no wide one but what its source gives, and nearly none does: its poster at once, where the banner stood
        // empty until the source had answered, only to show it then (Lims, Discord, 2026-12-28).
        else given(t)?.takeIf { wideHere == null || weighed[it] == true } ?: pictures[t.key] ?: t.poster?.takeIf { t.read }
    /** What its source gives as its wide picture. */
    private fun given(t: Title) = details(t)?.background?.takeIf { it.isNotBlank() && it != t.poster }
    private suspend fun weigh(t: Title, url: String): Boolean = weighed[url] ?: (t.source == TMDB || wideHere?.invoke(t, url) != false).also { weighed[url] = it }

    /** Its logo, "" for its name in words, null while it is looked for. */
    fun logo(t: Title): String? = named[t.key] ?: when {
        // As on its page (TitleName): most logos are white, and one asked to be called as its source calls it is in words.
        Ink.light || t.read || t.type == "Live" || store.prefs.posters.siteNames && !t.explored -> ""
        else -> details(t)?.logo?.takeIf { it.isNotBlank() } ?: logos[t.key] ?: if (done[t.key] == true || !store.explore.hasKey) "" else null
    }
    /** Its logo wouldn't load. */
    fun inWords(t: Title) { named[t.key] = "" }

    /** [t] is up: what it is drawn with stays so. */
    fun settle(t: Title) {
        if (t.key !in art) picture(t)?.let { art[t.key] = it }
        if (t.key !in named) logo(t)?.let { named[t.key] = it }
    }
    /** Those no longer up choose again the next time, by what is known then. */
    fun leave(but: Set<String>) { art.keys.retainAll(but); named.keys.retainAll(but) }

    /** No longer waited for: what is known now it is. */
    fun enough(t: Title) { done[t.key] = true }

    /** Its details asked of its source, and its picture and logo looked for. In a private space its name is asked of no one else. */
    suspend fun look(t: Title) {
        if (done[t.key] == true && t.key in about && given(t).let { it == null || wideHere == null || it in weighed }) return
        val private = store.space != null
        val kept = store.explore.logos
        suspend fun <T> quietly(ask: suspend () -> T?): T? = try { ask() } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        if (!private) {
            kept.load()
            if (t.key !in pictures) (kept.pictureOf(t.key)?.takeIf { weigh(t, it) } ?: store.explore.backdropKnown(t))?.let { pictures[t.key] = it }
            if (t.key !in logos) kept.of(t.key)?.takeIf { it.isNotEmpty() }?.let { logos[t.key] = it }
        }
        coroutineScope {
            // By its name, beside its source rather than after it: a site's details take seconds.
            if (!private && !t.explored && store.prefs.matchNames && store.earlyOnPages && !store.platform.metered) {
                if (t.key !in pictures && clean(t) == null) launch { quietly { store.explore.backdropFor(t, null) }?.let { if (t.key !in pictures) pictures[t.key] = it } }
                if (t.key !in logos && !t.read && t.type != "Live") launch { quietly { store.logoFor(t, null, t.isFilm) }?.let { if (t.key !in logos) logos[t.key] = it } }
            }
            quietly { store.details(t) }?.let { about[t.key] = it }
        }
        given(t)?.let { weigh(t, it) }
        val d = details(t)
        if (!private) coroutineScope {
            // By the ids its source gives; by its name alone only where names may be matched.
            if (clean(t) == null && (store.prefs.matchNames || d?.ids.orEmpty().any { it.key == "imdb" || it.key == "tmdb" })) launch { quietly { store.explore.backdropFor(t, d) }?.let { pictures[t.key] = it } }
            if (d?.logo.isNullOrBlank() && t.key !in logos && !t.read && t.type != "Live") launch { quietly { store.logoFor(t, d, if (d == null) t.isFilm else t.isFilm || d.episodes.isEmpty()) }?.let { logos[t.key] = it } }
        }
        done[t.key] = true
        if (private) return
        // For the next start: there at once.
        clean(t)?.takeIf { it != t.poster && '?' !in it }?.let { kept.keepPicture(t.key, it) }
        (d?.logo?.takeIf { it.isNotBlank() } ?: logos[t.key])?.let { kept.keep(t.key, it) }
    }

    companion object { const val WAIT = 3_500L }
}

/** A slide's name: its [logo] at the foot of a room [height] high, [words] where it is "", its room kept while it is null (looked for). */
@Composable
fun BannerName(name: String, logo: String?, height: Dp, width: Dp, centred: Boolean, modifier: Modifier, failed: () -> Unit, words: @Composable () -> Unit) {
    if (logo == "") return words()
    val room = modifier.fillMaxWidth().height(height)
    if (logo == null) { Spacer(room.semantics { contentDescription = name }); return }
    val light = LocalStore.current.light
    var shown by remember(logo) { mutableStateOf(false) }
    val alpha by animateFloatAsState(if (shown || light) 1f else 0f, tween(if (light) 0 else 260), label = "logo")
    Box(room, if (centred) Alignment.BottomCenter else Alignment.BottomStart) {
        coil3.compose.AsyncImage(logo, name, Modifier.fillMaxHeight().widthIn(max = width).graphicsLayer { this.alpha = alpha },
            alignment = if (centred) Alignment.BottomCenter else Alignment.BottomStart, contentScale = ContentScale.Fit, onSuccess = { shown = true }, onError = { failed() })
    }
}

/** The slide [t] is waited for no longer than [BannerLooks.WAIT]. */
@Composable
internal fun Waits(looks: BannerLooks, t: Title) {
    val waiting = looks.held(t) || looks.logo(t) == null
    LaunchedEffect(t.key, waiting) { if (waiting) { delay(BannerLooks.WAIT); looks.enough(t) } }
}
