package com.shlok.ezer.about

import com.shlok.ezer.download.DownloadUrls
import com.shlok.ezer.download.UpdateMirror
import java.io.File
import com.shlok.ezer.download.ApkRejected
import com.shlok.ezer.download.FileIntegrity

internal object ApkIntegrity {
    fun requireOfficialUrl(url: String) = DownloadUrls.requireRelease(url, ".apk")

    
    fun requireTrustedDownloadUrl(url: String, officialUrl: String, mirrors: List<UpdateMirror>) =
        DownloadUrls.requireTrusted(url, officialUrl, mirrors, ".apk")

    fun verify(file: File, size: Long?, digest: String?) = FileIntegrity.verify(file, size, digest)

    fun requireReleaseVersion(archiveVersion: String?, releaseVersion: String) {
        corruptUnless(archiveVersion != null && AppVersion.compare(archiveVersion, releaseVersion) == 0)
    }

    
    fun requireSameSigner(installed: Set<String>, archive: Set<String>, archiveHistory: Set<String>) {
        if (installed.isEmpty() || archive.isEmpty()) throw ApkRejected(ApkRejected.Reason.Signer)
        if (archive != installed && !archiveHistory.containsAll(installed)) throw ApkRejected(ApkRejected.Reason.Signer)
    }

    fun sha256(bytes: ByteArray): String = FileIntegrity.sha256(bytes)

    private fun corruptUnless(ok: Boolean) {
        if (!ok) throw ApkRejected(ApkRejected.Reason.Corrupt)
    }
}
