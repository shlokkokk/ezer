package com.shlok.ezer.miniapp

import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.IndexApp
import com.shlok.ezer.core.miniapp.PageCaller
import com.shlok.ezer.core.miniapp.MiniAppEntry
import com.shlok.ezer.core.miniapp.MiniAppPort
import com.shlok.ezer.core.miniapp.SaveOutcome
import com.shlok.ezer.core.miniapp.SaveRequest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MiniAppBoundConversationTest {
    private fun entry(id: String, conversation: String?) = MiniAppEntry(id, id, 1, 0L, 0L, 0L, AppOrigin.Own, conversation)

    private val parents = mapOf("child-1" to "desk", "child-2" to "desk", "other-child" to "other")

    @Test fun aNewDeskChildFindsTheAppBoundToItsSibling() {
        val entries = listOf(entry("ledger-3f9a", "child-1"))
        assertEquals("ledger-3f9a", MiniApps.boundInDesk(entries, "child-2", parents::get))
        assertEquals("ledger-3f9a", MiniApps.boundInDesk(entries, "desk", parents::get))
    }

    @Test fun aNewDeskChildFindsTheAppBoundToItsDesk() {
        val entries = listOf(entry("ledger-3f9a", "desk"))
        assertEquals("ledger-3f9a", MiniApps.boundInDesk(entries, "child-1", parents::get))
    }

    @Test fun otherConversationsStayUnbound() {
        val entries = listOf(entry("ledger-3f9a", "child-1"), entry("price-8c21", null))
        assertNull(MiniApps.boundInDesk(entries, "other-child", parents::get))
        assertNull(MiniApps.boundInDesk(entries, "plain", parents::get))
    }

    @Test fun ownBindingWinsThenTheLatestInTheDesk() {
        val entries = listOf(entry("ledger-3f9a", "child-2"), entry("price-8c21", "child-1"))
        assertEquals("ledger-3f9a", MiniApps.boundInDesk(entries, "child-2", parents::get))
        assertEquals("price-8c21", MiniApps.boundInDesk(entries, "desk", parents::get))
    }

    @Test fun theTaskPortAnswersBoundToThroughTheDesk() {
        val base = object : MiniAppPort {
            override fun list(): List<IndexApp> = emptyList()
            override fun card(id: String): String? = null
            override fun file(id: String, path: String): String? = null
            override fun query(id: String, action: String?, sql: String?, params: JsonObject, forModel: Boolean): ActionResult = error("unused")
            override suspend fun run(id: String, action: String, params: JsonObject, source: String, allowAsk: Boolean, page: PageCaller?): ActionResult = error("unused")
            override fun undo(id: String, batch: Long, source: String): ActionResult = error("unused")
            override fun batchOf(id: String, table: String, row: Long): Long? = null
            override suspend fun save(req: SaveRequest): SaveOutcome = error("unused")
            override fun boundTo(conversationId: String): String? = null
            override fun signals(id: String, signals: Set<String>) {}
        }
        val port = MiniAppTaskPort(base, { null }, { }, bound = { if (it == "child-2") "ledger-3f9a" else null })
        assertEquals("ledger-3f9a", port.boundTo("child-2"))
        assertNull(port.boundTo("plain"))
    }
}
