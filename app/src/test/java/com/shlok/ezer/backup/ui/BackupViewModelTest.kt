package com.shlok.ezer.backup.ui

import com.shlok.ezer.backup.BackupEngine
import com.shlok.ezer.backup.BackupFromNewerAppException
import com.shlok.ezer.backup.BackupImportMode
import com.shlok.ezer.backup.BackupManifest
import com.shlok.ezer.backup.BackupReplaceRequiredException
import com.shlok.ezer.backup.BackupTooLargeException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BackupViewModelTest {
    @Test
    fun importTooLargePostsNoticeAndCanBeDismissed() = runTest {
        val vm = BackupViewModel(
            gateway = object : BackupGateway<String> {
                override suspend fun export(target: String) = error("unused")
                override suspend fun import(target: String, mode: BackupImportMode) {
                    throw BackupTooLargeException(BackupEngine.MAX_BACKUP_BYTES, "bomb.json")
                }
            },
            scope = this,
            autoDismissMs = 5_000L,
        )

        vm.importBackup("content://backup/bomb.zip")
        advanceUntilIdle()

        val notice = vm.state.value.notice
        assertEquals(BackupNoticeKind.ImportTooLarge(128), notice?.kind)
        assertFalse(notice?.isSuccess == true)
        assertFalse(vm.state.value.isBusy)

        // Error notices stay visible until dismissed by the user.
        advanceTimeBy(10_000L)
        assertEquals(notice, vm.state.value.notice)

        vm.dismissNotice()
        assertNull(vm.state.value.notice)
    }

    @Test
    fun importConfirmationFlowRetriesWithConfirmedMode() = runTest {
        val seenModes = mutableListOf<BackupImportMode>()
        val vm = BackupViewModel(
            gateway = object : BackupGateway<String> {
                override suspend fun export(target: String) = error("unused")
                override suspend fun import(target: String, mode: BackupImportMode) {
                    seenModes += mode
                    if (mode == BackupImportMode.UNCONFIRMED) {
                        throw BackupReplaceRequiredException(BackupImportMode.REPLACE_ALL)
                    }
                }
            },
            scope = this,
        )

        vm.importBackup("content://backup/ok.zip")
        advanceUntilIdle()

        assertEquals(PendingBackupImport("content://backup/ok.zip", BackupImportMode.REPLACE_ALL), vm.state.value.pendingImport)

        vm.confirmPendingImport()
        advanceUntilIdle()

        assertNull(vm.state.value.pendingImport)
        assertEquals(listOf(BackupImportMode.UNCONFIRMED, BackupImportMode.REPLACE_ALL), seenModes)
    }

    @Test
    fun exportSuccessPostsNoticeAndAutoDismisses() = runTest {
        val vm = BackupViewModel(
            gateway = object : BackupGateway<String> {
                override suspend fun export(target: String) = BackupManifest(
                    formatVersion = BackupManifest.CURRENT_FORMAT_VERSION,
                    appVersionCode = 1,
                    appVersionName = "1.0.0",
                    exportedAtEpochMs = 1L,
                    entries = emptyList(),
                )
                override suspend fun import(target: String, mode: BackupImportMode) = Unit
            },
            scope = this,
            autoDismissMs = 3_000L,
        )

        vm.exportBackup("content://backup/out.zip")
        runCurrent()

        assertTrue(vm.state.value.notice?.isSuccess == true)
        assertEquals(BackupNoticeKind.Exported(count = 0, skipped = 0), vm.state.value.notice?.kind)

        advanceTimeBy(3_001L)
        runCurrent()
        assertNull(vm.state.value.notice)
    }

    @Test
    fun fromNewerAppPostsUpdateNotice() = runTest {
        val vm = BackupViewModel(
            gateway = object : BackupGateway<String> {
                override suspend fun export(target: String) = error("unused")
                override suspend fun import(target: String, mode: BackupImportMode) {
                    throw BackupFromNewerAppException(backupVersionCode = 999, currentVersionCode = 100)
                }
            },
            scope = this,
        )

        vm.importBackup("content://backup/newer.zip")
        advanceUntilIdle()

        assertEquals(BackupNoticeKind.ImportFromNewerApp, vm.state.value.notice?.kind)
    }
}
