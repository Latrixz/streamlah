package com.streamlah

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.app.PendingIntent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.media3.common.*
import androidx.media3.common.Player as Media3Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import android.graphics.Bitmap
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Size
import coil3.toBitmap
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.*

/**
 * Music on Android: its own ExoPlayer, in a media session of a foreground service (MusicService), so it goes on with the
 * app out of sight and shows in the notification, on the lock screen, to headphones' buttons, a watch and a car. Two
 * songs are in the player at once, so one follows the other without a gap. Next and Previous pressed there come to the
 * app's queue. The player is only touched on the main thread; what it says is read there a few times a second.
 * It reaches songs and stations through the app's own [client]: its Secure DNS, and on Android before 7.1 the newer
 * certificate authorities (Let's Encrypt's), without which a TV on Android 6 couldn't play many radio stations.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class AndroidAudio(private val context: Context, private val client: okhttp3.OkHttpClient, /** The one the session and the phone hear of, where two play beside each other ([BlendedOut]). */ @Volatile private var leads: Boolean = true) : AudioOut {
    override var events: AudioEvents? = null
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var pos = 0L; @Volatile private var dur = 0L; @Volatile private var going = false; @Volatile private var waiting = false
    @Volatile private var kind: SoundIs? = null
    private var live = false
    private var controller: Any? = null

    private val spoken = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build()
    /** The one that leads has the phone's sound asked for it: the other first gives it up, or it would be stopped as another app is. */
    override fun lead(on: Boolean) { leads = on; main.post { if (made.isInitialized()) exo.setAudioAttributes(spoken, on); if (on) { MusicService.audio = this; MusicService.leads(shown) } } }
    /** Sent on to what follows by [hop]: a song that followed, not one chosen. */
    private var hopping = false
    override fun hop() = main.post { if (exo.mediaItemCount > exo.currentMediaItemIndex + 1) { hopping = true; exo.seekToNextMediaItem() } }.let {}
    override fun ready(s: MusicStream, about: NowPlaying?) = main.post { live = false; shaper.from = 0; shaper.moved = true; exo.setMediaItem(item(s, about)); exo.playWhenReady = false; exo.prepare(); dur = 0; pos = 0; waiting = true; going = false }.let {}
    /** How songs are reached, by what plays and by what only listens ([hear]). */
    private val asked by lazy {
        val http = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(client).setUserAgent("StreamLah/$APP_VERSION")
        // Each one's own headers (an audiobook's Referer), asked with it and with what it leads to (an HLS list's parts).
        androidx.media3.datasource.ResolvingDataSource.Factory(androidx.media3.datasource.DefaultDataSource.Factory(context, http)) { spec ->
            val h = headers[spec.uri.toString()] ?: headers.entries.lastOrNull { spec.uri.host != null && Uri.parse(it.key).host == spec.uri.host }?.value
            // YouTube sends the whole of a song at once where a part of it is asked for, and a file asked for whole (as Media3 asks at its start) barely as fast as it plays, or breaks it off.
            val whole = spec.position == 0L && spec.length == C.LENGTH_UNSET.toLong() && spec.uri.host.orEmpty().endsWith(".googlevideo.com")
            val all = h.orEmpty() + if (whole) mapOf("Range" to "bytes=0-") else emptyMap()
            if (all.isEmpty()) spec else spec.withAdditionalHeaders(all)
        }
    }
    private val made = lazy {
        // Songs' equaliser and effects, in the path of the sound always: with none on it passes as it came.
        val renderers = object : androidx.media3.exoplayer.DefaultRenderersFactory(context) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): androidx.media3.exoplayer.audio.AudioSink =
                androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf(shaper)).setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams).build()
        }
        ExoPlayer.Builder(context, renderers).setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(asked))
            .setAudioAttributes(spoken, leads)
            .setHandleAudioBecomingNoisy(true).setWakeMode(C.WAKE_MODE_NETWORK).build().apply {
                addListener(object : Media3Player.Listener {
                    override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                        val hopped = hopping && reason == Media3Player.MEDIA_ITEM_TRANSITION_REASON_SEEK; if ((hopped || reason == Media3Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) && currentMediaItemIndex > 0) { hopping = false; removeMediaItems(0, currentMediaItemIndex); events?.followed() }
                    }
                    // Where the beat's count of the sound stands in the song: anew after a move, on from the last song's end after a song that follows.
                    override fun onPositionDiscontinuity(was: Media3Player.PositionInfo, now: Media3Player.PositionInfo, reason: Int) { if (reason == Media3Player.DISCONTINUITY_REASON_AUTO_TRANSITION) shaper.from += was.positionMs - now.positionMs else { shaper.from = -now.positionMs; shaper.moved = true } }
                    override fun onPlaybackStateChanged(state: Int) { if (state == Media3Player.STATE_ENDED) events?.ended() }
                    override fun onPlayerError(error: PlaybackException) { android.util.Log.w("StreamLah", "Music: ${error.errorCodeName}", error); events?.failed(null) }
                    // The home screen's Music widgets: what plays, and whether it plays.
                    override fun onIsPlayingChanged(isPlaying: Boolean) { if (leads) told() }
                    override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) { if (leads) told() }
                })
            }
    }
    /** Made when something is first played: not for a widget's asking. */
    private val exo: ExoPlayer by made

    /** What the session shows and is pressed: Next and Previous are the app's queue's. */
    internal val shown: Media3Player by lazy {
        object : ForwardingPlayer(exo) {
            override fun getAvailableCommands(): Media3Player.Commands = super.getAvailableCommands().buildUpon().addAll(Media3Player.COMMAND_SEEK_TO_NEXT, Media3Player.COMMAND_SEEK_TO_PREVIOUS, Media3Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Media3Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM).build()
            override fun isCommandAvailable(command: Int) = command in listOf(Media3Player.COMMAND_SEEK_TO_NEXT, Media3Player.COMMAND_SEEK_TO_PREVIOUS, Media3Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Media3Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM) || super.isCommandAvailable(command)
            override fun seekToNext() { events?.remote(Remote.Next) }
            override fun seekToNextMediaItem() { events?.remote(Remote.Next) }
            override fun seekToPrevious() { events?.remote(Remote.Previous) }
            override fun seekToPreviousMediaItem() { events?.remote(Remote.Previous) }
            override fun stop() { events?.remote(Remote.Stop) }
        }
    }

    init { if (leads) MusicService.audio = this; tick() }

    private fun tick() {
        main.postDelayed({
            if (MusicService.audio === this || !leads) {
                if (made.isInitialized()) runCatching { pos = exo.currentPosition; dur = exo.duration.takeIf { it != C.TIME_UNSET } ?: 0; going = exo.isPlaying; waiting = exo.playbackState == Media3Player.STATE_BUFFERING || exo.playWhenReady && exo.playbackState == Media3Player.STATE_IDLE
                    quiet = flow.trim && going && shaper.quietAt(pos)
                    kind = exo.audioFormat?.let { f -> (f.sampleMimeType ?: f.codecs)?.let { SoundIs(it, f.bitrate.coerceAtLeast(0), f.sampleRate.coerceAtLeast(0)) } } }
                tick()
            }
        }, 250)
    }

    /** The headers of what was given to play, by its address. */
    private val headers = java.util.concurrent.ConcurrentHashMap<String, Map<String, String>>()
    private fun item(s: MusicStream, n: NowPlaying?) = MediaItem.Builder().setUri(Uri.parse(s.url).also { if (s.headers.isNotEmpty()) headers[s.url] = s.headers }).setMediaMetadata(MediaMetadata.Builder().apply {
        n?.let { setTitle(it.title); setArtist(it.artist); setAlbumTitle(it.album); it.art?.let { a -> setArtworkUri(Uri.parse(a)) }; setIsPlayable(true) }
    }.build()).build()

    override val hears get() = true
    override suspend fun hear(s: MusicStream, ear: Ear) = withContext(Dispatchers.Main) { hearQuietly(context, androidx.media3.exoplayer.source.DefaultMediaSourceFactory(asked).createMediaSource(item(s, null)), 0, Long.MAX_VALUE, ear) }

    /** The service started, by a controller of the session: Media3 keeps it in the foreground while music plays. */
    private fun connect() {
        if (controller != null) return
        controller = runCatching { MediaController.Builder(context, SessionToken(context, ComponentName(context, MusicService::class.java))).buildAsync() }.getOrNull()
    }

    override fun open(s: MusicStream, startMs: Long, live: Boolean, about: NowPlaying) = main.post {
        this.live = live; connect(); shaper.from = if (live) 0 else -startMs; shaper.moved = true
        exo.setMediaItem(item(s, about), if (live) 0 else startMs)
        exo.prepare(); exo.play()
        waiting = true; going = false
    }.let {}

    override fun follow(s: MusicStream?, about: NowPlaying?) = main.post {
        val at = exo.currentMediaItemIndex
        if (exo.mediaItemCount > at + 1) exo.removeMediaItems(at + 1, exo.mediaItemCount)
        if (s != null && !live) exo.addMediaItem(item(s, about))
    }.let {}

    private fun told() { main.removeCallbacks(tell); main.postDelayed(tell, 300) }
    private val tell = Runnable { runCatching { HomeWidgets.musicChanged(context) } }

    /** What the Music widget shows; null with nothing in the player. Only on the main thread. */
    internal class Shown(val title: String, val artist: String?, val art: String?, val playing: Boolean, val live: Boolean)
    internal fun nowShown(): Shown? = runCatching {
        if (!made.isInitialized() || exo.mediaItemCount == 0) return null
        val m = exo.mediaMetadata
        Shown(m.title?.toString() ?: return null, m.artist?.toString(), m.artworkUri?.toString(), exo.playWhenReady, live)
    }.getOrNull()
    /** A Music widget's button pressed: as the notification's. False with nothing in the player. */
    internal fun widgetPress(what: String): Boolean {
        if (!made.isInitialized() || exo.mediaItemCount == 0) return false
        when (what) {
            "toggle" -> events?.remote(if (exo.playWhenReady) Remote.Pause else Remote.Play)
            "next" -> events?.remote(Remote.Next)
            "previous" -> events?.remote(Remote.Previous)
        }
        return true
    }

    override fun play() = main.post { exo.play() }.let {}
    override fun pause() = main.post { exo.pause() }.let {}
    override fun seek(ms: Long) = main.post { if (!live) exo.seekTo(ms) }.let {}
    override fun stop() = main.post { exo.stop(); exo.clearMediaItems(); told() }.let {}
    override val positionMs get() = pos
    override val durationMs get() = dur
    override val playing get() = going
    override val buffering get() = waiting
    override val sound: SoundIs? get() = kind
    /** The player says where it is some four times a second; between two of those it has gone on as fast as it plays. */
    override fun heard(into: FloatArray): Boolean = runCatching {
        if (!made.isInitialized()) return false
        val at = exo.currentPosition; val now = System.nanoTime(); if (at != saidAt) { saidAt = at; saidWhen = now }
        shaper.heardAt(at + if (exo.isPlaying) ((now - saidWhen) / 1e6 * exo.playbackParameters.speed).toLong().coerceIn(0, 1_000) else 0, into)
    }.getOrDefault(false)
    private var saidAt = -1L; private var saidWhen = 0L
    /** The session shows what the player has: each song's name, artist and picture went with it. */
    override fun show(n: NowPlaying?) { liked = n?.liked; shuffled = n?.shuffled; main.post { pictured(n); MusicService.buttons() } }
    /** A cover found once the song plays: the notification and the lock screen get it too. */
    private fun pictured(n: NowPlaying?) {
        val art = n?.art ?: return; if (!made.isInitialized()) return
        val i = exo.currentMediaItem ?: return; val m = i.mediaMetadata
        if (m.title?.toString() != n.title || m.artist?.toString() != n.artist || m.artworkUri?.toString() == art) return
        exo.replaceMediaItem(exo.currentMediaItemIndex, i.buildUpon().setMediaMetadata(m.buildUpon().setArtworkUri(Uri.parse(art)).setAlbumTitle(n.album).build()).build())
    }
    /** What the notification's heart and shuffle say; null where one isn't there. */
    @Volatile internal var liked: Boolean? = null; @Volatile internal var shuffled: Boolean? = null
    override fun volume(v: Float) = main.post { exo.volume = v }.let {}
    /** Media3 keeps the voice's pitch as it goes faster; it stays for the songs after. */
    override fun speed(x: Float) = main.post { rate = x; pace() }.let {}
    private var rate = 1f; private var tape = 1f; private var higher = 1f; private var quick = 1f
    private val shaper = SoundShaper()
    /** Slowed or sped up as a tape is, the pitch goes with it; and the pitch and the speed the person set, each by itself. */
    private fun pace() { exo.playbackParameters = PlaybackParameters(rate * tape * quick, higher) }
    private var flow = MusicFlow()
    @Volatile override var quiet = false; private set
    override fun flow(f: MusicFlow) { flow = f; shaper.even = f.even }
    override fun shape(s: SongSound?) { shaper.sound = s; main.post { val t = s?.tape ?: 1f; val h = s?.higher ?: 1f; val q = s?.quick ?: 1f; if (t != tape || h != higher || q != quick) { tape = t; higher = h; quick = q; pace() } } }
}

/** [SoundEngine] in Media3's path of the sound, sixteen bits in and out; told a new sound from any thread, heard from the next piece on. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class SoundShaper : androidx.media3.common.audio.BaseAudioProcessor() {
    @Volatile var sound: SongSound? = null
    /** What is heard at the player's place p was the (p + [from])th ms told to this. [moved]: what is told next begins anew. */
    @Volatile var from = 0L; @Volatile var moved = true
    private var told = 0L
    @Volatile var even = false; private var level: SongLevel? = null
    /** Since when nothing has been heard of it, in the time told to this; -1 while something is. */
    @Volatile private var hushed = -1L
    fun quietAt(ms: Long) = hushed.let { it >= 0 && (ms + from) * 1000 - it > 700_000 }
    @Volatile private var beat: SongBeat? = null
    fun heardAt(ms: Long, into: FloatArray): Boolean = beat?.at((ms + from) * 1000, into) == true
    private var engine: SoundEngine? = null; private var floats = FloatArray(0)
    override fun onConfigure(f: androidx.media3.common.audio.AudioProcessor.AudioFormat) =
        if (f.encoding == C.ENCODING_PCM_16BIT) f else throw androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException(f)
    override fun queueInput(b: java.nio.ByteBuffer) {
        val bytes = b.remaining(); if (bytes == 0) return
        val out = replaceOutputBuffer(bytes); val e = engine
        val at = b.position(); val frames = bytes / 2 / inputAudioFormat.channelCount; beat?.hear(frames, told) { b.getShort(at + it * 2) }; run { var top = 0; for (j in 0 until bytes / 2) top = maxOf(top, kotlin.math.abs(b.getShort(at + j * 2).toInt())); if (top > 58) hushed = -1 else if (hushed < 0) hushed = told }
        told += frames * 1_000_000L / inputAudioFormat.sampleRate
        e?.set(sound)
        val l = if (even) level ?: SongLevel(inputAudioFormat.sampleRate, inputAudioFormat.channelCount).also { level = it } else { level = null; null }
        if (e == null || e.idle && l == null) { out.put(b); out.flip(); return }
        val n = bytes / 2; if (floats.size < n) floats = FloatArray(n)
        val x = floats; var i = b.position()
        for (j in 0 until n) { x[j] = b.getShort(i) / 32768f; i += 2 }
        l?.run(x, n / inputAudioFormat.channelCount); e.run(x, n / inputAudioFormat.channelCount)
        for (j in 0 until n) out.putShort((x[j] * 32767f).toInt().coerceIn(-32768, 32767).toShort())
        b.position(b.limit()); out.flip()
    }
    override fun onFlush() { val f = inputAudioFormat; if (moved) { moved = false; told = 0; level?.clear() }; hushed = -1; if (made != f) level = null; if (f.sampleRate > 0 && f.channelCount > 0) { if (beat == null || made != f) beat = SongBeat(f.sampleRate, f.channelCount) else if (told == 0L) beat?.clear() }; if (f.sampleRate > 0 && f.channelCount > 0 && (engine == null || made != f)) { engine = SoundEngine(f.sampleRate, f.channelCount); made = f } else engine?.clear() }
    private var made: androidx.media3.common.audio.AudioProcessor.AudioFormat? = null
    override fun onReset() { engine = null; level = null; made = null; beat = null }
}

/** Where the music plays from while the app is out of sight: its notification, lock screen and buttons are Media3's, with a heart and shuffle beside them. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class MusicService : MediaSessionService() {
    private class Covers(private val context: Context) : androidx.media3.common.util.BitmapLoader {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        override fun supportsMimeType(mimeType: String) = mimeType.startsWith("image/")
        override fun decodeBitmap(data: ByteArray) = load(data)
        override fun loadBitmap(uri: Uri) = load(uri.toString())
        private fun load(what: Any): ListenableFuture<Bitmap> {
            val to = SettableFuture.create<Bitmap>()
            scope.launch {
                try {
                    val b = ImageRequest.Builder(context).let { if (what is String) it.poster(Title("", what, "music", what)) else it.data(what) }.size(Size(512, 512)).allowHardware(false).build()
                    to.set((SingletonImageLoader.get(context).execute(b) as? SuccessResult)?.image?.toBitmap() ?: throw IllegalStateException("No picture"))
                } catch (e: Throwable) { to.setException(e) }
            }
            return to
        }
    }
    companion object {
        var audio: AndroidAudio? = null
        /** Swiped away, the music stops: as Settings has it on this device. */
        @Volatile var stops = false
        private var session: MediaSession? = null
        /** Another player plays on: the notification and the lock screen go with it. */
        internal fun leads(p: Media3Player) { session?.let { if (it.player !== p) it.player = p } }
        private var told: Pair<Boolean?, Boolean?>? = null
        private val LIKE = SessionCommand("com.streamlah.LIKE", Bundle.EMPTY); private val SHUFFLE = SessionCommand("com.streamlah.SHUFFLE", Bundle.EMPTY)
        /** The heart and shuffle as they are now; only on the main thread, and only where one changed: each telling draws the notification again. */
        internal fun buttons() {
            val s = session ?: return; val a = audio ?: return; val now = a.liked to a.shuffled
            if (told == now) return
            told = now
            s.setMediaButtonPreferences(listOfNotNull(
                now.first?.let { on -> CommandButton.Builder(if (on) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED).setDisplayName(if (on) tr("Remove from Liked songs") else tr("Add to Liked songs")).setSessionCommand(LIKE).setSlots(CommandButton.SLOT_FORWARD_SECONDARY, CommandButton.SLOT_OVERFLOW).build() },
                now.second?.let { on -> CommandButton.Builder(if (on) CommandButton.ICON_SHUFFLE_ON else CommandButton.ICON_SHUFFLE_OFF).setDisplayName(tr("Shuffle")).setSessionCommand(SHUFFLE).setSlots(CommandButton.SLOT_BACK_SECONDARY, CommandButton.SLOT_OVERFLOW).build() },
            ))
        }
    }
    private val pressed = object : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
            MediaSession.ConnectionResult.AcceptedResultBuilder(session).setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(LIKE).add(SHUFFLE).build()).build()
        override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle): com.google.common.util.concurrent.ListenableFuture<SessionResult> {
            when (customCommand.customAction) { LIKE.customAction -> audio?.events?.remote(Remote.Like); SHUFFLE.customAction -> audio?.events?.remote(Remote.Shuffle) }
            return com.google.common.util.concurrent.Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }
    override fun onCreate() {
        super.onCreate()
        val player = audio?.shown ?: return
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let { PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
        session = MediaSession.Builder(this, player).setCallback(pressed).setBitmapLoader(androidx.media3.session.CacheBitmapLoader(Covers(applicationContext))).apply { open?.let { setSessionActivity(it) } }.build(); told = null; buttons()
    }
    override fun onGetSession(info: MediaSession.ControllerInfo) = session
    /** The app swiped away: music that isn't playing goes with it, and what plays pauses where the person has it so ([stops]): its card stays, to go on from. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (stops) { audio?.events?.remote(Remote.Pause); session?.player?.pause() }
        if (session?.player?.playWhenReady != true) stopSelf()
    }
    override fun onDestroy() { session?.release(); session = null; super.onDestroy() }
}
