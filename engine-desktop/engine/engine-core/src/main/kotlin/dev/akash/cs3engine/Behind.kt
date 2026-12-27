package dev.akash.cs3engine

import java.lang.reflect.Modifier
import java.net.URI
import java.util.IdentityHashMap

/** A plugin's class loader that says which of its classes are in use. */
interface LoadedClasses {
    val loaded: List<Class<*>>
}

/**
 * Some extensions play through a server of their own on the device: it gives each stream an address with a word of its own
 * and keeps, in memory, what it stands for. Such an address is gone with the app (Eclipsia's: what was watched yesterday was
 * looked for anew). Here what it stands for is read out of the extension: the entry its map has under that word, an address
 * and the headers it is asked with, which can be kept. Null where it is anything else (a list the extension wrote itself).
 */
object Behind {
    class Found(val url: String, val headers: Map<String, String>)

    private const val MOST = 50_000
    /** The map each extension's last one was found in: the next is asked of it first, and found at once while many are being given. */
    private val maps = java.util.WeakHashMap<ClassLoader, java.lang.ref.WeakReference<Map<*, *>>>()

    fun find(url: String, loader: ClassLoader): Found? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (uri.host != "127.0.0.1" && uri.host != "localhost") return null
        val word = uri.path.orEmpty().substringAfterLast('/').substringBeforeLast('.').takeIf { it.length >= 16 } ?: return null
        // Gone through rather than asked for the word: asking one that keeps its latest last would change it under the extension.
        synchronized(maps) { maps[loader]?.get() }?.let { m -> runCatching { m.entries.firstOrNull { it.key == word }?.value }.getOrNull()?.let(::entry)?.let { return it } }
        val classes = (loader as? LoadedClasses)?.loaded ?: return null
        val seen = IdentityHashMap<Any, Unit>()
        val next = ArrayDeque<Any>()
        fun add(o: Any?) {
            if (o == null || seen.size >= MOST || !(o.javaClass.classLoader === loader || o is Map<*, *> || o is Collection<*> || o is Lazy<*> && o.isInitialized())) return
            if (seen.put(o, Unit) == null) next += o
        }
        for (c in classes) for (f in fields(c)) if (Modifier.isStatic(f.modifiers) && !f.type.isPrimitive) add(read(f, null))
        while (next.isNotEmpty()) {
            when (val o = next.removeFirst()) {
                is Map<*, *> -> {
                    // Another thread may be changing it.
                    val entries = runCatching { synchronized(o) { o.entries.map { it.key to it.value } } }.getOrNull() ?: continue
                    entries.firstOrNull { it.first == word }?.let { (_, v) -> v?.let(::entry)?.let { synchronized(maps) { maps[loader] = java.lang.ref.WeakReference(o) }; return it } }
                    entries.forEach { add(it.second) }
                }
                is Collection<*> -> runCatching { o.toList() }.getOrNull()?.forEach(::add)
                is Lazy<*> -> add(o.value)
                else -> {
                    var c: Class<*>? = o.javaClass
                    while (c != null && c.classLoader === loader) {
                        for (f in fields(c)) if (!Modifier.isStatic(f.modifiers) && !f.type.isPrimitive) add(read(f, o))
                        c = c.superclass
                    }
                }
            }
        }
        return null
    }

    /** [o] where it is one address out there, and what it is asked with. */
    private fun entry(o: Any): Found? {
        fun away(s: Any?) = (s as? String)?.takeIf { it.startsWith("http", true) && runCatching { URI(it).host }.getOrNull() !in setOf("127.0.0.1", "localhost") }
        away(o)?.let { return Found(it, emptyMap()) }
        val all = fields(o.javaClass).filter { !Modifier.isStatic(it.modifiers) }.map { read(it, o) }
        val url = all.mapNotNull(::away).singleOrNull() ?: return null
        val headers = all.filterIsInstance<Map<*, *>>().firstOrNull { m -> m.all { it.key is String && it.value is String } }.orEmpty()
        return Found(url, headers.entries.associate { it.key as String to it.value as String })
    }

    private fun fields(c: Class<*>) = runCatching { c.declaredFields }.getOrNull().orEmpty().toList()
    private fun read(f: java.lang.reflect.Field, o: Any?): Any? = runCatching { f.isAccessible = true; f.get(o) }.getOrNull()
}
