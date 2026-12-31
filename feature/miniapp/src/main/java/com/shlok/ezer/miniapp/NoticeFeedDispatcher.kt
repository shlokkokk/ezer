package com.shlok.ezer.miniapp

import com.shlok.ezer.diag.EzerLog
import android.app.Notification
import android.content.Context
import android.os.Bundle
import android.service.notification.StatusBarNotification
import android.util.Log
import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.FeedDecl
import com.shlok.ezer.core.miniapp.FeedState
import com.shlok.ezer.core.engine.miniapp.Feeds
import com.shlok.ezer.core.engine.miniapp.LocalMiniAppPort
import com.shlok.ezer.core.miniapp.MiniAppEntry
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.NoticeHit
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.modelFor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import java.util.concurrent.FutureTask
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

class NoticeFeedDispatcher(
    private val apps: () -> List<Triple<String, MiniAppManifest, MiniAppEntry>>,
    private val port: LocalMiniAppPort,
    private val extract: suspend (String) -> String?,
    private val scope: CoroutineScope,
    
    private val ownPackage: String? = null,
    private val log: (String) -> Unit = {},
    private val matchBudgetMs: Long = MATCH_BUDGET_MS,
    private val extractTimeoutMs: Long = EXTRACT_TIMEOUT_MS,
    
    private val warn: (String) -> Unit = log,
    
    private val matchers: Executor = MATCHERS,
) {
    private class Pending(val pkg: String, val key: String, val text: () -> String?)

    private val queue = Channel<Pending>(QUEUE_MAX, BufferOverflow.DROP_OLDEST)

    
    private val seen = LinkedHashSet<String>()

    
    private val stray = HashMap<String, FutureTask<*>>()
    private val overruns = HashMap<String, Int>()
    private val tooSlow = HashSet<String>()

    init {
        scope.launch {
            for (p in queue) {
                try {
                    handle(p)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log("notice feed failed: ${e.javaClass.simpleName}")
                }
            }
        }
    }

    
    fun onPosted(pkg: String, key: String, text: String) = enqueue(Pending(pkg, key) { text })

    private fun enqueue(p: Pending) {
        if (p.pkg == ownPackage) return
        queue.trySend(p)
    }

    private suspend fun handle(p: Pending) {
        val text = p.text()?.take(MAX_TEXT)?.takeIf { it.isNotBlank() } ?: return
        val mark = p.key + "\u0000" + sha1(text)
        if (mark in seen) return
        var hit = false
        for ((id, manifest, entry) in apps()) {
            val feeds = manifest.feeds.mapNotNull { f ->
                entry.feeds[f.id]?.takeIf { it.enabled && f.on.notification != null }?.let { f to it }
            }
            for (pair in feeds) {
                val h = match(id, pair, p.pkg, text, manifest) ?: continue
                val (feed, state) = pair
                if (apps().none { (appId, current, enabled) ->
                        appId == id && enabled.version == entry.version && enabled.feeds[feed.id] == state && feed in current.feeds
                    }
                ) continue
                hit = true
                val full = complete(h, manifest, text) ?: continue
                val result = port.runNoticeFeed(id, entry.version, state, full)
                if (result is ActionResult.Rejected) log("notice feed ${feed.id} of $id rejected: ${result.code}")
            }
        }
        if (hit) remember(mark)
    }

    
    private fun match(appId: String, pair: Pair<FeedDecl, FeedState>, pkg: String, text: String, manifest: MiniAppManifest): NoticeHit? {
        val name = "notice feed ${pair.first.id} of $appId"
        val slow = appId + "\u0000" + pair.first.id + "\u0000" + pair.first.on.notification?.match
        if (slow in tooSlow) return null
        stray[slow]?.let { prev ->
            if (!prev.isDone) {
                log("$name: last match still running, skipped")
                return null
            }
            stray.remove(slow)
        }
        val started = CountDownLatch(1)
        val task = FutureTask {
            started.countDown()
            Feeds.matchNotice(listOf(pair), pkg, text, manifest).firstOrNull()
        }
        matchers.execute(task)
        return try {
            started.await(START_WAIT_MS, TimeUnit.MILLISECONDS)
            task.get(matchBudgetMs, TimeUnit.MILLISECONDS).also { overruns.remove(slow) }
        } catch (_: TimeoutException) {
            stray[slow] = task
            val n = (overruns[slow] ?: 0) + 1
            if (n >= OVERRUNS_MAX) {
                overruns.remove(slow)
                tooSlow += slow
                warn("$name: match ran over $matchBudgetMs ms $n times in a row, not used again")
            } else {
                overruns[slow] = n
                log("$name: match ran over $matchBudgetMs ms ($n)")
            }
            null
        } catch (e: ExecutionException) {
            log("$name: match failed: ${e.cause?.javaClass?.simpleName}")
            null
        }
    }

    
    private suspend fun complete(hit: NoticeHit, manifest: MiniAppManifest, text: String): NoticeHit? {
        val asIs = hit.takeIf { it.complete }
        if (!hit.feed.ai || (hit.complete && hit.missing.isEmpty())) return asIs
        val action = manifest.actions[hit.feed.then] ?: return asIs
        val prompt = Feeds.extractPrompt(action, manifest, text)
        val reply = withTimeoutOrNull(extractTimeoutMs) { extract(prompt) } ?: run {
            log("notice feed ${hit.feed.id}: no extraction")
            return asIs
        }
        val extracted = Feeds.parseExtract(reply) ?: return asIs
        return Feeds.fillExtracted(hit, extracted, manifest).takeIf { it.complete }
    }

    private fun sha1(text: String): String =
        MessageDigest.getInstance("SHA-1").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun remember(mark: String) {
        seen.remove(mark)
        seen.add(mark)
        while (seen.size > SEEN_MAX) seen.remove(seen.first())
    }

    companion object {
        
        const val MAX_TEXT = 2_000
        
        const val MATCH_BUDGET_MS = 1_000L
        
        const val OVERRUNS_MAX = 3
        
        private const val START_WAIT_MS = 5_000L
        
        const val EXTRACT_TIMEOUT_MS = 30_000L
        
        const val SEEN_MAX = 500
        
        private const val QUEUE_MAX = 64
        private const val TAG = "MiniAppNotice"

        
        private val MATCHERS = ThreadPoolExecutor(0, Int.MAX_VALUE, 30L, TimeUnit.SECONDS, SynchronousQueue()) { r ->
            Thread(r, "miniapp-notice-match").apply {
                isDaemon = true
            }
        }

        @Volatile private var instance: NoticeFeedDispatcher? = null

        
        fun get(context: Context): NoticeFeedDispatcher = instance ?: synchronized(this) {
            instance ?: run {
                val app = context.applicationContext
                NoticeFeedDispatcher(
                    apps = { feedApps(app) },
                    port = MiniApps.get(app).port,
                    extract = { prompt -> extractWithLightModel(app, prompt) },
                    scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                    ownPackage = app.packageName,
                    log = { Log.i(TAG, it) },
                    warn = { EzerLog.w(TAG, it) },
                )
            }.also { instance = it }
        }

        
        fun post(context: Context, sbn: StatusBarNotification) {
            val pkg = sbn.packageName ?: return
            if (pkg == context.packageName) return
            val extras = sbn.notification?.extras
            get(context).enqueue(Pending(pkg, sbn.key ?: return) { noticeText(extras) })
        }

        
        internal fun noticeText(title: CharSequence?, big: CharSequence?, text: CharSequence?): String? {
            val body = big?.takeIf { it.isNotBlank() } ?: text
            return listOfNotNull(title, body).map { it.toString().trim() }.filter { it.isNotEmpty() }
                .joinToString("\n").takeIf { it.isNotEmpty() }
        }

        private fun noticeText(extras: Bundle?): String? = extras?.let {
            noticeText(
                it.getCharSequence(Notification.EXTRA_TITLE),
                it.getCharSequence(Notification.EXTRA_BIG_TEXT),
                it.getCharSequence(Notification.EXTRA_TEXT),
            )
        }

        private fun feedApps(app: Context): List<Triple<String, MiniAppManifest, MiniAppEntry>> =
            feedApps({ NoticeFeedListener.keepBound(app) }, { MiniApps.get(app).store.list() }, { MiniApps.get(app).store.manifest(it) })

        
        internal fun feedApps(on: () -> Boolean, entries: () -> List<MiniAppEntry>,
            manifest: (String) -> MiniAppManifest): List<Triple<String, MiniAppManifest, MiniAppEntry>> {
            if (!on()) return emptyList()
            return entries().filter { e -> e.feeds.values.any { it.enabled } }.mapNotNull { e ->
                runCatching { Triple(e.id, manifest(e.id), e) }.getOrNull()
            }
        }

        
        private suspend fun extractWithLightModel(app: Context, prompt: String): String? {
            val providers = ProviderStore.get(app)
            val model = providers.modelFor(ModelRole.Light) ?: providers.modelFor(ModelRole.Main) ?: return null
            val reply = model.complete("", listOf(Message(Role.User, listOf(Part.Text(prompt)), Author.Ezer)), emptyList())
            return reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
        }
    }
}
