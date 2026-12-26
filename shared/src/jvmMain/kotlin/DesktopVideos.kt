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
        val system = first?.takeIf { it.isDirectory }
        // One inside another is shown in it already.
        val own = added().filter { a -> a != system?.path && (system == null || !File(a).startsWith(system)) }
        val roots = listOfNotNull(system?.path) + own.filter { a -> own.none { b -> b != a && File(a).startsWith(File(b)) } }
        val folders = roots.map { r -> File(r).let { f -> VideoFolder(r, f.name.ifEmpty { r }, f.isDirectory, own = r != system?.path) } }
        DeviceList(folders, folders.filter { it.there }.flatMap { r -> videosAmong(r.id, r.id, p.filesUnder(r.id)) { File(it).toURI().toString() } })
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
internal fun foldersDropped(onDrop: (List<String>) -> Unit): androidx.compose.ui.Modifier {
    val told = androidx.compose.runtime.rememberUpdatedState(onDrop)
    val target = androidx.compose.runtime.remember { object : androidx.compose.ui.draganddrop.DragAndDropTarget {
        override fun onDrop(event: androidx.compose.ui.draganddrop.DragAndDropEvent): Boolean {
            val files = (event.dragData() as? androidx.compose.ui.draganddrop.DragData.FilesList)?.readFiles().orEmpty()
            val dirs = files.mapNotNull { runCatching { File(java.net.URI(it)) }.getOrNull() }.filter { it.isDirectory }.map { it.path }
            if (dirs.isEmpty()) return false
            told.value(dirs); return true
        }
    } }
    return androidx.compose.ui.Modifier.dragAndDropTarget({ it.dragData() is androidx.compose.ui.draganddrop.DragData.FilesList }, target)
}
