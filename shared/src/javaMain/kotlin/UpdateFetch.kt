package com.streamlah

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.Inflater

/** What is on this device already of a new version: the app as it is installed. */
internal sealed interface InstalledApp { val file: File }
/** A computer's: its folder (Windows) or .app (Mac), what the release's zip holds in its one top folder. */
internal class InstalledFolder(override val file: File) : InstalledApp
/** Android's: its APK, whose parts go into the new one as they are. */
internal class InstalledApk(override val file: File) : InstalledApp

/** Bytes [from] up to, not with, [to] of the release's file. */
internal data class Span(val from: Long, val to: Long) { val size get() = to - from }

/** The server or the file doesn't allow taking it in pieces: it comes down whole. */
internal class NotInPieces(why: String) : IOException(why)

/** A file in a zip, as the list at the zip's end has it. */
internal class ZipPart(val name: String, val method: Int, val flags: Int, val crc: Long, val packed: Long, val size: Long, val at: Long, /** Its line in the list, as it is. */ val line: ByteArray) {
    /** Where the next begins (or the list). */ var end = 0L
    /** Its name in bytes, as written. */ val nameBytes get() = line.copyOfRange(46, 46 + ByteBuffer.wrap(line).order(ByteOrder.LITTLE_ENDIAN).getShort(28).toInt().and(0xffff))
}

private fun ByteArray.le() = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)
private fun ByteBuffer.u16(at: Int) = getShort(at).toInt() and 0xffff
private fun ByteBuffer.u32(at: Int) = getInt(at).toLong() and 0xffffffffL

/** The files of a zip of [size] bytes in the order they are in it, [read] giving any part of it. */
internal fun zipParts(size: Long, read: (Span) -> ByteArray): List<ZipPart> {
    val tail = Span((size - 256 * 1024).coerceAtLeast(0), size); val t = read(tail); val b = t.le()
    var e = t.size - 22
    while (e >= 0 && b.getInt(e) != 0x06054b50) e--
    if (e < 0) throw NotInPieces("no list at the zip's end")
    val n = b.u16(e + 10); val listSize = b.u32(e + 12); val listAt = b.u32(e + 16)
    // As large as only a zip64 says, or not where it says: not one of ours.
    if (n == 0xffff || listAt + listSize > size || listSize > 32 * 1024 * 1024) throw NotInPieces("the zip's list isn't readable")
    val list = if (listAt >= tail.from) t.copyOfRange((listAt - tail.from).toInt(), (listAt - tail.from + listSize).toInt()) else read(Span(listAt, listAt + listSize))
    val l = list.le(); var p = 0
    val all = List(n) {
        if (p + 46 > list.size || l.getInt(p) != 0x02014b50) throw NotInPieces("the zip's list isn't readable")
        val len = 46 + l.u16(p + 28) + l.u16(p + 30) + l.u16(p + 32)
        if (p + len > list.size) throw NotInPieces("the zip's list isn't readable")
        ZipPart(String(list, p + 46, l.u16(p + 28), Charsets.UTF_8), l.u16(p + 10), l.u16(p + 8), l.u32(p + 16), l.u32(p + 20), l.u32(p + 24), l.u32(p + 42), list.copyOfRange(p, p + len)).also { p += len }
    }.sortedBy { it.at }
    all.forEachIndexed { i, x -> x.end = all.getOrNull(i + 1)?.at ?: listAt; if (x.end - x.at < 30 + x.packed) throw NotInPieces("the zip's files overlap") }
    return all
}

/** Near one another, taken in one go: a request costs more than the bytes between. */
internal fun joined(spans: List<Span>, gap: Long = 64 * 1024): List<Span> {
    val out = ArrayList<Span>()
    for (s in spans.sortedBy { it.from }) { val l = out.lastOrNull(); if (l != null && s.from - l.to <= gap) out[out.size - 1] = Span(l.from, maxOf(l.to, s.to)) else out += s }
    return out
}

/**
 * A release's file for the app's update. It goes on where it stopped: at a dropped connection by itself, and after that at
 * Try again or when the app is opened again, what came being kept in [part]. Where the version installed has most of it,
 * only what changed is asked for (byte ranges of the same file, from [InstalledApp]) and the rest is this device's own, so
 * nothing more is published for it and it works from any version to any other. What is put together is checked, each file
 * by its sum, an APK as a whole by the release's SHA-256; whenever that can't be done or doesn't fit, it comes down whole.
 */
internal class UpdateFetch(http: OkHttpClient, private val r: Release, private val part: File, private val agent: String, /** Waited a moment between tries: a test's is short. */ private val pause: (Long) -> Unit = { Thread.sleep(it) }) {
    private val http = http.newBuilder().readTimeout(20, java.util.concurrent.TimeUnit.SECONDS).build()
    private val urls = listOfNotNull(r.url, r.github)
    private val note = File(part.path + ".from")
    /** What is made of the release: the spans to ask for, and how they and the device's own become the file. */
    private class Plan(val spans: List<Span>, val make: (File) -> Unit) { val size = spans.sumOf { it.size } }

    /** Bytes that would come down with [have] here; null where it would be the whole file. */
    fun size(have: InstalledApp): Long? = plan(have)?.size

    /** The release's file in [out]. [told] the bytes come and their whole; what it throws ends it (Cancel). */
    fun get(have: InstalledApp?, out: File, told: (Long, Long) -> Unit) {
        try {
            val p = try { have?.let(::plan) } catch (_: NotInPieces) { null }
            if (p != null) try {
                pull(p.spans, p.size, "pieces", told)
                p.make(out); forget(); return
            } catch (_: NotInPieces) { forget(); out.delete() }
            pull(null, r.size, "whole", told)
            if (r.sha != null && sha(part) != r.sha) { forget(); throw IOException("not the release's file") }
            out.delete()
            if (!part.renameTo(out)) { part.copyTo(out, overwrite = true) }
            forget()
        } catch (e: kotlinx.coroutines.CancellationException) { forget(); out.delete(); throw e }
    }
    private fun forget() { part.delete(); note.delete() }

    private fun plan(have: InstalledApp): Plan? {
        if (r.size <= 0) return null
        val parts = zipParts(r.size) { s -> val b = ByteArray(s.size.toInt()); var n = 0; ask(listOf(s), s.size, 0, { n = 0 }, { x, k -> x.copyInto(b, n, 0, k); n += k }) { _, _ -> }; b }
        val p = when (have) { is InstalledFolder -> folder(have.file, parts); is InstalledApk -> apk(have.file, parts) }
        // Little saved: whole, which needs nothing put together.
        return p?.takeIf { it.size < r.size * 9 / 10 }
    }

    /** What came of [spans], one after another in [part], read by where it was in the release's file. */
    private fun came(f: RandomAccessFile, spans: List<Span>, s: Span) {
        var at = 0L
        for (x in spans) { if (s.from >= x.from && s.to <= x.to) { f.seek(at + s.from - x.from); return }; at += x.size }
        throw NotInPieces("a piece is missing")
    }

    /** The new zip, as the release's in what it unpacks to: files the app has are its own, stored as they are. */
    private fun folder(home: File, parts: List<ZipPart>): Plan? {
        val own = HashMap<ZipPart, File>()
        for (x in parts) {
            if (x.name.endsWith("/")) continue
            val f = File(home, x.name.substringAfter('/', "").ifEmpty { continue })
            if (f.isFile && f.length() == x.size && f.canonicalPath.startsWith(home.canonicalPath + File.separator) && crc(f) == x.crc) own[x] = f
        }
        if (own.isEmpty()) return null
        val spans = joined(parts.filter { it !in own }.map { Span(it.at, it.end) })
        return Plan(spans) { out ->
            RandomAccessFile(part, "r").use { from -> out.outputStream().buffered(256 * 1024).use { o ->
                var at = 0L; val list = java.io.ByteArrayOutputStream(); val b = ByteArray(256 * 1024)
                for (x in parts) {
                    val f = own[x]; val method = if (f != null) 0 else x.method; val packed = if (f != null) x.size else x.packed
                    val name = x.nameBytes; val line = x.line.copyOf(); val old = line.le()
                    // Its sizes are said before it here, not after: that flag goes.
                    old.putShort(8, (x.flags and 8.inv()).toShort()); old.putShort(10, method.toShort()); old.putInt(20, packed.toInt()); old.putInt(42, at.toInt())
                    val head = ByteBuffer.allocate(30 + name.size).order(ByteOrder.LITTLE_ENDIAN).putInt(0x04034b50)
                    head.put(line, 6, 24) // version needed, flags, method, time, day, sum, both sizes and the name's length, as the line has them
                    head.putShort(0).put(name)
                    o.write(head.array()); list.write(line)
                    val sum = CRC32(); var size = 0L
                    if (f != null) f.inputStream().use { i -> while (true) { val k = i.read(b); if (k < 0) break; o.write(b, 0, k); sum.update(b, 0, k); size += k } }
                    else {
                        came(from, spans, Span(x.at, x.end))
                        val h = ByteArray(30); from.readFully(h); val hb = h.le()
                        if (hb.getInt(0) != 0x04034b50) throw NotInPieces("not a file of the zip")
                        val skip = hb.u16(26) + hb.u16(28)
                        if (30 + skip + x.packed > x.end - x.at) throw NotInPieces("not a file of the zip")
                        from.seek(from.filePointer + skip)
                        val inf = if (method == 8) Inflater(true) else null; val open = ByteArray(256 * 1024)
                        try {
                            var left = x.packed
                            while (left > 0) {
                                val k = from.read(b, 0, minOf(left, b.size.toLong()).toInt()); if (k < 0) throw NotInPieces("a piece is short")
                                left -= k; o.write(b, 0, k)
                                if (inf == null) { sum.update(b, 0, k); size += k }
                                else { inf.setInput(b, 0, k); while (true) { val m = inf.inflate(open); if (m == 0) break; sum.update(open, 0, m); size += m } }
                            }
                        } catch (_: java.util.zip.DataFormatException) { throw NotInPieces("a piece isn't whole") } finally { inf?.end() }
                    }
                    if (sum.value != x.crc || size != x.size) throw NotInPieces("${x.name} isn't the release's")
                    at += head.capacity() + packed
                }
                val lines = list.toByteArray(); o.write(lines)
                o.write(ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN).putInt(0x06054b50).putInt(0).putShort(parts.size.toShort()).putShort(parts.size.toShort()).putInt(lines.size).putInt(at.toInt()).putShort(0).array())
            } }
        }
    }

    /** The new APK byte for byte, as its signature is of all of it: larger files the installed one has are copied out of it as they are packed there. */
    private fun apk(now: File, parts: List<ZipPart>): Plan? {
        val sha = r.sha ?: return null
        val own = ArrayList<Pair<Span, Long>>()
        RandomAccessFile(now, "r").use { f ->
            val had = zipParts(f.length()) { s -> ByteArray(s.size.toInt()).also { f.seek(s.from); f.readFully(it) } }.associateBy { it.name }
            // Not the last one: the signature stands between it and the list.
            for (x in parts.dropLast(1)) {
                val o = had[x.name] ?: continue
                if (x.packed < 64 * 1024 || x.flags and 8 != 0 || o.crc != x.crc || o.packed != x.packed || o.size != x.size || o.method != x.method) continue
                val h = ByteArray(30); f.seek(o.at); f.readFully(h); val hb = h.le()
                own += Span(x.end - x.packed, x.end) to o.at + 30 + hb.u16(26) + hb.u16(28)
            }
        }
        if (own.isEmpty()) return null
        val spans = ArrayList<Span>(); var at = 0L
        for ((s, _) in own) { if (s.from > at) spans += Span(at, s.from); at = s.to }
        spans += Span(at, r.size)
        return Plan(spans) { out ->
            RandomAccessFile(part, "r").use { from -> RandomAccessFile(now, "r").use { old -> out.outputStream().use { o ->
                val b = ByteArray(256 * 1024)
                fun copy(f: RandomAccessFile, size: Long) { var left = size; while (left > 0) { val k = f.read(b, 0, minOf(left, b.size.toLong()).toInt()); if (k < 0) throw NotInPieces("a piece is short"); o.write(b, 0, k); left -= k } }
                (spans.map { it to -1L } + own).sortedBy { it.first.from }.forEach { (s, there) -> if (there < 0) copy(from, s.size) else { old.seek(there); copy(old, s.size) } }
            } } }
            if (sha(out) != sha) throw NotInPieces("not the release's file")
        }
    }

    /** [spans] (null: all of it) into [part], from where it stopped if it is the same that was asked for. */
    private fun pull(spans: List<Span>?, whole: Long, how: String, told: (Long, Long) -> Unit) {
        val key = "${r.version}\n${r.url?.substringAfterLast('/')}\n${r.sha}\n${r.size}\n$how\n${spans?.hashCode()}"
        if (!(part.isFile && note.isFile && runCatching { note.readText() }.getOrNull() == key) || whole > 0 && part.length() > whole) { forget(); part.parentFile?.mkdirs(); note.writeText(key) }
        RandomAccessFile(part, "rw").use { f ->
            f.seek(f.length())
            ask(spans, whole, f.length(), { f.setLength(0); f.seek(0) }, { b, k -> f.write(b, 0, k) }, told)
        }
    }

    /**
     * Asks for [spans] from their byte [from] on, each [url][urls] in turn as one fails, waiting longer each time nothing
     * came: about a minute where some had come, a few seconds where the connection was never there. [again]: from the
     * start, where a server doesn't go on from a byte (only for the whole file; pieces are [NotInPieces] then).
     */
    private fun ask(spans: List<Span>?, whole: Long, from: Long, again: () -> Unit, take: (ByteArray, Int) -> Unit, told: (Long, Long) -> Unit) {
        var got = from; var all = whole; var url = 0; var idle = 0; var any = from > 0; val noPieces = HashSet<Int>(); val b = ByteArray(256 * 1024)
        told(got, all)
        while (all <= 0 || got < all) {
            val before = got
            var over = 0L; val span = spans?.first { x -> (got < over + x.size).also { if (!it) over += x.size } }
            val at = if (span != null) span.from + got - over else got
            val why = try {
                val q = Request.Builder().url(urls[url]).header("User-Agent", agent).header("Accept-Encoding", "identity")
                if (span != null) q.header("Range", "bytes=$at-${span.to - 1}") else if (at > 0) q.header("Range", "bytes=$at-")
                http.newCall(q.build()).execute().use { a ->
                    if (span != null && a.code == 200) { noPieces += url; throw NotInPieces("whole for a piece") }
                    if (a.code != 200 && a.code != 206) throw IOException("HTTP ${a.code}")
                    // Said to begin elsewhere, or not said: not to be put after what is here.
                    if (a.code == 206 && a.header("Content-Range")?.startsWith("bytes $at-") != true) { noPieces += url; throw NotInPieces("another piece: ${a.header("Content-Range")}") }
                    if (a.code == 200) { if (got > 0) { again(); got = 0 }; if (all <= 0) all = a.body.contentLength().takeIf { it > 0 } ?: -1L; told(got, all) }
                    val i = a.body.byteStream(); var left = if (span != null) over + span.size - got else if (all > 0) all - got else Long.MAX_VALUE
                    while (left > 0) {
                        val k = i.read(b, 0, minOf(left, b.size.toLong()).toInt())
                        if (k < 0) { if (all <= 0) return; throw IOException("ended early") }
                        take(b, k); got += k; left -= k; told(got, all)
                    }
                }
                null
            } catch (e: IOException) { e }
            if (why == null) { idle = 0; any = true; continue }
            if (spans != null && noPieces.size == urls.size) throw NotInPieces("$why")
            if (got != before) { idle = 0; any = true } else idle++
            if (idle >= (if (any) 8 else 3) * urls.size.coerceAtMost(2)) throw why
            url = (url + 1) % urls.size
            // Each address tried once before any wait; meanwhile Cancel is heard, and the speed shown falls.
            if (idle > 0 && url == 0) { var wait = (1000L shl (idle / urls.size).coerceAtMost(4)).coerceAtMost(15_000); while (wait > 0) { told(got, all); pause(minOf(wait, 250)); wait -= 250 } }
        }
    }
    private fun crc(f: File): Long { val c = CRC32(); f.inputStream().use { i -> val b = ByteArray(256 * 1024); while (true) { val k = i.read(b); if (k < 0) break; c.update(b, 0, k) } }; return c.value }
    private fun sha(f: File): String { val d = java.security.MessageDigest.getInstance("SHA-256"); f.inputStream().use { i -> val b = ByteArray(256 * 1024); while (true) { val k = i.read(b); if (k < 0) break; d.update(b, 0, k) } }; return d.digest().joinToString("") { "%02x".format(it) } }
}
