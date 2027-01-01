package com.shlok.ezer.about

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Network
import android.net.Uri
import android.os.Environment
import androidx.core.content.FileProvider
import com.shlok.ezer.core.engine.net.NetProxy
import com.shlok.ezer.download.ApkRejected
import com.shlok.ezer.download.DownloadPhase
import okhttp3.OkHttpClient
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

data class ApkDownloadState(
    val phase: DownloadPhase = DownloadPhase.Idle,
    val bytes: Long = 0,
    val total: Long = -1,
) {
    val percent: Int? get() = if (total > 0) ((bytes.toDouble() / total) * 100).toInt().coerceIn(0, 100) else null
}

class ApkUpdater(
    private val context: Context,
    private val net: NetProxy = NetProxy.shared,
) {
    private val manager = context.getSystemService(DownloadManager::class.java)
    private val prefs = context.getSharedPreferences("apk-update", Context.MODE_PRIVATE)
    private val directory: File get() = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
        ?: error("external files unavailable"), "updates")
    private val file: File? get() = prefs.getString("file", null)?.let { File(directory, it) }
    
    private val viaApp: Boolean get() = prefs.getBoolean("viaApp", false)

    /** Ezer fetches the file itself right now, so it has to stay alive for it. */
    internal val inApp: Boolean get() = viaApp

    private val refused = RefusedUpdates(context.getSharedPreferences("apk-update-refused", Context.MODE_PRIVATE)) { installedInfo(0).firstInstallTime }

    /** Why this very file was refused before. It is not downloaded by itself again. */
    fun refusal(release: ReleaseInfo): ApkRejected.Reason? = refused.reason(release)

    @Synchronized
    fun state(release: ReleaseInfo): ApkDownloadState =
        if (prefs.getString("url", null) != release.apkUrl) ApkDownloadState() else recorded()

    
    private fun recorded(): ApkDownloadState {
        if (viaApp) return file?.let(proxied::state) ?: ApkDownloadState(DownloadPhase.Failed)
        val id = prefs.getLong("id", -1)
        manager.query(DownloadManager.Query().setFilterById(id))?.use { cursor ->
            if (cursor.moveToFirst()) {
                fun number(column: String) = cursor.getLong(cursor.getColumnIndexOrThrow(column))
                val phase = when (number(DownloadManager.COLUMN_STATUS).toInt()) {
                    DownloadManager.STATUS_PENDING, DownloadManager.STATUS_RUNNING -> DownloadPhase.Downloading
                    DownloadManager.STATUS_PAUSED -> DownloadPhase.Paused
                    DownloadManager.STATUS_SUCCESSFUL -> if (file?.isFile == true) DownloadPhase.Ready else DownloadPhase.Failed
                    else -> DownloadPhase.Failed
                }
                return ApkDownloadState(phase, number(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR), number(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
            }
        }
        return ApkDownloadState(DownloadPhase.Failed)
    }

    /**
     * Android does the download and shows it, also when Ezer is closed. Only behind a proxy of Ezer's own, which Android does not know,
     * the app does it itself. [overData]: the owner agreed to spend mobile data. Without it the download waits when the phone leaves
     * free Wi-Fi. [free]: the network to use when nobody asked for it by hand.
     */
    @Synchronized
    fun download(release: ReleaseInfo, free: Network? = null, overData: Boolean = false) {
        val official = requireNotNull(release.apkUrl)
        ApkIntegrity.requireOfficialUrl(official)
        if (free == null) refused.forget() else if (refusal(release) != null) return
        val proxy = net.proxyFor(Uri.parse(official).host.orEmpty())
        val phase = state(release).phase
        // A download that waits for Wi-Fi goes on where it stopped. Only a tap starts it again, to use another network.
        if (phase == DownloadPhase.Downloading || phase == DownloadPhase.Ready || (free != null && phase == DownloadPhase.Paused)) return
        cancel()
        val folder = directory
        check(folder.mkdirs() || folder.isDirectory)
        folder.listFiles()?.forEach { it.delete() }
        release.apkSize?.let { size -> UpdateSpace.require(folder.usableSpace, size) }
        val target = File(folder, "update-${UUID.randomUUID()}.apk")
        if (proxy != null) {
            check(prefs.edit().putBoolean("viaApp", true).putString("url", official).putString("file", target.name).commit()) { "could not save download" }
            proxied.start(listOf(official), target, free) {
                checkApk(it, release)
            }
            return
        }
        val request = DownloadManager.Request(Uri.parse(official))
            .setTitle("Ezer ${release.version}")
            .setAllowedOverMetered(overData)
            .setMimeType("application/vnd.android.package-archive")
            // When it is done Ezer tells it itself. If it may not, Android does.
            .setNotificationVisibility(
                if (UpdateNotice.allowed(context)) DownloadManager.Request.VISIBILITY_VISIBLE
                else DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED,
            )
            .setDestinationUri(Uri.fromFile(target))
        val id = manager.enqueue(request)
        if (!prefs.edit().putLong("id", id).putString("url", official).putString("file", target.name).commit()) {
            manager.remove(id)
            error("could not save download")
        }
    }

    /** Whether [id] is the download of an update. */
    internal fun isMine(id: Long): Boolean = id != -1L && prefs.getLong("id", -1) == id

    /** True when the update is here and may be installed. A wrong file is deleted and not fetched by itself again. */
    @Synchronized
    internal fun checked(release: ReleaseInfo): Boolean {
        if (state(release).phase != DownloadPhase.Ready) return false
        val target = requireNotNull(file)
        // Reading the whole file once is enough. The installer button does it again.
        if (prefs.getString("checked", null) == target.name) return true
        return try {
            checkApk(target, release)
            prefs.edit().putString("checked", target.name).apply()
            true
        } catch (_: ApkRejected) {
            cancel()
            false
        }
    }

    @Synchronized
    fun cancel() {
        UpdateNotice.clear(context)
        if (viaApp) proxied.cancel()
        val id = prefs.getLong("id", -1)
        if (id != -1L) manager.remove(id)
        val target = file
        check(target == null || !target.exists() || target.delete())
        check(prefs.edit().clear().commit())
    }

    
    @Synchronized
    fun dropInstalled() {
        val target = file ?: return
        if (recorded().phase != DownloadPhase.Ready) return
        val archive = archiveInfo(target, 0)
        if (archive != null && archive.longVersionCode > installedInfo(0).longVersionCode) return
        cancel()
    }

    
    @Synchronized
    fun installIntent(release: ReleaseInfo): Intent {
        check(state(release).phase == DownloadPhase.Ready)
        ApkIntegrity.requireOfficialUrl(requireNotNull(release.apkUrl))
        val target = requireNotNull(file)
        try {
            checkApk(target, release)
        } catch (e: ApkRejected) {
            cancel()
            throw e
        }
        val uri = if (viaApp) FileProvider.getUriForFile(context, "${context.packageName}.updatefiles", target)
            else manager.getUriForDownloadedFile(prefs.getLong("id", -1)) ?: error("missing APK")
        return Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    private fun checkApk(target: File, release: ReleaseInfo) = try {
        verifyApk(target, release)
    } catch (e: ApkRejected) {
        refused.remember(release, e.reason)
        throw e
    }

    private fun verifyApk(target: File, release: ReleaseInfo) {
        ApkIntegrity.verify(target, release.apkSize, release.apkDigest)
        val archive = archiveInfo(target, SIGNING_FLAGS) ?: throw ApkRejected(ApkRejected.Reason.Corrupt)
        val installed = installedInfo(SIGNING_FLAGS)
        if (archive.packageName != context.packageName || archive.longVersionCode <= installed.longVersionCode) {
            throw ApkRejected(ApkRejected.Reason.NotNewer)
        }
        ApkIntegrity.requireReleaseVersion(archive.versionName, release.version)
        ApkIntegrity.requireSameSigner(installed.signers(), archive.signers(), archive.signerHistory())
    }

    @Suppress("DEPRECATION")
    private fun archiveInfo(target: File, flags: Int): PackageInfo? =
        context.packageManager.getPackageArchiveInfo(target.path, flags)

    @Suppress("DEPRECATION")
    private fun installedInfo(flags: Int): PackageInfo = context.packageManager.getPackageInfo(context.packageName, flags)

    
    @Suppress("DEPRECATION")
    private fun PackageInfo.signers(): Set<String> =
        (signingInfo?.apkContentsSigners ?: signatures).orEmpty().map { ApkIntegrity.sha256(it.toByteArray()) }.toSet()

    
    private fun PackageInfo.signerHistory(): Set<String> {
        val info = signingInfo ?: return emptySet()
        if (info.hasMultipleSigners()) return emptySet()
        return info.signingCertificateHistory.orEmpty().map { ApkIntegrity.sha256(it.toByteArray()) }.toSet()
    }

    interface Owner {
        val apkUpdater: ApkUpdater
    }

    companion object {
        private val proxied by lazy {
            ProxiedApkDownload(NetProxy.shared.client(OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS)))
        }

        @Suppress("DEPRECATION")
        private const val SIGNING_FLAGS = PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES

        fun of(context: Context): ApkUpdater = (context.applicationContext as? Owner)?.apkUpdater
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement ApkUpdater.Owner")
    }
}
