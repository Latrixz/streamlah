import com.streamlah.manga.Hooks
import eu.kanade.tachiyomi.network.interceptor.CloudflareInterceptor
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import kotlin.test.*

/** A manga site's bot check, as the app's browser answers it (Hooks): a clearance it held, one it earned, or its page. */
class CloudflareTest {
    /** A site behind Cloudflare that lets through requests with [passes] cookie, in place of the network. */
    private fun site(passes: (Request) -> Boolean, asked: MutableList<Request> = mutableListOf()) = Interceptor { chain ->
        val r = chain.request(); asked += r
        val b = Response.Builder().request(r).protocol(Protocol.HTTP_1_1).message("")
        if (passes(r)) b.code(200).body("{\"ok\":1}".toResponseBody()).build()
        else b.code(403).header("cf-mitigated", "challenge").header("Server", "cloudflare").body("<title>Just a moment...</title>".toResponseBody()).build()
    }
    private fun client(site: Interceptor) = OkHttpClient.Builder().addInterceptor(CloudflareInterceptor()).addInterceptor(site).build()
    private fun cookie(r: Request) = r.header("Cookie").orEmpty()

    /** MangaHub on a phone: the browser handed back the clearance it held, which kept meeting the check (HTTP error 403). Named, it solves again. */
    @Test fun heldClearanceIsNamed() {
        val failedWith = mutableListOf<Map<String, String>?>()
        Hooks.solve = { _, failed ->
            failedWith += failed
            if (failed == null) Hooks.Clearance(mapOf("cf_clearance" to "old"), "Agent", earned = false)
            else Hooks.Clearance(mapOf("cf_clearance" to "new"), "Agent", earned = true)
        }
        val c = client(site({ "cf_clearance=new" in cookie(it) }))
        val post = Request.Builder().url("https://held.example/graphql").post("{\"query\":\"q\"}".toRequestBody("application/json".toMediaType())).build()
        c.newCall(post).execute().use { assertEquals(200, it.code); assertEquals("{\"ok\":1}", it.body.string()) }
        assertEquals(listOf(null, mapOf("cf_clearance" to "old")), failedWith)
        // Later requests carry the new one, and the browser isn't asked again.
        c.newCall(Request.Builder().url("https://held.example/manga/x").build()).execute().use { assertEquals(200, it.code) }
        assertEquals(2, failedWith.size)
    }

    /** A clearance that lapsed since: named in the next ask. */
    @Test fun lapsedClearanceIsNamed() {
        var valid = "a"; val failedWith = mutableListOf<Map<String, String>?>()
        Hooks.solve = { _, failed -> failedWith += failed; Hooks.Clearance(mapOf("cf_clearance" to valid), "Agent", earned = true) }
        val c = client(site({ "cf_clearance=$valid" in cookie(it) }))
        c.newCall(Request.Builder().url("https://lapsed.example/").build()).execute().use { assertEquals(200, it.code) }
        valid = "b"
        c.newCall(Request.Builder().url("https://lapsed.example/").build()).execute().use { assertEquals(200, it.code) }
        assertEquals(listOf(null, mapOf("cf_clearance" to "a")), failedWith)
    }

    /** A site that checks even a clearance just earned: the request goes from inside its page, and its later ones too; never a picture. */
    @Test fun browserOnlyGoesThroughItsPage() {
        Hooks.solve = { _, _ -> Hooks.Clearance(mapOf("cf_clearance" to "x"), "Agent", earned = true) }
        val fetched = mutableListOf<Pair<String, String?>>()
        Hooks.fetch = { url, method, _, body -> fetched += "$method $url" to body; Hooks.PageAnswer(200, url, mapOf("Content-Type" to "application/json", "Content-Encoding" to "gzip"), "{\"page\":1}") }
        val asked = mutableListOf<Request>()
        val c = client(site({ false }, asked))
        val post = Request.Builder().url("https://only.example/graphql").post("{\"query\":\"q\"}".toRequestBody("application/json".toMediaType())).build()
        c.newCall(post).execute().use { assertEquals(200, it.code); assertEquals("{\"page\":1}", it.body.string()); assertNull(it.header("Content-Encoding")) }
        assertEquals(listOf<Pair<String, String?>>("POST https://only.example/graphql" to "{\"query\":\"q\"}"), fetched)
        val before = asked.size
        c.newCall(Request.Builder().url("https://only.example/manga/y").build()).execute().use { assertEquals(200, it.code) }
        assertEquals(before, asked.size, "straight to its page")
        // A picture can't come through a page's fetch, which hands back text.
        c.newCall(Request.Builder().url("https://only.example/p/1.webp").build()).execute().use { assertEquals(403, it.code) }
        assertEquals(2, fetched.size)
    }
}
