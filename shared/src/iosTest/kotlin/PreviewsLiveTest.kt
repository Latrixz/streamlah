package com.streamlah

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.*
import okio.Path.Companion.toPath
import platform.Foundation.*
import kotlin.test.*

/**
 * Pictures of other moments ([MpvThumbs]) as an iPhone makes them, beside the video playing. PREVIEWS: a video's address (a file's or an HLS list's,
 * M3U8 in PREVIEWS_TYPE); needs `-PtestPlayer`.
 */
@OptIn(ExperimentalForeignApi::class)
class PreviewsLiveTest {
    private val at = NSProcessInfo.processInfo.environment["PREVIEWS"]?.toString()
    private val type = NSProcessInfo.processInfo.environment["PREVIEWS_TYPE"]?.toString() ?: "VIDEO"
    /** What it is asked with, a line each ("Referer: https://…"). */
    private val headers = NSProcessInfo.processInfo.environment["PREVIEWS_HEADERS"]?.toString()?.lines()?.filter { ": " in it }?.associate { it.substringBefore(": ") to it.substringAfter(": ") }.orEmpty()
    private fun wait(seconds: Double, until: () -> Boolean): Double {
        val from = NSProcessInfo.processInfo.systemUptime
        while (!until() && NSProcessInfo.processInfo.systemUptime - from < seconds) NSRunLoop.mainRunLoop.runUntilDate(NSDate.dateWithTimeIntervalSinceNow(.02))
        return NSProcessInfo.processInfo.systemUptime - from
    }
    @Test fun ofTheMomentLookedAt() {
        val url = at ?: return
        val p = MpvVideo(IosHost("/tmp/previews-live".toPath()), IosMpv.make(shown = false), 0, true).also { it.previewCore = { IosMpv.make(shown = false) } }
        p.open(Stream("test", url, 0, type, headers, false), emptyList(), 0L, true, 0)
        println("PreviewsLiveTest: playing after ${wait(30.0) { p.showing && p.durationMs > 0 }} s, ${p.durationMs} ms, failure ${p.failure}")
        assertTrue(p.showing)
        println("PreviewsLiveTest: ready after ${wait(20.0) { p.ready() }} s")
        val got = (1..9).map { i ->
            val m = p.durationMs * i / 10; p.preview(m)
            val s = wait(12.0) { p.previewExact }; println("PreviewsLiveTest: $m ms: ${if (p.previewExact) "its own" else if (p.previewPicture != null) "another's" else "none"}, of ${p.previewMs}, after $s s"); p.previewExact
        }
        p.release(); assertTrue(got.all { it }, "$got")
    }
}
