@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
package com.streamlah.manga

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.json.*
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.protobuf.ProtoNumber
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.zip.GZIPInputStream

/**
 * A list of manga extensions: Mihon's index.pb (gzipped protobuf, as Mihon's NetworkExtensionStore), or the older
 * index.min.json beside it. Given back as JSON the app reads alike. Aniyomi's lists of anime extensions are of the same
 * forms and names, told apart by their packages ("anime": true), but for the index.pb's sources, a number later than
 * Mihon's ([AnimeStore]).
 */
internal object Index {
    @Serializable class Store(
        @ProtoNumber(1) val name: String = "", @ProtoNumber(2) val badgeLabel: String = "", @ProtoNumber(3) val signingKey: String = "",
        @ProtoNumber(4) val contact: Contact? = null, @ProtoNumber(5) val iconUrl: String? = null,
        @ProtoNumber(101) val extensionList: Extensions? = null, @ProtoNumber(102) val extensionListUrl: String? = null,
    )
    @Serializable class Contact(@ProtoNumber(1) val website: String = "", @ProtoNumber(2) val discord: String? = null)
    @Serializable class Extensions(@ProtoNumber(1) val extensions: List<Extension> = emptyList())
    @Serializable class Extension(
        @ProtoNumber(1) val name: String = "", @ProtoNumber(2) val packageName: String = "", @ProtoNumber(3) val resources: Resources? = null,
        @ProtoNumber(4) val extensionLib: String = "", @ProtoNumber(5) val versionCode: Long = 0, @ProtoNumber(6) val versionName: String = "",
        @ProtoNumber(7) val contentWarning: Int = 0, @ProtoNumber(8) val sources: List<Source> = emptyList(),
        /** Tsundoku's: a novel extension. */ @ProtoNumber(8000) val isNovel: Boolean = false,
    )
    @Serializable class Resources(@ProtoNumber(1) val apkUrl: String = "", @ProtoNumber(2) val iconUrl: String = "", /** keiyoushi's build for the JVM. */ @ProtoNumber(501) val jarUrl: String = "")
    @Serializable class Source(
        @ProtoNumber(1) val id: Long = 0, @ProtoNumber(2) val name: String = "", @ProtoNumber(3) val language: String = "",
        @ProtoNumber(4) val homeUrl: String = "",
    )

    /** Aniyomi's index.pb (Yūzōnō's, since October 2026): Mihon's, but an extension's 8 says whether it is for torrents, and its sources are 9. */
    @Serializable class AnimeStore(
        @ProtoNumber(1) val name: String = "", @ProtoNumber(4) val contact: Contact? = null, @ProtoNumber(5) val iconUrl: String? = null,
        @ProtoNumber(101) val extensionList: AnimeExtensions? = null, @ProtoNumber(102) val extensionListUrl: String? = null,
    )
    @Serializable class AnimeExtensions(@ProtoNumber(1) val extensions: List<AnimeExtension> = emptyList())
    @Serializable class AnimeExtension(
        @ProtoNumber(1) val name: String = "", @ProtoNumber(2) val packageName: String = "", @ProtoNumber(3) val resources: Resources? = null,
        @ProtoNumber(4) val extensionLib: String = "", @ProtoNumber(5) val versionCode: Long = 0, @ProtoNumber(6) val versionName: String = "",
        @ProtoNumber(7) val contentWarning: Int = 0, @ProtoNumber(9) val sources: List<Source> = emptyList(),
    )

    private val proto = ProtoBuf

    /**
     * [bytes] as Mihon's list, or as Aniyomi's: one with a torrent extension can't be read as Mihon's at all, and one with
     * none is read without its sources, so its packages say it. [more] gives a list kept at an address of its own.
     */
    fun store(bytes: ByteArray, more: (String) -> ByteArray): Store {
        val mihon = runCatching {
            val s = proto.decodeFromByteArray<Store>(bytes)
            Store(s.name, s.badgeLabel, s.signingKey, s.contact, s.iconUrl, s.extensionList ?: s.extensionListUrl?.let { proto.decodeFromByteArray<Extensions>(more(it)) } ?: Extensions())
        }
        mihon.getOrNull()?.let { s -> if (s.extensionList!!.extensions.none { isAnime(it.packageName) }) return s }
        val anime = runCatching {
            val s = proto.decodeFromByteArray<AnimeStore>(bytes)
            val all = (s.extensionList ?: s.extensionListUrl?.let { proto.decodeFromByteArray<AnimeExtensions>(more(it)) })?.extensions.orEmpty()
            Store(s.name, contact = s.contact, iconUrl = s.iconUrl, extensionList = Extensions(all.map { Extension(it.name, it.packageName, it.resources, it.extensionLib, it.versionCode, it.versionName, it.contentWarning, it.sources) }))
        }.getOrNull()?.takeIf { s -> s.extensionList!!.extensions.any { isAnime(it.packageName) } }
        // Neither: why Mihon's couldn't be read is what is said.
        return anime ?: mihon.getOrThrow()
    }

    fun read(client: OkHttpClient, url: String): JsonElement {
        val bytes = get(client, url)
        if (url.substringBefore('?').endsWith(".json")) return fromJson(url, bytes.decodeToString(), about(client, url))
        val store = store(unpacked(bytes)) { unpacked(get(client, it)) }
        val list = store.extensionList ?: Extensions()
        return buildJsonObject {
            put("name", store.name.ifEmpty { url }); put("icon", store.iconUrl); put("website", store.contact?.website)
            if (list.extensions.any { isAnime(it.packageName) }) put("anime", true)
            putJsonArray("extensions") {
                list.extensions.forEach { e ->
                    val langs = e.sources.map { it.language }.toSet()
                    addJsonObject {
                        if (e.isNovel || isNovel(e.packageName)) put("novel", true)
                        put("name", e.name); put("package", e.packageName); put("apk", e.resources?.apkUrl); put("jar", e.resources?.jarUrl?.ifEmpty { null }); put("icon", e.resources?.iconUrl)
                        put("lib", e.extensionLib); put("version", e.versionCode); put("versionName", e.versionName)
                        // 3 is for adults (Mihon's ContentWarning); 2, mixed, is most general sites (MangaDex).
                        put("nsfw", e.contentWarning >= 3)
                        put("lang", if (langs.size == 1) langs.first() else "all")
                        // The sites its sources read, so Discover finds it by its site too ("readcomicsonline.ru").
                        putJsonArray("sites") { e.sources.map { it.homeUrl }.filter { it.isNotEmpty() }.distinct().forEach { add(it) } }
                    }
                }
            }
        }
    }

    /** The older list: index.min.json, with apk names beside it in apk/. */
    /** What repo.json beside the list says of it (its name, its site), where there is one. */
    private fun about(client: OkHttpClient, url: String): JsonObject? = runCatching {
        Json.parseToJsonElement(get(client, url.substringBeforeLast('/') + "/repo.json").decodeToString()).jsonObject["meta"]?.jsonObject
    }.getOrNull()

    private fun fromJson(url: String, text: String, about: JsonObject? = null): JsonElement {
        val base = url.substringBeforeLast('/')
        val all = Json.parseToJsonElement(text).jsonArray
        if (all.isNotEmpty() && all.all { isIReader((it as? JsonObject)?.get("pkg")?.jsonPrimitive?.contentOrNull ?: "") }) return ireader(url, all)
        return buildJsonObject {
            put("name", about?.get("name")?.jsonPrimitive?.contentOrNull ?: url.substringAfter("://").substringBefore('/'))
            about?.get("website")?.jsonPrimitive?.contentOrNull?.let { put("website", it) }
            if (all.any { isAnime((it as? JsonObject)?.get("pkg")?.jsonPrimitive?.contentOrNull ?: "") }) put("anime", true)
            putJsonArray("extensions") {
                all.forEach { x ->
                    val o = x.jsonObject
                    fun s(k: String) = o[k]?.jsonPrimitive?.contentOrNull
                    addJsonObject {
                        put("name", s("name")?.removePrefix("Tachiyomi: ")?.removePrefix("Aniyomi: ")); put("package", s("pkg")); put("apk", "$base/apk/${s("apk")}")
                        put("icon", "$base/icon/${s("pkg")}.png"); put("version", o["code"]?.jsonPrimitive?.longOrNull ?: 0); put("versionName", s("version"))
                        put("nsfw", o["nsfw"]?.jsonPrimitive?.intOrNull == 1); put("lang", s("lang"))
                        putJsonArray("sites") { (o["sources"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.get("baseUrl")?.jsonPrimitive?.contentOrNull?.ifEmpty { null } }.distinct().forEach { add(it) } }
                    }
                }
            }
        }
    }

    /**
     * IReader's list (IReaderorg/IReader-extensions, its repov2 branch): each extension's .apk in apk/, its build for
     * computers in jar/ and its picture in icon/, all named as its .apk is; its languages by IReader's own codes.
     */
    private fun ireader(url: String, all: JsonArray): JsonElement {
        val base = url.substringBeforeLast('/')
        return buildJsonObject {
            put("name", "IReader"); put("website", "https://github.com/IReaderorg/IReader-extensions")
            putJsonArray("extensions") {
                all.forEach { x ->
                    val o = x.jsonObject
                    fun s(k: String) = o[k]?.jsonPrimitive?.contentOrNull
                    val apk = s("apk") ?: return@forEach
                    // Some are named with a space ("ireader-en-project gutenberg-v2.4.apk").
                    val stem = apk.removeSuffix(".apk").replace(" ", "%20")
                    addJsonObject {
                        put("novel", true); put("name", s("name")); put("package", s("pkg")); put("apk", "$base/apk/$stem.apk"); put("jar", "$base/jar/$stem.jar")
                        put("icon", "$base/icon/$stem.png"); put("version", o["code"]?.jsonPrimitive?.longOrNull ?: 0); put("versionName", s("version"))
                        put("nsfw", o["nsfw"]?.jsonPrimitive?.let { it.booleanOrNull ?: (it.intOrNull == 1) } == true)
                        put("lang", s("lang")?.let { IREADER_LANGS[it] ?: it })
                    }
                }
            }
        }
    }
    /** IReader's codes that aren't the usual ones. */
    private val IREADER_LANGS = mapOf("tu" to "tr", "in" to "id", "jp" to "ja", "cn" to "zh", "kr" to "ko", "vn" to "vi", "br" to "pt-BR")

    /** IReader's packages: ireader.armtl.ar. */
    fun isIReader(pkg: String) = pkg.startsWith("ireader.")

    /** Aniyomi's packages: eu.kanade.tachiyomi.animeextension.en.allanime. */
    fun isAnime(pkg: String) = pkg.startsWith("eu.kanade.tachiyomi.animeextension.")
    /** Tsundoku's novel extensions (NovelSourcery's list). */
    fun isNovel(pkg: String) = pkg.startsWith("eu.kanade.tachiyomi.novelextension.")

    private fun get(client: OkHttpClient, url: String): ByteArray =
        client.newCall(Request.Builder().url(url).build()).execute().use { r -> if (!r.isSuccessful) error("HTTP ${r.code}"); r.body.bytes() }

    private fun unpacked(b: ByteArray) = if (b.size > 2 && b[0] == 0x1f.toByte() && b[1] == 0x8b.toByte()) GZIPInputStream(b.inputStream()).use { it.readBytes() } else b
}
