package com.streamlah

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect

/** Home's parts that are For you's: off with it. */
val FOR_YOU_PARTS = setOf(HomePart.ForYou, HomePart.Because)

/** For you is worked out again as what the profile watched, saved or said changes, or its trackers' lists (on Home and in Explore). */
@Composable
fun FollowForYou() {
    val store = LocalStore.current; val s = store.saved
    LaunchedEffect(store.trackers.lists.all, store.trackers.lists.more, s.profile, s.done, s.library, s.history.size, s.history.firstOrNull()?.title?.key, s.taste, store.space, s.keys.tmdb, store.prefs.matchNames, store.forYouOn) { store.forYou.refresh() }
}

/** Which of For you's a page of [media] shows: anime's for Anime, films and shows' for films and dramas (or one Home of everything); none for the rest. */
fun forYouKind(media: Media, categories: Boolean): Boolean? = when {
    !categories || media == Media.Films -> false
    media == Media.Anime -> true
    else -> null
}

/** What is said under a suggestion: the title of the profile's that points to it most. */
fun likeNote(p: Suggestion?): String? = p?.because?.firstOrNull()?.let { tr("Like {1}", it) }

/** All of For you's, a page of their own. */
fun forYouPage(store: Store, picks: Picks): Screen = Screen.Listing(tr("For you"), tr("From what you finished, saved and watched"),
    Pager(store.scope, Page(picks.all.take(120).map { it.title }, false)) { Page(emptyList(), false) }, note = { t -> likeNote(picks.pick(t)) })
