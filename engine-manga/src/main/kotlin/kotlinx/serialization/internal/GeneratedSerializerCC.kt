@file:Suppress("ClassName", "FunctionName", "unused")
@file:OptIn(kotlinx.serialization.InternalSerializationApi::class)

package kotlinx.serialization.internal

import kotlinx.serialization.KSerializer

/**
 * What D8 makes of an interface's default method when it builds for Android older than 7 ("desugaring"): a class of its
 * own, beside the interface, called instead. A Kotatsu plugin built so (UMA's MangaPlus) calls kotlinx.serialization's
 * GeneratedSerializer's through it, which the library, built for newer systems, doesn't carry: StreamLah's, as it is there.
 */
object `GeneratedSerializer$-CC` {
    @JvmStatic fun `$default$typeParametersSerializers`(self: GeneratedSerializer<*>): Array<KSerializer<*>> = emptyArray()
}
