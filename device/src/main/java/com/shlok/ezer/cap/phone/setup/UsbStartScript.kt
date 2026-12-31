package com.shlok.ezer.cap.phone.setup

import com.shlok.ezer.diag.EzerLog
import android.content.Context
import android.content.pm.PackageManager
import android.os.Process
import com.shlok.ezer.cap.phone.shell.HelperHub
import com.shlok.ezer.core.engine.device.HandoffProtocol
import com.shlok.ezer.core.engine.workspace.FileSaver as AtomicFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class UsbStartScript(context: Context, private val hub: HelperHub) {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var started = false

    
    private fun file(): File? = app.getExternalFilesDir(null)?.let { File(it, HandoffProtocol.USB_SCRIPT) }

    
    fun command(): String =
        HandoffProtocol.usbCommand(file()?.absolutePath ?: "/storage/emulated/0/Android/data/${app.packageName}/files/${HandoffProtocol.USB_SCRIPT}")

    
    @Synchronized
    fun start() {
        if (started) return
        started = true
        scope.launch { HandoffProtocol.usbScriptWrites(hub.shell, hub.nonceResets).collect { write(connected = it) } }
    }

    
    fun refresh() {
        scope.launch { write(connected = hub.shell.value != null) }
    }

    @Synchronized
    private fun write(connected: Boolean) {
        val f = file() ?: return
        val text = runCatching {
            HandoffProtocol.usbFile(
                connected, app.applicationInfo.sourceDir, app.packageName, Process.myUid(), { ownCertPin(app) }, hub::usbNonce, f.absolutePath,
            )
        }.getOrElse {
            EzerLog.w(TAG, "cannot build ${f.name}", it)
            return
        }
        runCatching {
            check(AtomicFiles.write(f, text, durable = false, move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.DeleteAndRetry)) { "rename failed" }
        }.onFailure { EzerLog.w(TAG, "cannot write ${f.name}", it) }
    }

    private companion object {
        const val TAG = "EzerUsbStart"
    }
}

internal fun ownCertPin(context: Context): String {
    val signers = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        .signingInfo?.apkContentsSigners?.map { it.toByteArray() }
    return HandoffProtocol.certPin(signers) ?: error("cannot read own signing certificate")
}
