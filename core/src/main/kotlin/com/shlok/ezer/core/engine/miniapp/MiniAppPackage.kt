package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.MiniAppJson
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.PackageContent
import com.shlok.ezer.core.miniapp.PackageException
import com.shlok.ezer.core.miniapp.PackageMeta
import com.shlok.ezer.core.miniapp.PackageProblem
import com.shlok.ezer.core.miniapp.SqlDb
import com.shlok.ezer.core.miniapp.SqlOpener
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Exports and reads validated .ezerapp zip packages. */
object MiniAppPackage {
    const val MAX_BYTES = 5L * 1024 * 1024
    const val MAX_FILES = 200
    const val FORMAT = 1
    private const val FIXED_TIME_MS = 946_684_800_000L // 2000-01-01T00:00:00Z
    private val ALLOWED_TOP = setOf("app.json", "meta.json", "icon.png", "data.db")
    private val metaJson = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    fun export(content: PackageContent): ByteArray {
        val withData = content.data != null
        val meta = content.meta.copy(format = FORMAT, withData = withData)
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            writeEntry(zip, "app.json", MiniAppJson.encodeToString(MiniAppManifest.serializer(), content.manifest).toByteArray(Charsets.UTF_8))
            writeEntry(zip, "meta.json", metaJson.encodeToString(PackageMeta.serializer(), meta).toByteArray(Charsets.UTF_8))
            content.files.toSortedMap().forEach { (path, bytes) ->
                if (path == "app.json" || path == "meta.json" || path == "data.db") return@forEach
                validateEntryPath(path)
                writeEntry(zip, path, bytes)
            }
            content.data?.let { writeEntry(zip, "data.db", it) }
        }
        val bytes = out.toByteArray()
        if (bytes.size > MAX_BYTES) {
            throw PackageException("package exceeds 5 MB", PackageProblem.TooLarge)
        }
        return bytes
    }

    fun read(bytes: ByteArray): Result<PackageContent> = runCatching {
        if (bytes.isEmpty()) throw PackageException("package is empty", PackageProblem.Empty)
        if (bytes.size > MAX_BYTES) throw PackageException("package exceeds 5 MB", PackageProblem.TooLarge)

        val entries = LinkedHashMap<String, ByteArray>()
        var totalUnpacked = 0L
        var entryCount = 0

        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name.replace('\\', '/')
                    if (entry.isDirectory) {
                        val payload = readLimited(zip, MAX_BYTES - totalUnpacked)
                        if (payload.isNotEmpty()) {
                            throw PackageException("directory entry has payload: $name", PackageProblem.Invalid)
                        }
                        zip.closeEntry()
                        continue
                    }
                    entryCount++
                    if (entryCount > MAX_FILES) {
                        throw PackageException("package has more than $MAX_FILES entries", PackageProblem.TooLarge)
                    }
                    validateEntryPath(name)
                    if (name in entries) {
                        throw PackageException("duplicate entry: $name", PackageProblem.Invalid)
                    }
                    val data = readLimited(zip, MAX_BYTES - totalUnpacked)
                    totalUnpacked += data.size
                    if (totalUnpacked > MAX_BYTES) {
                        throw PackageException("unpacked package exceeds 5 MB", PackageProblem.TooLarge)
                    }
                    entries[name] = data
                    zip.closeEntry()
                }
            }
        } catch (e: PackageException) {
            throw e
        } catch (e: Exception) {
            throw PackageException("cannot read zip: ${e.message}", PackageProblem.Invalid)
        }

        if (entries.isEmpty()) throw PackageException("package is empty", PackageProblem.Empty)
        val appBytes = entries.remove("app.json")
            ?: throw PackageException("missing app.json", PackageProblem.Invalid)
        val metaBytes = entries.remove("meta.json")
            ?: throw PackageException("missing meta.json", PackageProblem.Invalid)
        val dataBytes = entries.remove("data.db")

        val meta = runCatching { metaJson.decodeFromString(PackageMeta.serializer(), metaBytes.toString(Charsets.UTF_8)) }
            .getOrElse { throw PackageException("invalid meta.json: ${it.message}", PackageProblem.Invalid) }
        if (meta.format > FORMAT) {
            throw PackageException("package format ${meta.format} is newer than $FORMAT", PackageProblem.NewerFormat)
        }
        if (meta.withData && dataBytes == null) {
            throw PackageException("meta.withData is true but data.db is missing", PackageProblem.Invalid)
        }
        if (!meta.withData && dataBytes != null) {
            throw PackageException("data.db present but meta.withData is false", PackageProblem.Invalid)
        }

        val manifest = parseManifest(appBytes.toString(Charsets.UTF_8))
            .getOrElse { throw PackageException("invalid app.json: ${it.message}", PackageProblem.Invalid) }
        PackageContent(manifest, entries, meta, dataBytes)
    }

    fun stripBindings(m: MiniAppManifest): MiniAppManifest = m.copy(
        feeds = m.feeds.map { feed ->
            val notice = feed.on.notification
            if (notice == null) feed
            else feed.copy(on = feed.on.copy(notification = notice.copy(apps = emptyList())))
        },
    )

    fun exportData(db: SqlDb, target: File, opener: SqlOpener) {
        target.parentFile?.mkdirs()
        if (target.exists()) target.delete()
        db.checkpoint()
        db.vacuumInto(target)
        opener.open(target, false).use { copy ->
            copy.exec("DROP TABLE IF EXISTS ${SchemaSql.LOG_TABLE}")
            val tables = copy.query("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND name NOT LIKE '_ezer_%'")
                .rows.mapNotNull { it.firstOrNull()?.toString() }
            tables.forEach { t ->
                copy.exec("UPDATE ${SchemaSql.quote(t)} SET \"_source\" = 'import'")
            }
            copy.exec("DELETE FROM ${SchemaSql.META_TABLE} WHERE key LIKE 'undone:%' OR key = 'batch_high' OR key LIKE 'dropped-table:%'")
            copy.exec("VACUUM")
            copy.checkpoint()
        }
    }

    private fun writeEntry(zip: ZipOutputStream, name: String, bytes: ByteArray) {
        val entry = ZipEntry(name).apply { time = FIXED_TIME_MS }
        zip.putNextEntry(entry)
        zip.write(bytes)
        zip.closeEntry()
    }

    private fun validateEntryPath(name: String) {
        val issue = MiniAppStore.pathIssue(name)
        if (issue != null) throw PackageException("$name: $issue", PackageProblem.NotAllowed)
        val allowed = name in ALLOWED_TOP || name.startsWith("ui/") || name.startsWith("scripts/")
        if (!allowed) throw PackageException("disallowed entry path: $name", PackageProblem.NotAllowed)
    }

    private fun readLimited(zip: ZipInputStream, remaining: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0L
        while (true) {
            val n = zip.read(buf)
            if (n <= 0) break
            total += n
            if (total > remaining) {
                throw PackageException("unpacked package exceeds 5 MB", PackageProblem.TooLarge)
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}
