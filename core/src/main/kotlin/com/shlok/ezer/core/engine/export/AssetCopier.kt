package com.shlok.ezer.core.engine.export

import com.shlok.ezer.core.export.ExportAsset
import com.shlok.ezer.core.export.ExportAssetReader
import com.shlok.ezer.core.export.ExportPhase
import com.shlok.ezer.core.export.ExportProgress
import com.shlok.ezer.core.export.ExportWarning
import com.shlok.ezer.core.export.ExportWarning.Code
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * Copies the files of an export below [root]. A file that cannot be read is a warning and the rest goes on. A file that cannot be
 * written, for example on a full phone, ends the export with an exception.
 */
class AssetCopier(private val root: File, private val maxEach: Long, private val maxTotal: Long) {
    suspend fun copy(assets: List<ExportAsset>, reader: ExportAssetReader, progress: (ExportProgress) -> Unit = {}): List<ExportWarning> {
        val warnings = mutableListOf<ExportWarning>()
        var room = maxTotal
        assets.forEachIndexed { index, asset ->
            currentCoroutineContext().ensureActive()
            progress(ExportProgress(ExportPhase.Packaging, index, assets.size))
            when {
                asset.sizeBytes > maxEach -> warnings += ExportWarning(Code.AssetTooLarge, asset.fileName)
                room <= 0 -> warnings += ExportWarning(Code.AssetTotalTooLarge, asset.fileName)
                else -> {
                    val target = File(root, ExportNames.entryPath("assets/${asset.fileName}"))
                    try {
                        room -= one(asset, reader, target, room)
                    } catch (e: Lost) {
                        target.delete()
                        warnings += ExportWarning(e.code, asset.fileName)
                    } catch (e: Throwable) {
                        target.delete()
                        throw e
                    }
                }
            }
        }
        return warnings
    }

    private suspend fun one(asset: ExportAsset, reader: ExportAssetReader, target: File, room: Long): Long {
        val input = reading { reader.open(asset) } ?: throw Lost(Code.AssetMissing)
        try {
            return DirectoryExportSink(root).open("assets/${asset.fileName}").use { output ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = reading { input.read(buffer) }
                    if (count < 0) break
                    total += count
                    if (total > maxEach) throw Lost(Code.AssetTooLarge)
                    if (total > room) throw Lost(Code.AssetTotalTooLarge)
                    output.write(buffer, 0, count)
                }
                total
            }
        } finally {
            closeQuietly(input)
        }
    }

    private inline fun <T> reading(read: () -> T): T = try {
        read()
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        throw Lost(Code.AssetUnreadable)
    } catch (e: RuntimeException) {
        throw Lost(Code.AssetUnreadable)
    }

    /** Everything was read by now, so a failure to close says nothing about the copy. */
    private fun closeQuietly(input: InputStream) {
        try {
            input.close()
        } catch (e: IOException) {
            return
        }
    }

    private class Lost(val code: Code) : Exception()
}
