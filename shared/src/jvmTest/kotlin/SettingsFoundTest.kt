package com.streamlah

import java.io.File
import kotlin.test.*

/**
 * Settings' search misses nothing: every line and heading on a page of Settings, read from the code, is in [settingsIndex] with its page
 * ("glass" once found nothing, with Liquid glass on the page). tools/release.sh runs it before anything is built.
 * One that fails: add its name to [settingsIndex], or, where it isn't a setting, to [not] here with why.
 */
class SettingsFoundTest {
    private val code = File("src/commonMain/kotlin")
    /** The files that draw a page's lines, and from where in them (what is before is another page's, or the player's own). */
    private val pages = mapOf(
        "PlayerSettings.kt" to (Part.Player to ""), "SubFonts.kt" to (Part.Player to "fun OwnFontRow"), "NovelPanel.kt" to (Part.Novels to "fun LazyListScope.bookGap"), "BookFonts.kt" to (Part.Novels to "fun LazyListScope.bookLetters"), "AmbiencePanel.kt" to (Part.Novels to ""), "ReaderSettings.kt" to (Part.Manga to "fun LazyListScope.mangaLook"),
        "OwnMpvPage.kt" to (Part.MpvFiles to ""), "ModelsPage.kt" to (Part.Models to ""), "MusicSettings.kt" to (Part.Music to ""), "LightPages.kt" to (Part.Ambient to ""), "GlassPage.kt" to (Part.Glass to ""), "SyncPage.kt" to (Part.Sync to ""), "RemoteSettings.kt" to (Part.Remote to ""), "TrackersPage.kt" to (Part.Trackers to ""), "ServersPage.kt" to (Part.Servers to ""), "PacksPage.kt" to (Part.Share to ""))
    /** Files that only have the lines' own makings, no page. */
    private val makings = setOf("BackupPage.kt", "SettingLook.kt", "SettingPictures.kt", "ServicesPage.kt", "PlayerPanel.kt", "PlayerSettingsParts.kt", "FirstSources.kt", "AppearancePage.kt")
    /** What is called with words and makes no line: text, buttons, questions, what a held one's menu offers, what is said. A new kind of line isn't here, so it is asked for. */
    private val noLine = setOf("Txt", "aside", "Button", "Sheet", "Said", "good", "bad", "Chip", "Field", "Pill", "ValuePill", "to", "note", "if", "when", "listOf", "listOfNotNull", "told", "Told",
        "ChoosePanel", "StatusCard", "EmptyStart", "ServerError", "SettingHead", "PageHead", "PageName", "PlayerKey", "RoundKey", "PinPad", "Doing", "menuOf", "NameIt",
        // One of a line's colours, said only to who listens to the page.
        "Dot")
    /** Lines search needn't find, and why. */
    private val not = mapOf(
        (Part.Player to "More languages") to "the last card of a list of languages, whose heading is found",
        (Part.HomeRows to "Source") to "whose rows are arranged, not a setting",
        (Part.Models to "Google Translate") to "only where no model runs: found in Services and keys", (Part.Models to "Your own AI") to "as Google Translate",
        (Part.Models to "Speed") to "a model's dots", (Part.Models to "Quality") to "a model's dots",
        (Part.Servers to "Signing in") to "what goes on", (Part.Servers to "Reading its folders") to "what goes on", (Part.Servers to "Looking") to "what goes on",
        (Part.Share to "Settings") to "over the parts of them, each found",
        (Part.Services to "For Explore. A key of your own takes the place of the one built in") to "a note: TMDB is found by its name (settingsAlso)")

    private class Line(val part: Part?, val name: String, val at: String)
    private fun lines(): List<Line> {
        // name( , or name(one, two, before the words.
        val called = Regex("""\b(\w+)\((?:[^()"\n]*,\s*)?tr\("((?:[^"\\]|\\.)*)"""")
        val turn = Regex("""^ {12}(?:is )?Part\.(\w+) ->""")
        val got = ArrayList<Line>()
        fun read(file: String, text: List<String>, from: Int, part: (Int) -> Part?) { for (i in from until text.size) if (!text[i].trim().startsWith("//")) for (m in called.findAll(text[i]))
            if (m.groupValues[1] !in noLine) got += Line(part(i), m.groupValues[2], "$file:${i + 1} ${m.groupValues[1]}") }
        for ((f, p) in pages) { val t = File(code, f).readLines(); val from = t.indexOfFirst { p.second in it }; assertTrue(from >= 0, "$f has no ${p.second}")
            // One function of a file: to its end.
            read(f, if (p.second.isEmpty()) t else t.take((from until t.size).first { t[it] == "}" }), from) { p.first } }
        // SettingsScreen.kt: Settings' own list, then a page for each Part.
        val t = File(code, "SettingsScreen.kt").readLines()
        val at = t.mapIndexedNotNull { i, l -> turn.find(l)?.let { i to Part.valueOf(it.groupValues[1]) } }
        assertTrue(at.size >= 14, "only ${at.size} pages read in SettingsScreen.kt: is it written otherwise now?")
        val list = t.indexOfFirst { it.startsWith("private fun LazyListScope.group(") }; val end = (at.last().first until t.size).first { t[it].startsWith("}") }
        assertTrue(list > 0, "Settings' own list isn't where it was")
        read("SettingsScreen.kt", t.take(list), t.indexOfFirst { "fun Lines.addLine()" in it }) { null }
        read("SettingsScreen.kt", t.take(end), at.first().first) { i -> at.last { it.first <= i }.second }
        return got
    }

    @Test fun everyLineFound() {
        val all = lines(); assertTrue(all.size > 200, "only ${all.size} lines read: is the code written otherwise now?")
        val index = settingsIndex.toSet(); val words = Part.entries.map { it.word }.toSet()
        val missing = all.filter { l -> if (l.part == null) l.name !in words && l.name !in frontSettings && l.name !in groups else (l.part to l.name) !in index && (l.part to l.name) !in not }
        assertTrue(missing.isEmpty(), "Settings' search can't find these (SettingsIndex.kt):\n" + missing.joinToString("\n") { "Part.${it.part ?: "(Settings' own list: frontSettings)"} to \"${it.name}\"   ${it.at}" })
        val stale = not.keys.filter { k -> all.none { it.part to it.name == k } }
        assertTrue(stale.isEmpty(), "no line is called these any more: $stale")
    }
    /** The names over the lines of Settings' own list. */
    private val groups = setOf("You", "Extensions", "Watching", "Readers", "App", "About", "Profile", "Found")

    /** A page drawn in a file of its own is read here too. */
    @Test fun everyPageRead() {
        val drawn = code.listFiles().orEmpty().filter { it.extension == "kt" && Regex("""\bSeeksFound\(|\.foundHere\(""").containsMatchIn(it.readText()) }.map { it.name }.toSet()
        assertEquals(emptySet(), drawn - pages.keys - makings - "SettingsScreen.kt", "files with lines of Settings that this test doesn't read")
    }
}
