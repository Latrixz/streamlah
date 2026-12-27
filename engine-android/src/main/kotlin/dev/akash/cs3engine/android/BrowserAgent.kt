package dev.akash.cs3engine.android

import android.content.Context
import android.webkit.WebSettings

@Volatile
private var known: String? = null

/**
 * The agent the app's pages and the extensions' requests go by, which CloudStream's resolver read from the WebView it made
 * (`WebViewResolver.webViewUserAgent`): Android's WebView's own, as Chrome there writes it ([plainAgent]); null when there's
 * no WebView to ask. Asked once: the first call loads the WebView provider, and its answer holds for the process.
 */
fun browserAgent(context: Context): String? =
    known ?: runCatching { plainAgent(WebSettings.getDefaultUserAgent(context)) }.getOrNull()?.also { known = it }

/**
 * [agent] without what marks an app's WebView ("; wv", "Version/4.0"), as Chrome's on the same device. Sites turn the mark away
 * outright: MangaHub's Cloudflare says "Sorry, you have been blocked" to it, where Chrome's gets a check that can be passed.
 */
fun plainAgent(agent: String): String = agent.replace("; wv)", ")").replace(Regex(" Version/\\d+(\\.\\d+)*(?= Chrome/)"), "")
