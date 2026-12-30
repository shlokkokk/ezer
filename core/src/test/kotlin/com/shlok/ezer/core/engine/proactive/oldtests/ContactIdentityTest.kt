package com.shlok.ezer.core.engine.proactive.oldtests

import com.shlok.ezer.core.engine.proactive.*

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactIdentityTest {
    private val pkg = "com.chat"
    private fun id(key: String, title: String, s: ContactIdStrategy) = ContactIdentity.of(pkg, key, title, s)!!.id

    @Test fun defaultLooksAtTheConversationNameOnly() {
        assertEquals(ContactIdStrategy.Title, LearnTuning.CONTACT_ID)
        val ids = (512..521).map { ContactIdentity.of(pkg, "0|com.chat|$it|null|10234", "Class 2 Parents(${it - 500} new messages)")!!.id }
        assertEquals(1, ids.toSet().size)
        assertTrue(ids.first().startsWith("t"))
        assertNotEquals(ids.first(), ContactIdentity.of(pkg, "0|com.chat|512|null|10234", "Class 3 Parents")!!.id)
        assertNotEquals(ids.first(), ContactIdentity.of("com.other", "0|com.chat|512|null|10234", "Class 2 Parents")!!.id)
    }

    @Test fun aStoredNameGivesTheSameIdentityAsTheLiveTitle() {
        for (title in listOf("Class 2 Parents", "Class 2 Parents(12 new messages)", "Class 2 Parents\uFF0899+ new messages\uFF09", "  Alice\u0000  Bob  ", "long group name".repeat(30), "x".repeat(300) + "(3 new messages)")) {
            val live = ContactIdentity.of(pkg, "k1", title)!!
            val stored = ContactIdentity.conversationName(title)
            assertTrue(title, stored.length <= LearnTuning.CONTACT_NAME_MAX)
            assertEquals(title, live.id, ContactIdentity.ofStored(pkg, stored))
            assertEquals(title, live.id, ContactIdentity.ofStored(pkg, live.name!!))
        }
        assertNull(ContactIdentity.ofStored(pkg, "Alice", ContactIdStrategy.KeyAndTitle))
    }

    @Test fun aTrailingBracketedNumberDoesNotSplitTheConversation() {
        val s = ContactIdStrategy.Title
        val ids = listOf("Weekend Hikers\uFF081,234\uFF09", "Weekend Hikers\uFF081,236\uFF09", "Weekend Hikers (987)", "Weekend Hikers(99+)", "Weekend Hikers").map { id("k", it, s) }
        assertEquals(1, ids.toSet().size)
        assertEquals("Weekend Hikers\uFF081,234\uFF09", ContactIdentity.displayName("Weekend Hikers\uFF081,234\uFF09"))
        val long = "g".repeat(LearnTuning.CONTACT_NAME_MAX - 4)
        assertEquals(id("k", long, s), id("k", "$long\uFF081,234\uFF09", s))
        assertEquals(id("k", long, s), id("k", "$long\uFF081,301\uFF09", s))
        val longer = "g".repeat(LearnTuning.CONTACT_NAME_MAX + 10)
        assertEquals(id("k", longer, s), id("k", "$longer\uFF087\uFF09", s))
        assertEquals(ids.first(), ContactIdentity.ofStored(pkg, "Weekend Hikers\uFF081,236\uFF09"))
        for (title in listOf("Weekend Hikers(Season 3)", "(3)Weekend Hikers", "Weekend Hikers(3)Team Two")) assertNotEquals(title, ids.first(), id("k", title, s))
        assertNull(ContactIdentity.of(pkg, "k", "(12)", s))
    }

    @Test fun theOldKeyAndTitleIdsAreStillComputedTheSameWay() {
        val old = ContactIdStrategy.KeyAndTitle
        assertEquals("b" + NoticeDedup.idOf("contact\u0000com.chat\u0000k1\n" + TopicPool.normalize("Class 2 Parents")), id("k1", "Class 2 Parents(2 new messages)", old))
        assertNotEquals(id("k1", "Class 2 Parents", old), id("k1", "Class 2 Parents(99+ new messages)", old))
        assertNotEquals(id("k1", "Alice", old), id("k2", "Alice", old))
    }

    @Test fun titleStrategyIgnoresTheKey() {
        val s = ContactIdStrategy.Title
        assertEquals(id("k1", "Alice", s), id("k2", "\uFF41\uFF4C\uFF49\uFF43\uFF45 ", s))
        assertNotEquals(id("k1", "Alice", s), id("k1", "Bob", s))
        assertNull(ContactIdentity.of(pkg, "k1", " ", s))
    }

    @Test fun keyAndTitleNeedsBoth() {
        val s = ContactIdStrategy.KeyAndTitle
        assertEquals(id("k1", "Alice", s), id("k1", "Alice", s))
        assertNotEquals(id("k1", "Alice", s), id("k1", "Bob", s))
        assertNotEquals(id("k1", "Alice", s), id("k2", "Alice", s))
        assertNull(ContactIdentity.of(pkg, "k1", "", s))
    }

    @Test fun idsAreHashesPrefixedByStrategyAndScopedToTheApp() {
        val ids = ContactIdStrategy.entries.map { id("k1", "Alice", it) }
        assertEquals(2, ids.toSet().size)
        ids.forEach { assertFalse(it.contains("Alice") || it.contains("k1")) }
        assertTrue(ids[0].startsWith("t") && ids[1].startsWith("b"))
        assertNotEquals(id("k1", "Alice", ContactIdStrategy.Title), ContactIdentity.of("com.other", "k1", "Alice", ContactIdStrategy.Title)!!.id)
    }

    @Test fun displayNameIsCleanedCappedAndFiltered() {
        assertEquals("Alice Bob", ContactIdentity.displayName(" Alice\u0000‮  Bob "))
        assertEquals(LearnTuning.CONTACT_NAME_MAX, ContactIdentity.displayName("x".repeat(100))!!.length)
        assertNull(ContactIdentity.displayName(" "))
        assertNull(ContactIdentity.displayName("verification code 482913"))
        assertNull(ContactIdentity.displayName("login code 4829"))
    }

    @Test fun aPhoneNumberTitleIsKeptAsTheName() {
        assertEquals("13812345678", ContactIdentity.displayName("13812345678"))
        assertEquals("Class 2 Parents", ContactIdentity.displayName("Class 2 Parents"))
        assertEquals("13812345678", ContactIdentity.of(pkg, "k1", "13812345678", ContactIdStrategy.KeyAndTitle)!!.name)
    }

    @Test fun unreadCountSuffixIsNotPartOfTheIdentityOrTheName() {
        val s = ContactIdStrategy.KeyAndTitle
        val base = ContactIdentity.of(pkg, "k1", "Class 2 Parents", s)!!
        for (title in listOf("Class 2 Parents(2 new messages)", "Class 2 Parents (12 new messages)", "Class 2 Parents\uFF083 new messages\uFF09", "Class 2 Parents(1 new message)")) {
            val v = ContactIdentity.of(pkg, "k1", title, s)!!
            assertEquals(title, base.id, v.id)
            assertEquals(title, "Class 2 Parents", v.name)
        }
        for (title in listOf("Class 2 Parents(99+ new messages)", "Class 2 Parents\uFF0899+  new messages\uFF09")) {
            assertEquals(title, id("k1", "Class 2 Parents", ContactIdStrategy.Title), id("k7", title, ContactIdStrategy.Title))
            assertEquals(title, "Class 2 Parents", ContactIdentity.displayName(title))
        }
        assertEquals(id("k9", "Alice", ContactIdStrategy.Title), id("k1", "Alice(5 new messages)", ContactIdStrategy.Title))
        for (title in listOf("Project Group(2)", "(2 new messages)Notice", "Book Club(Season 3)", "3 new messages")) {
            assertNotEquals(title, base.id, ContactIdentity.of(pkg, "k1", title, s)!!.id)
            assertEquals(title, ContactIdentity.displayName(title))
        }
        assertNull(ContactIdentity.displayName("(2 new messages)"))
        assertNull(ContactIdentity.of(pkg, "k1", "(2 new messages)", s))
    }
}
