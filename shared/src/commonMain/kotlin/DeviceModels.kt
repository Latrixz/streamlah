package com.streamlah

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A model that translates on the device itself ([Prefs.translator] "device"): downloaded once, from Hugging Face, else
 * ModelScope (the same file at both, Qwen's own; never our R2, whose room is the releases'). [bytes] and [sha256] are the
 * file's, as Hugging Face lists them; [memory] the device's (in GB as it is sold) it needs, [best] where it is the one to have.
 */
enum class DeviceModel(val id: String, val label: String, val repo: String, val file: String, val bytes: Long, val sha256: String,
                       val memory: Int, val best: Int, val speed: Int, val quality: Int) {
    Small("qwen3-1.7b", "Qwen3 1.7B", "Qwen/Qwen3-1.7B-GGUF", "Qwen3-1.7B-Q8_0.gguf", 1_834_426_016,
        "061b54daade076b5d3362dac252678d17da8c68f07560be70818cace6590cb1a", memory = 4, best = 4, speed = 3, quality = 2),
    Medium("qwen3-4b", "Qwen3 4B", "Qwen/Qwen3-4B-GGUF", "Qwen3-4B-Q4_K_M.gguf", 2_497_280_256,
        "7485fe6f11af29433bc51cab58009521f205840f5b4ae3a32fa7f92e8534fdf5", memory = 6, best = 8, speed = 2, quality = 3),
    Large("qwen3-8b", "Qwen3 8B", "Qwen/Qwen3-8B-GGUF", "Qwen3-8B-Q4_K_M.gguf", 5_027_783_488,
        "d98cdcbd03e17ce47681435b5150e34c1417f50b5c0019dd560e4882c5745785", memory = 12, best = 12, speed = 1, quality = 3);

    /** Where it is fetched from, in turn: one that fails gives way to the next, which goes on from the same byte. */
    val sources get() = listOf("https://huggingface.co/$repo/resolve/main/$file", "https://modelscope.cn/models/$repo/resolve/master/$file")

    companion object { fun of(id: String?) = entries.firstOrNull { it.id == id } }
}

/** How much memory a device has, in GB as it is sold (4, 6, 8, 12, 16…): what the system says is a little less. 0 where it isn't told. */
fun soldMemory(bytes: Long): Int {
    if (bytes <= 0) return 0
    val gib = bytes / 1_073_741_824.0
    return listOf(1, 2, 3, 4, 6, 8, 12, 16, 18, 24, 32, 36, 48, 64, 96, 128, 192, 256).firstOrNull { it >= gib - 0.05 } ?: gib.toInt()
}

/** How a model fits a device. */
enum class ModelFit { Best, Fits, Slower, TooBig }

/**
 * How [m] fits a device with [memory] GB: too big where it hasn't what [m] needs; the best the one it has the most memory for
 * (a phone's no bigger than 4B, as 8B is too slow there); slower where it runs but a smaller one is best.
 */
fun modelFit(m: DeviceModel, memory: Int, phone: Boolean): ModelFit {
    if (memory < m.memory) return ModelFit.TooBig
    val best = bestModel(memory, phone)
    return when { m == best -> ModelFit.Best; best != null && m.ordinal > best.ordinal -> ModelFit.Slower; else -> ModelFit.Fits }
}

fun bestModel(memory: Int, phone: Boolean): DeviceModel? =
    DeviceModel.entries.filter { memory >= it.best && (!phone || it != DeviceModel.Large) }.lastOrNull()

/** How a download stands: [got] bytes of the model's; [why] where it waits or stopped. */
data class ModelFetch(val got: Long, val why: ModelWhy? = null, val checking: Boolean = false)

/** What a download waits for, or why it stopped. */
enum class ModelWhy { Wifi, Room, Damaged, Failed, Paused }

/** What [Models] keeps: the model chosen here (each device its own) and those being fetched, to go on with when the app opens again. */
@Serializable
private data class ModelsKept(val chosen: String? = null, val fetching: List<String> = emptyList(), val mobile: List<String> = emptyList())

/** Raised by a [DeviceAi] where the device hasn't the memory free to run a model just now (other apps hold it). */
class DeviceShort : Exception("Not enough memory free")
/** The engine or the model's file isn't there (taken away, deleted). */
class DeviceCant : Exception("Can't run here")

/**
 * What runs a model on the device: asked as OpenAI's chat completions are ([aiAsk]), it answers as they do. Null on a platform
 * that has none ([Platform.deviceAi]).
 */
interface DeviceAi {
    /** [ask] answered by the model in the file [path], as OpenAI's answer; throws [DeviceShort] where memory is short. */
    suspend fun chat(path: String, ask: String): String
    /** Its memory given back: the model is read again the next time. */
    fun free() {}
    /** Bytes still to download before it runs (Android's engine, fetched with the first model); 0 where it is here. */
    val needs: Long get() = 0
    /** That download, [told] the bytes so far (false: stop); true once it is here. */
    suspend fun fetchEngine(told: (Long) -> Boolean): Boolean = true
}

/** Room kept beyond a model's size, so the device is never filled to its last byte. */
const val MODEL_SPARE = 300_000_000L
private const val MODELS_KEPT = "models.json"
private val modelsJson = Json { ignoreUnknownKeys = true }

/**
 * The models of this device: which are here, which is chosen, and their downloads, with what each waits for: Wi-Fi (Only over
 * Wi-Fi, or asked to wait), room, or a file found damaged (fetched again once). A download cut off goes on from where it was,
 * on the next source where one fails, and when the app opens again.
 */
class Models(private val store: Store, private val platform: Platform, private val scope: CoroutineScope) {
    /** In GB as it is sold; 0 where it isn't told. */
    val memory = soldMemory(platform.memoryBytes)
    /** A phone or tablet: no 8B as the best, as it is too slow there. */
    val phone get() = platform.hasTouch && !platform.isTv
    /** Whether a model can run here: an engine, and memory for the smallest. */
    val runs get() = platform.deviceAi != null && memory >= DeviceModel.Small.memory
    var here by mutableStateOf<Set<DeviceModel>>(emptySet()); private set
    var fetching by mutableStateOf<Map<DeviceModel, ModelFetch>>(emptyMap()); private set
    var chosen by mutableStateOf<DeviceModel?>(null); private set
    private val jobs = HashMap<DeviceModel, Job>()
    /** Those that may go over mobile data (asked, and said yes). */
    private val mobile = HashSet<DeviceModel>()

    /** Where [m] is kept here: beside the app's data, its download beside it as .part. */
    fun path(m: DeviceModel) = (platform.dataPath("models") ?: "models") + "/" + m.file
    fun fit(m: DeviceModel) = modelFit(m, memory, phone)
    val best get() = bestModel(memory, phone)
    /** The one that translates: the one chosen, else the best of those here. */
    val inUse get() = chosen?.takeIf { it in here } ?: here.maxByOrNull { if (fit(it) == ModelFit.Best) 10 else -it.ordinal }

    /** As the person's own AI is: asked as it is ([aiOnce]), by [DeviceAi] where its address is [DEVICE]. Null where none is here. */
    fun asAi(): OwnAi? = inUse?.takeIf { runs }?.let { OwnAi(DEVICE, it.label, path(it)) }

    suspend fun load() {
        here = DeviceModel.entries.filter { platform.fileThere(path(it)) }.toSet()
        val k = platform.read(MODELS_KEPT)?.let { runCatching { modelsJson.decodeFromString<ModelsKept>(it) }.getOrNull() } ?: ModelsKept()
        chosen = DeviceModel.of(k.chosen)
        k.mobile.mapNotNullTo(mobile) { DeviceModel.of(it) }
        // Those being fetched as the app closed go on, from where they were.
        k.fetching.mapNotNull { DeviceModel.of(it) }.filter { it !in here }.forEach { fetch(it) }
        // A model here whose engine isn't (an update brought another): fetched again, quietly, as the downloads' rules say.
        if (here.isNotEmpty() && engineNeeds > 0) scope.launch {
            while (platform.metered && store.prefs.downloadWifi) delay(30_000)
            repeat(3) { if (runCatching { platform.deviceAi?.fetchEngine { true } }.getOrNull() == true) return@launch; delay(60_000) }
        }
    }

    private suspend fun keep() = platform.write(MODELS_KEPT, modelsJson.encodeToString(ModelsKept.serializer(),
        ModelsKept(chosen?.id, fetching.keys.map { it.id }, mobile.map { it.id })))

    /** Room it still needs here (what is left of it, and [MODEL_SPARE]), and how much is free; free is -1 where it can't be told. */
    fun room(m: DeviceModel): Pair<Long, Long> {
        val got = fetching[m]?.got ?: 0L
        return (m.bytes - got + engineNeeds + MODEL_SPARE) to platform.freeBytes(path(DeviceModel.Small).substringBeforeLast('/'))
    }
    private val engineNeeds get() = platform.deviceAi?.needs ?: 0L
    fun roomFor(m: DeviceModel) = room(m).let { (need, free) -> free < 0 || free >= need }

    /** Downloads [m], over mobile data too where [overMobile]; one going already is left to go. */
    fun download(m: DeviceModel, overMobile: Boolean = false) {
        if (overMobile) mobile += m
        if (m in here || jobs[m]?.isActive == true) return
        fetch(m)
    }

    /** Over mobile data after all, where it waits for Wi-Fi. */
    fun useMobile(m: DeviceModel) { mobile += m; jobs.remove(m)?.cancel(); fetch(m) }

    fun pause(m: DeviceModel) { jobs.remove(m)?.cancel(); set(m) { it.copy(why = ModelWhy.Paused) } }
    /** Pause in the notification: every one downloading. */
    fun pauseAll() { fetching.filter { it.value.why == null }.keys.forEach(::pause); scope.launch { keep(); told() } }

    /** Stopped: what was downloaded is deleted. */
    fun stop(m: DeviceModel) {
        jobs.remove(m)?.cancel(); mobile -= m
        fetching = fetching - m
        scope.launch { platform.delete(path(m) + ".part"); keep(); told() }
    }

    fun delete(m: DeviceModel) {
        stop(m)
        platform.deviceAi?.free()
        here = here - m
        if (chosen == m) chosen = null
        scope.launch { platform.delete(path(m)); keep() }
        if (here.isEmpty() && store.prefs.translator == DEVICE) store.setPrefs { it.copy(translator = "") }
    }

    /** [m] translates, on this device. */
    fun use(m: DeviceModel) {
        if (m !in here) return
        if (chosen != m) platform.deviceAi?.free()
        chosen = m
        scope.launch { keep() }
        if (store.prefs.translator != DEVICE) store.setPrefs { it.copy(translator = DEVICE) }
    }

    private fun set(m: DeviceModel, f: (ModelFetch) -> ModelFetch) { fetching = fetching + (m to f(fetching[m] ?: ModelFetch(0))) }

    /** The download's notification, beside the downloads' own ([Downloads] tells it when none of theirs go). */
    val busy: Pair<String, Float>? get() = fetching.entries.firstOrNull { it.value.why == null }?.let { (m, f) -> tr("Downloading {1}", m.label) to f.got.toFloat() / m.bytes }
    private fun told() = store.downloads.tellBusy()

    private fun fetch(m: DeviceModel) {
        jobs[m]?.cancel()
        set(m) { it.copy(why = null) }
        jobs[m] = scope.launch {
            keep()
            try { fetchNow(m) } catch (e: CancellationException) { throw e } catch (e: Throwable) {
                platform.note("models: ${m.id} failed: ${e.message}"); set(m) { it.copy(why = ModelWhy.Failed, checking = false) }
            } finally { told() }
        }
    }

    private fun waitsForWifi(m: DeviceModel) = platform.metered && m !in mobile && store.prefs.downloadWifi

    private suspend fun fetchNow(m: DeviceModel) {
        val part = path(m) + ".part"
        var damaged = false
        var source = 0
        var failures = 0
        while (true) {
            // Only over Wi-Fi, or asked to wait for it: waited for, looked at every few seconds.
            while (waitsForWifi(m)) { set(m) { it.copy(why = ModelWhy.Wifi) }; told(); delay(5_000) }
            set(m) { it.copy(why = null) }
            val (need, free) = room(m)
            if (free in 0 until need) { set(m) { it.copy(why = ModelWhy.Room) }; keep(); return }
            // What runs it, first, where it comes apart from the app (Android's, 13 MB): failing, it is said as the model's download.
            if (engineNeeds > 0) {
                var off = false
                val ok = try { platform.deviceAi?.fetchEngine { off = waitsForWifi(m); !off } ?: false } catch (e: CancellationException) { throw e } catch (e: Throwable) { false }
                if (off) continue
                if (!ok) { failures++; if (failures >= 3) { set(m) { it.copy(why = ModelWhy.Failed) }; return }; delay(2_000L * failures); continue }
            }
            var off = false
            val got = try {
                platform.fetchTo(m.sources[source % m.sources.size], part, m.bytes) { n ->
                    set(m) { it.copy(got = n) }; told()
                    // Gone over to mobile data while it went (Only over Wi-Fi): it stops, and waits.
                    if (waitsForWifi(m)) { off = true; false } else true
                }
            } catch (e: CancellationException) { throw e } catch (e: Throwable) {
                platform.note("models: ${m.id} from ${m.sources[source % m.sources.size]}: ${e.message}")
                val left = platform.freeBytes(path(DeviceModel.Small).substringBeforeLast('/'))
                if (left in 0 until 50_000_000L) { set(m) { it.copy(why = ModelWhy.Room) }; keep(); return }
                // Another source, from the same byte; both failing three times over, it stops.
                source++; failures++
                if (failures >= 6) { set(m) { it.copy(why = ModelWhy.Failed) }; return }
                delay(2_000L * failures); continue
            }
            if (off) continue
            if (got < m.bytes) { source++; failures++; if (failures >= 6) { set(m) { it.copy(why = ModelWhy.Failed) }; return }; continue }
            set(m) { it.copy(got = m.bytes, checking = true) }
            if (platform.sha256Of(part)?.lowercase() == m.sha256) {
                if (!platform.moveFile(part, path(m))) { set(m) { it.copy(why = ModelWhy.Failed, checking = false) }; return }
                fetching = fetching - m; here = here + m; mobile -= m
                // The first one here translates once it is chosen; one that comes while another is chosen waits to be.
                keep()
                return
            }
            // Damaged on the way: fetched again once, from the next source; then said.
            platform.delete(part)
            set(m) { ModelFetch(0, checking = false) }
            if (damaged) { set(m) { it.copy(why = ModelWhy.Damaged) }; return }
            damaged = true; source++
        }
    }
}

/** [Prefs.translator] for a model on this device, and [OwnAi.address] for it. */
const val DEVICE = "device"
