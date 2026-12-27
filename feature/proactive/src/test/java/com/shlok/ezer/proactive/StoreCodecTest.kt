package com.shlok.ezer.proactive

import com.shlok.ezer.core.engine.proactive.NoticeJournal
import com.shlok.ezer.settings.KeyCipher
import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StoreCodecTest {
    @get:Rule val tmp = TemporaryFolder()
    private val dir get() = File(tmp.root, "proactive")

    private class Failing(val error: () -> Exception) : KeyCipher {
        override fun encrypt(plain: ByteArray) = plain
        override fun decrypt(data: ByteArray): ByteArray = throw error()
    }
    private val identity = object : KeyCipher {
        override fun encrypt(plain: ByteArray) = plain
        override fun decrypt(data: ByteArray) = data
    }

    
    private val stores: List<Pair<String, (KeyCipher) -> Any?>> = listOf(
        DigestFile.FILE to { c -> DigestFile(tmp.root, c).load() },
        NoticeJournalFile.FILE to { c -> NoticeJournalFile(tmp.root, c).load() },
        TopicPoolFile.FILE to { c -> TopicPoolFile(tmp.root, c).load() },
        ContactPoolFile.FILE to { c -> ContactPoolFile(tmp.root, c).load() },
    )

    private fun seed(name: String, text: String = "encrypted bytes that are perfectly fine") =
        File(dir, name).apply { parentFile.mkdirs(); writeText(text) }

    @Test fun troubleWhileDecryptingLeavesEveryStoreAlone() {
        val troubles: List<() -> Exception> = listOf(
            { IOException("transient keystore load failure") },
            { java.security.KeyStoreException("busy") },
            { java.security.ProviderException("keystore daemon died") },
            { java.security.InvalidKeyException("user not authenticated") },
            { javax.crypto.IllegalBlockSizeException("keystore operation failed") },
            { javax.crypto.BadPaddingException("not a tag failure") },
            { IllegalStateException("cipher not initialised") },
        )
        for ((name, load) in stores) for (trouble in troubles) {
            tmp.root.listFiles()?.forEach { it.deleteRecursively() }
            val f = seed(name)
            val what = "$name / ${trouble().javaClass.simpleName}"
            try {
                load(Failing(trouble))
                fail(what)
            } catch (e: Exception) {
                assertEquals(what, trouble().javaClass, e.javaClass)
            }
            assertTrue(what, f.exists())
            assertEquals(what, listOf(name), dir.list()!!.toList())
        }
    }

    @Test fun contentThatDecryptsButCannotBeReadIsKept() {
        for ((name, load) in stores) for (text in listOf("{broken", """{"topics":"not a list","days":7,"entries":3,"contacts":1,"notes":2}""")) {
            tmp.root.listFiles()?.forEach { it.deleteRecursively() }
            val f = seed(name, text)
            try {
                load(identity)
                fail("$name / $text")
            } catch (e: kotlinx.serialization.SerializationException) {}
            assertEquals("$name / $text", listOf(name), dir.list()!!.toList())
            assertEquals(text, f.readText())
        }
    }

    @Test fun provenCorruptionIsHandledPerStore() {
        val proofs: List<Pair<String, KeyCipher>> = listOf(
            "tag" to Failing { javax.crypto.AEADBadTagException("mac check failed") },
            "short" to Failing { IllegalArgumentException("ciphertext too short") },
        )
        for ((name, load) in stores) for ((why, cipher) in proofs) {
            tmp.root.listFiles()?.forEach { it.deleteRecursively() }
            val f = seed(name, "{broken")
            val what = "$name / $why"
            val loaded = load(cipher)
            assertFalse(what, f.exists())
            val left = dir.list()!!.toList()
            if (name == TopicPoolFile.FILE || name == ContactPoolFile.FILE) {
                assertEquals(what, 1, left.size)
                assertTrue(what, left.single().startsWith("$name.broken-"))
            } else {
                assertEquals(what, emptyList<String>(), left)
            }
            if (name == NoticeJournalFile.FILE) assertNull(what, loaded)
        }
    }

    @Test fun anUnreadableJournalDoesNotOutliveItsRetention() {
        var now = 1_800_000_000_000L
        val f = seed(NoticeJournalFile.FILE)
        f.setLastModified(now)
        val busy = Failing { java.security.KeyStoreException("busy") }
        fun load() = try {
            NoticeJournalFile(tmp.root, busy) { now }.load()
            fail()
        } catch (e: java.security.KeyStoreException) {}
        now += NoticeJournal.KEEP_MS
        load()
        assertTrue(f.exists())
        now += 1
        load()
        assertFalse(f.exists())
        val d = seed(DigestFile.FILE)
        d.setLastModified(1L)
        try {
            DigestFile(tmp.root, busy).load()
            fail()
        } catch (e: java.security.KeyStoreException) {}
        assertTrue(d.exists())
    }

    private val plainJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    private val topics = com.shlok.ezer.core.engine.proactive.TopicPoolData(
        topics = listOf(com.shlok.ezer.core.engine.proactive.ObservedTopic("k1", com.shlok.ezer.core.engine.proactive.TopicKind.Interest, "hiking", 1L, 2L)))
    private val contacts = com.shlok.ezer.core.engine.proactive.ContactPoolData(
        contacts = listOf(com.shlok.ezer.core.engine.proactive.ObservedContact("c1", "com.chat", "Zhang San", 1L, 2L)))
    private val journal = com.shlok.ezer.core.engine.proactive.NoticeJournalData(
        sinceMs = 5L, entries = listOf(com.shlok.ezer.core.engine.proactive.NoticeEntry("com.chat", 6L, "t", text = "x")))
    private val digest = com.shlok.ezer.core.engine.proactive.DigestData(
        days = listOf(com.shlok.ezer.core.engine.proactive.DayDigest(20_000, 1L, listOf(com.shlok.ezer.core.engine.proactive.DigestLine("one sentence", apps = listOf("com.chat"))))))

    
    private class Case(val name: String, val old: String, val save: () -> Unit, val load: () -> Any?, val data: Any, val known: Int = 1)
    private fun cases() = listOf(
        Case(TopicPoolFile.FILE, plainJson.encodeToString(com.shlok.ezer.core.engine.proactive.TopicPoolData.serializer(), topics),
            { TopicPoolFile(tmp.root, identity).save(topics) }, { TopicPoolFile(tmp.root, identity).load() }, topics, known = TopicPoolFile.VERSION),
        Case(ContactPoolFile.FILE, plainJson.encodeToString(com.shlok.ezer.core.engine.proactive.ContactPoolData.serializer(), contacts),
            { ContactPoolFile(tmp.root, identity).save(contacts) }, { ContactPoolFile(tmp.root, identity).load() }, contacts),
        Case(NoticeJournalFile.FILE, plainJson.encodeToString(com.shlok.ezer.core.engine.proactive.NoticeJournalData.serializer(), journal),
            { NoticeJournalFile(tmp.root, identity).save(journal) }, { NoticeJournalFile(tmp.root, identity).load() }, journal),
        Case(DigestFile.FILE, plainJson.encodeToString(com.shlok.ezer.core.engine.proactive.DigestData.serializer(), digest),
            { DigestFile(tmp.root, identity).save(digest) }, { DigestFile(tmp.root, identity).load() }, digest),
    )
    private fun root(name: String) = kotlinx.serialization.json.Json.parseToJsonElement(File(dir, name).readText()) as kotlinx.serialization.json.JsonObject

    @Test fun filesWrittenBeforeTheVersionCheckStillLoad() {
        for (c in cases()) {
            tmp.root.listFiles()?.forEach { it.deleteRecursively() }
            assertFalse(c.name, "\"version\"" in c.old)
            seed(c.name, c.old)
            assertEquals(c.name, c.data, c.load())
            assertEquals(c.name, c.old, File(dir, c.name).readText())
        }
    }

    @Test fun everyStoreWritesItsVersion() {
        for (c in cases()) {
            tmp.root.listFiles()?.forEach { it.deleteRecursively() }
            c.save()
            assertEquals(c.name, kotlinx.serialization.json.JsonPrimitive(1), root(c.name)["version"])
            assertEquals(c.name, c.data, c.load())
        }
    }

    @Test fun aNewerVersionIsRefusedAndLeftUntouched() {
        for (c in cases()) {
            tmp.root.listFiles()?.forEach { it.deleteRecursively() }
            val body = (kotlinx.serialization.json.Json.parseToJsonElement(c.old) as kotlinx.serialization.json.JsonObject)
            val newer = kotlinx.serialization.json.JsonObject(
                body + ("version" to kotlinx.serialization.json.JsonPrimitive(c.known + 1)) + ("newRequiredMeaning" to kotlinx.serialization.json.JsonPrimitive("preserve me")),
            ).toString()
            seed(c.name, newer)
            try {
                c.load()
                fail(c.name)
            } catch (e: NewerStoreVersion) {
                assertEquals(c.name, c.known + 1, e.found)
                assertEquals(c.name, c.known, e.known)
            }
            assertEquals(c.name, listOf(c.name), dir.list()!!.toList())
            assertEquals(c.name, newer, File(dir, c.name).readText())
        }
    }

    @Test fun oddVersionValues() {
        val c = cases().first()
        val body = (kotlinx.serialization.json.Json.parseToJsonElement(c.old) as kotlinx.serialization.json.JsonObject)
        fun with(version: kotlinx.serialization.json.JsonElement) = kotlinx.serialization.json.JsonObject(body + ("version" to version)).toString()
        for (bad in listOf(kotlinx.serialization.json.JsonPrimitive("2"), kotlinx.serialization.json.JsonPrimitive(1.5), kotlinx.serialization.json.JsonArray(emptyList()))) {
            tmp.root.listFiles()?.forEach { it.deleteRecursively() }
            val f = seed(c.name, with(bad))
            try {
                c.load()
                fail(bad.toString())
            } catch (e: kotlinx.serialization.SerializationException) {}
            assertTrue(bad.toString(), f.exists())
        }
        for (fine in listOf(0, 1)) {
            tmp.root.listFiles()?.forEach { it.deleteRecursively() }
            seed(c.name, with(kotlinx.serialization.json.JsonPrimitive(fine)))
            assertEquals(topics.topics, (c.load() as com.shlok.ezer.core.engine.proactive.TopicPoolData).topics)
        }
    }
}
