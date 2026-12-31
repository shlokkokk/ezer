package com.shlok.ezer.core.engine.export

import com.shlok.ezer.core.export.AssetKind
import com.shlok.ezer.core.export.AssetRequest
import com.shlok.ezer.core.export.ExportAsset
import com.shlok.ezer.core.export.ExportSource
import com.shlok.ezer.core.export.ExportWarning
import com.shlok.ezer.core.export.RedactionLevel

/** The files of one export. Each is looked up once, gets a neutral id and a name that is free of secrets and used by no other. */
internal class AssetCatalog(private val source: ExportSource, private val level: RedactionLevel) {
    private class Entry(val asset: ExportAsset?, val name: String)

    private val entries = HashMap<AssetRequest, Entry>()
    private val names = UniqueNames()
    private val found = mutableListOf<ExportAsset>()
    val assets: List<ExportAsset> get() = found

    /** Null, with one warning in [warnings], if the source does not have it. */
    suspend fun find(request: AssetRequest, fallbackName: String, warnings: MutableSet<ExportWarning>): ExportAsset? {
        val entry = entries[request] ?: look(request, fallbackName).also { entries[request] = it }
        if (entry.asset == null) warnings += ExportWarning(ExportWarning.Code.AssetMissing, entry.name)
        return entry.asset
    }

    private suspend fun look(request: AssetRequest, fallbackName: String): Entry {
        val resolved = source.resolve(request)
        val clean = ExportNames.safeFileName(ExportRedactor.fileName(resolved?.fileName.orEmpty().ifBlank { fallbackName }, level))
        // Cleaning can put the two halves of a secret together. The name of a missing file is taken as well: writers tell lost files by name.
        val name = names.take(ExportNames.safeFileName(ExportRedactor.fileName(clean, level)))
        if (resolved == null) return Entry(null, name)
        val asset = resolved.copy(
            id = "asset-${found.size + 1}",
            kind = kind(request, resolved.kind),
            fileName = name,
            mime = resolved.mime.takeIf(MIME::matches) ?: "application/octet-stream",
            request = request,
        )
        found += asset
        return Entry(asset, name)
    }

    private fun kind(request: AssetRequest, given: AssetKind): AssetKind = when {
        request is AssetRequest.UserScreen -> AssetKind.UserScreen
        request is AssetRequest.Workspace && request.path.substringAfterLast('.').lowercase() in PICTURES -> AssetKind.Image
        else -> given
    }

    private companion object {
        val PICTURES = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif")
        val MIME = Regex("""[A-Za-z0-9.+\-]{1,80}/[A-Za-z0-9.+\-]{1,100}""")
    }
}
