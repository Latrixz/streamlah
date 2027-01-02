package com.streamlah

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Size
import coil3.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Between the app and its home screen widgets (the app's own module draws them: ContinueWidget, MusicWidget). What Continue
 * shows is kept in a file, its pictures beside it, cut to their shape with round corners, so the widgets are drawn while
 * the app isn't running, and after the phone restarts. Music's is what the player has now, and the song last played.
 */
object HomeWidgets {
    /** Set by the app: its Continue widgets drawn again. */
    var changed: (Context) -> Unit = {}
    /** Set by the app: its Music widgets drawn again. */
    var musicChanged: (Context) -> Unit = {}

    private val json = Json { ignoreUnknownKeys = true }
    private val writing = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private fun dir(c: Context) = File(c.filesDir, "widgets").apply { mkdirs() }
    private fun name(url: String, tall: Boolean) = (if (tall) "p" else "w") + Integer.toHexString(url.hashCode()) + url.length + ".png"
    /** The pictures' sizes, in pixels: as a widget shows them on a sharp phone, no bigger (the home screen gets them whole). */
    private const val WIDE_W = 384; private const val WIDE_H = 240; private const val TALL_W = 200; private const val TALL_H = 300

    /** What Continue shows, as the app last said; null before it ever did. */
    fun shelf(c: Context): WidgetShelf? = runCatching { json.decodeFromString<WidgetShelf>(File(dir(c), "shelf.json").readText()) }.getOrNull()
    /** [t]'s picture, wide or ([tall]) its poster, as kept; null where there is none. */
    fun picture(c: Context, t: WidgetTitle, tall: Boolean): Bitmap? = (if (tall) t.poster ?: t.wide else t.wide ?: t.poster)?.let { url ->
        File(dir(c), name(url, tall)).takeIf { it.exists() }?.let { runCatching { BitmapFactory.decodeFile(it.path) }.getOrNull() }
    }

    /** Kept with its pictures (fetched once each, the app's own way, with their request headers), then the widgets told. */
    internal fun keep(c: Context, shelf: WidgetShelf) = scope.launch {
        writing.withLock {
            val d = dir(c)
            val wanted = HashSet<String>()
            for (t in shelf.titles) for (tall in listOf(false, true)) {
                val url = (if (tall) t.poster ?: t.wide else t.wide ?: t.poster) ?: continue
                val f = File(d, name(url, tall)); wanted += f.name
                if (f.exists()) continue
                val b = fetch(c, t.title, url, if (tall) TALL_W else WIDE_W, if (tall) TALL_H else WIDE_H) ?: continue
                runCatching { File(d, f.name + ".part").also { p -> p.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }; p.renameTo(f) } }
            }
            val text = json.encodeToString(WidgetShelf.serializer(), shelf)
            val file = File(d, "shelf.json")
            if (file.exists() && runCatching { file.readText() }.getOrNull() == text) return@withLock
            File(d, "shelf.json.part").also { it.writeText(text); it.renameTo(file) }
            // Pictures of titles no longer shown go.
            d.listFiles()?.forEach { if (it.name.endsWith(".png") && it.name !in wanted && it.name != MUSIC_ART) it.delete() }
            launch(Dispatchers.Main) { runCatching { changed(c) } }
        }
    }

    internal suspend fun fetch(c: Context, t: Title, url: String, w: Int, h: Int, /** Its corners; 0 square. */ radius: Float = w * .07f): Bitmap? = runCatching {
        val r = SingletonImageLoader.get(c).execute(ImageRequest.Builder(c).poster(t, url).size(Size(w, h)).allowHardware(false).build())
        (r as? SuccessResult)?.image?.toBitmap()?.let { rounded(it, w, h, radius) }
    }.getOrNull()

    /** [b] filling [w]×[h], its middle kept, with round corners (the home screen can't round a picture before Android 12). */
    fun rounded(b: Bitmap, w: Int, h: Int, radius: Float = w * .07f): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), radius, radius, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        val scale = maxOf(w.toFloat() / b.width, h.toFloat() / b.height)
        val sw = (w / scale).toInt(); val sh = (h / scale).toInt()
        val left = (b.width - sw) / 2; val top = (b.height - sh) / 2
        canvas.drawBitmap(b, Rect(left, top, left + sw, top + sh), Rect(0, 0, w, h), paint)
        return out
    }

    // Music.

    /** What the Music widget shows: the song, whether it plays, and whether the app's player has it (else a tap opens the app). */
    data class Music(val title: String, val artist: String?, val playing: Boolean, val live: Boolean, val here: Boolean, val art: Bitmap?)
    private const val MUSIC_ART = "music.png"
    private var artFor: String? = null
    /** What plays now; else the song last played, kept, with nothing in the player. Null where none ever played. */
    fun music(c: Context): Music? {
        val a = MusicService.audio?.nowShown()
        val keep = c.getSharedPreferences("widgets", Context.MODE_PRIVATE)
        if (a != null) {
            if (keep.getString("song", null) != a.title || keep.getString("artist", null) != a.artist) keep.edit().putString("song", a.title).putString("artist", a.artist).apply()
            if (artFor != a.art) { artFor = a.art; musicArt(c, a.art) }
            return Music(a.title, a.artist, a.playing, a.live, true, art(c))
        }
        val song = keep.getString("song", null) ?: return null
        return Music(song, keep.getString("artist", null), playing = false, live = false, here = false, art = art(c))
    }
    private fun art(c: Context) = File(dir(c), MUSIC_ART).takeIf { it.exists() }?.let { runCatching { BitmapFactory.decodeFile(it.path) }.getOrNull() }
    /** The song's picture kept for the widget; none for a song without one (a private space's player names none). */
    private fun musicArt(c: Context, url: String?) = scope.launch {
        val f = File(dir(c), MUSIC_ART)
        if (url == null) { f.delete(); launch(Dispatchers.Main) { musicChanged(c) }; return@launch }
        val b = runCatching { (SingletonImageLoader.get(c).execute(ImageRequest.Builder(c).poster(Title("", url, "music", url)).size(Size(256, 256)).allowHardware(false).build()) as? SuccessResult)?.image?.toBitmap() }.getOrNull()
        if (artFor != url) return@launch
        if (b == null) f.delete() else runCatching { File(dir(c), "$MUSIC_ART.part").also { p -> p.outputStream().use { rounded(b, 256, 256, 40f).compress(Bitmap.CompressFormat.PNG, 100, it) }; p.renameTo(f) } }
        launch(Dispatchers.Main) { musicChanged(c) }
    }
    /** A Music widget's button: "toggle", "next" or "previous". False where the player has nothing: the app is opened instead. */
    fun press(what: String): Boolean = MusicService.audio?.widgetPress(what) ?: false

    /** A Continue widget's title, tapped: the app opens on it, playing on (Store.resumeKey). */
    const val RESUME = "com.streamlah.resume"
    /** The Music widget, tapped with nothing in the player: the app opens on Music. */
    const val MUSIC = "com.streamlah.music"
}
