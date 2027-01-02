package com.streamlah

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.*

/**
 * The songs the phone or TV knows of: Android keeps a list of all audio on it with its names and lengths, so no file is opened to
 * find them, and ten thousand are read in a moment. Their files are played by their paths, as Android lets an app that may see music.
 */
internal class AndroidSongs(private val context: Context, private val activity: () -> ComponentActivity?, private val permission: () -> String) : SongFiles {
    override val all get() = true
    override val asks get() = context.checkSelfPermission(permission()) != PackageManager.PERMISSION_GRANTED
    override suspend fun allow(): Boolean = withContext(Dispatchers.Main) {
        if (!asks) return@withContext true
        val a = activity() ?: return@withContext false
        val answer = CompletableDeferred<Boolean>()
        val l = a.activityResultRegistry.register("find-music${System.nanoTime()}", ActivityResultContracts.RequestPermission()) { answer.complete(it) }
        try { l.launch(permission()); withTimeoutOrNull(120_000) { answer.await() } ?: false } catch (e: CancellationException) { throw e } catch (_: Throwable) { false } finally { l.unregister() }
    }
    override fun openSettings(): Boolean = runCatching {
        context.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    }.getOrDefault(false)

    @Suppress("DEPRECATION")
    override suspend fun list(): SongsThere = withContext(Dispatchers.IO) {
        if (asks) return@withContext SongsThere(emptyList(), emptyList())
        val folders = LinkedHashMap<String, VideoFolder>(); val files = ArrayList<SongFound>()
        val m = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val what = arrayOf(MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.Audio.AudioColumns.DURATION, MediaStore.MediaColumns.TITLE,
            MediaStore.Audio.AudioColumns.ARTIST, MediaStore.Audio.AudioColumns.ALBUM, MediaStore.Audio.AudioColumns.IS_MUSIC)
        context.contentResolver.query(m, what, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val path = c.getString(0) ?: continue; val dir = path.substringBeforeLast('/', ""); val size = c.getLong(1)
                if (dir.isEmpty() || size <= 0 || path.substringAfterLast('.', "").lowercase() !in songEnds || dir.split('/').any { it.startsWith('.') }) continue
                folders.getOrPut(dir) { VideoFolder(dir, dir.substringAfterLast('/')) }
                val file = path.substringAfterLast('/').substringBeforeLast('.')
                fun word(i: Int) = c.getString(i)?.trim()?.takeIf { it.isNotEmpty() && it != MediaStore.UNKNOWN_STRING }
                // Android doesn't say whether a file has a picture: it may (0), and is looked into when shown.
                // Without a tag of its own Android calls a song by its file, and its album by its folder.
                val title = word(4)?.takeIf { it != file }
                files += SongFound(path, path, dir, size, c.getLong(2) * 1000, AudioTags(title, word(5), word(6)?.takeIf { it != dir.substringAfterLast('/') }, c.getLong(3), 0), noise = c.getInt(7) == 0)
            }
        }
        SongsThere(folders.values.toList(), files)
    }
}

/** What is known of a song another app handed over: its tags, its picture, and its own path where the app may read it. */
internal fun openedSong(context: Context, uri: Uri): HandedSong {
    val link = uri.toString(); val web = uri.scheme?.lowercase().let { it == "http" || it == "https" }
    if (web) return HandedSong(link, null, nameOfAddress(link), 0, AudioTags(), null)
    var name: String? = null; var size = 0L
    if (uri.scheme == "content") runCatching { context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE), null, null, null)?.use { if (it.moveToFirst()) { name = it.getString(0); size = it.getLong(1) } } }
    // Android's own list of songs says where the file is: the same place Find my music knows it by.
    @Suppress("DEPRECATION")
    val file = (if (uri.scheme == "file") uri.path else runCatching { context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull())
        ?.let { java.io.File(it) }?.takeIf { it.isFile && it.canRead() }
    val r = android.media.MediaMetadataRetriever()
    var tags = AudioTags(); var art: ByteArray? = null
    try {
        r.setDataSource(context, uri)
        fun word(k: Int) = r.extractMetadata(k)?.trim()?.takeIf { it.isNotEmpty() && it != MediaStore.UNKNOWN_STRING }
        art = r.embeddedPicture
        tags = AudioTags(word(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE), word(android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST), word(android.media.MediaMetadataRetriever.METADATA_KEY_ALBUM),
            word(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0)
    } catch (_: Exception) {} finally { runCatching { r.release() } }
    return HandedSong(file?.path ?: link, file?.path, file?.name ?: name ?: uri.lastPathSegment.orEmpty(), file?.length() ?: size, tags, art)
}
