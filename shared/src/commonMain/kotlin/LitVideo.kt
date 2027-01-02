package com.streamlah

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlin.time.TimeSource

/** A glow lies behind the video drawn here ([LitVideo]): a player that draws its own black bars lets it through them (computers', whose subtitles lie in the bars). */
val LocalGlow = compositionLocalOf { false }

/**
 * The player's picture, with ambient light in the black bars beside it where the person has it ([BarLight]): behind the video, which isn't touched.
 * Only where there are bars: fitted, not made larger by hand, in no other shape, and not in the small window ([lone] false).
 */
@Composable
internal fun BoxScope.LitVideo(p: Player, shape: Float?, zoom: Zoom, lone: Boolean, t: Title?) {
    val store = LocalStore.current; val b = store.prefs.lights.bars
    val lit = b.on && lone && shape == null && !zoom.on && store.prefs.fit == Fit.Fit
    if (lit) GlowBars(p, b, t)
    // One whose own picture has the bars in it (mpv's, drawn by itself) is as large as the video alone: the glow is around it.
    val fits = lit && p.ownBars && p.ratio > 0f
    CompositionLocalProvider(LocalGlow provides lit) { store.platform.Video(p, if (shape != null) Modifier.aspectRatio(shape) else if (fits) Modifier.aspectRatio(p.ratio) else Modifier.fillMaxSize(), zoom) }
}

/** The next glow, and how long the one before has to go over into it: until the one after is worked out, on a slow device longer; with no delay never longer. */
private class Glow(val image: ImageBitmap, val ms: Long)

/** The picture is read ([Player.glance]) as often as the glow is to follow it ([Follows]: twice a second, at first), and the glow is always on its way to it, about thirty steps a second: smooth, and little to draw for a phone. */
@Composable
private fun BoxScope.GlowBars(p: Player, b: BarLight, t: Title?) {
    val store = LocalStore.current; val context = LocalPlatformContext.current
    var area by remember { mutableStateOf(IntSize.Zero) }
    val at = fitted(area.width.toFloat(), area.height.toFloat(), p.ratio); val still = store.glowStill
    val before = remember { mutableStateOf<ImageBitmap?>(null) }; val now = remember { mutableStateOf<ImageBitmap?>(null) }; val fade = remember { mutableFloatStateOf(1f) }
    val keeper = remember(p, b) { GlowKeeper(b.follow) }; val every = b.follow.every
    LaunchedEffect(p, b, at, still, area == IntSize.Zero) {
        if (area == IntSize.Zero || !barred(at)) { now.value = null; before.value = null; return@LaunchedEffect }
        // The next look, read and worked out while the glow is still on its way to the last: it never waits, so it never stops and starts.
        val ready = Channel<Glow>(Channel.RENDEZVOUS)
        launch {
            var art: IntArray? = null; var missed = 0; var last: FloatArray? = null; var took = 0L
            while (true) {
                if (!p.showing) { delay(200); continue }
                val began = TimeSource.Monotonic.markNow()
                val got = if (still || missed >= 4) null else p.glance()
                if (got != null) missed = 0 else if (!still && missed < 4) { missed++; delay(400); continue }
                // Not to be read (protected, or a slow device): the title's own picture, which doesn't change.
                val read = got ?: art ?: artOf(context, t)?.also { art = it } ?: return@launch
                val next = withContext(Dispatchers.Default) { barGlow(read, at, b).let { if (got == null) it else keeper.next(it) } }
                // As it is already: nothing to draw.
                val rests = last?.let { apart(it, next) < .004f } == true
                if (!rests) { last = next; val image = withContext(Dispatchers.Default) { painted(next).uploaded() }; took = began.elapsedNow().inWholeMilliseconds; ready.send(Glow(image, if (b.follow == Follows.NoDelay) every else maxOf(every, took))) }
                if (got == null) return@launch
                // Taken just now, the glow sets off to it: the next look a little before it is there, with the time it takes to be worked out.
                delay(if (rests) every else (every - took - 20).coerceIn(0, every - 20))
                // Held: it goes all the way to that picture, then stays.
                if (rests && !p.playing) snapshotFlow { p.playing }.first { it }
            }
        }
        for (next in ready) {
            before.value = now.value; fade.floatValue = 0f; now.value = next.image
            // Evenly over the time to the next, about thirty times a second: the steps between are too small to be seen.
            val from = withFrameNanos { it }
            while (fade.floatValue < 1f) { delay(20); fade.floatValue = withFrameNanos { ((it - from) / 1e6f / next.ms).coerceIn(0f, 1f) } }
            before.value = null
        }
    }
    Box(Modifier.matchParentSize().onSizeChanged { area = it }.drawBehind {
        before.value?.let { stretched(it) }; now.value?.let { stretched(it, fade.floatValue) }
    })
}

/** [t]'s picture read as a video's would be; null where it has none. */
private suspend fun artOf(context: coil3.PlatformContext, t: Title?): IntArray? {
    if (t?.poster == null) return null
    val image = (SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).poster(t).size(96, 96).scale(coil3.size.Scale.FILL).software().memoryCacheKey("ambient96:${t.poster}").build()) as? SuccessResult)?.image ?: return null
    return withContext(Dispatchers.Default) { glanceOf(image.asSoftwareBitmap()) }
}
