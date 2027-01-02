@file:OptIn(ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)
package com.streamlah

import kotlinx.cinterop.*
import kotlinx.coroutines.*
import platform.AVFAudio.*
import platform.AudioToolbox.*
import platform.CoreAudioTypes.*
import platform.Foundation.*
import platform.darwin.NSObject
import kotlin.coroutines.resume

/** What the synthesizer tells as it goes: a sentence done, a word begun. */
private class Spoken(val done: () -> Unit, val word: (Int, Int) -> Unit) : NSObject(), AVSpeechSynthesizerDelegateProtocol {
    @ObjCSignatureOverride
    override fun speechSynthesizer(synthesizer: AVSpeechSynthesizer, didFinishSpeechUtterance: AVSpeechUtterance) = done()
    @ObjCSignatureOverride
    override fun speechSynthesizer(synthesizer: AVSpeechSynthesizer, didCancelSpeechUtterance: AVSpeechUtterance) = done()
    override fun speechSynthesizer(synthesizer: AVSpeechSynthesizer, willSpeakRangeOfSpeechString: CValue<NSRange>, utterance: AVSpeechUtterance) {
        willSpeakRangeOfSpeechString.useContents { word(location.toInt(), (location + length).toInt()) }
    }
}

/** Sound written into a file as AAC (ADTS) as it comes, in the first piece's own rate. */
private class AacFile(private val path: String) {
    private var file: ExtAudioFileRef? = null
    private var over = false
    private val lock = platform.Foundation.NSLock()
    fun add(b: AVAudioPCMBuffer): Boolean { lock.lock(); try {
        if (over) return false
        val from = b.format.streamDescription ?: return false
        if (file == null) file = memScoped {
            val to = alloc<AudioStreamBasicDescription>().apply { mSampleRate = from.pointed.mSampleRate; mFormatID = kAudioFormatMPEG4AAC; mChannelsPerFrame = from.pointed.mChannelsPerFrame; mFramesPerPacket = 1024u; mFormatFlags = 0u; mBytesPerPacket = 0u; mBytesPerFrame = 0u; mBitsPerChannel = 0u; mReserved = 0u }
            val made = alloc<ExtAudioFileRefVar>()
            val url = CFBridgingRetain(NSURL.fileURLWithPath(path)) as platform.CoreFoundation.CFURLRef?
            val ok = ExtAudioFileCreateWithURL(url, kAudioFileAAC_ADTSType, to.ptr, null, kAudioFileFlags_EraseFile, made.ptr)
            platform.CoreFoundation.CFRelease(url)
            if (ok != 0) return false
            if (ExtAudioFileSetProperty(made.value, kExtAudioFileProperty_ClientDataFormat, sizeOf<AudioStreamBasicDescription>().toUInt(), from) != 0) { ExtAudioFileDispose(made.value); return false }
            made.value
        }
        return ExtAudioFileWrite(file, b.frameLength, b.audioBufferList) == 0
    } finally { lock.unlock() } }
    /** Its last packets are written as it closes. */
    fun close() { lock.lock(); try { over = true; file?.let { ExtAudioFileDispose(it) }; file = null } finally { lock.unlock() } }
}

/** The iPhone's own voices, with the word being said. */
internal class IosVoice : Voice {
    private var waiting: CancellableContinuation<Unit>? = null
    private var words: ((Int, Int) -> Unit)? = null
    private val told = Spoken({ val c = waiting; waiting = null; if (c?.isActive == true) c.resume(Unit) }, { a, b -> words?.invoke(a, b) })
    private val synth = AVSpeechSynthesizer().also { it.delegate = told }

    override suspend fun voices(): List<VoiceChoice> = AVSpeechSynthesisVoice.speechVoices().mapNotNull { it as? AVSpeechSynthesisVoice }.map { v ->
        VoiceChoice(v.identifier, v.name, v.language, when (v.gender) { AVSpeechSynthesisVoiceGender.AVSpeechSynthesisVoiceGenderFemale -> true; AVSpeechSynthesisVoiceGender.AVSpeechSynthesisVoiceGenderMale -> false; else -> null },
            (v.quality.toInt() - 1).coerceIn(0, 2))
    }

    override suspend fun say(text: String, language: String?, rate: Float, voice: String?, onWord: (Int, Int) -> Unit) = withContext(Dispatchers.Main) {
        runCatching { AVAudioSession.sharedInstance().setCategory(AVAudioSessionCategoryPlayback, null) }
        val u = AVSpeechUtterance.speechUtteranceWithString(text)
        val here = NSLocale.preferredLanguages.firstOrNull() as? String
        (voiceFor(voices(), voice, language, here)?.let { AVSpeechSynthesisVoice.voiceWithIdentifier(it) } ?: language?.let { AVSpeechSynthesisVoice.voiceWithLanguage(it) })?.let { u.voice = it }
        // AVSpeechUtteranceDefaultSpeechRate is 0.5, and as fast as it goes 1.
        u.rate = (AVSpeechUtteranceDefaultSpeechRate * rate).coerceIn(AVSpeechUtteranceMinimumSpeechRate, AVSpeechUtteranceMaximumSpeechRate)
        words = onWord
        try {
            suspendCancellableCoroutine { c ->
                waiting = c
                c.invokeOnCancellation { synth.stopSpeakingAtBoundary(AVSpeechBoundary.AVSpeechBoundaryImmediate) }
                synth.speakUtterance(u)
            }
        } finally { words = null; waiting = null }
    }
    override val recordsAtOnce = 1
    override val ownPiece = 500
    override suspend fun usual(language: String) = AVSpeechSynthesisVoice.voiceWithLanguage((NSLocale.preferredLanguages.firstOrNull() as? String)?.takeIf { it.startsWith(language) } ?: language)?.identifier
        ?: voicesFor(voices().filter { "com.apple.voice." in it.id }, language, null).firstOrNull()?.id
    override val recordsAsleep = false
    /** Said into a file of AAC, not aloud, by a synthesizer of its own; it is told the sound is over by an empty piece. */
    override suspend fun record(text: String, voice: String): ByteArray {
        val v = AVSpeechSynthesisVoice.voiceWithIdentifier(voice) ?: throw IllegalStateException("There is no such voice")
        val path = NSTemporaryDirectory() + "said-" + NSUUID().UUIDString + ".aac"
        val file = AacFile(path); val done = CompletableDeferred<Boolean>()
        val writer = AVSpeechSynthesizer()
        try {
            withContext(Dispatchers.Main) {
                val u = AVSpeechUtterance.speechUtteranceWithString(text); u.voice = v
                writer.writeUtterance(u) { b ->
                    val pcm = b as? AVAudioPCMBuffer
                    if (pcm == null || pcm.frameLength == 0u) done.complete(true) else if (!done.isCompleted && !file.add(pcm)) done.complete(false)
                }
            }
            if (!done.await()) throw IllegalStateException("It gave no sound")
            file.close()
            return (NSData.dataWithContentsOfFile(path)?.let { d -> ByteArray(d.length.toInt()).also { o -> if (o.isNotEmpty()) o.usePinned { p -> platform.posix.memcpy(p.addressOf(0), d.bytes, d.length) } } } ?: ByteArray(0)).also { if (!isAdts(it)) throw IllegalStateException("It gave no sound") }
        } finally {
            withContext(NonCancellable + Dispatchers.Main) { writer.stopSpeakingAtBoundary(AVSpeechBoundary.AVSpeechBoundaryImmediate) }
            file.close(); NSFileManager.defaultManager.removeItemAtPath(path, null)
        }
    }
    override fun stop() { synth.stopSpeakingAtBoundary(AVSpeechBoundary.AVSpeechBoundaryImmediate) }
}
