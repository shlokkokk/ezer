package com.shlok.ezer.miniapp

import com.shlok.ezer.diag.EzerLog
import android.content.Context
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.UiProbe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.util.UUID

class WebUiProbe(context: Context) : UiProbe {
    private val app = context.applicationContext

    override suspend fun probe(manifest: MiniAppManifest, files: Map<String, ByteArray>): List<String> {
        val dir = File(app.cacheDir, "$PROBE_DIR/${UUID.randomUUID()}")
        try {
            withContext(Dispatchers.IO) {
                files.forEach { (path, bytes) -> dir.resolve(path).apply { parentFile?.mkdirs() }.writeBytes(bytes) }
            }
            return withContext(Dispatchers.Main) { run(manifest, dir) }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { dir.deleteRecursively() }
        }
    }

    private suspend fun run(manifest: MiniAppManifest, dir: File): List<String> {
        val errors = mutableListOf<String>()
        val web = WebView(app)
        try {
            val density = app.resources.displayMetrics.density
            val w = (WIDTH_DP * density).toInt()
            val h = (HEIGHT_DP * density).toInt()
            web.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            web.layout(0, 0, w, h)
            MiniAppWebSetup.install(web, PROBE_ID, dir, manifest, bridge = null, probeMode = true)
            val inner = web.webViewClient
            val gone = CompletableDeferred<Unit>()
            web.webViewClient = object : WebViewClient() {
                /** Android ends the whole app when nobody answers here. */
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    EzerLog.w(TAG, "render process gone (crashed=${detail.didCrash()})")
                    gone.complete(Unit)
                    return true
                }

                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                    inner.shouldInterceptRequest(view, request)

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    inner.shouldOverrideUrlLoading(view, request)

                override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) =
                    inner.onPageStarted(view, url, favicon)

                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                    val host = request.url.host
                    if (request.url.path == FAVICON) return
                    if (host == MiniAppWebSetup.APP_HOST || host == MiniAppWebSetup.LIB_HOST) {
                        errors += "HTTP ${response.statusCode} ${short(request.url.toString())}"
                    } else if (response.statusCode == 403 && "net" !in manifest.uses) {
                        errors += "blocked request to ${request.url}: the page cannot use the network unless the manifest declares uses: net"
                    }
                }
            }
            web.webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                    if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                        val hint = if (CSP_MARK in m.message() && "net" !in manifest.uses) NET_HINT else ""
                        errors += "console error: ${m.message()} (${short(m.sourceId())}:${m.lineNumber()})$hint"
                    }
                    return true
                }
            }
            web.loadUrl(MiniAppWebSetup.entryUrl(manifest))
            if (withTimeoutOrNull(WAIT_MS) { gone.await() } != null) return errors.distinct() + "the page used too much memory or crashed"
            errors += collected(web) ?: listOf("the page did not respond within ${WAIT_MS / 1000} s (a script may be stuck in a loop)")
        } finally {
            web.stopLoading()
            web.destroy()
        }
        return errors.distinct()
    }

    
    private suspend fun collected(web: WebView): List<String>? {
        val reply = CompletableDeferred<String?>()
        web.evaluateJavascript(COLLECT) { reply.complete(it) }
        val raw = withTimeoutOrNull(COLLECT_WAIT_MS) { reply.await() } ?: return null
        return runCatching {
            val inner = (Json.parseToJsonElement(raw) as JsonPrimitive).content
            (Json.parseToJsonElement(inner) as JsonArray).map { (it as JsonPrimitive).content }
        }.getOrElse {
            EzerLog.w(TAG, "probe result unreadable: $raw", it)
            emptyList()
        }
    }

    private fun short(url: String) = url.removePrefix("https://${MiniAppWebSetup.APP_HOST}/")

    private companion object {
        const val TAG = "MiniAppProbe"
        const val PROBE_ID = "probe"
        const val PROBE_DIR = "miniapp-probe"
        const val FAVICON = "/favicon.ico"
        const val CSP_MARK = "Content Security Policy"
        const val NET_HINT = " (the page cannot use the network unless the manifest declares uses: net)"
        const val WAIT_MS = 3_000L
        const val COLLECT_WAIT_MS = 1_000L
        const val WIDTH_DP = 360
        const val HEIGHT_DP = 640

        val COLLECT = """
            JSON.stringify((window.__ezerProbeErrors || []).map(function (e) { return 'bridge: ' + e; }).concat(
              Array.prototype.filter.call(document.querySelectorAll('.mk-error'), function (el) {
                return !el.hidden && el.textContent.trim();
              }).map(function (el) {
                var c = el.closest('ezer-list,ezer-form,ezer-stat,ezer-chart,ezer-checklist,ezer-calendar,ezer-empty,ezer-ask,ezer-source-badge');
                return (c ? c.localName : 'component') + ': ' + el.textContent.trim();
              })))
        """.trimIndent()
    }
}
