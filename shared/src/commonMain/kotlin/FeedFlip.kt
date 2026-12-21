package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil3.request.ImageRequest
import kotlinx.coroutines.Job

/**
 * A finger along Swipe's feed (or a tall drama's episodes), as the short-video apps have it: a swipe always goes, never held at an
 * edge while more are being found, and the slide that settles one is caught by the next finger rather than fought.
 */
@Stable
internal class FeedFlip {
    /** The slide settling a swipe, and where it goes: -1 the next, 1 the one before, 0 back where it was. */
    var settling: Job? = null
    var settleBy = 0
    /** Swiped past the last title found while more are found: a page of its own waits for it, the title before paused above it. */
    var awaiting by mutableStateOf(false)
}

/** Where a finger may draw the feed: to the next where there is one (or one is still being found), else only a little. */
internal fun flipRoom(s: Screen.Play, feed: Feed?, h: Float, flip: FeedFlip): ClosedFloatingPointRange<Float> {
    val down = if (s.index + 1 < s.episodes.size || flip.awaiting || feed?.let { !it.inside && !it.done } == true) -h else -h * .08f
    return down..(if (s.index > 0) h else h * .08f)
}

/** Where a swipe let go settles: -1 the next (or the page waiting for it), 1 the one before, 0 back. */
internal fun flipTo(s: Screen.Play, feed: Feed?, flip: FeedFlip, at: Float, h: Float, quick: Boolean): Int {
    val far = if (quick) h * .06f else h * .2f
    if (flip.awaiting) return if (at > -h + far) 0 else -1
    val more = s.index + 1 < s.episodes.size || feed?.let { !it.inside && !it.done } == true
    return if (at < -far && more) -1 else if (at > far && s.index > 0) 1 else 0
}

/**
 * The page coming in under a finger whose video isn't showing yet: the title's poster where it has one, as the short-video apps show
 * a cover until the picture comes; past the last title found, the dots and that the next is being found.
 */
@Composable
internal fun FlipPage(by: Float, s: Screen.Play, feed: Feed?) {
    val finding = by < 0 && s.index + 1 >= s.episodes.size
    val t = if (finding || feed == null) null else feed.takeIf { !it.inside }?.titleAt(s.index + if (by < 0) 1 else -1) ?: s.title
    Box(Modifier.fillMaxSize().graphicsLayer { translationY = (if (by < 0) size.height else -size.height) + by }.background(Color.Black)) {
        if (t != null) FlipCover(t, Modifier.fillMaxSize())
        if (finding) Column(Modifier.align(Alignment.Center).padding(24.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
            Busy(); Txt(tr("Finding the next one…"), LocalType.current.label.copy(color = Color.White.copy(alpha = .85f), textAlign = TextAlign.Center), maxLines = 2)
        }
    }
}

/** A title's poster, dimmed a little, over black: filling a tall screen, whole on a wide one. Nothing where it has none. */
@Composable
internal fun FlipCover(t: Title, modifier: Modifier) {
    val url = t.poster ?: return
    val context = coil3.compose.LocalPlatformContext.current
    val request = remember(t.key, url) { ImageRequest.Builder(context).poster(t, url).build() }
    BoxWithConstraints(modifier) {
        coil3.compose.AsyncImage(request, null, Modifier.fillMaxSize().graphicsLayer { alpha = .7f },
            contentScale = if (maxHeight > maxWidth) ContentScale.Crop else ContentScale.Fit)
    }
}
