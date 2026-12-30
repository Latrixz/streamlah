package dev.akash.cs3engine.jvm

import com.googlecode.d2j.Method
import com.googlecode.d2j.converter.IR2JConverter
import com.googlecode.d2j.dex.ClassVisitorFactory
import com.googlecode.d2j.dex.Dex2Asm
import com.googlecode.d2j.dex.DexExceptionHandler
import com.googlecode.d2j.dex.ExDex2Asm
import com.googlecode.d2j.dex.LambadaNameSafeClassAdapter
import com.googlecode.d2j.node.DexClassNode
import com.googlecode.d2j.node.DexFileNode
import com.googlecode.d2j.node.DexMethodNode
import com.googlecode.d2j.reader.BaseDexFileReader
import com.googlecode.d2j.reader.DexFileReader
import com.googlecode.d2j.reader.MultiDexFileReader
import com.googlecode.d2j.reader.Op
import com.googlecode.d2j.visitors.DexClassVisitor
import com.googlecode.d2j.visitors.DexCodeVisitor
import com.googlecode.d2j.visitors.DexFileVisitor
import com.googlecode.d2j.visitors.DexMethodVisitor
import com.googlecode.dex2jar.ir.IrMethod
import dev.akash.cs3engine.jvm.ir.CopiesGone
import dev.akash.cs3engine.jvm.ir.OutOfSsa
import dev.akash.cs3engine.jvm.ir.Registers
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.MethodTooLargeException
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import org.objectweb.asm.commons.CodeSizeEvaluator
import org.objectweb.asm.tree.MethodNode
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Collections
import java.util.IdentityHashMap
import java.util.Properties
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Converts a .cs3's DEX code to a jar of JVM classes, cached per file hash.
 *
 * The jar is written with java.util.zip, because the iOS runtime has no zip filesystem. A jar
 * rather than a directory keeps classes whose names differ only in case apart on
 * case-insensitive disks (macOS, Windows, the iOS simulator).
 *
 * Converting is most of a plugin's load time without a JIT (iOS: a median of 2 s, up to
 * minutes). Methods convert independently, so they are spread over a few threads, which every
 * plugin being converted shares; a class is written out once its methods are done.
 */
internal object Dex2Jar {
    /**
     * Bump when conversion settings or the cache layout change, so stale entries are not reused. 5: exits
     * and class probes redirected; 6: `$stable` read as 0; 7: their own servers kept (KeptServerSocket). The previous version's entries are carried over (carryOver).
     */
    internal const val CACHE_VERSION = 7

    /** Entries no load has used for this long are deleted: plugins get updated and removed. */
    private const val UNUSED_DAYS = 60L

    /** How methods share the heap. 2: by LiveLocals' bits, with what no class file can hold stood in for. */
    private const val BUDGET = "2"

    /** How often one with whole classes lost to a full heap is converted before what it has is kept. */
    private const val TRIES = 3

    private const val JAR = "classes.jar"
    private const val META = "meta.properties"

    private const val EXITS = "dev/akash/cs3engine/stubs/Exits"
    private const val SERVER = "java/net/ServerSocket"
    private const val KEPT_SERVER = "dev/akash/cs3engine/stubs/KeptServerSocket"
    private const val PROBES = "dev/akash/cs3engine/stubs/ClassProbes"

    /**
     * The calls sent to the engine's stand-ins: those that end the process to Exits, which stops the
     * extension's code instead (the spec's "Exits are blocked twice"; on iOS an exit would end SkyStream,
     * elsewhere the engine), and Class.forName to ClassProbes, which answers a placeholder as missing, as
     * Android does. Keyed by owner, name and descriptor; each value is the stand-in's class, method and
     * descriptor, which takes the same arguments (an instance call's receiver first), so the stack and the
     * class's frames are as they were.
     */
    private val REDIRECTS = mapOf(
        "java/lang/System.exit(I)V" to Triple(EXITS, "exit", "(I)V"),
        "java/lang/Runtime.exit(I)V" to Triple(EXITS, "exit", "(Ljava/lang/Runtime;I)V"),
        "java/lang/Runtime.halt(I)V" to Triple(EXITS, "halt", "(Ljava/lang/Runtime;I)V"),
        "android/os/Process.killProcess(I)V" to Triple(EXITS, "killProcess", "(I)V"),
        "kotlin/system/ProcessKt.exitProcess(I)Ljava/lang/Void;" to Triple(EXITS, "exitProcess", "(I)Ljava/lang/Void;"),
        "java/lang/Class.forName(Ljava/lang/String;)Ljava/lang/Class;" to
            Triple(PROBES, "forName", "(Ljava/lang/String;)Ljava/lang/Class;"),
        "java/lang/Class.forName(Ljava/lang/String;ZLjava/lang/ClassLoader;)Ljava/lang/Class;" to
            Triple(PROBES, "forName", "(Ljava/lang/String;ZLjava/lang/ClassLoader;)Ljava/lang/Class;"),
    )

    /** A few threads, leaving the app a core. */
    private val workers: ExecutorService =
        Executors.newFixedThreadPool((Runtime.getRuntime().availableProcessors() - 1).coerceIn(2, 4)) { task ->
            // iOS's VM keeps Java frames on the native stack, and dex2jar's analyses recurse.
            Thread(null, task, "cs3-dex2jar", 8L shl 20).apply { isDaemon = true }
        }

    /**
     * What nobody waits for (updates, a hundred and more of them after some days) converts here, one thread at the lowest
     * priority: on [workers] a check for updates took a Windows computer's processor to 70% and more until all were done.
     */
    private val quiet: ExecutorService = Executors.newSingleThreadExecutor { task ->
        Thread(null, task, "cs3-dex2jar-quiet", 8L shl 20).apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }

    /** Each plugin being converted holds all of its DEX code in memory until it is written out. */
    private val converting = Semaphore(2)
    private val gentle = Semaphore(1)

    private const val TOO_BIG = "too big for this heap"

    /** The most bytes a method's code may take: a class with a bigger one doesn't load at all. */
    private const val MOST_CODE = 65535
    private const val TOO_LONG = "too long for a class file"

    /**
     * The heap that methods being taken out of SSA share. LiveLocals keeps, at every statement, two bits for each of
     * the method's locals, and which of them exclude which takes as many again for every local: about 200 MB for a giant
     * method (StreamPlay's invokeMovieBox, 16,000 statements and 30,000 locals), where dex2jar's own frames needed 2 GB.
     * Each method holds what it will take while it runs; one bigger than the whole budget is stood in at once,
     * as when it runs out, without taking the others with it (StreamPlay's loadFresh, which every title opens through).
     */
    private object Memory {
        private const val MB = 1L shl 20
        private val budget = (Runtime.getRuntime().maxMemory() * 6 / 10 / MB).toInt().coerceAtLeast(64)
        private val free = Semaphore(budget, true)

        /** Megabytes: the bits of [LiveLocals] and of the registers', and a little more. */
        fun cost(ir: IrMethod): Int = ((ir.stmts.size.toLong() + ir.locals.size) * ir.locals.size / 4 / MB + 4).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

        fun <T> use(cost: Int, alone: Boolean, work: () -> T): T {
            if (cost > budget) throw OutOfMemoryError(TOO_BIG)
            val held = if (alone) budget else cost
            free.acquireUninterruptibly(held)
            try {
                return work()
            } finally {
                free.release(held)
            }
        }
    }

    // dex2jar's own three slowest steps, with the same results: they keep no state, as its others.
    private val COPIES = CopiesGone()
    private val OUT_OF_SSA = OutOfSsa()
    private val REGISTERS = Registers()

    /** One conversion per file at a time: the same file can be loaded from two places at once. */
    private val fileLocks = ConcurrentHashMap<String, Any>()

    class Result(
        val jar: File,
        val dexClasses: Int,
        val jvmClasses: Int,
        val failedMethods: Int,
        val ms: Long,
        val cached: Boolean,
        /** Android types the code uses as interfaces: PluginClassLoader must stub them as such. */
        val interfaces: Set<String>,
        val outOfMemory: Boolean = false,
    ) {
        /** True when some classes or methods did not make it (e.g. out of memory on a huge method). */
        val incomplete: Boolean get() = jvmClasses < dexClasses || failedMethods > 0

        fun notes(): Map<String, Any?> = mapOf(
            "dexClasses" to dexClasses,
            "jvmClasses" to jvmClasses,
            "failedMethods" to failedMethods,
            "incomplete" to incomplete,
            "convertMs" to ms,
            "cached" to cached,
            "outOfMemory" to outOfMemory,
        )
    }

    /**
     * [gently]: nobody waits for it, so it leaves the computer to what else it does ([quiet]). The manga host asks for the
     * one of two files by name (engine-manga-jvm's Apk.kt), which no compiler checks: it stays (@JvmOverloads).
     */
    @JvmOverloads
    fun convert(cs3: File, cacheRoot: File, gently: Boolean = false): Result {
        val root = File(cacheRoot, "v$CACHE_VERSION")
        prune(cacheRoot, root)
        val hash = sha256(cs3)
        val dir = File(root, hash)
        synchronized(fileLocks.computeIfAbsent(hash) { Any() }) {
            val tries = tries(dir)
            cached(dir)?.let { return it }
            carryOver(File(cacheRoot, "v${CACHE_VERSION - 1}/$hash"), root, dir)?.let { return it }
            // One of these at a time, so that what somebody waits for always finds a place.
            if (gently) gentle.acquire()
            converting.acquire()
            try {
                // Built aside and moved into place, so an entry is either complete or absent.
                val building = File(root, "$hash.tmp${System.nanoTime()}")
                try {
                    if (gently) try {
                        // All of it on that one thread, its methods one after the other.
                        quiet.submit { translate(cs3, building, tries + 1, Executor(Runnable::run)) }.get()
                    } catch (e: ExecutionException) {
                        throw e.cause ?: e
                    } else translate(cs3, building, tries + 1, workers)
                    if (!building.renameTo(dir)) check(dir.isDirectory) { "cannot write the conversion cache at $dir" }
                } finally {
                    building.deleteRecursively()
                }
                return cached(dir, fresh = true) ?: error("the conversion of ${cs3.name} did not save")
            } finally {
                converting.release()
                if (gently) gentle.release()
            }
        }
    }

    /** Those being converted as they are needed, by where they will be kept: one for every loader of the same file. */
    private val underway = ConcurrentHashMap<String, AsNeeded>()

    /** For classes a loader waits for: apart from [workers], where a whole conversion may be queued before them. */
    private val asked: ExecutorService =
        Executors.newFixedThreadPool((Runtime.getRuntime().availableProcessors() - 1).coerceIn(2, 4)) { task ->
            Thread(null, task, "cs3-dex2jar-asked", 8L shl 20).apply { isDaemon = true }
        }

    /** Finishes the rest of them, one after the other, when nobody waits: as [quiet]. */
    private val later: ExecutorService = Executors.newSingleThreadExecutor { task ->
        Thread(null, task, "cs3-dex2jar-later", 8L shl 20).apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }

    /** When a class was last waited for. */
    @Volatile private var lastAsked = System.nanoTime()

    /**
     * [cs3]'s classes to load from now: a conversion there already, else each converted as it is first needed and the rest
     * quietly after, then kept as [convert]'s. MovieFox brings 21 extensions of its own and opens them all as it loads:
     * converted whole one by one, 6,700 classes, that was 35 s of a processor and most of a minute on a laptop, for the
     * few hundred it uses then.
     */
    fun open(cs3: File, cacheRoot: File): Opened {
        val root = File(cacheRoot, "v$CACHE_VERSION")
        prune(cacheRoot, root)
        val bytes = cs3.readBytes()
        val hash = sha256(cs3)
        val dir = File(root, hash)
        val before = File(cacheRoot, "v${CACHE_VERSION - 1}/$hash")
        if (before.isDirectory) return Opened(convert(cs3, cacheRoot), null)
        synchronized(underway) {
            underway[dir.path]?.let { return Opened(null, it) }
            val tries = tries(dir)
            // Not under the file's lock: an update converting quietly holds it for as long as that takes.
            cached(dir)?.let { return Opened(it, null) }
            val made = try {
                AsNeeded(bytes, dexVersion(cs3) >= 37, root, hash, tries + 1)
            } catch (e: Exception) {
                null // Not read class by class: as a whole, below.
            }
            if (made != null) {
                lastAsked = System.nanoTime()
                underway[dir.path] = made
                later.execute { made.finish(); underway.remove(dir.path) }
                return Opened(null, made)
            }
        }
        return Opened(convert(cs3, cacheRoot), null)
    }

    /** One of the two: [result], a conversion that is done, or [asNeeded], one that goes on as its classes are used. */
    class Opened(val result: Result?, val asNeeded: AsNeeded?) {
        fun notes(): Map<String, Any?> = result?.notes() ?: mapOf("dexClasses" to asNeeded!!.count, "incomplete" to false, "cached" to false, "asNeeded" to true)
    }

    /** An extension's classes, each converted when a loader first asks for it. Its code stays unread until then. */
    class AsNeeded internal constructor(bytes: ByteArray, frames: Boolean, private val root: File, private val hash: String, private val tries: Int) {
        /** The finished conversion's jar: there once [work] is gone. */
        val jar = File(File(root, hash), JAR)
        @Volatile private var work: Work? = Work(bytes, frames)
        val count = work!!.names.size

        /** The class of this internal name; null when there is none, or it is in [jar] now ([done]). */
        fun bytes(name: String): ByteArray? = work?.bytes(name)
        val done: Boolean get() = work == null

        /** Whether the code uses this type as an interface, for the stand-in made of it. */
        fun isInterface(name: String): Boolean = work?.let { name in it.interfaces } ?: (name in kept)
        @Volatile private var kept: Set<String> = emptySet()

        /** Tests: all it says is used as an interface. */
        internal fun interfaces(): Set<String> = work?.interfaces ?: kept

        /** Converts what nobody asked for yet and keeps it all; what goes wrong leaves it as it is, to be tried at the next start. */
        internal fun finish() {
            val w = work ?: return
            val building = File(root, "$hash.tmp${System.nanoTime()}")
            try {
                w.rest()
                check(building.mkdirs()) { "cannot create the conversion cache at $building" }
                w.save(building, tries)
                val dir = File(root, hash)
                if (!building.renameTo(dir)) check(jar.isFile) { "cannot write the conversion cache at $dir" }
                kept = w.interfaces
                work = null
            } catch (t: Throwable) {
                System.err.println("The rest of an extension's code wasn't converted: $t")
            } finally {
                building.deleteRecursively()
            }
        }
    }

    private class Work(bytes: ByteArray, private val frames: Boolean) {
        private val started = System.nanoTime()
        // Its buffers have one position for everybody: read by one thread at a time.
        private val reader = MultiDexFileReader.open(bytes)
        private val config = DexFileReader.SKIP_DEBUG or DexFileReader.DONT_SANITIZE_NAMES or DexFileReader.IGNORE_READ_EXCEPTION or
            (if (frames) DexFileReader.COMPUTE_FRAMES else 0)

        /** Every class without its code: what one says of another (outer classes, superclasses) needs them all. */
        private val outline = DexFileNode().also { reader.accept(it, config or DexFileReader.SKIP_CODE) }
        private val nodes: List<DexClassNode> = outline.clzs.orEmpty()
        /** Where each class is in the file, by the name it comes out with; of two the first, as in the jar. */
        val names = HashMap<String, Int>()
        private val localClasses = LocalClasses.of(nodes)
        private val parents = HashMap<String, String>()
        private val failed = ConcurrentHashMap.newKeySet<String>()
        private val short = AtomicBoolean()
        private val handler = handler({ failed += it?.toString() ?: "a class" }) { short.set(true) }
        private val noted = ConcurrentHashMap.newKeySet<String>()
        private val converter = Converter(handler)
        private val index = converter.index(outline)
        private val made = ConcurrentHashMap<Int, ByteArray>()
        private val coming = ConcurrentHashMap<Int, CompletableFuture<ByteArray?>>()

        init {
            check(nodes.size == reader.classNames.size) { "not all of its classes can be read" }
            nodes.forEachIndexed { i, node ->
                node.superClass?.let { parents[internalName(node.className)] = internalName(it) }
                names.putIfAbsent(safeName(internalName(node.className)), i)
            }
        }

        /** The name dex2jar gives a class in the end (LambadaNameSafeClassAdapter's). */
        private fun safeName(name: String): String = if ('-' !in name) name else
            LambadaNameSafeClassAdapter(ClassWriter(0), true).also { it.visit(Opcodes.V1_8, 0, name, null, "java/lang/Object", null) }.className

        /** What the code calls or implements as an interface: only read when a stand-in is made. */
        val interfaces: Set<String> by lazy {
            val found = HashSet<String>()
            fun note(desc: String?) {
                val name = desc?.takeIf { it.startsWith("L") }?.let { internalName(it).replace('/', '.') } ?: return
                if (PluginClassLoader.isStubbed(name)) found += name
            }
            val code = object : DexCodeVisitor() {
                override fun visitMethodStmt(op: Op, args: IntArray?, method: Method) {
                    if (op == Op.INVOKE_INTERFACE || op == Op.INVOKE_INTERFACE_RANGE) note(method.owner)
                }
            }
            synchronized(reader) {
                reader.accept(object : DexFileVisitor() {
                    override fun visit(access: Int, name: String?, superClass: String?, types: Array<out String>?): DexClassVisitor {
                        types?.forEach(::note)
                        return object : DexClassVisitor() {
                            override fun visitMethod(access: Int, method: Method?): DexMethodVisitor = object : DexMethodVisitor() {
                                override fun visitCode(): DexCodeVisitor = code
                            }
                        }
                    }
                }, DexFileReader.SKIP_DEBUG or DexFileReader.DONT_SANITIZE_NAMES or DexFileReader.IGNORE_READ_EXCEPTION or DexFileReader.SKIP_ANNOTATION)
            }
            found
        }

        fun bytes(name: String): ByteArray? {
            val i = names[name] ?: return null
            made[i]?.let { return it }
            lastAsked = System.nanoTime()
            // On threads with a stack deep enough, not the loader's (iOS). One the quiet thread is at is done here too:
            // waiting for it would be waiting at its priority.
            val got = coming.computeIfAbsent(i) { CompletableFuture<ByteArray?>().also { asked.execute { convert(i, asked, it) } } }
            return try {
                got.join()
            } catch (e: CompletionException) {
                coming.remove(i, got)
                val why = e.cause ?: e
                throw NoClassDefFoundError("$name could not be converted: $why").apply { initCause(why) }
            } finally {
                lastAsked = System.nanoTime()
            }
        }

        /** Converts class [i], its methods on [on]; [done] has its bytes, or null when dex2jar leaves it out. */
        private fun convert(i: Int, on: Executor, done: CompletableFuture<ByteArray?>) {
            try {
                val node = synchronized(reader) { DexFileNode().also { reader.accept(it, i, config) } }.clzs.first()
                val context = converter.context(node)
                val methods = node.methods.orEmpty().filter { it.codeNode != null }.sortedByDescending { it.codeSize() }
                val left = AtomicInteger(methods.size)
                fun write() {
                    try {
                        var bytes: ByteArray? = null
                        val visitors = classWriters(frames, parents, handler, noted) { name, b -> bytes = localClasses.fix(name, b) }
                        converter.convert(outline, node, visitors, index)
                        bytes?.let { made[i] = it }
                        done.complete(bytes)
                    } catch (t: Throwable) {
                        done.completeExceptionally(t)
                    }
                }
                if (methods.isEmpty()) return write()
                for (method in methods) on.execute {
                    try {
                        converter.prepare(method, context)
                    } finally {
                        if (left.decrementAndGet() == 0) write()
                    }
                }
            } catch (t: Throwable) {
                done.completeExceptionally(t)
            }
        }

        private fun here(i: Int) {
            val done = CompletableFuture<ByteArray?>()
            convert(i, Executor(Runnable::run), done)
            try { done.join() } catch (e: CompletionException) { throw e.cause ?: e }
        }

        /** All that isn't converted yet, on this thread, with a rest as long as each took; not while a loader waits for others. */
        fun rest() {
            val lost = ArrayList<Int>()
            for (i in nodes.indices) {
                if (made.containsKey(i)) continue
                for (wait in 1..10) if (System.nanoTime() - lastAsked < CALM_NS) Thread.sleep(500) else break
                gentle.acquire()
                val from = System.nanoTime()
                try {
                    here(i)
                } catch (e: OutOfMemoryError) {
                    lost += i
                } finally {
                    gentle.release()
                }
                Thread.sleep(((System.nanoTime() - from) / 1_000_000).coerceAtMost(1_000))
            }
            again(lost, AtomicInteger(), short) { here(it) }
        }

        fun save(dir: File, tries: Int) = save(dir, nodes.indices.mapNotNull { i -> made[i]?.let { safeName(internalName(nodes[i].className)) to it } },
            nodes.size, failed.size, started, noted, short.get(), tries)
    }

    /** How long nothing was waited for before the rest is converted. */
    private const val CALM_NS = 5_000_000_000L

    /** How often what is in [dir] has been converted. */
    private fun tries(dir: File): Int = try {
        File(dir, META).takeIf { it.isFile }?.inputStream()?.use { Properties().apply { load(it) } }?.getProperty("tries")?.toIntOrNull() ?: 0
    } catch (e: IOException) {
        0
    }

    /** The entry in [dir], if it holds a usable conversion; marks it as used. */
    private fun cached(dir: File, fresh: Boolean = false): Result? {
        val meta = File(dir, META)
        if (!meta.isFile) return null
        val props = Properties()
        try {
            meta.inputStream().use(props::load)
        } catch (e: IOException) {
            dir.deleteRecursively()
            return null
        }
        fun count(key: String) = props.getProperty(key)?.toLongOrNull()
        val dex = count("dexClasses")
        val jvm = count("jvmClasses")
        val failed = count("failedMethods")
        val ms = count("convertMs")
        if (dex == null || jvm == null || failed == null || ms == null) {
            dir.deleteRecursively()
            return null
        }
        // Converted short of memory: worth trying again in a VM given more.
        val outOfMemoryAt = count("outOfMemoryAt")
        // Before methods short of memory were stood in for, such a conversion lost whole classes; before they shared
        // the heap by size (budget), small ones beside a giant were lost with it, and before it took bits (2) the giant too: done again.
        // Short of memory before a single class was had (reading the plugin, while others converted beside it): nothing
        // there to keep, and the next try may have the memory, as an iPhone's fixed heap never grows. Kept, an update to it
        // failed on every press (the owner's Idlix 7 and Dramadunyam 9). So did one short of some classes (StreamPlay's
        // AnilightEpisode, on Windows): it can't load without them, so it is done again too, a few times at most.
        if (outOfMemoryAt != null && (Runtime.getRuntime().maxMemory() > outOfMemoryAt || props.getProperty("standIns") == null ||
                props.getProperty("budget") != BUDGET || !fresh && (jvm == 0L || jvm < dex && (count("tries") ?: 0) < TRIES))) {
            dir.deleteRecursively()
            return null
        }
        // From before what is too long for a class file was stood in for: a class that may hold such a method, once more.
        if (props.getProperty("budget") != BUDGET && ZipFile(File(dir, JAR)).use { zip -> zip.entries().asSequence().any { it.size > MOST_CODE } }) {
            dir.deleteRecursively()
            return null
        }
        meta.setLastModified(System.currentTimeMillis())
        val interfaces = props.getProperty("interfaces").orEmpty().split(',').filter { it.isNotBlank() }.toSet()
        return Result(File(dir, JAR), dex.toInt(), jvm.toInt(), failed.toInt(), ms, cached = !fresh, interfaces, outOfMemoryAt != null)
    }

    /** Converts [cs3] into [dir]: the jar, and the metadata [cached] reads. */
    private fun translate(cs3: File, dir: File, tries: Int, on: Executor) {
        dir.deleteRecursively()
        check(dir.mkdirs()) { "cannot create the conversion cache at $dir" }
        val started = System.nanoTime()
        val reader = MultiDexFileReader.open(cs3.readBytes())
        val failedMethods = AtomicInteger()
        val outOfMemory = AtomicBoolean()
        val interfaces = ConcurrentHashMap.newKeySet<String>()
        val handler = handler({ failedMethods.incrementAndGet() }) { outOfMemory.set(true) }
        val classes = try {
            // DEX 037+ becomes Java 8 class files, which only verify with stack map frames.
            convertClasses(reader, dexVersion(cs3) >= 37, handler, failedMethods, outOfMemory, interfaces, on)
        } catch (e: OutOfMemoryError) {
            // Reading a huge plugin can exhaust the heap too.
            failedMethods.incrementAndGet()
            outOfMemory.set(true)
            emptyList()
        }
        save(dir, classes, reader.classNames.size, failedMethods.get(), started, interfaces, outOfMemory.get(), tries)
    }

    /** Writes a conversion into [dir]: the jar, and the metadata [cached] reads. */
    private fun save(dir: File, classes: List<Pair<String, ByteArray>>, dexClasses: Int, failedMethods: Int, started: Long, interfaces: Set<String>, outOfMemory: Boolean, tries: Int) {
        val jvmClasses = writeJar(File(dir, JAR), classes)
        val props = Properties()
        props["dexClasses"] = dexClasses.toString()
        props["jvmClasses"] = jvmClasses.toString()
        props["failedMethods"] = failedMethods.toString()
        props["convertMs"] = ((System.nanoTime() - started) / 1_000_000).toString()
        props["interfaces"] = interfaces.sorted().joinToString(",")
        // Whether memory runs out depends on the heap: kept, but retried in a VM given more.
        if (outOfMemory) props["outOfMemoryAt"] = Runtime.getRuntime().maxMemory().toString()
        props["standIns"] = "1"
        props["budget"] = BUDGET
        props["tries"] = tries.toString()
        File(dir, META).outputStream().use { props.store(it, null) }
    }

    /** Stands in for what can't be converted: [failed] hears which method (none for a whole class), [short] that the heap was full. */
    private fun handler(failed: (Method?) -> Unit, short: () -> Unit) = object : DexExceptionHandler {
        override fun handleFileException(e: Exception) = failed(null)

        override fun handleMethodTranslateException(method: Method, node: DexMethodNode, mv: MethodVisitor, e: Exception) {
            failed(method)
            if (e.cause is OutOfMemoryError) short()
            // The method says so when called, and the rest of its class still loads (dex2jar's own handler does the same).
            mv.visitTypeInsn(Opcodes.NEW, "java/lang/RuntimeException")
            mv.visitInsn(Opcodes.DUP)
            mv.visitLdcInsn("This part of the extension could not be converted: ${method.owner}.${method.name}")
            mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/RuntimeException", "<init>", "(Ljava/lang/String;)V", false)
            mv.visitInsn(Opcodes.ATHROW)
        }
    }

    /** Converts every class, several methods at a time; returns them in DEX order, apart from any that failed. */
    private fun convertClasses(
        reader: BaseDexFileReader,
        frames: Boolean,
        handler: DexExceptionHandler,
        failedMethods: AtomicInteger,
        outOfMemory: AtomicBoolean,
        interfaces: MutableSet<String>,
        on: Executor,
    ): List<Pair<String, ByteArray>> {
        // Read as Dex2jar.doTranslate reads it.
        val dex = DexFileNode()
        val config = DexFileReader.SKIP_DEBUG or DexFileReader.DONT_SANITIZE_NAMES or
            (if (frames) DexFileReader.COMPUTE_FRAMES else 0)
        try {
            reader.accept(dex, config or DexFileReader.IGNORE_READ_EXCEPTION)
        } catch (e: Exception) {
            handler.handleFileException(e)
        }
        val nodes: List<DexClassNode> = dex.clzs.orEmpty()
        val localClasses = LocalClasses.of(nodes)
        val parents = HashMap<String, String>()
        for (node in nodes) node.superClass?.let { parents[internalName(node.className)] = internalName(it) }
        val converter = Converter(handler)
        val index = converter.index(dex)

        val output = arrayOfNulls<Pair<String, ByteArray>>(nodes.size)
        val failure = AtomicReference<Throwable>()
        val finished = CountDownLatch(nodes.size)
        // Classes the heap had no room for as they were written.
        val lost = ConcurrentLinkedQueue<Int>()

        fun write(i: Int) {
            try {
                val visitors = classWriters(frames, parents, handler, interfaces) { name, bytes -> output[i] = name to localClasses.fix(name, bytes) }
                converter.convert(dex, nodes[i], visitors, index)
            } catch (e: OutOfMemoryError) {
                // A giant method converting beside it can exhaust the heap, whatever this class's own size.
                lost += i
            } catch (t: Throwable) {
                failure.compareAndSet(null, t)
            } finally {
                finished.countDown()
            }
        }

        // Biggest classes first and, in each, biggest methods first, so the work still running at
        // the end is small. The last of a class's methods to be ready writes the class out.
        for (i in nodes.indices.sortedByDescending { nodes[it].codeSize() }) {
            val methods = nodes[i].methods.orEmpty().filter { it.codeNode != null }.sortedByDescending { it.codeSize() }
            if (methods.isEmpty()) {
                on.execute { write(i) }
                continue
            }
            val context = converter.context(nodes[i])
            val left = AtomicInteger(methods.size)
            for (method in methods) {
                on.execute {
                    try {
                        converter.prepare(method, context)
                    } finally {
                        // Even if preparing failed outright (out of memory): dex2jar then converts it.
                        if (left.decrementAndGet() == 0) write(i)
                    }
                }
            }
        }
        finished.await()
        again(lost.toList(), failedMethods, outOfMemory) { i ->
            // Its methods too: those written already are used up.
            val context = converter.context(nodes[i])
            nodes[i].methods.orEmpty().filter { it.codeNode != null }.forEach { converter.prepare(it, context) }
            val visitors = classWriters(frames, parents, handler, interfaces) { name, bytes -> output[i] = name to localClasses.fix(name, bytes) }
            converter.convert(dex, nodes[i], visitors, index)
        }
        // Like dex2jar, a class that fails outright fails the conversion.
        failure.get()?.let { throw it }
        return output.filterNotNull()
    }

    /**
     * The classes [lost] to a full heap, one after the other now that nothing converts beside them: an extension doesn't load
     * without any one of them. One there is still no room for is reported, and the rest kept.
     */
    internal fun again(lost: List<Int>, failedMethods: AtomicInteger, outOfMemory: AtomicBoolean, convert: (Int) -> Unit) {
        for (i in lost) {
            try {
                convert(i)
            } catch (e: OutOfMemoryError) {
                failedMethods.incrementAndGet()
                outOfMemory.set(true)
            }
        }
    }

    private fun DexClassNode.codeSize(): Int = methods.orEmpty().sumOf { it.codeSize() }

    private fun DexMethodNode.codeSize(): Int = codeNode?.stmts?.size ?: 0

    /**
     * dex2jar's pipeline as Dex2jar.doTranslate sets it up (dex2jar, Apache-2.0), with the slow part
     * of each method (building, optimising and lowering its IR) done ahead by [prepare], on any
     * thread: the converter and its transformers keep no state, and the class index is only read.
     * Converting the class then takes the prepared code where dex2jar would build it, so its own
     * error handling and size checks still apply.
     */
    private class Converter(handler: DexExceptionHandler) : ExDex2Asm(handler) {
        /** A method's code converted ahead, or why it could not be. */
        private class Prepared(val code: MethodNode?, val error: Throwable?) : IrMethod()

        /**
         * dex2jar names a class's hex decoding helpers the first time one of its methods needs
         * them; its methods now convert at once, so they share this and agree on the name.
         */
        class Context(className: String) : Dex2Asm.ClzCtx() {
            init {
                classDescriptor = className
            }

            @Synchronized
            override fun buildHexDecodeMethodName(x: String): String = super.buildHexDecodeMethodName(x)
        }

        private val contexts = ConcurrentHashMap<String, Context>()
        private val prepared = Collections.synchronizedMap(IdentityHashMap<DexMethodNode, Prepared>())

        /** Inner and outer class relations across the whole file; opaque outside this class. */
        fun index(dex: DexFileNode): Any = collectClzInfo(dex)

        fun context(node: DexClassNode): Context = contexts.getOrPut(node.className) { Context(node.className) }

        /** Converts [method]'s code ahead of its class, keeping any failure for dex2jar to report then. */
        fun prepare(method: DexMethodNode, context: Context) {
            prepared[method] = try {
                try {
                    convertCode(method, context, alone = false)
                } catch (e: OutOfMemoryError) {
                    // The estimate fell short: once more, with the whole budget to itself.
                    if (e.message == TOO_BIG) throw e
                    convertCode(method, context, alone = true)
                }
            } catch (t: Throwable) {
                Prepared(null, t)
            }
        }

        private fun convertCode(method: DexMethodNode, context: Context, alone: Boolean): Prepared {
            val ir = super.dex2ir(method)
            early(ir)
            return Memory.use(Memory.cost(ir), alone) {
                late(ir)
                val code = MethodNode(Opcodes.ASM9, method.access, method.method.name, method.method.desc, null, null)
                ir2j(ir, code, context)
                check(fits(code)) { TOO_LONG }
                Prepared(code, null)
            }
        }

        /** Whether a class file can hold [code]. dex2jar's own check misses it here, as its writer is behind another visitor. */
        private fun fits(code: MethodNode): Boolean {
            val size = CodeSizeEvaluator(null).also(code::accept)
            if (size.maxSize <= MOST_CODE || size.minSize > MOST_CODE) return size.maxSize <= MOST_CODE
            // Depends on its jumps: written to see, its constants as far into the pool as in any class.
            val writer = ClassWriter(0)
            writer.visit(Opcodes.V1_5, Opcodes.ACC_ABSTRACT, "Trial", null, "java/lang/Object", null)
            repeat(256) { writer.newConst(it) }
            code.accept(writer)
            return try { writer.toByteArray(); true } catch (e: MethodTooLargeException) { false }
        }

        @Suppress("UNCHECKED_CAST")
        fun convert(dex: DexFileNode, node: DexClassNode, visitors: ClassVisitorFactory, index: Any) =
            convertClass(dex, node, visitors, index as Map<String, Clz>)

        override fun dex2ir(methodNode: DexMethodNode): IrMethod {
            val ready = prepared.remove(methodNode) ?: return super.dex2ir(methodNode)
            // One giant method can run out of memory: an Error, which would take its whole class down. As an Exception,
            // dex2jar stands that method in with one that throws, and keeps the class.
            ready.error?.let { throw if (it is OutOfMemoryError) RuntimeException(it) else it }
            return ready
        }

        override fun optimize(irMethod: IrMethod) {
            if (irMethod is Prepared) return
            early(irMethod)
            Memory.use(Memory.cost(irMethod), alone = false) { late(irMethod) }
        }

        /** dex2jar's transforms up to taking the method out of SSA, which need little (120 MB for invokeMovieBox). */
        private fun early(irMethod: IrMethod) {
            T_CLEAN_LABEL.transform(irMethod)
            T_DEAD_CODE.transform(irMethod)
            COPIES.transform(irMethod)
            T_REMOVE_CONST.transform(irMethod)
            T_ZERO.transform(irMethod)
            if (T_NPE.transformReportChanged(irMethod)) {
                T_DEAD_CODE.transform(irMethod)
                COPIES.transform(irMethod)
                T_REMOVE_CONST.transform(irMethod)
            }
            T_NEW.transform(irMethod)
            T_FILL_ARRAY.transform(irMethod)
            T_AGG.transform(irMethod)
            T_MULTI_ARRAY.transform(irMethod)
            T_VOID_INVOKE.transform(irMethod)
            // Dead code found in unssa, clean up (pxb1988/dex2jar#477).
            T_DEAD_CODE.transform(irMethod)
            COPIES.transform(irMethod)
            T_REMOVE_CONST.transform(irMethod)
            T_TYPE.transform(irMethod)
        }

        /** The rest, whose analyses keep what is in use at every statement: see [Memory]. */
        private fun late(irMethod: IrMethod) {
            OUT_OF_SSA.transform(irMethod)
            // Dex2jar assigns registers before trimming handlers; Dex2Asm's default does the reverse.
            REGISTERS.transform(irMethod)
            T_TRIM_EX.transform(irMethod)
        }

        override fun ir2j(irMethod: IrMethod, mv: MethodVisitor, clzCtx: Dex2Asm.ClzCtx) {
            val shared = contexts[clzCtx.classDescriptor]
            if (irMethod is Prepared) {
                irMethod.code!!.accept(mv)
            } else {
                IR2JConverter().optimizeSynchronized(false).clzCtx(shared ?: clzCtx).ir(irMethod).asm(mv).convert()
            }
            // The class adds the helpers its context names, once all its methods are converted.
            shared?.hexDecodeMethodNamePrefix?.let { clzCtx.hexDecodeMethodNamePrefix = it }
        }
    }

    /**
     * Writes each class as Dex2jar.doTranslate does and hands its name and bytes to [done]. Notes
     * the Android types it uses as interfaces (implemented, or called through invokeinterface)
     * into [interfaces]: their stubs must be interfaces too, or the JVM rejects the class.
     */
    private fun classWriters(
        frames: Boolean,
        parents: Map<String, String>,
        handler: DexExceptionHandler,
        interfaces: MutableSet<String>,
        done: (String, ByteArray) -> Unit,
    ) = ClassVisitorFactory {
        val writer = if (frames) FramesWriter(parents) else ClassWriter(ClassWriter.COMPUTE_MAXS)
        val names = LambadaNameSafeClassAdapter(writer, true)
        fun note(internalName: String?) {
            val name = internalName?.replace('/', '.') ?: return
            if (PluginClassLoader.isStubbed(name)) interfaces += name
        }
        object : ClassVisitor(Opcodes.ASM9, names) {
            override fun visit(version: Int, access: Int, name: String?, signature: String?, superName: String?, types: Array<out String>?) {
                types?.forEach(::note)
                super.visit(version, access, name, signature, superName, types)
            }

            override fun visitMethod(access: Int, name: String?, descriptor: String?, signature: String?, exceptions: Array<out String>?): MethodVisitor? =
                object : MethodVisitor(Opcodes.ASM9, redirected(super.visitMethod(access, name, descriptor, signature, exceptions))) {
                    override fun visitMethodInsn(opcode: Int, owner: String?, name: String?, descriptor: String?, isInterface: Boolean) {
                        if (isInterface) note(owner)
                        super.visitMethodInsn(opcode, owner, name, descriptor, isInterface)
                    }
                }

            override fun visitEnd() {
                super.visitEnd()
                val bytes = try {
                    writer.toByteArray()
                } catch (e: Exception) {
                    handler.handleFileException(e)
                    return
                }
                done(names.className, bytes)
            }
        }
    }

    /** [next], with each of [REDIRECTS] sent to its stand-in on its way. */
    private fun redirected(next: MethodVisitor?): MethodVisitor = object : MethodVisitor(Opcodes.ASM9, next) {
        // CloudStream's app is built with Compose, which gives each class a hidden `$stable` number and makes a
        // plugin's classes read their base classes'. Nothing here uses it, and the app's stand-ins don't have it:
        // the same 0 Compose writes for "not known to be stable". Same stack, so frames stay as they are.
        override fun visitFieldInsn(opcode: Int, owner: String?, name: String?, descriptor: String?) {
            if (opcode == Opcodes.GETSTATIC && name == "\$stable" && descriptor == "I") super.visitInsn(Opcodes.ICONST_0)
            else super.visitFieldInsn(opcode, owner, name, descriptor)
        }
        // A server an extension opens is one that opens again when an iPhone took it away: made as the stand-in, a
        // ServerSocket everywhere else. Only constructors after a `new` here, not a subclass calling its own super.
        private var servers = 0
        override fun visitTypeInsn(opcode: Int, type: String?) {
            if (opcode == Opcodes.NEW && type == SERVER) { servers++; super.visitTypeInsn(opcode, KEPT_SERVER) }
            else super.visitTypeInsn(opcode, type)
        }
        override fun visitMethodInsn(opcode: Int, owner: String?, name: String?, descriptor: String?, isInterface: Boolean) {
            if (opcode == Opcodes.INVOKESPECIAL && owner == SERVER && name == "<init>" && servers > 0) {
                servers--
                super.visitMethodInsn(opcode, KEPT_SERVER, name, descriptor, isInterface)
                return
            }
            val target = REDIRECTS["$owner.$name$descriptor"]
            if (target == null) super.visitMethodInsn(opcode, owner, name, descriptor, isInterface)
            else super.visitMethodInsn(Opcodes.INVOKESTATIC, target.first, target.second, target.third, false)
        }
    }

    /** [bytes], a class, with its calls redirected ([REDIRECTS]); its frames are kept as they are. */
    private fun redirect(bytes: ByteArray): ByteArray {
        val writer = ClassWriter(0)
        ClassReader(bytes).accept(
            object : ClassVisitor(Opcodes.ASM9, writer) {
                override fun visitMethod(access: Int, name: String?, descriptor: String?, signature: String?, exceptions: Array<out String>?): MethodVisitor =
                    redirected(super.visitMethod(access, name, descriptor, signature, exceptions))
            },
            0,
        )
        return writer.toByteArray()
    }

    /**
     * The previous version's entry for the same file ([previous]), carried over into [dir]: its classes with
     * their calls redirected, its notes as they were. Converting again would cost what the first conversion
     * did (on iOS, seconds to minutes an extension); this is one pass over the classes. Null when there's
     * none, or it can't be read (the file is then converted).
     */
    private fun carryOver(previous: File, root: File, dir: File): Result? {
        val jar = File(previous, JAR)
        val meta = File(previous, META)
        if (!jar.isFile || !meta.isFile) return null
        val building = File(root, "${dir.name}.tmp${System.nanoTime()}")
        try {
            check(building.mkdirs()) { "cannot create the conversion cache at $building" }
            ZipFile(jar).use { zip ->
                ZipOutputStream(File(building, JAR).outputStream().buffered()).use { out ->
                    out.setLevel(1)
                    for (entry in zip.entries()) {
                        if (entry.isDirectory) continue
                        val bytes = zip.getInputStream(entry).use { it.readBytes() }
                        out.putNextEntry(ZipEntry(entry.name))
                        out.write(if (entry.name.endsWith(".class")) redirect(bytes) else bytes)
                        out.closeEntry()
                    }
                }
            }
            meta.copyTo(File(building, META))
            if (!building.renameTo(dir)) check(dir.isDirectory) { "cannot write the conversion cache at $dir" }
        } catch (e: Exception) {
            return null
        } finally {
            building.deleteRecursively()
            previous.deleteRecursively()
        }
        return cached(dir)
    }

    /** Stack map frames need common superclasses; the plugin's own classes come from [parents]. */
    private class FramesWriter(private val parents: Map<String, String>) : ClassWriter(COMPUTE_FRAMES) {
        override fun getCommonSuperClass(type1: String, type2: String): String {
            if (type1 == type2) return type1
            var a = type1
            val ancestors = hashSetOf(a)
            while (true) {
                a = parents[a] ?: break
                ancestors += a
            }
            var b = type2
            while (true) {
                b = parents[b] ?: break
                if (b in ancestors) return b
            }
            return try {
                super.getCommonSuperClass(a, b)
            } catch (t: Throwable) {
                // dex2jar answers java/util/Object here, a typo.
                "java/lang/Object"
            }
        }
    }

    /** Returns how many classes were written. */
    private fun writeJar(jar: File, classes: List<Pair<String, ByteArray>>): Int {
        val written = HashSet<String>()
        ZipOutputStream(jar.outputStream().buffered()).use { zip ->
            zip.setLevel(1)
            for ((name, bytes) in classes) {
                val entry = "$name.class"
                if (!written.add(entry)) continue
                zip.putNextEntry(ZipEntry(entry))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return written.size
    }

    /**
     * dex2jar writes a named local class (one declared inside a function) as a member of its outer
     * class and drops the method it is declared in, so the JVM sees no local class:
     * Class.getEnclosingMethod() is null and kotlin-reflect looks for a nested class that does not
     * exist. Plugins parse JSON into such classes, and Jackson builds Kotlin classes through
     * kotlin-reflect. This puts back what the DEX records about them.
     */
    private class LocalClasses(private val enclosingMethods: Map<String, Method>) {
        // A local class is only mentioned by the classes under the same outermost class.
        private val outermost = enclosingMethods.keys.mapTo(HashSet()) { it.substringBefore('$') }

        fun fix(className: String, bytes: ByteArray): ByteArray {
            if (className.substringBefore('$') !in outermost) return bytes
            val reader = ClassReader(bytes)
            val writer = ClassWriter(reader, 0)
            reader.accept(object : ClassVisitor(Opcodes.ASM9, writer) {
                override fun visit(
                    version: Int,
                    access: Int,
                    name: String,
                    signature: String?,
                    superName: String?,
                    interfaces: Array<String>?,
                ) {
                    super.visit(version, access, name, signature, superName, interfaces)
                    enclosingMethods[name]?.let { super.visitOuterClass(internalName(it.owner), it.name, it.desc) }
                }

                // A local class has no outer class in the InnerClasses table.
                override fun visitInnerClass(name: String, outerName: String?, innerName: String?, access: Int) =
                    super.visitInnerClass(name, if (name in enclosingMethods) null else outerName, innerName, access)
            }, 0)
            return writer.toByteArray()
        }

        companion object {
            /** Each named local class among [classes], by internal name, with the method it is declared in. */
            fun of(classes: List<DexClassNode>): LocalClasses {
                val found = HashMap<String, Method>()
                for (clz in classes) {
                    val annotations = clz.anns ?: continue
                    fun value(type: String, item: String): Any? =
                        annotations.firstOrNull { it.type == type }?.items?.firstOrNull { it.name == item }?.value
                    val method = value("Ldalvik/annotation/EnclosingMethod;", "value") as? Method ?: continue
                    // Anonymous classes (no name) already come out right.
                    if (value("Ldalvik/annotation/InnerClass;", "name") !is String) continue
                    found[internalName(clz.className)] = method
                }
                return LocalClasses(found)
            }
        }
    }

    private fun internalName(descriptor: String) = descriptor.removePrefix("L").removeSuffix(";")

    /** The highest DEX format version in the plugin, e.g. 35 for "dex\n035". */
    private fun dexVersion(cs3: File): Int = ZipFile(cs3).use { zip ->
        zip.entries().asSequence().filter { it.name.endsWith(".dex") }.maxOfOrNull { entry ->
            val header = zip.getInputStream(entry).use { it.readNBytes(8) }
            String(header, 4, 3, Charsets.US_ASCII).toIntOrNull() ?: 35
        } ?: 35
    }

    private var pruned = false

    /**
     * Once per run: deletes other versions' entries (the previous version's wait to be carried over), unused
     * entries and abandoned conversions.
     */
    @Synchronized
    private fun prune(cacheRoot: File, root: File) {
        if (pruned) return
        pruned = true
        // The previous version's entries wait to be carried over, each when its extension next loads.
        val previous = File(cacheRoot, "v${CACHE_VERSION - 1}")
        cacheRoot.listFiles { file -> file != root && file != previous }?.forEach { it.deleteRecursively() }
        val now = System.currentTimeMillis()
        val unused = now - UNUSED_DAYS * 24 * 60 * 60 * 1000
        val abandoned = now - 24 * 60 * 60 * 1000
        for (folder in listOf(root, previous)) {
            folder.listFiles()?.forEach { entry ->
                val stale = if (entry.name.contains(".tmp")) {
                    entry.lastModified() < abandoned
                } else {
                    File(entry, META).let { !it.isFile || it.lastModified() < unused }
                }
                if (stale) entry.deleteRecursively()
            }
        }
        if (previous.list()?.isEmpty() == true) previous.delete()
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
