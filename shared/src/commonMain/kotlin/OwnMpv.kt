package com.streamlah

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import kotlin.concurrent.Volatile

/*
 * The person's own files for mpv (Settings › Player › Your mpv files): mpv.conf, input.conf, Lua scripts with their settings, and shaders.
 * One set for all profiles, synced in pieces and backed up; each device uses them only once that is turned on there ([OwnMpv.on], which
 * doesn't sync): a script runs as the app does, so none that came from elsewhere starts by itself.
 * mpv reads them itself, from a folder written as its own would be ([OwnMpvReady]); what Streamlah must decide is left out of mpv.conf ([ownConf]).
 */

/** The set, as the JSON of its files by their path in mpv's folder. */
const val MPV_FILES = "mpv-files.json"
/** Its entry for sync: [mpvUrl] of the set there, "" for none. */
const val MPV_ENTRY = "SLF|mpv"
/** Here once this device uses them. Not synced, nor in a backup. */
const val MPV_ON = "mpv-files-on.txt"
const val MPV_DIR = "mpv-own"
/** A bigger set (Anime4K's whole one is about 1 MB) stays on its device. */
const val MPV_MOST = 3_000_000
fun mpvUrl(text: String) = "mpv:" + md5(text)

/** Where a file named [name] goes in mpv's folder; null where mpv takes none such here. */
fun mpvPlace(name: String): String? {
    val n = name.replace('\\', '/').substringAfterLast('/').trim()
    if (n.isEmpty() || n.startsWith(".")) return null
    return when {
        n.equals("mpv.conf", true) -> "mpv.conf"; n.equals("input.conf", true) -> "input.conf"
        n.endsWith(".lua", true) -> "scripts/$n"
        n.endsWith(".conf", true) -> "script-opts/$n"
        n.endsWith(".glsl", true) || n.endsWith(".hook", true) -> "shaders/$n"
        else -> null
    }
}
/** A set as it was written, only what has a place in mpv's folder: a path from elsewhere never leads out of it. */
fun mpvFilesOf(text: String?): Map<String, String>? = text?.takeIf { it.isNotBlank() }?.let { t ->
    runCatching { Json.parseToJsonElement(t).jsonObject.mapValues { it.value.jsonPrimitive.content }.filterKeys { mpvPlace(it) == it } }.getOrNull() }
fun mpvText(files: Map<String, String>): String = if (files.isEmpty()) "" else JsonObject(files.entries.sortedBy { it.key }.associate { it.key to JsonPrimitive(it.value) }).toString()

/**
 * mpv.conf as mpv is given it. [text]: its lines, what Streamlah sets itself taken out (the line stays, empty, so mpv's words about a line
 * name the right one). [names]: what it sets for every video, which the player's own settings then leave alone. [shaders]: the files of
 * `glsl-shaders`, in order: the app gives mpv its shaders in one list, and these go first in it. [left]: what was taken out.
 * [missing]: shaders it names that aren't among the files ([ownConf]'s own).
 */
class OwnConf(val text: String, val names: Set<String>, val shaders: List<String>, val left: List<String>, val missing: List<String> = emptyList())

/** How the video is opened, shown, read and kept is the app's: set otherwise, no picture comes, or the app no longer knows what plays. */
private val APPS = setOf("config", "config-dir", "include", "vo", "ao", "wid", "force-window", "fullscreen", "fs", "border", "ontop", "geometry", "title", "idle", "keep-open", "keep-open-pause", "terminal",
    "quiet", "really-quiet", "log-file", "osc", "load-scripts", "script", "scripts", "player-operation-mode", "pause", "start", "end", "length", "loop", "shuffle", "resume-playback", "save-position-on-quit",
    "opengl-es", "ytdl", "network-timeout", "user-agent", "referrer", "force-seekable", "hls-bitrate", "sid", "aid", "vid", "secondary-sid", "slang", "alang", "vlang", "volume", "volume-max", "mute", "speed",
    "hr-seek", "sub-delay", "sub-visibility", "secondary-sub-visibility", "sub-auto", "sub-file", "sub-files", "audio-file", "audio-files", "external-file", "external-files", "audio-file-auto", "access-references", "load-unsafe-playlists")
private val APPS_BEGIN = listOf("input-", "gpu-context", "gpu-api", "android-", "window-", "autofit", "msg-", "loop-", "ab-loop", "playlist", "watch-later", "ytdl-", "hwdec", "cache", "demuxer", "stream-", "http-", "cookies", "tls-", "idle-")
private val LIST_ENDS = listOf("-append", "-add", "-set", "-pre", "-clr", "-del", "-remove", "-toggle")
/** mpv has two names for some: the one the app says. */
fun mpvName(name: String): String = name.replace("sub-outline-", "sub-border-")

/**
 * The shaders a path or a list of them names, by their file's name alone: a config written for another computer's folders (`~/shaders/a.glsl`,
 * `C:\\mpv\\a.glsl`) finds the files added here. First those among [files] (as they are called there), then those that aren't.
 */
private fun shadersIn(value: String, files: Set<String>): Pair<List<String>, List<String>> {
    val here = ArrayList<String>(); val not = ArrayList<String>()
    for (one in value.split(':', ';', ',')) {
        val to = mpvPlace(one)?.takeIf { it.startsWith("shaders/") } ?: continue
        (files.firstOrNull { it == to } ?: files.firstOrNull { it.equals(to, true) })?.let { here += it.substringAfter('/') } ?: run { not += to.substringAfter('/') }
    }
    return here to not
}
/** [value] with its shaders where mpv finds them, [sep] between (Windows has its own); null where it names none, or one that isn't here: that is left as written. */
private fun shadersHere(value: String, files: Set<String>, sep: Char): String? =
    shadersIn(value, files).let { (here, not) -> if (here.isEmpty() || not.isNotEmpty()) null else here.joinToString("$sep") { OWN_SHADERS + it } }
/** Where mpv finds the person's shaders: in the folder it is given. */
private const val OWN_SHADERS = "~~/shaders/"
/** One of them, by its path: a shader of the app's is given by its words. */
fun ownShader(shader: String) = shader.startsWith(OWN_SHADERS) && '\n' !in shader
/** What an option is set to: without its quotes, or a comment after it. */
private fun confValue(v: String): String { val t = v.trim(); val q = t.firstOrNull(); return if ((q == '"' || q == '\'') && t.indexOf(q, 1) > 0) t.substring(1, t.indexOf(q, 1)) else t.substringBefore('#').trim() }

private val WORDS = Regex(""""(?:\\.|[^"\\])*"|'[^']*'|#.*|;|[^\s;#"'][^\s;#]*""")
/** input.conf as mpv is given it: where a key changes `glsl-shaders`, the paths of [files] are those of mpv's folder here. */
fun ownInput(text: String, files: Set<String>, sep: Char = ':'): String = text.split('\n').joinToString("\n") { l ->
    if ("glsl-shader" !in l || l.trimStart().startsWith("#")) return@joinToString l
    var on = false
    WORDS.replace(l) { m -> val w = m.value; val bare = w.trim('"', '\'')
        when {
            w == ";" -> { on = false; w }
            w.startsWith("#") -> w
            bare.startsWith("glsl-shader") -> { on = true; w }
            on -> shadersHere(bare, files, sep)?.let { "\"$it\"" } ?: w
            else -> w
        }
    }
}

fun ownConf(text: String, shaders: Set<String> = emptySet(), sep: Char = ':'): OwnConf {
    val left = LinkedHashSet<String>(); val missing = LinkedHashSet<String>()
    // What each part does to the list of shaders, in order; a profile put on in between does its own there.
    val draws = HashMap<String, MutableList<(ArrayList<String>, Set<String>) -> Unit>>()
    fun draw(part: String, seen: Set<String>, list: ArrayList<String>) { if (part !in seen) draws[part]?.forEach { it(list, seen + part) } }
    val sets = HashMap<String, MutableSet<String>>(); val used = HashMap<String, MutableSet<String>>()
    var part = ""
    val lines = text.removePrefix("\uFEFF").lines().map { raw ->
        val l = raw.trim()
        if (l.isEmpty() || l.startsWith("#")) return@map raw
        if (l.startsWith("[")) { part = l.substringAfter('[').substringBefore(']').trim().let { if (it == "default") "" else it }; return@map raw }
        val said = l.removePrefix("--").substringBefore('#').substringBefore('=').trim().lowercase()
        val whole = if (said.startsWith("no-")) said.removePrefix("no-") else said
        val name = LIST_ENDS.firstOrNull { whole.endsWith(it) }?.let { whole.removeSuffix(it) } ?: whole
        if (name in APPS || APPS_BEGIN.any { name.startsWith(it) }) { left += name; return@map "" }
        val value = confValue(l.substringAfter('=', ""))
        if (name == "glsl-shaders" || name == "glsl-shader") {
            val (here, not) = shadersIn(value, shaders); missing += not
            draws.getOrPut(part) { ArrayList() } += { list, _ -> when {
                // Said whole, as mpv does: it is the list from there on.
                whole == "glsl-shaders" -> { list.clear(); list += here.distinct() }
                whole.endsWith("-clr") -> list.clear()
                whole.endsWith("-remove") || whole.endsWith("-del") -> list -= here.toSet()
                else -> list += here.filter { it !in list }
            } }
            // A profile's is mpv's to put on, when its time comes.
            return@map if (part.isEmpty()) "" else shadersHere(value, shaders, sep)?.let { raw.substringBefore('=') + "=\"$it\"" } ?: raw
        }
        if (name == "profile") value.split(',').map { it.trim() }.let { all -> used.getOrPut(part) { HashSet() } += all; draws.getOrPut(part) { ArrayList() } += { list, seen -> all.forEach { draw(it, seen, list) } } }
        else sets.getOrPut(part) { HashSet() } += mpvName(name)
        raw
    }
    // What the profiles put on for every video set, too.
    val seen = HashSet<String>(); val names = HashSet<String>(); val todo = ArrayDeque(listOf(""))
    while (todo.isNotEmpty()) { val p = todo.removeFirst(); if (!seen.add(p)) continue; names += sets[p].orEmpty(); todo += used[p].orEmpty() }
    return OwnConf(lines.joinToString("\n"), names, ArrayList<String>().also { draw("", emptySet(), it) }, left.toList(), missing.toList())
}

/** The set, written for mpv: its folder, and what a player needs to know of it. */
class OwnMpvReady(val dir: String, val names: Set<String>, /** The shaders for every video ([OwnConf.shaders]), by the path a key of theirs names them by ([ownInput]), so it can take one off again. */ val shaders: List<String>) {
    /** What mpv says as it plays with them; begun anew by each player. */
    val log get() = "$dir/last.log"
}

/** What the players made from now on use, null for none; and those playing with it, for a keyboard's keys. */
object OwnMpvNow {
    @Volatile var ready: OwnMpvReady? = null
    interface Plays { val going: Boolean; val showing: Boolean; /** True where the person's own files have something for one of [keys] (mpv's names), now done. */ fun ownKey(keys: List<String>): Boolean }
    @Volatile var players: List<Plays> = emptyList()
    /** A key pressed while a video plays: theirs first, before the player's own. [desk]: a computer; elsewhere a remote's keys stay the app's. */
    fun key(e: KeyEvent, desk: Boolean): Boolean {
        val all = players; if (all.isEmpty()) return false
        val keys = mpvKeys(e, desk).ifEmpty { return false }
        return (all.lastOrNull { it.going && it.showing } ?: all.last()).ownKey(keys)
    }
}

private val KEYS = mapOf(Key.Spacebar to "SPACE", Key.Delete to "DEL", Key.Insert to "INS", Key.MoveHome to "HOME", Key.MoveEnd to "END", Key.PageUp to "PGUP", Key.PageDown to "PGDWN", Key.Backspace to "BS",
    Key.F1 to "F1", Key.F2 to "F2", Key.F3 to "F3", Key.F4 to "F4", Key.F5 to "F5", Key.F6 to "F6", Key.F7 to "F7", Key.F8 to "F8", Key.F9 to "F9", Key.F10 to "F10", Key.F11 to "F11", Key.F12 to "F12")
/** A remote's too: only a computer's are the person's own to give away. */
private val WAYS = mapOf(Key.DirectionUp to "UP", Key.DirectionDown to "DOWN", Key.DirectionLeft to "LEFT", Key.DirectionRight to "RIGHT", Key.Enter to "ENTER", Key.Tab to "TAB")
private val PLAIN = listOf(Key.A, Key.B, Key.C, Key.D, Key.E, Key.F, Key.G, Key.H, Key.I, Key.J, Key.K, Key.L, Key.M, Key.N, Key.O, Key.P, Key.Q, Key.R, Key.S, Key.T, Key.U, Key.V, Key.W, Key.X, Key.Y, Key.Z).zip('a'..'z').toMap() +
    listOf(Key.Zero, Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine).zip('0'..'9').toMap()
/** What mpv may call the key pressed, as [mpvKeyName] writes it; none for one that stays the app's (Escape, Back). */
fun mpvKeys(e: KeyEvent, desk: Boolean): List<String> = mpvKeys(e.key, e.utf16CodePoint, e.isShiftPressed, e.isCtrlPressed, e.isAltPressed, e.isMetaPressed, desk)
fun mpvKeys(key: Key, code: Int, shift: Boolean, ctrl: Boolean, alt: Boolean, meta: Boolean, desk: Boolean): List<String> {
    if (key == Key.Escape || key == Key.Back) return emptyList()
    val mods = (if (ctrl) "Ctrl+" else "") + (if (alt) "Alt+" else "") + (if (meta) "Meta+" else "")
    (KEYS[key] ?: WAYS[key]?.let { if (desk) it else return emptyList() })?.let { return listOf(mpvKeyName(mods + (if (shift) "Shift+" else "") + it)) }
    val out = ArrayList<String>()
    // The letter itself, as typed: Shift is in it. With Alt on a Mac that is another sign, so the key's own too.
    if (code > 32 && code != 127 && code !in 0xD800..0xF8FF && !ctrl && !meta) out += mpvKeyName(mods + if (code == '#'.code) "SHARP" else code.toChar().toString())
    PLAIN[key]?.let { c -> if (ctrl || alt || meta) out += mpvKeyName(mods + if (shift && c.isLetter()) c.uppercaseChar() else c) }
    return out.distinct()
}
private val MODS = listOf("Alt+", "Ctrl+", "Meta+", "Shift+")
/** A key's name with its modifiers in one order, however it was written. */
fun mpvKeyName(name: String): String {
    var rest = name; val on = HashSet<String>()
    while (true) { val m = MODS.firstOrNull { rest.length > it.length && rest.startsWith(it, true) } ?: break; on += m; rest = rest.drop(m.length) }
    return MODS.filter { it in on }.joinToString("") + if (rest.length > 1) rest.uppercase() else rest
}

/** One of mpv's `input-bindings`. */
class MpvBinding(val key: String, val command: String, val priority: Int, val weak: Boolean) {
    /** What would close the player under the app, or is the app's to do (the next episode, full screen): the key stays the app's. */
    val apps get() = command.split(';').any { c -> val w = c.trim().split(Regex("\\s+")).dropWhile { it in PREFIXES }; w.firstOrNull() in setOf("quit", "quit-watch-later", "stop", "loadfile", "loadlist") || w.firstOrNull().orEmpty().startsWith("playlist-") || w.getOrNull(1) == "fullscreen" }
    /** The script's own name for what the key does, where a script asked for the key. */
    val script get() = command.split(' ').let { w -> w.indexOf("script-binding").takeIf { it >= 0 }?.let { w.getOrNull(it + 1) } }
}
private val PREFIXES = setOf("no-osd", "osd-auto", "osd-bar", "osd-msg", "osd-msg-bar", "raw", "expand-properties", "repeatable", "nonrepeatable", "nonscalable", "async", "sync")
/** The person's keys in mpv's `input-bindings`, the one that counts for each: mpv's own defaults left out, a script's wish giving way to input.conf. */
fun mpvBindings(json: String?): Map<String, MpvBinding> {
    val all = runCatching { Json.parseToJsonElement(json ?: return emptyMap()).jsonArray }.getOrNull() ?: return emptyMap()
    val out = HashMap<String, MpvBinding>()
    for (e in all) { val o = e as? JsonObject ?: continue
        fun s(k: String) = (o[k] as? JsonPrimitive)?.content
        val weak = s("is_weak") == "true"; val section = s("section").orEmpty()
        if (weak && !section.startsWith("input_")) continue
        val b = MpvBinding(mpvKeyName(s("key") ?: continue), s("cmd") ?: continue, s("priority")?.toIntOrNull() ?: 0, weak)
        val had = out[b.key]
        if (had == null || had.weak && !b.weak || had.weak == b.weak && b.priority >= had.priority) out[b.key] = b
    }
    return out
}

/** What of mpv's log is about the person's own files: its faults with them, and what their scripts say themselves. */
fun mpvSaid(log: String, files: Set<String>): List<String> {
    val scripts = files.filter { it.startsWith("scripts/") }.map { f -> f.substringAfter('/').removeSuffix(".lua").map { if (it.isLetterOrDigit()) it else '_' }.joinToString("").lowercase() }.toSet()
    val line = Regex("""^\[\s*[\d.]+]\[(\w)]\[([^\]]*)] ?(.*)$""")
    return log.lineSequence().mapNotNull { line.find(it)?.destructured }.mapNotNull { (level, from, words) ->
        val own = from.lowercase() in scripts
        val w = words.replace(Regex("""\S*[/\\]$MPV_DIR[/\\][^/\\]+[/\\]"""), "").trim()
        when {
            w.isEmpty() || w == "stack traceback:" || w.startsWith("[C]") || w.endsWith("in main chunk") -> null
            own && level in "fewi" -> "$from: $w"
            level !in "fe" -> null
            MPV_DIR in words -> w
            "shader" in words.lowercase() || from.startsWith("libmpv_render") || from.startsWith("vo/") -> w
            else -> null
        }
    }.distinct().take(12).toList()
}

/** The person's files for mpv, as the app keeps them. */
class OwnMpv(private val store: Store, private val platform: Platform) {
    /** By their path in mpv's folder ([mpvPlace]). */
    var files by mutableStateOf<Map<String, String>>(emptyMap()); private set
    /** This device's players use them. */
    var on by mutableStateOf(false); private set
    /** Too much for sync: only here. */
    val tooBig get() = files.values.sumOf { it.length } > MPV_MOST
    private var read = false
    private val turn = Mutex()

    suspend fun load() = turn.withLock { loadNow() }
    private suspend fun loadNow() {
        if (read) return
        files = withContext(Dispatchers.Default) { mpvFilesOf(platform.read(MPV_FILES)) }.orEmpty()
        on = withContext(Dispatchers.Default) { platform.read(MPV_ON) } == "1"
        read = true
        // The folders of sets before this one, which no player reads any more.
        runCatching { platform.dataPath(MPV_DIR)?.let { platform.deleteTree(it) } }
        ready()
    }
    /** Written for the players, each set in a folder of its own: one that plays goes on with the one it began with. */
    private suspend fun ready() {
        val f = files
        OwnMpvNow.ready = if (!on || f.isEmpty()) null else withContext(Dispatchers.Default) { runCatching {
            val dir = platform.dataPath(MPV_DIR)!! + "/" + md5(mpvText(f)).take(16)
            val sep = if (dir.getOrNull(1) == ':') ';' else ':'
            val conf = ownConf(f["mpv.conf"].orEmpty(), f.keys, sep)
            for ((path, text) in f) platform.writeBytes("$dir/$path", when (path) { "mpv.conf" -> conf.text; "input.conf" -> ownInput(text, f.keys, sep); else -> text }.encodeToByteArray())
            OwnMpvReady(dir, conf.names, conf.shaders.map { OWN_SHADERS + it })
        }.getOrNull() }
    }
    suspend fun use(yes: Boolean) = turn.withLock { loadNow(); on = yes; withContext(Dispatchers.Default) { platform.write(MPV_ON, if (yes) "1" else "") }; ready() }
    /** [change]d by the person, for every device. */
    suspend fun change(tell: Boolean = true, change: (Map<String, String>) -> Map<String, String>) = turn.withLock {
        loadNow()
        val next = change(files); if (next == files) return@withLock
        files = next
        val text = mpvText(next)
        withContext(Dispatchers.Default) { platform.write(MPV_FILES, text) }
        ready()
        if (tell) store.sync.ownFontChanged(MPV_ENTRY, if (text.isEmpty()) "" else mpvUrl(text))
    }
    /** Files chosen: each to its place, over one of its name. Those mpv has no place for, by name. */
    suspend fun bring(all: List<PickedFile>): List<String> {
        val no = ArrayList<String>(); val got = LinkedHashMap<String, String>()
        for (p in all) {
            val to = mpvPlace(p.name); val bytes = if (to == null) null else platform.readBytes(p.path)
            // Text, all of them: a program or a picture under such a name isn't one.
            if (to == null || bytes == null || bytes.size > MPV_MOST || bytes.any { it == 0.toByte() }) no += p.name else got[to] = platform.textOf(bytes)
        }
        if (got.isNotEmpty()) change { it + got }
        return no
    }
    /** What mpv said of them the last time a video played with them. */
    suspend fun said(): List<String> = withContext(Dispatchers.Default) { OwnMpvNow.ready?.let { r -> runCatching { platform.readBytes(r.log)?.decodeToString() }.getOrNull() }?.let { mpvSaid(it, files.keys) }.orEmpty() }

    suspend fun entries(): Map<String, String> { load(); return mpvText(files).takeIf { it.isNotEmpty() }?.let { mapOf(MPV_ENTRY to mpvUrl(it)) }.orEmpty() }
    suspend fun pieces(): Map<String, String> { load(); return mpvText(files).takeIf { it.isNotEmpty() }?.let { mapOf(mpvUrl(it) to MPV_FILES) }.orEmpty() }
    /** The set of another device ([text] gives its words by their address, once all its pieces have come), or none any more. */
    suspend fun take(want: Map<String, String>, text: suspend (String) -> String?) {
        val v = want[MPV_ENTRY] ?: return
        load()
        val here = mpvText(files)
        if (v.isEmpty()) { if (here.isNotEmpty()) change(tell = false) { emptyMap() }; return }
        if (here.isNotEmpty() && mpvUrl(here) == v) return
        val got = mpvFilesOf(text(v)?.takeIf { mpvUrl(it) == v }) ?: return
        change(tell = false) { got }
    }
    suspend fun backup(): Map<String, String> { load(); return mpvText(files).takeIf { it.isNotEmpty() }?.let { mapOf(MPV_FILES to it) }.orEmpty() }
    suspend fun restore(b: Map<String, String>) { mpvFilesOf(b[MPV_FILES])?.takeIf { it.isNotEmpty() }?.let { f -> change { f } } }
}
