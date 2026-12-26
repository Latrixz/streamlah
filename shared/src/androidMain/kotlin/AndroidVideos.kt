package com.streamlah

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.storage.StorageManager
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.*
import java.io.File

/** The videos the phone or TV knows of, a USB drive's too (the system's own list of media), once it is allowed. */
internal class AndroidVideos(private val context: Context, private val activity: () -> ComponentActivity?, private val asked: () -> Boolean, private val ask: suspend () -> Boolean, private val allFiles: () -> Boolean) : DeviceFiles {
    override val all get() = true
    override val asks get() = asked()
    override suspend fun allow() = ask()
    override fun openSettings(): Boolean = runCatching {
        context.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    }.getOrDefault(false)

    /** The drives here: where each is, and what the system calls it. */
    private fun drives(): Map<String, String> = (context.getSystemService(Context.STORAGE_SERVICE) as StorageManager).let { m ->
        val main = android.os.Environment.getExternalStorageDirectory().path
        context.getExternalFilesDirs(null).filterNotNull().map { it.path.substringBefore("/Android/") }.distinct().associateWith { root ->
            if (root == main) if (android.os.Build.VERSION.SDK_INT >= 24) runCatching { m.primaryStorageVolume.getDescription(context) }.getOrNull() ?: Build.MODEL else Build.MODEL
            else (if (Build.VERSION.SDK_INT >= 24) runCatching { m.getStorageVolume(File(root))?.getDescription(context) }.getOrNull() else null) ?: File(root).name
        }
    }

    @Suppress("DEPRECATION")
    override suspend fun list(): DeviceList = withContext(Dispatchers.IO) {
        if (asks) return@withContext DeviceList(emptyList(), emptyList())
        val drives = drives(); val folders = LinkedHashMap<String, VideoFolder>(); val videos = ArrayList<DeviceVideo>()
        val hidden = HashMap<String, Boolean>()
        val on = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val what = arrayOf(MediaStore.Video.Media._ID, MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.Video.VideoColumns.DURATION)
        context.contentResolver.query(on, what, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val path = c.getString(1) ?: continue; val dir = path.substringBeforeLast('/', ""); if (dir.isEmpty()) continue
                // A folder the person or another app keeps out of galleries.
                if (hidden.getOrPut(dir) { dir.split('/').any { it.startsWith('.') } }) continue
                val size = c.getLong(2); if (size <= 0) continue
                folders.getOrPut(dir) { VideoFolder(dir, drives[dir] ?: dir.substringAfterLast('/')) }
                videos += DeviceVideo(path, ContentUris.withAppendedId(on, c.getLong(0)).toString(), path, dir, path.substringAfterLast('/'), size, c.getLong(3) * 1000, c.getLong(4))
            }
        }
        DeviceList(folders.values.toList(), videos)
    }

    override suspend fun peek(v: DeviceVideo, picture: String): Long? = withContext(Dispatchers.IO) {
        val uri = Uri.parse(v.url)
        var ms = v.durationMs
        var shot: Bitmap? = if (Build.VERSION.SDK_INT >= 29) runCatching { context.contentResolver.loadThumbnail(uri, android.util.Size(480, 480), null) }.getOrNull() else null
        if (shot == null || ms <= 0) {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(context, uri)
                if (ms <= 0) ms = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
                if (shot == null) shot = r.getFrameAtTime(ms * 100, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { b ->
                    if (b.width <= 480) b else Bitmap.createScaledBitmap(b, 480, (b.height * 480L / b.width).toInt().coerceAtLeast(1), true)
                }
            } catch (_: Throwable) { } finally { runCatching { r.release() } }
        }
        val b = shot ?: return@withContext null
        val f = File(picture); f.parentFile?.mkdirs()
        runCatching { f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 82, it) } }.getOrNull() ?: return@withContext null
        ms
    }

    override suspend fun delete(v: DeviceVideo): Boolean = withContext(Dispatchers.IO) {
        val uri = Uri.parse(v.url)
        fun gone() = !File(v.path).exists()
        if (Build.VERSION.SDK_INT < 29 && context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            if (answered(ActivityResultContracts.RequestPermission(), Manifest.permission.WRITE_EXTERNAL_STORAGE) != true) return@withContext false
        }
        // The app's own, one it may write, or every file with All files access: at once. A drive's file by its path, where the system lets it.
        if (Build.VERSION.SDK_INT < 30 || allFiles()) {
            val sender = try { context.contentResolver.delete(uri, null, null); null } catch (e: SecurityException) {
                if (Build.VERSION.SDK_INT >= 29) (e as? android.app.RecoverableSecurityException)?.userAction?.actionIntent?.intentSender else null
            } catch (_: Throwable) { null }
            if (sender != null && allowed(sender)) runCatching { context.contentResolver.delete(uri, null, null) }
            if (!gone()) runCatching { File(v.path).delete() }
            return@withContext gone()
        }
        // Another app's file: the system asks the person itself, and takes it away.
        val sender = runCatching { MediaStore.createDeleteRequest(context.contentResolver, listOf(uri)).intentSender }.getOrNull() ?: return@withContext false
        allowed(sender)
    }
    private suspend fun allowed(sender: android.content.IntentSender) = answered(ActivityResultContracts.StartIntentSenderForResult(), IntentSenderRequest.Builder(sender).build())?.resultCode == android.app.Activity.RESULT_OK
    /** What the system's own question was answered; null where it can't be asked. */
    private suspend fun <I, O> answered(contract: androidx.activity.result.contract.ActivityResultContract<I, O>, input: I): O? = withContext(Dispatchers.Main) {
        val a = activity() ?: return@withContext null
        val answer = CompletableDeferred<O>()
        val l = a.activityResultRegistry.register("device-video${System.nanoTime()}", contract) { answer.complete(it) }
        try { l.launch(input); withTimeoutOrNull(120_000) { answer.await() } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } finally { l.unregister() }
    }

    // Android shows an app other files than media only with All files access (from Android 11 on); without it none are found, and those inside the video are.
    override suspend fun subtitles(v: DeviceVideo): List<Subtitle> = withContext(Dispatchers.IO) {
        subtitlesBeside(v.path, File(v.dir).listFiles().orEmpty().map { it.path }) { Uri.fromFile(File(it)).toString() }
    }
}
