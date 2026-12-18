package com.shlok.ezer.core.export

import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

enum class ExportPhase { Preparing, Rendering, Packaging, Delivering }

data class ExportProgress(
    val phase: ExportPhase,
    val done: Int,
    val total: Int,
    val bytesWritten: Long = 0,
)

interface ExportSink {
    fun open(path: String): OutputStream
}

class DirectoryExportSink(private val root: File) : ExportSink {
    override fun open(path: String): OutputStream {
        val safe = ExportNames.entryPath(path)
        val file = File(root, safe)
        file.parentFile?.mkdirs()
        return FileOutputStream(file)
    }
}

interface ExportBackend {
    
    val extension: String

    suspend fun render(
        document: ExportDocument,
        assets: ExportAssetReader,
        sink: ExportSink,
        progress: (ExportProgress) -> Unit,
    )
}
