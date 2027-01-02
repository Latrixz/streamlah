package com.streamlah

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import java.util.Locale
import kotlin.coroutines.resume

/** Android's own voice (the one chosen in its settings), with the word being said where it tells it (Android 8 and later). */
internal class AndroidVoice(private val context: Context) : Voice {
    private var tts: TextToSpeech? = null
    private var ready: CompletableDeferred<Boolean>? = null
    private val waiting = HashMap<String, CancellableContinuation<Unit>>()
    private var words: ((Int, Int) -> Unit)? = null
    private var seq = 0

    private suspend fun engine(): TextToSpeech? {
        tts?.let { if (ready?.await() == true) return it }
        val r = CompletableDeferred<Boolean>().also { ready = it }
        val t = withContext(Dispatchers.Main) { TextToSpeech(context.applicationContext) { r.complete(it == TextToSpeech.SUCCESS) } }
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) {}
            override fun onDone(id: String) { synchronized(waiting) { waiting.remove(id) }?.resume(Unit) }
            @Deprecated("Deprecated in Java") override fun onError(id: String) { synchronized(waiting) { waiting.remove(id) }?.resume(Unit) }
            override fun onError(id: String, code: Int) { synchronized(waiting) { waiting.remove(id) }?.resume(Unit) }
            override fun onStop(id: String, interrupted: Boolean) { synchronized(waiting) { waiting.remove(id) }?.resume(Unit) }
            override fun onRangeStart(id: String, start: Int, end: Int, frame: Int) { words?.invoke(start, end) }
        })
        tts = t
        return if (withTimeoutOrNull(8000) { r.await() } == true) t else null
    }

    /** Its voices, those it has on the device first; Android doesn't say which are a woman's or a man's. */
    override suspend fun voices(): List<VoiceChoice> {
        val t = engine() ?: return emptyList()
        return runCatching { t.voices.orEmpty() }.getOrDefault(emptySet()).filter { !it.isNetworkConnectionRequired && android.speech.tts.TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }.map { v ->
            // "en-us-x-tpf-local": its place and its own short name.
            val own = v.name.substringAfter("-x-", "").substringBefore('-').uppercase().ifEmpty { v.name }
            VoiceChoice(v.name, v.locale.getDisplayCountry().ifEmpty { v.locale.displayName } + " " + own, v.locale.toLanguageTag(), null, if (v.quality >= android.speech.tts.Voice.QUALITY_VERY_HIGH) 2 else if (v.quality >= android.speech.tts.Voice.QUALITY_HIGH) 1 else 0)
        }
    }

    override suspend fun say(text: String, language: String?, rate: Float, voice: String?, onWord: (Int, Int) -> Unit) {
        val t = engine() ?: return
        val chosen = voice?.let { id -> runCatching { t.voices?.firstOrNull { it.name == id } }.getOrNull() }
        if (chosen != null) { if (t.voice?.name != chosen.name) t.voice = chosen }
        else language?.let { l -> val loc = Locale.forLanguageTag(l); if (t.isLanguageAvailable(loc) >= TextToSpeech.LANG_AVAILABLE && t.voice?.locale?.language != loc.language) t.language = loc }
        t.setSpeechRate(rate)
        words = onWord
        val id = "u${++seq}"
        try {
            suspendCancellableCoroutine { c ->
                synchronized(waiting) { waiting[id] = c }
                c.invokeOnCancellation { synchronized(waiting) { waiting.remove(id) }; t.stop() }
                if (t.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), id) != TextToSpeech.SUCCESS) synchronized(waiting) { waiting.remove(id) }?.resume(Unit)
            }
        } finally { words = null }
    }

    // Into files by a connection to the engine of its own: stopping what is read aloud doesn't stop it. The engine says one thing at a time;
    // on a slow TV (Cortex-A53, 2027-01-01) about three times as fast as it is heard, and making it smaller takes a quarter as long again: two overlap.
    override val recordsAtOnce = 2
    override val ownPiece = 500
    private var keeper: TextToSpeech? = null
    private val writing = java.util.concurrent.ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val one = kotlinx.coroutines.sync.Mutex()
    private suspend fun keeper(): TextToSpeech? {
        keeper?.let { return it }
        val r = CompletableDeferred<Boolean>()
        val t = withContext(Dispatchers.Main) { TextToSpeech(context.applicationContext) { r.complete(it == TextToSpeech.SUCCESS) } }
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) {}
            override fun onDone(id: String) { writing.remove(id)?.complete(true) }
            @Deprecated("Deprecated in Java") override fun onError(id: String) { writing.remove(id)?.complete(false) }
            override fun onError(id: String, code: Int) { writing.remove(id)?.complete(false) }
            override fun onStop(id: String, interrupted: Boolean) { writing.remove(id)?.complete(false) }
        })
        if (withTimeoutOrNull(8000) { r.await() } != true) { t.shutdown(); return null }
        keeper = t; return t
    }
    override suspend fun record(text: String, voice: String): ByteArray = withContext(Dispatchers.IO) {
        val f = java.io.File.createTempFile("said", ".wav", context.cacheDir)
        try {
            one.withLock { say(text, voice, f) }
            // The next piece is said while this one is made smaller.
            val b = f.readBytes(); aacOf(b, wavIn(b) ?: throw java.io.IOException("It gave no sound"))
        } finally { f.delete() }
    }
    private suspend fun say(text: String, voice: String, f: java.io.File) {
        val t = keeper() ?: throw java.io.IOException("There is no voice")
        val id = "k" + f.name; val done = CompletableDeferred<Boolean>().also { writing[id] = it }
        var well = false
        try {
            if (t.voice?.name != voice) t.voice = t.voices?.firstOrNull { it.name == voice } ?: throw java.io.IOException("There is no such voice")
            t.setSpeechRate(1f)
            if (t.synthesizeToFile(text, Bundle(), f, id) != TextToSpeech.SUCCESS || !done.await()) throw java.io.IOException("It gave no sound")
            well = true
        } finally {
            writing.remove(id)
            // The engine may have gone (updated, or stopped by the system): connected to anew.
            if (!well) { keeper = null; runCatching { t.stop(); t.shutdown() } }
        }
    }

    override fun stop() { tts?.stop() }
    override fun more() = runCatching { context.startActivity(android.content.Intent("com.android.settings.TTS_SETTINGS").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); true }.getOrDefault(false)
}

/** A WAV's sound as AAC (the device's own encoder), each packet with its head ([adtsHead]). */
internal suspend fun aacOf(b: ByteArray, w: Wav): ByteArray {
    val mime = MediaFormat.MIMETYPE_AUDIO_AAC
    val codec = MediaCodec.createEncoderByType(mime)
    try {
        codec.configure(MediaFormat.createAudioFormat(mime, w.rate, w.channels).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            // As much as speech at its rate has use of.
            setInteger(MediaFormat.KEY_BIT_RATE, (w.rate * 3 / 2).coerceIn(24_000, 48_000) * w.channels); setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        val out = java.io.ByteArrayOutputStream(w.size / 8); val info = MediaCodec.BufferInfo(); var at = 0; var fed = false; val frame = 2 * w.channels
        while (true) {
            currentCoroutineContext().ensureActive()
            if (!fed) codec.dequeueInputBuffer(2000).let { i -> if (i >= 0) {
                val into = codec.getInputBuffer(i)!!; val n = minOf(into.remaining(), w.size - at).let { it - it % frame }
                into.put(b, w.at + at, n); val us = at.toLong() / frame * 1_000_000 / w.rate; at += n; fed = at >= w.size
                codec.queueInputBuffer(i, 0, n, us, if (fed) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
            } }
            val o = codec.dequeueOutputBuffer(info, 2000)
            if (o < 0) continue
            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                val p = ByteArray(info.size); codec.getOutputBuffer(o)!!.apply { position(info.offset); get(p) }
                out.write(adtsHead(w.rate, w.channels, p.size)); out.write(p)
            }
            codec.releaseOutputBuffer(o, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return out.toByteArray()
        }
    } finally { runCatching { codec.stop() }; codec.release() }
}
