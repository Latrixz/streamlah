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
    /**
     * A start that was never seen through: marked as the app's screen opens ([opening]) and cleared once it has been up a while
     * ([settled]) or is left ([left]), so a mark found at the next start is a run that ended on its way up, a crash of Java's or
     * of the system's (a native crash, or killed): what [StartTrouble] shows, with [report]. On a TV that closes at once there is
     * no other way to the Logs page. With [watchOpen] (StreamLah Test) the mark stays the whole time the app is on the screen,
     * for a TV box that restarted itself while it was used (a Mi Box 4 of 2 GB, its own start screen shown).
     */
    private fun startMark(context: Context) = File(context.filesDir, "starting")
    /** The run before, if it ended while marked: its process, when it began, how far it came ([step], the beats) and the device's start then. */
    class FailedStart(val pid: Int, val at: Long, val steps: List<String> = emptyList(), val boot: Long = 0L) {
        /** It ended after its start, while used ([watchOpen]). */
        val settled get() = steps.any { it.endsWith(" settled") }
        /** The device itself started again since: its own restart, not only the app's. */
        val restarted get() = boot > 0 && kotlin.math.abs(bootNow() - boot) > 60_000
    }
    private fun bootNow() = System.currentTimeMillis() - android.os.SystemClock.elapsedRealtime()
    /** Watch the whole time the app is shown, not only its start (StreamLah Test: an unplugged TV would look the same). */
    @Volatile var watchOpen = false
    /** Where the person is, for the beats. */
    @Volatile var where: () -> String? = { null }

    fun opening(context: Context): FailedStart? {
        val f = startMark(context)
        // The same process's (the screen made again, turned or restored) is this run's, not one that failed.
        val before = runCatching { f.takeIf { it.isFile }?.readLines()?.let { l -> l[0].trim().split(' ').let { FailedStart(it[0].toInt(), it[1].toLong(), l.drop(1).filter(String::isNotBlank), it.getOrNull(2)?.toLongOrNull() ?: 0L) } } }.getOrNull()
            ?.takeIf { it.pid != android.os.Process.myPid() && (watchOpen || !it.settled) }
        begin(context, f)
        return before
    }
    /** Shown again after it was left: watched again, with [watchOpen]. */
    fun back(context: Context) { if (watchOpen && mark == null) { begin(context, startMark(context)); step("back") } }
    /** Up a while: the start went well. Watched on, slower, with [watchOpen]; else no more. */
    fun settled(context: Context) { if (watchOpen) { step("settled"); calm = true } else left(context) }
    /** Left (another app, the TV asleep): nothing failed. */
    fun left(context: Context) = synchronized(this) { mark = null; beating?.cancel(); beating = null; runCatching { startMark(context).delete() } }

    /**
     * How far a start came, kept in its mark as it goes: Android before 11 says nothing of how a run ended (killed for memory,
     * or for not answering), so the next start tells it from this: the last step reached, and each second (each five, once
     * settled) the memory free, the app's own, whether its main thread still answers and where the person was.
     */
    fun step(name: String) = synchronized(this) { if (mark != null) { if (steps.size < 12) steps += "+${secs()} $name"; writeMark() } }
    private var mark: File? = null
    private var markAt = 0L
    private val steps = ArrayList<String>()
    private val beats = ArrayDeque<String>()
    @Volatile private var calm = false
    private var beating: java.util.Timer? = null
    @Volatile private var mainAt = 0L
    private fun secs() = "%.1fs".format(java.util.Locale.ROOT, (System.currentTimeMillis() - markAt) / 1000.0)
    private fun writeMark() { val f = mark ?: return; runCatching { f.writeText((listOf("${android.os.Process.myPid()} $markAt ${bootNow()}") + steps + beats).joinToString("\n")) } }
    private fun begin(context: Context, f: File) = synchronized(this) {
        if (mark == null) { markAt = System.currentTimeMillis(); steps.clear(); beats.clear(); calm = false }
        mark = f; writeMark()
        if (beating != null) return@synchronized
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        mainAt = System.currentTimeMillis()
        var tick = 0
        beating = java.util.Timer("start-beat", true).apply {
            schedule(object : java.util.TimerTask() {
                override fun run() {
                    // The main thread asked each second, written each second or each five.
                    val now = System.currentTimeMillis(); val late = now - mainAt
                    main.post { mainAt = System.currentTimeMillis() }
                    if (calm && tick++ % 5 != 0) return
                    val m = runCatching { ActivityManager.MemoryInfo().also(am::getMemoryInfo) }.getOrNull()
                    val rss = runCatching { File("/proc/self/statm").readText().trim().split(' ')[1].toLong() * 4096 shr 20 }.getOrDefault(-1L)
                    val rt = Runtime.getRuntime()
                    val on = runCatching { where() }.getOrNull()?.let { ", on $it" }.orEmpty()
                    // Extensions loaded now (each its code in the app's memory): their files the process has open.
                    val ext = runCatching { File("/proc/self/maps").useLines { l -> l.mapNotNull { Regex("""/plugins/([^/ ]+)\.cs3""").find(it)?.groupValues?.get(1) }.toSet().size } }.getOrNull()?.let { ", $it extensions" }.orEmpty()
                    val line = "+${secs()} free ${m?.availMem?.shr(20)} MB${if (m?.lowMemory == true) " (low)" else ""}, app $rss MB (java ${(rt.totalMemory() - rt.freeMemory()) shr 20}/${rt.maxMemory() shr 20}, native ${android.os.Debug.getNativeHeapAllocatedSize() shr 20}), main ${"%.1f".format(java.util.Locale.ROOT, late / 1000.0)}s$ext$on"
                    synchronized(this@AndroidCrashes) { if (mark == null) { cancel(); return }; beats.addLast(line); while (beats.size > 4) beats.removeFirst(); writeMark() }
                    // What fills it, once, near the most (StreamLah Test; debug.streamlah 256 at once).
                    if (calm && watchOpen) HeapLook.maybe(context, if (Probe.on(256)) 0.0 else 0.75)
                }
            }, 1000L, 1000L)
        }
    }
    /** Android asks the app to give back memory: a kill for memory comes after. */
    fun trimmed(level: Int) = step("asked to free memory ($level)")

    /**
     * What is known of a start that failed, for a QR code (at most [most] bytes): the app and the device, the error nothing
     * caught (its kept file from that run), how Android says the run ended (from Android 11), and the run's last faults in
     * Android's log (a native crash says itself there: "Fatal signal").
     */
    fun report(context: Context, version: String, failed: FailedStart, most: Int): String {
        val mem = runCatching { ActivityManager.MemoryInfo().also { (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }.totalMem shr 20 }.getOrDefault(0L)
        val head = listOf(
            "StreamLah $version, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}), ${Build.SUPPORTED_ABIS.joinToString("/")}, $mem MB",
            "start ${java.time.Instant.ofEpochMilli(failed.at)}, storage free ${runCatching { context.filesDir.usableSpace shr 20 }.getOrDefault(-1L)} MB",
        ) + (if (failed.restarted) listOf("the device itself restarted since (up from ${java.time.Instant.ofEpochMilli(bootNow()).truncatedTo(java.time.temporal.ChronoUnit.SECONDS)})") else emptyList()) + failed.steps.takeLast(16)
        // The error of that run: kept as crash-<when>.txt, from its start on.
        val crash = dir?.listFiles().orEmpty().filter { (it.name.removePrefix("crash-").removeSuffix(".txt").toLongOrNull() ?: 0L) >= failed.at }.maxByOrNull { it.name }
            ?.let { f -> runCatching { f.readLines() }.getOrDefault(emptyList()) }?.let(::shortTrace).orEmpty()
        val ending = endings(context, false).lastOrNull()?.let { listOf(it) }.orEmpty()
        var read = -1
        val log = runCatching {
            val p = ProcessBuilder("logcat", "-d", "-v", "brief", "-t", "4000", "--pid=${failed.pid}").redirectErrorStream(true).start()
            // With the Java error kept, its lines in the log say it again: only what else there is (a native crash's).
            p.inputStream.bufferedReader().useLines { l -> read = 0; l.onEach { read++ }.filter { x -> x.startsWith("F/") || x.contains("Fatal signal") || crash.isEmpty() && (x.startsWith("E/AndroidRuntime") || x.startsWith("E/") && x.contains("Exception") || x.contains("OutOfMemory")) }.toList() }
                .takeLast(12).map { it.replace(Regex("""\(r8-map-id-[0-9a-f]+:"""), "(:") }
        }.getOrDefault(emptyList())
        // Nothing in the log is a word too: no native crash (if it could be read).
        val said = if (log.isNotEmpty()) listOf("log:") + log else listOf(if (read > 0) "log: nothing of a crash in $read lines" else "log: none of that run")
        val heap = runCatching { HeapLook.kept(context).takeIf { it.isFile && it.lastModified() >= failed.at }?.readLines() }.getOrNull().orEmpty()
        val all = head + crash.ifEmpty { listOf("no Java error kept") } + ending + heap + said
        // Cut to what a code holds, whole letters only.
        val text = all.joinToString("\n") { it.trim().take(300) }
        val bytes = text.encodeToByteArray()
        return if (bytes.size <= most) text else bytes.copyOf(most).decodeToString().trimEnd('\uFFFD')
    }
    /**
     * A stack trace to its point: what was thrown and each cause, each with its first line and then its first lines of
     * StreamLah's, CloudStream's, an extension's or Kotlin's own (Android's own calls are the same in every crash). The id of
     * the build's shrinking (R8's "r8-map-id-…", on every line) is said once, at the end, for reading the names back.
     */
    private fun shortTrace(lines: List<String>): List<String> {
        val out = ArrayList<String>(); var kept = 0; var first = true; var map: String? = null
        val ours = Regex("^at (com\\.streamlah|com\\.lagradost|dev\\.akash|kotlin|kotlinx|app\\.|com\\.[a-z]+\\.(cloudstream|extension))")
        for (l in lines.drop(1)) {
            var t = l.trim()
            Regex("\\(r8-map-id-([0-9a-f]+):(\\d+)\\)").find(t)?.let { m -> map = m.groupValues[1]; t = t.replace(m.value, ":" + m.groupValues[2]) }
            if (t.startsWith("at ")) { if (first || (kept < 6 && ours.containsMatchIn(t))) { out += t; kept++ }; first = false }
            else if (t.startsWith("...")) continue
            else { out += t; kept = 0; first = true }
        }
        map?.let { out += "map ${it.take(12)}" }
        return out
    }

    private fun reason(r: Int) = when (r) {
        1 -> "exited itself"; 2 -> "a signal"; 3 -> "low memory"; 4 -> "crash"; 5 -> "native crash"; 6 -> "not answering"; 7 -> "failed to start"
        8 -> "dependency died"; 9 -> "too much memory or work"; 10 -> "the person stopped it"; 11 -> "the person asked"; 12 -> "the system"; 13 -> "other"; 14 -> "frozen"; 15 -> "package changed"
        else -> "unknown ($r)"
    }
}
