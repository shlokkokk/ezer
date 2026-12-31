package com.shlok.ezer.core.engine.export

import com.shlok.ezer.core.export.AssetKind
import com.shlok.ezer.core.export.AssetRequest
import com.shlok.ezer.core.export.ExportAsset
import com.shlok.ezer.core.export.ExportAssetReader
import com.shlok.ezer.core.export.ExportBackend
import com.shlok.ezer.core.export.ExportContent
import com.shlok.ezer.core.export.ExportDocument
import com.shlok.ezer.core.export.ExportLabels
import com.shlok.ezer.core.export.ExportRunRecord
import com.shlok.ezer.core.export.ExportSelection
import com.shlok.ezer.core.export.ExportSource
import com.shlok.ezer.core.export.ExportTurnRecord
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.InputStream

internal class FakeSource(
    private val turns: List<ExportTurnRecord>,
    private val run: ExportRunRecord? = null,
    private val missing: (AssetRequest) -> Boolean = { false },
    private val nameless: Boolean = false,
) : ExportSource, ExportAssetReader {
    var turnCalls = 0
    val runCalls = mutableListOf<String>()
    val resolved = mutableListOf<AssetRequest>()

    override suspend fun turns(conversationId: String) = turns.also { turnCalls++ }
    override suspend fun run(runId: String) = run.also { runCalls += runId }
    override suspend fun resolve(request: AssetRequest): ExportAsset? {
        resolved += request
        if (missing(request)) return null
        val name = when (request) {
            is AssetRequest.Workspace -> request.path.substringAfterLast('/')
            is AssetRequest.UserScreen -> "screen-${request.screenId}.jpg"
            is AssetRequest.ContentUri -> ""
        }
        return ExportAsset(request.toString(), AssetKind.File, if (nameless) "" else name, "text/plain", 3, request)
    }
    override suspend fun open(asset: ExportAsset): InputStream? = "abc".byteInputStream()
}

internal fun turn(text: String = "hi", outcome: String = "Done", status: String = "succeeded", index: Int = 0) = ExportTurnRecord(index, text, outcome, status)

internal fun builder(source: ExportSource) = ExportDocumentBuilder(source, ExportLabels.English, "1.0", "en") { 1_766_564_000_000 }

internal fun build(source: ExportSource, content: ExportContent = ExportContent(), title: String = "Trip", selection: ExportSelection = ExportSelection("c1")): ExportDocument =
    runBlocking { builder(source).build("c1", title, selection, content) }

internal fun <T> inFolder(use: suspend (File) -> T): T {
    val root = kotlin.io.path.createTempDirectory("export").toFile()
    try {
        return runBlocking { use(root) }
    } finally {
        root.deleteRecursively()
    }
}

internal fun written(document: ExportDocument, backend: ExportBackend): String = inFolder { root ->
    backend.render(document, FakeSource(emptyList()), DirectoryExportSink(root)) {}
    File(root, "document.${backend.extension}").readText()
}
