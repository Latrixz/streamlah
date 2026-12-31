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

/**
 * Music on Android: its own ExoPlayer, in a media session of a foreground service (MusicService), so it goes on with the
 * app out of sight and shows in the notification, on the lock screen, to headphones' buttons, a watch and a car. Two
 * songs are in the player at once, so one follows the other without a gap. Next and Previous pressed there come to the
 * app's queue. The player is only touched on the main thread; what it says is read there a few times a second.
 * It reaches songs and stations through the app's own [client]: its Secure DNS, and on Android before 7.1 the newer
 * certificate authorities (Let's Encrypt's), without which a TV on Android 6 couldn't play many radio stations.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class AndroidAudio(private val context: Context, private val client: okhttp3.OkHttpClient) : AudioOut {
    override var events: AudioEvents? = null
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var pos = 0L; @Volatile private var dur = 0L; @Volatile private var going = false; @Volatile private var waiting = false
    @Volatile private var kind: SoundIs? = null
    private var live = false
    private var controller: Any? = null

    private val made = lazy {
        val http = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(client).setUserAgent("StreamLah/$APP_VERSION")
        // Each one's own headers (an audiobook's Referer), asked with it and with what it leads to (an HLS list's parts).
        val asked = androidx.media3.datasource.ResolvingDataSource.Factory(androidx.media3.datasource.DefaultDataSource.Factory(context, http)) { spec ->
            val h = headers[spec.uri.toString()] ?: headers.entries.lastOrNull { spec.uri.host != null && Uri.parse(it.key).host == spec.uri.host }?.value
            if (h.isNullOrEmpty()) spec else spec.withAdditionalHeaders(h)
        }
        ExoPlayer.Builder(context).setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(asked))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true).setWakeMode(C.WAKE_MODE_NETWORK).build().apply {
                addListener(object : Media3Player.Listener {
                    override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                        if (reason == Media3Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && currentMediaItemIndex > 0) { removeMediaItems(0, currentMediaItemIndex); events?.followed() }
                    }
                    override fun onPlaybackStateChanged(state: Int) { if (state == Media3Player.STATE_ENDED) events?.ended() }
                    override fun onPlayerError(error: PlaybackException) { events?.failed(null) }
                    // The home screen's Music widgets: what plays, and whether it plays.
                    override fun onIsPlayingChanged(isPlaying: Boolean) { told() }
                    override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) { told() }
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

    init { MusicService.audio = this; tick() }

    private fun tick() {
        main.postDelayed({
            if (MusicService.audio === this) {
                runCatching { pos = exo.currentPosition; dur = exo.duration.takeIf { it != C.TIME_UNSET } ?: 0; going = exo.isPlaying; waiting = exo.playbackState == Media3Player.STATE_BUFFERING || exo.playWhenReady && exo.playbackState == Media3Player.STATE_IDLE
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

    /** The service started, by a controller of the session: Media3 keeps it in the foreground while music plays. */
    private fun connect() {
        if (controller != null) return
        controller = runCatching { MediaController.Builder(context, SessionToken(context, ComponentName(context, MusicService::class.java))).buildAsync() }.getOrNull()
    }

    override fun open(s: MusicStream, startMs: Long, live: Boolean, about: NowPlaying) = main.post {
        this.live = live; connect()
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
    /** The session shows what the player has: each song's name, artist and picture went with it. */
    override fun show(n: NowPlaying?) { liked = n?.liked; shuffled = n?.shuffled; main.post { MusicService.buttons() } }
    /** What the notification's heart and shuffle say; null where one isn't there. */
    @Volatile internal var liked: Boolean? = null; @Volatile internal var shuffled: Boolean? = null
    override fun volume(v: Float) = main.post { exo.volume = v }.let {}
    /** Media3 keeps the voice's pitch as it goes faster; it stays for the songs after. */
    override fun speed(x: Float) = main.post { exo.setPlaybackSpeed(x) }.let {}
}

/** Where the music plays from while the app is out of sight: its notification, lock screen and buttons are Media3's, with a heart and shuffle beside them. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class MusicService : MediaSessionService() {
    companion object {
        var audio: AndroidAudio? = null
        private var session: MediaSession? = null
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
        session = MediaSession.Builder(this, player).setCallback(pressed).apply { open?.let { setSessionActivity(it) } }.build(); told = null; buttons()
    }
    override fun onGetSession(info: MediaSession.ControllerInfo) = session
    /** The app swiped away: music that isn't playing goes with it. */
    override fun onTaskRemoved(rootIntent: Intent?) { if (session?.player?.playWhenReady != true) stopSelf() }
    override fun onDestroy() { session?.release(); session = null; super.onDestroy() }
}
