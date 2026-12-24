package com.shlok.ezer.backup

import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class BackupRestoreGateTest {
    private val manifest = BackupManifest(appVersionName = "0.1.55", appVersionCode = 56, exportedAtEpochMs = 0, entries = emptyList())

    @Test fun marksTheRestoredBackupFromTheMomentAnImportSucceeds() {
        assertNull(BackupRestoreGate.restored.value)
        BackupRestoreGate.markRestored(manifest)
        assertSame(manifest, BackupRestoreGate.restored.value)
    }
}
