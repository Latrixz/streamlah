package com.streamlah

import kotlinx.coroutines.flow.Flow

/** The video cache as mpv is given it: an address on this device it reads a video by, what is kept answered from the disk and the rest from its server. */
interface VideoKeep {
    val rules: VideoCache
    /**
     * It asks a server with the app's own client, as the app's relay does (Android): what is to be kept is asked for by its own address
     * then, not the relay's, which is another at each start of the app.
     */
    val asApp: Boolean get() = false
    /**
     * [url], [owner]'s, by an address of this device. [list]: it is an HLS list, whose pieces then come this way too. [called]: what it is
     * known by in the cache, where [url] is another way to it (where it leads in the end, the engine's relay). [looked]: for the
     * timeline's pictures, which take a little from all along a video: what is kept is used, and nothing more is kept. Null where that can't be.
     */
    fun through(url: String, owner: String, list: Boolean, called: String = url, looked: Boolean = false): String?
    /** Whose file turned out to be another than the one kept: what was kept of it is gone, and it is to be opened anew. */
    val others: Flow<String>
}
