package com.streamlah

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/**
 * The songs of a catalogue ([MusicSource.catalogue]: Spotify's, Tidal's…, which lists songs and has no sound of its own),
 * found in the sources that play: the person's own songs and servers first, then YouTube Music, then the others. All are
 * asked at once and taken in that order, so a slow one is waited for only where those before it lack the song.
 */
class SongFinder(private val sources: suspend () -> List<MusicSource>) {
    /** Where each was found, for as long as the app runs: played again, or downloaded, without being looked for again. */
    private val known = LinkedHashMap<String, Pair<String, Song>>()
    private val lock = Mutex()

    suspend fun stream(t: Song): MusicStream = find(t) { s, x -> s.stream(x) }
    /** Downloaded from the source it is found in, where that one lets it be. */
    suspend fun keep(t: Song): MusicStream = find(t) { s, x -> if (x.keepable) s.keep(x) else null }

    private suspend fun find(t: Song, open: suspend (MusicSource, Song) -> MusicStream?): MusicStream {
        val all = sources().filter { !it.catalogue && it.id != RadioBrowser.ID && it.id != t.source }.sortedBy { it.playsFirst }
        suspend fun opened(s: MusicSource, x: Song) = try { open(s, x) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        lock.withLock { known[t.key] }?.let { (id, x) -> all.firstOrNull { it.id == id }?.let { opened(it, x) }?.let { return it } }
        val words = listOfNotNull(SongMatch.artists(t.artist).firstOrNull(), SongMatch.sought(t.title)).joinToString(" ")
        return coroutineScope {
            val asked = all.map { s -> s to async { withTimeoutOrNull(WAIT) { try { s.search(words).tracks } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } } } }
            var got: MusicStream? = null; var answered = false
            for ((s, found) in asked) {
                val some = found.await(); if (some != null) answered = true
                for (x in SongMatch.best(t, some.orEmpty()).take(3)) {
                    got = opened(s, x) ?: continue
                    lock.withLock { known.remove(t.key); known[t.key] = s.id to x; if (known.size > KEPT) known.remove(known.keys.first()) }
                    break
                }
                if (got != null) break
            }
            asked.forEach { it.second.cancel() }
            // With no internet none of them says anything of it.
            if (got == null && !answered && all.isNotEmpty()) throw MusicError(tr("It didn't answer"))
            got
        } ?: throw SongNotFound(tr("None of your sources has this song. Add one that plays, such as YouTube Music"))
    }

    private companion object { const val WAIT = 12_000L; const val KEPT = 400 }
}

/** Whether a song of one source is that of another, by its name, its artists and its length. */
object SongMatch {
    /** What makes it another recording: said of one and not of the other, they aren't the same. */
    private val versions = setOf("live", "remix", "mix", "acoustic", "instrumental", "karaoke", "cover", "demo", "nightcore", "slowed", "reverb", "sped", "8d", "piano", "orchestral", "unplugged", "acapella", "mashup", "extended", "tribute", "bgm")
    /** The same thing said another way: Korean sources write Inst. and MR (music recorded, its singing gone). */
    private val alike = mapOf("inst" to "instrumental", "mr" to "instrumental", "반주" to "instrumental", "반주곡" to "instrumental", "노래방" to "karaoke", "라이브" to "live", "리믹스" to "remix")
    private val around = Regex("\\(([^)]*)\\)|\\[([^]]*)]|（([^）]*)）|【([^】]*)】")
    private val with = Regex("(?i)\\b(feat|ft|featuring)\\b\\.?.*$")
    private val between = Regex("(?i)\\s*(?:,|;|&|/|\\+|、|\\bfeat\\b\\.?|\\bft\\b\\.?|\\bfeaturing\\b|\\bwith\\b|\\bx\\b)\\s*")
    private const val LENGTH = 10_000L

    private const val MARKED = "àáâãäåāăąçćčďèéêëēęěğìíîïīįıłñńňòóôõöøōőřśšşșťţțùúûüūůűýÿžźż"
    private const val BARE = "aaaaaaaaacccdeeeeeeegiiiiiiilnnnoooooooorsssstttuuuuuuuyyzzz"
    /** In small letters, the marks on Latin ones gone: "Beyoncé" as "beyonce". */
    private fun bare(x: String) = plainLetters(x).lowercase().map { c -> MARKED.indexOf(c).let { if (it < 0) c else BARE[it] } }.joinToString("")
    private fun plain(x: String) = bare(x).filter { it.isLetterOrDigit() }
    private fun words(x: String) = bare(x).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.map { alike[it] ?: it }
    private fun brackets(x: String) = around.findAll(x).map { m -> m.groupValues.drop(1).first { it.isNotEmpty() || m.value.length == 2 } }.toList()

    /** Its name without what is said about it: "Faded (Live)" and "Faded - Remastered 2011" as Faded. */
    fun title(x: String): String = x.replace(around, " ").replace(with, "").let { t -> t.substringBefore(" - ").ifBlank { t } }.trim().ifEmpty { x.trim() }
    fun artists(x: String?): List<String> = x.orEmpty().split(between).map { it.trim() }.filter { it.isNotEmpty() }

    /** An artist in each way they are written: "아이유 (IU)" as both. */
    private fun names(x: String?) = (artists(x) + x.orEmpty()).flatMap { a -> listOf(a.replace(around, " ")) + brackets(a) }.map(::plain).filter { it.isNotEmpty() }.toSet()
    private fun latin(x: String) = x.none { it.isLetter() && it.code > 0x24F }

    /** [x]'s name, where a video's name has its artist in front ("Alan Walker - Faded"). */
    private fun named(x: Song): String {
        val front = x.title.substringBefore(" - ", ""); if (front.isBlank()) return x.title
        val n = names(front); return if (names(x.artist).any { it in n }) x.title.substringAfter(" - ") else x.title
    }

    /** What is said of a recording beside its name proper: a song called Live and Let Die isn't a live one. */
    private fun said(x: String) = words(x.replace(Regex("(?i)original mix"), " ")).toSet() - words(title(x)).toSet()
    /** What it is searched for by: which recording too, where it isn't the plain one. */
    fun sought(x: String): String = if (said(x).any { it in versions }) x.replace(Regex("[()\\[\\]（）【】]| - "), " ").replace(Regex("\\s+"), " ").trim() else title(x)

    /** How far [got]'s length is from [want]'s, where it is the same song (0 where one doesn't say); null where it isn't. */
    fun apart(want: Song, got: Song): Long? {
        if (got.live) return null
        val a = named(want); val b = named(got)
        val ta = plain(title(a)); val tb = plain(title(b)); if (ta.isEmpty() || tb.isEmpty()) return null
        // A name in another script is often in brackets: "좋은 날 (Good Day)".
        if (ta != tb && brackets(a).none { plain(it) == tb } && brackets(b).none { plain(it) == ta }) return null
        val sa = said(a); val sb = said(b); val va = sa.filter { it in versions }.toSet()
        if (va != sb.filter { it in versions }.toSet()) return null
        // One's remix isn't another's.
        if ("remix" in va && !sa.containsAll(sb) && !sb.containsAll(sa)) return null
        val far = if (want.ms > 0 && got.ms > 0) abs(want.ms - got.ms) else null
        if (far != null && far > LENGTH) return null
        val na = names(want.artist); val nb = names(got.artist)
        if (na.any { it in nb }) return far ?: 0
        // Its artist not said, or written in another script: only where the length is as good as the same.
        val unsure = na.isEmpty() || nb.isEmpty() || na.all(::latin) != nb.all(::latin)
        return far?.takeIf { unsure && it <= 2_000 }
    }

    /** Those of [found] that are [want], the nearest in length first (one that doesn't say its length after those as good as the same); as they came where equally near. */
    fun best(want: Song, found: List<Song>): List<Song> = found.mapNotNull { x -> apart(want, x)?.let { x to if (want.ms > 0 && x.ms <= 0) 5 else it / 1000 } }.sortedBy { it.second }.map { it.first }
}
