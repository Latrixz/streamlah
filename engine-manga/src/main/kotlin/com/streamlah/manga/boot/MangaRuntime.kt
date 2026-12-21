package com.streamlah.manga.boot

import android.content.Context
import android.os.Build
import dalvik.system.BaseDexClassLoader
import dev.akash.cs3engine.host.HostHooks
import dev.akash.cs3engine.host.PageRequest
import dev.akash.cs3engine.host.WebClearance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.io.File

/**
 * The manga host, made for Android 8 and later (see build.gradle.kts): loaded from the app's assets beside the app,
 * its own classes first. Null before Android 8, where there is no manga.
 */
class MangaRuntime private constructor(private val host: Any) {
    private val ask = host.javaClass.getMethod("ask", String::class.java)

    /** As MangaHost.call: JSON in, JSON out. */
    suspend fun call(request: String): String = runInterruptible(Dispatchers.IO) {
        try { ask.invoke(host, request) as String }
        catch (e: java.lang.reflect.InvocationTargetException) { throw e.targetException }
    }

    companion object {
        private const val ASSET = "manga-runtime.jar"
        @Volatile private var made: MangaRuntime? = null
        val supported get() = Build.VERSION.SDK_INT >= 26

        fun of(context: Context): MangaRuntime? {
            if (!supported) return null
            made?.let { return it }
            return synchronized(this) {
                made ?: start(context.applicationContext).also { made = it }
            }
        }

        private fun start(app: Context): MangaRuntime {
            val stamp = app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime
            val dir = File(app.codeCacheDir, "manga").apply { mkdirs() }
            val file = File(dir, "runtime-$stamp.jar")
            if (!file.exists()) {
                dir.listFiles()?.forEach { it.setWritable(true); it.delete() }
                val part = File(dir, "part")
                app.assets.open(ASSET).use { i -> part.outputStream().use { i.copyTo(it) } }
                part.renameTo(file)
            }
            // Android 14+ refuses to load dex code from a writable file.
            file.setReadOnly()
            val loader = OwnFirst(file.absolutePath, app.classLoader)
            val host = loader.loadClass("com.streamlah.manga.android.AndroidHost").getConstructor(Context::class.java, Map::class.java).newInstance(app, hooks(runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull() ?: ""))
            return MangaRuntime(host)
        }
    }

    /** Its own classes before the app's, for what it carries; the rest (Android, Kotlin, OkHttp...) is the app's. */
    private class OwnFirst(path: String, private val app: ClassLoader) : BaseDexClassLoader(path, null, null, app) {
        override fun loadClass(name: String, resolve: Boolean): Class<*> {
            if (OWN.none(name::startsWith) || name.startsWith("com.streamlah.manga.boot.")) return super.loadClass(name, resolve)
            synchronized(this) {
                findLoadedClass(name)?.let { return it }
                return try { findClass(name) } catch (_: ClassNotFoundException) { super.loadClass(name, resolve) }
            }
        }
        // Native libraries its own carry (zstd) are in the app.
        override fun findLibrary(name: String): String? = (app as? BaseDexClassLoader)?.findLibrary(name)

        companion object {
            val OWN = listOf("eu.kanade.tachiyomi.", "tachiyomi.", "mihon.", "com.streamlah.manga.", "kotlinx.serialization.", "rx.", "uy.kohesive.", "kotlinx.coroutines.", "okhttp3.", "okio.", "org.jsoup.", "com.squareup.zstd.", "org.brotli.", "fi.iki.elonen.", "aniyomi.",
                // IReader's extensions' API and the libraries it carries (build.gradle.kts, ireaderApi).
                "ireader.", "io.ktor.", "com.google.gson.", "com.fleeksoft.", "co.touchlab.kermit.", "kotlinx.datetime.", "kotlinx.io.", "org.slf4j.",
                // Kotlin's conversions to java.time, undesugared (build.gradle.kts, kotlinTime).
                "kotlin.time.jdk8.")
        }
    }
}

/** What the host asks of the app, in Java's own types: it has its own Kotlin coroutines and OkHttp. */
private fun hooks(version: String): Map<String, Any> = mapOf(
    // The clearance a request just failed with is named, so the browser solves again rather than hand it back.
    "solve" to java.util.function.BiFunction<String, Map<String, String>?, Map<String, String>?> { url, failed ->
        HostHooks.webView?.solveCloudflare(url, failed?.takeIf { it.isNotEmpty() }?.let { WebClearance(it, "") })
            ?.let { c -> c.cookies + ("\u0000agent" to c.userAgent) + ("\u0000earned" to c.earned.toString()) }
    },
    // From inside one of the site's pages, for a site that lets only its browser through.
    "fetch" to java.util.function.Function<Map<String, Any?>, Map<String, Any?>?> { r ->
        @Suppress("UNCHECKED_CAST")
        HostHooks.webView?.fetchInPage(PageRequest(r["url"] as String, r["method"] as String, r["headers"] as Map<String, String>, r["body"] as String?))
            ?.let { a -> mapOf("status" to a.status, "url" to a.url, "headers" to a.headers, "body" to a.body) }
    },
    "dns" to java.util.function.Function<String, List<java.net.InetAddress>> { host -> HostHooks.dns.lookup(host) },
    "agent" to java.util.function.Supplier<String?> { HostHooks.browserAgent() },
    "log" to java.util.function.Consumer<String> { HostHooks.log(it) },
    "version" to version,
)

