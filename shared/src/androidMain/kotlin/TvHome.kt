package com.streamlah

import android.app.Activity
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.tv.TvContract
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID

/**
 * A television's own home screen (Android TV's, from Android 8), through the system's TV provider: Keep watching in its Watch Next
 * row, and a channel for each of Streamlah's other rows. Only what changed is written, as each write is drawn again there; what the
 * person took away there stays away (a title of Keep watching until it is watched again). Its pictures are files of ours, fetched the
 * app's own way, as the home screen can't send a source's headers ([TvPictures]).
 */
object TvHome {
    private const val TAG = "StreamLah"
    /** Whether this TV has such a home screen. Fire TV's takes none of these. */
    fun there(c: Context) = Build.VERSION.SDK_INT >= 26 && !c.packageManager.hasSystemFeature("amazon.hardware.fire_tv") && runCatching { c.packageManager.resolveContentProvider("android.media.tv", 0) != null }.getOrDefault(false)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private class Asked(val c: Context, val shelf: TvShelf, val front: () -> Activity?)
    private val asked = MutableStateFlow<Asked?>(null)
    private var following = false

    /** The home screen made as [shelf] has it, the newest asked for alone. [front]: the app's window, for the TV's own question whether a new row may be added. */
    @Synchronized fun keep(c: Context, shelf: TvShelf, front: () -> Activity?) {
        if (Build.VERSION.SDK_INT < 26) return
        asked.value = Asked(c.applicationContext, shelf, front)
        if (!following) { following = true; scope.launch { asked.filterNotNull().collectLatest { a ->
            try { if (Build.VERSION.SDK_INT >= 26) write(a) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { android.util.Log.w(TAG, "TV home: $e") }
        } } }
    }

    @RequiresApi(26) private suspend fun write(a: Asked) {
        val c = a.c; val used = HashSet<String>()
        watchNext(c, a.shelf.rows[TvRow.Watching].orEmpty(), used)
        val channels = channels(c)
        for (row in TvRow.entries) if (row != TvRow.Watching) {
            val cards = a.shelf.rows[row]; val had = channels[row.name]
            if (cards == null) { if (had != null) c.contentResolver.delete(TvContract.buildChannelUri(had), null, null); continue }
            val id = channel(c, row, a.shelf.names[row] ?: row.word, had) ?: continue
            if (had == null) offer(c, id, a.front)
            programs(c, id, row, cards, used)
        }
        // Pictures no longer shown go.
        TvPictures.folder(c).listFiles()?.forEach { if (it.name !in used) it.delete() }
    }

    // Keep watching: Watch Next.

    private class Had(val id: Long, val away: Boolean, val at: Long)
    @RequiresApi(26) private suspend fun watchNext(c: Context, cards: List<TvCard>, used: MutableSet<String>) {
        val table = TvContract.WatchNextPrograms.CONTENT_URI
        val had = had(c, table, TvContract.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS)
        val keys = cards.mapTo(HashSet()) { it.title.key }
        for ((key, h) in had) if (key !in keys) gone(c, ContentUris.withAppendedId(table, h.id), "w|$key")
        for (card in cards) {
            val key = card.title.key; var h = had[key]
            if (h != null && h.away) {
                // Taken away there by the person: back only once it is watched again.
                if (card.at <= h.at) continue
                gone(c, ContentUris.withAppendedId(table, h.id), "w|$key"); h = null
            }
            val wide = card.wide?.let { picture(c, card.title, it, true) }
            val pic = wide ?: picture(c, card.title, card.poster, false) ?: continue
            used += pic.lastPathSegment.orEmpty()
            val v = program(c, card, pic, wide != null, HomeWidgets.RESUME).apply {
                put(TvContract.WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE, if (card.next) TvContract.WatchNextPrograms.WATCH_NEXT_TYPE_NEXT else TvContract.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE)
                put(TvContract.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS, card.at)
                if (!card.next) {
                    put(TvContract.WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS, card.positionMs.toInt())
                    put(TvContract.WatchNextPrograms.COLUMN_DURATION_MILLIS, card.durationMs.toInt())
                }
            }
            put(c, table, h?.id, "w|$key", v)
        }
    }

    // Streamlah's own rows: a channel each.

    /** Our channels there, by row. */
    @RequiresApi(26) private fun channels(c: Context): Map<String, Long> {
        val out = HashMap<String, Long>()
        c.contentResolver.query(TvContract.Channels.CONTENT_URI, arrayOf(TvContract.Channels._ID, TvContract.Channels.COLUMN_INTERNAL_PROVIDER_ID), null, null, null)?.use { q ->
            while (q.moveToNext()) q.getString(1)?.let { out[it] = q.getLong(0) } }
        return out
    }
    @RequiresApi(26) private fun channel(c: Context, row: TvRow, name: String, had: Long?): Long? {
        val v = ContentValues().apply {
            put(TvContract.Channels.COLUMN_TYPE, TvContract.Channels.TYPE_PREVIEW)
            put(TvContract.Channels.COLUMN_DISPLAY_NAME, "${c.applicationInfo.loadLabel(c.packageManager)}: $name")
            put(TvContract.Channels.COLUMN_INTERNAL_PROVIDER_ID, row.name)
            put(TvContract.Channels.COLUMN_APP_LINK_INTENT_URI, opening(c).toUri(Intent.URI_INTENT_SCHEME))
        }
        val uri = put(c, TvContract.Channels.CONTENT_URI, had, "c|${row.name}", v) ?: return null
        val id = ContentUris.parseId(uri)
        if (had == null) runCatching {
            val size = (80 * c.resources.displayMetrics.density).toInt()
            val icon = c.packageManager.getApplicationIcon(c.packageName); val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            icon.setBounds(0, 0, size, size); icon.draw(Canvas(b))
            c.contentResolver.openOutputStream(TvContract.buildChannelLogoUri(id))?.use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        return id
    }
    /** A new row shown there: an app's first is without a word; for the others the TV asks the person, where it has such a question. */
    @RequiresApi(26) private suspend fun offer(c: Context, id: Long, front: () -> Activity?) {
        runCatching { TvContract.requestChannelBrowsable(c, id) }
        delay(1_000)
        val shown = runCatching { c.contentResolver.query(TvContract.buildChannelUri(id), arrayOf(TvContract.Channels.COLUMN_BROWSABLE), null, null, null)?.use { it.moveToFirst() && it.getInt(0) == 1 } }.getOrNull() ?: false
        if (!shown) withContext(Dispatchers.Main) { runCatching { front()?.startActivityForResult(Intent(TvContract.ACTION_REQUEST_CHANNEL_BROWSABLE).putExtra(TvContract.EXTRA_CHANNEL_ID, id), 0) } }
    }
    @RequiresApi(26) private suspend fun programs(c: Context, channel: Long, row: TvRow, cards: List<TvCard>, used: MutableSet<String>) {
        val table = TvContract.PreviewPrograms.CONTENT_URI
        val had = had(c, TvContract.buildPreviewProgramsUriForChannel(channel), null); val keys = cards.mapTo(HashSet()) { it.title.key }
        for ((key, h) in had) if (key !in keys) gone(c, ContentUris.withAppendedId(table, h.id), "${row.name}|$key")
        for ((i, card) in cards.withIndex()) {
            val h = had[card.title.key]; if (h != null && h.away) continue
            val pic = picture(c, card.title, card.poster, false) ?: continue
            used += pic.lastPathSegment.orEmpty()
            put(c, table, h?.id, "${row.name}|${card.title.key}", program(c, card, pic, false, OPEN).apply {
                put(TvContract.PreviewPrograms.COLUMN_CHANNEL_ID, channel)
                // The heaviest comes first.
                put(TvContract.PreviewPrograms.COLUMN_WEIGHT, cards.size - i)
            })
        }
    }

    // Both.

    /** Ours in [table], by title's key. */
    @RequiresApi(26) private fun had(c: Context, table: Uri, at: String?): Map<String, Had> {
        val out = HashMap<String, Had>()
        c.contentResolver.query(table, listOfNotNull(TvContract.PreviewPrograms._ID, TvContract.PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID, TvContract.PreviewPrograms.COLUMN_BROWSABLE, at).toTypedArray(), null, null, null)?.use { q ->
            while (q.moveToNext()) q.getString(1)?.let { out[it] = Had(q.getLong(0), q.getInt(2) == 0, if (at == null) 0 else q.getLong(3)) } }
        return out
    }
    @RequiresApi(26) private fun program(c: Context, card: TvCard, pic: Uri, wide: Boolean, extra: String) = ContentValues().apply {
        val t = card.title
        put(TvContract.PreviewPrograms.COLUMN_TYPE, if (t.isFilm) TvContract.PreviewPrograms.TYPE_MOVIE else if (card.number != null) TvContract.PreviewPrograms.TYPE_TV_EPISODE else TvContract.PreviewPrograms.TYPE_TV_SERIES)
        put(TvContract.PreviewPrograms.COLUMN_TITLE, t.name)
        if (!t.isFilm && card.number != null) {
            put(TvContract.PreviewPrograms.COLUMN_SEASON_DISPLAY_NUMBER, (card.season ?: 1).toString()); put(TvContract.PreviewPrograms.COLUMN_EPISODE_DISPLAY_NUMBER, card.number.toString())
            card.line?.let { put(TvContract.PreviewPrograms.COLUMN_EPISODE_TITLE, it) }
        } else card.line?.let { put(TvContract.PreviewPrograms.COLUMN_SHORT_DESCRIPTION, it) }
        t.year?.let { put(TvContract.PreviewPrograms.COLUMN_RELEASE_DATE, it.toString()) }
        put(TvContract.PreviewPrograms.COLUMN_POSTER_ART_URI, pic.toString())
        put(TvContract.PreviewPrograms.COLUMN_POSTER_ART_ASPECT_RATIO, if (wide) TvContract.PreviewPrograms.ASPECT_RATIO_16_9 else TvContract.PreviewPrograms.ASPECT_RATIO_2_3)
        put(TvContract.PreviewPrograms.COLUMN_INTENT_URI, opening(c).putExtra(extra, t.key).toUri(Intent.URI_INTENT_SCHEME))
        put(TvContract.PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID, t.key)
    }
    /** What a title pressed there, or a notification's, says to HomeActivity: its page. */
    const val OPEN = "com.streamlah.open"
    private fun opening(c: Context) = Intent(Intent.ACTION_MAIN).setComponent(ComponentName(c.packageName, "com.streamlah.app.HomeActivity")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    /** What each row there was last written with: one that says the same isn't written again. */
    private fun said(c: Context) = c.getSharedPreferences("tv-home", Context.MODE_PRIVATE)
    private fun put(c: Context, table: Uri, id: Long?, key: String, v: ContentValues): Uri? {
        val text = v.keySet().sorted().joinToString("\n") { "$it=${v.get(it)}" }.let(::md5)
        if (id != null) {
            val uri = ContentUris.withAppendedId(table, id)
            if (said(c).getString(key, null) != text) { c.contentResolver.update(uri, v, null, null); said(c).edit().putString(key, text).apply() }
            return uri
        }
        return c.contentResolver.insert(table, v)?.also { said(c).edit().putString(key, text).apply() }
    }
    private fun gone(c: Context, uri: Uri, key: String) { c.contentResolver.delete(uri, null, null); said(c).edit().remove(key).apply() }

    /** [url]'s picture as the home screen may read it, fetched once; null where it can't be had. */
    private suspend fun picture(c: Context, t: Title, url: String?, wide: Boolean): Uri? {
        if (url == null) return null
        val name = TvPictures.name(c, (if (wide) "w|" else "p|") + url); val f = File(TvPictures.folder(c), name)
        if (!f.exists()) {
            val b = HomeWidgets.fetch(c, t, url, if (wide) 640 else 300, if (wide) 360 else 450, 0f) ?: return null
            val part = File(f.path + ".part")
            part.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            if (!part.renameTo(f)) return null
        }
        return Uri.parse("content://${c.packageName}.tvhome/$name")
    }
}

/**
 * The pictures of [TvHome]'s rows, for the TV's home screen alone to know of: read by a name no other app can guess (it has a word
 * of this install's in it), and nothing else of the app's.
 */
class TvPictures : ContentProvider() {
    override fun onCreate() = true
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val c = context ?: throw FileNotFoundException(); val name = uri.lastPathSegment.orEmpty()
        if (mode != "r" || !NAME.matches(name)) throw FileNotFoundException()
        return ParcelFileDescriptor.open(File(folder(c), name), ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun getType(uri: Uri) = "image/jpeg"
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        private val NAME = Regex("[0-9a-f]{32}\\.jpg")
        fun folder(c: Context) = File(c.filesDir, "tv-home").apply { mkdirs() }
        fun name(c: Context, what: String): String {
            val p = c.getSharedPreferences("tv-home", Context.MODE_PRIVATE)
            val own = p.getString("own", null) ?: UUID.randomUUID().toString().also { p.edit().putString("own", it).apply() }
            return md5("$own|$what") + ".jpg"
        }
    }
}
