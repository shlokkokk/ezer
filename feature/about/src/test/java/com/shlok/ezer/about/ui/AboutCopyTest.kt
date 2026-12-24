package com.shlok.ezer.about.ui

import org.junit.Rule
import com.shlok.ezer.i18n.EnglishTexts
import com.shlok.ezer.strings.EnglishStrings
import com.shlok.ezer.about.CheckStatus
import com.shlok.ezer.about.ReleaseInfo
import com.shlok.ezer.about.UpdateState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AboutCopyTest {
    @get:Rule val texts = EnglishTexts()
    @get:Rule val strings = EnglishStrings()

    private val r020 = ReleaseInfo("0.2.0", "Ezer 0.2.0", "- new", "2026-11-05", "https://github.com/shlokkokk/Ezer/releases/tag/v0.2.0", null)
    private val r010 = r020.copy(version = "0.1.0")

    @Test
    fun checkRowStates() {
        assertEquals(AboutCopy.CheckValue(null), AboutCopy.checkValue(UpdateState()))
        assertTrue(AboutCopy.checkValue(UpdateState(status = CheckStatus.Checking)).spinner)
        assertTrue(AboutCopy.checkValue(UpdateState(latest = r020, update = r020, status = CheckStatus.Failed)).dot)
    }
}
