package dev.akash.cs3engine.android

import android.content.Context
import dalvik.system.PathClassLoader
import java.io.File

/**
 * Code an extension put into the app's own class loader, not its own: AniyomiProvider (CranberrySoup's AniyomiCompat) adds
 * its AniyomiCompat.apk to the app's DexPathList, so its classes (SQLDelight, requery's SQLite) are the app's loader's and
 * [dev.akash.cs3engine.PluginRegistry.pluginIn] can't tell them from the app's own. Its crash (requery's libsqlite3x.so is
 * in no APK: on a Mi Box at every start, after sync installed it) took the whole app down with it.
 *
 * A class of the app's loader that the app's own APK files don't hold is such code. Asked only for an error nothing caught.
 */
internal object InjectedCode {
    @Volatile private var own: ClassLoader? = null

    /** The file of injected code that [error] passed through, as its name, or null. */
    fun of(error: Throwable, context: Context): String? {
        val host = context.classLoader ?: return null
        val info = context.applicationInfo
        val mine = listOfNotNull(info.sourceDir) + info.splitSourceDirs.orEmpty()
        val added = added(host.toString(), mine)
        if (added.isEmpty()) return null
        val apart = own ?: PathClassLoader(mine.joinToString(File.pathSeparator), ClassLoader.getSystemClassLoader().parent).also { own = it }
        val seen = HashSet<Throwable>()
        var next: Throwable? = error
        while (next != null && seen.add(next)) {
            for (frame in next.stackTrace) {
                val name = frame.className
                if (NEVER.any { name.startsWith(it) }) continue
                val type = runCatching { Class.forName(name, false, host) }.getOrNull() ?: continue
                if (type.classLoader !== host) continue
                val inApp = try { Class.forName(name, false, apart); true } catch (_: ClassNotFoundException) { false } catch (_: Throwable) { true }
                if (!inApp) return "${File(added.first()).name} (put into the app by an extension)"
            }
            next = next.cause
        }
        return null
    }

    /** The files of [loader] (a class loader's words, as Android writes them) that aren't [mine]. */
    fun added(loader: String, mine: List<String>): List<String> =
        Regex("""(?:zip|dex) file "([^"]+)"""").findAll(loader.substringBefore("nativeLibraryDirectories")).map { it.groupValues[1] }.filter { it !in mine }.distinct().toList()

    /** The platform's and Kotlin's: never an extension's, and found without a lookup. */
    private val NEVER = listOf("java.", "javax.", "jdk.", "sun.", "kotlin.", "kotlinx.", "android.", "dalvik.", "libcore.", "com.android.")
}
