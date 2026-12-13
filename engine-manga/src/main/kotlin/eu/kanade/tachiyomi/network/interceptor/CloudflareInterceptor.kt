package eu.kanade.tachiyomi.network.interceptor

import com.streamlah.manga.Hooks
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.util.concurrent.ConcurrentHashMap

/**
 * Mihon's name for it, which extensions look for in the client (they put their own before it). A bot check is solved
 * in the app's browser (the CloudStream engine's), and its cookies and agent go with that site's requests after; as
 * the CloudStream engine's ClearanceInterceptor does:
 * - a check met with a clearance names it, so the browser solves again rather than hand back the one that just failed
 *   (it held one for 25 minutes, which a phone's requests kept meeting the check with: HTTP error 403);
 * - one the browser held, not earned just now, that meets the check again is named in a second ask;
 * - a site that checks even a clearance the browser just earned lets only the browser through: the request is sent
 *   from inside one of its pages, and so are its later ones (text only: a page's fetch hands back text).
 */
class CloudflareInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val asked = chain.request()
        val host = asked.url.host
        if (host in pageOnly && sendable(asked) != null) fromPage(asked)?.let { return it }
        val sent = cleared[host]?.let { with(asked, it) } ?: asked
        val response = chain.proceed(sent)
        if (!isCheck(response)) return response
        response.close()
        var clearance = Hooks.solve(asked.url.toString(), cleared[host]?.cookies)
            ?: throw java.io.IOException("The site's bot check wasn't passed: open it in the app's browser")
        cleared[host] = clearance
        var again = chain.proceed(with(asked, clearance))
        if (!isCheck(again)) return again
        if (!clearance.earned) {
            // One the browser held proves nothing: it may have lapsed sooner than it expects. Named, it solves again.
            again.close()
            clearance = Hooks.solve(asked.url.toString(), clearance.cookies) ?: run { cleared.remove(host); throw java.io.IOException("The site's bot check wasn't passed: open it in the app's browser") }
            cleared[host] = clearance
            again = chain.proceed(with(asked, clearance))
            if (!isCheck(again)) return again
        }
        if (!clearance.earned) return again
        // Checked even with a clearance just earned: only the site's own pages get through.
        val page = fromPage(asked) ?: return again
        pageOnly += host
        again.close()
        return page
    }

    private fun with(r: Request, c: Hooks.Clearance): Request {
        val own = r.header("Cookie")?.split(";")?.map { it.trim() }?.filter { it.isNotEmpty() && it.substringBefore('=') !in c.cookies }.orEmpty()
        return r.newBuilder()
            .header("Cookie", (own + c.cookies.map { (k, v) -> "$k=$v" }).joinToString("; "))
            .apply { if (c.agent.isNotBlank()) header("User-Agent", c.agent) }
            .build()
    }

    /** [r] sent from inside one of its site's pages; null where it can't be (a picture, a body that isn't text). */
    private fun fromPage(r: Request): Response? {
        val body = sendable(r) ?: return null
        val page = Hooks.fetch(r.url.toString(), r.method, r.headers.associate { it.first to it.second }, body.ifEmpty { null }) ?: return null
        val headers = Headers.Builder()
        for ((name, value) in page.headers) {
            // The page's fetch hands the body over decoded: its encoding and length no longer hold.
            if (name.equals("content-encoding", true) || name.equals("content-length", true)) continue
            runCatching { headers.addUnsafeNonAscii(name, value) }
        }
        val type = page.headers.entries.firstOrNull { it.key.equals("content-type", true) }?.value
        return Response.Builder()
            .request(r.newBuilder().url(page.url.toHttpUrlOrNull() ?: r.url).build())
            .protocol(Protocol.HTTP_1_1).code(page.status).message("")
            .headers(headers.build())
            .body(page.body.toResponseBody(type?.toMediaTypeOrNull()))
            .build()
    }

    /** [r]'s body as text, "" when it has none; null when a page's fetch can't stand in for it: a picture, or a body that isn't text. */
    private fun sendable(r: Request): String? {
        if (r.header("Accept")?.startsWith("image/") == true || r.url.encodedPath.substringAfterLast('.').lowercase() in PICTURES) return null
        val body = r.body ?: return ""
        if (body.isOneShot() || body.isDuplex() || body.contentLength() > 1024 * 1024) return null
        val type = body.contentType()
        if (type != null && type.type != "text" && listOf("json", "xml", "javascript", "x-www-form-urlencoded").none { it in type.subtype }) return null
        return Buffer().also { body.writeTo(it) }.readUtf8()
    }

    private fun isCheck(r: Response): Boolean {
        if (r.header("cf-mitigated").equals("challenge", ignoreCase = true)) return true
        val server = r.header("Server")?.lowercase() ?: return false
        if (r.code !in setOf(403, 429, 503) || !(server.contains("cloudflare") || server.contains("ddos-guard"))) return false
        val body = runCatching { r.peekBody(64 * 1024).string() }.getOrDefault("")
        if ("Sorry, you have been blocked" in body || "cf-error-details" in body) return false
        return "challenge-platform" in body || "cf_chl_" in body || "Just a moment" in body || "ddos-guard" in body.lowercase()
    }

    companion object {
        private val PICTURES = setOf("jpg", "jpeg", "png", "webp", "gif", "avif", "bmp", "jxl")
        private val cleared = ConcurrentHashMap<String, Hooks.Clearance>()
        /** Sites that let only their browser through. */
        private val pageOnly: MutableSet<String> = ConcurrentHashMap.newKeySet()
    }
}
