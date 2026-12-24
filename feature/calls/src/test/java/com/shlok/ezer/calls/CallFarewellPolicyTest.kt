package com.shlok.ezer.calls

import com.shlok.ezer.i18n.ResFileTexts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallFarewellPolicyTest {
    @Test fun recognizesCompleteDirectClosingsInNaturalSpeech() {
        listOf(
            "Goodbye.", "Bye bye!", "OK, thanks, bye.", "Thank you so much, goodbye!", "Goodbye, thanks!", "All right, that's all. Goodbye.",
            "Nothing else, talk to you later, bye.", "I'm hanging up.", "I will hang up now.", "You can hang up.", "Please hang up now.", "Please end the call.", "You may end this call now.",
        ).forEach { assertTrue(it, CallFarewellPolicy.isExplicitCallerFarewell(it)) }
    }

    @Test fun seeYouLaterAndALoneGoodbyeCloseTheAssistantTurn() {
        listOf(
            "Okay, got it. Sure, thank you, see you later.", "Okay, thank you, goodbye!", "Great, goodbye!", "Sure, see you soon.", "I'll hang up now, talk to you later, goodbye.", "Have a nice weekend.",
        ).forEach { assertTrue(it, CallFarewellPolicy.isAssistantClosing(it)) }
        listOf(
            "Shall we talk in person tomorrow?", "Is see you Friday okay?", "OK, Friday at 6:30 pm.", "Please book Friday 6:30 for me.", "They said goodbye.", "We can talk more when we meet tomorrow", "Okay, thank you.",
        ).forEach { assertFalse(it, CallFarewellPolicy.isAssistantClosing(it)) }
    }

    @Test fun ordinaryAcknowledgementsAndOpenEndedClosuresAreNotHangupConsent() {
        listOf("", ".", "okay", "Okay, thank you.", "no problem", "I have nothing else.", "That's all for now.", "hung up", "thanks for your work", "call ended").forEach {
            assertFalse(it, CallFarewellPolicy.isExplicitCallerFarewell(it))
        }
    }

    @Test fun questionsNegationsAndQuotesDoNotTriggerHangup() {
        listOf(
            "Did I say goodbye?", "Can you hang up now?", "You can hang up?", "Don't hang up.", "Wait, do not hang up.", "I didn't say goodbye", "I'm not hanging up", "‘goodbye’", "He said goodbye", "I asked him to hang up", "He said: ‘you can hang up’", "Please write down the word goodbye", "Can I hang up and call back? Goodbye", "No, don't hang up, goodbye",
        ).forEach { assertFalse(it, CallFarewellPolicy.isExplicitCallerFarewell(it)) }
    }

    @Test fun reportedOrSuggestedClosingsAreNotAssistantClosings() {
        val reported = listOf("They said thanks, goodbye.", "On a sales call you can say: “thanks, goodbye.”", "For instance, thank you, goodbye.", "Remember the word goodbye.")
        assertEquals(emptyList<String>(), reported.filter(CallFarewellPolicy::isAssistantClosing))
    }

    @Test fun wrappingUpIsAClosingNotReportedSpeech() {
        listOf("Thanks, let's wrap up here.", "Okay, we'll wrap up.", "Our time is almost up.").forEach {
            assertTrue(it, CallFarewellPolicy.isAssistantClosing(it))
        }
        listOf("They said, let's wrap up here.", "Shall we wrap up here?").forEach {
            assertFalse(it, CallFarewellPolicy.isAssistantClosing(it))
        }
    }

    @Test fun aFarewellWithMoreBusinessStillLeavesTheCallOpen() {
        listOf(
            "Goodbye, wait, I have another question", "I'm hanging up, but let me confirm once more", "Okay, change it to three, goodbye", "Bye, also ask about the time for me", "Just kidding about saying goodbye", "That's all, goodbye. Don't hang up!",
            "goodbye ".repeat(60),
        ).forEach { assertFalse(it, CallFarewellPolicy.isExplicitCallerFarewell(it)) }
    }

    @Test fun recognizesMultilingualClosingsAndRejectsNegationsOrQuestions() {
        listOf(
            "Goodbye!", "Bye, thank you!", "Okay, thanks, bye bye.", "I'm hanging up now, bye!",
            "You can hang up now, thank you.", "That's all, see you later!",
            "Gracias, adiós.", "Au revoir, merci!", "Vielen Dank, auf Wiedersehen!",
            "Obrigado, tchau!", "Grazie, arrivederci!", "До свидания, спасибо!",
            "ありがとうございました. しつれいいたします.", "감사합니다. 안녕히 계세요.",
            "धन्यवाद, अलविदा।", "شكرا، مع السلامة", "Terima kasih, sampai jumpa!",
            "Teşekkürler, hoşça kalın!", "Cảm ơn, tạm biệt!", "ขอบคุณครับ ลาก่อน",
        ).forEach { assertTrue(it, CallFarewellPolicy.isExplicitCallerFarewell(it)) }

        listOf(
            "Goodbye?", "Can I hang up?", "Don't hang up!", "Wait, hold on, bye!",
            "Bye, one more question", "Okay, thank you.", "Sounds good.",
            "Ne raccroche pas!", "Nicht auflegen, bitte!", "रुको, फ़ोन मत काटो",
            "He said goodbye.", "\"Goodbye\"", "'Goodbye'",
        ).forEach { assertFalse(it, CallFarewellPolicy.isExplicitCallerFarewell(it)) }

        assertTrue(CallFarewellPolicy.isAssistantClosing("Our time is almost up, let's wrap up here. Goodbye."))
        assertTrue(CallFarewellPolicy.isAssistantClosing("Have a great day!"))
        assertTrue(CallFarewellPolicy.isAssistantClosing("زمان ما تقریباً به پایان رسیده، همین‌جا تمام می‌کنیم. خداحافظ."))
        assertTrue(CallFarewellPolicy.isAssistantClosing("Bye~"))
        assertFalse(CallFarewellPolicy.isAssistantClosing("Could you say goodbye?"))
        assertFalse(CallFarewellPolicy.isExplicitCallerFarewell("x".repeat(5000)))
    }

    @Test fun spanishClosingsOpenedWithAnInvertedExclamationMarkAreRecognized() {
        val assistant = listOf("¡Adiós!", "Gracias por su tiempo. ¡Hasta luego!", "Gracias, ¡adiós!")
        val caller = listOf("¡Adiós!", "Gracias, ¡adiós!")
        assertEquals(
            emptyList<String>(),
            assistant.filterNot(CallFarewellPolicy::isAssistantClosing).map { "assistant: $it" } +
                caller.filterNot(CallFarewellPolicy::isExplicitCallerFarewell).map { "caller: $it" },
        )
        listOf(
            "¡Espera, adiós!", "¿Ya puedo colgar? ¡Adiós!", "¡No cuelgues!",
            "En español se dice ¡adiós!", "Él dijo: ¡adiós!",
        ).forEach {
            assertFalse(it, CallFarewellPolicy.isAssistantClosing(it))
        }
    }

    @Test fun everyLocalesTimeLimitClosingLineIsRecognized() {
        ResFileTexts.languages.forEach { (folder, locale) ->
            val line = ResFileTexts(folder, locale).strings.getValue("calls_closing_line")
            assertTrue("$folder: $line", CallFarewellPolicy.isAssistantClosing(line))
        }
    }

    @Test fun uyghurFarewellsInBothScripts() {
        listOf("بولىدۇ، رەھمەت، خەير خوش", "ماقۇل، خەير خوش", "Bolidu, rehmet, xeyr xosh", "Maqul, tëlëfonni qoyuwëtey").forEach {
            assertTrue(it, CallFarewellPolicy.isExplicitCallerFarewell(it))
        }
        listOf("توختاپ تۇر، خەير خوش", "تېلېفوننى قويۇۋەتمەڭ", "خەير خوش دېگەن نېمە؟", "بولىدۇ", "Xosh dëgen nëme?").forEach {
            assertFalse(it, CallFarewellPolicy.isExplicitCallerFarewell(it))
        }
    }

    @Test fun ambiguousForeignWordsAloneAreNotCallerFarewells() {
        listOf("Buen día", "Ciao!", "はい, しつれいします", "Colgar", "Desligar", "Hang up", "Пока", "End the call",
            "خوش", "Xosh", "خوش آمدید", "Xosh kelibsiz").forEach {
            assertFalse(it, CallFarewellPolicy.isExplicitCallerFarewell(it))
        }
        listOf("I'll hang up now, bye.", "You can hang up now.", "Vale, voy a colgar.", "Obrigado, vou desligar.",
            "Puedes colgar.", "ありがとうございました. おさきにしつれいします.").forEach {
            assertTrue(it, CallFarewellPolicy.isExplicitCallerFarewell(it))
        }
    }
}
