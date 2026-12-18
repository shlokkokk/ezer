package com.shlok.ezer.miniapp

import com.shlok.ezer.diag.EzerLog
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.shlok.ezer.core.miniapp.MiniAppManifest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.io.ByteArrayInputStream
import java.io.File

object MiniAppWebSetup {
    const val APP_HOST = "app.ezer.local"
    const val LIB_HOST = "lib.ezer.local"

    
    fun entryUrl(manifest: MiniAppManifest): String = "https://$APP_HOST/" + manifest.ui.trimStart('/')

    
    data class Look(val vars: Map<String, String>, val strings: Map<String, String>)

    
    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    fun install(
        web: WebView,
        appId: String,
        uiDir: File,
        manifest: MiniAppManifest,
        bridge: MiniAppBridge?,
        probeMode: Boolean,
        look: Look? = null,
        
        onRenderGone: () -> Unit = {},
    ) {
        val context = web.context.applicationContext
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            setGeolocationEnabled(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        val appLoader = WebViewAssetLoader.Builder().setDomain(APP_HOST)
            .addPathHandler("/", WebViewAssetLoader.InternalStoragePathHandler(context, uiDir))
            .build()
        val assets = WebViewAssetLoader.AssetsPathHandler(context)
        val libLoader = WebViewAssetLoader.Builder().setDomain(LIB_HOST)
            .addPathHandler("/", WebViewAssetLoader.PathHandler { path ->
                if (path.split('/').any { it == ".." }) null else assets.handle("$LIB_ASSETS/$path")
            })
            .build()
        val net = "net" in manifest.uses
        val csp = contentSecurityPolicy(net)
        val scripts = documentStartScripts(manifest, fakeBridge = bridge == null, look = look)
        if (bridge != null) web.addJavascriptInterface(bridge, BRIDGE_NAME)
        val documentStart = scripts.isNotEmpty() && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        if (documentStart) scripts.forEach { WebViewCompat.addDocumentStartJavaScript(web, it, setOf("https://$APP_HOST")) }

        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url
                return when (url.host) {
                    APP_HOST -> if (url.scheme == "https") withCsp(appLoader.shouldInterceptRequest(url) ?: notFound(), csp) else forbidden()
                    LIB_HOST -> if (url.scheme == "https") libLoader.shouldInterceptRequest(url) ?: notFound() else forbidden()
                    else -> if (net && url.scheme == "https") null else forbidden()
                }
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (navigationAllowed(request.url)) return false
                if (!probeMode && request.hasGesture()) handOffExternal(view, request.url)
                return true
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                EzerLog.w(TAG, "render process of $appId gone (crashed=${detail.didCrash()})")
                onRenderGone()
                return true
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                if (!documentStart && url != null && Uri.parse(url).host == APP_HOST) {
                    scripts.forEach { view.evaluateJavascript(it, null) }
                }
            }
        }
    }

    
    private fun navigationAllowed(url: Uri): Boolean = url.scheme == "https" && url.host == APP_HOST

    
    private fun handOffExternal(web: WebView, url: Uri) {
        if (url.scheme != "https" && url.scheme != "http") return
        val view = Intent(Intent.ACTION_VIEW, url).addCategory(Intent.CATEGORY_BROWSABLE)
        try {
            web.context.startActivity(view)
        } catch (_: ActivityNotFoundException) {
            EzerLog.w(TAG, "no browser for an external link")
        }
    }

    
    internal fun contentSecurityPolicy(net: Boolean): String {
        val own = "https://$APP_HOST https://$LIB_HOST"
        val remote = if (net) " https:" else ""
        return listOf(
            "default-src $own",
            "script-src $own 'unsafe-inline'",
            "style-src $own 'unsafe-inline'",
            "img-src $own data: blob:$remote",
            "media-src $own data: blob:$remote",
            "font-src $own data:$remote",
            "connect-src $own$remote",
            "worker-src 'none'",
            "frame-src https://$APP_HOST",
            "child-src https://$APP_HOST",
            "object-src 'none'",
            "base-uri 'none'",
            "form-action 'none'",
        ).joinToString("; ")
    }

    private fun withCsp(r: WebResourceResponse, csp: String) = r.apply {
        responseHeaders = responseHeaders.orEmpty() + (CSP_HEADER to csp) + (DNS_PREFETCH_HEADER to "off")
    }

    
    private fun documentStartScripts(manifest: MiniAppManifest, fakeBridge: Boolean, look: Look?): List<String> =
        listOfNotNull(GUARD, look?.let(::lookScript), fakeEzer(manifest).takeIf { fakeBridge })

    
    internal fun lookScript(look: Look): String {
        val vars = JsonObject(look.vars.mapValues { JsonPrimitive(it.value) })
        val strings = JsonObject(look.strings.mapValues { JsonPrimitive(it.value) })
        return """
            (function () {
              var VARS = $vars;
              try { Object.defineProperty(window, 'ezerStrings', { value: Object.freeze($strings), writable: false, configurable: false }); } catch (e) {}
              function apply() {
                var el = document.documentElement;
                if (!el) return false;
                Object.keys(VARS).forEach(function (k) { el.style.setProperty(k, VARS[k]); });
                return true;
              }
              if (!apply()) {
                var mo = new MutationObserver(function () { if (apply()) mo.disconnect(); });
                mo.observe(document, { childList: true });
              }
            })();
        """.trimIndent()
    }

    
    internal fun fakeEzer(manifest: MiniAppManifest): String {
        val schema = MiniAppBridge.schema(manifest)
        val kinds = buildJsonObject { manifest.actions.forEach { (name, a) -> put(name, JsonPrimitive(a.kind.name)) } }
        return """
            (function () {
              if (window.ezer) return;
              var SCHEMA = $schema;
              var KINDS = $kinds;
              var errors = window.__ezerProbeErrors = [];
              function fail(code, detail) {
                errors.push(code + ': ' + detail);
                var e = new Error(code + ': ' + detail);
                e.code = code; e.detail = detail;
                return Promise.reject(e);
              }
              function done(v) { return Promise.resolve(v === undefined ? null : v); }
              window.ezer = {
                run: function (action, params) {
                  var kind = KINDS[action];
                  if (!kind) return fail('no_action', String(action));
                  if (kind === 'query' || kind === 'aggregate') return done({ columns: [], rows: [], total: 0 });
                  if (kind === 'insert' || kind === 'update' || kind === 'delete') return done({ batch: 0, op: kind, rows: [] });
                  return done(null);
                },
                query: function () { return done([]); },
                schema: function () { return done(JSON.parse(JSON.stringify(SCHEMA))); },
                undo: function () { return done({ batch: 0, op: 'undo', rows: [] }); },
                onChange: function () { return function () {}; },
                ui: {
                  toast: function () { return done(null); },
                  share: function () { return done(null); },
                  openFile: function () { return done(null); },
                  pickFile: function () { return done(null); }
                }
              };
            })();
        """.trimIndent()
    }

    private fun forbidden() = WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    private fun notFound() = WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    private const val CSP_HEADER = "Content-Security-Policy"
    private const val DNS_PREFETCH_HEADER = "X-DNS-Prefetch-Control"

    
    private val GUARD = """
        (function () {
          var KEYS = ['RTCPeerConnection', 'webkitRTCPeerConnection', 'RTCDataChannel', 'RTCSessionDescription', 'RTCIceCandidate',
                      'RTCRtpSender', 'RTCRtpReceiver', 'RTCRtpTransceiver', 'RTCDtlsTransport', 'RTCIceTransport', 'RTCSctpTransport'];
          var HINT = /(^|\s)(preconnect|dns-prefetch|prerender)(?![^\s])/i;
          var LINK_TAG = /<link/i, SRCDOC = /srcdoc/i;
          var R = Reflect.apply;
          var exec = RegExp.prototype.exec;
          var toLower = String.prototype.toLowerCase;
          var wmHas = WeakMap.prototype.has, wmGet = WeakMap.prototype.get, wmSet = WeakMap.prototype.set;
          var wsHas = WeakSet.prototype.has, wsAdd = WeakSet.prototype.add;
          var gopd = Object.getOwnPropertyDescriptor, defProp = Object.defineProperty;
          var hasOwn = Object.prototype.hasOwnProperty, slice = Array.prototype.slice;
          function d(o, k) { return gopd(o, k); }
          var nodeTypeGet = d(Node.prototype, 'nodeType').get;
          var localNameGet = d(Element.prototype, 'localName').get;
          var parentGet = d(Node.prototype, 'parentNode').get, ownerDocGet = d(Node.prototype, 'ownerDocument').get;
          var rawReplace = Node.prototype.replaceChild, createComment = Document.prototype.createComment;
          var addEL = EventTarget.prototype.addEventListener, targetGet = d(Event.prototype, 'target').get;
          var MO = MutationObserver, observe = MutationObserver.prototype.observe;
          var mrType = d(MutationRecord.prototype, 'type').get, mrTarget = d(MutationRecord.prototype, 'target').get;
          var mrAdded = d(MutationRecord.prototype, 'addedNodes').get;
          // Original contentWindow getter (works for cross-realm iframes too); the hook below wraps the one the page sees
          var cwGets = [d(HTMLIFrameElement.prototype, 'contentWindow').get];
          if (window.HTMLFrameElement) cwGets[1] = d(HTMLFrameElement.prototype, 'contentWindow').get;
          var getAttr = Element.prototype.getAttribute, setAttr = Element.prototype.setAttribute;
          var qsa = { 1: Element.prototype.querySelectorAll, 9: Document.prototype.querySelectorAll, 11: DocumentFragment.prototype.querySelectorAll };
          var nlLen = d(NodeList.prototype, 'length').get, nlItem = NodeList.prototype.item;
          var ownerGet = d(Attr.prototype, 'ownerElement').get, attrNameGet = d(Attr.prototype, 'name').get;
          var attrValue = d(Attr.prototype, 'value');
          var createEl = Document.prototype.createElement;
          var tplContent = d(HTMLTemplateElement.prototype, 'content').get;
          var inner = d(Element.prototype, 'innerHTML');
          var top = document;
          var lists = new WeakMap();   // link relList -> link
          var maps = new WeakMap();    // element attributes -> element
          var shadows = new WeakMap(); // host -> shadow root (including closed)
          var shadowCount = 0;
          var watched = new WeakSet();
          var sweptFns = new WeakSet(); // wrapped custom element callbacks
          var SKIP = {};
          var CE_CALLBACKS = ['connectedCallback', 'disconnectedCallback', 'adoptedCallback', 'attributeChangedCallback',
                              'connectedMoveCallback', 'formAssociatedCallback', 'formResetCallback', 'formDisabledCallback',
                              'formStateRestoreCallback'];
          // Events native DOM calls may dispatch synchronously, letting page code run before the insert call returns
          var SYNC_EVENTS = ['input', 'focus', 'blur', 'focusin', 'focusout'];

          function loop(a, f) { for (var i = 0; i < a.length; i++) f(a[i]); }
          function hit(re, s) { return R(exec, re, [s]) !== null; }
          function type(n) { try { return R(nodeTypeGet, n, []); } catch (e) { return 0; } }
          function named(n, name) { return type(n) === 1 && R(localNameGet, n, []) === name; }
          function lower(v) { return R(toLower, '' + v, []); }
          function each(list, f) { var n = R(nlLen, list, []); for (var i = 0; i < n; i++) f(R(nlItem, list, [i])); }
          function cleanRel(v) { v = '' + v; return hit(HINT, v) ? '' : v; }
          function fixLink(el) { var v = R(getAttr, el, ['rel']); if (v !== null && hit(HINT, v)) R(setAttr, el, ['rel', '']); }
          function fixFrame(f) {
            var v = R(getAttr, f, ['srcdoc']);
            if (v === null) return;
            var c = cleanHtml(v);
            if (c !== v) R(setAttr, f, ['srcdoc', c]);
          }
          function strip(node) {
            var t = type(node);
            if (t !== 1 && t !== 9 && t !== 11) return;
            try {
              if (t === 1) {
                var own = R(localNameGet, node, []);
                if (own === 'link') fixLink(node);
                else if (own === 'iframe') fixFrame(node);
                else if (own === 'template') strip(R(tplContent, node, []));
              }
              var q = qsa[t];
              each(R(q, node, ['link']), fixLink);
              each(R(q, node, ['iframe[srcdoc]']), fixFrame);
              each(R(q, node, ['template']), function (el) { strip(R(tplContent, el, [])); });
              if (shadowCount) {
                if (t === 1 && R(wmHas, shadows, [node])) strip(R(wmGet, shadows, [node]));
                each(R(q, node, ['*']), function (el) { if (R(wmHas, shadows, [el])) strip(R(wmGet, shadows, [el])); });
              }
            } catch (e) {}
          }
          function cleanHtml(v) {
            var s = '' + v;
            // Tag and attribute names cannot be character entities: without a literal <link or srcdoc no preconnect can be parsed
            if (!hit(LINK_TAG, s) && !hit(SRCDOC, s)) return s;
            var t = R(createEl, top, ['template']);
            R(inner.set, t, [s]);
            strip(R(tplContent, t, []));
            return R(inner.get, t, []);
          }
          // Attribute writes: strip preconnect from rel, filter iframe srcdoc first
          function attrValueFor(el, name, value) {
            var n = lower(name);
            if (n === 'rel' && named(el, 'link')) return cleanRel(value);
            if (n === 'srcdoc' && named(el, 'iframe')) return cleanHtml(value);
            return value;
          }
          function fixAttrNode(el, attr) {
            try {
              if (type(attr) !== 2 || !el) return;
              var v = R(attrValue.get, attr, []);
              var c = attrValueFor(el, R(attrNameGet, attr, []), v);
              if (c !== v) R(attrValue.set, attr, [c]);
            } catch (e) {}
          }

          function guard(w) {
            try { if (R(hasOwn, w, ['__ezerNoRtc'])) return; } catch (e) { return; }
            try { defProp(w, '__ezerNoRtc', { __proto__: null, value: true }); } catch (e) {}
            for (var i = 0; i < KEYS.length; i++) {
              try { defProp(w, KEYS[i], { __proto__: null, value: undefined, writable: false, configurable: false }); } catch (e) {}
            }
            hook(w);
          }
          function rawWindow(f) {
            for (var i = 0; i < cwGets.length; i++) {
              try { return R(cwGets[i], f, []); } catch (e) {}
            }
            return null;
          }
          function guardFrame(f) { try { var w = rawWindow(f); if (w) guard(w); } catch (e) {} }
          /** A frame that swaps documents (srcdoc, navigation) is a new window: remove it again after load (frames in shadow roots never bubble load to document). */
          function watchFrame(f) {
            if (R(wsHas, watched, [f])) return;
            R(wsAdd, watched, [f]);
            try { R(addEL, f, ['load', function () { guardFrame(f); }]); } catch (e) {}
          }
          /** Collect iframes/frames in [node], its subtree and recorded shadow roots into [L] (a prototype-less table the page cannot tamper with). */
          function collect(node, L) {
            var t = type(node);
            if (t !== 1 && t !== 9 && t !== 11) return L;
            try {
              var q = qsa[t];
              if (t === 1) {
                var own = R(localNameGet, node, []);
                if (own === 'iframe' || own === 'frame') L[L.n++] = node;
                if (shadowCount && R(wmHas, shadows, [node])) collect(R(wmGet, shadows, [node]), L);
              }
              each(R(q, node, ['iframe,frame']), function (f) { L[L.n++] = f; });
              if (shadowCount) each(R(q, node, ['*']), function (el) { if (R(wmHas, shadows, [el])) collect(R(wmGet, shadows, [el]), L); });
            } catch (e) {}
            return L;
          }
          function list() { return { __proto__: null, n: 0 }; }
          function guardAll(L) { for (var i = 0; i < L.n; i++) { guardFrame(L[i]); watchFrame(L[i]); } }
          function frames(node) { guardAll(collect(node, list())); }
          /**
           * Page code may run inside a native call (custom element callbacks, synchronous events) before freshly inserted or moved
           * frames get removed after insertion: remove frames from the top document and [node]'s document first.
           */
          function sweep(node) {
            frames(top);
            try { var doc = type(node) === 9 ? node : R(ownerDocGet, node, []); if (doc && doc !== top) frames(doc); } catch (e) {}
          }
          /**
           * Scripts inserted with a frame (including SVG ones) run inside the native insert, before the frame is removed: swap them for
           * placeholder comments and restore them after removal, so they run then. [from]..[to) are the arguments actually inserted; when an argument is itself a script it is swapped, and [added] restores the return value to the original script.
           */
          function holdScripts(a, from, to) {
            var H = list();
            for (var i = from; i < to && i < a.length; i++) {
              var n = a[i], t = type(n);
              if (t === 1 && R(localNameGet, n, []) === 'script') {
                var c0 = R(createComment, R(ownerDocGet, n, []) || top, ['']);
                a[i] = c0; H[H.n++] = n; H[H.n++] = c0;
                continue;
              }
              if (t !== 1 && t !== 11) continue;
              each(R(qsa[t], n, ['script']), function (s) {
                var p = R(parentGet, s, []);
                if (!p) return;
                var c = R(createComment, R(ownerDocGet, s, []) || top, ['']);
                R(rawReplace, p, [c, s]); H[H.n++] = s; H[H.n++] = c;
              });
            }
            return H;
          }
          function releaseScripts(H) {
            for (var i = 0; i < H.n; i += 2) {
              try { var p = R(parentGet, H[i + 1], []); if (p) R(rawReplace, p, [H[i], H[i + 1]]); } catch (e) {}
            }
          }
          /** Custom element lifecycle callbacks [sweep] before running; if they cannot be wrapped (non-configurable own property) define is refused. */
          function sweepFirst(f) {
            var g = function () { sweep(this); return R(f, this, R(slice, arguments, [])); };
            R(wsAdd, sweptFns, [g]);
            return g;
          }
          function wrapCallbacks(self, a) {
            var C = a[1];
            if (typeof C !== 'function') return;
            var proto = C.prototype;
            if (!proto || (typeof proto !== 'object' && typeof proto !== 'function')) return;
            for (var i = 0; i < CE_CALLBACKS.length; i++) {
              var k = CE_CALLBACKS[i], f = proto[k];
              if (typeof f !== 'function' || R(wsHas, sweptFns, [f])) continue;
              var g = sweepFirst(f);
              try { defProp(proto, k, { __proto__: null, value: g, writable: true, configurable: true, enumerable: false }); } catch (e) {}
              if (proto[k] !== g) return SKIP;
            }
          }
          /** Wrap a method: [pre] inspects arguments first (may modify; returning SKIP skips the original and returns false), [post] runs after (its fourth argument is the [pre] result; a non-undefined return replaces the return value). */
          function wrap(proto, name, pre, post) {
            var orig = proto && proto[name];
            if (typeof orig !== 'function') return;
            try {
              defProp(proto, name, { __proto__: null, configurable: false, writable: false, value: function () {
                var a = R(slice, arguments, []);
                var p = pre ? pre(this, a) : undefined;
                if (p === SKIP) return false;
                var r = R(orig, this, a);
                if (post) { var o = post(this, a, r, p); if (o !== undefined) r = o; }
                return r;
              } });
            } catch (e) {}
          }
          /** Wrap a property setter ([pre] returns the value actually written), [post] runs after the write. */
          function wrapSet(proto, name, pre, post) {
            var p = proto && d(proto, name);
            if (!p || !p.set) return;
            try {
              defProp(proto, name, { __proto__: null, configurable: false, enumerable: p.enumerable, get: p.get, set: function (v) {
                var parent = null;
                if (post) { try { parent = R(parentGet, this, []); } catch (e) {} }
                R(p.set, this, [pre ? pre(this, v) : v]);
                if (post) post(this, parent);
              } });
            } catch (e) {}
          }
          /**
           * Before inserting: filter the nodes in [from]..[to) and record their frames (a document fragment is empty after insertion, so they cannot be found later);
           * if there are frames, hold back scripts inserted with them. Reference nodes and replaced old nodes do not count.
           */
          function ins(from, to) {
            return function (self, a) {
              var L = list();
              for (var i = from; i < to && i < a.length; i++) { strip(a[i]); collect(a[i], L); }
              return { __proto__: null, L: L, H: L.n ? holdScripts(a, from, to) : null };
            };
          }
          var ALL = 1e9;
          /** After inserting: remove each recorded frame, then restore held-back scripts; when an argument is itself a script, restore the return value to it. */
          function added(self, a, r, p) {
            if (!p) return;
            guardAll(p.L);
            if (!p.H) return;
            releaseScripts(p.H);
            for (var i = 0; i < p.H.n; i += 2) if (r === p.H[i + 1]) return p.H[i];
          }
          function around(self) { frames(self); try { frames(R(parentGet, self, [])); } catch (e) {} }
          function htmlAt(i) { return function (self, a) { if (a.length > i) a[i] = cleanHtml(a[i]); }; }
          function htmlAll(self, a) { for (var i = 0; i < a.length; i++) a[i] = cleanHtml(a[i]); }
          function hook(w) {
            try {
              var E = w.Element.prototype;
              // Arguments are the inserted or moved nodes: record their frames before, remove after (same element objects, new windows once moved)
              loop(['appendChild', 'insertBefore', 'replaceChild'], function (n) { wrap(w.Node.prototype, n, ins(0, 1), added); });
              loop(['append', 'prepend', 'after', 'before', 'replaceWith', 'replaceChildren'], function (n) { wrap(E, n, ins(0, ALL), added); });
              wrap(E, 'moveBefore', ins(0, 1), added);
              wrap(E, 'insertAdjacentElement', ins(1, 2), added);
              loop(['append', 'prepend', 'replaceChildren'], function (n) {
                wrap(w.Document.prototype, n, ins(0, ALL), added);
                wrap(w.DocumentFragment.prototype, n, ins(0, ALL), added);
              });
              wrap(w.Document.prototype, 'moveBefore', ins(0, 1), added);
              wrap(w.DocumentFragment.prototype, 'moveBefore', ins(0, 1), added);
              wrap(w.Range.prototype, 'insertNode', ins(0, 1), added);
              // surroundContents moves existing range content into newParent (not an argument): search newParent afterwards
              wrap(w.Range.prototype, 'surroundContents', ins(0, 1), function (self, a, r, p) { added(self, a, r, p); frames(a[0]); });
              // HTML string writes: search the affected subtree afterwards
              wrap(E, 'insertAdjacentHTML', htmlAt(1), around);
              wrap(E, 'setHTMLUnsafe', htmlAt(0), around);
              if (w.ShadowRoot) wrap(w.ShadowRoot.prototype, 'setHTMLUnsafe', htmlAt(0), function (self) { frames(self); });
              loop(['write', 'writeln'], function (n) { wrap(w.Document.prototype, n, htmlAll, function (doc) { frames(doc); }); });
              // execCommand (formatBlock, indent, lists...) can move existing iframes into new blocks: search the whole document afterwards
              wrap(w.Document.prototype, 'execCommand', function (self, a) { if (lower(a[0]) === 'inserthtml' && a.length > 2) a[2] = cleanHtml(a[2]); },
                   function (self) { sweep(self); });
              loop(['innerHTML', 'outerHTML'], function (n) {
                wrapSet(E, n, function (self, v) { return cleanHtml(v); }, function (self, parent) { frames(self); frames(parent); });
              });
              if (w.ShadowRoot) wrapSet(w.ShadowRoot.prototype, 'innerHTML', function (self, v) { return cleanHtml(v); }, function (self) { frames(self); });
              // Page code running inside native calls: custom element callbacks sweep first; synchronous events sweep first in the window capture phase at document start
              if (w.CustomElementRegistry) wrap(w.CustomElementRegistry.prototype, 'define', wrapCallbacks, null);
              var wd = w.document;
              loop(SYNC_EVENTS, function (n) {
                R(addEL, w, [n, function (e) { var t = null; try { t = R(targetGet, e, []); } catch (x) {} sweep(type(t) ? t : wd); }, true]);
              });
              // Attribute write paths
              wrap(E, 'setAttribute', function (self, a) { if (a.length > 1) { a[0] = '' + a[0]; a[1] = attrValueFor(self, a[0], a[1]); } }, null);
              wrap(E, 'setAttributeNS', function (self, a) { if (a.length > 2) { a[1] = '' + a[1]; a[2] = attrValueFor(self, a[1], a[2]); } }, null);
              loop(['setAttributeNode', 'setAttributeNodeNS'], function (n) { wrap(E, n, function (self, a) { fixAttrNode(self, a[0]); }, null); });
              loop(['setNamedItem', 'setNamedItemNS'], function (n) {
                wrap(w.NamedNodeMap.prototype, n, function (self, a) { if (R(wmHas, maps, [self])) fixAttrNode(R(wmGet, maps, [self]), a[0]); }, null);
              });
              var attrs = d(E, 'attributes');
              if (attrs && attrs.get) defProp(E, 'attributes', { __proto__: null, configurable: false, enumerable: attrs.enumerable, get: function () {
                var m = R(attrs.get, this, []); R(wmSet, maps, [m, this]); return m;
              } });
              var onAttr = function (self, v) {
                if (type(self) !== 2) return v;
                var el = R(ownerGet, self, []);
                return el ? attrValueFor(el, R(attrNameGet, self, []), v) : v;
              };
              wrapSet(w.Attr.prototype, 'value', onAttr, null);
              wrapSet(w.Node.prototype, 'nodeValue', onAttr, null);
              wrapSet(w.Node.prototype, 'textContent', onAttr, null);
              wrapSet(w.HTMLLinkElement.prototype, 'rel', function (self, v) { return cleanRel(v); }, null);
              wrapSet(w.HTMLIFrameElement.prototype, 'srcdoc', function (self, v) { return cleanHtml(v); }, null);
              var rl = d(w.HTMLLinkElement.prototype, 'relList');
              if (rl && rl.get) defProp(w.HTMLLinkElement.prototype, 'relList', { __proto__: null, configurable: false, enumerable: rl.enumerable, get: function () {
                var l = R(rl.get, this, []); R(wmSet, lists, [l, this]); return l;
              }, set: rl.set });
              var TL = w.DOMTokenList.prototype;
              function mine(l) { return R(wmHas, lists, [l]); }
              wrap(TL, 'add', function (self, a) {
                if (!mine(self)) return;
                var keep = [];
                for (var i = 0; i < a.length; i++) if (!hit(HINT, '' + a[i])) keep[keep.length] = '' + a[i];
                a.length = 0;
                for (var j = 0; j < keep.length; j++) a[j] = keep[j];
              }, null);
              wrap(TL, 'toggle', function (self, a) { if (mine(self) && hit(HINT, '' + a[0])) return SKIP; }, null);
              wrap(TL, 'replace', function (self, a) { if (mine(self) && hit(HINT, '' + a[1])) return SKIP; }, null);
              wrapSet(TL, 'value', function (self, v) { return mine(self) ? cleanRel(v) : v; }, null);
              wrap(E, 'attachShadow', null, function (self, a, root) { if (root) { R(wmSet, shadows, [self, root]); shadowCount++; } });
              loop([w.HTMLIFrameElement, w.HTMLFrameElement], function (C) {
                if (!C) return;
                var cw = d(C.prototype, 'contentWindow');
                var cd = d(C.prototype, 'contentDocument');
                if (!cw || !cw.get) return;
                defProp(C.prototype, 'contentWindow', { __proto__: null, configurable: false, enumerable: cw.enumerable, get: function () {
                  var win = R(cw.get, this, []); if (win) guard(win); return win;
                } });
                if (cd && cd.get) defProp(C.prototype, 'contentDocument', { __proto__: null, configurable: false, enumerable: cd.enumerable, get: function () {
                  var win = R(cw.get, this, []); if (win) guard(win); return R(cd.get, this, []);
                } });
              });
              // load: remove the frame again after it swaps documents; other elements' load (possibly dispatched synchronously inside native calls) sweeps first.
              // Registered first, in the capture phase at document start, so stopImmediatePropagation on document cannot block it (load does not pass through window)
              R(addEL, wd, ['load', function (e) {
                try { var t = R(targetGet, e, []); if (named(t, 'iframe') || named(t, 'frame')) guardFrame(t); else sweep(t); } catch (x) {}
              }, true]);
              // Fallback: links hardcoded in page HTML and paths not wrapped above. Filter lists use that window's own Array (the page has not touched it yet)
              var mo = new MO(function (records) {
                for (var i = 0; i < records.length; i++) {
                  try {
                    var rec = records[i];
                    if (R(mrType, rec, []) === 'attributes') { strip(R(mrTarget, rec, [])); continue; }
                    each(R(mrAdded, rec, []), function (n) { strip(n); frames(n); });
                  } catch (e) {}
                }
              });
              R(observe, mo, [w.document, { __proto__: null, childList: true, subtree: true, attributes: true, attributeFilter: new w.Array('rel', 'srcdoc') }]);
            } catch (e) {}
          }
          guard(window);
        })();
    """.trimIndent()

    private const val TAG = "MiniAppWeb"
    private const val BRIDGE_NAME = "EzerBridge"
    private const val LIB_ASSETS = "miniapp-lib"
}
