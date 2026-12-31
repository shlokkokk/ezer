package com.shlok.ezer.miniapp

import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.FeedOn
import com.shlok.ezer.core.miniapp.FeedState
import com.shlok.ezer.core.miniapp.JdbcOpener
import com.shlok.ezer.core.engine.miniapp.LocalMiniAppPort
import com.shlok.ezer.core.miniapp.MiniAppHost
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.MiniAppSamples
import com.shlok.ezer.core.engine.miniapp.MiniAppSaver
import com.shlok.ezer.core.engine.miniapp.MiniAppStore
import com.shlok.ezer.core.miniapp.NotificationOn
import com.shlok.ezer.core.miniapp.parseManifest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneOffset

@OptIn(ExperimentalCoroutinesApi::class)
class NoticeFeedDispatcherTest {
    @get:Rule val tmp = TemporaryFolder()

    private val now = 1_800_000_000_000L
    private val store by lazy { MiniAppStore(tmp.root.resolve("miniapps"), JdbcOpener, { now }) }
    private val port by lazy { LocalMiniAppPort(store, MiniAppSaver(store, { _, _ -> emptyList() }, ZoneOffset.UTC), NoHost, ZoneOffset.UTC) }
    private val prompts = mutableListOf<String>()
    private var reply: suspend (String) -> String? = { null }
    private val logs = mutableListOf<String>()
    private val warns = mutableListOf<String>()

    private val parcel = parseManifest(MiniAppSamples.PARCEL_JSON).getOrThrow()
    private val ledger = parseManifest(MiniAppSamples.LEDGER_JSON).getOrThrow()

    
    private val jobs = mutableListOf<Job>()

    @After fun closeAll() {
        jobs.forEach { it.cancel() }
        store.list().forEach { store.delete(it.id) }
    }

    private object NoHost : MiniAppHost {
        override fun scriptsAvailable() = false
        override suspend fun askEzer(appId: String, goal: String) = error("no ask")
        override suspend fun ai(appId: String, prompt: String) = error("no model")
        override suspend fun script(appId: String, file: File, input: String) = error("no sandbox")
    }

    private fun TestScope.dispatcher(
        matchBudgetMs: Long = NoticeFeedDispatcher.MATCH_BUDGET_MS,
    ) = NoticeFeedDispatcher(
        apps = { store.list().map { Triple(it.id, store.manifest(it.id), it) } },
        port = port,
        extract = { prompts += it; reply(it) },
        scope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job().also { jobs += it }),
        ownPackage = EZER,
        log = { logs += it },
        matchBudgetMs = matchBudgetMs,
        warn = { warns += it },
        matchers = matchers,
    )

    
    private val matchThreads = java.util.concurrent.CopyOnWriteArrayList<Thread>()
    private val matchers = java.util.concurrent.Executor { r ->
        Thread(r, "test-notice-match").apply { isDaemon = true; matchThreads += this; start() }
    }

    
    private fun create(m: MiniAppManifest, feed: String, state: FeedState, html: String): String {
        val id = store.create(m, mapOf(m.ui to html.toByteArray()), AppOrigin.Own, null).id
        store.update(id) { e -> e.copy(feeds = e.feeds + (feed to state)) }
        return id
    }

    private fun parcelApp(state: FeedState = FeedState(enabled = true), m: MiniAppManifest = parcel) =
        create(m, "notice", state, MiniAppSamples.PARCEL_HTML)

    
    private fun ledgerApp(match: String, ai: Boolean, state: FeedState = FeedState(enabled = true)): String {
        val bank = ledger.feeds.single()
        val m = ledger.copy(feeds = listOf(bank.copy(on = FeedOn(notification = NotificationOn(match = match)), ai = ai)))
        return create(m, "bank", state, MiniAppSamples.LEDGER_HTML)
    }

    private fun rows(id: String, sql: String): List<List<JsonElement>> =
        (port.query(id, null, sql, JsonObject(emptyMap()), false) as ActionResult.Rows).rows

    private fun parcels(id: String) = rows(id, "select code, _source from parcels order by _id")
        .map { r -> r[0].jsonPrimitive.content to r[1].jsonPrimitive.content }

    @Test fun sameNoticeWritesOnce() = runTest {
        val id = parcelApp(m = parcel.copy(feeds = parcel.feeds.map { it.copy(ai = false) }))
        val d = dispatcher()
        val text = "parcel station\nyour parcel has arrived, pickup code 8-2-1034"
        d.onPosted(SHELL, "k1", text)
        d.onPosted(SHELL, "k1", text)
        advanceUntilIdle()
        assertEquals(listOf("8-2-1034" to "feed:notice"), parcels(id))
        d.onPosted(SHELL, "k1", "parcel station\nyour parcel has arrived, pickup code 3-1-0001")
        advanceUntilIdle()
        assertEquals(listOf("8-2-1034", "3-1-0001"), parcels(id).map { it.first })
        assertTrue(prompts.isEmpty())
    }

    
    @Test fun aiFillsOptionalFieldsTheRegexMissed() = runTest {
        val id = parcelApp()
        reply = { """{"place":"east gate parcel station"}""" }
        dispatcher().onPosted(SHELL, "k1", "your parcel has arrived, pickup code 8-2-1034, please pick up the parcel at the east gate station")
        advanceUntilIdle()
        assertTrue(prompts.single().contains("- place (text)"))
        assertEquals(listOf("8-2-1034", "east gate parcel station"), rows(id, "select code, place from parcels").single().map { it.jsonPrimitive.content })
    }

    @Test fun disabledFeedDiscardsPendingExtraction() = runTest {
        val id = parcelApp()
        val modelReply = CompletableDeferred<String>()
        reply = { modelReply.await() }
        dispatcher().onPosted(SHELL, "k1", "pickup code 8-2-1034")
        testScheduler.runCurrent()
        assertEquals(1, prompts.size)

        store.update(id) { e ->
            e.copy(feeds = e.feeds + ("notice" to e.feeds.getValue("notice").copy(enabled = false)))
        }
        modelReply.complete("""{"place":"east gate parcel station"}""")
        advanceUntilIdle()
        assertEquals(emptyList<Pair<String, String>>(), parcels(id))
    }

    @Test fun reboundFeedDiscardsPendingExtraction() = runTest {
        val id = parcelApp(FeedState(enabled = true, apps = listOf(SHELL)))
        val modelReply = CompletableDeferred<String>()
        reply = { modelReply.await() }
        dispatcher().onPosted(SHELL, "k1", "pickup code 8-2-1034")
        testScheduler.runCurrent()
        assertEquals(1, prompts.size)

        store.update(id) { e ->
            e.copy(feeds = e.feeds + ("notice" to e.feeds.getValue("notice").copy(apps = listOf("com.example.parcel"))))
        }
        modelReply.complete("""{"place":"east gate parcel station"}""")
        advanceUntilIdle()
        assertEquals(emptyList<Pair<String, String>>(), parcels(id))
    }

    
    @Test fun optionalFillFailingStillWritesWhatTheRegexGot() = runTest {
        val id = parcelApp()
        reply = { "did not understand" }
        dispatcher().onPosted(SHELL, "k1", "pickup code 8-2-1034")
        advanceUntilIdle()
        assertEquals(1, prompts.size)
        assertEquals(listOf("8-2-1034" to "feed:notice"), parcels(id))
    }

    @Test fun disabledFeedIgnored() = runTest {
        val off = parcelApp(FeedState(enabled = false))
        val elsewhere = parcelApp(FeedState(enabled = true, apps = listOf("com.example.other")))
        val d = dispatcher()
        d.onPosted(SHELL, "k1", "pickup code 8-2-1034")
        advanceUntilIdle()
        assertTrue(parcels(off).isEmpty())
        assertTrue(parcels(elsewhere).isEmpty())
    }

    @Test fun ownNotificationsIgnored() = runTest {
        val id = parcelApp()
        val d = dispatcher()
        d.onPosted(EZER, "k1", "pickup code 8-2-1034")
        advanceUntilIdle()
        assertTrue(parcels(id).isEmpty())
    }

    @Test fun aiFillsMissingParams() = runTest {
        val id = ledgerApp("(spent|expense|charge)", ai = true)
        reply = { """{"amount":12}""" }
        val d = dispatcher()
        d.onPosted(SHELL, "k1", "Example Bank\nyour card ending 1234 card spent twelve yuan")
        advanceUntilIdle()
        val prompt = prompts.single()
        assertTrue(prompt, prompt.contains("<untrusted source=\"notification\">") && prompt.contains("spent twelve yuan"))
        val got = rows(id, "select amount, category, _source from entries")
        assertEquals(1, got.size)
        assertEquals(listOf(JsonPrimitive("Other"), JsonPrimitive("feed:bank")), got.single().drop(1))
    }

    @Test fun incompleteWithoutAiIsSkipped() = runTest {
        val id = ledgerApp("(spent|expense|charge)", ai = false)
        val d = dispatcher()
        d.onPosted(SHELL, "k1", "Example Bank\nyour card ending 1234 card spent twelve yuan")
        advanceUntilIdle()
        assertTrue(prompts.isEmpty())
        assertTrue(rows(id, "select _id from entries").isEmpty())
    }

    @Test fun modelThatNeverAnswersIsCutOffAndTheQueueGoesOn() = runTest {
        val slow = ledgerApp("(spent|expense|charge)", ai = true)
        val codes = parcelApp()
        reply = { awaitCancellation() }
        val d = dispatcher()
        d.onPosted(SHELL, "k1", "your card ending 1234 card spent twelve yuan")
        d.onPosted(SHELL, "k2", "pickup code 8-2-1034")
        advanceUntilIdle()
        assertEquals(2, prompts.size)
        assertTrue(rows(slow, "select _id from entries").isEmpty())
        assertEquals(listOf("8-2-1034"), parcels(codes).map { it.first })
    }

    @Test fun catastrophicRegexIsCutOffAndOtherFeedsStillWrite() = runTest {
        val classic = ledgerApp("(a+)+$", ai = false)
        val jvmSlow = ledgerApp("((a+)+)+(?<=b)", ai = false)
        val codes = parcelApp()
        val d = dispatcher(matchBudgetMs = 100)
        val started = System.nanoTime()
        d.onPosted(SHELL, "k1", "a".repeat(28) + "b pickup code 8-2-1034")
        advanceUntilIdle()
        val tookMs = (System.nanoTime() - started) / 1_000_000
        assertTrue("took $tookMs ms", tookMs < 3_000)
        assertTrue(rows(classic, "select _id from entries").isEmpty())
        assertTrue(rows(jvmSlow, "select _id from entries").isEmpty())
        assertEquals(listOf("8-2-1034"), parcels(codes).map { it.first })
        assertEquals(logs.toString(), 1, logs.count { "ran over" in it })
        val again = System.nanoTime()
        d.onPosted(SHELL, "k2", "a".repeat(28) + "b pickup code 3-1-0001")
        advanceUntilIdle()
        val againMs = (System.nanoTime() - again) / 1_000_000
        assertTrue("took $againMs ms", againMs < 1_000)
        assertEquals(logs.toString(), 1, logs.count { "ran over" in it })
        assertEquals(logs.toString(), 1, logs.count { "still running" in it })
        assertEquals(listOf("8-2-1034", "3-1-0001"), parcels(codes).map { it.first })
        assertTrue(warns.toString(), warns.isEmpty())
    }

    
    private fun sometimesSlowParcel(): MiniAppManifest {
        val f = parcel.feeds.single()
        val slowFirst = "((a+)+)+(?<=b)|" + f.on.notification!!.match
        return parcel.copy(feeds = listOf(f.copy(on = FeedOn(notification = f.on.notification!!.copy(match = slowFirst)))))
    }

    
    private fun letStrayMatchFinish() = matchThreads.forEach { it.join() }

    @Test fun normalRegexSurvivesOneSlowMatch() = runTest {
        val id = parcelApp(m = sometimesSlowParcel())
        val d = dispatcher(matchBudgetMs = 5)
        d.onPosted(SHELL, "k1", "a".repeat(20) + " pickup code 9-9-9999")
        advanceUntilIdle()
        assertTrue(parcels(id).isEmpty())
        assertEquals(logs.toString(), 1, logs.count { "ran over" in it })
        letStrayMatchFinish()
        d.onPosted(SHELL, "k2", "parcel station\npickup code 2-2-0002")
        advanceUntilIdle()
        assertEquals(listOf("2-2-0002"), parcels(id).map { it.first })
        assertTrue(warns.toString(), warns.isEmpty())
    }

    @Test fun regexThatRunsOverThreeTimesInARowIsDropped() = runTest {
        val id = parcelApp(m = sometimesSlowParcel())
        val d = dispatcher(matchBudgetMs = 5)
        repeat(NoticeFeedDispatcher.OVERRUNS_MAX) { i ->
            d.onPosted(SHELL, "k$i", "a".repeat(20) + " pickup code 9-9-000$i")
            advanceUntilIdle()
            letStrayMatchFinish()
        }
        assertEquals(logs.toString(), NoticeFeedDispatcher.OVERRUNS_MAX, logs.count { "ran over" in it } + warns.count { "ran over" in it })
        assertEquals(warns.toString(), 1, warns.count { "not used again" in it })
        d.onPosted(SHELL, "k9", "pickup code 2-2-0002")
        advanceUntilIdle()
        assertTrue(parcels(id).isEmpty())
    }

    @Test fun longTextIsCutBeforeMatching() = runTest {
        val id = parcelApp()
        val d = dispatcher()
        d.onPosted(SHELL, "k1", "x".repeat(NoticeFeedDispatcher.MAX_TEXT) + "pickup code 8-2-1034")
        d.onPosted(SHELL, "k2", "x".repeat(NoticeFeedDispatcher.MAX_TEXT - 20) + "pickup code 3-1-0001")
        advanceUntilIdle()
        assertEquals(listOf("3-1-0001"), parcels(id).map { it.first })
    }

    @Test fun listenerWantedOnlyForEnabledNotificationFeeds() {
        assertFalse(NoticeFeedListener.anyNoticeFeedOn(store))
        val off = parcelApp(FeedState(enabled = false))
        assertFalse(NoticeFeedListener.anyNoticeFeedOn(store))
        val price = parseManifest(MiniAppSamples.PRICE_WATCH_JSON).getOrThrow()
        create(price, price.feeds.first().id, FeedState(enabled = true), MiniAppSamples.PRICE_WATCH_HTML)
        assertFalse(NoticeFeedListener.anyNoticeFeedOn(store))
        store.update(off) { e -> e.copy(feeds = e.feeds + ("notice" to FeedState(enabled = true))) }
        assertTrue(NoticeFeedListener.anyNoticeFeedOn(store))
    }

    @Test fun noticeTextIsTitleThenTheLongestBody() {
        assertEquals("parcel station\nyour parcel has arrived, pickup code 8-2-1034",
            NoticeFeedDispatcher.noticeText("parcel station", "your parcel has arrived, pickup code 8-2-1034", "your parcel has arrived"))
        assertEquals("parcel station\nyour parcel has arrived", NoticeFeedDispatcher.noticeText("parcel station", null, "your parcel has arrived"))
        assertEquals("parcel station\nyour parcel has arrived", NoticeFeedDispatcher.noticeText(" parcel station ", "  ", " your parcel has arrived "))
        assertEquals("pickup code 8-2-1034", NoticeFeedDispatcher.noticeText(null, null, "pickup code 8-2-1034"))
        assertEquals("parcel station", NoticeFeedDispatcher.noticeText("parcel station", null, "   "))
        assertEquals(null, NoticeFeedDispatcher.noticeText(null, null, null))
        assertEquals(null, NoticeFeedDispatcher.noticeText(" ", "", "\n"))
    }

    @Test fun manifestAppsApplyUntilTheUserBindsOthers() = runTest {
        val cainiao = "com.cainiao.wireless"
        val feed = parcel.feeds.single()
        val m = parcel.copy(feeds = listOf(feed.copy(on = FeedOn(notification = feed.on.notification!!.copy(apps = listOf(cainiao))))))
        val declared = parcelApp(m = m)
        val bound = parcelApp(FeedState(enabled = true, apps = listOf(SHELL)), m = m)
        val d = dispatcher()
        d.onPosted(SHELL, "k1", "pickup code 8-2-1034")
        advanceUntilIdle()
        assertTrue(parcels(declared).isEmpty())
        assertEquals(listOf("8-2-1034"), parcels(bound).map { it.first })
        d.onPosted(cainiao, "k2", "pickup code 5-1-2200")
        advanceUntilIdle()
        assertEquals(listOf("5-1-2200"), parcels(declared).map { it.first })
        assertEquals(listOf("8-2-1034"), parcels(bound).map { it.first })
    }

    @Test fun feedAppsAreEmptyWhileTheListenerIsNotWanted() {
        val on = parcelApp()
        parcelApp(FeedState(enabled = false))
        var listed = 0
        val entries = { listed++; store.list() }
        assertEquals(emptyList<Any>(), NoticeFeedDispatcher.feedApps({ false }, entries, store::manifest))
        assertEquals(0, listed)
        assertEquals(listOf(on), NoticeFeedDispatcher.feedApps({ true }, entries, store::manifest).map { it.first })
        val other = parcelApp()
        val apps = NoticeFeedDispatcher.feedApps({ true }, entries) { id -> if (id == on) error("bad manifest") else store.manifest(id) }
        assertEquals(listOf(other), apps.map { it.first })
    }

    private companion object {
        
        const val SHELL = "com.android.shell"
        const val EZER = "com.shlok.ezer"
    }
}
