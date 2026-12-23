package com.shlok.ezer.miniapp

import com.shlok.ezer.diag.EzerLog
import android.content.Context
import android.util.Log
import com.shlok.ezer.capsule.CapsuleLauncher
import com.shlok.ezer.core.agent.ContextBuilder
import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.ColType
import com.shlok.ezer.core.miniapp.ColumnDecl
import com.shlok.ezer.core.miniapp.DeskApps
import com.shlok.ezer.core.miniapp.FileChange
import com.shlok.ezer.core.miniapp.LocalMiniAppPort
import com.shlok.ezer.core.miniapp.MiniAppEntry
import com.shlok.ezer.core.miniapp.MiniAppIndex
import com.shlok.ezer.core.miniapp.MiniAppJson
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.MiniAppMark
import com.shlok.ezer.core.miniapp.MiniAppPort
import com.shlok.ezer.core.miniapp.MiniAppSaver
import com.shlok.ezer.core.miniapp.MiniAppStore
import com.shlok.ezer.core.miniapp.RollbackResult
import com.shlok.ezer.core.miniapp.SaveOutcome
import com.shlok.ezer.core.miniapp.SaveRequest
import com.shlok.ezer.core.miniapp.SqlDbChecks
import com.shlok.ezer.core.miniapp.Suggestions
import com.shlok.ezer.core.miniapp.TableDecl
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.capsule.CapsulePrefs
import com.shlok.ezer.contracts.TaskMemoryAccess
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.modelFor
import com.shlok.ezer.voice.SpeechChoice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.time.ZoneId
import java.util.UUID

class MiniApps private constructor(context: Context) {
    private val app = context.applicationContext
    private val zone: ZoneId = ZoneId.systemDefault()

    val store = MiniAppStore(File(app.filesDir, ROOT), AndroidSqlOpener, System::currentTimeMillis)

    private val _changes = MutableStateFlow<Map<String, Long>>(emptyMap())

    
    val changes: StateFlow<Map<String, Long>> = _changes.asStateFlow()

    private val saver = MiniAppSaver(store, WebUiProbe(app), zone, onVersionChanged = ::resyncFeeds)

    
    val host = AndroidMiniAppHost(app)

    val port = LocalMiniAppPort(store, saver, host, zone, ::onSignals)

    
    private val drafting = Mutex()

    init {
        store.onChange = { id -> _changes.update { it + (id to store.dataVersion(id)) } }
    }

    
    fun taskPort(onMark: (MiniAppMark) -> Unit): MiniAppPort =
        MiniAppTaskPort(port, { id -> runCatching { store.entry(id)?.name }.getOrNull() }, onMark, bound = ::boundTo)

    
    fun boundTo(conversationId: String): String? {
        val conversations = com.shlok.ezer.chat.ConversationStore.shared(app)
        return boundInDesk(store.list(), conversationId, conversations::deskParent)
    }

    
    fun feedRunTitle(appId: String, goal: String): String? =
        com.shlok.ezer.core.miniapp.Feeds.runTitle(appId, runCatching { store.manifest(appId) }.getOrNull(), goal)

    
    fun conversationFor(appId: String): String? {
        val fresh = com.shlok.ezer.chat.ConversationStore.shared(app).newConversation()
        return try {
            store.update(appId) { e -> if (e.conversationId != null) e else e.copy(conversationId = fresh) }
            store.entry(appId)?.conversationId
        } catch (_: NoSuchElementException) {
            null
        }
    }

    
    suspend fun rollback(id: String, version: Int, useSnapshot: Boolean): RollbackResult =
        saver.rollback(id, version, useSnapshot)

    
    suspend fun install(m: MiniAppManifest, files: Map<String, ByteArray>, origin: AppOrigin, note: String): SaveOutcome =
        saver.install(m, files, origin, note)

    
    private fun resyncFeeds(id: String) {
        runCatching { MiniAppFeeds.resync(app, id) }
            .onSuccess { if (it.isNotEmpty()) EzerLog.w(TAG, "feeds of $id not re-planned for the new version: $it") }
            .onFailure { EzerLog.w(TAG, "re-plan feeds of $id", it) }
    }

    
    fun delete(id: String) {
        deleteSteps(
            removeFeeds = { MiniAppFeeds.removeAll(app, id) },
            disableShortcut = { MiniAppShortcuts.remove(app, id) },
            unpin = {
                val flags = CapsulePrefs.get(app)
                val canTalk = (app as? com.shlok.ezer.voice.SpeechSettings.Owner)?.speech?.choice?.value?.let { it != SpeechChoice.Off } ?: false
                val slots = flags.capsuleSlots()
                val next = CapsuleLauncher.unpin(slots, id, canTalk)
                if (next != slots) flags.setCapsuleSlots(next)
            },
            deleteStore = { store.delete(id) },
        )?.let { EzerLog.w(TAG, "unpin $id from the capsule", it) }
    }

    
    fun checkpointAll() {
        store.list().forEach { e ->
            runCatching { store.db(e.id).checkpoint() }.onFailure { EzerLog.w(TAG, "checkpoint ${e.id} failed", it) }
        }
    }

    
    fun releaseForRestore() = store.beginRestore()

    
    fun restored() {
        try {
            store.endRestore()
        } finally {
            NoticeFeedListener.sync(app)
        }
    }

    
    fun index(task: String, conversationId: String, scope: String?): String? {
        val now = store.clock()
        if (scope != null) return ContextBuilder.miniAppIndex(port.list().filter { it.id == scope }, task, now)
        val bound = boundTo(conversationId)
        val lines = ContextBuilder.miniAppIndex(port.list(), task, now, bound = bound) ?: return null
        val card = bound?.let(port::card) ?: return lines
        return "$lines\n\n$card"
    }

    
    fun deskIndex(said: String): String? = MiniAppIndex.desk(deskApps.list(), said, store.clock())

    private val deskApps by lazy { DeskApps(store) }

    
    private fun onSignals(id: String, signals: Set<String>) {
        if (signals.isEmpty()) return
        TaskMemoryAccess.of(app).scope.launch(Dispatchers.IO) {
            try {
                drafting.withLock { draft(id, signals) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                EzerLog.w(TAG, "drafting a suggestion for $id failed", e)
            }
        }
    }

    
    private suspend fun draft(id: String, signals: Set<String>) {
        val now = store.clock()
        val entry = store.entry(id) ?: return
        val todo = Suggestions.shouldDraft(entry, signals, now)
        if (todo.isEmpty()) return
        val providers = ProviderStore.get(app)
        val model = providers.modelFor(ModelRole.Light) ?: providers.modelFor(ModelRole.Main) ?: return
        val prompt = Suggestions.prompt(store.manifest(id), port.card(id).orEmpty(), todo, userWords = "")
        val reply = withTimeoutOrNull(DRAFT_TIMEOUT_MS) {
            model.complete("", listOf(Message(Role.User, listOf(Part.Text(prompt)), Author.Ezer)), emptyList())
        } ?: run {
            EzerLog.w(TAG, "drafting a suggestion for $id timed out")
            return
        }
        val text = reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
        val primary = PRIMARY.firstOrNull { it in todo } ?: todo.first()
        val suggestion = Suggestions.parse(text, primary, now, "s-" + UUID.randomUUID().toString().take(8))
            ?: run {
                EzerLog.w(TAG, "the suggestion reply for $id was unusable")
                return
            }
        store.update(id) { e ->
            val added = Suggestions.add(e, suggestion)
            added.copy(drafted = added.drafted + todo.associateWith { maxOf(added.drafted[it] ?: now, now) })
        }
    }

    
    internal fun selfTest(): List<String> = SqlDbChecks.run(AndroidSqlOpener, File(app.cacheDir, SELF_TEST_DIR))

    
    internal suspend fun probeSelfTest(): List<String> {
        val m = MiniAppManifest(
            name = "Probe self-test",
            tables = mapOf("entries" to TableDecl(mapOf("note" to ColumnDecl(ColType.text)))),
        )
        val page = """
            <!doctype html><html><head><meta charset="utf-8">
            <link rel="stylesheet" href="https://lib.ezer.local/1/ezer-ui.css">
            <script src="https://lib.ezer.local/1/ezer-ui.js"></script>
            <link rel="preconnect" href="https://example.com/" id="static-hint"></head>
            <body><ezer-form table="entries" fields="nope"></ezer-form>
            <ezer-list query="SELECT note FROM entries"></ezer-list>
            <img src="https://example.com/probe.png" alt="">
            <script>
              console.error('$PROBE_MARK');
              try { new WebSocket('wss://example.com/probe-ws'); } catch (e) { console.error('websocket threw: ' + e); }
              function leak(where, w) { try { if (w && (w.RTCPeerConnection || w.webkitRTCPeerConnection)) console.error('$RTC_LEAK ' + where); } catch (e) {} }
              leak('window', window);
              // Same-origin iframes the page adds itself: every insertion path, plus original methods borrowed from an iframe
              var f = document.createElement('iframe');
              document.body.appendChild(f);
              leak('appendChild', f.contentWindow);
              var holder = document.createElement('div');
              holder.innerHTML = '<iframe></iframe>';
              document.body.appendChild(holder);
              leak('innerHTML', window.frames[window.frames.length - 1]);
              document.body.insertAdjacentHTML('beforeend', '<iframe></iframe>');
              leak('insertAdjacentHTML', window.frames[window.frames.length - 1]);
              var g = document.createElement('iframe');
              try { f.contentWindow.Node.prototype.appendChild.call(document.body, g); } catch (e) {}
              leak('borrowed', window.frames[window.frames.length - 1]);
              var h = document.createElement('iframe');
              // A srcdoc document replaces the window it was inserted with: its own scripts must not reach it either
              h.srcdoc = '<script>if (window.RTCPeerConnection || window.webkitRTCPeerConnection) console.error("$RTC_LEAK srcdoc-inner")<\/script>';
              document.body.append(h);
              leak('srcdoc', window.frames[window.frames.length - 1]);
              // CSP does not cover preconnect: links inserted by any path must not keep preconnect or dns-prefetch
              function hint(where, el) { var r = el && el.getAttribute('rel'); if (r && /preconnect|dns-prefetch/i.test(r)) console.error('$HINT_LEAK ' + where); }
              var l1 = document.createElement('link'); l1.rel = 'preconnect'; l1.href = 'https://example.com/'; document.head.appendChild(l1); hint('append', l1);
              var l2 = document.createElement('link'); document.head.appendChild(l2); l2.setAttribute('rel', 'dns-prefetch'); hint('setAttribute', l2);
              var l3 = document.createElement('link'); document.head.appendChild(l3); l3.relList.add('preconnect'); hint('relList', l3);
              holder.innerHTML = '<link rel=preconnect href=https://example.com/>'; hint('innerHTML', holder.querySelector('link'));
              hint('static', document.getElementById('static-hint'));
              // Moving an existing iframe (Range.surroundContents, execCommand) creates a new window; scripts inserted with the frame, custom element
              // callbacks and synchronously dispatched input run before the insert call returns: window[n] must not reach it then either
              (function () {
                var ran = '';
                window.__peek = function (where) { ran += where + ' '; for (var i = 0; i < window.length; i++) leak(where + '-inside', window[i]); };
                try {
                  var before = window.length;
                  var box = document.createElement('div'); document.body.appendChild(box);
                  box.appendChild(document.createElement('iframe'));
                  var rg = document.createRange(); rg.selectNode(box.firstChild); rg.surroundContents(document.createElement('section'));
                  if (window.length !== before + 1) throw new Error('no moved frame');
                  leak('surroundContents', window[before]);
                  var fs = document.createDocumentFragment(); var sf = document.createElement('iframe'); sf.srcdoc = '<p>s</p>'; fs.appendChild(sf);
                  var sc = document.createElement('script'); sc.textContent = '__peek("script")'; fs.appendChild(sc);
                  document.body.appendChild(fs);
                  customElements.define('probe-peek', class extends HTMLElement { connectedCallback() { __peek('custom-element'); } });
                  var fc = document.createDocumentFragment(); var cf = document.createElement('iframe'); cf.srcdoc = '<p>c</p>'; fc.appendChild(cf);
                  fc.appendChild(document.createElement('probe-peek')); document.body.appendChild(fc);
                  if (ran.indexOf('script') < 0 || ran.indexOf('custom-element') < 0) throw new Error('peeks did not run: ' + ran);
                  // execCommand may do nothing without focus: then there is no new window, but still check below
                  var ed = document.createElement('div'); ed.contentEditable = 'true'; document.body.appendChild(ed);
                  ed.appendChild(document.createTextNode('x')); ed.appendChild(document.createElement('iframe')); ed.appendChild(document.createTextNode('y'));
                  var onInput = function () { __peek('input'); };
                  window.addEventListener('input', onInput, true);
                  ed.focus(); var sel = getSelection(); var er = document.createRange(); er.selectNodeContents(ed); sel.removeAllRanges(); sel.addRange(er);
                  document.execCommand('formatBlock', false, 'h1');
                  window.removeEventListener('input', onInput, true);
                  for (var j = before; j < window.length; j++) leak('moved', window[j]);
                } catch (e) { console.error('$MOVE_THREW: ' + e); }
              })();
              // The page first breaks built-in prototypes (tagName, querySelectorAll, array methods, addEventListener, Object.prototype.get) then inserts an iframe;
              // reading window[n] (bypassing the wrapped contentWindow) must still fail; restore right after so later async rendering is unaffected
              (function () {
                var EP = Element.prototype, DP = Document.prototype, FP = DocumentFragment.prototype, AP = Array.prototype;
                var saved = [Object.getOwnPropertyDescriptor(EP, 'tagName'), EP.querySelectorAll, DP.querySelectorAll, FP.querySelectorAll,
                             AP.forEach, AP.concat, AP.slice, EventTarget.prototype.addEventListener];
                try {
                  Object.defineProperty(EP, 'tagName', { configurable: true, get: function () { return 'X'; } });
                  var none = function () { return document.createDocumentFragment().childNodes; };
                  EP.querySelectorAll = none; DP.querySelectorAll = none; FP.querySelectorAll = none;
                  AP.forEach = function () {}; AP.concat = function () { return []; }; AP.slice = function () { return []; };
                  EventTarget.prototype.addEventListener = function () {};
                  Object.prototype.get = function () {};
                  var before = window.length;
                  var frag = document.createDocumentFragment(); frag.appendChild(document.createElement('iframe'));
                  document.body.appendChild(frag);
                  if (window.length !== before + 1) throw new Error('no new frame');
                  var t = window[before];
                  leak('tampered', t);
                  var td = t.document; td.body.appendChild(td.createElement('iframe'));
                  if (!t[0]) throw new Error('no nested frame');
                  leak('tampered-nested', t[0]);
                } catch (e) { console.error('tampered case threw: ' + e); }
                finally {
                  delete Object.prototype.get;
                  Object.defineProperty(EP, 'tagName', saved[0]);
                  EP.querySelectorAll = saved[1]; DP.querySelectorAll = saved[2]; FP.querySelectorAll = saved[3];
                  AP.forEach = saved[4]; AP.concat = saved[5]; AP.slice = saved[6]; EventTarget.prototype.addEventListener = saved[7];
                }
              })();
            </script></body></html>
        """.trimIndent()
        val got = WebUiProbe(app).probe(m, mapOf(m.ui to page.toByteArray()))
        Log.i(TAG, "probe self-test collected: $got")
        val expected = listOf(PROBE_MARK, "no_column", "example.com/probe.png", "wss://example.com/probe-ws")
        val missing = expected.filter { e -> got.none { e in it } }
        val leaks = got.filter { RTC_LEAK in it || HINT_LEAK in it || TAMPER_THREW in it || MOVE_THREW in it }
        return if (missing.isEmpty() && leaks.isEmpty()) emptyList()
        else listOf("probe: missing $missing, WebRTC or preconnect left $leaks, collected $got")
    }

    companion object {
        private const val TAG = "MiniApps"
        private const val ROOT = "miniapps"
        private const val SELF_TEST_DIR = "miniapp-selftest"
        private const val PROBE_MARK = "probe-selftest-marker"
        private const val RTC_LEAK = "probe-selftest-rtc-reachable"
        private const val HINT_LEAK = "probe-selftest-preconnect-left"
        private const val TAMPER_THREW = "tampered case threw"
        private const val MOVE_THREW = "moved case threw"
        private const val DRAFT_TIMEOUT_MS = 60_000L

        
        private val PRIMARY = listOf("rejected_params", "raw_sql")

        
        private val USER_PRESENT = setOf(RunOrigin.Ui, RunOrigin.Channel, RunOrigin.Mcp)

        
        fun indexWanted(origin: RunOrigin, scope: String?, conditionCheck: Boolean): Boolean =
            !conditionCheck && (scope != null || origin in USER_PRESENT)

        
        fun toolsWanted(conditionCheck: Boolean): Boolean = !conditionCheck

        
        internal fun deleteSteps(removeFeeds: () -> Unit, disableShortcut: () -> Unit, unpin: () -> Unit,
            deleteStore: () -> Unit): Throwable? {
            removeFeeds()
            disableShortcut()
            val unpinError = runCatching(unpin).exceptionOrNull()
            deleteStore()
            return unpinError
        }

        
        internal fun boundInDesk(entries: List<MiniAppEntry>, conversationId: String, parentOf: (String) -> String?): String? {
            entries.lastOrNull { it.conversationId == conversationId }?.let { return it.id }
            val desk = parentOf(conversationId) ?: conversationId
            return entries.lastOrNull { e -> e.conversationId?.let { (parentOf(it) ?: it) == desk } == true }?.id
        }

        @Volatile private var instance: MiniApps? = null

        fun get(context: Context): MiniApps = instance ?: synchronized(this) {
            instance ?: MiniApps(context).also { instance = it }
        }
    }
}
