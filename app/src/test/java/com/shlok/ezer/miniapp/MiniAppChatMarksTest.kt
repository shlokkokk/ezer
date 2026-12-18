package com.shlok.ezer.miniapp

import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.IndexApp
import com.shlok.ezer.core.miniapp.PageCaller
import com.shlok.ezer.core.miniapp.MiniAppEntry
import com.shlok.ezer.core.miniapp.MiniAppMark
import com.shlok.ezer.core.miniapp.MiniAppPort
import com.shlok.ezer.core.miniapp.SaveOutcome
import com.shlok.ezer.core.miniapp.SaveRequest
import com.shlok.ezer.miniapp.ui.MiniAppChatItem
import com.shlok.ezer.miniapp.ui.miniAppChatItems
import com.shlok.ezer.miniapp.ui.undoneBy
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniAppChatMarksTest {
    private val entry = MiniAppEntry("ledger-3f9a", "track spending", 1, 0L, 0L, 0L, AppOrigin.Own)

    private class FakePort(val runResult: ActionResult, val saveResult: SaveOutcome) : MiniAppPort {
        override fun list(): List<IndexApp> = emptyList()
        override fun card(id: String): String? = null
        override fun file(id: String, path: String): String? = null
        override fun query(id: String, action: String?, sql: String?, params: JsonObject, forModel: Boolean): ActionResult = runResult
        override suspend fun run(id: String, action: String, params: JsonObject, source: String, allowAsk: Boolean, page: PageCaller?): ActionResult = runResult
        override fun undo(id: String, batch: Long, source: String): ActionResult = runResult
        override fun batchOf(id: String, table: String, row: Long): Long? = null
        override suspend fun save(req: SaveRequest): SaveOutcome = saveResult
        override fun boundTo(conversationId: String): String? = null
        override fun signals(id: String, signals: Set<String>) {}
    }

    private val req = SaveRequest(null, null, JsonObject(emptyMap()), null, emptyList(), "", confirmDestructive = false, conversationId = null)

    @Test fun taskPortNotesSavesAndWrites() = runBlocking {
        val marks = mutableListOf<MiniAppMark>()
        val port = MiniAppTaskPort(FakePort(ActionResult.Wrote(7L, "insert", listOf(1L)), SaveOutcome.Saved(entry, true, emptyList())),
            nameOf = { if (it == "ledger-3f9a") "track spending" else null }, onMark = { marks += it })
        port.save(req)
        port.run("ledger-3f9a", "add", JsonObject(emptyMap()), "ezer", allowAsk = false)
        port.run("gone-1", "add", JsonObject(emptyMap()), "ezer", allowAsk = false)
        assertEquals(listOf(MiniAppMark("ledger-3f9a", "track spending"), MiniAppMark("ledger-3f9a", "track spending", 7L), MiniAppMark("gone-1", "gone-1", 7L)), marks)
    }

    @Test fun taskPortIgnoresRejectionsAndReads() = runBlocking {
        val marks = mutableListOf<MiniAppMark>()
        val port = MiniAppTaskPort(FakePort(ActionResult.Rejected("no_app", "no"), SaveOutcome.Invalid(listOf("bad"))), { "track spending" }, { marks += it })
        port.save(req)
        port.run("ledger-3f9a", "add", JsonObject(emptyMap()), "ezer", allowAsk = false)
        port.query("ledger-3f9a", "list", null, JsonObject(emptyMap()), forModel = true)
        assertEquals(emptyList<MiniAppMark>(), marks)
    }

    @Test fun chatItemsDedupeSavesAndKeepEachBatch() {
        val marks = listOf(
            MiniAppMark("a", "ledger"),
            MiniAppMark("a", "a", 3L),
            MiniAppMark("a", "expense book"),
            MiniAppMark("a", "a", 3L),
            MiniAppMark("a", "a", 4L),
        )
        assertEquals(
            listOf(MiniAppChatItem.Card("a", "expense book"), MiniAppChatItem.Wrote("a", "a", 3L), MiniAppChatItem.Wrote("a", "a", 4L)),
            miniAppChatItems(marks),
        )
    }

    @Test fun undoCountsAlreadyUndoneAsUndone() {
        assertTrue(undoneBy(ActionResult.Wrote(9L, "undo", listOf(1L))))
        assertTrue(undoneBy(ActionResult.Rejected("already_undone", "x")))
        assertFalse(undoneBy(ActionResult.Rejected("nothing_to_undo", "x")))
        assertFalse(undoneBy(null))
    }
}
