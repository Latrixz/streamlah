package dev.akash.cs3engine.android

import android.content.Context
import android.content.res.AssetManager
import android.content.res.Resources
import android.os.Build
import dalvik.system.PathClassLoader
import dev.akash.cs3engine.LoadedClasses
import dev.akash.cs3engine.PluginLoader
import dev.akash.cs3engine.PreparedPlugin
import java.io.File

/**
 * Android runs the plugin's DEX directly, as CloudStream does; before 8.0 as [OldJava] rewrote it where it calls what
 * Java 8 added. [sdk] is the Android version it is made for (another only in tests).
 */
/** An extension's classes, with those in use told, for what its own server's addresses stand for ([Behind]). */
private class SeenClasses(path: String, parent: ClassLoader) : PathClassLoader(path, parent), LoadedClasses {
    private val made = java.util.concurrent.ConcurrentLinkedQueue<Class<*>>()
    override val loaded: List<Class<*>> get() = made.toList()
    override fun findClass(name: String): Class<*> = super.findClass(name).also { made += it }
}

class AndroidPluginLoader(private val context: Context, private val sdk: Int = Build.VERSION.SDK_INT) : PluginLoader {
    private fun code(file: File) = OldJava.prepare(file, File(context.codeCacheDir, "old-java"), sdk)

    override fun convert(file: File) { code(file) }

    override fun prepare(file: File): PreparedPlugin {
        // Android 14+ refuses to load dex code from a writable file.
        file.setReadOnly()
        return PreparedPlugin(SeenClasses(code(file).absolutePath, context.classLoader))
    }

    /**
     * As CloudStream's PluginManager: an AssetManager with the .cs3 added, wrapped in Resources with the
     * app's display and configuration. `addAssetPath` is on Android's "unsupported" hidden-API list,
     * allowed at targetSdk 37. Before 9.0 [OldAssets] gives it a copy it takes.
     */
    override fun resources(file: File, classLoader: ClassLoader): Resources {
        val assets = AssetManager::class.java.getDeclaredConstructor().newInstance()
        val path = OldAssets.prepare(file, File(context.codeCacheDir, "old-assets"), sdk)
        AssetManager::class.java.getMethod("addAssetPath", String::class.java).invoke(assets, path.absolutePath)
        @Suppress("DEPRECATION")
        return Resources(assets, context.resources.displayMetrics, context.resources.configuration)
    }
}

/**
 * Android before 9.0 adds to an AssetManager only a file with an AndroidManifest.xml in it (any, even empty), and a .cs3
 * has none: there an extension's own files (Eclipsia's scrapers and fonts) were all missing, so Eclipsia found no
 * providers and no streams on an Android 6 television. There it gets a copy of the .cs3 with an empty one added, made
 * once into a folder and kept until the extension changes; Android 9 and later read the .cs3 itself.
 */
object OldAssets {
    const val MANIFEST = "AndroidManifest.xml"

    fun needed(sdk: Int) = sdk < 28

    fun prepare(plugin: File, dir: File, sdk: Int): File {
        if (!needed(sdk)) return plugin
        val stem = plugin.nameWithoutExtension + "~"
        return synchronized(stem.intern()) { made(plugin, dir, stem) }
    }

    private fun made(plugin: File, dir: File, stem: String): File {
        val made = File(dir, "$stem${plugin.length()}~${plugin.lastModified()}.zip")
        if (made.isFile) return made
        return try {
            java.util.zip.ZipFile(plugin).use { zip ->
                if (zip.getEntry(MANIFEST) != null) return plugin
                dir.mkdirs()
                dir.listFiles()?.filter { it.name.startsWith(stem) }?.forEach { it.delete() }
                val part = File(dir, made.name + ".part")
                java.util.zip.ZipOutputStream(part.outputStream()).use { out ->
                    for (entry in zip.entries()) {
                        out.putNextEntry(java.util.zip.ZipEntry(entry.name))
                        if (!entry.isDirectory) zip.getInputStream(entry).use { it.copyTo(out) }
                        out.closeEntry()
                    }
                    out.putNextEntry(java.util.zip.ZipEntry(MANIFEST)); out.closeEntry()
                }
                if (!part.renameTo(made)) error("couldn't keep ${made.name}")
                made
            }
        } catch (t: Throwable) {
            System.err.println("OldAssets: ${plugin.name} as it is: $t")
            plugin
        }
    }
}
