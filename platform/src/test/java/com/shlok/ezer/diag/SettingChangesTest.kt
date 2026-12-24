package com.shlok.ezer.diag

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingChangesTest {
    @Test fun aTextIsNeverShownBecauseItCanBeAKey() {
        assertEquals("is now true", SettingChanges.value("dark", true))
        assertEquals("is now 3", SettingChanges.value("size", 3))
        assertEquals("changed", SettingChanges.value("api_key", "abc123secret"))
        assertEquals("changed", SettingChanges.value("list", setOf("a@example.com")))
        assertEquals("was removed", SettingChanges.value("size", null))
        assertEquals("were all cleared", SettingChanges.value(null, null))
    }
}
