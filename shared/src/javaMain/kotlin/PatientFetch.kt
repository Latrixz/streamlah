package com.streamlah

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** [Platform.fetch] for one who waits up to [ms] ([Patience]): holds no thread meanwhile, and lets go at once when it is no longer wanted (the player closed). */
internal suspend fun fetchPatiently(http: OkHttpClient, url: String, ms: Long): String = suspendCancellableCoroutine { go ->
    val call = http.newBuilder().readTimeout(ms, TimeUnit.MILLISECONDS).callTimeout(ms, TimeUnit.MILLISECONDS).build().newCall(Request.Builder().url(url).build())
    go.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) { if (go.isActive) go.resumeWithException(e) }
        override fun onResponse(call: Call, response: Response) {
            val got = runCatching { response.use { if (!it.isSuccessful) throw IOException("HTTP ${it.code}"); it.body.string() } }
            if (go.isActive) got.fold({ go.resume(it) }, { go.resumeWithException(it) })
        }
    })
}
