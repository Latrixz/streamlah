package com.streamlah

import androidx.compose.runtime.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first

/**
 * Subtitles that come once the player has opened (those of [subs] it wasn't [given]): given to it, and kept with the link it plays.
 * Continue watching opens the link kept from last time at once, with the subtitles kept beside it, the source's own coming
 * after it; Deco (Discord) found SweetFox's subtitles there when the episode was opened afresh and none from Continue watching,
 * the player never told of those that came later and the panel listing only what it has. Where the player can add one as it
 * plays (mpv) it is added, not put on (each was, so the last to come showed, in whatever language, over the person's own), and [PicksSubtitle] puts
 * it on where it is the one wanted; one picked by its name (a translation read late) is put on here, though another of its language stood in;
 * where it can't (Android's own player), it is opened again where it is ([reopen]) only then, once: where none it has is in [want]'s language (one in another may
 * be on) and the person hasn't chosen ([settled]).
 */
@Composable
internal fun LateSubtitles(player: Player, given: Handed, subs: List<Subtitle>, link: Stream?, settled: () -> Boolean, wants: WantedSubtitle, title: Title, data: String, reopen: () -> Unit) {
    val store = LocalStore.current; val want = wants.name
    LaunchedEffect(given.opens, subs, link?.url) {
        if (link == null) return@LaunchedEffect
        val new = subs.filter { it.url !in given.urls }
        if (new.isEmpty()) return@LaunchedEffect
        snapshotFlow { player.showing }.first { it }
        given.urls += new.map { it.url }
        store.moreSubtitles(title, data, link, subs)
        val fresh = forStream(new, link).filter { s -> player.subtitleTracks.none { it.label == s.lang } }
        if (fresh.isEmpty()) return@LaunchedEffect
        val lang = languageOf(want) ?: want
        val wanted = !settled() && want.isNotEmpty() && choose(player.subtitleTracks, want, or = false) == null && fresh.any { saysLanguage(it.lang, lang) }
        val named = languagesOf.keys.none { it.equals(want, true) }
        // Nor opened again for a whole one where the sound needs none ([onlyForced]).
        if (!fresh.all { player.addSubtitle(it, on = named && it.lang.equals(want, true)) } && wanted && !onlyForced(store.prefs, wants, player, link.name)) reopen()
    }
}

/**
 * Puts on the subtitle this person wants, as the video opens. A player may tell of them a few at a time (those in the stream first, the
 * files beside it after): the first told of was put on, and the one in the person's language, a moment later, never was (the owner's
 * sister, on a TV). So one that doesn't say its language stands in only until the wanted one comes, or the person picks ([settled]).
 * With forced subtitles on ([SubtitleLook.forced]) it goes by the sound playing, of the stream called [stream], and again as that changes.
 */
@Composable
internal fun PicksSubtitle(player: Player, settled: () -> Boolean, settle: () -> Unit, stream: () -> String, want: () -> WantedSubtitle) {
    val store = LocalStore.current
    LaunchedEffect(player, store.prefs.subtitles.forced) {
        if (store.prefs.subtitles.forced && !want().picked) { picksBySound(player, store, settled, stream, want); return@LaunchedEffect }
        var first = true; var none = true
        snapshotFlow { player.subtitleTracks.map { it.id to it.label } to settled() }.collect { (told, done) ->
            if (told.isEmpty()) { first = true; return@collect }
            if (done) return@collect
            val (t, right) = chooseSubtitle(player.subtitleTracks, want().name, store.prefs.subtitleLang)
            if (right) settle()
            // None yet, all being in other languages: one that may be theirs is put on as it comes.
            if (first || right || (none && t != null)) player.selectSubtitle(t?.id)
            first = false; none = t == null
        }
    }
}

/** [PicksSubtitle] with forced subtitles on: never settled but by the person, as the sound may change. */
private suspend fun picksBySound(player: Player, store: Store, settled: () -> Boolean, stream: () -> String, want: () -> WantedSubtitle) {
    var last: Pair<String, String>? = null; var begun = false
    snapshotFlow { Triple(player.subtitleTracks.map { it.id to it.label }, player.audioTracks.map { Triple(it.id, it.label, it.on) }, settled()) to (player.deadSubtitles to stream()) }.collectLatest { (told, _) ->
        if (told.first.isEmpty()) { last = null; begun = false; return@collectLatest }
        if (told.third) return@collectLatest
        val p = store.prefs; val wants = want()
        // The sound they want is there and about to be put on: a moment, or a whole subtitle would flash by first.
        if (!begun && player.audioTracks.none { it.on } || !begun && soundKnown(player.audioTracks, stream(), knownSounds(p)) != true && chooseSound(player.audioTracks, soundsOf(p)) != null) delay(1_000)
        val tracks = player.subtitleTracks.filter { it.id !in player.deadSubtitles }
        val t = if (onlyForced(p, wants, player, stream())) forcedSubtitle(tracks, p.subtitleLang) else chooseSubtitle(tracks, wants.name, p.subtitleLang).first
        val now = t?.let { it.id to it.label }
        if (!begun || now != last) player.selectSubtitle(t?.id)
        begun = true; last = now
    }
}

/**
 * The subtitle a video begins with: the one picked for its title ([Progress.subtitle]; the owner: gone on with, it has what was set for it, in
 * the person's language or not), else the last picked since the app opened (in another title, only off or one in a language they read), else one translated for this episode before ([kept]), else as set.
 */
internal fun wantedSubtitle(store: Store, nav: Nav, t: Title, kept: List<Subtitle>): WantedSubtitle =
    // Its place is kept every few seconds: not a reason to compose the player again.
    (androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation { store.progress(t)?.subtitle }
        ?: nav.subtitleHere?.takeIf { it.first == t.key }?.second ?: nav.subtitle ?: kept.firstOrNull()?.lang)?.let { WantedSubtitle(it, true) }
        ?: WantedSubtitle(if (store.prefs.showSubtitles) store.prefs.subtitleLang else "", false)

/**
 * Picked by the person ("" is off): for this title from now on, and for others until the app closes where it is off or in a language they
 * read. One in another language, or that doesn't say, is this title's alone (the owner: another title began with it, English being set).
 */
internal fun pickedSubtitle(store: Store, nav: Nav, s: Screen.Play, name: String) {
    nav.subtitleHere = s.title.key to name
    if (name.isEmpty() || reads(store.prefs, name)) nav.subtitle = name
    if (!s.unkept) store.keepSubtitle(s.title, name)
}

/** The subtitles the player was given: as it was last opened ([opened]) and since. */
@Stable class Handed {
    var urls: Set<String> = emptySet()
    /** Each time it is opened. */
    var opens by mutableIntStateOf(0); private set
    fun opened(subs: List<Subtitle>) { urls = subs.mapTo(HashSet()) { it.url }; opens++ }
}
