package com.shlok.ezer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the user cannot get back is flushed to the storage before it replaces the old file. Without the flush a power cut can leave an
 * empty file where a whole chat was, because the new name may reach the storage before the content.
 */
class DurableSavesTest {
    private val sources = RepoSources()

    /** File to the number of saves in it that need no flush. */
    private val userData = mapOf(
        "chat/ConversationMetadata.kt" to 0,
        "chat/ConversationStore.kt" to 0,
        // Token counts can be lost.
        "chat/ConversationStoreRecordsOps.kt" to 1,
        "chat/ProjectStore.kt" to 0,
        "settings/PersonaStore.kt" to 0,
        "settings/AppAccessStore.kt" to 0,
        "core/device/adb/AdbIdentity.kt" to 0,
        "memory/PersonalSkillFiles.kt" to 0,
        "plugin/PluginRegistry.kt" to 0,
    )

    @Test fun userDataIsFlushed() {
        val texts = sources.allMainSourceDirs().flatMap { dir ->
            dir.walkTopDown().filter { it.isFile && it.extension == "kt" }
                .map { it.relativeTo(dir).invariantSeparatorsPath.removePrefix("com/shlok/ezer/") to it }
        }.filter { it.first in userData }.associate { (path, file) -> path to file.readText() }
        assertEquals("a listed file was moved or renamed", userData.keys, texts.keys)
        texts.forEach { (path, text) -> assertTrue("$path saves nothing", "AtomicFiles.write(" in text) }
        assertEquals(userData, texts.mapValues { (_, text) -> Regex("""durable\s*=\s*false""").findAll(text).count() })
    }
}
