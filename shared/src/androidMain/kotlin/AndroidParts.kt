package com.streamlah

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dalvik.system.DexClassLoader
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/** The files of [FetchedPart]s: a pre-release of their own on GitHub and streamlah-get, made by tools/torrserver-pack.sh. */
internal object AppParts {
    const val TAG = "v1.5.0-parts1"

    /** [name] downloaded into the cache, from streamlah-get, else GitHub's copy; null where it didn't come whole, as its SHA-256 [sum] says. */
    suspend fun fetch(c: Context, http: OkHttpClient, name: String, sum: String, told: (Long) -> Unit = {}): File? = withContext(Dispatchers.IO) {
        val tmp = File(c.cacheDir, "$name.part")
        for (url in listOfNotNull(testMirror?.let { "$it/$name" }, "$DOWNLOADS/$TAG/$name", "https://github.com/$APP_REPO/releases/download/$TAG/$name")) {
            ensureActive()
            val got = try {
                http.newCall(Request.Builder().url(url).header("User-Agent", "StreamLah/$APP_VERSION").build()).execute().use { r ->
                    if (!r.isSuccessful) return@use false
                    val d = MessageDigest.getInstance("SHA-256"); var n = 0L
                    r.body.byteStream().use { i -> tmp.outputStream().use { o -> val b = ByteArray(128 * 1024); while (true) { ensureActive(); val k = i.read(b); if (k < 0) break; o.write(b, 0, k); d.update(b, 0, k); n += k; told(n) } } }
                    hex(d.digest()) == sum
                }
            } catch (e: CancellationException) { tmp.delete(); throw e } catch (_: Throwable) { false }
            if (got) return@withContext tmp
        }
        tmp.delete(); null
    }
    fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
}

/**
 * TorrServer's Android build (gomobile), downloaded once "Play with peers" is on: 5 MB, 14 unpacked, for what only some use. Its
 * library, and the few classes gomobile makes for it as a DEX of their own, which load the library by its name from beside them.
 */
internal class TorrPack(private val context: Context, private val http: OkHttpClient) : FetchedPart {
    /** By ABI: the zip's SHA-256 and size (tools/torrserver-pack.sh says them). */
    private val made = mapOf(
        "arm64-v8a" to ("1064b753326e77df53f71eaf79010b171531ac3fcba3ff89728bdfd6c5b83b05" to 5_068_849L),
        "armeabi-v7a" to ("566bfe9973a5eaf16c9073fcbab3f5bd5805e043fde1c5c7a475af7aa1f884af" to 5_344_394L),
    )
    private val abi = MpvPack.abi
    private val sum = made.getValue(abi).first
    private val size = made.getValue(abi).second
    private val files = listOf("go.jar", "libgojni.so")
    private val root = File(context.noBackupFilesDir, "torrserver")
    /** Named by what is in it: another version is a folder of its own. */
    private val dir = File(root, "$abi-${sum.take(12)}")
    private fun look() = runCatching { File(dir, "done").readText() == sum }.getOrDefault(false) && files.all { File(dir, it).isFile }
    override var here by mutableStateOf(look()); private set
    override var progress by mutableStateOf<Float?>(null); private set
    override val megabytes get() = ((size + 999_999) / 1_000_000).toInt()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var going: Deferred<String?>? = null
    override suspend fun get(): String? = withContext(Dispatchers.Main) {
        if (here) return@withContext null
        (going?.takeIf { it.isActive } ?: scope.async {
            progress = 0f
            try { fetched { n -> progress = (n.toFloat() / size).coerceIn(0f, 1f) } } catch (e: CancellationException) { throw e } catch (t: Throwable) { android.util.Log.w("StreamLah", "torrent engine: $t"); failed() }
            finally { here = withContext(Dispatchers.IO) { look() }; progress = null }
        }.also { going = it }).await()
    }
    private fun failed() = tr("The torrent engine didn't download. Check the connection and try again")

    private suspend fun fetched(told: (Long) -> Unit): String? {
        val zip = AppParts.fetch(context, http, "torrserver-$abi.zip", sum, told) ?: return failed()
        return withContext(Dispatchers.IO) {
            val fresh = File(root, "new")
            try {
                fresh.deleteRecursively(); fresh.mkdirs()
                // Read-only: Android loads no code from a file the app could still write to.
                ZipInputStream(zip.inputStream()).use { z -> generateSequence { z.nextEntry }.forEach { e -> val n = e.name.substringAfterLast('/'); if (n in files) File(fresh, n).let { f -> f.outputStream().use { z.copyTo(it) }; f.setReadOnly() } } }
                File(fresh, "done").writeText(sum)
                dir.deleteRecursively(); if (!fresh.renameTo(dir)) throw IOException("not put in its place")
                root.listFiles()?.filter { it != dir }?.forEach { it.deleteRecursively() }
                null
            } catch (e: IOException) { fresh.deleteRecursively(); tr("There isn't room for the torrent engine. Free {1} MB and try again", 40) }
            finally { zip.delete() }
        }
    }

    /** Its class, loaded once a process (its library can't be let go); null where it isn't here or Android refused it. */
    private var loaded: Class<*>? = null
    @Synchronized fun server(): Class<*>? = loaded ?: if (!look()) null else try {
        Class.forName("torrServer.TorrServer", true, DexClassLoader(File(dir, "go.jar").path, context.codeCacheDir.path, dir.path, context.classLoader)).also { loaded = it }
    } catch (t: Throwable) { android.util.Log.w("StreamLah", "torrent engine: $t"); null }
}

/** The sounds behind a novel, each downloaded the first time it is to play (0.6 MB), and kept. */
internal class AndroidSounds(private val context: Context, private val http: OkHttpClient) : SoundFiles {
    /** Each one's SHA-256 (tools/torrserver-pack.sh says them). */
    private val made = mapOf(
        "brook" to "ac3da8c22d0bb922ff428bcdeb42626c5ad8758fe336ad38b87ff85de1515bcc",
        "fireplace" to "8273995401b4c19c5ebc5bea331937b90edb5527c2804fdb1d066471518077ac",
        "forest" to "dd4351e2a9e0056a80d81f5bffa2732da11e7128d4b568996e339b149a607db1",
        "rain" to "651f4adb3eaf8850a7f3fc6793bf57354a236cfde5deb25fe5204149addec274",
        "thunder" to "03021690808871ff6ca743640505a45c0dbfc7c0069d510dd8b7d4e4a847b0ee",
        "waves" to "cf2a43909b5d4f4959211eebf14c995c30d5c231ff493b0ea410034ef30dddab",
        "wind" to "99274158eb8a9c3e6da566d0711dad17e2a7a2f1132263abf5a500d8fc3c2b25",
    )
    private val dir = File(context.noBackupFilesDir, "sounds")
    /** Named by what is in it too: another recording is another file. */
    private fun file(key: String) = File(dir, "$key-${made[key]?.take(12)}.m4a")
    private val one = Mutex()
    override fun here(key: String) = file(key).isFile
    override suspend fun bytes(key: String): ByteArray = withContext(Dispatchers.IO) { file(key).readBytes() }
    override suspend fun get(key: String): Boolean = one.withLock { withContext(Dispatchers.IO) {
        val sum = made[key] ?: return@withContext false; val to = file(key)
        if (to.isFile) return@withContext true
        try {
            // Played with a version that carried it: its copy for the player is still here.
            val old = File(context.cacheDir, "ambience/$key.m4a").takeIf { f -> f.isFile && AppParts.hex(MessageDigest.getInstance("SHA-256").digest(f.readBytes())) == sum }
            val from = old ?: AppParts.fetch(context, http, "$key.m4a", sum) ?: return@withContext false
            dir.mkdirs(); val t = File(dir, "$key.new"); from.copyTo(t, overwrite = true); if (old == null) from.delete()
            t.renameTo(to)
        } catch (e: IOException) { false }
    } }
}
