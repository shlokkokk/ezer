package com.shlok.ezer.voicecall

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCallRequestTest {

    @Test
    fun offerWithoutTranscriptRejects() {
        val gate = VoiceCallRequest(RingBuffer(10))
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "open whatsapp"))
    }

    @Test
    fun matchingUtteranceAcceptsWithOriginalTranscript() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("Open ChatApp, please")
        assertEquals(
            VoiceCallDecision.Accept("Open ChatApp, please"),
            gate.offer("c1", "open chatapp please"),
        )
    }

    @Test
    fun punctuationWhitespaceAndCaseAreNormalized() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("Hello, world!")
        assertEquals(VoiceCallDecision.Accept("Hello, world!"), gate.offer("c1", "hello world"))
    }

    @Test
    fun partialOverlapAccepts() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("please open whatsapp for me")
        assertEquals(VoiceCallDecision.Accept("please open whatsapp for me"), gate.offer("c1", "open whatsapp"))
    }

    @Test
    fun aFragmentCannotDropANegation() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("please do not send him money")
        assertEquals(VoiceCallDecision.Accept("please do not send him money"), gate.offer("c1", "send him money"))
        assertEquals("please do not send him money", gate.said("please do not send him money"))
        assertNull(gate.said("send him money"))
    }

    @Test
    fun utteranceLongerThanTranscriptRejectsAndKeepsTranscript() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("open whatsapp")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "open whatsapp and send fifty dollars"))
        assertEquals(VoiceCallDecision.Accept("open whatsapp"), gate.offer("c2", "open whatsapp"))
    }

    @Test
    fun mismatchedUtteranceRejectsAndKeepsTranscript() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("open whatsapp")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "call my friend"))
        assertEquals(VoiceCallDecision.Accept("open whatsapp"), gate.offer("c2", "open whatsapp"))
    }

    @Test
    fun seenCallIdRejectsEvenWithMatchingTranscript() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("open whatsapp")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "call my friend"))
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "open whatsapp"))
        assertEquals(VoiceCallDecision.Accept("open whatsapp"), gate.offer("c2", "open whatsapp"))
    }

    @Test
    fun replayedCallIdAcrossTurnsRejects() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("open whatsapp")
        assertEquals(VoiceCallDecision.Accept("open whatsapp"), gate.offer("c1", "open whatsapp"))
        gate.onUserTranscript("call my friend")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "call my friend"))
        assertEquals(VoiceCallDecision.Accept("call my friend"), gate.offer("c2", "call my friend"))
    }

    @Test
    fun oneUtteranceAuthorizesSeveralCalls() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("book dinner, then call a taxi")
        assertEquals(VoiceCallDecision.Accept("book dinner, then call a taxi"), gate.offer("c1", "book dinner"))
        assertEquals(VoiceCallDecision.Accept("book dinner, then call a taxi"), gate.offer("c2", "call a taxi"))
        assertEquals("book dinner, then call a taxi", gate.said("book dinner, then call a taxi"))
        assertEquals(VoiceCallDecision.Reject, gate.offer("c3", "wire the rent"))
    }

    @Test
    fun nextUserTurnExpiresTheTranscript() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("open whatsapp")
        assertEquals(VoiceCallDecision.Accept("open whatsapp"), gate.offer("c1", "open whatsapp"))
        gate.onUserTurnStart()
        assertEquals(VoiceCallDecision.Reject, gate.offer("c2", "open whatsapp"))
    }

    @Test
    fun newerTranscriptOverwritesOlder() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("hello")
        gate.onUserTranscript("open whatsapp")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "hello"))
        assertEquals(VoiceCallDecision.Accept("open whatsapp"), gate.offer("c2", "open whatsapp"))
    }

    @Test
    fun utteranceInsideEchoWindowRejects() {
        val window = RingBuffer<String>(40)
        val gate = VoiceCallRequest(window)
        window.append("Okay, opening whatsapp for you now")
        gate.onUserTranscript("opening whatsapp for you now")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "opening whatsapp for you now"))
    }

    @Test
    fun echoCoveringOnlyPartOfTheTurnDoesNotBlock() {
        val window = RingBuffer<String>(10)
        val gate = VoiceCallRequest(window)
        window.append("hello")
        gate.onUserTranscript("hello world")
        assertEquals(VoiceCallDecision.Accept("hello world"), gate.offer("c1", "hello world"))
    }

    @Test
    fun answeringWithAnOptionFromTheSpokenQuestionPasses() {
        val window = RingBuffer<String>(ECHO_WINDOW_CAPACITY_CHARS)
        val gate = VoiceCallRequest(window)
        window.append("About the sushi booking: seven or eight?")
        gate.onUserTranscript("let's say seven")
        assertEquals(VoiceCallDecision.Accept("let's say seven"), gate.offer("c1", "seven"))
        gate.onUserTranscript("seven")
        assertEquals(VoiceCallDecision.Accept("seven"), gate.offer("c2", "seven"))
    }

    @Test
    fun aTurnMostlyMadeOfEchoRejectsEvenForAFragment() {
        val window = RingBuffer<String>(ECHO_WINDOW_CAPACITY_CHARS)
        val gate = VoiceCallRequest(window)
        window.append("Okay, opening whatsapp for you now")
        gate.onUserTranscript("opening whatsapp for you now ok")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "open whatsapp"))
    }

    @Test
    fun unrelatedEchoWindowContentDoesNotBlock() {
        val window = RingBuffer<String>(20)
        val gate = VoiceCallRequest(window)
        window.append("What a lovely day")
        gate.onUserTranscript("open whatsapp")
        assertEquals(VoiceCallDecision.Accept("open whatsapp"), gate.offer("c1", "open whatsapp"))
    }

    @Test
    fun echoWindowKeepsFullCapacityContent() {
        val window = RingBuffer<String>(ECHO_WINDOW_CAPACITY_CHARS)
        val gate = VoiceCallRequest(window)
        window.append("a".repeat(ECHO_WINDOW_CAPACITY_CHARS))
        gate.onUserTranscript("aaaa")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "aaaa"))
    }

    @Test
    fun echoWindowEvictsOldestEntryBeyondCapacity() {
        val window = RingBuffer<String>(ECHO_WINDOW_CAPACITY_CHARS)
        val gate = VoiceCallRequest(window)
        window.append("a".repeat(ECHO_WINDOW_CAPACITY_CHARS))
        window.append("bbbb")
        assertEquals(listOf("bbbb"), window.snapshot())
        gate.onUserTranscript("aaaa")
        assertEquals(VoiceCallDecision.Accept("aaaa"), gate.offer("c1", "aaaa"))
        gate.onUserTranscript("bbbb")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c2", "bbbb"))
    }

    @Test
    fun oversizedEntryKeepsOnlyTail() {
        val window = RingBuffer<String>(ECHO_WINDOW_CAPACITY_CHARS)
        val gate = VoiceCallRequest(window)
        window.append("c".repeat(100) + "d".repeat(ECHO_WINDOW_CAPACITY_CHARS))
        assertEquals(listOf("d".repeat(ECHO_WINDOW_CAPACITY_CHARS)), window.snapshot())
        gate.onUserTranscript("cc")
        assertEquals(VoiceCallDecision.Accept("cc"), gate.offer("c1", "cc"))
        gate.onUserTranscript("dddd")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c2", "dddd"))
    }

    @Test
    fun emptyNormalizedUtteranceRejects() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("……")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "……"))
    }

    @Test
    fun cancelOnlyTakesTheLatestAcceptedWords() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("cancel the booking")
        assertEquals(VoiceCallDecision.Accept("cancel the booking"), gate.offer("c1", "cancel the booking"))
        assertEquals("cancel the booking", gate.saidNow("cancel the booking"))
        gate.onUserTurnStart()
        gate.onUserTranscript("what is the weather tomorrow")
        assertEquals(VoiceCallDecision.Accept("what is the weather tomorrow"), gate.offer("c2", "weather"))
        assertEquals("cancel the booking", gate.said("cancel the booking"))
        assertNull(gate.saidNow("cancel the booking"))
    }
    @Test
    fun aParaphraseOfTheTranscriptAccepts() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("Weck mich morgen um 7 Uhr")
        assertEquals(VoiceCallDecision.Accept("Weck mich morgen um 7 Uhr"), gate.offer("c1", "Weck mich morgen um sieben"))
        gate.onUserTranscript("Schick die Rechnung an Max")
        assertEquals(VoiceCallDecision.Accept("Schick die Rechnung an Max"), gate.offer("c2", "Schick mir die Rechnung an Max"))
        gate.onUserTranscript("please cancel my alarm for seven tomorrow morning")
        assertEquals(VoiceCallDecision.Accept("please cancel my alarm for seven tomorrow morning"), gate.offer("c3", "cancel the 7 alarm tomorrow morning"))
        assertEquals(VoiceCallDecision.Reject, gate.offer("c4", "wire five hundred to John"))
    }

    @Test
    fun withoutAnyProviderTranscriptionTheModelsWordsAreTheRecord() {
        val gate = VoiceCallRequest(RingBuffer(10))
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "open whatsapp"))
        gate.onUserTurnStart()
        assertEquals(VoiceCallDecision.Accept("open whatsapp"), gate.offer("c2", "open whatsapp"))
        assertEquals("open whatsapp", gate.said("open whatsapp"))
        gate.onTranscriptionObserved()
        gate.onUserTurnStart()
        assertEquals(VoiceCallDecision.Reject, gate.offer("c3", "open whatsapp"))
    }
}
