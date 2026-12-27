package com.streamlah

import okio.FileSystem
import okio.Path
import okio.buffer
import okio.use

/** One at a time, on whatever thread. */
expect class Guard() { fun lock(); fun unlock() }
internal inline fun <T> Guard.hold(f: () -> T): T { lock(); try { return f() } finally { unlock() } }

/**
 * [VideoShelf] as files, where mpv plays (Mac, Windows, iPhone; Android has Media3's, KeptVideo). Each is one stretch of a video, called by
 * whose it is, its address (both hashed), how long the whole is and where the stretch begins. A stretch is written whole and then
 * given its name, so one cut short by the app's end is never taken for whole.
 */
class VideoFiles(private val dir: Path, private val files: FileSystem, private val now: () -> Long, private val room: () -> Long) : VideoShelf {
    private class Stretch(val from: Long, val size: Int, val path: Path, var used: Long)
    private class Whole(val length: Long) { val stretches = ArrayList<Stretch>() }
    private val guard = Guard()
    private val all = HashMap<String, Whole>()
    private val lastUsed = HashMap<String, Long>()
    private var size = 0L
    private var read = false
    private var limit = Long.MAX_VALUE
    private var usedKept = 0L
    private val usedList = dir / "used.txt"
    private val doneList = dir / "finished.txt"

    override val there get() = runCatching { files.list(dir).any { it.name.endsWith(END) } }.getOrDefault(false)
    private fun ownerOf(name: String) = name.substringBefore('|')

    /** What is on the disk, looked through once. */
    private fun look() {
        if (read) return
        read = true
        runCatching { files.read(usedList) { readUtf8() }.lines().forEach { l -> l.substringAfter(' ', "").toLongOrNull()?.let { lastUsed[l.substringBefore(' ')] = it } } }
        for (p in runCatching { files.list(dir) }.getOrDefault(emptyList())) {
            if (p.name.endsWith(HALF)) { runCatching { files.delete(p) }; continue }
            if (!p.name.endsWith(END)) continue
            val b = p.name.removeSuffix(END).split('.')
            val about = runCatching { files.metadata(p) }.getOrNull(); val n = about?.size ?: 0
            val whole = b.getOrNull(1)?.toLongOrNull(); val from = b.getOrNull(2)?.toLongOrNull()
            val name = b[0].replace('-', '|'); val w = whole?.let { all.getOrPut(name) { Whole(it) } }
            if (w == null || from == null || w.length != whole || n <= 0 || n > MOST || from + n > whole) { runCatching { files.delete(p) }; continue }
            val at = lastUsed.getOrPut(ownerOf(name)) { about?.lastModifiedAtMillis ?: now() }
            w.stretches += Stretch(from, n.toInt(), p, at); size += n
        }
        for (w in all.values) w.stretches.sortBy { it.from }
        all.values.removeAll { it.stretches.isEmpty() }
    }
    private fun used(name: String, s: Stretch?) {
        val t = now(); s?.used = t; lastUsed[ownerOf(name)] = t
        if (t - usedKept > 30_000) keepUsed(t)
    }
    private fun keepUsed(t: Long) {
        usedKept = t
        runCatching { files.createDirectories(dir); files.write(usedList) { writeUtf8(lastUsed.entries.joinToString("\n") { "${it.key} ${it.value}" }) } }
    }
    /** Gone from the disk (true too where it wasn't there): one still being read, on Windows, stays and is counted. */
    private fun gone(s: Stretch): Boolean = runCatching { files.delete(s.path, mustExist = false); true }.getOrDefault(false).also { if (it) size -= s.size }

    override fun owners(): Map<String, Long> = guard.hold { look(); all.keys.map(::ownerOf).toSet().associateWith { lastUsed[it] ?: 0L } }
    override fun drop(owners: Set<String>) = guard.hold {
        look()
        for (name in all.keys.filter { ownerOf(it) in owners }) forget(name)
        if (lastUsed.keys.removeAll { o -> o in owners && all.keys.none { ownerOf(it) == o } }) keepUsed(now())
    }
    private fun forget(name: String) { val w = all[name] ?: return; w.stretches.removeAll { gone(it) }; if (w.stretches.isEmpty()) all.remove(name) }
    /** Another file is at its address now. */
    fun dropPiece(name: String) = guard.hold { look(); forget(name) }
    override fun used(): Long = guard.hold { look(); size }
    override fun most(bytes: Long) = guard.hold { limit = bytes; look(); trim(0); Unit }
    override fun free(): Long = runCatching { room() }.getOrDefault(0L)
    override fun finished(): Set<String> = guard.hold { runCatching { files.read(doneList) { readUtf8() }.lines().filter { it.isNotBlank() }.toSet() }.getOrDefault(emptySet()) }
    override fun finished(owners: Set<String>): Unit = guard.hold { runCatching { if (owners.isEmpty()) files.delete(doneList, mustExist = false) else { files.createDirectories(dir); files.write(doneList) { writeUtf8(owners.joinToString("\n")) } } } }
    /** The longest unused goes until [more] fits, within the limit and with [VIDEO_ROOM_LEFT] still free: other things fill a disk while a film plays. Whether it does. */
    private fun trim(more: Long): Boolean {
        val limit = if (more > 0) videoRoom(limit, free() + size) else limit
        if (size + more <= limit) return true
        val oldest = all.entries.flatMap { (n, w) -> w.stretches.map { Triple(n, w, it) } }.sortedWith(compareBy({ it.third.used }, { it.third.from }))
        for ((n, w, s) in oldest) { if (size + more <= limit) break; if (gone(s)) { w.stretches.remove(s); if (w.stretches.isEmpty()) all.remove(n) } }
        return size + more <= limit
    }

    /** How long the file kept as [name] is; null where nothing of it is. */
    fun whole(name: String): Long? = guard.hold { look(); all[name]?.length }
    /** What is kept of it from [at] into [into]: how many bytes, 0 where none are kept from there. */
    fun read(name: String, at: Long, into: ByteArray, most: Int): Int = guard.hold {
        look()
        val w = all[name] ?: return@hold 0
        val s = w.stretches.lastOrNull { it.from <= at }?.takeIf { at < it.from + it.size } ?: return@hold 0
        val want = minOf(most.toLong(), into.size.toLong(), s.from + s.size - at).toInt()
        val n = runCatching { files.openReadOnly(s.path).use { h -> var n = 0; while (n < want) { val r = h.read(at - s.from + n, into, n, want - n); if (r <= 0) break; n += r }; n } }.getOrDefault(0)
        // The system emptied its cache folder, or someone else did.
        if (n <= 0) { gone(s); w.stretches.remove(s); if (w.stretches.isEmpty()) all.remove(name) } else used(name, s)
        n
    }
    /** Where what is kept of it goes on after [at]; null where nothing more is. */
    fun next(name: String, at: Long): Long? = guard.hold { look(); all[name]?.stretches?.firstOrNull { it.from > at }?.from }
    /** Keeps [n] of [bytes] as [name]'s from [from], but for what is kept already (two asked for the same); nothing where it is kept of a file of another length. */
    fun put(name: String, whole: Long, from: Long, bytes: ByteArray, n: Int) {
        val end = from + n; var at = from
        while (at < end) {
            val until = guard.hold {
                look(); val l = all[name]?.stretches.orEmpty()
                while (true) { val s = l.firstOrNull { it.from <= at && at < it.from + it.size } ?: break; at = s.from + s.size }
                minOf(end, l.firstOrNull { it.from > at }?.from ?: end)
            }
            if (at >= end) return
            one(name, whole, at, bytes, (at - from).toInt(), (until - at).toInt()); at = until
        }
    }
    private fun one(name: String, whole: Long, from: Long, bytes: ByteArray, start: Int, n: Int) {
        if (n <= 0 || n > MOST || from + n > whole) return
        fun fits() = all[name].let { w -> w == null || w.length == whole && w.stretches.none { it.from < from + n && from < it.from + it.size } }
        val half = guard.hold { look(); if (n > limit || !fits()) return; dir / "${kotlin.random.Random.nextLong().toULong()}$HALF" }
        val written = runCatching { files.createDirectories(dir); files.sink(half).buffer().use { it.write(bytes, start, n) } }.isSuccess
        guard.hold {
            val at = dir / "${name.replace('|', '-')}.$whole.$from$END"
            if (!written || n > limit || !fits()) { runCatching { files.delete(half, mustExist = false) }; return }
            if (!trim(n.toLong())) { runCatching { files.delete(half, mustExist = false) }; return }
            if (runCatching { files.atomicMove(half, at) }.isFailure) { runCatching { files.delete(half, mustExist = false) }; return }
            val s = Stretch(from, n, at, now()); val l = all.getOrPut(name) { Whole(whole) }.stretches
            l.add(l.indexOfFirst { it.from > from }.let { if (it < 0) l.size else it }, s); size += n
            used(name, s)
        }
    }
    companion object {
        private const val END = ".piece"; private const val HALF = ".half"
        /** A stretch is no longer than this: it is put together in memory, and goes whole when room is made. */
        const val MOST = 2 * 1024 * 1024
    }
}
