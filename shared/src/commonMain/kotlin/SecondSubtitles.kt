package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException

/*
 * Second subtitles: a subtitle file in another language, drawn by the app under the player's own, so that two people watching
 * together each read their own (English and Chinese). The player's own are raised to leave it room. Only a file (the source's,
 * one found online, added or translated): one inside the video is read by the player alone.
 */

/** The second subtitles' letters, beside the first's. */
private const val SECOND_SIZE = .85f

/** A subtitle file's lines, with their words (SubRip, WebVTT, SSA/ASS, TTML), in time's order; drawings, styling and empty lines left out. */
fun cuesIn(text: String): List<Cue> {
    val out = ArrayList<Cue>()
    fun add(a: Long?, b: Long?, said: String) { if (a != null && b != null && b > a && said.isNotBlank()) out += Cue(a, b, said) }
    when (subtitleKind(text)) {
        "ssa" -> {
            val format = Regex("(?m)^Format:\\s*(.*)$").findAll(text).map { it.groupValues[1].split(',').map { f -> f.trim().lowercase() } }.firstOrNull { "start" in it && "text" in it }
            val start = format?.indexOf("start") ?: 1; val end = format?.indexOf("end") ?: 2; val words = format?.indexOf("text") ?: 9
            for (line in text.lineSequence()) {
                if (!line.startsWith("Dialogue:")) continue
                val f = line.removePrefix("Dialogue:").split(',', limit = words + 1)
                if (f.size <= words || Regex("\\\\p[1-9]").containsMatchIn(f[words])) continue
                add(cueClock(f[start]), cueClock(f[end]), cueWords(f[words].replace(Regex("\\{[^}]*\\}"), "").replace("\\N", "\n").replace("\\n", "\n").replace("\\h", " ")))
            }
        }
        "ttml" -> Regex("<p\\b([^>]*)>(.*?)</p>", setOf(RegexOption.DOT_MATCHES_ALL)).findAll(text).forEach { m ->
            val at = m.groupValues[1]
            add(Regex("\\bbegin=\"([^\"]+)\"").find(at)?.let { cueClock(it.groupValues[1]) }, Regex("\\bend=\"([^\"]+)\"").find(at)?.let { cueClock(it.groupValues[1]) },
                cueWords(m.groupValues[2].replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")))
        }
        else -> {
            val time = Regex("((?:\\d+:)?\\d{1,2}:\\d{2}[.,]\\d{1,3})\\s*-->\\s*((?:\\d+:)?\\d{1,2}:\\d{2}[.,]\\d{1,3})")
            val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
            var i = 0
            while (i < lines.size) {
                val m = time.find(lines[i]); i++
                if (m == null) continue
                val from = i
                while (i < lines.size && lines[i].isNotBlank()) i++
                add(cueClock(m.groupValues[1]), cueClock(m.groupValues[2]), cueWords(lines.subList(from, i).joinToString("\n")))
            }
        }
    }
    return out.sortedBy { it.fromMs }
}

/** Its words without styling: tags gone, the few entities a file uses read, each line trimmed. */
private fun cueWords(s: String) = s.replace(Regex("<[^>]*>"), "").replace(Regex("\\{\\\\[^}]*\\}"), "")
    .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ")
    .split('\n').map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")

/** "1:02:03.45", "02:03,450", "3.5s", "1500ms" as milliseconds. */
private fun cueClock(t: String): Long? {
    val s = t.trim()
    if (s.endsWith("ms")) return s.dropLast(2).toDoubleOrNull()?.toLong()
    if (s.endsWith("s") && ':' !in s) return s.dropLast(1).toDoubleOrNull()?.let { (it * 1000).toLong() }
    val parts = s.replace(',', '.').split(':')
    if (parts.size !in 2..3) return null
    val h = if (parts.size == 3) parts[0].toLongOrNull() ?: return null else 0
    val m = parts[parts.size - 2].toLongOrNull() ?: return null
    val sec = parts.last().toDoubleOrNull() ?: return null
    return (h * 3600 + m * 60) * 1000 + (sec * 1000 + .5).toLong()
}

/** What is said at [atMs]: the lines on then, together (two people at once), else null. */
fun saidAt(cues: List<Cue>, atMs: Long): String? {
    val on = cues.filter { atMs >= it.fromMs && atMs < it.toMs }
    return if (on.isEmpty()) null else on.joinToString("\n") { it.text }.lines().distinct().joinToString("\n")
}

/** The lines kept for it: two where many of its lines are two, else one; its words made smaller where they need more. */
fun secondRows(cues: List<Cue>): Int = if (cues.isNotEmpty() && cues.count { '\n' in it.text } * 5 >= cues.size) 2 else 1

/** The player's own subtitles raised over [rows] lines of the second's, and a little more. */
fun Prefs.raisedFor(rows: Int): Prefs = if (rows <= 0) this else copy(raise = raise + secondRoom(rows))

/** How far up the player's own go for [rows] lines of the second's, in hundredths of the picture's height. */
fun Prefs.secondRoom(rows: Int): Int = (rows * 1.3f * 5.33f * SECOND_SIZE * size / 100f + 1.5f).toInt() + 1

/** Of [subs], the one in [lang] ([languagesOf]'s name), where there is one: one made for this stream first, as [forStream] has put them. */
fun secondIn(subs: List<Subtitle>, lang: String?): Subtitle? {
    if (lang == null) return null
    // One translated before is named in the language's own name ("简体中文 (Translated)"); one the app has no name for, in English.
    val own = tongueFor(lang)?.let(::tongueName)
    return subs.firstOrNull { spokenIn(it.lang) == lang || own != null && it.lang.startsWith(own) || it.lang.startsWith(lang, true) }
}

/** The file subtitles of what plays, to choose a second from: those it was given with (made for this stream first), and those kept here. */
fun secondChoices(kept: List<Subtitle>, given: List<Subtitle>, stream: Stream?): List<Subtitle> {
    val all = (kept + given.filter { g -> kept.none { it.lang == g.lang } }).distinctBy { it.url }
    return if (stream == null) all else forStream(all, stream)
}

/** [sub]'s words: a file here read, else fetched as the player would for [of] (its headers, through a source's way where it has one). Null where it can't be. */
suspend fun subtitleText(platform: Platform, sub: Subtitle, of: Stream?): String? = try {
    val bytes = if (sub.url.startsWith("file:")) platform.readBytes(localPath(sub.url))
        else {
            val at = localPath(platform.keep("second.txt", ByteArray(0)))
            if (platform.saveText(sub, of ?: Stream("", sub.url, 0, "", sub.headers, false), at)) platform.readBytes(at) else null
        }
    bytes?.takeIf { it.isNotEmpty() }?.let { b -> subtitleTextOf(if (b.size > 2 && b[0] == 0x1f.toByte() && b[1] == 0x8b.toByte()) gunzip(b) else b) }
} catch (e: CancellationException) { throw e } catch (_: Throwable) { null }

/**
 * A second subtitle's line, drawn under where the player's own are (raised by [raisedFor]), in their look and a little smaller:
 * its words in [rows] lines, made smaller still where they need more.
 */
@Composable
internal fun SecondSubtitle(text: String, p: Prefs, rows: Int, modifier: Modifier) = BoxWithConstraints(modifier) {
    val tall = maxHeight.value
    val base = subtitleStyle(p, tall, subtitleFamily(p))
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val wide = with(density) { (maxWidth - 72.dp).roundToPx().coerceAtLeast(1) }
    val full = tall * .0533f * p.size / 100 * SECOND_SIZE
    // The largest size its words keep to [rows] lines at: a tenth smaller each time, to half.
    val size = remember(text, wide, full, base.fontFamily, base.fontWeight) {
        generateSequence(1f) { it - .1f }.takeWhile { it > .45f }.firstOrNull { f ->
            measurer.measure(text, base.copy(fontSize = (full * f).sp), constraints = Constraints(maxWidth = wide)).lineCount <= rows
        } ?: .5f
    }
    val style: TextStyle = base.copy(fontSize = (full * size).sp)
    // At the top of the room made for it, just under the player's own: a line shorter than the room leaves the rest below, not between them.
    Box(Modifier.align(Alignment.BottomCenter).padding(bottom = (tall * (p.raise - 3).coerceAtLeast(0) / 100f).dp, start = 32.dp, end = 32.dp)
        .height((tall * p.secondRoom(rows) / 100f).dp).fillMaxWidth().padding(top = 3.dp), Alignment.TopCenter) {
        Box(Modifier.background(Color(p.boxTint.at(p.boxSolid))).padding(horizontal = 4.dp)) {
            if (p.edge == Edge.Outline) Txt(text, style.copy(color = if (p.text == Tint.Black) Color.White else Color.Black, drawStyle = Stroke(outlinePx(p, tall, density.density))), maxLines = rows + 1)
            Txt(text, style, maxLines = rows + 1)
        }
    }
}
