package com.shlok.ezer.export

import android.content.Context
import android.net.Uri
import com.shlok.ezer.core.export.DirectoryExportSink
import com.shlok.ezer.core.export.ExportAssetReader
import com.shlok.ezer.core.export.ExportBlock
import com.shlok.ezer.core.export.ExportContent
import com.shlok.ezer.core.export.ExportDocument
import com.shlok.ezer.core.export.ExportDocumentBuilder
import com.shlok.ezer.core.export.ExportManifest
import com.shlok.ezer.core.export.ExportNames
import com.shlok.ezer.core.export.ExportPackage
import com.shlok.ezer.core.export.ExportPhase
import com.shlok.ezer.core.export.ExportProgress
import com.shlok.ezer.core.export.ExportBackend
import com.shlok.ezer.core.export.ExportSelection
import com.shlok.ezer.core.export.ExportSource
import com.shlok.ezer.core.export.ExportWarning
import com.shlok.ezer.core.export.ManifestContent
import com.shlok.ezer.core.export.ManifestConversation
import com.shlok.ezer.core.export.ManifestCounts
import com.shlok.ezer.core.export.ManifestEntry
import com.shlok.ezer.core.export.ManifestSelection
import com.shlok.ezer.core.export.ManifestWarning
import com.shlok.ezer.core.export.json.JsonExportBackend
import com.shlok.ezer.core.export.markdown.MarkdownExportBackend
import com.shlok.ezer.export.html.HtmlExportBackend
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipOutputStream

data class ExportOutcome(
    val warnings: List<ExportWarning>,
    val entryCount: Int,
    val bytes: Long,
)

/** One chat of [ExportRuntime.exportAll]. [open] reads it when its turn comes, not all of them at once. */
class ChatToExport(val id: String, val title: String, val updatedAt: Long, val open: suspend () -> Pair<ExportSource, ExportAssetReader>)

data class AllExported(val chats: Int, val skipped: Int)

class NoRoom : IOException("no room left on the phone")

class ExportRuntime(private val context: Context) {
    private val processor = ExportProcessor(
        labels = ExportLabelsUi.of(context),
        appVersion = com.shlok.ezer.platform.AppInfo.of(context).versionName,
        language = Locale.getDefault().language,
        cacheDir = context.cacheDir,
    )

    suspend fun export(
        source: ConversationExportSource,
        title: String,
        selection: ExportSelection,
        content: ExportContent,
        formatId: String,
        destination: Uri,
        bundle: Boolean,
        onProgress: (ExportProgress) -> Unit,
    ): ExportOutcome = processor.export(
        source = source,
        assets = source,
        title = title,
        selection = selection,
        content = content,
        formatId = formatId,
        bundle = bundle,
        onProgress = onProgress,
    ) { file, bytes ->
        onProgress(ExportProgress(ExportPhase.Delivering, 0, 0, bytes))
        copyToDestination(file, destination) { done ->
            onProgress(ExportProgress(ExportPhase.Delivering, 0, 0, done))
        }
    }

    /** Writes straight into [destination], so a phone with little space needs room for one chat at a time only. */
    suspend fun exportAll(chats: List<ChatToExport>, formatId: String, destination: Uri, onProgress: (Int) -> Unit): AllExported =
        withContext(Dispatchers.IO) {
            val output = context.contentResolver.openOutputStream(destination, "wt") ?: throw IOException("cannot open destination")
            output.use { processor.exportAll(chats, formatId, it, onProgress) }
        }

    suspend fun preview(
        source: ConversationExportSource,
        title: String,
        selection: ExportSelection,
        content: ExportContent,
        formatId: String,
        onProgress: (ExportProgress) -> Unit,
    ): ExportPreview = processor.preview(source, source, title, selection, content, formatId, onProgress)

    private suspend fun copyToDestination(file: File, destination: Uri, progress: (Long) -> Unit) {
        currentCoroutineContext().ensureActive()
        val output = context.contentResolver.openOutputStream(destination, "wt") ?: throw IOException("cannot open destination")
        output.use { out -> file.inputStream().use { input -> copy(input, out, progress) } }
    }

    private suspend fun copy(input: InputStream, output: OutputStream, progress: (Long) -> Unit) {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            output.write(buffer, 0, count)
            total += count
            progress(total)
        }
    }
}

internal class ExportProcessor(
    private val labels: com.shlok.ezer.core.export.ExportLabels,
    private val appVersion: String,
    private val language: String,
    private val cacheDir: File,
    
    private val backends: Map<String, ExportBackend> = defaultBackends(labels),
) {
    suspend fun export(
        source: ExportSource,
        assets: ExportAssetReader,
        title: String,
        selection: ExportSelection,
        content: ExportContent,
        formatId: String,
        bundle: Boolean,
        onProgress: (ExportProgress) -> Unit = {},
        deliver: suspend (File, Long) -> Unit,
    ): ExportOutcome = withContext(Dispatchers.IO) {
        val backend = backends[formatId] ?: throw IOException("unknown format: $formatId")
        val staging = File(cacheDir, "exports/staging/${UUID.randomUUID()}")
        val temp = File(cacheDir, "exports/${UUID.randomUUID()}.${backend.extension}")
        try {
            val staged = stage(source, assets, title, selection, content, formatId, staging, true, onProgress)
            val entries = ExportPackage.contentEntries(staging)
            val bytes = if (bundle) {
                val manifest = manifest(staged.document, selection, content, entries, staged.warnings)
                ExportPackage.writeManifest(staging, manifest)
                ExportPackage.zip(staging, temp)
                temp.length()
            } else {
                if (staged.document.assets.isNotEmpty()) throw IOException("assets require a ZIP destination")
                if (!ExportPackage.copySingle(staging, temp)) throw IOException("nothing to export")
                temp.length()
            }
            deliver(temp, bytes)
            ExportOutcome(staged.warnings, entries.size, bytes)
        } finally {
            staging.deleteRecursively()
            temp.delete()
        }
    }

    /**
     * One ZIP with a folder for each chat. A chat that cannot be read is left out and counted, it does not end the others. An [output]
     * that cannot be written, or a full phone, ends it.
     */
    suspend fun exportAll(chats: List<ChatToExport>, formatId: String, output: OutputStream, onProgress: (Int) -> Unit = {}): AllExported =
        withContext(Dispatchers.IO) {
            if (formatId !in backends) throw IOException("unknown format: $formatId")
            val used = mutableSetOf<String>()
            var skipped = 0
            ZipOutputStream(BufferedOutputStream(output)).use { zip ->
                chats.forEachIndexed { index, chat ->
                    currentCoroutineContext().ensureActive()
                    onProgress(index)
                    val staging = File(cacheDir, "exports/staging/${UUID.randomUUID()}")
                    try {
                        val staged = try {
                            staging.mkdirs()
                            if (staging.usableSpace < ROOM_LEFT) throw NoRoom()
                            val source = chat.open()
                            stage(source.first, source.second, chat.title, ExportSelection(chat.id), ExportContent(includeTimestamps = true), formatId, staging, true) {}
                            true
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: NoRoom) {
                            throw e
                        } catch (e: Exception) {
                            if (staging.usableSpace < ROOM_LEFT) throw NoRoom()
                            false
                        }
                        if (staged) ExportPackage.addTo(zip, staging, folderName(chat, used)) else skipped++
                    } finally {
                        staging.deleteRecursively()
                    }
                }
                onProgress(chats.size)
                // A ZIP without any entry cannot be opened everywhere.
                if (skipped == chats.size) throw IOException("nothing to export")
            }
            AllExported(chats.size - skipped, skipped)
        }

    /** The day in front, so the folders are in order. Two names that differ only in case would be one folder on some computers. */
    private fun folderName(chat: ChatToExport, used: MutableSet<String>): String {
        val name = Instant.ofEpochMilli(chat.updatedAt).atZone(ZoneId.systemDefault()).toLocalDate().toString() + " " +
            ExportNames.folder(com.shlok.ezer.core.export.ExportRedactor.apply(chat.title, com.shlok.ezer.core.export.RedactionLevel.Secrets), "chat")
        var n = 1
        while (true) {
            val candidate = if (n == 1) name else "$name ($n)"
            if (used.add(candidate.lowercase(Locale.ROOT))) return candidate
            n++
        }
    }

    suspend fun preview(
        source: ExportSource,
        assets: ExportAssetReader,
        title: String,
        selection: ExportSelection,
        content: ExportContent,
        formatId: String,
        onProgress: (ExportProgress) -> Unit = {},
    ): ExportPreview {
        val backend = backends[formatId] ?: throw IOException("unknown format: $formatId")
        val staging = File(cacheDir, "exports/preview/${UUID.randomUUID()}")
        var handedOff = false
        try {
            val result = withContext(Dispatchers.IO) {
                val html = formatId == "html"
                val staged = stage(source, assets, title, selection, content, formatId, staging, html, onProgress)
                if (html) {
                    ExportPreview.Html(staging, "document.${backend.extension}", staged.warnings)
                } else {
                    val (text, truncated) = readLimited(File(staging, "document.${backend.extension}"), MAX_PREVIEW_CHARS)
                    staging.deleteRecursively()
                    ExportPreview.Text(formatId, text, staged.warnings, truncated)
                }
            }
            handedOff = true
            return result
        } finally {
            if (!handedOff) staging.deleteRecursively()
        }
    }

    private suspend fun stage(
        source: ExportSource,
        assets: ExportAssetReader,
        title: String,
        selection: ExportSelection,
        content: ExportContent,
        formatId: String,
        staging: File,
        copyAssets: Boolean,
        onProgress: (ExportProgress) -> Unit,
    ): StagedExport {
        onProgress(ExportProgress(ExportPhase.Preparing, 0, 0))
        val built = ExportDocumentBuilder(source, labels, appVersion, language).build(
            conversationId = selection.conversationId,
            title = title,
            selection = selection,
            content = content,
        )
        val warnings = built.warnings.toMutableList()
        if (copyAssets) copyAssets(built, assets, staging, warnings, onProgress)
        val document = built.copy(warnings = warnings.toList())
        backends.getValue(formatId).render(document, assets, DirectoryExportSink(staging), onProgress)
        return StagedExport(document, document.warnings)
    }

    private suspend fun copyAssets(
        document: ExportDocument,
        assets: ExportAssetReader,
        staging: File,
        warnings: MutableList<ExportWarning>,
        onProgress: (ExportProgress) -> Unit,
    ) {
        val sink = DirectoryExportSink(staging)
        var totalAssets = 0L
        document.assets.forEachIndexed { index, asset ->
            currentCoroutineContext().ensureActive()
            onProgress(ExportProgress(ExportPhase.Packaging, index, document.assets.size))
            if (asset.sizeBytes > MAX_ASSET_BYTES) {
                warnings += ExportWarning(ExportWarning.Code.AssetTooLarge, asset.fileName)
                return@forEachIndexed
            }
            val remaining = MAX_TOTAL_ASSETS - totalAssets
            if (remaining <= 0) {
                warnings += ExportWarning(ExportWarning.Code.AssetTotalTooLarge, asset.fileName)
                return@forEachIndexed
            }
            val path = try {
                ExportNames.entryPath("assets/${asset.fileName}")
            } catch (e: IllegalArgumentException) {
                warnings += ExportWarning(ExportWarning.Code.AssetUnreadable, asset.fileName)
                return@forEachIndexed
            }
            val target = File(staging, path)
            try {
                val input = assets.open(asset)
                if (input == null) {
                    warnings += ExportWarning(ExportWarning.Code.AssetMissing, asset.fileName)
                    return@forEachIndexed
                }
                totalAssets += input.use { from ->
                    sink.open(path).use { to -> copyLimited(from, to, minOf(MAX_ASSET_BYTES, remaining)) }
                }
            } catch (e: CancellationException) {
                target.delete()
                throw e
            } catch (e: AssetTooLarge) {
                target.delete()
                warnings += ExportWarning(ExportWarning.Code.AssetTooLarge, asset.fileName)
            } catch (e: Exception) {
                target.delete()
                warnings += ExportWarning(ExportWarning.Code.AssetUnreadable, asset.fileName)
            }
        }
    }

    private suspend fun copyLimited(input: InputStream, output: OutputStream, max: Long): Long {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            if (total + count > max) throw AssetTooLarge()
            output.write(buffer, 0, count)
            total += count
        }
        return total
    }

    private fun readLimited(file: File, max: Int): Pair<String, Boolean> {
        file.reader(Charsets.UTF_8).use { reader ->
            val buffer = CharArray(max)
            var count = 0
            while (count < max) {
                val read = reader.read(buffer, count, max - count)
                if (read < 0) break
                count += read
            }
            return String(buffer, 0, count) to (reader.read() >= 0)
        }
    }

    private fun manifest(
        document: ExportDocument,
        selection: ExportSelection,
        content: ExportContent,
        entries: List<ManifestEntry>,
        warnings: List<ExportWarning>,
    ) = ExportManifest(
        appVersion = appVersion,
        exportedAt = Instant.ofEpochMilli(document.meta.exportedAtMs).toString(),
        conversation = ManifestConversation(document.meta.conversationId, document.meta.title),
        selection = ManifestSelection(
            turns = document.blocks.mapNotNull { it.turnIndex() }.distinct().size,
            blocks = document.blocks.size,
            allSelected = selection.allSelected,
        ),
        content = ManifestContent(
            toolSteps = content.includeToolSteps,
            attachments = content.includeAttachments,
            screens = content.includeScreens,
            timestamps = content.includeTimestamps,
            model = content.includeModel,
            redaction = content.redaction.name.lowercase(),
        ),
        counts = ManifestCounts(
            blocks = document.blocks.size,
            toolSteps = document.blocks.filterIsInstance<ExportBlock.Answer>().sumOf { it.toolSteps.size },
            assets = document.assets.size,
        ),
        entries = entries,
        warnings = warnings.map { ManifestWarning(it.code.wire, it.detail) },
    )

    private fun ExportBlock.turnIndex(): Int? = id.value.drop(1).substringBefore('-').toIntOrNull()

    private data class StagedExport(
        val document: ExportDocument,
        val warnings: List<ExportWarning>,
    )

    private class AssetTooLarge : Exception()

    private companion object {
        const val MAX_ASSET_BYTES = 50L shl 20
        const val MAX_TOTAL_ASSETS = 200L shl 20
        const val ROOM_LEFT = 50L shl 20
        const val MAX_PREVIEW_CHARS = 200_000

        fun defaultBackends(labels: com.shlok.ezer.core.export.ExportLabels): Map<String, ExportBackend> = mapOf(
            "markdown" to MarkdownExportBackend(labels),
            "json" to JsonExportBackend(),
            "html" to HtmlExportBackend(labels),
        )
    }
}
