package com.shlok.ezer.ui.terminal

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.Base64
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.SurroundingText
import android.view.inputmethod.TextAttribute
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.RequiresApi
import androidx.webkit.WebViewAssetLoader
import com.shlok.ezer.feature.tools.R
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.terminal.TerminalSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import com.shlok.ezer.ui.components.showNotice

private const val TERMINAL_URL = "https://appassets.androidplatform.net/assets/terminal/index.html"

internal class TerminalWebViewHandle internal constructor(
    val view: WebView,
    private val bridge: TerminalBridge,
) {
    fun focus() {
        if (!view.hasFocus()) view.requestFocus()
        view.evaluateJavascript("ezerFocus()", null)
    }

    fun showKeyboard() {
        view.requestFocus()
        view.evaluateJavascript("ezerFocus()", null)
        view.post {
            val imm = view.context.getSystemService(InputMethodManager::class.java)
            imm?.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    fun copyAll() {
        view.evaluateJavascript("ezerCopyAll()", null)
    }

    internal fun close() {
        bridge.close()
        runCatching { view.destroy() }
    }
}

internal fun resolveTerminalInputType(baseInputType: Int, modifierActive: Boolean): Int {
    if (modifierActive) return InputType.TYPE_NULL
    return if ((baseInputType and InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_TEXT) {
        (baseInputType and InputType.TYPE_TEXT_FLAG_AUTO_CORRECT.inv()) or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    } else {
        baseInputType
    }
}

private class TerminalWebView(
    context: Context,
    private val modifiers: TerminalModifierController,
) : WebView(context) {
    @Volatile
    var onDirectBytes: ((ByteArray) -> Unit)? = null

    private var lastBaseInputConnection: WeakReference<InputConnection>? = null

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val base = super.onCreateInputConnection(outAttrs) ?: return null
        lastBaseInputConnection = WeakReference(base)
        val modifierActive = modifiers.state.value.anyActive
        outAttrs.inputType = resolveTerminalInputType(outAttrs.inputType, modifierActive)
        if (!modifierActive) return base

        outAttrs.initialSelStart = -1
        outAttrs.initialSelEnd = -1
        outAttrs.imeOptions = outAttrs.imeOptions or EditorInfo.IME_FLAG_NO_FULLSCREEN
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            outAttrs.setInitialSurroundingText("")
        }
        val interceptor = TerminalImeModifierInterceptor(modifiers)
        val sendDirect: (ByteArray) -> Unit = { bytes -> onDirectBytes?.invoke(bytes) }
        val resetComposition: () -> Unit = { post { restartInputIfActive() } }
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                Api33ModifierInputConnection(base, interceptor, sendDirect, resetComposition)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                Api31ModifierInputConnection(base, interceptor, sendDirect, resetComposition)
            else ->
                ModifierInputConnection(base, interceptor, sendDirect, resetComposition)
        }
    }

    fun syncModifierInputMode(active: Boolean) {
        if (!isAttachedToWindow || !hasFocus()) return
        if (active) {
            runCatching { lastBaseInputConnection?.get()?.finishComposingText() }
        }
        restartInputIfActive()
    }

    fun restartInputIfActive() {
        if (!isAttachedToWindow || !hasFocus() || !hasWindowFocus()) return
        val imm = context.getSystemService(InputMethodManager::class.java) ?: return
        if (imm.isActive(this)) {
            imm.restartInput(this)
        }
    }
}

private open class ModifierInputConnection(
    target: InputConnection,
    protected val interceptor: TerminalImeModifierInterceptor,
    private val onDirectBytes: (ByteArray) -> Unit,
    private val onResetImeComposition: () -> Unit,
) : InputConnectionWrapper(target, false) {
    protected fun handleSetComposingText(text: CharSequence?, delegate: () -> Boolean): Boolean =
        when (val decision = interceptor.onSetComposingText(text)) {
            TerminalImeInterceptDecision.PassThrough -> delegate()
            is TerminalImeInterceptDecision.SendDirect -> {
                onDirectBytes(decision.bytes)
                if (decision.resetImeComposition) onResetImeComposition()
                true
            }
        }

    protected fun handleCommitText(text: CharSequence?, delegate: () -> Boolean): Boolean =
        when (val decision = interceptor.onCommitText(text)) {
            TerminalImeInterceptDecision.PassThrough -> delegate()
            is TerminalImeInterceptDecision.SendDirect -> {
                onDirectBytes(decision.bytes)
                true
            }
        }

    override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean =
        handleSetComposingText(text) { super.setComposingText(text, newCursorPosition) }

    override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean =
        handleCommitText(text) { super.commitText(text, newCursorPosition) }

    override fun finishComposingText(): Boolean {
        interceptor.onFinishComposingText()
        return super.finishComposingText()
    }

    override fun setComposingRegion(start: Int, end: Int): Boolean =
        if (interceptor.shouldHideSurroundingContext) true else super.setComposingRegion(start, end)

    override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence? =
        if (interceptor.shouldHideSurroundingContext) "" else super.getTextBeforeCursor(n, flags)

    override fun getTextAfterCursor(n: Int, flags: Int): CharSequence? =
        if (interceptor.shouldHideSurroundingContext) "" else super.getTextAfterCursor(n, flags)

    override fun getSelectedText(flags: Int): CharSequence? =
        if (interceptor.shouldHideSurroundingContext) null else super.getSelectedText(flags)

    override fun getExtractedText(request: ExtractedTextRequest?, flags: Int): ExtractedText? =
        if (interceptor.shouldHideSurroundingContext) null else super.getExtractedText(request, flags)
}

@RequiresApi(Build.VERSION_CODES.S)
private open class Api31ModifierInputConnection(
    target: InputConnection,
    interceptor: TerminalImeModifierInterceptor,
    onDirectBytes: (ByteArray) -> Unit,
    onResetImeComposition: () -> Unit,
) : ModifierInputConnection(target, interceptor, onDirectBytes, onResetImeComposition) {
    override fun getSurroundingText(beforeLength: Int, afterLength: Int, flags: Int): SurroundingText? =
        if (interceptor.shouldHideSurroundingContext) SurroundingText("", 0, 0, 0)
        else super.getSurroundingText(beforeLength, afterLength, flags)
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class Api33ModifierInputConnection(
    target: InputConnection,
    interceptor: TerminalImeModifierInterceptor,
    onDirectBytes: (ByteArray) -> Unit,
    onResetImeComposition: () -> Unit,
) : Api31ModifierInputConnection(target, interceptor, onDirectBytes, onResetImeComposition) {
    override fun setComposingText(text: CharSequence, newCursorPosition: Int, textAttribute: TextAttribute?): Boolean =
        handleSetComposingText(text) { super.setComposingText(text, newCursorPosition, textAttribute) }

    override fun commitText(text: CharSequence, newCursorPosition: Int, textAttribute: TextAttribute?): Boolean =
        handleCommitText(text) { super.commitText(text, newCursorPosition, textAttribute) }

    override fun setComposingRegion(start: Int, end: Int, textAttribute: TextAttribute?): Boolean =
        if (interceptor.shouldHideSurroundingContext) true else super.setComposingRegion(start, end, textAttribute)
}

@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
internal fun createTerminalWebView(
    context: Context,
    session: TerminalSession,
    modifiers: TerminalModifierController,
    onPageGone: () -> Unit,
): TerminalWebViewHandle {
    val assetLoader = WebViewAssetLoader.Builder()
        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
        .build()
    val view = TerminalWebView(context, modifiers).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = false
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.setSupportMultipleWindows(false)
        settings.setSupportZoom(false)
        settings.builtInZoomControls = false
        settings.displayZoomControls = false
        settings.mediaPlaybackRequiresUserGesture = true
        settings.textZoom = 100
        settings.loadsImagesAutomatically = false
        setBackgroundColor(android.graphics.Color.rgb(16, 18, 16))
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        isFocusable = true
        isFocusableInTouchMode = true
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                assetLoader.shouldInterceptRequest(request.url)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true

            /** Android ends the whole app when nobody answers here. */
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                EzerLog.w("EzerTerminal", "page of the terminal gone (crashed=${detail.didCrash()})")
                onPageGone()
                return true
            }
        }
        setOnTouchListener { v, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                v.requestFocus()
                post { evaluateJavascript("ezerFocus()", null) }
            }
            false
        }
    }
    val bridge = TerminalBridge(context, view, session, modifiers, view::syncModifierInputMode)
    view.onDirectBytes = bridge::enqueueWrite
    view.addJavascriptInterface(bridge, "Bridge")
    view.loadUrl(TERMINAL_URL)
    return TerminalWebViewHandle(view, bridge)
}

internal class TerminalBridge(
    private val context: Context,
    private val view: WebView,
    private val session: TerminalSession,
    private val modifiers: TerminalModifierController,
    private val onModifierActiveChanged: (Boolean) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val writes = Executors.newSingleThreadExecutor { r -> Thread(r, "ezer-terminal-input") }

    @Volatile
    private var ready = false

    @Volatile
    private var closed = false

    init {
        scope.launch {
            modifiers.state
                .map { it.anyActive }
                .distinctUntilChanged()
                .drop(1)
                .collect { active ->
                    if (!closed) onModifierActiveChanged(active)
                }
        }
    }

    @JavascriptInterface
    fun ready() {
        main.post {
            if (closed || ready) return@post
            ready = true
            scope.launch {
                session.output.collect { bytes ->
                    for (from in bytes.indices step PIECE) feed(bytes.copyOfRange(from, minOf(from + PIECE, bytes.size)))
                }
            }
        }
    }

    @Volatile
    private var taken: CompletableDeferred<Unit>? = null

    /** The page has shown the last piece. */
    @JavascriptInterface
    fun taken() {
        taken?.complete(Unit)
    }

    @JavascriptInterface
    fun write(base64: String, allowModifiers: Boolean) {
        if (closed) return
        val raw = runCatching { Base64.decode(base64, Base64.DEFAULT) }.getOrNull() ?: return
        val bytes = modifiers.applyWebInput(raw, allowModifiers)
        enqueueWrite(bytes)
    }

    internal fun enqueueWrite(bytes: ByteArray) {
        if (closed || bytes.isEmpty()) return
        runCatching { writes.execute { if (!closed) runCatching { session.writeBytes(bytes) } } }
    }

    @JavascriptInterface
    fun resize(cols: Int, rows: Int) {
        if (closed) return
        session.resize(cols, rows)
    }

    @JavascriptInterface
    fun copy(text: String) {
        main.post {
            val cm = context.getSystemService(ClipboardManager::class.java) ?: return@post
            cm.setPrimaryClip(ClipData.newPlainText("terminal", text))
            context.showNotice(tr(R.string.terminal_copied))
        }
    }

    fun close() {
        closed = true
        ready = false
        scope.cancel()
        writes.shutdownNow()
    }

    /** Waits until the page has taken the text. A program that prints without end would otherwise fill the memory of the page. */
    private suspend fun feed(bytes: ByteArray) {
        if (closed || bytes.isEmpty()) return
        val base64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        val answer = CompletableDeferred<Unit>().also { taken = it }
        view.evaluateJavascript("ezerWrite('$base64')", null)
        withTimeoutOrNull(PAGE_ANSWER_MS) { answer.await() }
    }

    private companion object {
        const val PIECE = 64 * 1024
        const val PAGE_ANSWER_MS = 2_000L
    }
}
