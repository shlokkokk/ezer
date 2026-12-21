package com.shlok.ezer.cap.phone.shell

import com.shlok.ezer.diag.EzerLog
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import com.shlok.ezer.cap.phone.PhoneServices
import com.shlok.ezer.core.device.shell.HandoffDiagnostics
import com.shlok.ezer.core.device.shell.HandoffNonces
import com.shlok.ezer.core.device.shell.HelperHandoff
import com.shlok.ezer.core.device.shell.HelperRestoreReport
import com.shlok.ezer.core.device.shell.NonceSlots
import com.shlok.ezer.core.device.shell.NonceStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import android.os.ParcelFileDescriptor
import java.io.IOException
import com.shlok.ezer.shell.IEzerShell

data class HelperDownloadPolicy(val enabled: Boolean, val revision: Long)

/** Narrow policy lookup so `cap.phone.shell` does not depend on `settings`. */
fun interface HelperDownloadPolicyAccess {
    fun download(): HelperDownloadPolicy
}

/** Supplied by the app shell in `Application.onCreate()`. */
@Volatile
var helperDownloadPolicyFactory: ((Context) -> HelperDownloadPolicyAccess)? = null

class HelperHub internal constructor(
    context: Context,
    private val directoryStore: HelperDownloadPolicyAccess = requireNotNull(helperDownloadPolicyFactory) {
        "helperDownloadPolicyFactory was not initialized in EzerApp.onCreate()"
    }(context),
    initialShell: IEzerShell? = null,
) {
    private val app = context.applicationContext

    private val _shell = MutableStateFlow<IEzerShell?>(initialShell)
    
    val shell: StateFlow<IEzerShell?> = _shell.asStateFlow()

    private val _restores = MutableStateFlow<HelperRestoreReport?>(null)
    
    val restores: StateFlow<HelperRestoreReport?> = _restores.asStateFlow()

    private val handoffDiagnostics = HandoffDiagnostics()

    
    val lastHandoffRejection: String? get() = handoffDiagnostics.lastRejection

    
    fun openDevtoolsSocket(endpoint: String): ParcelFileDescriptor? {
        val sh = shell.value ?: throw IOException("phone helper is not running")
        return sh.openDevtoolsSocket(endpoint)
    }

    private val deviceFilesLock = Any()
    private val deviceFilesSession = java.util.UUID.randomUUID().toString()
    private val detachScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    /** Revoke a previously installed policy even if the user never opens Download again. */
    fun syncDownload() = synchronized(deviceFilesLock) {
        val policy = directoryStore.download()
        runCatching {
            shell.value?.setDeviceFilePolicy(DEVICE_FILE_POLICY_PROTOCOL, deviceFilesSession, policy.revision, policy.enabled)
        }
        Unit
    }

    private fun policyStatus(status: String) = Bundle().apply { putString("status", status) }

    /** Reinstall the current policy before each operation, including after a reconnect. */
    private inline fun deviceFileCall(block: (IEzerShell) -> Bundle): Bundle = synchronized(deviceFilesLock) {
        val sh = shell.value ?: return@synchronized policyStatus("helper_unavailable")
        val policy = directoryStore.download()
        if (!policy.enabled) return@synchronized policyStatus("policy_disabled")
        val ack = try {
            sh.setDeviceFilePolicy(DEVICE_FILE_POLICY_PROTOCOL, deviceFilesSession, policy.revision, policy.enabled)
        } catch (_: Exception) {
            val alive = runCatching { sh.asBinder().pingBinder() }.getOrDefault(false)
            return@synchronized policyStatus(if (alive) "helper_incompatible" else "helper_unavailable")
        }
        when (DeviceFilePolicySync.classify(
            protocol = ack?.getInt("protocol", 0),
            status = ack?.getString("status"),
            session = ack?.getString("session"),
            revision = ack?.getLong("revision", -1),
            expectedSession = deviceFilesSession,
            expectedRevision = policy.revision,
            enabled = policy.enabled,
        )) {
            DeviceFilePolicySync.Synced -> Unit
            DeviceFilePolicySync.Unsynced -> return@synchronized policyStatus("policy_unsynced")
            DeviceFilePolicySync.Incompatible -> return@synchronized policyStatus("helper_incompatible")
        }
        if (policy != directoryStore.download()) return@synchronized policyStatus("policy_changed")
        val response = block(sh)
        if (shell.value !== sh || directoryStore.download() != policy) {
            response.getParcelable<ParcelFileDescriptor>("fd")?.close()
            policyStatus("policy_changed")
        } else response
    }

    fun listFiles(afterName: String?, limit: Int): Bundle = deviceFileCall { it.listFiles(afterName, limit) }

    fun searchFiles(name: String?, extension: String?, after: Long, before: Long, results: Int, entries: Int, timeout: Int): Bundle =
        deviceFileCall { it.searchFiles(name, extension, after, before, results, entries, timeout) }

    
    fun openFile(name: String): Bundle = deviceFileCall { it.openFile(name) }

    
    private val token = Binder()
    private val nonces: HandoffNonces by lazy { HandoffNonces(PrefsNonceStore(app), SystemClock::elapsedRealtime, System::currentTimeMillis) }

    
    fun issueLaunchNonce(): String {
        handoffDiagnostics.launchStarted()
        return nonces.issueLaunch()
    }

    
    fun usbNonce(): String = nonces.usbNonce()

    
    val nonceResets: StateFlow<Int> get() = nonces.resets

    
    fun forget() {
        nonces.clear()
        handoffDiagnostics.clear()
        synchronized(deviceFilesLock) {
            _shell.value = null
        }
    }

    
    @Synchronized
    fun offer(extras: Bundle?, callingUid: Int, callingPid: Int): Bundle {
        val binder = extras?.getBinder(HelperHandoff.KEY_BINDER)
        HelperHandoff.check(
            callingUid, callingPid,
            reportedUid = extras?.getInt(HelperHandoff.KEY_UID, -1) ?: -1,
            reportedPid = extras?.getInt(HelperHandoff.KEY_PID, -1) ?: -1,
            helperApk = extras?.getString(HelperHandoff.KEY_APK),
            appApk = app.applicationInfo.sourceDir,
            hasBinder = binder != null,
        )?.let { return reject(callingUid, it) }
        val gate = nonces
        val nonce = extras?.getString(HelperHandoff.KEY_NONCE)
        if (!gate.matches(nonce)) return reject(callingUid, HelperHandoff.Reject.BadNonce)
        val shell = IEzerShell.Stub.asInterface(binder!!)
        val ids = runCatching { shell.identity() }.getOrNull()
        if (ids == null || ids.size < 2 || ids[0] != callingUid || ids[1] != callingPid) {
            return reject(callingUid, HelperHandoff.Reject.BinderElsewhere)
        }
        val next = gate.accept(nonce) ?: return reject(callingUid, HelperHandoff.Reject.BadNonce)
        try {
            binder.linkToDeath({ synchronized(deviceFilesLock) { _shell.compareAndSet(shell, null) } }, 0)
        } catch (e: Exception) {
            return reject(callingUid, HelperHandoff.Reject.NoBinder)
        }
        handoffDiagnostics.clear()
        synchronized(deviceFilesLock) {
            _shell.value = shell
        }
        if (extras?.containsKey(HelperHandoff.KEY_RESTORED_AT) == true) {
            _restores.value = HelperRestoreReport(
                extras.getLong(HelperHandoff.KEY_RESTORED_AT), extras.getInt(HelperHandoff.KEY_RESTORES), extras.getLong(HelperHandoff.KEY_GAVE_UP_AT),
            )
        }
        Log.i(TAG, "helper pid $callingPid handed off")
        return Bundle().apply {
            putBoolean(HelperHandoff.KEY_ACCEPTED, true)
            putString(HelperHandoff.KEY_NEXT, next)
            putBinder(HelperHandoff.KEY_TOKEN, token)
        }
    }

    /**
     * Attach a helper binder obtained from Shizuku's UserService.
     * Verifies the remote identity runs as shell (2000) or root (0) and links death cleanup.
     */
    @Synchronized
    fun attachShizuku(binder: IBinder): IEzerShell? {
        val shell = IEzerShell.Stub.asInterface(binder) ?: return null
        val ids = runCatching { shell.identity() }.getOrNull()
        if (ids == null || ids.size < 2 || (ids[0] != HelperHandoff.SHELL_UID && ids[0] != 0)) {
            EzerLog.w(TAG, "shizuku helper identity rejected: ${ids?.contentToString()}")
            return null
        }
        try {
            binder.linkToDeath(
                {
                    synchronized(deviceFilesLock) {
                        _shell.compareAndSet(shell, null)
                    }
                },
                0,
            )
        } catch (_: Exception) {
            return null
        }
        handoffDiagnostics.clear()
        synchronized(deviceFilesLock) {
            _shell.value = shell
        }
        Log.i(TAG, "shizuku helper pid ${ids[1]} uid ${ids[0]} attached")
        return shell
    }

    /** Detach the Shizuku-backed helper and release any resources it held for Ezer. */
    fun detachShizuku(shell: IEzerShell? = null) {
        val target = synchronized(deviceFilesLock) {
            val current = _shell.value
            if (shell == null || current === shell) {
                _shell.value = null
                current
            } else {
                null
            }
        }
        if (target != null) {
            detachScope.launch { runCatching { target.releaseAll() } }
        }
    }

    private fun reject(callingUid: Int, why: HelperHandoff.Reject): Bundle {
        handoffDiagnostics.reject(why, callingUid)
        EzerLog.w(TAG, "helper handoff rejected: ${handoffDiagnostics.lastRejection}")
        return Bundle().apply {
            putBoolean(HelperHandoff.KEY_ACCEPTED, false)
            putString(HelperHandoff.KEY_REASON, why.name)
        }
    }

    private companion object {
        const val TAG = "EzerHelperHub"
        const val PREFS = "builtin_helper"
    }

    private class PrefsNonceStore(context: Context) : NonceStore {
        private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        override fun load() = NonceSlots(
            prefs.getString("resume", null), prefs.getString("launch", null), prefs.getLong("launchAt", 0),
            prefs.getString("usb", null), prefs.getLong("usbAt", 0),
        )
        override fun save(slots: NonceSlots) {
            prefs.edit().putString("resume", slots.resume).putString("launch", slots.launch).putLong("launchAt", slots.launchAt)
                .putString("usb", slots.usb).putLong("usbAt", slots.usbAt).commit()
        }
    }
}

open class HandoffProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != HelperHandoff.METHOD_ATTACH) return null
        val ctx = context ?: return null
        return PhoneServices.of(ctx).hub.offer(extras, Binder.getCallingUid(), Binder.getCallingPid())
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}
