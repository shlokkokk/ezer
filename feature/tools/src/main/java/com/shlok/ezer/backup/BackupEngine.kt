package com.shlok.ezer.backup

import com.shlok.ezer.settings.PlainData

import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.chat.ProjectEnvStore
import com.shlok.ezer.contracts.MiniAppsAccess
import com.shlok.ezer.core.engine.workspace.FileSaver as AtomicFiles
import com.shlok.ezer.settings.KeyCipher
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * A whole-data backup of Ezer: a plain ZIP file, no password.
 *
 * Why this exists: secrets are AES-GCM encrypted with AndroidKeyStore keys, and uninstall
 * invalidates those keys, so raw files cannot be carried to a differently signed install.
 * Export runs while the old install is still installed, decrypts everything with its
 * KeyStore keys, and packs the plaintext into one ZIP. Import on the fresh install
 * re-encrypts every secret under the new install's fresh KeyStore keys.
 *
 * The ZIP contains all the user's secrets in plaintext. It must never be uploaded anywhere;
 * the UI warns the user to keep it private and delete it after importing.
 *
 * This class is pure JVM (no Android APIs) so unit tests can run it with a fake [KeyCipher].
 * The only Android-specific part is [create], which wires the real KeyStore ciphers.
 */
open class BackupException(message: String) : Exception(message)

internal enum class BackupImportMode { UNCONFIRMED, OVERWRITE_MATCHING, REPLACE_ALL }

internal class BackupReplaceRequiredException(val mode: BackupImportMode) :
    BackupException("Import would replace existing data and requires confirmation")

class BackupFromNewerAppException(val backupVersionCode: Long, val currentVersionCode: Long) :
    BackupException("This backup comes from a newer Ezer (version $backupVersionCode, this install is $currentVersionCode); update Ezer before importing")

class BackupTooLargeException(val limitBytes: Long, detail: String) :
    BackupException("Backup is too large (over ${limitBytes / (1024 * 1024)} MB): $detail")

@Serializable
data class BackupEntryInfo(
    /** Path inside the ZIP: `files/<relative path>` or `shared_prefs/<name>`. */
    val path: String,
    /** True when the file was decrypted on export and must be re-encrypted on import. */
    val encrypted: Boolean,
    /** KeyStore alias used for the file, when [encrypted]. */
    val alias: String? = null,
)

@Serializable
data class BackupManifest(
    val formatVersion: Int = CURRENT_FORMAT_VERSION,
    val appVersionName: String,
    val appVersionCode: Long,
    val exportedAtEpochMs: Long,
    val entries: List<BackupEntryInfo>,
    /** prefs file -> key -> KeyStore alias, for values decrypted on export and re-encrypted on import. */
    val decryptedPrefs: Map<String, Map<String, String>> = emptyMap(),
    /** Provider keys that could not be decrypted on export and were left out. */
    val skippedProviderKeys: List<String> = emptyList(),
    /** Prefs keys that could not be decrypted on export and were dropped. */
    val skippedPrefs: Map<String, List<String>> = emptyMap(),
    /** Directories and files deliberately not included (large or not transferable). */
    val excluded: List<String> = emptyList(),
    /** Selected app language tag (BCP-47, e.g. "en", "zh-CN"), or null when following system. */
    val appLanguageTag: String? = null,
) {
    companion object {
        const val CURRENT_FORMAT_VERSION = 1
    }
}

class BackupEngine(
    private val filesDir: File,
    private val sharedPrefsDir: File,
    private val cipherFor: (String) -> KeyCipher,
    private val clock: () -> Long = System::currentTimeMillis,
    private val appVersionName: String = "",
    private val appVersionCode: Long = 0,
    private val readAppLanguage: () -> String? = { null },
    private val applyAppLanguage: (String?) -> Unit = {},
    
    private val beforeExport: () -> Unit = {},
    
    private val beforeReplace: () -> Unit = {},
    
    private val afterImport: () -> Unit = {},
    
    private val reloadPrefs: (Set<String>) -> Unit = {},
    
    private val onRestored: (BackupManifest) -> Unit = {},
    
    private val onHookError: (Throwable) -> Unit = {},
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /**
     * Directories under [filesDir] that are deliberately not backed up (large or not transferable; voice packs are
     * re-downloaded after restore; run screenshots are bulky media that only serve the local device).
     * Paths are relative to [filesDir]; `*` matches one directory name. Replace-on-import also leaves these alone.
     */
    private val excludedDirs = listOf(
        "sandbox", "library-attachments", "voice-models", "call-recordings", "runs/*/screens",
    )

    private fun excluded(dir: File): Boolean {
        val parts = dir.relativeTo(filesDir).invariantSeparatorsPath.split('/')
        return excludedDirs.any { pattern ->
            val want = pattern.split('/')
            want.size == parts.size && want.zip(parts).all { (w, p) -> w == "*" || w == p }
        }
    }

    companion object {
        /** Largest backup the import will read into memory. */
        const val MAX_BACKUP_BYTES: Long = 128L * 1024 * 1024
        private const val MANIFEST_PATH = "manifest.json"
        internal const val PROVIDER_KEYS_PATH = "settings/provider-keys.json"
        internal const val PROVIDER_KEYS_ALIAS = "ezer-provider-keys"

        
        internal val SECRET_FILES: Map<String, String> = mapOf(
            "settings/net-proxy.bin" to "ezer-net-proxy",
            "settings/container-proxy.bin" to "ezer-container-proxy",
            "settings/mcp-token.bin" to "ezer-mcp-token",
            "settings/remote-relay.bin" to "ezer-remote-relay",
            "settings/remote-oauth.bin" to "ezer-remote-oauth",
            "settings/device-access.bin" to "ezer-device-access",
            "settings/mcp-server-secrets.bin" to "ezer-mcp-servers",
            "settings/env-vars.bin" to com.shlok.ezer.settings.EnvVarStore.KEY_ALIAS,
            "settings/decision-model.bin" to "ezer-decision-key",
            "proactive/journal.bin" to "ezer-proactive-journal",
            "telegram/account.enc" to "ezer-telegram-account",
            "discord/account.enc" to "ezer-discord-account",
            "slack/account.enc" to "ezer-slack-account",
        )

        /**
         * Files under [filesDir] read through a per-alias [KeyCipher]: real secrets ([SECRET_FILES]) are one Keystore
         * ciphertext (IV + data); the [PlainData.FILES] ones are plain now, their alias maps to [PlainData.codec]
         * (reads a not-yet-migrated ciphertext too).
         */
        internal val ENCRYPTED_FILES: Map<String, String> = SECRET_FILES + PlainData.FILES

        
        internal val FILE_ALIASES: Set<String>
            get() = ENCRYPTED_FILES.values.toSet() + PROVIDER_KEYS_ALIAS + ProjectEnvStore.KEY_ALIAS

        fun create(context: android.content.Context): BackupEngine {
            val app = context.applicationContext
            val prefsDir = File(app.applicationInfo.dataDir, "shared_prefs")
            return BackupEngine(
                filesDir = app.filesDir,
                sharedPrefsDir = prefsDir,
                cipherFor = PlainData::cipher,
                appVersionName = com.shlok.ezer.platform.AppInfo.of(app).versionName,
                appVersionCode = com.shlok.ezer.platform.AppInfo.of(app).versionCode.toLong(),
                readAppLanguage = { com.shlok.ezer.i18n.AppLanguage.tag(app) },
                applyAppLanguage = { tag -> com.shlok.ezer.i18n.AppLanguage.restoreTag(app, tag) },
                beforeExport = { MiniAppsAccess.of(app).beforeBackup() },
                beforeReplace = {
                    com.shlok.ezer.settings.ApprovalPrefs.get(app).forgetConsent()
                    MiniAppsAccess.of(app).beforeRestore()
                },
                reloadPrefs = { names ->
                    @Suppress("DEPRECATION")
                    names.forEach { app.getSharedPreferences(it, android.content.Context.MODE_MULTI_PROCESS) }
                },
                afterImport = {
                    MiniAppsAccess.of(app).afterRestore()
                    com.shlok.ezer.task.TriggerRuntime.rearm(app)
                },
                onRestored = { manifest -> BackupRestoreGate.markRestored(manifest) },
                onHookError = { EzerLog.w("BackupEngine", "mini app checkpoint before export failed", it) },
            )
        }
    }

    private fun hasChatsOrProviders(): Boolean {
        val conversations = File(filesDir, "conversations")
        if (conversations.isDirectory && conversations.listFiles()?.isNotEmpty() == true) return true
        return File(filesDir, "settings/providers.json").isFile
    }

    /**
     * Write a backup ZIP to the stream [openOutput] makes and return its manifest. [openOutput] runs
     * only after every file has been read and the size checked, so an export refused as too large
     * never opens (and never truncates) the destination the user picked in the file picker.
     *
     * The ZIP holds the decrypted plaintext of every file; callers must not upload or log it. A file
     * that cannot be decrypted fails the whole export, except provider keys (see
     * [BackupManifest.skippedProviderKeys]).
     */
    fun export(openOutput: () -> OutputStream): BackupManifest {
        runCatching(beforeExport).onFailure(onHookError)
        val entries = mutableListOf<BackupEntryInfo>()
        val decryptedPrefs = mutableMapOf<String, Map<String, String>>()
        val skippedProviderKeys = mutableListOf<String>()
        val skippedPrefs = mutableMapOf<String, List<String>>()
        val payloads = mutableListOf<Pair<String, ByteArray>>()
        var totalBytes = 0L
        fun charge(bytes: Long, label: String) {
            totalBytes += bytes
            if (totalBytes > MAX_BACKUP_BYTES) throw BackupTooLargeException(MAX_BACKUP_BYTES, label)
        }
        fun refuseOversize(file: File, label: String) {
            if (totalBytes + file.length() > MAX_BACKUP_BYTES) throw BackupTooLargeException(MAX_BACKUP_BYTES, label)
        }

        collectFiles().forEach { (zipPath, file) ->
            val rel = zipPath.removePrefix("files/")
            val alias = if (ProjectEnvStore.isEnvironmentFile(rel)) ProjectEnvStore.KEY_ALIAS else ENCRYPTED_FILES[rel]
            refuseOversize(file, zipPath)
            val bytes = try {
                file.readBytes()
            } catch (e: Exception) {
                throw BackupException("Could not read ${file.name}: ${e.message}")
            }
            when {
                rel == PROVIDER_KEYS_PATH -> {
                    val (plain, skipped) = decryptProviderKeys(bytes)
                    skippedProviderKeys += skipped
                    payloads += zipPath to plain
                    charge(plain.size.toLong(), zipPath)
                    entries += BackupEntryInfo(zipPath, encrypted = true, alias = PROVIDER_KEYS_ALIAS)
                }
                alias != null -> {
                    val plain = try {
                        cipherFor(alias).decrypt(bytes)
                    } catch (_: Exception) {
                        throw BackupException("Could not decrypt $rel: the backup cannot be completed")
                    }
                    payloads += zipPath to plain
                    charge(plain.size.toLong(), zipPath)
                    entries += BackupEntryInfo(zipPath, encrypted = true, alias = alias)
                }
                else -> {
                    payloads += zipPath to bytes
                    charge(bytes.size.toLong(), zipPath)
                    entries += BackupEntryInfo(zipPath, encrypted = false)
                }
            }
        }

        sharedPrefsDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".xml") }
            ?.sortedBy { it.name }
            ?.forEach { file ->
                val zipPath = "shared_prefs/${file.name}"
                refuseOversize(file, zipPath)
                val bytes = try {
                    file.readBytes()
                } catch (e: Exception) {
                    throw BackupException("Could not read ${file.name}: ${e.message}")
                }
                val (plain, transformed, skipped) = BackupPrefs.transformForExport(bytes, file.name, cipherFor)
                if (transformed.isNotEmpty()) decryptedPrefs[file.name] = transformed
                if (skipped.isNotEmpty()) skippedPrefs[file.name] = skipped
                payloads += zipPath to plain
                charge(plain.size.toLong(), zipPath)
                entries += BackupEntryInfo(zipPath, encrypted = transformed.isNotEmpty())
            }

        val manifest = BackupManifest(
            appVersionName = appVersionName,
            appVersionCode = appVersionCode,
            exportedAtEpochMs = clock(),
            entries = entries,
            decryptedPrefs = decryptedPrefs,
            skippedProviderKeys = skippedProviderKeys,
            skippedPrefs = skippedPrefs,
            excluded = excludedDirs.map { "$it/ (large, not included)" } +
                listOf("noBackupFilesDir/adb/ (wireless-debugging key, must re-pair)"),
            appLanguageTag = readAppLanguage(),
        )
        ZipOutputStream(openOutput()).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST_PATH))
            zip.write(json.encodeToString(manifest).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            payloads.forEach { (path, bytes) ->
                zip.putNextEntry(ZipEntry(path))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return manifest
    }

    
    private fun prefsFileNames(): Set<String> =
        sharedPrefsDir.listFiles()?.filter { it.isFile && it.name.endsWith(".xml") }
            ?.mapTo(mutableSetOf()) { it.name.removeSuffix(".xml") }.orEmpty()

    /**
     * Restore a backup. Validates the whole ZIP (manifest, version, entry list, paths) before
     * writing anything. When [replace] is false, refuses if the install has chats or providers,
     * or if an incoming file would overwrite a local one with different content (preferences
     * compared by value).
     * Returns the manifest of the restored backup, after [onRestored] has reported it.
     */
    fun import(input: InputStream, replace: Boolean): BackupManifest =
        import(input, if (replace) BackupImportMode.REPLACE_ALL else BackupImportMode.UNCONFIRMED)

    internal fun import(input: InputStream, mode: BackupImportMode): BackupManifest {
        val (manifest, payloads) = readBackup(input)
        val byPath = payloads.toMap()
        // Validate all destination paths before staging, and snapshot obsolete files
        // before temporary imports appear in the tree. Excluded data stays outside
        // the replacement scope, just as it is outside the export scope.
        val targets = manifest.entries.associate { it.path to targetFile(it.path) }
        if (mode != BackupImportMode.REPLACE_ALL && hasChatsOrProviders()) {
            throw BackupReplaceRequiredException(BackupImportMode.REPLACE_ALL)
        }
        if (mode == BackupImportMode.UNCONFIRMED && overwritesLocal(manifest, byPath, targets)) {
            throw BackupReplaceRequiredException(BackupImportMode.OVERWRITE_MATCHING)
        }
        val prefsBefore = prefsFileNames()
        val obsolete = if (mode == BackupImportMode.REPLACE_ALL) {
            val retained = targets.values.toSet()
            val prefs = sharedPrefsDir.listFiles()?.filter { it.isFile && it.name.endsWith(".xml") }.orEmpty()
            (collectFiles().map { it.second } + prefs).filter { it.canonicalFile !in retained }
        } else emptyList()
        // Stage every entry before replacing anything: a corrupt payload or a full
        // disk then fails with the install's existing data untouched.
        val staged = mutableListOf<Pair<File, File>>()
        var released = false
        try {
            try {
                manifest.entries.forEach { info ->
                    val bytes = byPath[info.path]
                        ?: throw BackupException("Backup is missing ${info.path}")
                    val target = targets.getValue(info.path)
                    val out: ByteArray = when {
                        info.path.removePrefix("files/") == PROVIDER_KEYS_PATH -> {
                            val alias = info.alias ?: PROVIDER_KEYS_ALIAS
                            encryptProviderKeys(bytes, alias)
                        }
                        // Prefs files go before the generic encrypted branch: their entries carry
                        // no single alias (each decrypted key has its own, in manifest.decryptedPrefs).
                        info.path.startsWith("shared_prefs/") -> {
                            val fileName = info.path.removePrefix("shared_prefs/")
                            val aliases = manifest.decryptedPrefs[fileName].orEmpty()
                            if (aliases.isEmpty()) bytes
                            else BackupPrefs.transformForImport(bytes, fileName, aliases, cipherFor)
                        }
                        info.encrypted -> {
                            val alias = info.alias
                                ?: throw BackupException("Backup entry ${info.path} has no KeyStore alias")
                            try {
                                cipherFor(alias).encrypt(bytes)
                            } catch (e: Exception) {
                                throw BackupException("Could not encrypt ${info.path}: ${e.message}")
                            }
                        }
                        else -> bytes
                    }
                    target.parentFile?.mkdirs()
                    val tmp = File(target.parentFile, "${target.name}.import-tmp")
                    staged += tmp to target
                    tmp.writeBytes(out)
                }
                released = true
                beforeReplace()
                staged.forEach { (tmp, target) ->
                    if (target.exists() && !target.delete()) {
                        throw BackupException("Could not replace ${target.name}")
                    }
                    if (!tmp.renameTo(target)) throw BackupException("Could not write ${target.name}")
                }
                // Do not delete old-only data if validation, encryption or staging fails.
                obsolete.forEach { old ->
                    if (old.exists() && !old.delete()) throw BackupException("Could not remove ${old.name}")
                }
            } catch (e: Exception) {
                staged.forEach { (tmp, _) -> tmp.delete() }
                if (e is BackupException) throw e
                throw BackupException("Import failed: ${e.message}")
            }
            if (manifest.appLanguageTag != null) applyAppLanguage(manifest.appLanguageTag)
        } finally {
            if (released) {
                runCatching { reloadPrefs(prefsBefore + prefsFileNames()) }
                runCatching(afterImport)
            }
        }
        onRestored(manifest)
        return manifest
    }

    
    private fun overwritesLocal(
        manifest: BackupManifest,
        payloads: Map<String, ByteArray>,
        targets: Map<String, File>,
    ): Boolean = manifest.entries.any { info ->
        val target = targets.getValue(info.path)
        val incoming = payloads.getValue(info.path)
        when {
            !target.isFile -> false
            info.path.startsWith("shared_prefs/") -> BackupPrefs.wouldOverwrite(
                target,
                incoming,
                manifest.decryptedPrefs[info.path.removePrefix("shared_prefs/")].orEmpty().keys,
            )
            else -> runCatching {
                val local = target.readBytes()
                when {
                    info.path.removePrefix("files/") == PROVIDER_KEYS_PATH -> decryptProviderKeys(local).first
                    info.encrypted -> cipherFor(info.alias!!).decrypt(local)
                    else -> local
                }
            }.getOrNull()?.contentEquals(incoming) != true
        }
    }

    /** Files to include, as (ZIP path, file), in deterministic order. */
    private fun collectFiles(): List<Pair<String, File>> {
        if (!filesDir.isDirectory) return emptyList()
        return filesDir.walkTopDown()
            .onEnter { dir -> dir == filesDir || !excluded(dir) }
            .filter { it.isFile && !it.name.endsWith(".tmp") }
            .map { file -> "files/${file.relativeTo(filesDir).invariantSeparatorsPath}" to file }
            .sortedBy { it.first }
            .toList()
    }

    private fun targetFile(zipPath: String): File {
        val root = when {
            zipPath.startsWith("files/") -> filesDir
            zipPath.startsWith("shared_prefs/") -> sharedPrefsDir
            else -> throw BackupException("Backup entry has an unexpected path: $zipPath")
        }
        val rel = zipPath.substringAfter('/')
        val target = File(root, rel)
        val canonicalRoot = root.canonicalFile
        val canonicalTarget = target.canonicalFile
        if (!canonicalTarget.path.startsWith(canonicalRoot.path + File.separator)) {
            throw BackupException("Backup entry escapes its directory: $zipPath")
        }
        return canonicalTarget
    }

    private fun writeAtomically(file: File, bytes: ByteArray) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        try {
            check(AtomicFiles.write(file, bytes, durable = false, move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.DeleteAndRetry, temp = tmp)) { "cannot write ${file.name}" }
        } catch (e: Exception) {
            tmp.delete()
            throw BackupException("Could not write ${file.name}: ${e.message}")
        }
    }

    /** provider-keys.json: JSON map providerId -> base64(ciphertext). Returns plaintext JSON + skipped ids. */
    private fun decryptProviderKeys(bytes: ByteArray): Pair<ByteArray, List<String>> {
        val root = try {
            json.decodeFromString<JsonObject>(String(bytes, Charsets.UTF_8))
        } catch (e: Exception) {
            throw BackupException("provider-keys.json is not valid JSON: ${e.message}")
        }
        val cipher = cipherFor(PROVIDER_KEYS_ALIAS)
        val skipped = mutableListOf<String>()
        val plain = buildJsonObject {
            root.entries.forEach { (id, value) ->
                val decrypted = runCatching {
                    String(cipher.decrypt(Base64.getDecoder().decode(value.jsonPrimitive.content)), Charsets.UTF_8)
                }.getOrNull()
                if (decrypted == null) skipped += id else put(id, decrypted)
            }
        }
        return json.encodeToString(plain).toByteArray(Charsets.UTF_8) to skipped
    }

    /** Re-encrypt a plaintext provider-keys.json (as written by [decryptProviderKeys]) for this install. */
    private fun encryptProviderKeys(bytes: ByteArray, alias: String): ByteArray {
        val root = try {
            json.decodeFromString<JsonObject>(String(bytes, Charsets.UTF_8))
        } catch (e: Exception) {
            throw BackupException("provider-keys.json in the backup is not valid JSON: ${e.message}")
        }
        val cipher = cipherFor(alias)
        val encrypted = buildJsonObject {
            root.entries.forEach { (id, value) ->
                val plain = value.jsonPrimitive.content.toByteArray(Charsets.UTF_8)
                put(id, Base64.getEncoder().encodeToString(cipher.encrypt(plain)))
            }
        }
        return json.encodeToString(encrypted).toByteArray(Charsets.UTF_8)
    }

    /** Read a whole backup into memory within [MAX_BACKUP_BYTES] and validate it. Returns (manifest, payloads). */
    private fun readBackup(input: InputStream): Pair<BackupManifest, List<Pair<String, ByteArray>>> {
        val payloads = mutableListOf<Pair<String, ByteArray>>()
        var total = 0L
        var manifestBytes: ByteArray? = null
        try {
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    if (name.isBlank() || name.contains("..") || name.contains('\\') || name.startsWith("/") || name.endsWith("/")) {
                        throw BackupException("Backup has an unsafe entry name: $name")
                    }
                    val bytes = readLimited(zip, MAX_BACKUP_BYTES - total, name)
                    total += bytes.size
                    if (name == MANIFEST_PATH) manifestBytes = bytes else payloads += name to bytes
                    zip.closeEntry()
                }
            }
        } catch (e: BackupException) {
            throw e
        } catch (e: Exception) {
            throw BackupException("Could not read the backup file: ${e.message}")
        }
        val manifest = try {
            json.decodeFromString<BackupManifest>(String(manifestBytes ?: throw BackupException("Backup has no manifest.json"), Charsets.UTF_8))
        } catch (e: BackupException) {
            throw e
        } catch (e: Exception) {
            throw BackupException("Backup manifest is not valid: ${e.message}")
        }
        if (manifest.formatVersion != BackupManifest.CURRENT_FORMAT_VERSION) {
            throw BackupException(
                "This backup is format version ${manifest.formatVersion}, this build only understands version ${BackupManifest.CURRENT_FORMAT_VERSION}",
            )
        }
        if (appVersionCode > 0 && manifest.appVersionCode > appVersionCode) {
            throw BackupFromNewerAppException(manifest.appVersionCode, appVersionCode)
        }
        if (manifest.entries.any { it.path == MANIFEST_PATH }) {
            throw BackupException("Backup manifest lists manifest.json as data")
        }
        val seen = mutableSetOf<String>()
        manifest.entries.forEach { info ->
            if (!seen.add(info.path)) throw BackupException("Backup lists ${info.path} twice")
            if (!info.path.startsWith("files/") && !info.path.startsWith("shared_prefs/")) {
                throw BackupException("Backup entry has an unexpected path: ${info.path}")
            }
            if (info.encrypted && info.alias == null && !info.path.startsWith("shared_prefs/")) {
                throw BackupException("Backup entry ${info.path} is marked encrypted but has no KeyStore alias")
            }
        }
        val payloadPaths = payloads.map { it.first }.toSet()
        val manifestPaths = manifest.entries.map { it.path }.toSet()
        if (payloadPaths != manifestPaths) {
            val missing = (manifestPaths - payloadPaths).firstOrNull()
            val extra = (payloadPaths - manifestPaths).firstOrNull()
            throw BackupException(
                "Backup file list does not match its manifest" +
                    (missing?.let { ": missing $it" } ?: extra?.let { ": unexpected $it" } ?: ""),
            )
        }
        payloads.forEach { (path, bytes) ->
            if (path.startsWith("shared_prefs/")) BackupPrefs.validateXml(bytes)
        }
        return manifest to payloads
    }

    /** Read one ZIP entry incrementally, failing as soon as uncompressed bytes exceed [remaining]. */
    private fun readLimited(input: InputStream, remaining: Long, entryName: String): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var read = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            read += n
            if (read > remaining) throw BackupTooLargeException(MAX_BACKUP_BYTES, entryName)
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}
