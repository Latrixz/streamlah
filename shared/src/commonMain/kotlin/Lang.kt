package com.streamlah

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.json.Json

/** The languages the app speaks, each by its own name. English is what the code says. */
val appLanguages = linkedMapOf(
    "en" to "English", "zh" to "简体中文", "zh-Hant" to "繁體中文", "ms" to "Bahasa Melayu", "id" to "Bahasa Indonesia", "fil" to "Filipino", "th" to "ไทย", "my" to "မြန်မာ", "vi" to "Tiếng Việt", "ko" to "한국어", "ja" to "日本語", "ta" to "தமிழ்", "hi" to "हिन्दी",
    "es" to "Español", "pt" to "Português (Brasil)", "fr" to "Français", "de" to "Deutsch", "ru" to "Русский", "tr" to "Türkçe", "ar" to "العربية",
)

/** What a device's own language comes to here: "zh-TW" is traditional Chinese, and one that isn't there is English. */
fun appLanguage(tag: String): String {
    val p = tag.replace('_', '-').split('-'); val l = p[0].lowercase()
    return when {
        l == "zh" || l == "yue" -> if (p.any { it.equals("Hant", true) } || p.none { it.equals("Hans", true) } && (l == "yue" || p.any { it.uppercase() in setOf("TW", "HK", "MO") })) "zh-Hant" else "zh"
        l == "tl" -> "fil"; l == "in" -> "id"
        else -> l.takeIf { it in appLanguages } ?: "en"
    }
}

/** The language subtitles are first in for one who has the app in [code] ("zh-Hant" is Chinese), as [languagesOf] names it. */
fun subtitlesFor(code: String): String = code.substringBefore('-').lowercase().let { c -> languagesOf.entries.firstOrNull { c in it.value }?.key } ?: "English"

/** The app's language and the subtitles' as chosen together (the first start, a profile's page): [app] null is the device's, [subs] null is no subtitles. */
@androidx.compose.runtime.Immutable data class Languages(val app: String?, val subs: String?)
val Prefs.languages get() = Languages(language, subtitleLang.takeIf { showSubtitles })
fun Prefs.speaking(l: Languages) = copy(language = l.app, showSubtitles = l.subs != null, subtitleLang = l.subs ?: subtitleLang)

object Lang {
    var code by mutableStateOf("en"); private set
    /** Read and laid out from the right. */
    val rtl get() = code == "ar"
    internal var words by mutableStateOf<Map<String, String>>(emptyMap())
    suspend fun use(code: String) {
        Labels.use(code)
        if (code == this.code) return
        words = if (code == "en") emptyMap() else runCatching { Json.decodeFromString<Map<String, String>>(com.streamlah.res.Res.readBytes("files/lang/$code.json").decodeToString()) }.getOrDefault(emptyMap())
        this.code = code
    }
}

/** [s] as it is said in another language than the app's ("ta"): to be read aloud in that language's voice. */
suspend fun phraseIn(code: String, s: String): String {
    val c = code.substringBefore('-').lowercase().let { if (it == "zh" && code.contains("hant", true)) "zh-Hant" else it }
    if (c == "en") return s
    return runCatching { Json.decodeFromString<Map<String, String>>(com.streamlah.res.Res.readBytes("files/lang/$c.json").decodeToString())[s] }.getOrNull() ?: s
}

/** [s] in the language of the app; {1}, {2} are what is put in it. */
fun tr(s: String, vararg a: Any?): String {
    val t = Lang.words[s] ?: s
    return if (a.isEmpty()) t else filled(t, a)
}
/**
 * [t] with each {1}…{9} given its own of [a] (one beyond them, nothing): by hand, as a regex was compiled again at each call, and the
 * player's time and labels call it on every frame of a seek (seen on the projector: ICU's compile among the app thread's busiest).
 */
private fun filled(t: String, a: Array<out Any?>): String {
    val out = StringBuilder(t.length + 16); var i = 0
    while (i < t.length) {
        val c = t[i]
        if (c == '{' && i + 2 < t.length && t[i + 1] in '0'..'9' && t[i + 2] == '}') { a.getOrNull(t[i + 1] - '1')?.let { out.append(it.toString()) }; i += 3 }
        else { out.append(c); i++ }
    }
    return out.toString()
}
/** What goes between the things of a list, in the language in use: a comma, or Chinese and Japanese's 、, or Arabic's ،. */
fun listComma(): String = when (Lang.code) { "zh", "zh-Hant", "ja" -> "、"; "ar" -> "، "; else -> ", " }
/** [s] in capitals as the language in use writes them: Turkish's i keeps its dot (İ), which no other's does. */
fun capitals(s: String) = (if (Lang.code == "tr") s.replace('i', 'İ') else s).uppercase()
/** "1 episode", "2 episodes". */
fun counted(n: Int, what: String) = if (n == 1) tr("{1} $what", n) else tr("{1} ${what}s", n)

/** Words that are data in the code and are said on the screen: the languages have these, too. */
fun spokenData(): Set<String> = genres.keys + animeGenres + exploreLanguages.values + exploreCountries.values + exploreTopics.keys + animeTopics.keys + animeFormats.values + mangaFormats.values + aniSeasons.values + aniSeasonYears.values + aniSources.values + aniRelations.values + aniCountries.values + aniStaffRoles.values + aniStatuses.flatMap { listOf(aniStatus(it, false), aniStatus(it, true)) } + languagesOf.keys + encodings.keys + kinds.map { it.first } + phrases +
    listOf("episode", "video", "chapter", "new chapter", "book", "new song", "extension", "source", "scraper", "catalog", "title", "stream", "list", "channel", "album", "artist", "track", "folder", "download", "follower", "device", "profile", "line", "server", "day", "film", "bookmark", "row", "website", "song", "tab", "page", "minute", "second").flatMap { listOf("{1} $it", "{1} ${it}s") } + listOf("Completed", "Ongoing", "Released", "Ended", "Returning Series", "Not out yet", "Canceled", "In Production", "Post Production", "Planned", "Live", "Anime", "Me", "The system's", "Another address", "Multi-language", "All languages", "Other") +
    Tab.entries.map { it.word } + Panel.entries.map { it.word } + Fit.entries.map { it.word } + Graphics.entries.map { it.word } + Reading.entries.map { it.word } + OtherPanels.entries.map { it.word } + PageFit.entries.map { it.word } + PageTurn.entries.map { it.word } + PageGround.entries.map { it.word } + PageFilter.entries.map { it.word } + PageTint.entries.map { it.word } + TapZones.entries.map { it.word } + Paper.entries.map { it.word } + Names.entries.map { it.word } + WatchCards.entries.map { it.word } + EpisodeLayout.entries.map { it.word } + SeenLook.entries.map { it.word } + BannerSize.entries.map { it.word } + HomeStyle.entries.map { it.word } + AppLetters.entries.map { it.word } + TopBar.entries.map { it.word } + Corners.entries.map { it.word } + Motion.entries.map { it.word } + HomePart.entries.map { it.word } + Dock.entries.map { it.word } + Room.entries.map { it.word } + Accent.entries.map { it.word } + christmasLooks.map { it.word } +
    Hide.entries.flatMap { listOf(it.word, it.more) } + Swipe.entries.map { it.word } + Tint.entries.map { it.word } + Edge.entries.map { it.word } + Letters.entries.map { it.word } + SkipKind.entries.map { it.word } + Reach.entries.map { it.word } + Part.entries.map { it.word } + Feature.entries.flatMap { listOf(it.word, it.more) } + SpaceWay.entries.map { it.word } +
    Kindof.entries.map { it.word } + StreamOrder.entries.map { it.word } + SizeBand.entries.map { it.word } + listOf("This is how your novels will sound.") + PartyProblem.entries.map { it.said } + SubtitlePlace.entries.map { it.more } + Tracker.entries.map { it.more } + OnList.entries.map { it.word } + ServerKind.Smb.word + ServerKind.Website.word + SiteStep.entries.map { it.word } + TorrentStage.entries.map { it.word } + Folder.entries.map { it.word } + playerGroups() + Shade.entries.map { it.word } + ButtonGround.entries.map { it.word } + ControlBar.entries.map { it.word } + Ctl.entries.map { it.word } + ControlsKind.entries.flatMap { listOf(it.word, it.note) } +
    MusicKind.entries.map { it.word } + YoursTab.entries.map { it.word } + YoursSort.entries.map { it.word } + YoursOnly.entries.map { it.word } + NowPart.entries.map { it.word } + MusicSearch.KINDS + Repeat.entries.map { it.word } + audiusGenres + radioTags.map(::radioTagWord) + Media.entries.flatMap { listOf(it.word, it.short) } + readyFills.map { it.second } +
    Purpose.entries.map { it.word } + Order.entries.map { it.word } + Pane.entries.map { it.word } + spokenLanguages.values + searchExamples + pickWords + HandleProblem.entries.map { it.word } +
    PlayerLook.entries.flatMap { listOf(it.word, it.about) } + LookKind.entries.map { it.word } + LookCover.entries.map { it.word } + LookLetters.entries.map { it.word } + LookWords.entries.map { it.word } + SoundEffect.entries.flatMap { listOf(it.word, it.about) } + SoundQuality.entries.flatMap { listOf(it.word, it.about) } + SoundPreset.entries.map { it.word } +
    StatSpan.entries.map { it.word } + Rank.entries.map { it.word } + TermWay.entries.map { it.word } + Pen.entries.map { it.word } +
    AiStyle.entries.flatMap { listOf(it.word, it.about) } + DeviceSort.entries.map { it.word } + SyncPart.entries.flatMap { listOf(it.word, it.about) } + NovelTab.entries.map { it.word } + NatureSound.entries.map { it.word } + Scene.entries.map { it.word } + LightLook.entries.map { it.word } + Follows.entries.map { it.word } + GlassLook.entries.map { it.word } + VideoLook.entries.map { it.word } + Upscale.entries.flatMap { listOf(it.word, it.about) } + listOf("Upscaling", "Looks", "Adjust", "Presets") + frameKinds.map { it.word } + Rarity.entries.map { it.word } + FrameGroup.entries.map { it.word } + Season.entries.map { it.word } + frameFilterWords() + monthWords() +
    googleLanguages.map { it.english } + LibrarySort.entries.map { it.word } + LibraryOnly.entries.map { it.word } + Narrow.entries.map { it.word } + SongSkip.entries.map { it.word } + AdviceLook.entries.map { it.word } + NewDownloads.entries.map { it.word } + Buzz.entries.map { it.word } + AppIcon.entries.map { it.word } + KotatsuParts.words + EpisodeKind.entries.map { it.word } + AutoTranslate.entries.map { it.word } + PlanSort.entries.map { it.word } + SetupPart.entries.map { it.word } + SetupLine.entries.map { it.word }
