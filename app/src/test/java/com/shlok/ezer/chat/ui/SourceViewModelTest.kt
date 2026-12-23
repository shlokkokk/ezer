package com.shlok.ezer.chat.ui

import com.shlok.ezer.record.runRecordStoreForTest
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.safety.verify.AnswerSource
import com.shlok.ezer.record.RunRecordStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SourceViewModelTest {
    @get:Rule val tmp = TemporaryFolder()
    private val store by lazy { runRecordStoreForTest(tmp.root.resolve("files")) { 1L } }

    @Test fun mapsSavedSourceToObservedTextAndScreenshot() {
        val run = store.open("look at the page")
        run.event(RunEvent.Observed(1, 2, "the page shows the balance 10 yuan", id = 7, title = "balance"))
        run.media(3, byteArrayOf(1, 2, 3))
        run.event(RunEvent.Sources(2, listOf(AnswerSource(7, "read", "com.example.bank", "balance", 2, listOf(3)))))
        run.close()
        val vm = SourceViewModel(store, run.runId, null) { "bank" }
        val item = vm.load().entries.single()
        assertEquals("bank", item.place)
        assertEquals("the page shows the balance 10 yuan", item.text)
        assertEquals(listOf(3), item.screenshots)
        assertTrue(vm.screen(3)?.isFile == true)
    }

    @Test fun oldAnswerKeepsLegacyTextWhenThereIsNoRun() {
        val page = SourceViewModel(store, null, "original evidence").load()
        assertEquals("original evidence", page.legacyText)
        assertEquals(emptyList<SourceEntry>(), page.entries)
        assertNull(SourceViewModel(store, null, null).screen(1))
    }
}
