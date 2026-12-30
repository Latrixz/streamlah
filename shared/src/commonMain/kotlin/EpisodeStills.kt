package com.streamlah

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** How many of Keep watching's first cards have their episode's picture looked for as Home is looked at. */
private const val STILLS_AHEAD = 8

/** The picture kept with where [this] was left, where it is the episode's own: a source with none gives its title's wide picture or its poster there. */
val Progress.ownStill get() = art?.takeIf { it != title.poster && it != backdrop }

/** [this]'s picture where [e] is the episode it was left at; another episode's isn't shown over [e] (a title with no wide picture kept the last one's). */
internal fun Progress.artFor(e: Episode) = if (data == e.data || number != null && number == e.number && (season ?: 1) == (e.season ?: 1)) art else backdrop

/**
 * What a card of Keep watching shows, the best first: the episode's own picture, the one found for its page (TMDB's, IMDb's) where its
 * source gave none, the title's wide one, its poster. [backdrops]: the title's before the episode's; [posters]: standing cards.
 * One for every Home: Streamlah TV's had an order of its own, without what was found, and showed the poster where a phone had the episode.
 */
fun Store.watchPictures(p: Progress, posters: Boolean, backdrops: Boolean): List<String?> {
    if (posters) return listOf(p.title.poster, p.art, p.backdrop)
    val found = looks(p.title)?.of(p)?.picture
    return if (backdrops) listOf(p.backdrop, p.ownStill, found, p.title.poster) else listOf(p.ownStill, found, p.backdrop, p.title.poster)
}

/**
 * The picture of the episode [p] was left at, looked for as its title's page would: a title that came by sync has never had its page
 * opened here, so none was ever found for it. Once for each episode while the app runs; what is found is kept ([Store.findLooks]).
 * Not in a private space or a party, nor for a website's title, whose page is opened out of sight.
 */
suspend fun Store.findStill(p: Progress) {
    val t = p.title
    if (!prefs.early || space != null || spaceComing || party.active || p.number == null || t.read || t.onDevice || t.trailer || t.type == "Live" || t.source == DIRECT || t.source == LIVE) return
    if (p.ownStill != null || looks(t)?.of(p)?.picture != null || source(t.source).let { it == null || it.server != null }) return
    val key = t.key + "|" + p.data
    if (!stillsAsked.add(key)) return
    try {
        val d = withTimeoutOrNull(30_000) { details(t) } ?: return
        findLooks(t, d, d.episodes, d.episodes.filter { it.number == p.number && (it.season ?: 1) == (p.season ?: 1) }.take(1))
    } catch (e: CancellationException) { stillsAsked -= key; throw e } catch (_: Throwable) {}
}

/** Those of Keep watching's first cards, one after the other; where memory is short or data is counted, only the one a remote rests on ([TvHome]). */
suspend fun Store.findStills(media: Media = prefs.mediaNow) {
    if (!earlyOnPages || platform.countsData || prefs.cards(platform) != WatchCards.Wide || media == Media.Shorts || media == Media.Audiobooks || media == Media.Manga || media == Media.Novels) return
    for ((p, from) in watchingIn(media, false).take(STILLS_AHEAD)) if (from == null) findStill(p)
}
