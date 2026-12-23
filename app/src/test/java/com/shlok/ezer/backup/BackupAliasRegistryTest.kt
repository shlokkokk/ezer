package com.shlok.ezer.backup

import com.shlok.ezer.core.RepoSources
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class BackupAliasRegistryTest {

    
    private val NOT_BACKED_UP = mapOf(
        "ezer-call-recordings" to "call-recordings/ is an excluded folder (large size, serves this device only)",
    )

    private val repoSources = RepoSources()
    private val sources: List<File> = repoSources.allKtFiles(includeCore = false, includeAppAndFeatures = true)
        .also { assertTrue("Too few Kotlin files discovered (${it.size})", it.size >= 500) }

    private val callRegex = Regex("""(?<!fun )\bKeystoreKeyCipher\(\s*([^()]*?)\s*\)""")
    private val defaultRegex = Regex("""fun\s+KeystoreKeyCipher\(\s*alias:\s*String\s*=\s*"([^"]+)"""")

    private fun constIn(file: File, name: String): String? =
        Regex("""const\s+val\s+$name\s*=\s*"([^"]+)"""").find(file.readText())?.groupValues?.get(1)

    private fun resolve(file: File, arg: String): String? {
        Regex("^\"([^\"]+)\"$").find(arg)?.let { return it.groupValues[1] }
        if (arg.isEmpty()) {
            return sources.firstNotNullOfOrNull { defaultRegex.find(it.readText())?.groupValues?.get(1) }
        }
        val parts = arg.split('.')
        val name = parts.last()
        if (!Regex("^[A-Z_][A-Z0-9_]*$").matches(name)) return null
        return if (parts.size == 1) {
            constIn(file, name)
        } else {
            val owner = parts[parts.size - 2]
            sources.filter { it.nameWithoutExtension == owner }.firstNotNullOfOrNull { constIn(it, name) }
        }
    }

    @Test fun everyKeystoreAliasIsRegisteredForBackupOrExplicitlyLeftOut() {
        val registered = BackupEngine.FILE_ALIASES + BackupPrefs.encryptedKeys.values.flatten().map { it.alias }
        val unresolved = mutableListOf<String>()
        val used = mutableMapOf<String, String>()
        // the backup engine builds it from the alias in the table cipher, does not count as new encrypted storage
        sources.filter { it.parentFile.name != "backup" && it.name != "PlainData.kt" }.forEach { file ->
            callRegex.findAll(file.readText()).forEach { m ->
                val arg = m.groupValues[1]
                val alias = resolve(file, arg)
                if (alias == null) unresolved += "${file.name}: KeystoreKeyCipher($arg)" else used[alias] = file.name
            }
        }
        assertTrue("found no KeystoreKeyCipher calls; the scan is broken", used.size > 10)
        assertTrue("cannot resolve the alias of: $unresolved — use a string literal or a const val", unresolved.isEmpty())
        val missing = used.filterKeys { it !in registered && it !in NOT_BACKED_UP }
        assertTrue(
            "Keystore aliases not registered in BackupEngine.ENCRYPTED_FILES / BackupPrefs.encryptedKeys " +
                "(they would be exported as ciphertext): $missing",
            missing.isEmpty(),
        )
    }

    private val mainSources = sources.filter { it.parentFile.name != "backup" }

    private fun registeredPrefKeys(): List<String> = BackupPrefs.encryptedKeys.values.flatten().map {
        when (it) {
            is BackupPrefs.EncryptedPrefKey.Exact -> it.key
            is BackupPrefs.EncryptedPrefKey.Prefix -> it.prefix
        }
    }

    /** registered keys that appear as string literals in files (whole key `"k"`, prefix `"k...`). */
    private fun mentionsRegisteredKey(text: String): Boolean =
        BackupPrefs.encryptedKeys.values.flatten().any {
            when (it) {
                is BackupPrefs.EncryptedPrefKey.Exact -> text.contains("\"${it.key}\"")
                is BackupPrefs.EncryptedPrefKey.Prefix -> text.contains("\"${it.prefix}")
            }
        }

    /**
     * each“both use cipher encrypted, again to SharedPreferences write”storage, must all be in [BackupPrefs.encryptedKeys] registers the keys it writes in.
     * key names passed in by the caller (as MediaServiceKeys), then check every file that constructs it.
     */
    @Test fun everyStoreThatEncryptsIntoSharedPreferencesHasItsKeysRegistered() {
        val writers = mainSources.filter { f ->
            val text = f.readText()
            text.contains(".encrypt(") && text.contains("putString(")
        }
        assertTrue("found no encrypting SharedPreferences writers; the scan is broken", writers.size >= 5)
        val missing = mutableListOf<String>()
        writers.forEach { writer ->
            if (mentionsRegisteredKey(writer.readText())) return@forEach
            val classes = Regex("""\bclass\s+(\w+)""").findAll(writer.readText()).map { it.groupValues[1] }.toSet()
            val callers = mainSources.filter { it != writer && classes.any { c -> Regex("""\b$c\(""").containsMatchIn(it.readText()) } }
            if (callers.isEmpty()) missing += writer.name
            callers.filterNot { mentionsRegisteredKey(it.readText()) }.forEach { missing += "${it.name} (via ${writer.name})" }
        }
        assertTrue(
            "These stores write encrypted values into SharedPreferences but none of their keys is registered in " +
                "BackupPrefs.encryptedKeys, so a backup would carry ciphertext the new install cannot read: $missing. " +
                "Add the prefs file and key (Exact/Prefix; Shape.JSON_MAP when the value is a JSON object of ciphertexts).",
            missing.isEmpty(),
        )
    }

    /** every key in the table still has a writer (appears as a string literal in backup/ in main code outside), deleting storage also deletes the registration. */
    @Test fun everyRegisteredPrefKeyStillHasAWriter() {
        val text = mainSources.joinToString("\n") { it.readText() }
        val stale = registeredPrefKeys().filterNot { text.contains("\"$it") }
        assertTrue("BackupPrefs.encryptedKeys lists keys no store writes any more; remove them: $stale", stale.isEmpty())
    }

    private val resDir = repoSources.findResFile("xml/backup_rules.xml").parentFile

    private fun excludes(file: String, section: String?): List<String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(resDir, file))
        val root = section?.let { doc.getElementsByTagName(it).item(0) as Element } ?: doc.documentElement
        val nodes = root.getElementsByTagName("exclude")
        return (0 until nodes.length).map { nodes.item(it) as Element }
            .map { "${it.getAttribute("domain")}:${it.getAttribute("path")}" }
    }

    /** three sections of system backup rules (Android 12 cloud backup since, device migration, Android 11 and below) the same list; only cloud backup, nothing else runs/(size limit). */
    @Test fun systemBackupRulesAgreeAndExcludeEverySecretFile() {
        val cloud = excludes("data_extraction_rules.xml", "cloud-backup")
        val transfer = excludes("data_extraction_rules.xml", "device-transfer")
        val legacy = excludes("backup_rules.xml", null)
        val cloudOnly = setOf("file:runs/", "external:runs/")
        assertEquals("device-transfer must match cloud-backup apart from runs/", cloud.filterNot { it in cloudOnly }, transfer)
        assertEquals("backup_rules.xml must match cloud-backup", cloud.toSet(), legacy.toSet())
        val secrets = BackupEngine.SECRET_FILES.keys + BackupEngine.PROVIDER_KEYS_PATH + "projects/env/"
        val notExcluded = secrets.filter { "file:$it" !in cloud }
        assertTrue(
            "Keystore-encrypted files must stay out of Android system backup (the new phone cannot decrypt them); " +
                "add <exclude domain=\"file\"> for $notExcluded to data_extraction_rules.xml (both sections) and backup_rules.xml",
            notExcluded.isEmpty(),
        )
    }
}
