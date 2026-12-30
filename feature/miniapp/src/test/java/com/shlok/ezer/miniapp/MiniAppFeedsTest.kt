package com.shlok.ezer.miniapp

import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.FeedDecl
import com.shlok.ezer.core.miniapp.FeedOn
import com.shlok.ezer.core.miniapp.FeedState
import com.shlok.ezer.core.miniapp.JdbcOpener
import com.shlok.ezer.core.miniapp.MiniAppJson
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.MiniAppSamples
import com.shlok.ezer.core.engine.miniapp.MiniAppSaver
import com.shlok.ezer.core.engine.miniapp.MiniAppStore
import com.shlok.ezer.core.miniapp.SaveOutcome
import com.shlok.ezer.core.miniapp.SaveRequest
import com.shlok.ezer.core.miniapp.ScheduleOn
import com.shlok.ezer.core.miniapp.WebCheckOn
import com.shlok.ezer.core.miniapp.parseManifest
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.trigger.ConditionNotify
import com.shlok.ezer.core.trigger.TriggerDefinition
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.ZoneOffset
import kotlin.random.Random

class MiniAppFeedsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val now = 1_800_000_000_000L
    private val store by lazy { MiniAppStore(tmp.root.resolve("miniapps"), JdbcOpener, { now }, Random(5)) }
    private val scheduled = mutableListOf<TriggerDefinition>()
    private val removed = mutableListOf<String>()
    private var ids = 0
    private val switch by lazy {
        FeedSwitch(store, conversationFor = { "conv-bound" }, schedule = { scheduled += it }, unschedule = { removed += it },
            planned = { scheduled.filter { it.id !in removed } }, zone = ZoneOffset.UTC, newId = { "feed-${++ids}" })
    }

    @After fun closeAll() = store.list().forEach { store.delete(it.id) }

    private fun priceWatch(): String {
        val m = parseManifest(MiniAppSamples.PRICE_WATCH_JSON).getOrThrow()
        val web = FeedDecl("cheaper", "note it when the price drops", FeedOn(webCheck = WebCheckOn("current price is below the target price", 60)), "record_price", goal = "look at the current price")
        return store.create(m.copy(feeds = m.feeds + web), mapOf(m.ui to MiniAppSamples.PRICE_WATCH_HTML.toByteArray()), AppOrigin.Own, null).id
    }

    private fun parcel(): String {
        val m = parseManifest(MiniAppSamples.PARCEL_JSON).getOrThrow()
        return store.create(m, mapOf(m.ui to MiniAppSamples.PARCEL_HTML.toByteArray()), AppOrigin.Own, null).id
    }

    @Test fun scheduleFeedBecomesAPlanThatPassesTriggerChecks() {
        val app = priceWatch()
        assertTrue(switch.enable(app, "daily", emptyList()).isSuccess)

        val def = scheduled.single()
        val again = def.copy()
        assertEquals(def, again)
        assertEquals(app, def.miniappId)
        assertEquals("daily", def.miniappFeed)
        assertEquals("conv-bound", def.threadId)
        assertEquals(listOf("09:00", "21:00"), def.calendarClocks())
        assertTrue(def.goal.contains(app) && def.goal.contains("record_price"))
        assertEquals(FeedState(enabled = true, triggerId = def.id), store.entry(app)!!.feeds["daily"])
    }

    @Test fun webCheckFeedBecomesAConditionPlan() {
        val app = priceWatch()
        assertTrue(switch.enable(app, "cheaper", emptyList()).isSuccess)
        val def = scheduled.single()
        assertEquals("current price is below the target price", def.conditionGoal)
        assertEquals(ConditionNotify.EachTimeMet, def.notifyWhen)
        assertEquals(60 * 60_000L, def.intervalMs)
    }

    @Test fun notificationEnableDoesNotSchedule() {
        val app = parcel()
        assertTrue(switch.enable(app, "notice", listOf("com.example.courier")).isSuccess)
        assertEquals(emptyList<TriggerDefinition>(), scheduled)
        assertEquals(FeedState(enabled = true, apps = listOf("com.example.courier")), store.entry(app)!!.feeds["notice"])
    }

    
    @Test fun resyncReplansEnabledFeedsAndTurnsOffMissingOnes() {
        val app = priceWatch()
        switch.enable(app, "daily", emptyList())
        store.update(app) { it.copy(feeds = it.feeds + ("gone" to FeedState(enabled = true, apps = listOf("com.x"), triggerId = "t-old"))) }
        assertEquals(emptyList<String>(), switch.resync(app))
        assertEquals(listOf("feed-1", "t-old"), removed)
        val feeds = store.entry(app)!!.feeds
        assertEquals(FeedState(enabled = true, triggerId = "feed-2"), feeds["daily"])
        assertEquals(FeedState(enabled = false, apps = listOf("com.x")), feeds["gone"])
        assertEquals(listOf("feed-2"), scheduled.map { it.id }.filter { it !in removed })
    }

    
    @Test fun savingANewVersionReplansEnabledFeeds() = runBlocking {
        val app = priceWatch()
        switch.enable(app, "daily", emptyList())
        switch.enable(app, "cheaper", emptyList())
        val saver = MiniAppSaver(store, { _, _ -> emptyList() }, ZoneOffset.UTC, onVersionChanged = { switch.resync(it) })
        val old = store.manifest(app)
        val daily = old.feeds.first { it.id == "daily" }
        val noon = FeedDecl("noon", "note one at noon", FeedOn(schedule = ScheduleOn(dailyAt = listOf("12:00"))), "record_price", goal = "look at the current price")
        val next = old.copy(feeds = listOf(daily.copy(on = FeedOn(schedule = ScheduleOn(dailyAt = listOf("08:00")))), noon))
        val json = MiniAppJson.encodeToJsonElement(MiniAppManifest.serializer(), next).jsonObject
        val out = saver.save(SaveRequest(app, 1, json, null, emptyList(), "note in the morning", confirmDestructive = false, conversationId = null))
        assertTrue(out.toString(), out is SaveOutcome.Saved)

        assertEquals(setOf("feed-1", "feed-2"), removed.toSet())
        val live = scheduled.filter { it.id !in removed }
        assertEquals(listOf("daily"), live.map { it.miniappFeed })
        assertEquals(listOf("08:00"), live.single().calendarClocks())
        val feeds = store.entry(app)!!.feeds
        assertEquals(FeedState(enabled = true, triggerId = live.single().id), feeds["daily"])
        assertEquals(FeedState(enabled = false), feeds["cheaper"])
        assertFalse(feeds["noon"]?.enabled == true)
    }

    @Test fun enablingAgainReplacesTheOldPlan() {
        val app = priceWatch()
        switch.enable(app, "daily", emptyList())
        switch.enable(app, "daily", emptyList())
        assertEquals(listOf("feed-1"), removed)
        assertEquals("feed-2", store.entry(app)!!.feeds["daily"]!!.triggerId)
    }

    @Test fun unknownFeedOrAppFailsWithoutScheduling() {
        val app = priceWatch()
        assertTrue(switch.enable(app, "nope", emptyList()).isFailure)
        assertTrue(switch.enable("missing-0000", "daily", emptyList()).isFailure)
        assertEquals(emptyList<TriggerDefinition>(), scheduled)
    }

    @Test fun noBoundConversationFailsWithoutScheduling() {
        val app = priceWatch()
        val s = FeedSwitch(store, { null }, { scheduled += it }, { removed += it }, { scheduled }, ZoneOffset.UTC, { "x" })
        assertTrue(s.enable(app, "daily", emptyList()).isFailure)
        assertEquals(emptyList<TriggerDefinition>(), scheduled)
    }

    @Test fun disableRemovesThePlanAndKeepsTheBinding() {
        val app = parcel()
        switch.enable(app, "notice", listOf("com.example.courier"))
        switch.disable(app, "notice")
        assertEquals(FeedState(enabled = false, apps = listOf("com.example.courier")), store.entry(app)!!.feeds["notice"])

        val watch = priceWatch()
        switch.enable(watch, "daily", emptyList())
        switch.disable(watch, "daily")
        assertEquals(listOf("feed-1"), removed)
        val state = store.entry(watch)!!.feeds["daily"]!!
        assertFalse(state.enabled)
        assertNull(state.triggerId)
    }

    @Test fun removeAllDropsEveryPlanOfTheAppEvenOnesTheIndexLostTrackOf() {
        val app = priceWatch()
        switch.enable(app, "daily", emptyList())
        switch.enable(app, "cheaper", emptyList())
        val other = priceWatch()
        switch.enable(other, "daily", emptyList())
        store.update(app) { it.copy(feeds = it.feeds - "cheaper") }

        switch.removeAll(app)
        assertEquals(setOf("feed-1", "feed-2"), removed.toSet())
        assertTrue(store.entry(app)!!.feeds.values.none { it.enabled || it.triggerId != null })

        switch.enable(app, "daily", emptyList())
        store.delete(app)
        switch.removeAll(app)
        assertTrue("feed-4" in removed)
        assertFalse("feed-3" in removed)
    }

    @Test fun indexGoesToPresentSourcesAndFeedRunsOnly() {
        assertTrue(MiniApps.indexWanted(RunOrigin.Ui, null, conditionCheck = false))
        assertTrue(MiniApps.indexWanted(RunOrigin.Channel, null, conditionCheck = false))
        assertTrue(MiniApps.indexWanted(RunOrigin.Mcp, null, conditionCheck = false))
        assertTrue(MiniApps.indexWanted(RunOrigin.Trigger, "ledger-3f9a", conditionCheck = false))
        assertFalse(MiniApps.indexWanted(RunOrigin.Trigger, null, conditionCheck = false))
        assertFalse(MiniApps.indexWanted(RunOrigin.Child, null, conditionCheck = false))
        assertFalse(MiniApps.indexWanted(RunOrigin.Trigger, "ledger-3f9a", conditionCheck = true))
    }

    @Test fun taskGetsMiniAppToolsUnlessItIsAConditionCheck() {
        assertFalse(MiniApps.toolsWanted(conditionCheck = true))
        assertTrue(MiniApps.toolsWanted(conditionCheck = false))
    }
}
