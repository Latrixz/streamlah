package com.streamlah

import okhttp3.Response

/**
 * An answer a source's own hook has written anew, with the length it has now. AnimePahe's (Phisher's) puts a key before every piece
 * of a list, which more than doubles it, and leaves the server's Content-Length: Media3 reads only as far as that says, so the list
 * was cut short, its end with it, and every episode was taken for a live stream, joined ten minutes in (YUMENOVA, Discord).
 */
internal fun Response.withOwnLength(): Response {
    val said = header("Content-Length")?.trim()?.toLongOrNull() ?: return this
    val has = body.contentLength()
    // Not known (-1): what the server said is all there is to go by, as for a file decoded on its way.
    if (has < 0 || has == said || request.method == "HEAD") return this
    return newBuilder().header("Content-Length", "$has").build()
}
