package com.streamlah

/*
 * Forced subtitles (Sandeep, Discord): with the sound in the person's own language only signs and lines in another language are written out;
 * with any other sound, whole subtitles. Chosen once the video shows, from the tracks the player has: no stream is read, chosen or
 * opened again for it, so nothing starts later.
 */

/** The languages whose sound needs no whole subtitles: those chosen for the sound in Settings, else the subtitles' own. */
fun knownSounds(p: Prefs): List<String> = (p.subtitles.knows ?: soundLanguages(p)).mapNotNull(::languageOf).distinct().ifEmpty { listOfNotNull(languageOf(p.subtitleLang)) }

/** The sound called [label] picked in the player: played from now on where there is one, as ever. Korean picked with Hindi set still wants whole subtitles ([SubtitleLook.knows]). */
fun soundPicked(p: Prefs, label: String): Prefs = p.copy(audio = label, subtitles = p.subtitles.copy(knows = p.subtitles.knows ?: soundLanguages(p)))

/**
 * Whether the sound playing, the one on of [tracks], is in one of [known]: as the track says, else as the stream's [name] does where it
 * leaves no doubt ("Hindi", not "Hindi English"). Null where neither says: whole subtitles are then the safe choice.
 */
fun soundKnown(tracks: List<Track>, name: String, known: List<String>): Boolean? {
    val on = tracks.firstOrNull { it.on } ?: return null
    if (known.any { speaks(on, it) }) return true
    if (on.saysLanguage()) return false
    val says = languagesIn(name)
    return if (says.isEmpty() || MULTI in says) null else if (known.containsAll(says)) true else if (says.none { it in known }) false else null
}

private val whole = Regex("\\b(full|dialogues?|sdh|cc|commentary)\\b", RegexOption.IGNORE_CASE)

/** The subtitle with only signs and foreign lines in [language], else one that says no language; null for none. One marked so that calls itself whole isn't one. */
fun forcedSubtitle(tracks: List<Track>, language: String): Track? {
    val some = tracks.filter { !it.maybe && partly(it) && !whole.containsMatchIn(it.label) }
    return some.firstOrNull { speaks(it, language) } ?: some.firstOrNull { !it.saysLanguage() }
}

/** A track's name as the panel has it: one only marked as forced says so, or it looks the same as the whole one. */
fun forcedName(name: String?, forced: Boolean): String? = if (!forced || name == null || partly(Track("", name, null, false))) name else tr("{1} (forced)", name)

/** What a video's subtitle is to be ([wantedSubtitle]), and whether the person [picked] it, rather than set it in Settings. */
class WantedSubtitle(val name: String, val picked: Boolean)

/** Whether [player]'s sound, of the stream called [stream], calls for only forced subtitles. */
internal fun onlyForced(p: Prefs, want: WantedSubtitle, player: Player, stream: String): Boolean =
    p.subtitles.forced && !want.picked && want.name.isNotEmpty() && soundKnown(player.audioTracks, stream, knownSounds(p)) == true
