package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.MiniAppJson
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.PackageContent
import com.shlok.ezer.core.miniapp.PackageException
import com.shlok.ezer.core.miniapp.PackageMeta
import com.shlok.ezer.core.miniapp.PackageProblem
import com.shlok.ezer.core.miniapp.SqlDb
import com.shlok.ezer.core.miniapp.SqlOpener
import com.shlok.ezer.core.miniapp.parseManifest
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** A mini app as one file, to send to someone. What comes in is not trusted: every name and size is checked. */
object MiniAppPackage {
    const val MAX_BYTES: Long = 5L * 1024 * 1024
    const val MAX_FILES: Int = 200
    const val FORMAT: Int = 1
    private const val MANIFEST = "app.json"
    private const val META = "meta.json"
    private const val ICON = "icon.png"
    private const val DATA = "data.db"
    private val FOLDERS = listOf("ui", "scripts")
    private val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** The same content gives the same bytes. */
    fun export(content: PackageContent): ByteArray {
        for (path in content.files.keys) issue(path)?.let { throw IllegalArgumentException("bad file path \"$path\": $it") }
        require(content.meta.withData == (content.data != null)) { "meta.withData must match whether data is given" }
        val entries = LinkedHashMap<String, ByteArray>()
        entries[MANIFEST] = MiniAppJson.encodeToString(MiniAppManifest.serializer(), content.manifest).toByteArray()
        entries[META] = JSON.encodeToString(PackageMeta.serializer(), content.meta).toByteArray()
        entries += content.files.toList().sortedWith(compareBy({ it.first != ICON }, { it.first }))
        content.data?.let { entries[DATA] = it }
        // A zip has the time of day of the phone in it, so this one is the same everywhere.
        val sameTime = LocalDateTime.of(2000, 1, 1, 0, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name).apply { time = sameTime })
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    fun read(bytes: ByteArray): Result<PackageContent> = try {
        Result.success(content(unpacked(bytes)))
    } catch (e: PackageException) {
        Result.failure(e)
    } catch (e: Exception) {
        Result.failure(PackageException("not a valid package: ${e.message ?: e.javaClass.simpleName}"))
    }

    private fun fail(message: String, problem: PackageProblem = PackageProblem.Invalid): Nothing = throw PackageException(message, problem)

    private fun unpacked(bytes: ByteArray): MutableMap<String, ByteArray> {
        if (bytes.size > MAX_BYTES) fail("package is larger than 5 MB", PackageProblem.TooLarge)
        val files = LinkedHashMap<String, ByteArray>()
        val names = HashSet<String>()
        var left = MAX_BYTES
        ZipInputStream(bytes.inputStream()).use { zip ->
            for (entry in generateSequence { zip.nextEntry }) {
                val name = entry.name
                if (names.size == MAX_FILES) fail("package has more than $MAX_FILES entries")
                if (!names.add(name)) fail("duplicate entry \"$name\"")
                val issue = if (entry.isDirectory) folderIssue(name.removeSuffix("/")) else if (name == MANIFEST || name == META || name == DATA) null else issue(name)
                if (issue != null) fail("bad entry \"$name\": $issue")
                // What the zip says about its sizes may be a lie, so only what really comes out counts.
                val content = zip.readUpTo(left.toInt() + 1)
                if (entry.isDirectory) { if (content.isNotEmpty()) fail("directory entry \"$name\" has data"); continue }
                if (content.size > left) fail("package unpacks to more than 5 MB", PackageProblem.TooLarge)
                left -= content.size
                files[name] = content
            }
        }
        return files
    }

    /** `InputStream.readNBytes` is missing before Android 13. */
    private fun InputStream.readUpTo(max: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val part = ByteArray(8 * 1024)
        while (out.size() < max) {
            val n = read(part, 0, minOf(part.size, max - out.size()))
            if (n < 0) break
            out.write(part, 0, n)
        }
        return out.toByteArray()
    }

    private fun content(files: MutableMap<String, ByteArray>): PackageContent {
        val manifest = files.remove(MANIFEST) ?: fail("missing $MANIFEST")
        val about = files.remove(META) ?: fail("missing $META")
        val m = parseManifest(manifest.decodeToString()).getOrElse { fail("$MANIFEST is not a valid manifest: ${it.message}") }
        val meta = meta(about.decodeToString())
        val data = files.remove(DATA)
        if (meta.withData && data == null) fail("$META says withData but $DATA is missing")
        if (!meta.withData && data != null) fail("$DATA is present but $META says withData is false")
        return PackageContent(m, files, meta, data)
    }

    /** The format comes first: a newer one may have anything else in it. */
    private fun meta(text: String): PackageMeta {
        val json = runCatching { JSON.parseToJsonElement(text).jsonObject }.getOrElse { fail("$META is not a JSON object") }
        val format = json["format"]?.let { runCatching { it.jsonPrimitive.int }.getOrElse { fail("$META format is not a number") } } ?: FORMAT
        if (format < 1) fail("$META format $format is not valid")
        if (format > FORMAT) fail("package format $format is newer than this version of Ezer supports ($FORMAT); update Ezer to import it", PackageProblem.NewerFormat)
        return runCatching { JSON.decodeFromJsonElement(PackageMeta.serializer(), json) }.getOrElse { fail("$META is invalid: ${it.message}") }
    }

    private fun issue(path: String): String? = if (path == ICON) null else MiniAppStore.pathIssue(path)
        ?: "only app.json, meta.json, icon.png, data.db, ui/ and scripts/ are allowed".takeUnless { inFolder(path) }

    private fun folderIssue(path: String): String? = if (path in FOLDERS) null else MiniAppStore.pathIssue(path) ?: "only ui/ and scripts/ directories are allowed".takeUnless { inFolder(path) }

    private fun inFolder(path: String) = FOLDERS.any { path.startsWith("$it/") }

    /** Which apps send notifications is about the phone of the one who made it. */
    fun stripBindings(m: MiniAppManifest): MiniAppManifest = m.copy(feeds = m.feeds.map { feed -> feed.copy(on = feed.on.copy(notification = feed.on.notification?.copy(apps = emptyList()))) })

    /** A copy of the data for someone else, without its history and without where each row came from. */
    fun exportData(db: SqlDb, target: File, opener: SqlOpener) {
        db.checkpoint()
        db.vacuumInto(target)
        opener.open(target, false).use { copy ->
            copy.tx {
                copy.exec("DROP TABLE IF EXISTS ${SchemaSql.LOG_TABLE}")
                for (table in tablesOfApp(copy)) if ("_source" in copy.columnTypes(table)) copy.exec("UPDATE ${SchemaSql.quote(table)} SET _source = 'import'")
                copy.exec("DELETE FROM ${SchemaSql.META_TABLE} WHERE key LIKE 'undone:%' OR key = 'batch_high' OR key LIKE 'dropped-table:%'")
            }
            // Deleted text is still in the file until it is written anew.
            copy.exec("VACUUM")
            copy.checkpoint()
        }
    }

    internal fun tablesOfApp(db: SqlDb): List<String> =
        db.query("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name").rows.map { it.single() as String }.filterNot { it.startsWith("_ezer_") || it.startsWith("sqlite_") }
}
