package com.shlok.ezer.backup.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.shlok.ezer.backup.BackupEngine
import com.shlok.ezer.backup.BackupException
import com.shlok.ezer.backup.BackupFromNewerAppException
import com.shlok.ezer.backup.BackupImportMode
import com.shlok.ezer.backup.BackupManifest
import com.shlok.ezer.backup.BackupReplaceRequiredException
import com.shlok.ezer.backup.BackupTooLargeException
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class BackupOperation { EXPORT, IMPORT }

sealed interface BackupNoticeKind {
    data class Exported(val count: Int, val skipped: Int) : BackupNoticeKind
    data class ExportTooLarge(val limitMb: Int) : BackupNoticeKind
    data object ExportFailed : BackupNoticeKind
    data class ImportTooLarge(val limitMb: Int) : BackupNoticeKind
    data object ImportFromNewerApp : BackupNoticeKind
    data class ImportFailed(val detail: String?) : BackupNoticeKind
}

data class BackupNotice(
    val id: Long,
    val kind: BackupNoticeKind,
) {
    val isSuccess: Boolean get() = kind is BackupNoticeKind.Exported
}

internal data class PendingBackupImport<T>(
    val target: T,
    val mode: BackupImportMode,
)

internal data class BackupUiState<T>(
    val busyOperation: BackupOperation? = null,
    val notice: BackupNotice? = null,
    val pendingImport: PendingBackupImport<T>? = null,
) {
    val isBusy: Boolean get() = busyOperation != null
}

/** Abstracts backup file I/O so [BackupViewModel] stays decoupled from Android framework APIs. */
internal interface BackupGateway<T> {
    suspend fun export(target: T): BackupManifest
    suspend fun import(target: T, mode: BackupImportMode)
}

/** Production [BackupGateway] backed by [ContentResolver] streaming and [BackupEngine]. */
internal class AndroidBackupGateway(
    private val context: Context,
    private val engine: BackupEngine = BackupEngine.create(context),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : BackupGateway<Uri> {
    override suspend fun export(target: Uri): BackupManifest = withContext(ioDispatcher) {
        var destinationOpened = false
        try {
            engine.export {
                context.contentResolver.openOutputStream(target)
                    ?.also { destinationOpened = true }
                    ?: throw IOException("Could not open the file")
            }
        } catch (e: Exception) {
            if (destinationOpened || isEmptyDocument(context, target)) {
                runCatching { context.contentResolver.delete(target, null, null) }
            }
            throw e
        }
    }

    override suspend fun import(target: Uri, mode: BackupImportMode) {
        withContext(ioDispatcher) {
            val input = context.contentResolver.openInputStream(target)
                ?: throw IOException("Could not open the backup file")
            input.use { stream -> engine.import(stream, mode) }
        }
    }
}

/** Manages backup export/import execution, confirmation prompts, and dismissible status notices. */
internal class BackupViewModel<T>(
    private val gateway: BackupGateway<T>,
    private val scope: CoroutineScope,
    private val autoDismissMs: Long = DEFAULT_AUTO_DISMISS_MS,
) {
    private val _state = MutableStateFlow(BackupUiState<T>())
    val state: StateFlow<BackupUiState<T>> = _state.asStateFlow()

    private var nextNoticeId = 1L
    private var autoDismissJob: Job? = null

    fun exportBackup(target: T) {
        if (_state.value.isBusy) return
        autoDismissJob?.cancel()
        _state.update { it.copy(busyOperation = BackupOperation.EXPORT, notice = null) }
        scope.launch {
            val noticeKind = try {
                val manifest = gateway.export(target)
                val skipped = manifest.skippedProviderKeys.size + manifest.skippedPrefs.values.sumOf { it.size }
                BackupNoticeKind.Exported(manifest.entries.size, skipped)
            } catch (e: BackupTooLargeException) {
                BackupNoticeKind.ExportTooLarge((e.limitBytes / BYTES_PER_MIB).toInt())
            } catch (_: Exception) {
                BackupNoticeKind.ExportFailed
            }
            _state.update { it.copy(busyOperation = null) }
            postNotice(noticeKind)
        }
    }

    fun importBackup(target: T, mode: BackupImportMode = BackupImportMode.UNCONFIRMED) {
        if (_state.value.isBusy) return
        autoDismissJob?.cancel()
        _state.update { it.copy(busyOperation = BackupOperation.IMPORT, notice = null) }
        scope.launch {
            try {
                gateway.import(target, mode)
                _state.update { it.copy(busyOperation = null) }
            } catch (e: BackupReplaceRequiredException) {
                _state.update {
                    it.copy(
                        busyOperation = null,
                        pendingImport = PendingBackupImport(target, e.mode),
                    )
                }
            } catch (e: BackupException) {
                _state.update { it.copy(busyOperation = null) }
                postNotice(mapBackupException(e))
            } catch (_: Exception) {
                _state.update { it.copy(busyOperation = null) }
                postNotice(BackupNoticeKind.ImportFailed(detail = null))
            }
        }
    }

    fun confirmPendingImport() {
        val pending = _state.value.pendingImport ?: return
        _state.update { it.copy(pendingImport = null) }
        importBackup(pending.target, pending.mode)
    }

    fun dismissPendingImport() {
        _state.update { it.copy(pendingImport = null) }
    }

    fun dismissNotice() {
        autoDismissJob?.cancel()
        _state.update { it.copy(notice = null) }
    }

    private fun postNotice(kind: BackupNoticeKind) {
        val notice = BackupNotice(id = nextNoticeId++, kind = kind)
        _state.update { it.copy(notice = notice) }
        if (notice.isSuccess && autoDismissMs > 0L) {
            autoDismissJob?.cancel()
            autoDismissJob = scope.launch {
                delay(autoDismissMs)
                _state.update { state ->
                    if (state.notice?.id == notice.id) state.copy(notice = null) else state
                }
            }
        }
    }

    private fun mapBackupException(e: BackupException): BackupNoticeKind = when (e) {
        is BackupFromNewerAppException -> BackupNoticeKind.ImportFromNewerApp
        is BackupTooLargeException -> BackupNoticeKind.ImportTooLarge((e.limitBytes / BYTES_PER_MIB).toInt())
        else -> BackupNoticeKind.ImportFailed(e.message)
    }

    companion object {
        const val DEFAULT_AUTO_DISMISS_MS = 6_000L
        private const val BYTES_PER_MIB = 1024L * 1024L
    }
}

private fun isEmptyDocument(context: Context, uri: Uri): Boolean =
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            c.moveToFirst() && !c.isNull(0) && c.getLong(0) == 0L
        }
    }.getOrNull() == true
