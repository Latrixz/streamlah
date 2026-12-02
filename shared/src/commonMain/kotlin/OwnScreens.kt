package com.streamlah

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

/** Extensions' own screens where nothing else can show them: the engine tells what is on them, and is told what the person does. */
class OwnScreens(private val scope: CoroutineScope, private val ask: suspend (method: String, params: JsonObject) -> JsonObject) {
    /** [windows] from the bottom up. */
    class Shown(val session: Int, val plugin: String, val windows: List<JsonObject>)
    var shown by mutableStateOf<Shown?>(null); private set
    val notes = mutableStateMapOf<String, String>()
    /** Shown by themselves since the app was started: once is enough. They wait where they can be asked for. */
    val seen = mutableStateListOf<String>()
    var onClosed: ((String) -> Unit)? = null
    var onSay: ((String) -> Unit)? = null
    var onPage: ((String) -> Unit)? = null
    var onCopy: ((String) -> Unit)? = null
    var onCard: (() -> Unit)? = null
    private fun supportOf(o: JsonObject) = (o["windows"] as? JsonArray).orEmpty().toString().let { "SUPPORT THE REPO" in it && "CS ASIAN" in it }
    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull

    fun event(o: JsonObject) {
        when (o.str("event")) {
            // CS Asian's own word about support, opened by itself: its card stands for it, and what waits on it goes on.
            "ui" if (supportOf(o)) -> { val s = o.str("session")?.toIntOrNull() ?: return; scope.launch { runCatching { ask("closeUi", buildJsonObject { put("session", s); put("force", true) }) } }; val p = o.str("plugin").orEmpty(); if (p !in seen) { seen += p; onCard?.invoke() } }
            "ui" -> { val w = (o["windows"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.filter { it.str("hidden") != "true" }; shown = if (w.isEmpty()) null else Shown(o.str("session")?.toIntOrNull() ?: return, o.str("plugin").orEmpty(), w) }
            "uiClosed" -> { if (shown?.session == o.str("session")?.toIntOrNull()) shown = null; onClosed?.invoke(o.str("plugin").orEmpty()) }
            "popups" -> { val t = (o["titles"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }; val p = o.str("plugin").orEmpty(); if (t.isEmpty()) notes.remove(p) else notes[p] = t.joinToString(" ") }
            "toast" -> o.str("text")?.let { onSay?.invoke(it) }
            "openUrl" -> o.str("url")?.takeIf { it.startsWith("http") }?.let { onPage?.invoke(it) }
            "copy" -> o.str("text")?.let { onCopy?.invoke(it) }
        }
    }
    fun act(node: Int, action: String, value: JsonElement? = null) { val s = shown ?: return; scope.launch { runCatching { ask("uiAction", buildJsonObject { put("session", s.session); put("node", node); put("action", action); value?.let { put("value", it) } }) } } }
    /** Its last window, as its back key would; all of it where it won't go. */
    fun close(all: Boolean = false) {
        val s = shown ?: return
        scope.launch {
            val before = s.windows.size
            runCatching { ask("closeUi", buildJsonObject { put("session", s.session); put("force", all) }) }
            delay(1500)
            if (!all && shown?.session == s.session && shown?.windows?.size == before) { runCatching { ask("closeUi", buildJsonObject { put("session", s.session); put("force", true) }) }; delay(800) }
            if (shown?.session == s.session && all) shown = null
        }
    }
    /** What an extension kept out of sight until it is asked for. */
    fun open(plugin: String) { scope.launch { runCatching { ask("openPopups", buildJsonObject { put("path", plugin) }) } } }
}

private class OwnNode(val o: JsonObject) {
    val id = (o["id"] as? JsonPrimitive)?.intOrNull ?: -1
    val kind = s("kind") ?: "other"
    fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
    fun flag(k: String) = (o[k] as? JsonPrimitive)?.booleanOrNull == true
    fun int(k: String) = (o[k] as? JsonPrimitive)?.doubleOrNull?.toInt()
    val enabled = (o["enabled"] as? JsonPrimitive)?.booleanOrNull != false
    val tappable = flag("tappable")
    val words = (s("text")?.trim()?.ifEmpty { null } ?: s("label")?.trim()?.ifEmpty { null })
    val children = (o["children"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::OwnNode) }
    val group = kind == "row" || kind == "column" || kind == "list"
    val toggle = kind == "switch" || kind == "checkbox" || kind == "radio"
}
private fun all(n: OwnNode): List<OwnNode> = if (n.group) n.children.flatMap(::all) else listOf(n)

/** A thing on the screen, a line of its own. */
private sealed interface OwnPart { val key: String }
private class Say(val text: String, val heading: Boolean, override val key: String) : OwnPart
private class Press(val id: Int, val text: String, val note: String?, val main: Boolean, val enabled: Boolean, override val key: String) : OwnPart
private class Turn(val id: Int, val text: String, val note: String?, val on: Boolean, val enabled: Boolean, val one: Boolean, override val key: String) : OwnPart
private class Write(val node: OwnNode, val label: String?, override val key: String) : OwnPart
private class Choose(val id: Int, val label: String?, val options: List<String>, val at: Int, val enabled: Boolean, override val key: String) : OwnPart
private class Slide(val id: Int, val label: String?, val value: Int, val most: Int, val enabled: Boolean, override val key: String) : OwnPart

/** What a tree comes to, line by line: words beside a control are its name. */
private fun parts(root: OwnNode): List<OwnPart> {
    val out = ArrayList<OwnPart>()
    fun label(): String? = (out.lastOrNull() as? Say)?.takeIf { !it.heading }?.text?.also { out.removeAt(out.size - 1) }
    fun walk(n: OwnNode) {
        if (n.group) {
            val leaves = all(n); val texts = leaves.filter { it.kind == "text" && it.words != null }; val toggles = leaves.filter { it.toggle }
            // A control and its words: one line.
            if (n.kind != "list" && toggles.size == 1 && texts.isNotEmpty() && texts.size <= 2 && leaves.all { it.toggle || it.kind == "text" || it.kind == "image" || it.kind == "other" }) {
                val t = toggles[0]; val own = t.words
                out += Turn(t.id, own ?: texts[0].words!!, if (own != null) texts[0].words else texts.getOrNull(1)?.words, t.flag("checked"), t.enabled, t.kind == "radio", "n${t.id}"); return
            }
            // A card to press.
            if (n.tappable && leaves.all { it.kind == "text" || it.kind == "image" || it.kind == "other" } && (texts.isNotEmpty() || leaves.any { it.words != null } || n.words != null)) {
                val w = texts.mapNotNull { it.words }.ifEmpty { listOfNotNull(leaves.firstNotNullOfOrNull { it.words } ?: n.words) }
                out += Press(n.id, w[0], w.drop(1).joinToString("  ·  ").ifEmpty { null }, false, n.enabled, "n${n.id}"); return
            }
            n.children.forEach(::walk); return
        }
        when {
            n.toggle -> out += Turn(n.id, n.words ?: label() ?: "", null, n.flag("checked"), n.enabled, n.kind == "radio", "n${n.id}")
            n.kind == "field" -> out += Write(n, label(), "n${n.id}")
            n.kind == "dropdown" -> out += Choose(n.id, label(), (n.o["options"] as? JsonArray).orEmpty().map { (it as? JsonPrimitive)?.contentOrNull.orEmpty() }, n.int("selected") ?: -1, n.enabled, "n${n.id}")
            n.kind == "slider" -> out += Slide(n.id, label(), n.int("value") ?: 0, (n.int("max") ?: 100).coerceAtLeast(1), n.enabled, "n${n.id}")
            n.kind == "button" -> n.words?.let { out += Press(n.id, it, null, true, n.enabled, "n${n.id}") }
            // The panel has one of its own.
            n.kind == "iconButton" && n.words?.lowercase() in setOf("close", "dismiss", "back") -> {}
            n.tappable -> out += Press(n.id, n.words ?: "…", null, n.kind != "text", n.enabled, "n${n.id}")
            n.kind == "page" -> out += Say(tr("This part can't be shown on this device yet"), false, "n${n.id}")
            n.kind == "text" -> n.words?.let { out += Say(it, n.flag("heading"), "n${n.id}") }
        }
    }
    walk(root)
    return out.distinctBy { it.key }
}

@Composable
fun BoxScope.OwnScreen(own: OwnScreens) {
    val shown = own.shown ?: return
    val store = LocalStore.current; val wide = LocalWide.current; val type = LocalType.current
    val w = shown.windows.last()
    val whole = remember(w) { (w["root"] as? JsonObject)?.let { parts(OwnNode(it)) }.orEmpty() }
    val named = (w["title"] as? JsonPrimitive)?.contentOrNull?.ifBlank { null }
    val first = (whole.firstOrNull() as? Say)?.takeIf { named == null && it.heading && it.text.length < 60 }
    val root = if (first != null) whole.drop(1) else whole
    val title = named ?: first?.text ?: store.saved.installed.firstOrNull { it.path.substringAfterLast('/') == shown.plugin.substringAfterLast('/') }?.info?.name ?: ""
    store.platform.BackHandler(true) { own.close() }
    Box(Modifier.fillMaxSize().background(Color(0x99000000)).clickable(null, null) { if ((w["cancelable"] as? JsonPrimitive)?.booleanOrNull != false) own.close() }.focusProperties { canFocus = false })
    val shape = if (wide) RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp) else RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    var open by remember(shown.session) { mutableStateOf(-1) }
    Column((if (wide) Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(460.dp) else Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(.86f)).imePadding().background(Ink.base, shape).border(1.dp, Ink.line, shape).pointerInput(Unit) { detectTapGestures { } }.then(if (wide) Modifier.clearOfTop() else Modifier).padding(top = 20.dp).keepsFocus()) {
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 14.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt(title, type.title, Modifier.weight(1f), 2)
            Box(Modifier.pressable(21.dp) { own.close(true) }.size(42.dp), Alignment.Center) { Icon(Icons.close, 18.dp) }
        }
        Margins(60.dp, 70.dp) { LazyColumn(Modifier.fillMaxSize().focusGroup(), contentPadding = PaddingValues(24.dp, 4.dp, 24.dp, 60.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (p in root) when (p) {
                is Say -> item(p.key) { Txt(p.text, if (p.heading) type.row else type.body, Modifier.padding(top = if (p.heading) 10.dp else 0.dp), 40) }
                is Press -> item(p.key) { if (p.main) Button(p.text, null, enabled = p.enabled) { own.act(p.id, "click") } else Pick(p.text, false, note = p.note) { if (p.enabled) own.act(p.id, "click") } }
                is Turn -> item(p.key) { Pick(p.text, p.on, value = if (p.one) null else if (p.on) tr("On") else tr("Off"), note = p.note) { if (p.enabled) own.act(p.id, "check", JsonPrimitive(!p.on)) } }
                is Choose -> {
                    item(p.key) { Pick(p.label ?: p.options.getOrNull(p.at).orEmpty(), false, value = if (p.label == null) null else p.options.getOrNull(p.at).orEmpty(), icon = Icons.down) { if (p.enabled) open = if (open == p.id) -1 else p.id } }
                    if (open == p.id) items(p.options.size, key = { "${p.key} $it" }) { i -> Pick("   " + p.options[i], i == p.at) { open = -1; own.act(p.id, "select", JsonPrimitive(i)) } }
                }
                is Slide -> item(p.key) { val by = (p.most / 20).coerceAtLeast(1); Dial(p.label.orEmpty(), "${p.value}", less = { own.act(p.id, "slide", JsonPrimitive((p.value - by).coerceAtLeast(0))) }, more = { own.act(p.id, "slide", JsonPrimitive((p.value + by).coerceAtMost(p.most))) }) }
                is Write -> item(p.key) { OwnField(own, p.node, p.label) }
            }
        } }
    }
}

/** What is typed goes to the extension once the person pauses; what the extension writes shows while they aren't in it. */
@Composable
private fun OwnField(own: OwnScreens, n: OwnNode, label: String?) {
    val type = LocalType.current
    val text = remember(n.id) { TextFieldState(n.s("text").orEmpty()) }
    var inside by remember { mutableStateOf(false) }; var sent by remember { mutableStateOf(n.s("text").orEmpty()) }
    val theirs = n.s("text").orEmpty()
    LaunchedEffect(theirs) { if (!inside && theirs != text.text.toString()) { sent = theirs; text.setTextAndPlaceCursorAtEnd(theirs) } }
    LaunchedEffect(text.text.toString()) { val t = text.text.toString(); if (t != sent) { delay(350); sent = t; own.act(n.id, "text", JsonPrimitive(t)) } }
    Column(Modifier.onFocusChanged { inside = it.hasFocus }) {
        if (label != null) Txt(label, type.small, Modifier.padding(bottom = 6.dp), 2)
        Field(text, n.s("hint").orEmpty(), Modifier.fillMaxWidth(), androidx.compose.ui.text.input.ImeAction.Done, hidden = n.s("input") == "password") { val t = text.text.toString(); sent = t; own.act(n.id, "text", JsonPrimitive(t)); own.act(n.id, "submit") }
    }
}
