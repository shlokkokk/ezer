package com.shlok.ezer.voice.ondevice

import org.junit.Assert.assertEquals
import org.junit.Test

class UyghurSpeechTextTest {
    @Test
    fun arabicScriptIsWrittenInLatin() {
        assertEquals("Sizning ish qiliwatisiz", UyghurSpeechText.toLatin("سىزنىڭ ئىش قىلىۋاتىسىز"))
        assertEquals("Mes'ul, özgertish?", UyghurSpeechText.toLatin("مەسئۇل، ئۆزگەرتىش؟"))
        assertEquals("Yën'gil is'haq", UyghurSpeechText.toLatin("يېنگىل ئىسھاق"))
        assertEquals("ChatApp 5", UyghurSpeechText.toLatin("ChatApp 5"))
    }

    @Test
    fun lookAlikeLettersAreNormalizedBeforeTransliteration() {
        assertEquals("Kitab", UyghurSpeechText.toLatin("کىتاب"))
        assertEquals("Yaxshi", UyghurSpeechText.toLatin("یاخشى"))
        assertEquals("Kitab", UyghurSpeechText.toLatin("كىتاب"))
    }
}
