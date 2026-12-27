package com.shlok.ezer.proactive

import com.shlok.ezer.core.engine.proactive.ContactPoolData
import com.shlok.ezer.core.engine.proactive.ContactRelation
import com.shlok.ezer.core.engine.proactive.ContactType
import com.shlok.ezer.core.engine.proactive.ObservedContact
import com.shlok.ezer.settings.AesGcmKeyCipher
import java.io.File
import javax.crypto.KeyGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ContactPoolFileTest {
    @get:Rule val tmp = TemporaryFolder()

    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private fun file(k: javax.crypto.SecretKey = key) = ContactPoolFile(tmp.root, AesGcmKeyCipher { k }) { 1_761_200_000_000L }
    private val bin get() = File(tmp.root, "proactive/contacts.bin")

    private val data = ContactPoolData(
        contacts = listOf(
            ObservedContact(
                "bdeadbeef00000000", "com.chat", "Wang Xiaoming", 1L, 2L,
                typeVotes = mapOf(ContactType.Person to listOf(20_000L)),
                relationVotes = mapOf(ContactRelation.Friend to listOf(20_000L, 20_001L), ContactRelation.Unknown to listOf(20_002L)),
                days = listOf(20_000L, 20_001L, 20_002L), topics = listOf("k1"), userRelation = ContactRelation.Classmate,
            ),
        ),
        blocked = listOf("b0123456789abcdef"),
    )

    @Test fun roundTripOwnFileAndNoPlaintext() {
        assertEquals(ContactPoolData(), file().load())
        file().save(data)
        assertEquals(data, file().load())
        assertEquals(ContactRelation.Classmate, file().load().contacts.single().relation)
        assertFalse(File(tmp.root, "proactive/topics.bin").exists())
        assertNotEquals(TopicPoolFile.KEY_ALIAS, ContactPoolFile.KEY_ALIAS)
        val bytes = bin.readBytes()
        for (needle in listOf("Wang Xiaoming", "com.chat", "classmate").map { it.toByteArray(Charsets.UTF_8) }) {
            assertFalse(bytes.indices.any { i -> i + needle.size <= bytes.size && needle.indices.all { bytes[i + it] == needle[it] } })
        }
    }

    @Test fun brokenFileIsSetAsideAndStartsEmpty() {
        file().save(data)
        val other = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        assertEquals(ContactPoolData(), file(other).load())
        assertFalse(bin.exists())
        assertEquals(1, File(tmp.root, "proactive").listFiles { f -> f.name.startsWith("contacts.bin.broken-") }.orEmpty().size)
        file().save(data)
        assertEquals(data, file().load())
    }

    @Test fun dropBrokenRemovesOnlyTheSetAsideCopies() {
        file().save(data)
        bin.writeBytes(byteArrayOf(1, 2, 3))
        file().load()
        file().save(data)
        val dir = File(tmp.root, "proactive")
        assertEquals(1, dir.listFiles { f -> f.name.startsWith("contacts.bin.broken-") }!!.size)
        file().dropBroken()
        assertEquals(listOf("contacts.bin"), dir.list()!!.toList())
        assertEquals(data, file().load())
        file().dropBroken()
    }

    @Test fun wipeRemovesEverything() {
        file().wipe()
        file().save(data)
        bin.writeBytes(byteArrayOf(1, 2, 3))
        file().load()
        file().save(data)
        val dir = File(tmp.root, "proactive")
        File(dir, "contacts.bin.tmp").writeBytes(byteArrayOf(9))
        file().wipe()
        assertEquals(emptyList<String>(), dir.list()!!.toList())
        assertEquals(ContactPoolData(), file().load())
    }
}
