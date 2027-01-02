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
 * found in the sources that play: the person's own songs and servers first, then YouTube Music, then the others; once the person has put
 * their sources in an order ([order], by id), in that. All are asked at once and taken in turn, so a slow one is waited for only where those before it lack the song.
 */
class SongFinder(private val order: () -> List<String> = { emptyList() }, private val sources: suspend () -> List<MusicSource>) {
    /** Where each was found, for as long as the app runs: played again, or downloaded, without being looked for again. */
    private val known = LinkedHashMap<String, Pair<String, Song>>()
    private val lock = Mutex()
    /** The order [known] was found in: another one may find them elsewhere. */
    private var by = emptyList<String>()

    suspend fun stream(t: Song): MusicStream = find(t) { s, x -> s.stream(x) }
    /** Downloaded from the source it is found in, where that one lets it be. */
    suspend fun keep(t: Song): MusicStream = find(t) { s, x -> if (x.keepable) s.keep(x) else null }

    private suspend fun find(t: Song, open: suspend (MusicSource, Song) -> MusicStream?): MusicStream {
        val mine = order()
        lock.withLock { if (by != mine) { known.clear(); by = mine } }
        val all = sources().filter { !it.catalogue && it.id != RadioBrowser.ID && it.id != t.source }.sortedBy { turn(it, mine) }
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

    companion object {
        private const val WAIT = 12_000L; private const val KEPT = 400
        /** Where [s] comes in [order]; one not put anywhere in it: the person's own songs and servers before all, any other after. */
        fun turn(s: MusicSource, order: List<String>): Int = if (order.isEmpty()) s.playsFirst else order.indexOf(s.id).let { if (it >= 0) it else if (s.playsFirst == 0) -1 else order.size + s.playsFirst }
    }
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
        // Named in full by one: "Dato' Sri Siti Nurhaliza" as "Siti Nurhaliza". Two words at least ("Queen" isn't Queen Latifah), and as good as the same length.
        if (artists(want.artist).any { a -> artists(got.artist).any { b -> within(words(a), words(b)) || within(words(b), words(a)) } }) return far?.takeIf { it <= 2_000 }
        // Its artist not said, or written in another script: only where the length is as good as the same.
        val unsure = na.isEmpty() || nb.isEmpty() || na.all(::latin) != nb.all(::latin)
        return far?.takeIf { unsure && it <= 2_000 }
    }

    /** Said of a recording without making it another one. */
    private val harmless = setOf("remaster", "remastered", "explicit", "official", "audio", "video", "music", "lyrics", "lyric", "hd", "hq", "4k", "original", "single", "album", "version", "mono", "stereo")
    private val guests = Regex("(?i)[(\\[（【]\\s*(?:feat|ft|featuring|with)\\b[^)\\]）】]*[)\\]）】]")
    /** What sets [x] apart from the plain song: not its guests, nor its name again in another script. */
    private fun apartBy(x: Song): Set<String> {
        val t = named(x).replace(guests, " "); val l = latin(title(t))
        val again = around.findAll(t).map { it.value }.filter { b -> b.any { it.isLetter() } && latin(b) != l }.toList()
        return said(again.fold(t) { a, b -> a.replace(b, " ") }).filter { it !in harmless && !(it.length == 4 && it.all { c -> c.isDigit() }) }.toSet()
    }
    /** What a song is filed under to find [same] ones: those that are have one in common. */
    fun files(x: Song): Set<String> = named(x).let { n -> setOf(plain(title(n))) + brackets(n).map(::plain) }.filter { it.isNotEmpty() }.toSet()
    /** Whether the two are shown as one: stricter than what plays in another's place ([apart]), as a song joined wrongly can't be found. Where it isn't sure, they aren't. */
    fun same(a: Song, b: Song): Boolean = !a.live && !a.artist.isNullOrBlank() && !b.artist.isNullOrBlank() && apartBy(a) == apartBy(b) && apart(a, b) != null

    /** How well [s] is what was typed: its name (and by whom) whole, its name's beginning, every word somewhere in it, some of them, none. Another recording than the plain one, not asked for, a step lower. */
    fun fit(typed: String, s: Song): Int {
        val q = words(typed); val whole = plain(typed); if (whole.isEmpty()) return 0
        val n = named(s); val t = plain(n); val bare = plain(title(n)); val by = names(s.artist); val all = t + " " + by.joinToString(" ") + " " + plain(s.album.orEmpty())
        val rest = if (bare.isNotEmpty() && whole.startsWith(bare)) whole.removePrefix(bare) else if (bare.isNotEmpty() && whole.endsWith(bare)) whole.removeSuffix(bare) else null
        val found = q.count { plain(it) in all }; val makers = by.joinToString(" ")
        val fit = when {
            t == whole || bare == whole || whole in by || rest != null && (by.any { it.startsWith(rest) || rest.startsWith(it) } || rest.isNotEmpty() && q.all { plain(it) in bare || plain(it) in makers }) -> 10
            t.startsWith(whole) -> 8
            found == q.size -> if (q.all { plain(it) in t }) 6 else 5
            found > 0 -> 2
            else -> 0
        }
        return if (fit > 2 && said(n).any { it in versions && it !in q }) fit - 1 else fit
    }
    /** As [fit], for what has a name alone: an artist, album or playlist. */
    fun fit(typed: String, name: String): Int = plain(typed).let { q -> val n = plain(name); if (q.isEmpty()) 0 else if (n == q) 10 else if (n.startsWith(q)) 8 else if (q in n) 6 else if (n.isNotEmpty() && n in q) 5 else if (words(typed).any { plain(it) in n }) 2 else 0 }
    fun sameName(a: String, b: String): Boolean = plain(a).let { it.isNotEmpty() && it == plain(b) }
    /** Whether the two lines under albums name one artist: "Nadia Rahman · 2019" and "Nadia Rahman". */
    fun sameMaker(a: String?, b: String?): Boolean {
        fun of(x: String?): Set<String> = x.orEmpty().split("·", "•").flatMap { names(it) }.filter { p -> p.any { it.isLetter() } && p !in kinds }.toSet()
        val m = of(a)
        return of(b).any { it in m }
    }
    private val kinds = setOf("album", "single", "ep", "compilation", "artist", "playlist")

    private fun within(part: List<String>, whole: List<String>) = part.size >= 2 && whole.windowed(part.size).any { it == part }

    /**
     * [want] under a name in another script: "Sunny Day" by Jay Chou as 晴天 by 周杰倫. The names can't be compared, so only
     * for the first thing a source answers with, where the length is as good as the same and nothing speaks against it.
     */
    fun otherScript(want: Song, first: Song): Boolean {
        if (first.live || want.ms <= 0 || first.ms <= 0 || abs(want.ms - first.ms) > 1_500) return false
        val a = title(named(want)); val b = title(named(first))
        if (a.none { it.isLetter() } || b.none { it.isLetter() } || latin(a) == latin(b)) return false
        if (said(named(want)).filter { it in versions }.toSet() != said(named(first)).filter { it in versions }.toSet()) return false
        val na = names(want.artist); val nb = names(first.artist)
        return na.isNotEmpty() && nb.isNotEmpty() && (na.any { it in nb } || na.all(::latin) != nb.all(::latin))
    }

    /** Those of [found] that are [want], the nearest in length first (one that doesn't say its length after those as good as the same); as they came where equally near. */
    fun best(want: Song, found: List<Song>): List<Song> = found.mapNotNull { x -> apart(want, x)?.let { x to if (want.ms > 0 && x.ms <= 0) 5 else it / 1000 } }.sortedBy { it.second }.map { it.first }
        .ifEmpty { listOfNotNull(found.firstOrNull()?.takeIf { otherScript(want, it) }) }
}
