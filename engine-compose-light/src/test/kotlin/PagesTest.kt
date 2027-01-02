package com.streamlah.compose.light

import android.content.Context
import android.view.View
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.SeekBar
import androidx.activity.ComponentDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.columnMeasurePolicy
import androidx.compose.foundation.layout.rowMeasurePolicy
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Applier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composer
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReusableComposeNode
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.node.ComposeUiNode
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.sp
import dev.akash.cs3engine.stubs.MainThread
import dev.akash.cs3engine.stubs.Platform
import dev.akash.cs3engine.stubs.Ui
import dev.akash.cs3engine.ui.NodeIds
import dev.akash.cs3engine.ui.UiActions
import dev.akash.cs3engine.ui.UiTree
import kotlinx.coroutines.delay
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Row and Column as their code is compiled into an extension. */
@Composable private fun Laid(policy: MeasurePolicy, modifier: Modifier, content: @Composable () -> Unit) = ReusableComposeNode<ComposeUiNode, Applier<Any>>(ComposeUiNode.Constructor, {
    set(policy, ComposeUiNode.SetMeasurePolicy); set(modifier, ComposeUiNode.SetModifier) }, content)
@Composable private fun Row(modifier: Modifier = Modifier, content: @Composable () -> Unit) = Laid(rowMeasurePolicy(Arrangement.Start, Alignment.Top), modifier, content)
@Composable private fun Column(modifier: Modifier = Modifier, content: @Composable () -> Unit) = Laid(columnMeasurePolicy(Arrangement.Top, Alignment.Start), modifier, content)

/** Screens as extensions make them, read as the app's panel reads them, and pressed as it presses them. */
class PagesTest {
    private val ids = NodeIds()
    private lateinit var dialog: ComponentDialog
    private lateinit var view: ComposeView
    private fun <T> main(f: () -> T): T = CompletableFuture<T>().also { c -> MainThread.post { runCatching(f).fold(c::complete, c::completeExceptionally) } }.get(10, TimeUnit.SECONDS)
    private fun open(content: @Composable () -> Unit) = main { dialog = ComponentDialog(Context()); view = ComposeView(Context()); @Suppress("UNCHECKED_CAST") view.setContent(content as (Composer, Int) -> Unit); dialog.setContentView(view); dialog.show() }
    private fun nodes(): List<Map<String, Any?>> = main { all(UiTree(ids).node(view) ?: emptyMap()) }
    @Suppress("UNCHECKED_CAST") private fun all(n: Map<String, Any?>): List<Map<String, Any?>> = listOf(n) + (n["children"] as? List<Map<String, Any?>>).orEmpty().flatMap(::all)
    private fun find(kind: String, text: String? = null) = nodes().firstOrNull { it["kind"] == kind && (text == null || it["text"] == text || it["label"] == text) }
    private fun act(n: Map<String, Any?>?, action: String, value: Any? = null) = main { UiActions.apply(ids.view(n!!["id"] as Int)!!, action, value) }
    private fun until(what: String, f: () -> Boolean) { val end = System.nanoTime() + 5_000_000_000; while (!f()) { assertTrue(System.nanoTime() < end, "$what; the screen: ${nodes()}"); Thread.sleep(15) } }

    @AfterTest fun gone() { Platform.install(null); Ui.windows().forEach { Ui.dismissed(it.owner) } }

    @Test fun switchesAndRowsAreNamedByTheirWords() {
        var on by mutableStateOf(false); var box by mutableStateOf(true)
        open { Column {
            Row { Column { Text("Autoplay"); Text("Plays the next one") }; Switch(on, { on = it }) }
            // Pressed as a whole, the box itself only showing it.
            Row(Modifier.clickable { box = !box }) { Checkbox(box, null); Text("HDR") }
            Row(Modifier.clickable {}) { Text("🚫", fontSize = 20.sp); Column { Text("Link filters"); Text("Hide CAM") }; Text("›", fontSize = 22.sp, fontWeight = FontWeight.Bold) }
        } }
        val s = find("switch")!!; assertEquals("Autoplay  ·  Plays the next one", s["text"]); assertEquals(false, s["checked"])
        act(s, "check", true); until("the switch is on") { on && find("switch")!!["checked"] == true }
        assertEquals(s["id"], find("switch")!!["id"], "its view stays, and with it the panel's place")
        val b = find("checkbox", "HDR")!!; assertEquals(true, b["checked"]); act(b, "check", false); until("the box is off") { !box && find("checkbox", "HDR")!!["checked"] == false }
        assertTrue(nodes().any { it["text"] == "🚫 Link filters" }, "the mark goes before the words: ${nodes()}"); assertTrue(nodes().none { "›" in it["text"].toString() }, "the arrow goes")
    }

    @Test fun fieldsTakeWhatTheirScreenTakes() {
        var key by mutableStateOf(""); var sent = ""; var shut by mutableStateOf(true)
        open { Column {
            OutlinedTextField(key, { if (it.all(Char::isDigit)) key = it }, label = { Text("Key") }, supportingText = { Text("Digits only") }, keyboardActions = KeyboardActions(onDone = { sent = key }))
            OutlinedTextField("x", {}, readOnly = shut, placeholder = { Text("Token") }, visualTransformation = PasswordVisualTransformation())
        } }
        val f = find("field")!!; assertEquals("Key", f["hint"]); assertTrue(find("text", "Digits only") != null)
        act(f, "text", "123"); until("taken") { key == "123" && find("field")!!["text"] == "123" }
        act(f, "text", "12a"); until("refused, and shown so") { find("field")!!["text"] == "123" }; assertEquals("123", key)
        act(f, "submit"); assertEquals("123", sent)
        val token = nodes().last { it["kind"] == "field" }; assertEquals("password", token["input"]); assertFalse(token["enabled"] == false, "held for a remote's key: still open here")
    }

    @Test fun slidersSayTheExtensionsNumber() {
        var at by mutableStateOf(4f); var done = 0
        open { Column { Row { Text("Requests at once"); Text("${at.toInt()}") }; Slider(at, { at = it }, valueRange = 1f..9f, steps = 7, onValueChangeFinished = { done++ }) } }
        val s = find("slider")!!; assertEquals(4, s["value"]); assertEquals(9, s["max"])
        act(s, "slide", 7); until("slid") { at == 7f && find("slider")!!["value"] == 7 }; assertEquals(1, done)
    }

    @Test fun aDialogIsShownAloneAndBackTakesItAwayThenStepsBack() {
        var asks by mutableStateOf(false); var inner by mutableStateOf(true)
        open {
            BackHandler(inner) { inner = false }
            Column { Text(if (inner) "Inner page" else "First page"); Button({ asks = true }) { Text("Reset") } }
            if (asks) AlertDialog({ asks = false }, { Button({ asks = false }) { Text("Yes") } }, title = { Text("Reset all?") }, dismissButton = { Button({ asks = false }) { Text("No") } })
        }
        act(find("button", "Reset"), "click"); until("asked") { find("text", "Reset all?") != null }
        assertEquals(null, find("text", "Inner page")); assertEquals(listOf("No", "Yes"), nodes().filter { it["kind"] == "button" }.map { it["text"] })
        main { dialog.onBackPressed() }; until("the question is gone") { find("text", "Inner page") != null }
        main { dialog.onBackPressed() }; until("a step back") { find("text", "First page") != null }; assertTrue(main { dialog.isShowing })
        main { dialog.onBackPressed() }; until("closed") { !main { dialog.isShowing } }
    }

    @Test fun whatComesLaterShowsAndTheScreenIsLetGoWithItsWindow() {
        var ended = false
        open { var n by remember { mutableStateOf(0) }; LaunchedEffect(Unit) { try { while (true) { delay(20); n++ } } finally { ended = true } }; Text(if (n > 3) "Loaded" else "Loading") }
        until("loaded") { find("text", "Loaded") != null }
        main { dialog.dismiss() }; until("let go") { ended && !main { view.hasComposition } }
    }

    @Test fun whatFailsInAScreenIsHeardOnce() {
        val heard = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
        val was = Platform.host()
        Platform.install(java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Platform.Host::class.java)) { _, m, a -> if (m.name == "uncaught") { heard += a[0] as Throwable; null } else m.invoke(was, *(a ?: emptyArray())) } as Platform.Host)
        open { LaunchedEffect(Unit) { delay(20); error("no such page") }; Text("Here") }
        until("heard") { heard.isNotEmpty() }; Thread.sleep(200)
        assertEquals(listOf("no such page"), heard.map { it.message })
    }
}
