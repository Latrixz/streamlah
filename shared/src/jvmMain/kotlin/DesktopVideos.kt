package com.streamlah

import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.ui.draganddrop.dragData
import kotlinx.coroutines.*
import java.io.File

/** A computer's videos: its Movies (a Mac) or Videos folder, and those the person added ([kept], a line each). */
internal class DesktopVideos(private val p: Platform, private val first: File?, private val kept: File, private val scope: CoroutineScope, private val choose: ((File?) -> Unit) -> Unit) : DeviceFiles {
    override val all get() = false
    override val adds get() = true
    override val bins get() = canBin
    private val canBin by lazy { runCatching { java.awt.Desktop.isDesktopSupported() && java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.MOVE_TO_TRASH) }.getOrDefault(false) }
    private fun added() = runCatching { kept.readLines() }.getOrDefault(emptyList()).filter { it.isNotBlank() }
    private fun keep(l: List<String>) { kept.parentFile?.mkdirs(); kept.writeText(l.distinct().joinToString("\n")) }
    override suspend fun list(): DeviceList = withContext(Dispatchers.IO) {
        val folders = folders()
        DeviceList(folders, folders.filter { it.there }.flatMap { r -> videosAmong(r.id, r.id, p.filesUnder(r.id)) { File(it).toURI().toString() } })
    }
    /** The folders looked in: the computer's own, and those added. */
    fun folders(): List<VideoFolder> {
        val system = first?.takeIf { it.isDirectory }
        // One inside another is shown in it already.
        val own = added().filter { a -> a != system?.path && (system == null || !File(a).startsWith(system)) }
        val roots = listOfNotNull(system?.path) + own.filter { a -> own.none { b -> b != a && File(a).startsWith(File(b)) } }
        return roots.map { r -> File(r).let { f -> VideoFolder(r, f.name.ifEmpty { r }, f.isDirectory, own = r != system?.path) } }
    }
    private fun add(f: File): String { keep(added() + f.path); return f.path }
    override fun addFolder(onAdded: (String?) -> Unit) = choose { f -> scope.launch { onAdded(f?.takeIf { it.isDirectory }?.let(::add)) } }
    override suspend fun addPaths(paths: List<String>): String? = withContext(Dispatchers.IO) { paths.map(::File).filter { it.isDirectory }.map(::add).firstOrNull() }
    override suspend fun forgetFolder(id: String) = withContext(Dispatchers.IO) { keep(added() - id) }
    override suspend fun peek(v: DeviceVideo, picture: String) = withContext(Dispatchers.IO) { peekWith(p, JvmMpv.make(), v.path, picture) }
    override suspend fun delete(v: DeviceVideo) = withContext(Dispatchers.IO) { val f = File(v.path); if (canBin) runCatching { java.awt.Desktop.getDesktop().moveToTrash(f) }.getOrDefault(false) else f.delete() }
    override suspend fun subtitles(v: DeviceVideo) = withContext(Dispatchers.IO) { subtitlesBeside(v.path, File(v.path).parentFile?.listFiles().orEmpty().map { it.path }) { File(it).toURI().toString() } }
}

/** Folders dropped on a page from Finder or Explorer. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@androidx.compose.runtime.Composable
internal fun foldersDropped(any: Boolean = false, onDrop: (List<String>) -> Unit): androidx.compose.ui.Modifier {
    val told = androidx.compose.runtime.rememberUpdatedState(onDrop)
    val target = androidx.compose.runtime.remember { object : androidx.compose.ui.draganddrop.DragAndDropTarget {
        override fun onDrop(event: androidx.compose.ui.draganddrop.DragAndDropEvent): Boolean {
            val files = (event.dragData() as? androidx.compose.ui.draganddrop.DragData.FilesList)?.readFiles().orEmpty()
            val dirs = files.mapNotNull { runCatching { File(java.net.URI(it)) }.getOrNull() }.filter { any || it.isDirectory }.map { it.path }
            if (dirs.isEmpty()) return false
            told.value(dirs); return true
        }
    } }
    return androidx.compose.ui.Modifier.dragAndDropTarget({ it.dragData() is androidx.compose.ui.draganddrop.DragData.FilesList }, target)
}

/** The files under [root], [closed] not opened: only its name is seen. */
internal fun filesOf(root: File, closed: File? = null): List<FoundFile> =
    root.walkTopDown().maxDepth(6).onEnter { it != closed }.onFail { _, _ -> }.filter { it.isFile }.map { FoundFile(it.path, it.length(), it.lastModified()) }.toList()

/**
 * A computer's music: its Music folder, and those the person added. [closed]: Apple Music's own folder, which a Mac asks about
 * as soon as it is opened, and again after each update of Streamlah: opened only when the person looks for music themselves.
 */
internal class DesktopSongs(private val p: Platform, private val first: File, private val on: DesktopVideos, private val closed: File? = null) : SongFiles {
    override val all get() = false
    override val adds get() = true
    override fun addFolder(onAdded: (String?) -> Unit) = on.addFolder(onAdded)
    // Songs dropped by themselves: those alone, not all that is in their folder.
    private suspend fun single() = p.read(SINGLE)?.lines().orEmpty().filter { it.isNotBlank() }
    override suspend fun addPaths(paths: List<String>): String? {
        val alone = withContext(Dispatchers.IO) { paths.filter { File(it).isFile && it.substringAfterLast('.', "").lowercase() in songEnds } }
        if (alone.isNotEmpty()) p.write(SINGLE, (single() + alone).distinct().joinToString("\n"))
        return on.addPaths(paths) ?: alone.firstOrNull()
    }
    override suspend fun forgetFolder(id: String) = on.forgetFolder(id)
    override suspend fun list() = look(null)
    override suspend fun quietly() = look(closed)
    private suspend fun look(closed: File?) = withContext(Dispatchers.IO) {
        val f = on.folders(); val under = f.filter { it.there }.flatMap { r -> songsAmong(r.id, r.id, filesOf(File(r.id), closed)) }
        val had = under.mapTo(HashSet()) { it.path }
        SongsThere(f, under + single().map(::File).filter { it.isFile && it.path !in had }.map { SongFound(it.path, it.path, SINGLE, it.length(), it.lastModified()) }, listOfNotNull(closed?.path))
    }
    private companion object { const val SINGLE = "own-songs-single.txt" }
}
