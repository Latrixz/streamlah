package com.streamlah

import androidx.compose.ui.graphics.ImageBitmap

/** A player that can show other moments of what plays, for the line of time: the mouse over it, or a finger along it. */
interface Previews {
    /** The last one made; null until there is one. */
    val previewPicture: ImageBitmap?
    /** Where [previewPicture] is from; -1 for none. */
    val previewMs: Long
    /** [previewPicture] is of the moment wanted, not only the nearest one made so far. */
    val previewExact: Boolean
    /** The moment wanted now: the nearest whole picture to it is shown, as quickly as it can be had. */
    fun preview(ms: Long)
    /**
     * The line of time is on the screen: the stream is opened for pictures before one is asked for, and a few are made along it,
     * so that the first shows at once. Only once the video has enough loaded to spare; true once begun, asked again until then.
     */
    fun ready(): Boolean = true
}

/** Where along a video of [durationMs] pictures are made before they are asked for: the middle first, then between those. */
fun previewsAhead(durationMs: Long) = listOf(.5, .25, .75, .125, .375, .625, .875).map { (durationMs * it).toLong() }
/** A torrent as TorrServer hands it on: pieces from all along it, for pictures nobody has asked for, would be taken from what plays. */
fun fromPeers(url: String) = "/stream/" in url && "link=" in url && url.endsWith("&play")

/** This device's player makes them. */
expect val previewsHere: Boolean
