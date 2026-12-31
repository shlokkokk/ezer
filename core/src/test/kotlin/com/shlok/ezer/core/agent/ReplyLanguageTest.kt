package com.shlok.ezer.core.agent

import com.shlok.ezer.core.engine.agent.say.ReplyLanguage
import com.shlok.ezer.core.engine.agent.say.ReplyLanguage.CHINESE
import com.shlok.ezer.core.engine.agent.say.ReplyLanguage.JAPANESE
import com.shlok.ezer.core.engine.agent.say.ReplyLanguage.Mismatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReplyLanguageTest {
    private val latin = ReplyLanguage.Family("Latin script")
    private val english = "What Android version is this phone on, and how much storage is used?"

    private val drifted = ("Done — I opened Settings and looked at both pages.\n" +
        "\n" +
        "**Android \u7248\u672C\uFF1A14**\n" +
        "- \u8BBE\u5907\uFF1APhone X\uFF08\u578B\u53F7 AB-1234\uFF09\uFF0C\u7CFB\u7EDF\u4E3A OEM OS 8.0\uFF0C\u5B89\u5168\u8865\u4E01\u662F 2024 \u5E74 9 \u6708 1 \u65E5\n" +
        "**\u5B58\u50A8\u4F7F\u7528\u60C5\u51B5**\n" +
        "- \u5DF2\u4F7F\u7528 **250.53 GB / 512 GB**\uFF0C\u53EF\u7528 261.47 GB\n" +
        "- \u5E94\u7528\u5360 167.7 GB\uFF0C\u56FE\u7247\u548C\u89C6\u9891\u5360 40.2 GB\n" +
        "\u4E24\u4E2A\u6570\u5B57\u5BF9\u7167\u5F97\u4E0A\uFF0C\u5B58\u50A8\u9875\u548C\u5173\u4E8E\u624B\u673A\u9875\u663E\u793A\u7684\u4E00\u81F4\u3002")

    @Test fun driftedAnswerToEnglishGoalMismatches() {
        assertEquals(Mismatch(CHINESE, latin), ReplyLanguage.mismatch(english, drifted))
    }

    @Test fun fullyChineseAnswerToEnglishGoalMismatches() {
        val answer = "\u5DF2\u7ECF\u6253\u5F00\u8BBE\u7F6E\u770B\u8FC7\u4E86\uFF1A\u5B89\u5353\u7248\u672C\u662F 14\uFF0C\u5B58\u50A8\u5DF2\u4F7F\u7528 250.53 GB\uFF0C\u603B\u5171 512 GB\uFF0C\u5269\u4F59 261.47 GB\uFF0C\u4E24\u4E2A\u9875\u9762\u7684\u6570\u5B57\u5BF9\u5F97\u4E0A\u3002"
        assertEquals(Mismatch(CHINESE, latin), ReplyLanguage.mismatch(english, answer))
    }

    @Test fun englishAnswerWithOriginalLabelsInParenthesesPasses() {
        val answer = ("**Android version: 14**\n" +
        "(from \u5173\u4E8E\u624B\u673A / About phone, where it lists Android \u7248\u672C 14 and \u5B89\u5168\u8865\u4E01 2024-09-01)\n" +
        "- \u5E94\u7528 (Apps): 167.7 GB\n" +
        "- Storage used: 250.53 GB of 512 GB, with 261.47 GB free; the two pages agree with each other.")
        assertNull(ReplyLanguage.mismatch(english, answer))
    }

    @Test fun englishAnswerQuotingManyChineseLabelsPasses() {
        val answer = "Open \u300C\u8BBE\u7F6E\u300D, then \u300C\u5173\u4E8E\u624B\u673A\u300D and tap \u300C\u5B58\u50A8\u300D. The page titled \u300C\u5B58\u50A8\u4F7F\u7528\u60C5\u51B5\u300D shows that " +
            "250.53 GB is used (\u5DF2\u4F7F\u7528) and 261.47 GB is free (\u53EF\u7528\u7A7A\u95F4); the app list (\u5E94\u7528\u5217\u8868) takes most of it, " +
            "followed by photos (\u56FE\u7247\u548C\u89C6\u9891) and the system (\u7CFB\u7EDF\u6570\u636E)."
        assertNull(ReplyLanguage.mismatch(english, answer))
    }

    @Test fun chineseAnswerQuotingEnglishNamesToChineseGoalPasses() {
        val answer = "\u5DF2\u7ECF\u67E5\u8FC7\u4E86\uFF1ASettings \u91CC Wi-Fi \u8FDE\u7740 HomeNetwork\uFF0CBluetooth \u5DF2\u5173\u95ED\uFF0CGoogle Play \u6709 3 \u4E2A\u5E94\u7528\u5F85\u66F4\u65B0\uFF0C" +
            "Android System WebView \u662F\u6700\u65B0\u7248\u672C\uFF0CChrome \u4E5F\u4E0D\u7528\u66F4\u65B0\u3002"
        assertNull(ReplyLanguage.mismatch("\u5E2E\u6211\u770B\u770B\u624B\u673A\u7684\u7F51\u7EDC\u548C\u5E94\u7528\u66F4\u65B0\u60C5\u51B5", answer))
    }

    @Test fun answerListingOnlyForeignNamesPasses() {
        val answer = "Here are the apps on your home screen:\n- \u5FAE\u4FE1\n- \u652F\u4ED8\u5B9D\n- \u6DD8\u5B9D\n- \u6296\u97F3\n- \u7F8E\u56E2\n- \u9AD8\u5FB7\u5730\u56FE\n- \u5C0F\u7EA2\u4E66\n- \u7F51\u6613\u4E91\u97F3\u4E50\n- \u54D4\u54E9\u54D4\u54E9\n- \u62FC\u591A\u591A"
        assertNull(ReplyLanguage.mismatch("Which apps are on my home screen?", answer))
        assertNull(ReplyLanguage.mismatch("Which apps are on my home screen?", "Apps: \u5FAE\u4FE1\u3001\u652F\u4ED8\u5B9D\u3001\u6DD8\u5B9D\u3001\u6296\u97F3\u3001\u7F8E\u56E2\u3001\u9AD8\u5FB7\u5730\u56FE\u3001\u5C0F\u7EA2\u4E66\u3001\u7F51\u6613\u4E91\u97F3\u4E50\u3001\u54D4\u54E9\u54D4\u54E9"))
    }

    @Test fun shortAnswersNeverMismatch() {
        assertNull(ReplyLanguage.mismatch(english, "\u84DD\u7259\u5DF2\u5F00\u542F\u3002"))
        assertNull(ReplyLanguage.mismatch("\u770B\u770B\u84DD\u7259\u5F00\u6CA1\u5F00", "Bluetooth is on."))
    }

    @Test fun emptyOrTinyUserMessageNeverMismatches() {
        assertNull(ReplyLanguage.mismatch("", drifted))
        assertNull(ReplyLanguage.mismatch("  14  ", drifted))
    }

    @Test fun sameFamilyNeverMismatches() {
        assertNull(ReplyLanguage.mismatch("\u5B89\u5353\u7248\u672C\u662F\u591A\u5C11\uFF0C\u5B58\u50A8\u7528\u4E86\u591A\u5C11", drifted))
        val english = "I opened Settings and checked both pages: the phone runs Android 14, and 250.53 GB of 512 GB is used, " +
            "leaving 261.47 GB free. The numbers on the storage page match the ones on the about page."
        assertNull(ReplyLanguage.mismatch("What Android version is this phone on?", english))
    }

    @Test fun japaneseIsTellFromChineseByKana() {
        val japanese = "\u8A2D\u5B9A\u3092\u958B\u3044\u3066\u78BA\u8A8D\u3057\u307E\u3057\u305F\u3002\u30A2\u30F3\u30C9\u30ED\u30A4\u30C9\u306E\u30D0\u30FC\u30B8\u30E7\u30F3\u306F14\u3067\u3001\u30B9\u30C8\u30EC\u30FC\u30B8\u306F250\u30AE\u30AC\u30D0\u30A4\u30C8\u4F7F\u308F\u308C\u3066\u3044\u307E\u3059\u3002"
        assertEquals(JAPANESE, ReplyLanguage.units(japanese, skipNames = false).keys.single())
        assertEquals(Mismatch(CHINESE, JAPANESE), ReplyLanguage.mismatch("\u30A2\u30F3\u30C9\u30ED\u30A4\u30C9\u306E\u30D0\u30FC\u30B8\u30E7\u30F3\u3092\u6559\u3048\u3066\u304F\u3060\u3055\u3044", drifted.substringAfter("\n")))
        assertNull(ReplyLanguage.mismatch("\u30A2\u30F3\u30C9\u30ED\u30A4\u30C9\u306E\u30D0\u30FC\u30B8\u30E7\u30F3\u3092\u6559\u3048\u3066\u304F\u3060\u3055\u3044", japanese))
        assertEquals(Mismatch(JAPANESE, latin), ReplyLanguage.mismatch(english, japanese))
    }

    @Test fun codeUrlsAndQuotesAreIgnored() {
        val stripped = ReplyLanguage.stripQuoted("\u770B `\u8BBE\u7F6E\u9875\u9762` \u548C https://\u4F8B\u5B50.com/\u8DEF\u5F84 \u8FD8\u6709 “\u5F15\u53F7\u91CC” \"\u53CC\u5F15\u53F7\" \u300A\u4E66\u540D\u300B \uFF08\u5916\uFF08\u91CC\uFF09\u5C42\uFF09<\u6807\u7B7E>")
        assertEquals(setOf("\u770B", "\u548C", "\u8FD8\u6709"), stripped.split(Regex("\\s+")).filter(String::isNotBlank).toSet())
    }

    @Test fun unitsAreFairAcrossScripts() {
        assertEquals(mapOf(CHINESE to 4), ReplyLanguage.units("\u6253\u5F00\u8BBE\u7F6E", skipNames = false))
        assertEquals(mapOf(latin to 2), ReplyLanguage.units("Open Settings 512 GB OS", skipNames = false))
        assertEquals(mapOf(ReplyLanguage.KOREAN to 2), ReplyLanguage.units("설정 열기", skipNames = false))
    }
}
