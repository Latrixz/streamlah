package com.streamlah

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import java.io.File

/**
 * What the Logs page can't have from Android's log, which starts again with each run: an error nothing caught, kept in a file
 * of the app's own (its last [KEPT]), and Android's own word on how the app's last runs ended (from Android 11: crashed,
 * stopped answering, ended for memory, with what it kept of a native crash or a freeze). Kept on the device; saved only when asked.
 */
object AndroidCrashes {
    private const val KEPT = 3
    @Volatile private var dir: File? = null

    /** Once in the process. */
    @Synchronized fun watch(context: Context, version: String) {
        if (dir != null) return
        val d = File(context.filesDir, "crashes").apply { mkdirs() }
        dir = d
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                File(d, "crash-${System.currentTimeMillis()}.txt").writeText(
                    "${java.time.LocalDateTime.now().withNano(0)} StreamLah $version on Android ${Build.VERSION.RELEASE} (${Build.MANUFACTURER} ${Build.MODEL}): not caught, in ${t.name}\n${e.stackTraceToString().take(16_000)}\n")
                d.listFiles().orEmpty().sortedBy { it.name }.dropLast(KEPT).forEach { it.delete() }
            }
            before?.uncaughtException(t, e)
        }
    }

    /** What was done with extensions lately (its last 40), in a file, as a crash ends the run that knew it. */
    private val lately = ArrayDeque<String>()
    @Synchronized fun note(text: String) {
        val d = dir ?: return
        val line = "${java.time.LocalDateTime.now().withNano(0)} extension: ${text.take(600)}"
        android.util.Log.i("StreamLah", line)
        if (lately.isEmpty()) runCatching { File(d.parentFile, "lately.txt").takeIf { it.isFile }?.readLines()?.takeLast(LATELY)?.let(lately::addAll) }
        lately.addLast(line); while (lately.size > LATELY) lately.removeFirst()
        runCatching { File(d.parentFile, "lately.txt").writeText(lately.joinToString("\n")) }
    }
    fun lately(): List<String> = dir?.let { runCatching { File(it.parentFile, "lately.txt").takeIf { f -> f.isFile }?.readLines() }.getOrNull() }.orEmpty()
    private const val LATELY = 40

    /** The kept crashes, oldest first. */
    fun kept(): List<String> = dir?.listFiles().orEmpty().sortedBy { it.name }.flatMap { f -> listOf("—— ${f.name}") + runCatching { f.readLines() }.getOrDefault(emptyList()) }

    /** How the last runs ended, as Android says, oldest first; with [full], what it kept of a native crash or a freeze. */
    fun endings(context: Context, full: Boolean): List<String> {
        if (Build.VERSION.SDK_INT < 30) return emptyList()
        val m = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return runCatching { m.getHistoricalProcessExitReasons(context.packageName, 0, 5) }.getOrDefault(emptyList()).reversed().flatMap { x ->
            val head = "${java.time.Instant.ofEpochMilli(x.timestamp)} ended (${x.processName}): ${reason(x.reason)}${x.description?.let { " — $it" }.orEmpty()}, ${x.pss shr 10} MB"
            val trace = if (full && x.reason in listOf(5 /* CRASH_NATIVE */, 6 /* ANR */)) runCatching { x.traceInputStream?.bufferedReader()?.useLines { it.take(300).toList() } }.getOrNull().orEmpty() else emptyList()
            listOf(head) + trace
        }
    }
    private fun reason(r: Int) = when (r) {
        1 -> "exited itself"; 2 -> "a signal"; 3 -> "low memory"; 4 -> "crash"; 5 -> "native crash"; 6 -> "not answering"; 7 -> "failed to start"
        8 -> "dependency died"; 9 -> "too much memory or work"; 10 -> "the person stopped it"; 11 -> "the person asked"; 12 -> "the system"; 13 -> "other"; 14 -> "frozen"; 15 -> "package changed"
        else -> "unknown ($r)"
    }
}
