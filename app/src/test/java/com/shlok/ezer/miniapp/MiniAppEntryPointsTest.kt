package com.shlok.ezer.miniapp

import com.shlok.ezer.capsule.ui.MiniAppSlotName
import com.shlok.ezer.capsule.ui.miniAppSlotName
import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.MiniAppEntry
import com.shlok.ezer.miniapp.ui.recent
import org.junit.Assert.assertEquals
import org.junit.Test

class MiniAppEntryPointsTest {
    private fun entry(id: String, createdMs: Long, usedMs: Long) =
        MiniAppEntry(id, id, 1, createdMs, createdMs, usedMs, AppOrigin.Own)

    @Test fun recentlyUsedFirstThenNewest() {
        val apps = listOf(
            entry("old-unused", createdMs = 100, usedMs = 0),
            entry("used-early", createdMs = 50, usedMs = 300),
            entry("new-unused", createdMs = 200, usedMs = 0),
            entry("used-late", createdMs = 10, usedMs = 900),
        )
        assertEquals(listOf("used-late", "used-early", "new-unused", "old-unused"), recent(apps).map { it.id })
        assertEquals(recent(apps).map { it.id }, recent(apps.reversed()).map { it.id })
        assertEquals(emptyList<MiniAppEntry>(), recent(emptyList()))
    }

    @Test fun pinnedSlotNameSaysWhenTheAppIsGone() {
        val names = mapOf("ledger-3f9a" to "ledger")
        assertEquals(MiniAppSlotName.Loading, miniAppSlotName("ledger-3f9a", null))
        assertEquals(MiniAppSlotName.Named("ledger"), miniAppSlotName("ledger-3f9a", names))
        assertEquals(MiniAppSlotName.Deleted, miniAppSlotName("parcel-0b1c", names))
        assertEquals(MiniAppSlotName.Deleted, miniAppSlotName(null, names))
        assertEquals(MiniAppSlotName.Deleted, miniAppSlotName("ledger-3f9a", emptyMap()))
    }
}
