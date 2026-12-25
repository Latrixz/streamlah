package com.streamlah

import android.content.Context
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player as Media3Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.*
import java.io.File

/** A sound behind a novel: a small player of its own, which asks for no audio focus, so music (this app's or another's) plays on. */
internal class AndroidLoop private constructor(private val exo: ExoPlayer) : SoundLoop {
    private val scope = MainScope()
    override fun volume(v: Float) { scope.launch(Dispatchers.Main.immediate) { exo.volume = v } }
    override fun stop() { scope.launch(Dispatchers.Main.immediate) { exo.release(); scope.cancel() } }

    companion object {
        suspend fun of(context: Context, name: String, sound: ByteArray): SoundLoop {
            val file = withContext(Dispatchers.IO) { kept(File(context.cacheDir, "ambience"), name, sound) }
            return withContext(Dispatchers.Main) {
                AndroidLoop(ExoPlayer.Builder(context).build().apply {
                    setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SONIFICATION).build(), false)
                    volume = 0f; repeatMode = Media3Player.REPEAT_MODE_ONE
                    setMediaItem(MediaItem.fromUri(Uri.fromFile(file))); prepare(); play()
                })
            }
        }
    }
}
