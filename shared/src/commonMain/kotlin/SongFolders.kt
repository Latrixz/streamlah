package com.streamlah

import androidx.compose.runtime.Immutable

/** A folder by its path, as its rules know it: with / between its parts, whatever the system writes. */
fun folderKey(path: String) = path.replace('\\', '/').trimEnd('/').ifEmpty { "/" }
/** The folder a song's file lies in: under the folder looked in ([OwnSong.dir]) where that one has folders of its own. */
val OwnSong.folder: String get() { val d = folderKey(dir); val p = place.replace('\\', '/'); return if (p.startsWith("$d/")) p.substringBeforeLast('/') else d }

/**
 * Which folders Music looks in. A folder turned off ([out]) is off with all that is in it, what comes later too; one in it turned on
 * ([on]) is on again, with all in it. A recorder's calls ([CALLS]: BCR keeps each in a folder of its own) are off until turned on.
 */
class FolderRules(private val out: Set<String>, private val on: Set<String>) {
    private val known = HashMap<String, Boolean?>()
    /** What is said of [key] by it or the nearest folder around it: on, off, or null where nothing is. */
    private fun said(key: String): Boolean? = if (key in known) known[key] else (when {
        key in on -> true
        key in out -> false
        key.substringAfterLast('/').lowercase() in CALLS -> false
        else -> around(key)?.let(::said)
    }).also { known[key] = it }
    fun looksIn(key: String) = said(key) != false
    /** Turned on by the person, it or a folder around it: what is there is music, whatever the folder is called. */
    fun wanted(key: String) = said(key) == true
    /** Turned off by the person, rather than for what it is. */
    fun putOut(key: String): Boolean { var k: String? = key; while (k != null) { if (k in on) return false; if (k in out) return true; k = around(k) }; return false }

    companion object {
        val CALLS = setOf("bcr", "com.chiller3.bcr", "call recordings", "callrecordings", "call recorder")
        private val storage = Regex("^/storage/emulated/\\d+$")
        /** An Android device's own storage: every folder is in it, so it speaks for the files right in it alone. */
        fun isStorage(key: String) = storage.matches(key)
        /** The folder [key] is in; null at the top, and where the one above is all of the storage. */
        fun around(key: String): String? = if (isStorage(key)) null else key.lastIndexOf('/').takeIf { it > 0 }?.let { key.substring(0, it) }?.takeIf { !isStorage(it) }
        private fun Set<String>.without(key: String) = if (isStorage(key)) this - key else filterTo(LinkedHashSet()) { it != key && !it.startsWith("$key/") }

        /** [key] and all in it turned [to]: what was said of folders in it is forgotten. As [SongsKept.out] and [SongsKept.on]. */
        fun turned(out: Set<String>, on: Set<String>, key: String, to: Boolean): Pair<Set<String>, Set<String>> {
            val o = out.without(key); val i = on.without(key)
            return if (FolderRules(o, i).looksIn(key) == to) o to i else if (to) o to i + key else o + key to i
        }
        /** From before a folder spoke for those in it: each in one turned off that wasn't off itself stays on. */
        fun from(out: Set<String>, folders: Collection<String>): Pair<Set<String>, Set<String>> {
            val o = out.mapTo(LinkedHashSet(), ::folderKey); var on = emptySet<String>()
            // The outermost first, so that one turned on speaks for those in it.
            for (f in folders.toSet().sortedBy { it.length }) if (f !in o && FolderRules(o, on).putOut(f)) on = on + f
            return o to on
        }
    }
}

/** One folder of music, with those in it. [songs]: how many files are in it and all in it. [root]: it is looked in itself ([VideoFolder]), rather than being in one that is. */
@Immutable class FolderNode(val key: String, val name: String, val songs: Int, val inside: List<FolderNode>, val root: VideoFolder? = null) {
    /** All the folders in it, however deep. */
    val many: Int = inside.sumOf { 1 + it.many }
}

/** The folders of [folders] and of the files found in them, each in the one it is in. An Android device's storage itself isn't one; a card in it is. */
fun folderTree(folders: List<VideoFolder>, files: List<OwnSong>): List<FolderNode> {
    val own = HashMap<String, Int>(); for (f in files) if (!f.copy) { val k = f.folder; own[k] = (own[k] ?: 0) + 1 }
    val roots = LinkedHashMap<String, VideoFolder>(); for (f in folders) roots[folderKey(f.id)] = f
    // Android names each folder that has songs, so those around them are folders too; elsewhere nothing above what was added is.
    val whole = roots.keys.any { it.startsWith("/storage/") }
    val all = LinkedHashSet<String>()
    for (k in roots.keys + own.keys) {
        if (k !in roots && !whole && generateSequence(k) { FolderRules.around(it) }.none { it in roots }) continue
        var at: String? = k
        while (at != null && at != "/storage" && at !in all) {
            all += at; if (!whole && at in roots && generateSequence(FolderRules.around(at)) { FolderRules.around(it) }.none { it in roots }) break
            at = FolderRules.around(at)
        }
    }
    val under = all.groupBy { k -> FolderRules.around(k)?.takeIf { it in all } }
    fun node(k: String): FolderNode {
        val inside = under[k].orEmpty().map(::node).sortedBy { it.name.lowercase() }
        return FolderNode(k, roots[k]?.takeIf { it.own }?.name ?: k.substringAfterLast('/').ifEmpty { k }, (own[k] ?: 0) + inside.sumOf { it.songs }, inside, roots[k])
    }
    return under[null].orEmpty().map(::node).sortedBy { it.name.lowercase() }
}

/** What a folder is called on the screen: the storage's own files, and a card, by what they are. */
val FolderNode.label: String get() = when { FolderRules.isStorage(key) -> tr("Not in a folder"); card.matches(key) -> tr("SD card"); else -> name }
private val card = Regex("^/storage/[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}$")

/** A folder as it is listed: how deep it is, and the folders it is in ([at]), said where it was searched for. */
@Immutable class FolderLine(val node: FolderNode, val deep: Int, val at: String = "")
/** The lines shown with [open] folders open. */
fun List<FolderNode>.lines(open: Set<String>, deep: Int = 0): List<FolderLine> = flatMap { n -> listOf(FolderLine(n, deep)) + if (n.key in open) n.inside.lines(open, deep + 1) else emptyList() }
/** Every folder whose name has [words] in it, however deep. */
fun List<FolderNode>.finding(words: String, at: String = ""): List<FolderLine> = flatMap { n ->
    (if (n.label.contains(words, true)) listOf(FolderLine(n, 0, at)) else emptyList()) + n.inside.finding(words, if (at.isEmpty()) n.label else at + " › " + n.label) }
/** How many folders in it are [on] otherwise than it is, each counted once with all in it. */
fun FolderNode.unlike(rules: FolderRules): Int { val me = rules.looksIn(key); return inside.sumOf { if (rules.looksIn(it.key) != me) 1 else it.unlike(rules) } }
/** Opened: with it, those in it that hold nothing but one more folder. */
fun FolderNode.opened(): Set<String> = generateSequence(this) { it.inside.singleOrNull()?.takeIf { n -> n.inside.isNotEmpty() } }.mapTo(LinkedHashSet()) { it.key }
