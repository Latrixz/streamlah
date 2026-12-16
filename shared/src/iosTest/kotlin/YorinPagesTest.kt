package com.streamlah

import kotlinx.serialization.json.*
import kotlin.test.*

/** A Yorin extension's elements on Ksoup, as Jsoup answers them on Java (YorinTest there). */
class YorinPagesTest {
    private fun o(vararg p: Pair<String, String>) = buildJsonObject { p.forEach { put(it.first, it.second) } }

    @Test fun asJsoup() {
        val pages = Pages()
        val doc = pages.handle("load", o("html" to "<div class=Item><a href='/m/1'> One &amp; Two </a><span>x</span></div><a class=next href='?p=2'>next</a>", "base" to "https://example.com/list"))
        fun y(node: String, fn: String, arg: String = "") = pages.handle("y", o("doc" to doc, "node" to node, "fn" to fn, "arg" to arg))
        // Classes match whatever their case, as Jsoup's do.
        val div = Json.parseToJsonElement(y("", "select", "div.item")).jsonArray.single().jsonPrimitive.content
        val a = y(div, "selectFirst", "a")
        assertEquals("One & Two", y(a, "text"))
        assertEquals("https://example.com/m/1", y(a, "absUrl", "href")); assertEquals("https://example.com/m/1", y(a, "attr", "abs:href"))
        assertEquals("1", y(div, "hasClass", "item")); assertEquals("1", y(a, "hasAttr", "href")); assertEquals("", y(a, "hasAttr", "title"))
        assertEquals("span", y(y(a, "next"), "tagName")); assertEquals(div, y(a, "parent"))
        assertEquals(2, Json.parseToJsonElement(y(div, "children")).jsonArray.size)
        assertEquals("https://example.com/list", y("", "location")); assertEquals("https://example.com/list", y(a, "location"))
        assertEquals("", y("", "selectFirst", "p.none"))
        assertEquals("https://example.com/list?p=2", y(y("", "selectFirst", "a.next"), "absUrl", "href"))
        assertTrue(y("", "select", "a:has(").startsWith("!"), "a selector that isn't one says so")
    }

    @Test fun fileHash() = assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", sha256Hex("abc".encodeToByteArray()))
}
