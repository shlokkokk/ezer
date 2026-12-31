package com.shlok.ezer.miniapp

import com.shlok.ezer.diag.EzerLog
import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.DataCheck
import com.shlok.ezer.core.miniapp.DataProblem
import com.shlok.ezer.core.engine.miniapp.ImportedData
import com.shlok.ezer.core.miniapp.ImportedDataException
import com.shlok.ezer.core.miniapp.InstallResult
import com.shlok.ezer.core.engine.miniapp.ManifestCheck
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.engine.miniapp.MiniAppPackage
import com.shlok.ezer.core.miniapp.PackageContent
import com.shlok.ezer.core.miniapp.PackageException
import com.shlok.ezer.core.miniapp.PackageMeta
import com.shlok.ezer.core.miniapp.PackageProblem
import com.shlok.ezer.core.miniapp.SaveOutcome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.ZoneId
import java.util.UUID
import java.util.zip.ZipInputStream

object MiniAppTransfer {
    private const val TAG = "MiniAppTransfer"
    private const val IMPORT_DIR = "miniapp-import"
    private const val EXPORT_DIR = "miniapp-export"
    private const val KEEP_HANDOFFS = 3
    private val UNSAFE_NAME = Regex("[^\\p{L}\\p{N}._ -]")

    
    class TooLarge(val bytes: Long, val entries: Int) : Exception("package of $bytes bytes, $entries entries is over the limit")

    
    fun dataRows(context: Context, appId: String): Int {
        return MiniApps.get(context).store.engine(appId, ZoneId.systemDefault()).counts().values.sum()
    }

    
    fun export(context: Context, appId: String, withData: Boolean): Uri {
        val store = MiniApps.get(context).store
        val entry = store.entry(appId) ?: throw IOException("no mini app $appId")
        val m = MiniAppPackage.stripBindings(store.manifest(appId))
        val files = store.files(appId).keys.associateWith { p -> store.read(appId, p) ?: throw IOException("file $p vanished") }
        val note = store.versions(appId).lastOrNull { it.version == entry.version }?.note.orEmpty()
        val data = if (withData) exportData(context, appId) else null
        val content = PackageContent(m, files, PackageMeta(ezerVersion = com.shlok.ezer.platform.AppInfo.of(context).versionName, lib = m.lib, note = note, withData = withData), data)
        val packed = MiniAppPackage.export(content)
        if (!fits(content, packed)) throw TooLarge(packed.size.toLong(), entries(content))
        MiniAppPackage.read(packed).getOrElse { throw IOException("exported package does not read back: ${it.message}", it) }
        return MiniAppFilesProvider.write(context, fileName(m.name)) { it.writeBytes(packed) }
    }

    
    private fun exportData(context: Context, appId: String): ByteArray {
        val dir = File(context.cacheDir, EXPORT_DIR).resolve(UUID.randomUUID().toString()).apply { mkdirs() }
        try {
            val out = dir.resolve("data.db")
            MiniAppPackage.exportData(MiniApps.get(context).store.db(appId), out, AndroidSqlOpener)
            if (out.length() > MiniAppPackage.MAX_BYTES) throw TooLarge(out.length(), 0)
            return out.readBytes()
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun entries(c: PackageContent) = c.files.size + 2 + (if (c.data != null) 1 else 0)

    
    internal fun fits(content: PackageContent, packed: ByteArray): Boolean {
        if (packed.size > MiniAppPackage.MAX_BYTES || entries(content) > MiniAppPackage.MAX_FILES) return false
        var total = 0L
        ZipInputStream(packed.inputStream()).use { zip ->
            val buf = ByteArray(64 * 1024)
            while (zip.nextEntry != null) {
                while (true) {
                    val n = zip.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MiniAppPackage.MAX_BYTES) return false
                }
            }
        }
        return true
    }

    
    private fun fileName(name: String): String =
        name.replace(UNSAFE_NAME, "_").trim('.', '_', ' ').take(60).ifEmpty { "mini-app" } + ".ezerapp"

    
    internal fun acceptsUri(scheme: String?, authority: String?, ownPackage: String): Boolean =
        scheme.equals(ContentResolver.SCHEME_CONTENT, ignoreCase = true) && !authority.isNullOrEmpty() &&
            authority != ownPackage && !authority.startsWith("$ownPackage.")

    
    suspend fun read(context: Context, uri: Uri): Result<PackageContent> = readBytes(context, uri).mapCatching { b ->
        MiniAppPackage.read(b).getOrThrow()
    }

    
    suspend fun readBytes(context: Context, uri: Uri): Result<ByteArray> = withContext(Dispatchers.IO) {
        runCatching {
            if (!acceptsUri(uri.scheme, uri.authority, context.packageName)) throw PackageException("uri ${uri.scheme}://${uri.authority} is not accepted", PackageProblem.NotAllowed)
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("cannot read the file")
            input.use(::readLimited)
        }
    }

    private fun readLimited(input: InputStream): ByteArray {
        val limit = MiniAppPackage.MAX_BYTES
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > limit) throw PackageException("package is larger than 5 MB", PackageProblem.TooLarge)
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    
    class Handed(val bytes: ByteArray, val origin: AppOrigin)

    private val handoffs = object : LinkedHashMap<String, Handed>(KEEP_HANDOFFS + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Handed>?) = size > KEEP_HANDOFFS
    }

    
    fun handoff(bytes: ByteArray, origin: AppOrigin): String = synchronized(handoffs) {
        UUID.randomUUID().toString().also { handoffs[it] = Handed(bytes, origin) }
    }

    
    fun handed(key: String): Handed? = synchronized(handoffs) { handoffs[key] }

    fun release(key: String) {
        synchronized(handoffs) { handoffs.remove(key) }
    }

    
    class Preview(val content: PackageContent, val size: Long, val issues: List<String>, val data: DataCheck?)

    
    suspend fun preview(context: Context, bytes: ByteArray): Result<Preview> = withContext(Dispatchers.IO) {
        previewOf(bytes) { d, m -> withDataFile(context, d) { ImportedData.check(it, m, AndroidSqlOpener) } }.onSuccess { p ->
            (p.data as? DataCheck.Unusable)?.let { EzerLog.w(TAG, "data not usable (${it.problem}): ${it.detail}") }
        }
    }

    
    internal fun previewOf(bytes: ByteArray, checkData: (ByteArray, MiniAppManifest) -> DataCheck): Result<Preview> =
        MiniAppPackage.read(bytes).map { c ->
            val m = MiniAppPackage.stripBindings(c.manifest)
            val issues = ManifestCheck.issues(m, c.files.keys)
            Preview(c.copy(manifest = m), bytes.size.toLong(), issues, c.data?.let { checkData(it, m) })
        }

    
    suspend fun install(context: Context, content: PackageContent, origin: AppOrigin): InstallResult = withContext(Dispatchers.IO) {
        val mini = MiniApps.get(context)
        installWith(content, origin, mini::install, onDataError = { id, e -> EzerLog.w(TAG, "data of $id not imported", e) }) { id, data ->
            withDataFile(context, data) { mini.store.importData(id, it) }
        }
    }

    
    internal suspend fun installWith(content: PackageContent, origin: AppOrigin,
        save: suspend (MiniAppManifest, Map<String, ByteArray>, AppOrigin, String) -> SaveOutcome,
        onDataError: (String, Exception) -> Unit = { _, _ -> },
        importData: (String, ByteArray) -> Int): InstallResult {
        require(origin != AppOrigin.Own) { "imported mini apps are never own" }
        val m = MiniAppPackage.stripBindings(content.manifest)
        val outcome = save(m, content.files, origin, content.meta.note.take(MAX_NOTE))
        val saved = outcome as? SaveOutcome.Saved ?: return InstallResult(outcome)
        val data = content.data ?: return InstallResult(outcome)
        return try {
            InstallResult(outcome, dataRows = importData(saved.entry.id, data))
        } catch (e: Exception) {
            onDataError(saved.entry.id, e)
            InstallResult(outcome, dataError = (e as? ImportedDataException)?.problem ?: DataProblem.CopyFailed)
        }
    }

    
    private fun <T> withDataFile(context: Context, data: ByteArray, block: (File) -> T): T {
        val dir = File(context.cacheDir, IMPORT_DIR).resolve(UUID.randomUUID().toString()).apply { mkdirs() }
        try {
            val f = dir.resolve("data.db").apply { writeBytes(data) }
            return block(f)
        } finally {
            dir.deleteRecursively()
        }
    }

    private const val MAX_NOTE = 200
}
