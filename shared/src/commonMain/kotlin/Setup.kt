package com.streamlah

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import kotlinx.serialization.json.*

/**
 * The parts of a person's settings that go in a shared set (Settings, Share setup), each a tile of the page beside those of the
 * extensions: a friend given a setup gets the same look and player, without the profile, its history or its sign-ins (a user
 * had synced a cousin's device to give it his settings, and gave it his profile).
 */
enum class SetupPart(val word: String, val tint: Long) {
    Theme("Theme", 0xFFB48CFF), Home("Home and tabs", 0xFF7AA8FF), Player("Player and subtitles", 0xFFC7F24A), Reading("Manga and novels", 0xFFFFB14A), Language("App language", 0xFF5FE3B5);
    val label get() = tr(word)
    val icon: ImageVector get() = when (this) { Theme -> Icons.sparkle; Home -> Icons.home; Player -> Icons.play; Reading -> Icons.book; Language -> Icons.globe }
    val color get() = Color(tint)
    val lines get() = SetupLine.entries.filter { it.part == this }
}

/**
 * A line of a part, chosen by itself, and the fields of [Prefs] it is: only these are ever shared or taken, so a setting new to
 * [Prefs] stays the person's own until it is put here. Never here: what names a title, a source or a person (readingOf, watchOrder,
 * placed, homeMix, catalogs, addonGroups, deviceNames), addresses (proxy, dnsUrl, directory), words of the person's own (aiPrompt,
 * playFirst), whether NSFW shows (adult, spaceLine), and what is the device's (its screen, network, downloads).
 */
enum class SetupLine(val part: SetupPart, val key: String, val word: String, val fields: List<String>) {
    Colours(SetupPart.Theme, "colours", "Colours", listOf("room", "accent", "theme", "themes", "timed", "contrast", "glassy", "mediaColours", "mediaTints")),
    Cards(SetupPart.Theme, "cards", "Cards and letters", listOf("names", "watchCards", "posters", "posterSizes", "corners", "letters", "solid", "thickRing", "compact", "liveRound", "topBar")),
    Rows(SetupPart.Home, "rows", "Home", listOf("homeStyle", "homeRows", "homeOff", "banner", "bannerSize", "heroTrailers", "hideSidePoster", "trailer", "spoilers", "liveHome")),
    Tabs(SetupPart.Home, "tabs", "Tabs and categories", listOf("dock", "dockHides", "hiddenTabs", "categories", "hiddenMedia")),
    Controls(SetupPart.Player, "controls", "Player controls", listOf("controlShade", "shadeLevel", "buttonGround", "buttonNames", "minimal", "playerBars", "playerClock", "step", "leftSwipe", "rightSwipe", "doubleTap", "tapMiddle", "swipeSeek", "holdFast",
        "clickControls", "previews", "pauseDetails", "startRating", "startAdvice")),
    Subtitles(SetupPart.Player, "subtitles", "How subtitles look", listOf("size", "ground", "raise", "text", "textSolid", "edge", "subtitles", "bold", "font", "box", "boxTint", "textRgb", "edgeRgb", "edgeSolid", "boxRgb")),
    Languages(SetupPart.Player, "languages", "Sound and subtitle languages", listOf("showSubtitles", "subtitleLang", "subtitleToo", "audio", "audioToo", "streamLangs", "streamLikeSound")),
    Playing(SetupPart.Player, "playing", "Playing and skipping", listOf("autoNext", "skipFiller", "stillAsk", "speeds", "listenSpeed", "skips", "aniSkip", "introDb", "autoSkip", "boost", "effects", "timeBySpeech", "chooseStream", "hide", "streamQualities", "streamHideOthers")),
    Manga(SetupPart.Reading, "manga", "Manga", listOf("reader", "twoPages")),
    Novels(SetupPart.Reading, "novels", "Novels", listOf("bookSize", "bookLines", "paper", "bookSerif", "bookWide", "bookRate", "bookSpeed", "bookAwake", "bookVolumeKeys", "bookVolumeInverted", "bookTint", "bookTintStrength", "bookTapZones", "bookPages", "bookSides", "bookEnds", "ambience")),
    Language(SetupPart.Language, "language", "App language", listOf("language", "sayLabels"));
    val label get() = tr(word)
    /** Its key among what is chosen of a set ([Pack.keys]). */
    val id get() = "set|$key"
    /** What it is set to in [p], in a few words, so a person sees what they send. */
    fun says(p: Prefs): String = when (this) {
        Colours -> listOfNotNull(if (p.room == Room.Custom) p.theme?.name?.ifBlank { null } ?: tr("Your own") else p.room.label, p.accent.label.takeIf { p.room != Room.Custom })
        Cards -> listOf(p.names.label, p.letters.label)
        Rows -> listOf(p.homeStyle.label, tr("{1} of {2} shown", HomePart.entries.count { it !in p.homeOff }, HomePart.entries.size))
        Tabs -> listOf(p.dock.label)
        Controls -> listOf(p.controlShade.label, p.buttonGround.label)
        Subtitles -> listOf("${p.size}%", p.text.label, p.edge.label)
        Languages -> listOf(tr("Sound: {1}", p.audio?.let { tr(it) } ?: tr("Automatic")), tr("Subtitles: {1}", if (p.showSubtitles) tr(p.subtitleLang) else tr("Off")))
        Playing -> listOf(if (p.autoNext) tr("Next episode by itself") else tr("Stops after each episode"), "${plainSpeed(p.speeds.films)}×")
        Manga -> listOf(p.reader.fit.label)
        Novels -> listOf(p.bookSize.toString(), p.paper.label)
        Language -> listOf(p.language?.let { appLanguages[it] } ?: tr("As this device"))
    }.joinToString("  ·  ")
    companion object { fun of(key: String) = entries.firstOrNull { it.key == key } }
}
private fun plainSpeed(s: Float) = if (s % 1f == 0f) s.toInt().toString() else s.toString()

/** Parts of a field that stay this device's: posters' sizes on each kind of device and which way sources' lie, and a reader's brightness on this screen. */
private val STAYS = mapOf("posters" to setOf("sizes", "watchSize", "gridSize", "across"), "reader" to setOf("light"))
/** A file of the person's own, which isn't in a set. */
private const val OWN_FONT = "Own"
private val whole = Json { encodeDefaults = true; ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

/** [lines] of [p] as a set carries them: by the line's key, each of its settings, one set to none said as null. */
fun setupOf(p: Prefs, lines: Collection<SetupLine> = SetupLine.entries): Map<String, JsonObject> {
    val o = whole.encodeToJsonElement(Prefs.serializer(), p).jsonObject
    return lines.associate { l -> l.key to JsonObject(l.fields.associateWith { f ->
        val v = o[f] ?: JsonNull
        when { f in STAYS && v is JsonObject -> JsonObject(v.filterKeys { it !in STAYS.getValue(f) }); f == "font" && p.font.name == OWN_FONT -> null; else -> v }
    }.mapNotNull { (k, v) -> v?.let { k to it } }.toMap()) }
}

/**
 * [p] with a set's settings: each line by itself, so one a newer version wrote in a way not known here is left and the rest are
 * taken; only a line's own fields, whatever else came. The person's own themes stay beside those that come.
 */
fun withSetup(p: Prefs, setup: Map<String, JsonObject>): Prefs = setup.entries.fold(p) { now, (key, came) ->
    val line = SetupLine.of(key) ?: return@fold now
    runCatching {
        val mine = whole.encodeToJsonElement(Prefs.serializer(), now).jsonObject
        val got = speedMoved(JsonObject(came)).filterKeys { it in line.fields }.mapValues { (f, v) -> val m = mine[f]; if (f in STAYS && v is JsonObject && m is JsonObject) JsonObject(m + v.filterKeys { it !in STAYS.getValue(f) }) else v }
        val next = whole.decodeFromJsonElement(Prefs.serializer(), JsonObject(mine + got))
        if (line != SetupLine.Colours) next
        else next.copy(themes = now.themes + next.themes.filter { t -> now.themes.none { it.sameAs(t) || it.id == t.id } })
    }.getOrDefault(now)
}
/** [p] with [lines] as they were in [was]: a set's settings taken back ([Store.setupBack]). */
fun withoutSetup(p: Prefs, was: Prefs, lines: Collection<SetupLine>): Prefs = runCatching {
    val now = whole.encodeToJsonElement(Prefs.serializer(), p).jsonObject; val old = whole.encodeToJsonElement(Prefs.serializer(), was).jsonObject
    whole.decodeFromJsonElement(Prefs.serializer(), JsonObject(now + lines.flatMap { it.fields }.associateWith { old[it] ?: JsonNull }))
}.getOrDefault(p)
/** What a set's settings look like, to show of them: the app's own with them on top. */
fun setupShown(setup: Map<String, JsonObject>) = withSetup(Prefs(), setup)
