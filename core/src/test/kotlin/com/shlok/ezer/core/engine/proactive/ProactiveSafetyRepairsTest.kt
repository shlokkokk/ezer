package com.shlok.ezer.core.engine.proactive

import java.time.ZoneOffset
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProactiveSafetyRepairsTest {
    private val pkg = "com.example.chat"
    private val nowMs = 1_700_000_000_000L

    private fun learnEvent(
        seq: Long = 1L,
        key: String = "k1",
        title: String = "Alex",
        text: String = "See you at lunch",
        outcome: LearnOutcome = LearnOutcome.None,
    ) = LearnEvent(
        seq = seq,
        key = key,
        packageName = pkg,
        postedAtMs = nowMs,
        title = title,
        text = text,
        outcome = outcome,
        seenAtMs = nowMs,
    )

    @Test
    fun listenerGrantReturnsHelperUnavailableOnNullExecAndTimedOutOnRealTimeout() = runTest {
        var enabled = false
        var granted = false

        val unavailable = ListenerGrant.run(
            command = ListenerGrant.command("com.shlok.ezer", "com.shlok.ezer.Listener"),
            exec = { null },
            authorized = { false },
            ensureEnabled = { enabled = true },
            onGranted = { granted = true },
        )
        assertEquals(GrantResult.HelperUnavailable, unavailable)
        assertTrue("Android refuses access for a service that is switched off", enabled)
        assertFalse(granted)

        val timedOut = ListenerGrant.run(
            command = ListenerGrant.command("com.shlok.ezer", "com.shlok.ezer.Listener"),
            exec = {
                delay(ListenerGrant.EXEC_TIMEOUT_MS + 1_000L)
                "ok"
            },
            authorized = { false },
            ensureEnabled = { enabled = true },
            onGranted = { granted = true },
        )
        assertEquals(GrantResult.TimedOut, timedOut)
        assertFalse(granted)
    }

    @Test
    fun noticeInboxSnapshotPublishesUpdatedCountersAfterRollover() {
        var clockMs = 1_700_000_000_000L
        val inbox = NoticeInbox(clock = { clockMs }, zone = { ZoneOffset.UTC })
        val day1 = inbox.snapshot().day

        inbox.noteReceived()
        inbox.add(NoticeRecord("k1", pkg, clockMs, "Hi", "Hello"))
        assertEquals(day1, inbox.state.value.day)
        assertEquals(1, inbox.state.value.received)
        assertEquals(1, inbox.state.value.kept)

        clockMs += LearnTuning.DAY_MS
        val after = inbox.snapshot()
        assertEquals(day1 + 1L, after.day)
        assertEquals(0, after.received)
        assertEquals(0, after.kept)

        assertEquals(after.day, inbox.state.value.day)
        assertEquals(0, inbox.state.value.received)
        assertEquals(0, inbox.state.value.kept)
    }

    @Test
    fun surrogateSafeTruncationInObservedContextAndListenerGrant() {
        val emoji = "\uD83D\uDE00" // 2 UTF-16 code units
        val longText = "a".repeat(ListenerGrant.OUTPUT_LOG_LIMIT - 1) + emoji + "tail"
        val shortened = ListenerGrant.shorten(longText)
        assertEquals("a".repeat(ListenerGrant.OUTPUT_LOG_LIMIT - 1) + "…", shortened)

        val topicLabel = "t".repeat(239) + emoji + "extra"
        val renderedTopics = ObservedContext.render(
            today = emptyList(),
            yesterday = emptyList(),
            topics = listOf(
                ObservedTopic(
                    id = "k1",
                    kind = TopicKind.Interest,
                    label = topicLabel,
                    firstSeenMs = 1L,
                    lastSeenMs = 2L,
                ),
            ),
            people = emptyList(),
        )
        assertNotNull(renderedTopics)
        assertNoHalfEmoji(renderedTopics!!)

        val personName = "p".repeat(239) + emoji + "extra"
        val renderedPeople = ObservedContext.render(
            today = emptyList(),
            yesterday = emptyList(),
            topics = emptyList(),
            people = listOf(
                ObservedContext.Person(
                    name = personName,
                    group = false,
                    relation = ContactRelation.Unknown,
                    userSet = false,
                ),
            ),
        )
        assertNotNull(renderedPeople)
        assertNoHalfEmoji(renderedPeople!!)
    }

    @Test
    fun spec88AllowSensitiveFalseBlocksTopicsContactsAndLearnParse() {
        val events = listOf(learnEvent(seq = 1L))

        // TopicPool: apply, strongest, addOutcome
        val topicPool = TopicPool()
        val rejected = topicPool.apply(
            packageName = pkg,
            events = events,
            signals = listOf(LearnSignal(events = listOf(0), newKind = TopicKind.Interest, newLabel = "Health check", sensitive = true)),
            nowMs = nowMs,
            zone = ZoneOffset.UTC,
            allowSensitive = false,
        )
        assertEquals(0, rejected.applied)
        assertTrue(topicPool.all().isEmpty())

        val accepted = topicPool.apply(
            packageName = pkg,
            events = events,
            signals = listOf(LearnSignal(events = listOf(0), newKind = TopicKind.Interest, newLabel = "Health check", sensitive = true)),
            nowMs = nowMs,
            zone = ZoneOffset.UTC,
            allowSensitive = true,
        )
        assertEquals(1, accepted.applied)
        val topicId = topicPool.all().single().id
        assertTrue(topicPool.strongest(nowMs, limit = 10, includeSensitive = false).isEmpty())
        assertEquals(1, topicPool.strongest(nowMs, limit = 10, includeSensitive = true).size)
        assertFalse(topicPool.addOutcome(setOf(topicId), LearnOutcome.Opened, allowSensitive = false))
        assertEquals(0, topicPool.get(topicId)!!.opened)
        assertTrue(topicPool.addOutcome(setOf(topicId), LearnOutcome.Opened, allowSensitive = true))
        assertEquals(1, topicPool.get(topicId)!!.opened)

        // ContactPool: the contact stays, "partner" is not kept when allowSensitive = false
        val contactPool = ContactPool()
        val cRejected = contactPool.apply(
            events = events,
            signals = listOf(ContactSignal(events = listOf(0), type = ContactType.Person, relation = ContactRelation.Partner)),
            topicsByEvent = emptyMap(),
            nowMs = nowMs,
            zone = ZoneOffset.UTC,
            allowSensitive = false,
        )
        assertEquals(1, cRejected.accepted)
        assertEquals(setOf(ContactRelation.Unknown), contactPool.all().single().relationVotes.keys)
        assertFalse(contactPool.all().single().sensitive)

        val cAccepted = contactPool.apply(
            events = events,
            signals = listOf(ContactSignal(events = listOf(0), type = ContactType.Person, relation = ContactRelation.Partner)),
            topicsByEvent = emptyMap(),
            nowMs = nowMs,
            zone = ZoneOffset.UTC,
            allowSensitive = true,
        )
        assertEquals(1, cAccepted.accepted)
        assertTrue(contactPool.all().single().sensitive)

        // NoticeLearn.parse: sensitive topic dropped and partner not passed on when sensitiveAllowed = false
        val raw = """
            {
              "signals": [
                {"ids": ["n1"], "new": {"kind": "interest", "label": "Doctor visit", "sensitive": true}},
                {"ids": ["n1"], "new": {"kind": "interest", "label": "Hiking", "sensitive": false}}
              ],
              "contacts": [
                {"ids": ["n1"], "type": "person", "relation": "partner"},
                {"ids": ["n1"], "type": "person", "relation": "friend"}
              ]
            }
        """.trimIndent()
        val parsedOff = NoticeLearn.parse(
            raw = raw,
            eventCount = 1,
            topicIds = emptyList(),
            sensitiveAllowed = false,
            contactsAllowed = true,
        )
        assertNotNull(parsedOff)
        assertEquals(1, parsedOff!!.signals.size)
        assertEquals("Hiking", parsedOff.signals.single().newLabel)
        assertEquals(1, parsedOff.dropped[LearnDrop.SensitiveOff])
        assertEquals(listOf(ContactRelation.Unknown, ContactRelation.Friend), parsedOff.contacts.map { it.relation })
        assertTrue(parsedOff.contactDropped.isEmpty())

        val parsedOn = NoticeLearn.parse(
            raw = raw,
            eventCount = 1,
            topicIds = emptyList(),
            sensitiveAllowed = true,
            contactsAllowed = true,
        )
        assertNotNull(parsedOn)
        assertEquals(2, parsedOn!!.signals.size)
        assertEquals(2, parsedOn.contacts.size)
    }

    @Test
    fun spec81DirectSecretRejectionChecks() {
        // NoticeLearn.checkLabel
        assertEquals(NoticeLearn.Companion.LabelCheck.Bad(LearnDrop.Sensitive), NoticeLearn.checkLabel("Your OTP is 482910"))
        assertEquals(NoticeLearn.Companion.LabelCheck.Bad(LearnDrop.Sensitive), NoticeLearn.checkLabel("password: secret99"))
        assertEquals(NoticeLearn.Companion.LabelCheck.Ok("Weekend hiking"), NoticeLearn.checkLabel("Weekend hiking"))

        // CitedLines.parse -> NoteDrop.Sensitive and clears brief
        val raw = """{"lines":[{"ids":["n1"],"text":"OTP is 482910"},{"ids":["n1"],"text":"Grocery list updated"}],"brief":"Day brief"}"""
        val parsed = CitedLines.parse(raw, "lines", "n", count = 1, maxItems = 5, maxLen = 120)
        assertNotNull(parsed)
        assertEquals(1, parsed!!.dropped[NoteDrop.Sensitive])
        assertEquals(listOf("Grocery list updated"), parsed.lines.map { it.text })
        assertNull(parsed.brief)

        // TopicPool.apply rejects sensitive label even when allowSensitive = true
        val pool = TopicPool()
        val applied = pool.apply(
            packageName = pkg,
            events = listOf(learnEvent()),
            signals = listOf(LearnSignal(events = listOf(0), newKind = TopicKind.Interest, newLabel = "Verification code 918273")),
            nowMs = nowMs,
            zone = ZoneOffset.UTC,
            allowSensitive = true,
        )
        assertEquals(0, applied.applied)
        assertTrue(pool.all().isEmpty())

        // ContactIdentity.displayName rejects sensitive names
        assertNull(ContactIdentity.displayName("OTP 482910"))
        assertNull(ContactIdentity.displayName("PIN: 4829"))
        assertEquals("Alex", ContactIdentity.displayName("Alex (2 messages)"))
    }

    @Test
    fun spec82SelfPackagesDroppedEvenWhenWhitelisted() {
        val wl = setOf("com.shlok.ezer", "com.shlok.ezer.debug", "com.example.other")
        val release = NoticeRecord("r1", "com.shlok.ezer", nowMs, "Ezer", "Status update")
        val debug = NoticeRecord("r2", "com.shlok.ezer.debug", nowMs, "Ezer Debug", "Status update")
        val other = NoticeRecord("r3", "com.example.other", nowMs, "Other", "Hello")

        assertEquals(NoticeDecision.SelfPackage, NoticeFilter.decidePackage("com.shlok.ezer", wl, emptySet()))
        assertEquals(NoticeDecision.SelfPackage, NoticeFilter.decidePackage("com.shlok.ezer.debug", wl, emptySet()))
        assertEquals(NoticeDecision.SelfPackage, NoticeFilter.decide(release, wl, emptySet()))
        assertEquals(NoticeDecision.SelfPackage, NoticeFilter.decide(debug, wl, emptySet()))
        assertEquals(NoticeDecision.Keep, NoticeFilter.decide(other, wl, emptySet()))
    }

    private fun assertNoHalfEmoji(text: String) {
        assertEquals(text, String(text.toByteArray()))
    }
}
