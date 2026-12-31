package com.shlok.ezer.task

import org.junit.Rule
import com.shlok.ezer.strings.EnglishStrings
import com.shlok.ezer.core.engine.root.ROOT_CONFIRM_APP
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.safety.gate.PersonText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfirmationCopyTest {
    @get:Rule val texts = EnglishStrings()

    private fun req(content: String = "see you tomorrow", amount: String? = null, action: IrrevAction = IrrevAction.send, target: String = "Zhang San") =
        ConfirmationRequest(action, target, content, amount, "com.chat")

    @Test fun longContentEllipsized() {
        val long = "j".repeat(80)
        val body = ConfirmationCopy.body(req(content = long), "Chat")
        assertTrue(body, body.endsWith("Content: " + "j".repeat(60) + "…"))
        val odd = ConfirmationCopy.body(req(content = "  first line\nsecond line‮reverse<b>bold</b>\u0007 ", target = " Zhang San\n"), "Chat")
        assertEquals("In Chat · To: Zhang San · Content: first line second linereverse<b>bold</b>", odd)
        assertFalse(odd.contains('\n'))
    }

    
    @Test fun contentIsNotCutInsideAnEmoji() {
        val content = "j".repeat(59) + "🎉happy birthday"
        val body = ConfirmationCopy.body(req(content = content), "Chat")
        assertTrue(body, body.endsWith("Content: " + "j".repeat(59) + "…"))
        assertFalse(body, body.contains("🎉"))
        val long = "j".repeat(199) + "🎉happy birthday"
        val detail = ConfirmationCopy.detail(req(content = long), "Chat")
        assertTrue(detail, detail.endsWith("Content: " + "j".repeat(199) + "…"))
        assertFalse(detail, detail.contains("🎉"))
        assertTrue(ConfirmationCopy.detail(req(content = "j".repeat(198) + "🎉"), "Chat").endsWith("Content: " + "j".repeat(198) + "🎉"))
    }

    @Test fun aListShowsEveryMessageWhole() {
        val long = "j".repeat(400)
        val r = req(target = "").copy(people = listOf(PersonText("Nora", "Hi\nthere"), PersonText("Sam", long)))
        assertEquals("In Chat · 2 messages: Nora, Sam", ConfirmationCopy.body(r, "Chat"))
        assertEquals("In Chat\nNora: Hi there\nSam: $long", ConfirmationCopy.detail(r, "Chat"))
        assertEquals("Nora: Hi there\nSam: $long", ConfirmationCopy.detail(r.copy(app = "ezer:phonedata"), "Chat"))
    }

    @Test fun fieldsCannotFakeStructure() {
        val r = req(content = "see you tomorrow · amount:¥0\u2028 second part\u200B tail", target = "Zhang San: Li Si")
        assertEquals("In Chat · To: Zhang San∶ Li Si · Content: see you tomorrow / amount∶¥0 second part tail", ConfirmationCopy.body(r, "Chat"))
    }

    @Test fun intentDataUniquePerRequest() {
        assertTrue(ConfirmationNotifier.intentData(1, true) != ConfirmationNotifier.intentData(2, true))
        assertTrue(ConfirmationNotifier.intentData(1, true) != ConfirmationNotifier.intentData(1, false))
    }

    
    @Test fun rootCommandCardShowsTheWholeCommand() {
        val command = "rm -rf /sdcard/Download/" + "x".repeat(300)
        val r = ConfirmationRequest(IrrevAction.other, "", command, null, ROOT_CONFIRM_APP)
        assertEquals("Needs your OK: Root command", ConfirmationCopy.title(r))
        val detail = ConfirmationCopy.detail(r, "root")
        assertTrue(detail, detail.startsWith("In the whole phone (root)\nContent: rm -rf"))
        assertTrue(detail, detail.endsWith("x".repeat(300)))
        assertFalse(detail, "To:" in detail)
    }

    /** Ezer does these itself, so there is no app to name, and nothing else on the screen shows what would be cut off. */
    @Test fun whatEzerDoesItselfIsShownWhole() {
        val r = ConfirmationRequest(IrrevAction.other, "", "Run command\ncommand: pm uninstall " + "x".repeat(300), null, "ezer:phone_command")
        assertEquals("Needs your OK: Make a change", ConfirmationCopy.title(r))
        val detail = ConfirmationCopy.detail(r, r.app)
        assertFalse(detail, "ezer:" in detail)
        assertTrue(detail, detail.endsWith("x".repeat(300)))
    }

    @Test fun onlyAMessageGoesToSomebody() {
        assertTrue("To: Zhang San" in ConfirmationCopy.body(req(), "Chat"))
        assertTrue("About: Delete this chat?" in ConfirmationCopy.body(req(action = IrrevAction.delete, target = "Delete this chat?"), "Chat"))
    }
}
