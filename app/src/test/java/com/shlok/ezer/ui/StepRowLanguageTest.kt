package com.shlok.ezer.ui

import com.shlok.ezer.chat.ChatStoreForTest
import com.shlok.ezer.platform.R as PlatformR
import com.shlok.ezer.i18n.UiText
import com.shlok.ezer.i18n.UiTexts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import com.shlok.ezer.chat.StepRow
import com.shlok.ezer.chat.StepState

class StepRowLanguageTest {

    @Before
    fun setUp() {
        UiText.source = object : UiTexts {
            override fun string(id: Int, args: Array<out Any?>): String =
                if (id == PlatformR.string.ui_locale) "en" else ""

            override fun plural(id: Int, count: Int, args: Array<out Any?>): String = ""
        }
    }

    @Test
    fun testShouldHideChineseReason() {
        assertTrue(ChatStoreForTest.hidesRawReason("\u70b9\u51fb\u641c\u7d22\u6309\u94ae\u67e5\u627e\u8054\u7cfb\u4eba Ved"))
        assertTrue(ChatStoreForTest.hidesRawReason("\u5728\u641c\u7d22\u6846\u8f93\u5165“ved”"))
    }

    @Test
    fun testShouldKeepEnglishReason() {
        assertFalse(ChatStoreForTest.hidesRawReason("Tap search button to find Ved"))
        assertFalse(ChatStoreForTest.hidesRawReason("Type \"ved\" in search box"))
        assertFalse(ChatStoreForTest.hidesRawReason(""))
    }

    @Test
    fun testShouldKeepJapaneseReason() {
        assertFalse(ChatStoreForTest.hidesRawReason("\u691c\u7d22ボタンをタップして\u9023\u7d61\u5148を\u63a2す"))
        assertFalse(ChatStoreForTest.hidesRawReason("\u300c\u5fae\u4fe1\u300dアプリを\u958bく"))
        assertFalse(ChatStoreForTest.hidesRawReason("\u8a2d\u5b9aを\u958bいてBluetoothを\u78ba\u8a8dする"))
    }

    @Test
    fun testShouldHideKanjiOnlyReason() {
        assertTrue(ChatStoreForTest.hidesRawReason("\u8a2d\u5b9a\u78ba\u8a8d"))
    }

    @Test
    fun testStepRowTextFallback() {
        val rowFallback = StepRow(
            step = 1,
            title = "Tap · ChatApp",
            subtitle = "",
            state = StepState.Ok,
            reason = "\u70b9\u51fb“\u5fae\u4fe1”\u5e94\u7528\u56fe\u6807",
        )
        assertEquals("Tap · ChatApp", rowFallback.text)

        val rowEnglish = StepRow(
            step = 1,
            title = "Tap · ChatApp",
            subtitle = "",
            state = StepState.Ok,
            reason = "Tap \"ChatApp\" icon to open app",
        )
        assertEquals("Tap \"ChatApp\" icon to open app", rowEnglish.text)
    }

    @Test
    fun testStepRowTextShowsJapaneseReasonUnderJapaneseUi() {
        UiText.source = object : UiTexts {
            override fun string(id: Int, args: Array<out Any?>): String =
                if (id == PlatformR.string.ui_locale) "ja" else ""

            override fun plural(id: Int, count: Int, args: Array<out Any?>): String = ""
        }
        val row = StepRow(
            step = 1,
            title = "タップ · ChatApp",
            subtitle = "",
            state = StepState.Ok,
            reason = "\u300c\u5fae\u4fe1\u300dアプリを\u958bく",
        )
        assertEquals("\u300c\u5fae\u4fe1\u300dアプリを\u958bく", row.text)
    }
}
