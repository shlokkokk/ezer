package com.shlok.ezer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What `rememberSaveable` holds is handed to Android when Ezer goes to the background. A typed key, token or password stays in Ezer. */
class SavedSecretsTest {
    private val savedText = Regex("""va[lr] (\w+) by rememberSaveable\b.*mutableStateOf\("""")
    private val secretName = Regex("""(?i)(key|token|secret|password|passphrase|credential)$""")

    @Test fun typedKeysAreNotSaved() {
        val names = RepoSources().modules.flatMap { it.mainSourceDirs }.flatMap { dir ->
            dir.walkTopDown().filter { it.extension == "kt" }.flatMap { file ->
                savedText.findAll(file.readText()).map { "${file.name}: ${it.groupValues[1]}" }
            }
        }
        assertTrue("only ${names.size} saved texts found", names.size >= 20)
        assertEquals("use remember for these", emptyList<String>(), names.filter { secretName.containsMatchIn(it) })
    }
}
