package com.streamlah

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable

/** What the system shows of what plays (lock screen, notification, a computer's now playing), and is told to do from there. */
@Immutable data class NowPlaying(val title: String, val artist: String?, val album: String?, val art: String?, val durationMs: Long, val positionMs: Long, val playing: Boolean, val live: Boolean, val hasNext: Boolean, val hasPrevious: Boolean,
    /** Whether it is among the songs liked; null where it can't be (an audiobook, a private space). */ val liked: Boolean? = null, /** Whether the queue is shuffled; null where that says nothing. */ val shuffled: Boolean? = null)

/** Pressed elsewhere: on headphones, a lock screen, a notification, a keyboard's media keys. */
sealed interface Remote {
    data object Play : Remote; data object Pause : Remote; data object Toggle : Remote
    data object Next : Remote; data object Previous : Remote; data object Stop : Remote
    data object Like : Remote; data object Shuffle : Remote
    data class SeekTo(val ms: Long) : Remote
}

/** What an [AudioOut] tells, from any thread. */
interface AudioEvents {
    /** The song played to its end, with nothing to follow it. */
    fun ended()
    /** The one readied by [AudioOut.follow] began, without a gap. */
    fun followed()
    fun failed(why: String?)
    fun remote(r: Remote)
}

/**
 * Sound alone, played on: mpv on computers and iPhones, Android's own player in a media session of its own; and the
 * system's controls for it (lock screen, notification, headphones, media keys) where it has them.
 */
interface AudioOut {
    var events: AudioEvents?
    /** Plays [s] from [startMs]. A [live] one has no end and can't be sought in. */
    fun open(s: MusicStream, startMs: Long, live: Boolean, about: NowPlaying)
    /** Readies [s] to follow what plays without a gap, where it can; null for nothing. */
    fun follow(s: MusicStream?, about: NowPlaying?)
    fun play()
    fun pause()
    fun seek(ms: Long)
    fun stop()
    val positionMs: Long
    val durationMs: Long
    val playing: Boolean
    val buffering: Boolean
    /** Tells the system what plays; null takes it away. */
    fun show(n: NowPlaying?)
    /** 0 to 1. */
    fun volume(v: Float) {}
    /** How fast it plays, the voice's pitch kept: 1 as it is (an audiobook's 1.5). */
    fun speed(x: Float) {}
    /** How what plays sounds ([SongSound]): its equaliser and effect; null as it is. It stays for what follows. */
    fun shape(s: SongSound?) {}
    /** Whether songs come out about as loud as each other, and the silence they end in is listened for ([quiet]). It stays for what follows. */
    fun flow(f: MusicFlow) {}
    /** It has been silent for a moment, as it is heard now. */
    val quiet: Boolean get() = false
    /** On to what follows, now ([follow]). */
    fun hop() {}
    /** [s] got ready at its start, silent and paused, to be played beside another ([BlendedOut]). */
    fun ready(s: MusicStream, about: NowPlaying?) { open(s, 0, false, about ?: NowPlaying("", null, null, null, 0, 0, false, false, false, false)); pause() }
    /** Put by until it is needed again: what it played is over. */
    fun rest() = stop()
    /** Whether this is the one the system is told of, of two that play beside each other. */
    fun lead(on: Boolean) {}
    /** It can read a song's sound without playing it ([hear]). */
    val hears: Boolean get() = false
    /** The whole of [s] read as fast as it comes, unheard, into [ear], while what plays plays on; false where it couldn't be. */
    suspend fun hear(s: MusicStream, ear: Ear): Boolean = false
    /** What the sound playing is, where the player says; null until it is known. */
    val sound: SoundIs? get() = null
    /** How hard the song strikes and how loud it is as it is heard now ([SongBeat.at]), put in [into]; false where the player can't say. Asked on the main thread, at each frame that shows it. */
    fun heard(into: FloatArray): Boolean = false
}

/** A sound's kind (as FFmpeg or Android names it), bits and samples a second; 0 where not known. */
@Immutable data class SoundIs(val codec: String, val bits: Int = 0, val hz: Int = 0) {
    /** "MP3 · 320 kbps", "FLAC · 44.1 kHz". */
    fun said(both: Boolean = false): String {
        val c = codec.lowercase().substringAfterLast('/')
        val name = when { "flac" in c -> "FLAC"; "alac" in c -> "ALAC"; c.startsWith("pcm") || c == "raw" || "wav" in c -> "WAV"; "opus" in c -> "Opus"; "vorbis" in c -> "Vorbis"; "mp4a" in c || "aac" in c -> "AAC"; "mp3" in c || "mpeg" in c -> "MP3"; "eac3" in c -> "E-AC-3"; "ac3" in c -> "AC-3"; else -> c.uppercase() }
        val whole = name == "FLAC" || name == "ALAC" || name == "WAV"
        val rate = if (hz <= 0) null else (hz / 100).let { "${it / 10}" + (if (it % 10 == 0) "" else ".${it % 10}") + " kHz" }
        val flow = if (bits <= 0) null else "${(bits + 500) / 1000} kbps"
        return listOfNotNull(name, flow.takeIf { !whole }, rate.takeIf { whole || both || flow == null }).joinToString(" · ")
    }
}

@Serializable enum class Repeat(val word: String) { Off("Repeat off"), All("Repeat all"), One("Repeat one"); val label get() = tr(word) }

/**
 * What is to be played, in order: [at] is the song playing. Shuffled, the songs after it are put in a new order, and the
 * old one is kept to go back to. A song may be in it more than once.
 */
class MusicQueue(private val random: kotlin.random.Random = kotlin.random.Random) {
    val songs = mutableStateListOf<Song>()
    var at by mutableIntStateOf(-1); private set
    var shuffled by mutableStateOf(false); private set
    var repeat by mutableStateOf(Repeat.Off)
    /** The order before shuffling. */
    private var before: List<Song>? = null
    /** Where it came from: the album, playlist or list it was started from. */
    var from by mutableStateOf<MusicItem?>(null)
    /** The song a radio was started from, while what follows is that radio ([MusicRadio]). */
    var radio by mutableStateOf<Song?>(null); private set
    /** Those that follow by themselves, no one having asked for them, by their keys: what the person adds comes before them. */
    var likes: Set<String> = emptySet(); private set
    /** It ends with its last song: nothing like it was found, or the person took away what followed. */
    var stays = false

    val now: Song? get() = songs.getOrNull(at)

    fun set(list: List<Song>, start: Int, shuffle: Boolean, from: MusicItem? = null) {
        songs.clear(); songs.addAll(list); at = start.coerceIn(0, (list.size - 1).coerceAtLeast(0)).takeIf { list.isNotEmpty() } ?: -1
        this.from = from; radio = null; likes = emptySet(); stays = false; before = null; shuffled = false
        if (shuffle) { if (list.size > 1) at = random.nextInt(list.size); shuffle(true) }
    }
    /** What a room's queue is ([Together]): [list], with the one at [i] playing. */
    fun mirror(list: List<Song>, i: Int) { if (songs.toList() != list) { songs.clear(); songs.addAll(list) }; at = i.coerceIn(-1, list.lastIndex); from = null; radio = null; likes = emptySet(); before = null; shuffled = false; repeat = Repeat.Off; stays = true }
    fun go(i: Int) { if (i in songs.indices) { at = i; if (songs[i].key in likes) from = null } }
    /** After the one playing; the first where nothing plays. */
    fun playNext(list: List<Song>) {
        if (list.isEmpty()) return
        if (at < 0) { set(list, 0, false); return }
        stays = false; songs.addAll(at + 1, list); before = before?.let { b -> b + list }
    }
    fun add(list: List<Song>) {
        if (at < 0) { set(list, 0, false); return }
        stays = false
        val i = if (likes.isEmpty()) -1 else (at + 1..songs.lastIndex).firstOrNull { songs[it].key in likes } ?: -1
        if (i < 0) songs.addAll(list) else songs.addAll(i, list)
        before = before?.let { it + list }
    }
    /** [list], like [s], after the last one, by itself. */
    fun goOn(s: Song, list: List<Song>) { songs.addAll(list); before = before?.let { it + list }; radio = s; likes = list.mapTo(HashSet()) { it.key } }
    /** More of a radio, however it began. */
    fun more(list: List<Song>) { songs.addAll(list); before = before?.let { it + list }; if (likes.isNotEmpty()) likes = likes + list.map { it.key } }
    /** What was to follow by itself taken away again. */
    fun dropLikes() {
        if (likes.isEmpty()) return
        for (i in songs.lastIndex downTo at + 1) if (songs[i].key in likes) songs.removeAt(i)
        val now = now; before = before?.filter { it.key !in likes || it.key == now?.key }; radio = null; likes = emptySet()
    }
    /** An album or a list still plays, and songs like it are only to follow it. */
    val ahead get() = likes.isNotEmpty() && now?.key !in likes && songs.count { it.key !in likes } > 1
    /** [s] put at [i], what plays playing on. */
    fun put(i: Int, s: Song) { if (at < 0 || i !in 0..songs.size) return; songs.add(i, s); if (i <= at) at++; before = before?.let { it + s } }
    fun move(from: Int, to: Int) {
        if (from !in songs.indices || to !in songs.indices || from == to) return
        val s = songs.removeAt(from); songs.add(to, s)
        at = when { at == from -> to; from < at && to >= at -> at - 1; from > at && to <= at -> at + 1; else -> at }
    }
    /** Takes away the song at [i]; true where that was the one playing. */
    fun remove(i: Int): Boolean {
        if (i !in songs.indices) return false
        val s = songs.removeAt(i); before = before?.let { b -> b.toMutableList().also { it.remove(s) } }
        return when { i < at -> { at--; false }; i == at -> { if (at >= songs.size) at = songs.size - 1; true }; else -> false }
    }
    /** What follows the one playing, put in the order of [list]; one that isn't in it any more is left at the end, one gone since isn't brought back. */
    fun arrangeAfter(list: List<Song>) {
        val rest = songs.drop(at + 1).toMutableList()
        val now = list.mapNotNull { s -> rest.indexOfFirst { it.key == s.key }.takeIf { it >= 0 }?.let { rest.removeAt(it) } } + rest
        for ((i, s) in now.withIndex()) if (songs[at + 1 + i] != s) songs[at + 1 + i] = s
    }
    /** [list] after the one playing, in place of what followed: [s]'s radio. */
    fun radio(s: Song, list: List<Song>) { clearAfter(); songs.addAll(list); before = null; shuffled = false; from = null; radio = s; stays = false }
    /** Takes away what follows the one playing: not brought back by shuffling off either. */
    fun clearAfter() { radio = null; likes = emptySet(); stays = true; while (songs.size > at + 1) songs.removeAt(songs.size - 1); before = before?.let { songs.toList() } }
    fun shuffle(on: Boolean) {
        if (on == shuffled) return
        val now = now
        if (on) {
            before = songs.toList()
            val rest = songs.filterIndexed { i, _ -> i != at }.shuffled(random)
            songs.clear(); if (now != null) songs.add(now); songs.addAll(rest); at = if (now != null) 0 else -1
        } else {
            val b = before ?: songs.toList()
            // Where the one playing was, counting the same song twice as the first of them.
            val i = if (now == null) -1 else b.indexOf(now)
            songs.clear(); songs.addAll(b); at = i
        }
        shuffled = on
    }
    /** What follows by itself (or by [asked], the next button, which passes over repeating one song). */
    fun nextIndex(asked: Boolean): Int? = when {
        at < 0 -> null
        repeat == Repeat.One && !asked -> at
        at + 1 < songs.size -> at + 1
        repeat != Repeat.Off -> 0
        else -> null
    }
    fun previousIndex(): Int = when { at > 0 -> at - 1; repeat != Repeat.Off -> songs.size - 1; else -> 0 }
}

/**
 * Plays the queue: each song's stream asked of its source as it comes, the next readied to follow it without a gap,
 * what plays told to the system, and its buttons heard. Songs kept for offline play from their files.
 */
class MusicPlayer(
    private val scope: CoroutineScope,
    private val out: () -> AudioOut?,
    private val source: suspend (String) -> MusicSource?,
    /** A song's file, where it is kept on this device. */
    private val kept: (Song) -> String?,
    private val onStarted: (Song) -> Unit,
    private val notice: (String) -> Unit,
    /** What plays, each time it is told to the system; null once it stops. */
    private val told: (NowPlaying?) -> Unit = {},
    private val clock: () -> Long = { 0L },
    /** Told how long has just been heard (sound playing, not loading), some of it at a time; 0 as it pauses or stops. */
    private val heard: (Long) -> Unit = {},
    /** Another player, for a song that begins while the last one ends; null where there is none. */
    private val beside: () -> AudioOut? = { null },
) {
    val queue = MusicQueue()
    var playing by mutableStateOf(false); private set
    var buffering by mutableStateOf(false); private set
    var positionMs by mutableLongStateOf(0L); private set
    var durationMs by mutableLongStateOf(0L); private set
    var failed by mutableStateOf<String?>(null); private set
    /** Whether a song is liked, and a like pressed elsewhere (the notification's heart). */
    var likes: (Song) -> Boolean? = { null }; var onLike: (Song) -> Unit = {}
    /** Few are left of a radio: more are to come. */
    var onLow: () -> Unit = {}
    /** The last song plays and nothing is to follow it: songs like it are looked for ([goesOn] says what was found), and whether they still are. */
    var onLast: () -> Unit = {}; var looking: () -> Boolean = { false }
    /** What follows a song chosen alone where nothing like it can be played: the other results of its search. */
    private var spare: List<Song> = emptyList()
    /** The song is over, or Next was pressed, before those like it were found: what is done if there are none. */
    private var waiting: (() -> Unit)? = null
    /** The full player is open. */
    var open by mutableStateOf(false)
    /** How fast [Song] plays: an audiobook's as the person set it, a song as it is. */
    var rateOf: (Song) -> Float = { 1f }
    /** How a song sounds, as the person set it ([MusicTones]); null as it is. */
    var soundOf: (Song) -> SongSound? = { null }
    /** The song's beat and how loud it is as it is heard ([AudioOut.heard]). */
    fun heard(into: FloatArray): Boolean = audio?.heard(into) == true
    /** The sound was changed: heard at once in what plays. */
    fun reshape() { queue.now?.let { audio?.shape(soundOf(it)) } }
    /** How songs follow each other ([MusicFlow]): a song's own, as an audiobook's parts and a station are left alone. */
    var flowOf: (Song) -> MusicFlow = { MusicFlow() }
    /** That was changed: the next is readied again. */
    fun reflow() { if (together != null) return; val s = queue.now ?: return; audio?.flow(flowOf(s)); if (!coming) ready() }
    /** From [a] to [b]: an album's songs run on as they were recorded. */
    private fun between(a: Song, b: Song): MusicFlow { val f = flowOf(a); val g = flowOf(b); return f.copy(blend = if (a.album != null && a.album == b.album && a.source == b.source) 0 else minOf(f.blend, g.blend)) }
    /** The one playing is the last before a pause (an audiobook's sleep timer, at the end of its part): nothing follows it. */
    var holdAfter by mutableStateOf(false)
    /** When the sleep timer pauses it (the device's clock); null for none. At the end of what plays is [holdAfter]. */
    var sleepAt by mutableStateOf<Long?>(null); private set
    /** Pauses after [minutes], or at the end of what plays (0); null for no timer. */
    fun sleep(minutes: Int?) { sleepAt = if (minutes == null || minutes == 0) null else clock() + minutes * 60_000L; hold(minutes == 0) }
    /** What the sound is: as it is first told of each song, not each moment's bits. */
    var sound by mutableStateOf<SoundIs?>(null); private set
    /** 0 to 1, of this player alone. */
    var volume by mutableFloatStateOf(1f); private set
    fun volume(v: Float) { volume = v.coerceIn(0f, 1f); audio?.volume(volume) }
    /** Told before it stops, while what played and where are still known (an audiobook keeps its place). */
    var stopping: () -> Unit = {}
    /** Paused at the end of one (held after it): the next is to be started, not played on. */
    private var due = false
    val now get() = queue.now
    /**
     * The song chosen is still being looked for (or wasn't found): the sound has only the one before it, which is silent
     * and has no more say. What is pressed meanwhile is for the one coming.
     */
    private var coming = false

    private var job: Job? = null
    private var ticker: Job? = null
    private var following: Int? = null
    private var fails = 0
    /** A radio's songs passed over in a row, as no source has them. */
    private var passed = 0
    /** Where it was last heard, and where it was asked for again after its address broke (-1: not since it began). */
    private var heardAt = 0L; private var again = -1L
    private val audio: BlendedOut? by lazy { out()?.let { BlendedOut(scope, it, beside) }?.also { it.events = events } }

    private val events = object : AudioEvents {
        override fun ended() { scope.launch { if (!coming) onEnd() } }
        override fun followed() { scope.launch { if (!coming) onFollowed() } }
        override fun failed(why: String?) { scope.launch { if (!coming) onBroken(why) } }
        override fun remote(r: Remote) { scope.launch { when (r) {
            Remote.Play -> resume(); Remote.Pause -> pause(); Remote.Toggle -> toggle(); Remote.Stop -> stop()
            Remote.Next -> next(); Remote.Previous -> previous(); is Remote.SeekTo -> seek(r.ms)
            Remote.Like -> queue.now?.let { onLike(it); tell() }; Remote.Shuffle -> shuffle()
        } } }
    }

    /** In a private space: the system (lock screen, notification, a computer's now playing) is told no song, artist or picture. */
    var hushed: () -> Boolean = { false }
    fun about(s: Song, at: Long = positionMs, going: Boolean = playing) = (if (hushed()) NowPlaying("Streamlah", null, null, null, s.ms.takeIf { it > 0 } ?: durationMs, at, going, s.live,
        queue.nextIndex(true) != null, queue.at > 0 || queue.repeat != Repeat.Off) else NowPlaying(s.title, s.artist, s.album, s.art, s.ms.takeIf { it > 0 } ?: durationMs, at, going, s.live,
        queue.nextIndex(true) != null, queue.at > 0 || queue.repeat != Repeat.Off, likes(s), queue.shuffled.takeIf { !s.live && likes(s) != null }))

    /** Plays [list] from [start]; [orElse] after it where songs like it were to follow and none can. */
    fun play(list: List<Song>, start: Int = 0, shuffle: Boolean = false, from: MusicItem? = null, startMs: Long = 0, orElse: List<Song> = emptyList()) {
        if (list.isEmpty()) return
        together?.let { return it.chosen(list, start) }
        holdAfter = false; spare = orElse
        queue.set(list, start, shuffle, from)
        start(queue.at, startMs)
    }
    /** How fast what plays now goes, at once. */
    fun rate(x: Float) { if (together == null) audio?.speed(x) }
    /** Held after the one playing, or not: what follows it is readied again. */
    fun hold(on: Boolean) { if (together != null) return; holdAfter = on; ready() }
    fun playAt(i: Int) { together?.let { return it.goTo(i) }; queue.go(i); start(queue.at, 0) }
    fun playNext(list: List<Song>) { together?.let { return it.add(list, true) }; val was = queue.at; queue.playNext(list); if (was < 0) start(queue.at, 0) else ready() }
    fun add(list: List<Song>) { together?.let { return it.add(list, false) }; val was = queue.at; queue.add(list); if (was < 0) start(queue.at, 0) else ready() }
    /** Songs come to be among those queued, each at its place, one after another. */
    fun join(new: List<Pair<Int, Song>>) { if (together != null || queue.now == null || new.isEmpty()) return; for ((i, s) in new) queue.put(i, s); ready() }
    fun move(from: Int, to: Int) { together?.let { return it.move(from, to) }; queue.move(from, to); ready() }
    fun arrangeAfter(list: List<Song>) { together?.let { return it.arrange(list) }; queue.arrangeAfter(list); ready() }
    fun clearAfter() { together?.let { return it.clear() }; spare = emptyList(); queue.clearAfter(); ready() }
    /** The one playing goes on, and [list] follows it: [s]'s radio. */
    fun radio(s: Song, list: List<Song>) { if (together != null) return; spare = emptyList(); queue.radio(s, list); passed = 0; if (!settled()) ready() }
    /** The last one plays, and it isn't to end there. */
    private fun ending() = queue.radio == null && !queue.stays && queue.at >= 0 && queue.at == queue.songs.lastIndex && queue.repeat == Repeat.Off && !holdAfter && queue.now?.live != true
    /** Looked for songs like [s], the last one: [list] follows it, or what there is instead. */
    fun goesOn(s: Song, list: List<Song>) {
        if (together != null) return
        if (queue.now?.key == s.key && ending()) { if (list.isNotEmpty()) { queue.goOn(s, list); passed = 0 } else otherwise() }
        if (!settled()) ready()
    }
    /** More of the radio that plays; none where no more were found. */
    fun more(list: List<Song>) { if (together != null) return; if (list.isNotEmpty()) queue.more(list); if (!settled() && list.isNotEmpty()) ready() }
    /** Nothing follows by itself any more. */
    fun dropLikes() { if (queue.likes.isNotEmpty()) { queue.dropLikes(); ready() } }
    private fun otherwise() { val rest = spare; spare = emptyList(); if (rest.isEmpty()) queue.stays = true else queue.add(rest) }
    /** Nothing follows: waits for songs like it where they are being looked for, else [none]. */
    private fun awaits(none: () -> Unit) {
        if (ending()) onLast()
        if (!looking()) return none()
        val was = coming
        following = null; coming = true; audio?.follow(null, null); audio?.pause(); buffering = true
        waiting = { coming = was; none() }
    }
    /** What was waited for is known: on to it, or not. False where nothing waited. */
    private fun settled(): Boolean {
        val none = waiting ?: return false; waiting = null
        val n = queue.nextIndex(true); val on = playing
        if (n == null) none() else { start(n, 0); if (!on) pause() }
        return true
    }
    fun remove(i: Int) { together?.let { return it.remove(i) }; if (queue.remove(i)) { if (queue.now != null) start(queue.at, 0) else stop() } else ready() }
    fun shuffle(on: Boolean = !queue.shuffled) { if (together != null) return; if (queue.ahead) queue.dropLikes(); queue.shuffle(on); ready() }
    fun repeat(r: Repeat = Repeat.entries[(queue.repeat.ordinal + 1) % Repeat.entries.size]) { if (together != null) return; queue.repeat = r; if (r == Repeat.All && queue.ahead) queue.dropLikes(); ready() }

    /** [old] as it is better known now (its album, its picture), wherever it is in the queue. */
    fun replace(old: Song, new: Song) { queue.songs.indices.filter { queue.songs[it].key == old.key }.forEach { queue.songs[it] = new }; tell() }

    fun toggle() { together?.let { return it.toggle() }; if (playing) pause() else resume() }
    /** Friends listen together ([Together]): what is pressed here goes to their room, which says what plays. */
    var together by mutableStateOf<PlaysTogether?>(null)
    /** In a room, with nothing sounding here: only adding songs, or paused on this device alone. What is shown is what the room plays. */
    private var mute = false
    /** The room's queue and what plays of it, the sound left as it is. */
    fun relist(list: List<Song>, i: Int) { queue.mirror(list, i); ready() }
    /** The room's song at [i] begins here, from where the room is. */
    fun lead(list: List<Song>, i: Int) { mute = false; queue.mirror(list, i); start(i, (together?.place() ?: 0).coerceAtLeast(0)) }
    /** Silent from now on: [seem] says where the room is. */
    fun hush() { mute = true; job?.cancel(); coming = false; buffering = false; failed = null; audio?.follow(null, null); audio?.pause() }
    fun seem(on: Boolean, ms: Long) { if (!mute && job?.isActive == true) return; playing = on; positionMs = ms; queue.now?.ms?.takeIf { it > 0 && mute }?.let { durationMs = it } }
    /** Played and paused as the room is. */
    fun go(on: Boolean) { if (!coming) { if (on) audio?.play() else audio?.pause() }; playing = on; tell() }
    /** Where the sound is; null while it isn't heard. */
    fun soundAt(): Long? = audio?.takeIf { !mute && !coming && job?.isActive != true && it.playing && !it.buffering }?.positionMs
    fun soundTo(ms: Long) { if (!mute && !coming) audio?.seek(ms.coerceAtLeast(0)); positionMs = ms.coerceAtLeast(0); heardAt = positionMs }
    /** The next one's address asked for early, so that it begins with the others'. */
    fun warm(s: Song) { scope.launch { try { streamOf(s) } catch (e: CancellationException) { throw e } catch (_: Throwable) {} } }
    /** The person's own queue again after a room, paused where it was. */
    fun putBack(list: List<Song>, i: Int, ms: Long) { hush(); mute = false; queue.set(list, i, false); due = true; playing = false; sound = null; positionMs = ms; durationMs = queue.now?.ms ?: 0; tell() }
    fun pause() { together?.let { return it.pause() }; if (!coming) audio?.pause(); playing = false; tell() }
    fun resume() { together?.let { return it.resume() }; if (queue.now == null) return; if (due) { due = false; start(queue.at, positionMs); return }; if (audio == null || (coming || failed != null) && job?.isActive != true) { start(queue.at, positionMs); return }; if (!coming) audio?.play(); playing = true; tell() }
    fun seek(ms: Long) { if (now?.live == true) return; together?.let { return it.seek(ms) }; if (!due && !coming) audio?.seek(ms.coerceAtLeast(0)); positionMs = ms.coerceAtLeast(0); heardAt = positionMs; tell() }
    fun next() { together?.let { return it.next() }; val n = queue.nextIndex(true); if (n != null) start(n, 0) else if (waiting == null) awaits { stop() } }
    /** Back to its start where it has played a while, else the one before. */
    fun previous() { together?.let { return it.previous() }; if (positionMs > 3_000 && now?.live != true) seek(0) else start(queue.previousIndex(), 0) }
    fun stop() {
        together?.let { return it.stopped() }
        if (queue.now != null) stopping()
        due = false; holdAfter = false; sleepAt = null; coming = false; sound = null; waiting = null; spare = emptyList()
        job?.cancel(); ticker?.cancel(); audio?.stop(); audio?.show(null); told(null)
        playing = false; buffering = false; positionMs = 0; queue.set(emptyList(), 0, false); open = false
        heard(0)
    }

    /** Where [s]'s words are sung can be listened for here ([SungTimer]): not in a station, nor in an hour of songs. */
    fun canMatch(s: Song) = !s.live && audio?.hears == true && (if (s.key == now?.key && durationMs > 0) durationMs else s.ms) in 1..SungTimer.LONGEST
    /** The whole of [s] heard, quietly, beside what plays; null where its sound couldn't be had. */
    suspend fun hearWhole(s: Song): Heard? {
        val a = audio ?: return null; val long = if (s.key == now?.key && durationMs > 0) durationMs else s.ms
        val st = try { streamOf(s) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } ?: return null
        val heard = Heard()
        val got = withTimeoutOrNull(SungTimer.PATIENCE) { a.hear(st, Ear(heard)) }
        // A stream that broke off says it ended.
        return heard.takeIf { got == true && it.heardTo >= long * 9 / 10 }
    }
    private suspend fun streamOf(s: Song): MusicStream? {
        kept(s)?.let { return MusicStream(it) }
        return (source(s.source) ?: throw MusicError(tr("Its source is not here"))).stream(s)
    }

    private fun start(i: Int, startMs: Long, anew: Boolean = false) {
        queue.go(i)
        val s = queue.now ?: return
        job?.cancel(); following = null; due = false; heardAt = startMs; waiting = null
        if (!anew) { counting?.cancel(); again = -1 }
        sound = null; failed = null; positionMs = startMs; durationMs = s.ms; buffering = true; playing = true
        val a = audio ?: run { failed = tr("Music can't be played on this device yet"); playing = false; buffering = false; return }
        // Quiet at once: finding the next one may take seconds, and what is shown is what is heard.
        coming = true; a.follow(null, null); a.pause()
        job = scope.launch {
            // In a room, one who hasn't it says so, and the others play on.
            val st = try { streamOf(s) } catch (e: CancellationException) { throw e } catch (e: Throwable) { if (together == null && e is SongNotFound && passes(queue.at)) start(queue.at, 0) else onFailed(e.message); return@launch } ?: return@launch
            passed = 0
            // From where it was sought to meanwhile, and paused where it was paused.
            val room = together?.place(); if (room != null) { positionMs = room.coerceAtLeast(0); heardAt = positionMs }
            val at = positionMs
            coming = false
            a.open(st, at, s.live, about(s, at, playing))
            if (!playing) a.pause()
            // A room's song begins for everyone at one moment: loaded before it, it waits for it.
            else if (room != null && room < 0) { a.pause(); delay(-(together?.place() ?: 0).coerceIn(-5_000, 0)); if (playing) a.play() }
            together?.sounds()
            a.speed(if (room != null) 1f else rateOf(s)); a.shape(soundOf(s)); a.flow(if (room != null) MusicFlow() else flowOf(s)); if (volume != 1f) a.volume(volume)
            if (!anew) { onStarted(s); if (s.live) runCatching { source(s.source)?.played(s) } }
            ready()
            if (!s.live && !anew) counted(s)
        }
        tick()
    }

    /** The next one readied to follow. */
    private fun ready() {
        val a = audio ?: return
        // What follows is the room's to say.
        if (queue.now?.live == true || together != null) { following = null; a.follow(null, null); tell(); return }
        val n = queue.nextIndex(false)?.takeIf { !holdAfter }
        val s = n?.let { queue.songs.getOrNull(it) }
        following = n
        scope.launch {
            val st = s?.takeIf { !it.live }?.let { try { streamOf(it).also { passed = 0 } } catch (e: CancellationException) { throw e } catch (e: Throwable) {
                if (e is SongNotFound && following == n && queue.songs.getOrNull(n) == it) {
                    if (passes(n)) { ready(); return@launch }
                    // None of those that were to follow by themselves can be played here: they go, unsaid.
                    if (it.key in queue.likes) { queue.dropLikes(); otherwise(); ready(); return@launch }
                }
                null
            } }
            if (following == n) a.flows(s?.let { x -> queue.now?.let { between(it, x) } } ?: MusicFlow())
            if (following == n) a.follow(st, s?.let { about(it, 0, true) })
        }
        if (queue.radio != null && queue.songs.size - queue.at <= 5) onLow() else if (ending()) onLast()
        tell()
    }

    /** The song at [i] of a radio taken out unsaid, as none has it; false where it isn't one, or too many were already. */
    private fun passes(i: Int): Boolean {
        if (queue.radio == null || queue.songs.getOrNull(i)?.let { it.source == YouTubeRadio.ID || it.source == DeezerSongs.ID } != true || i + 1 >= queue.songs.size || passed >= 12) return false
        passed++; queue.remove(i); return true
    }

    private fun onFollowed() {
        val n = following ?: queue.nextIndex(false) ?: return
        queue.go(n); fails = 0; sound = null; heardAt = 0; again = -1
        positionMs = 0; durationMs = queue.now?.ms ?: 0
        queue.now?.let { s -> audio?.speed(rateOf(s)); audio?.shape(soundOf(s)); audio?.flow(flowOf(s)); onStarted(s); counted(s) }
        ready()
    }

    private var counting: Job? = null
    /** Heard for half a minute: told to its source (a server's play count). */
    private fun counted(s: Song) { counting?.cancel(); counting = scope.launch { delay(30_000); if (queue.now == s) runCatching { source(s.source)?.played(s) } } }

    private fun onEnd() {
        together?.let { return it.over() }
        val n = queue.nextIndex(false)
        // Held after this one: the next waits, at its start, for Play.
        if (holdAfter) { holdAfter = false; playing = false; audio?.pause(); if (n != null) { queue.go(n); due = true; positionMs = 0; durationMs = queue.now?.ms ?: 0 }; tell(); return }
        if (n != null) start(n, 0) else awaits { playing = false; buffering = false; positionMs = 0; audio?.pause(); tell() }
    }

    /** Its address stopped giving sound (one that ran out, or was refused part of the way): a new one is asked for, once, and it goes on from there. */
    private fun onBroken(why: String?) {
        val s = queue.now
        if (s == null || s.live || again >= 0) return onFailed(why)
        val on = playing; val at = heardAt
        start(queue.at, at, anew = true); again = at
        if (!on) { playing = false; tell() }
    }

    private fun onFailed(why: String?) {
        val s = queue.now
        failed = why ?: tr("This song can't be played")
        buffering = false
        together?.let { playing = false; if (s != null) notice(tr("{1} isn't in your sources. It plays for the others", s.title)); return it.lacks() }
        notice(tr("{1} can't be played: {2}", s?.title.orEmpty(), failed!!))
        // On to the next, a few times; not round and round a queue that fails.
        if (++fails < 4 && queue.nextIndex(true) != null && queue.nextIndex(true) != queue.at) next() else if (fails < 4 && queue.nextIndex(true) == null) awaits { playing = false; buffering = false; fails = 0 } else { playing = false; fails = 0 }
    }

    private fun tick() {
        if (ticker?.isActive == true) return
        ticker = scope.launch {
            var told = 0L; var last = clock(); var sounding = false
            while (isActive && queue.now != null) {
                // Waiting at the next one's start: the one that ended says nothing of it.
                audio?.takeIf { !due && !coming && !mute }?.let { a ->
                    positionMs = a.positionMs; a.durationMs.takeIf { it > 0 }?.let { durationMs = it }
                    buffering = a.buffering
                    // Paused or played elsewhere (a notification, headphones) shows here; not while it loads.
                    if (!a.buffering && job?.isActive != true || a.playing) playing = a.playing
                    if (a.playing) fails = 0
                    if (a.playing && positionMs > 0) { heardAt = positionMs; if (again in 0..<positionMs - 10_000) again = -1 }
                    // Once it has played a moment: at first it may still say the one before.
                    if (sound == null && a.playing && positionMs in 2_000..Long.MAX_VALUE) sound = a.sound
                }
                // The time that went by with sound, by the clock: not the song's own, which a seek or an audiobook's speed moves.
                val t = clock(); val on = playing && !buffering && !coming && !due && audio?.playing == true
                if (on && sounding) heard((t - last).coerceIn(0, 5_000)) else if (sounding && !playing) heard(0)
                last = t; sounding = on || sounding && playing
                sleepAt?.let { if (clock() >= it) { sleepAt = null; pause() } }
                // Now and then, so the lock screen's line stays where it is.
                if (playing && ++told % 20 == 0L) tell()
                delay(250)
            }
        }
    }

    /** The system told again how it is: a song liked, or not any more. */
    fun tell() { queue.now?.let { val n = about(it); audio?.show(n); told(n) } }
}
