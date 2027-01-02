package com.streamlah

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

/** A song's words: each line with when it is sung ([atMs] null where they aren't timed). */
data class Lyrics(val lines: List<Pair<Long?, String>>) { val timed get() = lines.any { it.first != null } }

/** An LRC's lines ("[01:02.34]words", several stamps to a line), in time; plain lines as they are. */
fun parseLyrics(text: String): Lyrics? {
    val stamp = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    val timed = ArrayList<Pair<Long, String>>(); val plain = ArrayList<String>()
    for (raw in text.lines()) {
        val stamps = stamp.findAll(raw).toList()
        if (stamps.isEmpty()) { val l = raw.trim(); if (l.isNotEmpty() && !Regex("""^\[[a-z]+:.*]$""").matches(l)) plain += l; continue }
        val words = raw.substring(stamps.last().range.last + 1).trim()
        for (m in stamps) {
            val frac = m.groupValues[3]; val ms = when (frac.length) { 0 -> 0; 1 -> frac.toInt() * 100; 2 -> frac.toInt() * 10; else -> frac.take(3).toInt() }
            timed += (m.groupValues[1].toLong() * 60_000 + m.groupValues[2].toLong() * 1000 + ms) to words
        }
    }
    return if (timed.isNotEmpty()) Lyrics(timed.sortedBy { it.first }.map { it.first to it.second }) else if (plain.isNotEmpty()) Lyrics(plain.map { null to it }) else null
}

/** Which line is sung at [ms]: the last begun; -1 before the first. */
fun Lyrics.lineAt(ms: Long): Int = lines.indexOfLast { (at, _) -> at != null && at <= ms }

/** Words LRCLIB has for a search: of which song, and whether each line says when it is sung. */
@Immutable class WordsFound(val title: String, val artist: String?, val album: String?, val ms: Long, val text: String) {
    val words by lazy { parseLyrics(text) }; val timed get() = words?.timed == true
    /** Its language, by its English name ([tongueOf]); null where that isn't sure. */ val tongue by lazy { words?.let(::tongueOf) }
    val first by lazy { words?.let(::firstSung) }
}

/**
 * Words for songs: those the person chose or pasted ([own]), else the source's own (their server), else LRCLIB's (lrclib.net: open, no
 * key; asked by name, artist, album and length, and as it asks, with the app's name). What was found is kept on this device ([may]: not
 * in a private space), so they show with no internet too; that there are none is remembered while the app runs.
 */
class MusicLyrics(private val platform: Platform, private val may: () -> Boolean = { false }, private val own: (Song) -> SongWords? = { null }, private val source: suspend (String) -> MusicSource?) {
    private class Known(val text: String?, val from: String?) { val lyrics = text?.let(::parseLyrics) }
    private val known = HashMap<String, Known>()
    private var mine: Pair<String, Known>? = null
    private val one = Mutex()
    private val files = KeptFiles(platform, "$CACHE/music-words.txt", if (platform.lowMemory) 300 else 2000)
    private val agent = mapOf("User-Agent" to "Streamlah v$APP_VERSION (https://github.com/Latrixz/streamlah)", "Accept" to "application/json")

    private fun chosen(s: Song): Known? = own(s)?.let { w -> w.text?.let { t -> mine?.takeIf { it.first == t }?.second ?: Known(t, w.from).also { mine = t to it } } }
    private fun has(s: Song) = chosen(s) ?: known[s.key]
    /** Its words, where they are here already. */
    fun now(s: Song): Lyrics? = has(s)?.lyrics
    /** They were looked for, or needn't be. */
    fun asked(s: Song) = s.live || has(s) != null
    /** Where they came from ("lrclib"); null for the source's, or the person's own. */
    fun from(s: Song) = has(s)?.from
    fun text(s: Song) = has(s)?.text

    suspend fun of(s: Song): Lyrics? {
        if (s.live) return null
        has(s)?.let { return it.lyrics }
        return one.withLock {
            has(s)?.let { return@withLock it.lyrics }
            val file = "$CACHE/words-" + sha256(s.key).take(24) + ".txt"
            val kept = if (may()) runCatching { platform.read(file) }.getOrNull()?.takeIf { '\n' in it }?.let { Known(it.substringAfter('\n'), it.substringBefore('\n').ifEmpty { null }) }?.takeIf { it.lyrics != null } else null
            var reached = true
            val got = kept ?: try { source(s.source)?.lyrics(s) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }?.let { Known(it, null) }?.takeIf { it.lyrics != null }
                ?: try { lrclib(s) } catch (e: CancellationException) { throw e } catch (_: Throwable) { reached = false; null }?.let { Known(it, "lrclib") }
            // Not reached: looked for again the next time, not taken for one without words.
            if (got != null || reached) known[s.key] = got ?: Known(null, null)
            if (got != null && may()) runCatching { if (kept == null) platform.write(file, got.from.orEmpty() + "\n" + got.text); files.touch(file) }
            got?.lyrics
        }
    }
    /** Looked for once more where there were none: it has another name. */
    fun again(s: Song) { if (known[s.key]?.lyrics == null) known.remove(s.key) }
    /** Clear cache. */
    suspend fun clear() = files.clear()

    /** What LRCLIB has for [words] (a name, an artist): the timed ones first. */
    suspend fun find(words: String): List<WordsFound> {
        val a = platform.send("https://lrclib.net/api/search?q=${encodePart(words)}", agent, null, "GET")
        if (!a.ok) throw MusicError(tr("It didn't answer"))
        return (Json.parseToJsonElement(a.text) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { o ->
            val text = textOf(o)?.takeIf { parseLyrics(it) != null && it.length <= SongWords.MOST } ?: return@mapNotNull null
            WordsFound(o.musicText("trackName") ?: return@mapNotNull null, o.musicText("artistName"), o.musicText("albumName"), ((o["duration"] as? JsonPrimitive)?.doubleOrNull ?: 0.0).let { (it * 1000).toLong() }, text)
        }.sortedBy { if (it.timed) 0 else 1 }.distinctBy { it.text }.take(30)
    }
    private fun textOf(o: JsonObject) = (o["syncedLyrics"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: (o["plainLyrics"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private suspend fun lrclib(s: Song): String? {
        val artist = s.artist ?: return null
        fun pick(o: JsonObject?) = o?.let(::textOf)?.takeIf { parseLyrics(it) != null }
        val q = "track_name=${encodePart(s.title)}&artist_name=${encodePart(artist)}" + (s.album?.let { "&album_name=${encodePart(it)}" } ?: "") + (if (s.ms > 0) "&duration=${s.ms / 1000}" else "")
        val a = platform.send("https://lrclib.net/api/get?$q", agent, null, "GET")
        if (a.ok) pick(runCatching { Json.parseToJsonElement(a.text) as JsonObject }.getOrNull())?.let { return it }
        // Not found as it is named: a search by its name and artist, the timed ones first.
        val b = platform.send("https://lrclib.net/api/search?track_name=${encodePart(s.title)}&artist_name=${encodePart(artist)}", agent, null, "GET")
        if (!b.ok) return null
        val all = runCatching { Json.parseToJsonElement(b.text) as JsonArray }.getOrNull().orEmpty().mapNotNull { it as? JsonObject }
        val near = all.filter { o -> s.ms <= 0 || ((o["duration"] as? JsonPrimitive)?.doubleOrNull?.let { kotlin.math.abs(it * 1000 - s.ms) < 4000 } ?: false) }
        return pick(near.firstOrNull { it["syncedLyrics"] is JsonPrimitive && it["syncedLyrics"] !is JsonNull } ?: near.firstOrNull())
    }
}

/**
 * What a source doesn't say of a song, from MusicBrainz (its album) and the Cover Art Archive (the album's picture):
 * asked once a second at most, as MusicBrainz asks, with the app's name; what was found kept while the app runs.
 */
class MusicFacts(private val platform: Platform) {
    private val known = HashMap<String, Song?>()
    private val one = Mutex()
    private var last = 0L
    private val agent = mapOf("User-Agent" to "StreamLah/$APP_VERSION ( https://github.com/Latrixz/streamlah )", "Accept" to "application/json")

    /** [s] with an album and its picture where it had none; null where nothing was found. [folder]: what its file's folder is called, often its album: that one's where the song is on it. */
    suspend fun fill(s: Song, folder: String? = null): Song? = one.withLock {
        if (s.live || s.art != null && s.album != null || s.artist == null) return null
        if (known.containsKey(s.key)) return known[s.key]
        val wait = 1100 - (platform.now() - last); if (wait > 0) kotlinx.coroutines.delay(wait)
        last = platform.now()
        val got = runCatching {
            val about = "recording:\"${s.title.replace("\"", "")}\" AND artist:\"${s.artist.replace("\"", "")}\""
            suspend fun ask(q: String): List<JsonObject>? {
                suspend fun once() = platform.send("https://musicbrainz.org/ws/2/recording/?query=${encodePart(q)}&fmt=json&limit=15", agent, null, "GET")
                // It is often too busy for a moment: asked twice more, a little later each time.
                var a = once(); for (n in 1..2) if (a.code == 503) { kotlinx.coroutines.delay(2_000L * n); last = platform.now(); a = once() }
                return if (!a.ok) null else ((Json.parseToJsonElement(a.text) as JsonObject)["recordings"] as? JsonArray)?.mapNotNull { it as? JsonObject }
            }
            // On the album it is said to be on, where that is known; of all it is on, else.
            val on = (s.album ?: folder)?.replace("\"", "")?.trim()?.takeIf { it.isNotEmpty() }
            fun JsonObject.onIt() = musicText("title").equals(on, true)
            fun JsonObject.releases() = (this["releases"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            val there = on?.let { ask("$about AND release:\"$it\"") ?: return@runCatching null }?.filter { r -> r.releases().any { it.onIt() } }.orEmpty()
            if (on != null && there.isEmpty()) { kotlinx.coroutines.delay(1100); last = platform.now() }
            val recordings = there.ifEmpty { ask(about) ?: return@runCatching null }
            // By this very artist and of this very name, not another of the same words.
            fun JsonObject.by() = (this["artist-credit"] as? JsonArray)?.firstOrNull()?.let { it as? JsonObject }?.musicText("name")
            val same = recordings.filter { ((it["score"] as? JsonPrimitive)?.intOrNull ?: 0) >= 90 && it.by().equals(s.artist, true) && it.musicText("title").equals(s.title, true) }
            // A live or other version says so in its disambiguation: the plain one first.
            val releases = same.filter { it.musicText("disambiguation") == null }.ifEmpty { same }
                .flatMap { it.releases() }.let { all -> all.filter { it.onIt() }.ifEmpty { all } }
            // The album it first came out on: official, an album, not a compilation or a live one; the earliest.
            fun JsonObject.group() = this["release-group"] as? JsonObject
            fun JsonObject.plain() = musicText("status") == "Official" && group()?.musicText("primary-type") == "Album" && (group()?.get("secondary-types") as? JsonArray).isNullOrEmpty()
            val release = (releases.filter { it.plain() }.ifEmpty { releases.filter { it.musicText("status") == "Official" } }.ifEmpty { releases })
                .minByOrNull { it.musicText("date")?.takeIf { d -> d.length >= 4 } ?: "9999" } ?: return@runCatching null
            val group = (release["release-group"] as? JsonObject)?.musicText("id")
            val art = s.art ?: group?.let { "https://coverartarchive.org/release-group/$it/front-500" }
            s.copy(album = s.album ?: release.musicText("title"), art = art)
        }.getOrNull()
        // Busy (it says so to those who ask too often): asked again another time.
        if (got != null) known[s.key] = got
        got
    }
}
