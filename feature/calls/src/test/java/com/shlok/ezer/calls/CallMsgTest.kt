package com.shlok.ezer.calls

import com.shlok.ezer.feature.calls.R
import com.shlok.ezer.i18n.ResFileTexts
import com.shlok.ezer.i18n.UiText
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class CallMsgTest {
    private val folders = listOf("values" to "en")
    private val names = R.string::class.java.fields.associate { it.getInt(null) to it.name }

    private fun <T> withTexts(folder: String, tag: String, block: (ResFileTexts) -> T): T {
        val previous = UiText.source
        val texts = ResFileTexts(folder, Locale.forLanguageTag(tag))
        UiText.source = texts
        try { return block(texts) } finally { UiText.source = previous }
    }

    @Test fun everyCodeHasItsOwnTextWithItsArgumentsInEveryLanguage() {
        folders.forEach { (folder, tag) ->
            withTexts(folder, tag) { texts ->
                CallMsg.entries.forEach { msg ->
                    val name = names.getValue(msg.res)
                    assertTrue("$folder lacks $name", texts.strings.containsKey(name))
                    val args = Regex("""%(\d+)\$""").findAll(msg.text).map { "ArgQ${it.groupValues[1]}" }.distinct().toList()
                    val shown = CallText(msg, args.map(CallText::raw)).display()
                    assertTrue("$folder $msg", shown.isNotBlank())
                    assertFalse("$folder $msg: $shown", Regex("""%\d*\$?[sd]""").containsMatchIn(shown))
                    args.forEach { assertTrue("$folder $msg lacks $it: $shown", shown.contains(it)) }
                }
            }
        }
    }

    @Test fun recordsKeepTheCodeAndShowInTheCurrentLanguage() {
        val text = CallMsg.AUDIO_RESTORE_UNCONFIRMED(CallMsg.USER_HANGUP())
        val record = CallRecord("id", null, CallDirection.OUTGOING, 1, 2, text.model, emptyList(), resultText = text)
        val decoded = Json.decodeFromString<CallRecord>(Json.encodeToString(record))
        assertEquals(text, decoded.resultText)
        val english = withTexts("values", "en") { decoded.resultDisplay() }
        assertTrue(english, english.contains("Hung up by you"))
        assertFalse(english, Regex("%\\d*\\$?[sd]").containsMatchIn(english))
    }

    @Test fun oldRecordsStillDisplay() {
        val known = CallRecord("id", null, CallDirection.INCOMING, 1, 2, "Line busy · call ended", emptyList())
        val unknown = CallRecord("id", null, CallDirection.INCOMING, 1, 2, "an old free-text line with no code", emptyList())
        assertNull(known.resultText)
        withTexts("values", "en") {
            assertEquals("Line busy · call ended", known.resultDisplay())
            assertEquals("an old free-text line with no code", unknown.resultDisplay())
        }
        CallMsg.entries.filter { '%' !in it.text }.forEach {
            assertEquals(it.text, CallText.legacy(it.text).code?.text)
        }
    }

    @Test fun modelTextIsTheCanonicalTextAndFillsArguments() {
        assertEquals("Line busy · call ended", CallMsg.BUSY().model)
        val dtmf = CallMsg.READBACK_MISMATCH("12")
        assertTrue(dtmf.model.contains("12"))
        assertEquals(dtmf.model, CallInvalid(dtmf).message)
        assertEquals(dtmf, CallInvalid(dtmf).callText())
        assertEquals(CallText.raw("x"), IllegalStateException("x").callText())
    }
}
