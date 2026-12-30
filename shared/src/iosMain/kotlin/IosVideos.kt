@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
package com.streamlah

import kotlinx.cinterop.*
import kotlinx.coroutines.*
import kotlinx.coroutines.IO
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import platform.Foundation.*
import platform.UIKit.*
import platform.darwin.NSObject

/** A folder the person let the app into: where it was, its name, and iOS's bookmark of it, by which it may be opened again. */
@Serializable internal data class IosFolder(val id: String, val name: String, val mark: String)

/** An iPhone's videos: in the folders of Files the person added, as iOS shows an app nothing else. */
internal class IosVideos(private val p: IosPlatform, private val kept: String, private val scope: CoroutineScope) : DeviceFiles {
    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    override val all get() = false
    override val adds get() = true
    private suspend fun added(): List<IosFolder> = runCatching { json.decodeFromString<List<IosFolder>>(p.readBytes(kept)!!.decodeToString()) }.getOrDefault(emptyList())
    private suspend fun keep(l: List<IosFolder>) = p.writeBytes(kept, json.encodeToString(l.distinctBy { it.id }).encodeToByteArray())
    /** The folders let in while the app is open: iOS lets in by the address the bookmark gave. */
    private val open = HashMap<String, NSURL>()

    private suspend fun into(f: IosFolder): NSURL? {
        open[f.id]?.takeIf { it.checkResourceIsReachableAndReturnError(null) }?.let { return it }
        val data = NSData.create(base64EncodedString = f.mark, options = 0u) ?: return null
        var old = false
        val u = memScoped { val stale = alloc<BooleanVar>(); NSURL.URLByResolvingBookmarkData(data, 0u, null, stale.ptr, null).also { old = stale.value } } ?: return null
        u.startAccessingSecurityScopedResource()
        if (!u.checkResourceIsReachableAndReturnError(null)) { u.stopAccessingSecurityScopedResource(); return null }
        // Moved or renamed since: a new bookmark, under the id it has.
        if (old) markOf(u)?.let { m -> keep(added().map { if (it.id == f.id) it.copy(name = u.lastPathComponent ?: it.name, mark = m) else it }) }
        open[f.id] = u
        return u
    }
    private fun markOf(u: NSURL) = u.bookmarkDataWithOptions(0u, null, null, null)?.base64EncodedStringWithOptions(0u)

    override suspend fun list(): DeviceList = withContext(Dispatchers.IO) {
        val videos = ArrayList<DeviceVideo>()
        val folders = added().map { f ->
            val u = into(f); val root = u?.path
            // Known by the folder's own id: iOS may give it another path after an update or a restart.
            if (root != null) videos += videosAmong(f.id, root, p.filesUnder(root)) { NSURL.fileURLWithPath(it).absoluteString.orEmpty() }
            VideoFolder(f.id, f.name, root != null, own = true)
        }
        DeviceList(folders, videos)
    }

    /** The folders let in, each with where it is now; null where it can't be opened. */
    suspend fun folders(): List<Pair<VideoFolder, String?>> = added().map { f -> val root = into(f)?.path; VideoFolder(f.id, f.name, root != null, own = true) to root }

    private var picking: NSObject? = null
    override fun addFolder(onAdded: (String?) -> Unit) {
        val from = topController() ?: return onAdded(null)
        val told = object : NSObject(), UIDocumentPickerDelegateProtocol {
            override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
                picking = null
                val u = didPickDocumentsAtURLs.firstOrNull() as? NSURL ?: return
                scope.launch { onAdded(withContext(Dispatchers.IO) { add(u) }) }
            }
            override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) { picking = null; onAdded(null) }
        }
        picking = told
        from.presentViewController(UIDocumentPickerViewController(forOpeningContentTypes = listOf(platform.UniformTypeIdentifiers.UTTypeFolder)).apply { delegate = told }, true, null)
    }
    private suspend fun add(u: NSURL): String? {
        u.startAccessingSecurityScopedResource()
        val path = u.path ?: return null; val mark = markOf(u) ?: return null
        // The same folder again: the one it is, whatever its path was then.
        val same = added().firstOrNull { it.id == path || open[it.id]?.path == path }
        val f = IosFolder(same?.id ?: path, u.lastPathComponent ?: path.substringAfterLast('/'), mark)
        keep(added().filter { it.id != f.id } + f); open[f.id] = u
        return f.id
    }
    override suspend fun forgetFolder(id: String) = withContext(Dispatchers.IO) { keep(added().filter { it.id != id }); open.remove(id)?.stopAccessingSecurityScopedResource(); Unit }
    override suspend fun peek(v: DeviceVideo, picture: String) = withContext(Dispatchers.IO) { peekWith(p, IosMpv.make(shown = false), v.path, picture) }
    override suspend fun delete(v: DeviceVideo) = withContext(Dispatchers.IO) { NSFileManager.defaultManager.removeItemAtPath(v.path, null) }
    override suspend fun subtitles(v: DeviceVideo) = withContext(Dispatchers.IO) {
        val dir = v.path.substringBeforeLast('/')
        subtitlesBeside(v.path, NSFileManager.defaultManager.contentsOfDirectoryAtPath(dir, null).orEmpty().map { "$dir/$it" }) { NSURL.fileURLWithPath(it).absoluteString.orEmpty() }
    }
}
