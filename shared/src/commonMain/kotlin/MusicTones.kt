package com.streamlah

import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.math.pow

/** Music as this device has it: how good the sound is asked for over Wi-Fi and over mobile data, and how large the words of a song are ([SIZES]). */
@kotlinx.serialization.Serializable @Immutable data class MusicHere(val wifi: SoundQuality = SoundQuality.Best, val mobile: SoundQuality = SoundQuality.Best, val words: Int = 1, /** The app swiped away stops what plays (Android). */ val stops: Boolean = false) {
    val larger get() = SIZES[words.coerceIn(0, SIZES.lastIndex)]
    companion object { val SIZES = listOf(.82f, 1f, 1.2f, 1.42f); val NAMES get() = listOf(tr("Small"), tr("Medium"), tr("Large"), tr("Very large")) }
}

/** Music's sound and its player's look as the person has them: which sound is on is this device's ([FILE]), those saved and the looks are the profile's. */
class MusicTones(private val store: Store, private val player: MusicPlayer) {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    /** The sound now, on this device. */
    var now by mutableStateOf(SoundNow()); private set
    private var touched = false
    private var telling: Job? = null; private var keeping: Job? = null
    init { store.scope.launch { val was = runCatching { store.platform.read(FILE)?.let { json.decodeFromString(SoundNow.serializer(), it) } }.getOrNull(); if (was != null && !touched) { now = was.copy(sound = was.sound.tidy()); player.reshape() } } }
    /** What [s] plays with: songs alone, not an audiobook or a station. */
    fun soundFor(s: Song): SongSound? = if (s.live || s.source == Books.SOURCE) null else if (bare) null else now.plays

    /** Heard at once; while a slider is drawn, a few times a second. */
    private fun put(n: SoundNow, kept: Boolean = true) {
        if (n == now) return
        if (kept) { val at = store.platform.now(); if (at - changedAt > 700 || was.isEmpty()) was = (was + now).takeLast(40); changedAt = at; then = emptyList() }
        touched = true; now = n
        if (telling?.isActive != true) telling = store.scope.launch { player.reshape(); var told = now; delay(120); while (told != now) { player.reshape(); told = now; delay(120) } }
        keeping?.cancel(); keeping = store.scope.launch { delay(500); try { store.platform.write(FILE, json.encodeToString(SoundNow.serializer(), now)) } catch (e: CancellationException) { throw e } catch (_: Throwable) {} }
    }
    fun on(on: Boolean) = put(now.copy(on = on))
    /** Changed, and so turned on: nobody sets a sound not to hear it. What was one of the saved is now its own. */
    fun change(f: (SongSound) -> SongSound) = put(SoundNow(true, f(now.sound).tidy().copy(id = "", name = "")))
    fun band(i: Int, db: Int) = change { s -> s.copy(bands = s.bands.mapIndexed { j, b -> if (j == i) db else b }) }
    /** Pressed again, an effect is off. */
    fun effect(e: SoundEffect) = change { it.toggled(e) }
    fun strong(e: SoundEffect, k: Int) = change { it.strong(e, k) }
    fun point(i: Int, f: (SoundPoint) -> SoundPoint) = change { s -> s.copy(points = s.points.mapIndexed { j, p -> if (j == i) f(p) else p }) }
    /** The ten bands, or a curve of one's own: that begins with what the bands were, as near as a few points say it. */
    fun free(on: Boolean) = change { s -> s.copy(free = on, points = if (on && s.points.isEmpty()) pointsOf(s.bands) else s.points) }
    fun use(s: SongSound) = put(SoundNow(true, s.tidy()))

    /** Back and forth through what was changed, as it was: a slider drawn is one change, not each step of it. */
    private var was by mutableStateOf<List<SoundNow>>(emptyList()); private var then by mutableStateOf<List<SoundNow>>(emptyList()); private var changedAt = 0L
    val undoes get() = was.isNotEmpty(); val redoes get() = then.isNotEmpty()
    fun undo() { val to = was.lastOrNull() ?: return; was = was.dropLast(1); then = then + now; changedAt = 0; put(to, kept = false) }
    fun redo() { val to = then.lastOrNull() ?: return; then = then.dropLast(1); was = was + now; changedAt = 0; put(to, kept = false) }
    /** While held, the song as it is; nothing set is lost. */
    var bare by mutableStateOf(false); private set
    fun bare(on: Boolean) { if (on != bare) { bare = on; player.reshape() } }

    val sounds get() = store.saved.music.sounds
    /** The saved one that is on: the same sound, whatever it was chosen from. */
    val using get() = if (!now.on) null else sounds.firstOrNull { it.id == now.sound.id && it.sameAs(now.sound) } ?: sounds.firstOrNull { it.sameAs(now.sound) }
    private fun newId(p: String) = p + store.platform.now().toString(36) + secureRandom().nextInt(1296).toString(36)
    fun save(name: String, s: SongSound = now.sound): SongSound {
        val k = s.copy(id = newId("so"), name = name).tidy().let { if (it.name.isEmpty()) it.copy(name = it.said.take(SongSound.NAME)) else it }
        store.changeMusic { m -> m.copy(sounds = listOf(k) + m.sounds) }
        return k
    }
    fun rename(s: SongSound, name: String) { val n = s.copy(name = name).tidy(); if (n.name.isNotEmpty()) store.changeMusic { m -> m.copy(sounds = m.sounds.map { if (it.id == s.id) n else it }) } }
    fun remove(s: SongSound) = store.changeMusic { m -> m.copy(sounds = m.sounds.filter { it.id != s.id }) }

    // How songs follow each other, how good their sound is, how large their words are

    val flow get() = store.saved.music.flow
    fun flow(f: (MusicFlow) -> MusicFlow) { val n = f(flow).tidy(); if (n != flow) { val less = flow.similar && !n.similar; store.changeMusic { it.copy(flow = n) }; if (less) player.dropLikes(); player.reflow() } }
    /** What is shown under a song's lines. */
    fun under(f: (LyricsShown) -> LyricsShown) { val n = f(store.saved.music.under); if (n != store.saved.music.under) store.changeMusic { it.copy(under = n) } }
    /** Songs alone: a book's parts and a station are as they come. */
    fun flowFor(s: Song) = if (s.live || s.source == Books.SOURCE) MusicFlow() else flow
    /** This device's own: its network, and its screen. */
    var here by mutableStateOf(MusicHere()); private set
    init { store.scope.launch { runCatching { store.platform.read(HERE)?.let { json.decodeFromString(MusicHere.serializer(), it) } }.getOrNull()?.let { if (here == MusicHere()) { here = it.copy(words = it.words.coerceIn(0, MusicHere.SIZES.lastIndex)); store.platform.musicStops(here.stops) } } } }
    fun here(f: (MusicHere) -> MusicHere) { val n = f(here); if (n == here) return; here = n; store.platform.musicStops(n.stops); store.scope.launch { runCatching { store.platform.write(HERE, json.encodeToString(MusicHere.serializer(), n)) } } }
    val quality get() = if (store.platform.metered) here.mobile else here.wifi

    // The player's look

    val looks get() = store.saved.music.looks
    /** A look tried in its panel, before it is saved: shown, and kept nowhere. */
    var trying by mutableStateOf<OwnLook?>(null)
    /** The one chosen: a look's name, or the id of one of the person's own. */
    val chosen get() = store.saved.music.look
    val own get() = looks.firstOrNull { it.id == chosen }
    val style: LookStyle get() = trying?.style ?: own?.style ?: LookStyle(PlayerLook.entries.firstOrNull { it.name == chosen } ?: PlayerLook.Melt)
    fun look(id: String) { trying = null; val to = if (id == PlayerLook.Melt.name) "" else id; if (to != chosen) store.changeMusic { it.copy(look = to) } }
    /** [l] kept, in the place of the one of its id where there is one, and shown. */
    fun save(l: OwnLook, name: String = l.name): OwnLook {
        val n = l.copy(name = name).tidy().let { if (it.name.isEmpty()) it.copy(name = it.style.scene.label) else it }.let { if (it.id.isEmpty()) it.copy(id = newId("lo")) else it }
        store.changeMusic { m -> m.copy(looks = if (m.looks.any { it.id == n.id }) m.looks.map { if (it.id == n.id) n else it } else m.looks + n, look = n.id) }
        trying = null
        return n
    }
    fun remove(l: OwnLook) { trying = null; store.changeMusic { m -> m.copy(looks = m.looks.filter { it.id != l.id }, look = if (m.look == l.id) "" else m.look) } }

    /** Said once, the first time the player is opened: that how it looks can be changed. Null until that is read. */
    var told by mutableStateOf<Boolean?>(null); private set
    init { store.scope.launch { told = runCatching { store.platform.read(TOLD) }.getOrNull() != null } }
    fun toldOf() { if (told == true) return; told = true; store.scope.launch { runCatching { store.platform.write(TOLD, "1") } } }

    companion object { private const val HERE = "music-here.txt"; private const val FILE = "music-sound.txt"; private const val TOLD = "music-look-told.txt" }
}

/** A few points that sound near to ten [bands]: one at each that stands out from its neighbours. */
internal fun pointsOf(bands: List<Int>): List<SoundPoint> {
    val out = ArrayList<SoundPoint>(); var i = 0
    // Bands beside each other that go the same way are one point, as wide as they are, at the strongest's height.
    while (i < bands.size) {
        val up = bands[i] > 0; if (bands[i] == 0) { i++; continue }
        var j = i; while (j + 1 < bands.size && bands[j + 1] != 0 && (bands[j + 1] > 0) == up) j++
        val run = i..j; val top = run.maxBy { kotlin.math.abs(bands[it]) }; val weight = run.sumOf { kotlin.math.abs(bands[it]) }.toFloat()
        val mid = run.sumOf { (kotlin.math.abs(bands[it]) * it).toDouble() } / weight
        out += SoundPoint((31.25 * 2.0.pow(mid)).toInt(), bands[top], ((weight / kotlin.math.abs(bands[top])) * 10).toInt()).tidy(); i = j + 1
    }
    return out.ifEmpty { listOf(SoundPoint(100), SoundPoint(1000), SoundPoint(8000)) }.take(SoundPoint.MOST)
}

/**
 * A sound or a player's look as a link ([ASSISTANT]'s /sound/ and /look/, or streamlah://sound?code=…): all of it is in the code, so nothing
 * is kept anywhere. The first letter says which way it was written, the second checks the rest, then the choices a letter each, a dot
 * and the name.
 */
@OptIn(ExperimentalEncodingApi::class)
object ToneCode {
    private const val L = "0123456789abcdefghijklmnopqrstuvwxyz"
    private val b64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT_OPTIONAL)
    private fun check(x: String) = L[x.fold(7) { a, c -> (a * 31 + c.code) and 0xFFFF } % 36]
    private fun made(body: String, name: String): String { val rest = body + "." + b64.encode(name.encodeToByteArray()).trimEnd('='); return "1" + check(rest) + rest }
    /** The choices and the name, or null where it isn't whole or a newer Streamlah wrote it. */
    private fun read(code: String): Pair<String, String>? {
        val c = code.trim().trimEnd('/'); if (c.length !in 4..400 || c[0] != '1') return null
        val rest = c.drop(2); if (check(rest) != c[1] || '.' !in rest) return null
        val name = runCatching { b64.decode(rest.substringAfter('.')).decodeToString() }.getOrNull() ?: return null
        return rest.substringBefore('.') to name
    }
    private fun <T : Enum<T>> put(all: List<T>, v: T?) = if (v == null) '_' else L[all.indexOf(v)]
    private fun <T : Enum<T>> get(all: List<T>, c: Char?): Pair<Boolean, T?> = if (c == '_') true to null else all.getOrNull(L.indexOf(c ?: '_')).let { (it != null) to it }

    /** What came with curves, several effects and a side is written after a "-", each with a letter of its own before it; a sound without them is as short as ever. */
    fun of(s: SongSound): String {
        val first = s.effects.firstOrNull()
        val more = s.also.filter { it.kind != null && it.effect != first?.effect }.joinToString("") { "e" + put(SoundEffect.entries, it.kind) + two(it.strong) } +
            (if (s.side == 0) "" else "s" + two(s.side + 100)) + (if (s.free) "c" + s.points.joinToString("") { "p" + it.hz.toString(36).padStart(3, '0') + L[it.db + SongSound.MOST] + two(it.wide) } else "")
        return made(s.bands.joinToString("") { L[it + SongSound.MOST].toString() } + put(SoundEffect.entries, first?.kind) + two(first?.strong ?: s.strong) + (if (s.pitch == 0 && s.speed == 100) "" else L[s.pitch + SongSound.MOST].toString()) + (if (s.speed == 100) "" else L[(SongSound.paced(s.speed) - SongSound.SPEEDS.first) / 5].toString()) + (if (more.isEmpty()) "" else "-$more"), s.name)
    }
    private fun two(x: Int) = x.toString(36).padStart(2, '0')
    fun sound(code: String): SongSound? {
        val (all, name) = read(code) ?: return null; val n = SongSound.HZ.size; val b = all.substringBefore('-'); if (b.length !in n + 3..n + 5) return null
        val bands = b.take(n).map { L.indexOf(it) - SongSound.MOST }; val (ok, e) = get(SoundEffect.entries, b[n])
        if (!ok || bands.any { it !in -SongSound.MOST..SongSound.MOST }) return null
        var s = SongSound("", name, bands, e?.name, b.substring(n + 1, n + 3).toIntOrNull(36) ?: return null, b.getOrNull(n + 3)?.let { L.indexOf(it) - SongSound.MOST } ?: 0, b.getOrNull(n + 4)?.let { SongSound.SPEEDS.first + 5 * L.indexOf(it) } ?: 100)
        val more = all.substringAfter('-', ""); var i = 0
        fun number(size: Int): Int? = more.drop(i).take(size).takeIf { it.length == size }?.toIntOrNull(36).also { i += size }
        while (i < more.length) when (more[i++]) {
            'e' -> { val (known, kind) = get(SoundEffect.entries, more.getOrNull(i++)); if (!known || kind == null) return null; s = s.copy(also = s.also + SoundPart(kind.name, number(2) ?: return null)) }
            's' -> s = s.copy(side = (number(2) ?: return null) - 100)
            'c' -> s = s.copy(free = true)
            'p' -> s = s.copy(points = s.points + SoundPoint(number(3) ?: return null, L.indexOf(more.getOrNull(i++) ?: return null) - SongSound.MOST, number(2) ?: return null))
            else -> return null
        }
        return s.tidy()
    }
    fun of(l: OwnLook): String = l.style.let { s -> made("" + put(PlayerLook.entries, s.scene) + put(LookCover.entries, s.cover) + put(LookLetters.entries, s.letters) + put(LookWords.entries, s.words) + (s.colour?.toString(16)?.padStart(6, '0') ?: ""), l.name) }
    fun look(code: String): OwnLook? {
        val (b, name) = read(code) ?: return null; if (b.length != 4 && b.length != 10) return null
        val (a, scene) = get(PlayerLook.entries, b[0]); val (c, cover) = get(LookCover.entries, b[1]); val (d, face) = get(LookLetters.entries, b[2]); val (e, words) = get(LookWords.entries, b[3])
        if (!a || scene == null || !c || !d || !e) return null
        return OwnLook("", name, scene.name, cover?.name, if (b.length == 10) b.drop(4).toIntOrNull(16) ?: return null else null, face?.name, words?.name).tidy()
    }
    fun link(s: SongSound) = "$ASSISTANT/sound/${of(s)}"
    fun link(l: OwnLook) = "$ASSISTANT/look/${of(l)}"
}

/** What a sound is, said whole before it is added: "Equaliser: Warm. Effect: Slowed, 60%". */
fun soundSaid(s: SongSound): String = (listOfNotNull(if (s.flat) null else if (s.free) s.eqSaid else tr("Equaliser: {1}", SoundPreset.of(s.bands)?.label ?: tr("Your own"))) +
    s.effects.map { p -> tr("Effect: {1}", p.kind!!.let { if (it.dial) it.label + ", ${p.strong}%" else it.label }) } + listOfNotNull(if (s.pitch == 0) null else tr("Pitch {1}", SongSound.pitchSaid(s.pitch)), if (s.speed == 100) null else tr("Speed {1}", SongSound.speedSaid(s.speed)), if (s.side == 0) null else s.sideSaid)).joinToString("\n").ifEmpty { SoundPreset.Flat.label }
/** What a look is, the same way: "Night sky\nLetters: Typed". */
fun lookSaid(l: OwnLook): String = l.style.let { s -> listOfNotNull(tr("From {1}", s.scene.label), s.cover?.let { tr("Cover: {1}", it.label) }, s.letters?.let { tr("Letters: {1}", it.label) }, s.words?.let { tr("Lyrics: {1}", it.label) }).joinToString("\n") }

/** A sound's or a look's link sent: by the phone's own way of sharing, copied on a computer, as a picture to scan on a television. */
fun shareTone(store: Store, nav: Nav?, name: String, link: String) {
    val said = "$name\n$link"
    if (store.platform.sharesText && store.platform.shareText(said)) return
    if (!store.platform.isTv && store.platform.copy(said)) { store.notice = tr("Link copied"); return }
    nav?.sheet = menuOf(name, tr("Scan it with a phone to send it on"), listOf(Doing(tr("Done"), Icons.check) {}), main = true) { QrPicture(link, 148.dp) }
}
