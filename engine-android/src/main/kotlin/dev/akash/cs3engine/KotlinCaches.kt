package dev.akash.cs3engine

import java.lang.ref.Reference
import java.lang.reflect.Modifier

/**
 * kotlinx.serialization and kotlin-reflect keep, for good, what they learn of a class: a plugin's
 * `serializer<Domains>()` or `Domains::class` leaves an entry whose key is the plugin's class, and
 * so its whole class loader, every class and its static data stay in memory after it is unloaded
 * (and an updated plugin's old version beside the new one). Unloading takes out the entries of
 * that loader's classes.
 *
 * Reaches into the libraries' internals by what their fields hold, not their names; a cache
 * that isn't found is left alone.
 */
internal object KotlinCaches {
    private val HOLDERS = listOf(
        "kotlinx.serialization.SerializersCacheKt",
        "kotlin.reflect.jvm.internal.CachesKt",
        "kotlin.reflect.jvm.internal.ModuleByClassLoaderKt",
    )

    fun forget(loader: ClassLoader) {
        for (name in HOLDERS) {
            val holder = runCatching { Class.forName(name) }.getOrNull() ?: continue
            for (f in holder.declaredFields) {
                if (!Modifier.isStatic(f.modifiers)) continue
                runCatching { f.isAccessible = true; f.get(null)?.let { prune(it, loader, 0) } }
            }
        }
    }

    /** A map is pruned; anything else (a cache object) has its maps looked for in its fields, a level or two down. */
    private fun prune(o: Any, loader: ClassLoader, depth: Int) {
        if (o is MutableMap<*, *>) {
            runCatching { o.keys.removeAll { ownedBy(it, loader) } }
            return
        }
        if (depth >= 2 || o is Class<*> || o is String || o.javaClass.isPrimitive) return
        var c: Class<*>? = o.javaClass
        while (c != null && c != Any::class.java) {
            for (f in c.declaredFields) {
                if (Modifier.isStatic(f.modifiers) || f.type.isPrimitive) continue
                runCatching { f.isAccessible = true; f.get(o)?.let { prune(it, loader, depth + 1) } }
            }
            c = c.superclass
        }
    }

    /** A class of the loader, the loader itself, or a box holding it weakly (kotlin-reflect's WeakClassLoaderBox). */
    private fun ownedBy(key: Any?, loader: ClassLoader): Boolean = when (key) {
        null -> false
        is Class<*> -> key.classLoader === loader
        is ClassLoader -> key === loader
        else -> runCatching {
            key.javaClass.declaredFields.any { f ->
                !Modifier.isStatic(f.modifiers) && Reference::class.java.isAssignableFrom(f.type) &&
                    (f.apply { isAccessible = true }.get(key) as Reference<*>?)?.get() === loader
            }
        }.getOrDefault(false)
    }
}
