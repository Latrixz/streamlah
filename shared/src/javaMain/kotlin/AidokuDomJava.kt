package com.streamlah

import org.jsoup.Jsoup
import org.jsoup.nodes.Comment
import org.jsoup.nodes.DataNode
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Entities
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** An Aidoku source's pages, taken apart by Jsoup, as Aidoku's SDK says they are. */
internal object JsoupDom : AidokuDom {
    private fun el(n: Any) = n as? Element
    override fun parse(html: String, base: String, fragment: Boolean): Any =
        (if (fragment) Jsoup.parseBodyFragment(html, base) else Jsoup.parse(html, base)).apply { outputSettings().prettyPrint(false) }
    override fun kind(n: Any) = when (n) { is Document -> 7; is Element -> 5; is DataNode -> 3; is Comment -> 4; is TextNode -> 2; else -> 1 }
    override fun select(n: Any, query: String): List<Any>? = el(n)?.let { e -> runCatching { e.select(query).toList() }.getOrNull() } ?: if (n is Element) null else emptyList()
    override fun selectFirst(n: Any, query: String): Any? = runCatching { el(n)?.selectFirst(query) }.getOrNull()
    override fun children(n: Any): List<Any> = el(n)?.children()?.toList().orEmpty()
    override fun childNodes(n: Any): List<Any> = (n as? Node)?.childNodes()?.toList().orEmpty()
    override fun siblings(n: Any, nodes: Boolean): List<Any> = if (nodes) (n as? Node)?.siblingNodes().orEmpty() else el(n)?.siblingElements()?.toList().orEmpty()
    override fun parent(n: Any): Any? = (n as? Node)?.parent()
    override fun next(n: Any, nodes: Boolean): Any? = if (nodes) (n as? Node)?.nextSibling() else el(n)?.nextElementSibling()
    override fun previous(n: Any, nodes: Boolean): Any? = if (nodes) (n as? Node)?.previousSibling() else el(n)?.previousElementSibling()
    override fun text(n: Any) = when (n) { is Element -> n.text(); is TextNode -> n.text(); else -> "" }
    override fun untrimmedText(n: Any) = when (n) { is Element -> n.wholeText(); is TextNode -> n.wholeText; else -> "" }
    override fun ownText(n: Any) = el(n)?.ownText().orEmpty()
    override fun data(n: Any) = when (n) { is Element -> n.data(); is DataNode -> n.wholeData; is Comment -> n.data; else -> "" }
    override fun html(n: Any) = el(n)?.html().orEmpty()
    override fun outerHtml(n: Any) = (n as? Node)?.outerHtml().orEmpty()
    override fun attr(n: Any, key: String) = (n as? Node)?.attr(key).orEmpty()
    override fun hasAttr(n: Any, key: String) = (n as? Node)?.hasAttr(key) == true
    override fun hasClass(n: Any, name: String) = el(n)?.hasClass(name) == true
    override fun className(n: Any) = el(n)?.className().orEmpty()
    override fun id(n: Any) = el(n)?.id().orEmpty()
    override fun tagName(n: Any) = el(n)?.normalName().orEmpty()
    override fun baseUri(n: Any) = (n as? Node)?.baseUri().orEmpty()
    override fun change(n: Any, how: String, a: String, b: String): Boolean = runCatching {
        val e = n as? Element
        when (how) {
            "text" -> e!!.text(a); "html" -> e!!.html(a); "prepend" -> e!!.prepend(a); "append" -> e!!.append(a)
            "attr" -> (n as Node).attr(a, b); "removeAttr" -> (n as Node).removeAttr(a)
            "addClass" -> e!!.addClass(a); "removeClass" -> e!!.removeClass(a); "remove" -> (n as Node).remove()
        }
        true
    }.getOrDefault(false)
    override fun escape(text: String): String = Entities.escape(text)
    override fun unescape(text: String): String = Parser.unescapeEntities(text, false)
    override fun date(text: String, format: String, locale: String?, zone: String?): Double? = runCatching {
        val f = SimpleDateFormat(format, locale?.let { Locale.forLanguageTag(it.replace('_', '-')) } ?: Locale.US)
        f.isLenient = false
        f.timeZone = if (zone.equals("current", true)) TimeZone.getDefault() else TimeZone.getTimeZone(zone ?: "UTC")
        val at = ParsePosition(0)
        f.parse(text.trim(), at)?.time?.div(1000.0)
    }.getOrNull()
}

/** The web as the app's scripts have it, and Jsoup, for an Aidoku source. */
internal fun javaAidokuWorld(world: ScriptWorld, keep: (Map<String, String>) -> Unit, clear: (suspend (String) -> Map<String, String>?)? = null) = AidokuWorld({ world.fetch(it) }, JsoupDom, keep, clear = clear)
