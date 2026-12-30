package dev.akash.cs3engine.jvm

import android.content.res.Resources
import dev.akash.cs3engine.PluginLoader
import dev.akash.cs3engine.PreparedPlugin
import dev.akash.cs3engine.stubs.DexLoading
import dev.akash.cs3engine.stubs.FilePreferences
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Desktop and iOS: DEX → JVM classes, then a per-plugin class loader over the result. */
class JvmPluginLoader(private val cacheDir: File) : PluginLoader {
    // Conversions done ahead of loading, by file version, for prepare to pick up: looking one
    // up again means hashing the file.
    private val converted = ConcurrentHashMap<String, Dex2Jar.Opened>()

    // The framework classes extensions mention, made once for all of them (see FrameworkClassLoader).
    private val framework = FrameworkClassLoader(javaClass.classLoader)

    private val dexLoaded get() = File(cacheDir.absoluteFile.parentFile, "dex-loaded")

    init {
        // Code an extension loads itself (dalvik.system's loaders): converted as a .cs3 is, under the loader it names.
        // DEX given in memory is kept beside the conversions, not among them (Dex2Jar prunes what it doesn't know there).
        DexLoading.install(object : DexLoading.Loader {
            override fun load(dex: File, parent: ClassLoader): ClassLoader {
                return PluginClassLoader(Dex2Jar.open(dex, cacheDir), dex, parent)
            }

            override fun folder() = dexLoaded
        })
        // Kept until unused for a month (BaseDexClassLoader marks each as it is used).
        val unused = System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000
        dexLoaded.listFiles { file -> file.lastModified() < unused }?.forEach { it.delete() }
    }

    override fun convert(file: File, gently: Boolean) {
        // Loads of one file at once: keep the result of the one that converted it, for its notes.
        // An update nobody waits for is converted whole; one to load now, as its classes are needed.
        val got = if (gently) Dex2Jar.Opened(Dex2Jar.convert(file, cacheDir, true), null) else Dex2Jar.open(file, cacheDir)
        converted.merge(version(file), got) { old, new -> if (old.result?.cached == true) new else old }
    }

    /** The .cs3's resources.arsc and compiled XML, read by the stand-ins (the spec's "Resources"). */
    override fun resources(file: File, classLoader: ClassLoader): Resources = Resources.of(file, classLoader)

    override fun prepare(file: File): PreparedPlugin {
        val conversion = converted.remove(version(file)) ?: Dex2Jar.open(file, cacheDir)
        return PreparedPlugin(PluginClassLoader(conversion, file, framework), conversion.notes())
    }

    override fun forget(classLoader: ClassLoader) = FilePreferences.removeListenersFrom(classLoader)

    private fun version(file: File) = "${file.absolutePath}:${file.length()}:${file.lastModified()}"
}
