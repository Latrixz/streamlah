package com.streamlah

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import okhttp3.OkHttpClient
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File

actual class Guard { private val l = java.util.concurrent.locks.ReentrantLock(); actual fun lock() = l.lock(); actual fun unlock() = l.unlock() }

/** The video cache of Mac and Windows: files in [dir], given to mpv by [SocketKeep]. */
internal fun desktopKeep(http: OkHttpClient, dir: File, scope: CoroutineScope): VideoKeep {
    val shelf = VideoFiles(dir.toOkioPath(), FileSystem.SYSTEM, System::currentTimeMillis) { generateSequence(dir) { it.parentFile }.first { it.exists() }.usableSpace }
    // HTTP/1.1, as FFmpeg asks ([JvmHost.ranges]); a pass a server gives with the list goes with the pieces, as FFmpeg's own.
    val client = http.newBuilder().protocols(listOf(okhttp3.Protocol.HTTP_1_1)).addNetworkInterceptor(StreamCookies())
        .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS).readTimeout(20, java.util.concurrent.TimeUnit.SECONDS).build()
    return SocketKeep(VideoCache(shelf, scope, Dispatchers.IO.limitedParallelism(1), System::currentTimeMillis), shelf, System.currentTimeMillis(), JvmHost(client, dir)) { client }
}
