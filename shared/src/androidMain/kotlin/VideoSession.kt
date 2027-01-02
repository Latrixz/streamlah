package com.streamlah

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Size
import coil3.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The video's own media session (music has MusicService's): what earbuds' and a headset's buttons reach (one tap plays and pauses,
 * two go to the next episode, as Android has it), and a watch, a car and a TV's "pause". Its card among the system's media controls
 * is a notification of it, which Android lets a media session show without being asked; a TV has no place for one.
 * With [Watching.shown] off it has neither card nor name, only the buttons. There only while the video is on the screen. Only on the main thread.
 */
internal class VideoSession(private val context: Context, private val scope: CoroutineScope, private val card: Boolean) {
    private val notes = context.getSystemService(NotificationManager::class.java)
    private var session: MediaSession? = null
    private var keys: WatchingKeys? = null
    private var now: Watching? = null
    private var art: Bitmap? = null; private var artOf: String? = null; private var fetching: Job? = null
    private val pressed = context.packageName + ".VIDEO"

    init {
        // One left by a run that was closed under it.
        if (card) runCatching { notes.cancel(NOTE) }
        // The card's own buttons, before Android 13 (from then on they are the session's).
        if (card) androidx.core.content.ContextCompat.registerReceiver(context, object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { val k = keys?.takeIf { now?.mine == true } ?: return; when (i.getIntExtra("n", 0)) { 1 -> k.previous(); 2 -> k.toggle(); 3 -> k.next() } }
        }, IntentFilter(pressed), androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private val told = object : MediaSession.Callback() {
        private fun press(f: WatchingKeys.() -> Unit) { if (now?.mine == true) keys?.f() }
        override fun onPlay() = press { play() }
        override fun onPause() = press { pause() }
        override fun onStop() = press { pause() }
        override fun onSkipToNext() = press { next() }
        override fun onSkipToPrevious() = press { previous() }
        override fun onFastForward() = press { step(1) }
        override fun onRewind() = press { step(-1) }
        override fun onSeekTo(pos: Long) = press { seek(pos) }
    }

    fun tell(w: Watching?, atMs: Long, keys: WatchingKeys) {
        this.keys = keys
        if (w == null) return end()
        // The flags: Android 6 and 7 give buttons to none that doesn't say it takes them.
        @Suppress("DEPRECATION") val s = session ?: MediaSession(context, "StreamLah video").also { it.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS); it.setCallback(told, Handler(Looper.getMainLooper())); it.setSessionActivity(open()); session = it }
        s.setPlaybackState(state(w, atMs))
        if (w != now) {
            val about = now?.let { it.title != w.title || it.line != w.line || it.durationMs != w.durationMs || it.shown != w.shown } != false
            now = w
            val url = w.art
            if (url != artOf) {
                artOf = url; art = null; fetching?.cancel()
                if (url != null && w.picture != null) fetching = scope.launch { val b = fetch(w.picture, url); if (b != null && artOf == url && session != null) { art = b; about(); show() } }
                about()
            } else if (about) about()
            show()
        }
        if (!s.isActive) s.isActive = true
    }

    private fun end() {
        fetching?.cancel(); fetching = null; now = null; art = null; artOf = null
        val s = session ?: return; session = null
        runCatching { s.isActive = false; s.release() }
        if (card) runCatching { notes.cancel(NOTE) }
    }

    private fun state(w: Watching, atMs: Long): PlaybackState {
        var can = 0L
        if (w.mine) {
            can = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP
            if (w.hasNext) can = can or PlaybackState.ACTION_SKIP_TO_NEXT
            if (w.hasPrevious) can = can or PlaybackState.ACTION_SKIP_TO_PREVIOUS
            if (w.seeks) can = can or PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_REWIND
        }
        val how = if (!w.going) PlaybackState.STATE_PAUSED else if (w.waiting) PlaybackState.STATE_BUFFERING else PlaybackState.STATE_PLAYING
        return PlaybackState.Builder().setActions(can).setState(how, if (w.seeks) atMs else PlaybackState.PLAYBACK_POSITION_UNKNOWN, if (how == PlaybackState.STATE_PLAYING) w.speed else 0f).build()
    }

    private fun about() {
        val w = now ?: return
        // Nothing for a scrobbler to take for a song: the buttons need none of it.
        if (!w.shown) { session?.setMetadata(null); return }
        session?.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, w.title).putString(MediaMetadata.METADATA_KEY_ARTIST, w.line.orEmpty())
            // No length: the card has no line of time (a live channel).
            .putLong(MediaMetadata.METADATA_KEY_DURATION, w.durationMs.takeIf { it > 0 } ?: -1).apply { art?.let { putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) } }.build())
    }

    private fun show() {
        val w = now ?: return; val s = session ?: return
        if (!card) return
        if (!w.shown) { runCatching { notes.cancel(NOTE) }; return }
        runCatching {
            if (Build.VERSION.SDK_INT >= 26) notes.createNotificationChannel(NotificationChannel(CHANNEL, tr("Video"), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
            @Suppress("DEPRECATION") val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(context, CHANNEL) else Notification.Builder(context)
            val acts = if (!w.mine) emptyList() else listOfNotNull(
                act(1, android.R.drawable.ic_media_previous, tr("Previous")).takeIf { w.hasPrevious },
                if (w.going) act(2, android.R.drawable.ic_media_pause, tr("Pause")) else act(2, android.R.drawable.ic_media_play, tr("Play")),
                act(3, android.R.drawable.ic_media_next, tr("Next")).takeIf { w.hasNext })
            acts.forEach { b.addAction(it) }
            val icon = context.resources.getIdentifier("widget_play", "drawable", context.packageName).takeIf { it != 0 } ?: android.R.drawable.ic_media_play
            notes.notify(NOTE, b.setSmallIcon(icon).setContentTitle(w.title).setContentText(w.line).setLargeIcon(art).setContentIntent(open()).setOngoing(w.going).setShowWhen(false).setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_TRANSPORT).setStyle(Notification.MediaStyle().setMediaSession(s.sessionToken).setShowActionsInCompactView(*acts.indices.toList().toIntArray())).build())
        }
    }
    private fun act(n: Int, sign: Int, name: String) = Notification.Action.Builder(Icon.createWithResource(context, sign), name,
        PendingIntent.getBroadcast(context, 910 + n, Intent(pressed).setPackage(context.packageName).putExtra("n", n), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build()
    private fun open(): PendingIntent? = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }

    private suspend fun fetch(t: Title, url: String): Bitmap? = runCatching {
        (SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).poster(t, url).size(Size(512, 512)).allowHardware(false).build()) as? SuccessResult)?.image?.toBitmap()
    }.getOrNull()

    private companion object { const val CHANNEL = "video"; const val NOTE = 11 }
}
