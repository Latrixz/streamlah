package com.streamlah

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.SimpleCache
import java.io.File
import java.util.TreeSet

/** One lock, as Mac and Windows have. */
actual class Guard { private val l = java.util.concurrent.locks.ReentrantLock(); actual fun lock() = l.lock(); actual fun unlock() = l.unlock() }

/** [VideoShelf] on Android, both players' (mpv's by [SocketKeep]): Media3's cache, in the app's cache folder (which Android may empty). Each piece is called by its owner, then its address, both hashed. */
@OptIn(UnstableApi::class)
internal class KeptVideo private constructor(private val context: Context) : VideoPieces {
    companion object {
        // One for the app: Media3 lets a folder have one cache.
        @Volatile private var one: KeptVideo? = null
        fun of(c: Context) = one ?: synchronized(this) { one ?: KeptVideo(c.applicationContext).also { one = it } }
        private const val APART = "|"
        val run = System.currentTimeMillis()
        fun nameOf(owner: String, uri: Uri) = videoPiece(owner, uri.toString(), run)
    }
    private val dir = File(context.cacheDir, "video")
    private val list = File(context.cacheDir, "video-finished.txt")
    private val oldest = OldestOut { runCatching { context.cacheDir.usableSpace }.getOrDefault(0L) }
    /** Null where it can't be opened: nothing is kept then. */
    val cache: SimpleCache? by lazy {
        val db = StandaloneDatabaseProvider(context)
        fun made() = SimpleCache(dir, oldest, db).let { c -> try { c.checkInitialization(); c } catch (e: Throwable) { c.release(); throw e } }
        runCatching { made() }.recoverCatching { android.util.Log.w("StreamLah", "The video cache is made anew", it); SimpleCache.delete(dir, db); made() }
            .onFailure { android.util.Log.w("StreamLah", "No video cache", it) }.getOrNull()
    }
    override val there get() = dir.walk().any { it.extension == "exo" }
    override fun owners(): Map<String, Long> { val c = cache ?: return emptyMap()
        val out = HashMap<String, Long>()
        for (k in c.keys) { val at = c.getCachedSpans(k).maxOfOrNull { it.lastTouchTimestamp } ?: 0L; val o = k.substringBefore(APART); out[o] = maxOf(out[o] ?: 0L, at) }
        return out }
    // A few at a time: the cache is locked while one goes, and a player opening the next episode waits for it.
    override fun drop(owners: Set<String>) { val c = cache ?: return; var n = 0
        for (k in c.keys.toList()) if (k.substringBefore(APART) in owners) runCatching {
            for (s in c.getCachedSpans(k).toList()) { c.removeSpan(s); if (++n % OldestOut.FEW == 0) Thread.sleep(1) }
            c.removeResource(k) } }
    override fun drop(owner: String, before: Long) { val c = cache ?: return; var n = 0
        for (k in c.keys.toList()) if (k.substringBefore(APART) == owner) runCatching {
            for (s in c.getCachedSpans(k).toList()) if (s.lastTouchTimestamp < before) { c.removeSpan(s); if (++n % OldestOut.FEW == 0) Thread.sleep(1) } } }
    override fun used() = cache?.cacheSpace ?: 0L
    override fun most(bytes: Long) { oldest.most = bytes; cache?.let { while (oldest.trim(it, 0)) Thread.sleep(1) } }
    override fun free() = if (cache == null) 0L else runCatching { context.cacheDir.usableSpace }.getOrDefault(0L)
    override fun finished() = runCatching { list.readLines().filter { it.isNotBlank() }.toSet() }.getOrDefault(emptySet())
    override fun finished(owners: Set<String>) { runCatching { if (owners.isEmpty()) list.delete() else list.writeText(owners.joinToString("\n")) } }

    // As mpv's relay reads and fills it: the same pieces under the same names, so what one player kept the other plays.
    override fun whole(name: String): Long? = cache?.let { c -> runCatching { ContentMetadata.getContentLength(c.getContentMetadata(name)) }.getOrNull()?.takeIf { it > 0 } }
    /** The stretch each was last read from: looked for, and marked as used (a write to the cache's own list), once for a stretch and not for each part of it. */
    private val reading = java.util.concurrent.ConcurrentHashMap<String, CacheSpan>()
    override fun read(name: String, at: Long, into: ByteArray, most: Int): Int {
        val c = cache ?: return 0
        fun part(s: CacheSpan): Int = runCatching {
            val n = minOf(most.toLong(), into.size.toLong(), s.position + s.length - at).toInt()
            java.io.RandomAccessFile(s.file!!, "r").use { it.seek(at - s.position); it.readFully(into, 0, n) }; n
        }.getOrDefault(0)
        reading[name]?.let { s -> if (at >= s.position && at < s.position + s.length) part(s).let { if (it > 0) return it }; reading.remove(name, s) }
        return runCatching {
            val s = c.startReadWriteNonBlocking(name, at, 1) ?: return 0
            if (!s.isCached) { c.releaseHoleSpan(s); return 0 }
            if (reading.size > 50) reading.clear()
            reading[name] = s; part(s)
        }.getOrDefault(0)
    }
    override fun next(name: String, at: Long): Long? = cache?.let { c -> runCatching { c.getCachedSpans(name).firstOrNull { it.position > at }?.position }.getOrNull() }
    override fun put(name: String, whole: Long, from: Long, bytes: ByteArray, n: Int) {
        val c = cache ?: return; val end = from + n; var at = from
        if (n <= 0 || end > whole) return
        runCatching {
            val was = whole(name)
            if (was != null && was != whole) return
            while (at < end) {
                // Null: the other player writes there now.
                val s = c.startReadWriteNonBlocking(name, at, end - at) ?: return
                if (s.isCached) { at = s.position + s.length; continue }
                val some = if (s.isOpenEnded) end - at else minOf(s.length, end - at)
                try {
                    if (whole(name) == null) c.applyContentMetadataMutations(name, ContentMetadataMutations().also { ContentMetadataMutations.setContentLength(it, whole) })
                    val f = c.startFile(name, at, some)
                    try { f.outputStream().use { it.write(bytes, (at - from).toInt(), some.toInt()) }; c.commitFile(f, some) } catch (e: Throwable) { f.delete(); throw e }
                } finally { c.releaseHoleSpan(s) }
                at += some
            }
        }.onFailure { android.util.Log.w("StreamLah", "video cache: a piece wasn't kept: $it") }
    }
    override fun dropPiece(name: String) { reading.remove(name); runCatching { cache?.removeResource(name) } }
}

/** Media3's own way (LeastRecentlyUsedCacheEvictor), with a limit that can be changed. */
@OptIn(UnstableApi::class)
private class OldestOut(private val free: () -> Long) : CacheEvictor {
    /** None until it is told ([VideoShelf.most]): what was kept is read in first, and went at every start with 0 here. */
    @Volatile var most = Long.MAX_VALUE
    private val spans = TreeSet<CacheSpan> { a, b -> a.lastTouchTimestamp.compareTo(b.lastTouchTimestamp).let { if (it != 0) it else a.compareTo(b) } }
    private var size = 0L
    override fun requiresCacheSpanTouches() = true
    override fun onCacheInitialized() {}
    override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) { if (length != C.LENGTH_UNSET.toLong()) trim(cache, length, length) }
    override fun onSpanAdded(cache: Cache, span: CacheSpan) { synchronized(cache) { if (spans.add(span)) size += span.length }; trim(cache, 0, span.length) }
    override fun onSpanRemoved(cache: Cache, span: CacheSpan) { synchronized(cache) { if (spans.remove(span)) size -= span.length } }
    override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) { onSpanRemoved(cache, oldSpan); onSpanAdded(cache, newSpan) }
    /**
     * Under the cache's own lock, which it holds as it calls the others, and which a player waits for: a [FEW] go at a time, and twice what comes ([coming]),
     * so that it still gets to the limit where the disk filled up and gigabytes are to go. Whether there is more to go.
     */
    fun trim(cache: Cache, more: Long, coming: Long = 0): Boolean = synchronized(cache) {
        // Room is left on the device whatever fills it while a film plays; not looked at while what was kept is read in.
        val most = if (more > 0) videoRoom(most, free() + size) else most
        var n = 0; var gone = 0L
        while (size + more > most && spans.isNotEmpty()) {
            if (n >= FEW && gone >= coming * 2) return true
            val s = spans.first(); n++; gone += s.length; cache.removeSpan(s)
        }
        false
    }
    companion object { const val FEW = 16 }
}

/** The file at an address isn't the one kept from it: what was kept is gone, and it is opened again from the start. Not asked for again as it is (Media3 doesn't, for a file not found). */
internal class OtherFile : java.io.FileNotFoundException("Another file is at this address now")

/** As [plain], through the cache where [owner] says whose a piece is; asked anew for each piece. */
@OptIn(UnstableApi::class)
internal class ThroughCache(private val plain: DataSource.Factory, private val cache: () -> Cache?, /** What is kept is used, and nothing more kept. */ private val looked: Boolean = false, private val owner: (DataSpec) -> String?) : DataSource.Factory {
    override fun createDataSource(): DataSource = Source()
    private inner class Source : DataSource {
        private val told = ArrayList<TransferListener>()
        private var straight: DataSource? = null
        private var kept: DataSource? = null
        private var now: DataSource? = null
        override fun addTransferListener(l: TransferListener) { told += l; straight?.addTransferListener(l); kept?.addTransferListener(l) }
        override fun open(spec: DataSpec): Long {
            // Lists (which Media3 asks for gzipped) and keys are always asked for: a live one changes, and a new pass is in them.
            val whose = if (spec.httpMethod != DataSpec.HTTP_METHOD_GET || spec.isFlagSet(DataSpec.FLAG_ALLOW_GZIP) || spec.uri.scheme?.startsWith("http") != true) null else owner(spec)
            val c = whose?.let { cache() }
            if (whose == null || c == null) { val d = straight ?: plain.createDataSource().also { s -> told.forEach(s::addTransferListener); straight = s }; now = d; return d.open(spec) }
            val d = kept ?: CacheDataSource.Factory().setCache(c).setUpstreamDataSourceFactory { SameFile(plain.createDataSource(), c) }
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR).apply { if (looked) setCacheWriteDataSinkFactory(null) }.createDataSource().also { k -> told.forEach(k::addTransferListener); kept = k }
            now = d
            return d.open(spec.buildUpon().setKey(KeptVideo.nameOf(whose, spec.uri)).build())
        }
        override fun read(b: ByteArray, off: Int, len: Int) = now!!.read(b, off, len)
        override fun getUri() = now?.uri
        override fun getResponseHeaders(): Map<String, List<String>> = now?.responseHeaders.orEmpty()
        override fun close() { now?.close() }
    }
}

/** What the cache asks the server for, looked at for being of the same file as what is kept: of the same length. */
@OptIn(UnstableApi::class)
private class SameFile(private val from: DataSource, private val cache: Cache) : DataSource by from {
    override fun getResponseHeaders(): Map<String, List<String>> = from.responseHeaders
    override fun open(spec: DataSpec): Long {
        val left = from.open(spec)
        val key = spec.key ?: return left
        val was = ContentMetadata.getContentLength(cache.getContentMetadata(key))
        val whole = wholeLength(from.responseHeaders, spec.position, left.takeIf { spec.length == C.LENGTH_UNSET.toLong() } ?: -1)
        if (was > 0 && whole > 0 && was != whole) { runCatching { from.close() }; cache.removeResource(key); throw OtherFile() }
        return left
    }
}
