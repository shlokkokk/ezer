package com.shlok.ezer.core.engine.proactive.oldtests

import com.shlok.ezer.core.engine.proactive.*

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeDedupTest {
    private fun rec(key: String, at: Long, vararg msgAt: Long) = NoticeRecord(key, "com.whatsapp", at, "t", "x",
        messages = msgAt.map { NoticeMessage("a", "m$it", it) }, conversation = msgAt.isNotEmpty())

    @Test fun samePostIsSeenOnce() {
        val d = NoticeDedup()
        assertTrue(d.accept(rec("k", 1)))
        assertFalse(d.accept(rec("k", 1)))
        assertTrue(d.accept(rec("k", 2)))
        assertTrue(d.accept(rec("other", 2)))
    }

    @Test fun messagingUpdatesCountOnlyNewerMessages() {
        val d = NoticeDedup()
        assertTrue(d.accept(rec("chat", 10, 5, 8)))
        assertFalse(d.accept(rec("chat", 11, 5, 8)))
        assertTrue(d.accept(rec("chat", 12, 5, 8, 9)))
        assertFalse(d.accept(rec("chat", 13, 8, 9)))
    }

    @Test fun boundedLeastRecentlyUsed() {
        val d = NoticeDedup(capacity = 3)
        d.accept(rec("a", 1)); d.accept(rec("b", 1)); d.accept(rec("c", 1))
        assertFalse(d.accept(rec("a", 1)))
        d.accept(rec("d", 1))
        assertEquals(3, d.size())
        assertTrue(d.accept(rec("b", 1)))
    }

    @Test fun roundTripKeepsStateAndHostileKeys() {
        val d = NoticeDedup()
        val nasty = "0|pkg|1|\"],\n\t[\\u0000|x"
        d.accept(rec(nasty, 7))
        d.accept(rec("chat", 10, 5, 8))
        val back = NoticeDedup.decode(d.encode())
        assertEquals(2, back.size())
        assertFalse(back.accept(rec(nasty, 7)))
        assertFalse(back.accept(rec("chat", 11, 8)))
        assertTrue(back.accept(rec("chat", 12, 9)))
    }

    @Test fun garbageDecodesToEmpty() {
        for (s in listOf(
            null, "", "not json", "[[1]]", "{\"a\":1}", "[[\"k\",\"x\",1]]",
            "{\"v\":2,\"seen\":[[\"k\",1,1]]}",
            "{\"v\":2,\"seen\":[[1234567890123456,1,1]]}",
            "{\"v\":3,\"seen\":[]}",
        )) assertEquals(s, 0, NoticeDedup.decode(s).size())
    }

    @Test fun encodedFormHasNoRawKey() {
        val keys = listOf("0|com.whatsapp|1|wxid_abcdefg12345@chatroom|10123", "0|p|7|secret-tag|0")
        val d = NoticeDedup()
        keys.forEach { d.accept(rec(it, 1)) }
        val out = d.encode()
        for (k in keys) for (part in k.split('|').filter { it.length >= 4 }) assertFalse(part, out.contains(part))
        assertEquals(16, NoticeDedup.idOf(keys[0]).length)
        assertTrue(NoticeDedup.idOf(keys[0]).all { it in "0123456789abcdef" })
        assertEquals(NoticeDedup.idOf(keys[0]), NoticeDedup.idOf(keys[0]))
        assertFalse(NoticeDedup.idOf(keys[0]) == NoticeDedup.idOf(keys[1]))
        assertEquals("ba7816bf8f01cfea", NoticeDedup.idOf("abc"))
    }

    @Test fun oldFormatDecodesToEmpty() {
        val v1 = "[[\"0|com.whatsapp|1|wxid_abc@chatroom|10\",1700000000000,-9223372036854775808],[\"0123456789abcdef\",1,1]]"
        val back = NoticeDedup.decode(v1)
        assertEquals(0, back.size())
        assertFalse(back.encode().contains("wxid"))
    }

    @Test fun decodeRespectsCapacity() {
        val d = NoticeDedup()
        (1..10).forEach { d.accept(rec("k$it", 1)) }
        val back = NoticeDedup.decode(d.encode(), capacity = 4)
        assertEquals(4, back.size())
        assertFalse(back.accept(rec("k10", 1)))
        assertTrue(back.accept(rec("k1", 1)))
    }

    private fun chat(at: Long, vararg messages: Pair<String, Long>) = NoticeRecord("chat", "com.chat", at, "t", "x",
        messages = messages.map { (text, time) -> NoticeMessage("a", text, time) }, conversation = true)

    @Test fun aFutureMessageTimeDoesNotHideLaterMessages() {
        val d = NoticeDedup()
        assertTrue(d.accept(chat(100, "first" to 9_999_999)))
        assertTrue(d.accept(chat(200, "first" to 9_999_999, "second" to 150)))
        assertFalse(d.accept(chat(300, "first" to 9_999_999, "second" to 150)))
        assertFalse("9999999" in d.encode())
    }

    @Test fun zeroAndSameMillisecondTimesStillShowNewMessages() {
        val zero = NoticeDedup()
        assertTrue(zero.accept(chat(100, "one" to 0)))
        assertFalse(zero.accept(chat(110, "one" to 0)))
        assertTrue(zero.accept(chat(120, "one" to 0, "two" to 0)))
        assertFalse(zero.accept(chat(130, "one" to 0, "two" to 0)))
        val same = NoticeDedup()
        assertTrue(same.accept(chat(100, "one" to 50)))
        assertTrue(same.accept(chat(110, "one" to 50, "two" to 50)))
        assertFalse(same.accept(chat(120, "one" to 50, "two" to 50)))
        assertFalse(same.accept(chat(130, "two" to 50)))
    }

    @Test fun admitSaysWhichMessagesAreNew() {
        val d = NoticeDedup()
        assertEquals(listOf("one", "two"), d.admit(chat(100, "one" to 10, "two" to 20))!!.newMessages.map { it.text })
        assertEquals(listOf("three"), d.admit(chat(200, "one" to 10, "two" to 20, "three" to 0))!!.newMessages.map { it.text })
        assertEquals(null, d.admit(chat(300, "two" to 20, "three" to 0)))
        assertEquals(emptyList<NoticeMessage>(), d.admit(rec("plain", 1))!!.newMessages)
    }

    @Test fun afterARestartTimesDecideTheFirstSighting() {
        // As a version saved it that did not keep the fingerprints of the messages.
        val saved = """{"v":2,"seen":[["${NoticeDedup.idOf("chat")}",100,20]]}"""
        val repost = NoticeDedup.decode(saved)
        assertFalse(repost.accept(chat(300, "one" to 10, "two" to 20)))
        assertTrue(repost.accept(chat(310, "one" to 10, "two" to 20, "three" to 0)))
        val newer = NoticeDedup.decode(saved)
        assertEquals(listOf("three"), newer.admit(chat(300, "two" to 20, "three" to 250))!!.newMessages.map { it.text })
        val skewed = NoticeDedup.decode(saved)
        assertEquals(listOf("three"), skewed.admit(chat(300, "two" to 20, "three" to 1_300))!!.newMessages.map { it.text })
        assertFalse(skewed.accept(chat(310, "two" to 20, "three" to 1_300)))
        val blind = NoticeDedup.decode(saved)
        assertFalse(blind.accept(chat(300, "two" to 20, "three" to 0)))
        assertTrue(blind.accept(chat(310, "two" to 20, "three" to 0, "four" to 0)))
    }

    @Test fun aSavedWatermarkFromTheFutureIsIgnored() {
        val id = NoticeDedup.idOf("chat")
        val poisoned = NoticeDedup.decode("""{"v":2,"seen":[["$id",100,9999999]]}""")
        assertTrue(poisoned.accept(chat(200, "one" to 150)))
        assertFalse(poisoned.accept(chat(210, "one" to 150)))
        assertTrue(poisoned.accept(chat(220, "one" to 150, "two" to 215)))
        assertFalse("9999999" in poisoned.encode())
    }

    @Test fun aSightingWithoutMessagesKeepsWhatWasSeen() {
        val d = NoticeDedup()
        assertTrue(d.accept(chat(100, "one" to 0)))
        assertTrue(d.accept(NoticeRecord("chat", "com.chat", 110, "t", "x", conversation = true)))
        assertFalse(d.accept(chat(120, "one" to 0)))
        assertTrue(d.accept(chat(130, "one" to 0, "two" to 0)))
    }

    @Test fun encodedFormIsUnchanged() {
        val d = NoticeDedup()
        d.accept(chat(100, "one" to 10, "two" to 20))
        // The fourth value is new: two fingerprints, no words. An older version reads the first three.
        val saved = Regex("""\{"v":2,"seen":\[\["${NoticeDedup.idOf("chat")}",100,20,\[-?[0-9]+,-?[0-9]+]]]\}""")
        assertTrue(d.encode(), saved.matches(d.encode()))
    }
}
