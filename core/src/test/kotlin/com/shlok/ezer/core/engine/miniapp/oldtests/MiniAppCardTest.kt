package com.shlok.ezer.core.engine.miniapp.oldtests

import com.shlok.ezer.core.miniapp.*
import com.shlok.ezer.core.engine.miniapp.MiniAppCard

import com.shlok.ezer.core.miniapp.MiniAppSamples.LEDGER_JSON
import com.shlok.ezer.core.miniapp.MiniAppSamples.PRICE_WATCH_JSON
import com.shlok.ezer.core.engine.prompt.Feedback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class MiniAppCardTest {
    private val at = 1_800_000_000_000L // 2027-01-15 08:00 UTC
    private fun entry(id: String, name: String, origin: AppOrigin = AppOrigin.Own, feeds: Map<String, FeedState> = emptyMap()) =
        MiniAppEntry(id, name, 3, at, at, at, origin, feeds = feeds)

    private val ledger = parseManifest(LEDGER_JSON).getOrThrow()

    private fun ledgerCard(origin: AppOrigin = AppOrigin.Own) = MiniAppCard.render(
        entry("ledger-3f9a", "Ledger", origin, feeds = mapOf("bank" to FeedState(enabled = true))),
        ledger,
        counts = mapOf("entries" to 3),
        files = mapOf("ui/index.html" to 512L),
        outline = mapOf("ui/index.html" to listOf("ezer-form", "ezer-list")),
        zone = ZoneOffset.UTC,
    )

    @Test fun cardListsActionsAndCounts() {
        val card = ledgerCard()
        assertTrue(card, card.lines().first().startsWith("ledger-3f9a · Ledger · version 3"))
        assertTrue(card, "2027-01-15 08:00" in card)
        assertTrue(card, "forEzer: ${ledger.forEzer}" in card)
        assertTrue(card, "entries 3 rows: amount money required, category enum(Food|Transport|Shopping|Other) default Other, note text, at time default now" in card)
        assertTrue(card, "add(amount*, category, note, at) insert entries · Log an entry" in card)
        assertTrue(card, "remove(_id*) delete entries · Delete" in card)
        assertTrue(card, "summary(from: at >=, to: at <=) aggregate entries · Summary" in card)
        assertTrue(card, "bank notification → add · on · Log bank debit notifications automatically" in card)
        assertTrue(card, "ui/index.html 512 B: ezer-form, ezer-list" in card)
        assertTrue(card, "uses: ai" in card)
        assertFalse(card, "origin" in card)
    }

    @Test fun feedsStillOffSayOnlyTheUserCanSwitchThemOnAndWhere() {
        val offNote = Feedback.format("miniapp.feeds_off_notification", "feeds" to "bank (Log bank debit notifications automatically)")
        val off = MiniAppCard.render(entry("ledger-3f9a", "Ledger"), ledger, mapOf("entries" to 0), emptyMap(), emptyMap(), ZoneOffset.UTC)
        assertTrue(off, offNote in off)
        assertFalse(ledgerCard(), "Data sources still off" in ledgerCard())

        val price = parseManifest(PRICE_WATCH_JSON).getOrThrow()
        val timed = MiniAppCard.render(entry("price-8c21", "Price watch"), price, emptyMap(), emptyMap(), emptyMap(), ZoneOffset.UTC)
        assertTrue(timed, Feedback.format("miniapp.feeds_off", "feeds" to "daily (Check current prices twice a day)") in timed)
        assertEquals(null, MiniAppCard.feedsOffNote(ledger.copy(feeds = emptyList()), emptyMap()))
    }

    @Test fun deferredActionsShowTheirParams() {
        val m = parseManifest(PRICE_WATCH_JSON).getOrThrow()
        val withAi = m.copy(
            uses = m.uses + setOf("ai", "script"),
            actions = m.actions + mapOf(
                "guess" to ActionDecl("Guess price", ActionKind.ai, prompt = "Guess the price of {{name}}", params = listOf("name", "hint"), then = "record_price"),
                "tidy" to ActionDecl("Tidy", ActionKind.script, file = "scripts/tidy.py", writes = listOf("remove_product")),
                "check_one" to ActionDecl("Check this one", ActionKind.ask_ezer, goal = "Open {{url}} and check the price of \"{{name}}\"", params = listOf("product", "name", "url")),
            ),
        )
        val card = MiniAppCard.render(entry("price-8c21", "Price watch"), withAi, mapOf("products" to 2, "prices" to 0), emptyMap(), emptyMap(), ZoneOffset.UTC)
        assertTrue(card, "check_now() ask_ezer · Check now" in card)
        assertTrue(card, "check_one(product, name*, url*) ask_ezer · Check this one" in card)
        assertTrue(card, "guess(name*, hint) ai → record_price · Guess price" in card)
        assertTrue(card, "tidy() script scripts/tidy.py writes remove_product · Tidy" in card)
        assertTrue(card, "prices 0 rows: product ref→products required, price money required, at time default now" in card)
        assertTrue(card, "daily schedule → record_price · off · Check current prices twice a day" in card)
    }

    @Test fun foreignAppsSayWhoWroteTheText() {
        val card = ledgerCard(AppOrigin.Imported)
        assertTrue(card, "origin: imported" in card)
    }

    @Test fun outlineFindsComponentsAndFunctions() {
        val html = """
            <ezer-form action="add"></ezer-form>
            <ezer-list action="summary"></ezer-list>
            <ezer-form action="remove"></ezer-form>
            <script>
              function refresh() { load() }
              const total = (rows) => rows.length
              const asyncSum = async (rows) => 0
              const label = "const fake = 1"
              async function load() {}
            </script>
        """.trimIndent()
        assertEquals(listOf("ezer-form", "ezer-list", "refresh", "total", "asyncSum", "load"), MiniAppCard.outline(html))
    }
}
