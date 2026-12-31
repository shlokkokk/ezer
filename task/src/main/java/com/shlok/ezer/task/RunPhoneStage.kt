package com.shlok.ezer.task

import android.hardware.display.DisplayManager
import android.os.Build
import android.os.DeadObjectException
import android.os.IBinder
import android.os.RemoteException
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import com.shlok.ezer.cap.phone.a11y.AndroidScreen
import com.shlok.ezer.cap.phone.a11y.AppCopyReader
import com.shlok.ezer.cap.phone.a11y.CalendarBulkWriter
import com.shlok.ezer.cap.phone.a11y.LazyPhoneScreen
import com.shlok.ezer.cap.phone.a11y.PhoneUnavailable
import com.shlok.ezer.cap.phone.a11y.ScreenAccessibility
import com.shlok.ezer.cap.phone.a11y.launchableApps
import com.shlok.ezer.cap.phone.display.AgentDisplay
import com.shlok.ezer.cap.phone.display.LazyAgentDisplay
import com.shlok.ezer.contracts.ConversationOps
import com.shlok.ezer.core.agent.GateReason
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.phone.AppPacePlan
import com.shlok.ezer.core.device.access.AppAccessDenied
import com.shlok.ezer.core.device.shell.HelperRestart
import com.shlok.ezer.core.engine.device.AccessibilityRepairEngine
import com.shlok.ezer.core.engine.device.PhoneAccessEngine
import com.shlok.ezer.core.engine.run.ManualControl
import com.shlok.ezer.core.engine.web.WEB
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.safety.gate.TargetAppRestoreFailed
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.i18n.TaskStatusCopy
import com.shlok.ezer.platform.AppLabels
import com.shlok.ezer.settings.FeatureFlags
import com.shlok.ezer.settings.Prerequisites
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.taskEngine
import com.shlok.ezer.task.TaskRun.Companion.A11Y_WAIT_MS
import com.shlok.ezer.task.TaskRun.Companion.DISPLAY_RETRY_MS
import com.shlok.ezer.task.TaskRun.Companion.NO_PHONE_HELPER
import com.shlok.ezer.task.TaskRun.Companion.NO_PHONE_HELPER_SHIZUKU
import com.shlok.ezer.task.TaskRun.Companion.NO_PHONE_HELPER_USB
import com.shlok.ezer.task.TaskRun.Companion.SHELL_WAIT_MS
import com.shlok.ezer.task.TaskRun.Companion.TAG
import com.shlok.ezer.task.TaskRun.Companion.WAITING_DISPLAY
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal suspend fun TaskRun.assemblePhone(a: RunAssembly): RunPhone {
    var watcher by a::watcher
    var afterTask by a::afterTask
    var accessGuard by a::accessGuard
    val appAccess = com.shlok.ezer.settings.AppAccessStore.of(service.application)
    val metrics = phoneRuntime.mainScreenMetrics()
    val hooked = env.evalHooks.operatingPace
    val pace = AppPacePlan(hooked ?: FeatureFlags.get(service).operatingPace(), if (hooked == null) FeatureFlags.get(service).appPaceOverrides() else emptyMap())
    val shellUp = MutableStateFlow(true)
    val states = DeviceStateWatcher(service) { id -> phone?.shell?.topTaskId(id) ?: -1 }.also { watcher = it }

    val phoneScreen = LazyPhoneScreen(metrics.widthPixels, metrics.heightPixels,
        listApps = { withContext(Dispatchers.IO) { launchableApps(service.packageManager, service.packageName) } },
        appCopies = {
            phoneServices.hub.shell.value?.let { s ->
                withContext(Dispatchers.IO) { runCatching { AppCopyReader.read(s, launchableApps(service.packageManager, service.packageName)) }.getOrNull() }
            }.orEmpty()
        },
        canShareAudio = true,
        canShareImage = true,
        canShareVideo = true,
        calendarBulkWriter = { events ->
            withContext(Dispatchers.IO) { CalendarBulkWriter.insert(service, events) }
        },
        deviceKey = com.shlok.ezer.cap.phone.DeviceKeys(service)::press,
    ) { connectPhone(a, appAccess, metrics, pace, shellUp, states) }
    val accessedPhone = com.shlok.ezer.core.engine.screen.access.AppAccessScreenPort(
        phoneScreen, appAccess,
        packages = { phone?.screen?.accessPackages().orEmpty() },
        protectedUi = { appAccess.sensitiveUi }, ownPackage = service.packageName,
        windowToken = { ScreenAccessibility.windowGeneration() },
    ).also { accessGuard = it }
    afterTask = phoneScreen.afterTask
    return RunPhone(appAccess, metrics, pace, shellUp, states, phoneScreen, accessedPhone)
}

private suspend fun TaskRun.takePhoneSeat() {
    val before = runState._state.value
    var waiting: TaskState? = null
    service.center.seats.take(key) { holders ->
        val holderConv = holders.firstOrNull()?.let { service.center.byKey(it) }?.conversationId
        val title = holderConv?.let { ConversationOps.of(service).title(it) }
        val held = TaskState.Held(GateReason.waitingSeat(seatWaitCopy(title), holderConv))
        waiting = held
        publish(held)
    }
    if (waiting != null && runState._state.value == waiting) publish(before)
}

internal suspend fun TaskRun.connectPhone(a: RunAssembly, appAccess: com.shlok.ezer.settings.AppAccessStore, metrics: DisplayMetrics, pace: AppPacePlan, shellUp: MutableStateFlow<Boolean>, states: DeviceStateWatcher): AndroidScreen {
    var connection by a::connection
    var mute by a::mute
    var shellDeath by a::shellDeath
    var shellBinder by a::shellBinder
    var dispatcher by a::dispatcher
    val resources = a.resources
    val side = a.side
    if (Build.VERSION.SDK_INT < Prerequisites.MIN_SDK) throw PhoneUnavailable(TaskService.TOO_OLD)
    if (FeatureFlags.get(service).phonePause() != null) throw PhoneUnavailable(S.taskEngine.phoneControlPaused)
    takePhoneSeat()
    val conn = connection ?: phoneServices.sharedShell.acquire().also { connection = it }
    val shell = withTimeoutOrNull(SHELL_WAIT_MS) { conn.shell.filterNotNull().first() }
        ?: run {
            phoneServices.setupPrompt.request(conversationId, runState.runId.value)
            throw PhoneUnavailable(
                when (phoneServices.shellControl.restart) {
                    HelperRestart.UsbCommand, HelperRestart.LocalPort -> NO_PHONE_HELPER_USB
                    HelperRestart.Shizuku -> NO_PHONE_HELPER_SHIZUKU
                    HelperRestart.Wireless, HelperRestart.None -> NO_PHONE_HELPER
                },
            )
        }
    val a11y = AccessibilityRepairEngine.awaitService(ScreenAccessibility.instance, phoneServices.recovery.accessibilityRepair.phase, A11Y_WAIT_MS)
        ?: throw PhoneUnavailable(TaskStatusCopy.accessibilityUnavailable(phoneServices.recovery.accessibility.value.enabled))
    startWatch?.onShell(shell)
    recovery.beginRun(shell, key)
    shellDeath = IBinder.DeathRecipient {
        shellDied = true
        val running = loop
        if (running != null) running.cancel() else job?.cancel()
    }.also { shell.asBinder().linkToDeath(it, 0) }
    shellBinder = shell.asBinder()
    side.launch { conn.shell.map { it != null }.collect { shellUp.value = it } }
    val agentDisplay = LazyAgentDisplay(metrics.widthPixels, metrics.heightPixels, sizeOf = { it.width to it.height }) {
        suspend fun create() = resources.acquire(Dispatchers.IO, AgentDisplay::release) { AgentDisplay(shell, metrics.widthPixels, metrics.heightPixels, metrics.densityDpi, service.getSystemService(DisplayManager::class.java)) }
        try {
            create()
        } catch (e: Exception) {
            if (e is CancellationException || e !is IllegalStateException && e !is RemoteException) throw e
            if (!service.otherRunHasDisplay(this@connectPhone)) throw e
            publish(TaskState.Held(GateReason.queued(WAITING_DISPLAY)))
            while (service.otherRunHasDisplay(this@connectPhone)) delay(DISPLAY_RETRY_MS)
            create()
        }.also { d ->
            activePhoneDisplay = d
            runState._displayId.value = d.displayId
            runState._pipInput.value = PipInputImpl(
                shell,
                d,
                manualControl,
                ::beginScreenControl,
                ::continueAfterPipControl,
                ::releaseScreenControl,
                { pipTargetReady(d.displayId) },
            )
            side.launch {
                // While the user moves the screen with their own finger, every picture counts at once.
                val drawn = d.frames.onceDrawn(
                    blank = { manualControl.state.value == ManualControl.State.Automatic && it.looksEmpty() }, now = SystemClock::elapsedRealtime,
                )
                combine(drawn, runState._appShown.flow) { frame, shown -> frame to shown }.collect { (frame, shown) ->
                    runState.phonePicture = frame
                    if (dispatcher?.surface != WEB) {
                        val allowed = frame.takeIf { a.previewAllowed() }
                        if (dispatcher?.surface != WEB) {
                            runState._frames.value = allowed
                            runState._phoneFrames.value = allowed.takeIf { shown }
                        }
                    }
                }
            }
            side.launch {
                appAccess.state.collect {
                    if (dispatcher?.surface == WEB) return@collect
                    if (!a.previewAllowed()) {
                        runState._frames.value = null
                        runState._phoneFrames.value = null
                    } else if (runState._frames.value == null) runState._frames.value = runState.phonePicture
                }
            }
        }
    }
    val audio = recovery.audioMute(shell, key).also { mute = it }
    val muter = phoneRuntime.appMuter(shell, audio)
    fun claimKey(pkg: String, user: Int?) = if (user == null) pkg else "$pkg@$user"
    fun stillUsed(pkg: String, user: Int?): () -> Boolean = {
        runCatching { if (user == null) shell.displayOfPackage(pkg) else shell.displayOfPackageInUser(pkg, user) }.getOrDefault(-1) >= 0
    }
    val screen = AndroidScreen(
        a11y, shell, agentDisplay, { recovery.markClipHeld(it) },
        clipLock = service.clipLock, checkOtherTasks = true,
        reserve = { pkg -> service.reservePackage(pkg, key, stillUsed(pkg, null)) },
        reserveCopy = { pkg, user -> service.reservePackage(claimKey(pkg, user), key, stillUsed(pkg, user)) },
        appFree = { pkg, user -> service.packageFree(claimKey(pkg, user), key, stillUsed(pkg, user)) },
        awaitApp = { pkg, user, timeoutMs, free ->
            phoneRuntime.waitingForApp(AppLabels.label(service, pkg, user)) { service.awaitPackage(claimKey(pkg, user), key, timeoutMs, free) }
        },
        clipSaved = { original, ours -> recovery.saveClip(original, ours) },
        handedOver = { handoverRef?.handedOver == true },
        typing = { pkg -> pace.of(pkg).typing() },
        onBeforeOpen = muter::beforeOpen,
        notOpened = muter::notOpened,
        appAccess = appAccess,
        shareAudioFile = { path -> phoneRuntime.shareWorkspaceAudio(path) },
        shareImageFile = { path -> shareWorkspaceImage(path) },
        shareVideoFile = { path -> shareWorkspaceVideo(path) },
    )
    val side0 = PhoneSide(shell, a11y, screen, agentDisplay, muter)
    phone = side0
    phoneRuntime.watchTarget(side0, states)
    return screen
}

    internal suspend fun TaskRun.moveTask(taskId: Int, to: Int): Boolean {
        val p = phone ?: return false
        val moved = withContext(Dispatchers.IO) { runCatching { p.shell.moveTask(taskId, to) }.getOrDefault(false) }
        if (moved && to == p.display.current?.displayId) p.screen.awaitContent()
        return moved
    }
    internal suspend fun TaskRun.moveBackToAgent(taskId: Int): Boolean {
        val id = phone?.display?.current?.displayId ?: return false
        return moveTask(taskId, id)
    }

internal suspend fun TaskRun.moveBackTarget(ph: RunPhone, fromMainOnly: Boolean = false): Boolean {
    val p = phone ?: return false
    val displayId = p.display.current?.displayId ?: return false
    val target = p.screen.target.value ?: return true
    return try {
        withContext(Dispatchers.IO) {
            restoreTargetApp(p.screen._target, p.shell, displayId, fromMainOnly, ::moveBackToAgent) { app ->
                try {
                    if (app.userId >= 0) ph.accessedPhone.openAppCopy(app.packageName, app.userId, cold = false)
                    else ph.accessedPhone.openApp(app.packageName, cold = false)
                } catch (e: AppAccessDenied) {
                    ActionResult.Failed(e.code)
                }
            }
        }
    } catch (_: DeadObjectException) {
        false
    } catch (_: RemoteException) {
        throw TargetAppRestoreFailed(target.packageName, "Couldn't check the current task for ${target.packageName}.")
    }
}

internal fun unlockFailureLine(paused: Boolean): String =
    S.taskEngine.deviceLocalUnlockFailed + if (paused) " " + S.taskEngine.deviceLocalUnlockPaused else ""

internal suspend fun TaskRun.assembleGate(ph: RunPhone, side: CoroutineScope): TaskGate {
    val shellUp = ph.shellUp
    val states = ph.states
    val deviceSettings = com.shlok.ezer.settings.DeviceAccessSettings.ofOrNull(service.application)
    val deviceAccess = com.shlok.ezer.device.AndroidDeviceAccess.of(service.application)
    val channels = (service.applicationContext as? com.shlok.ezer.contracts.ChannelTaskAccess.Owner)?.channelTaskAccess
    val unlockAuthorized = taskUnlockAuthorization(provenance.origin, channelPeer,
        unlockEnabled = { deviceSettings?.enabled == true }, channelUnlock = { id -> channels?.unlockCheck(id) })
    fun useLocalUnlock() = (provenance.origin == RunOrigin.Ui || provenance.origin == RunOrigin.Trigger) &&
        deviceSettings?.enabled == true
    var unlockWasLocal = false
    val flags = FeatureFlags.get(service)
    val switchedOff = MutableStateFlow(flags.phonePause() != null)
    side.launch { flags.phonePauseChanges().collect { switchedOff.value = it != null } }
    val taskGate = TaskGate(states.locked, shellUp, switchedOff = switchedOff,
        refreshLocked = states::refresh,
        resumeTimeoutMs = TaskGate.resumeTimeoutFor(provenance.attendance),
        unattendedUnlock = unlockAuthorized?.let { authorized ->
            {
                if (AccessibilityRepairEngine.awaitService(ScreenAccessibility.instance,
                        phoneServices.recovery.accessibilityRepair.phase, A11Y_WAIT_MS) == null) {
                    states.refresh()
                    "accessibility_unavailable"
                } else if (!service.startUnlockGuard()) {
                    states.refresh()
                    "notification_unavailable"
                } else {
                    unlockWasLocal = useLocalUnlock()
                    val result = try {
                        if (unlockWasLocal) deviceAccess.access.unlockLocal(authorized)
                        else deviceAccess.access.unlock(authorized)
                    } catch (e: CancellationException) {
                        service.notifyRelockFailed()
                        throw e
                    } catch (e: Exception) {
                        service.notifyRelockFailed()
                        throw e
                    }
                    if (result.performedUnlock) service.noteTaskUnlock() else service.clearUnlockGuardIfSafe()
                    states.refresh()
                    Log.i(TAG, "${provenance.origin} unlock finished: ${result.status}")
                    result.status
                }
            }
        },
        recoverUnlockFailure = { unlockAuthorized != null },
        onRecoveryFailure = { status -> service.notifyUnlockRecoveryNeeded(conversationId, status) },
        unlockFailureMessage = { status ->
            val local = provenance.origin == RunOrigin.Ui || unlockWasLocal
            val config = deviceSettings?.config?.value
            when {
                status == PhoneAccessEngine.KEYS_REFUSED -> unlockKeysRefusedMessage()
                else -> unlockFailureLine(paused = if (local) config?.localBlocked == true else config?.blocked == true)
            }
        },
        allowVirtualDisplayWhileLocked = {
            deviceSettings?.config?.value?.virtualDisplayWhileLocked == true
        },
    ) {
        moveBackTarget(ph)
    }
    gate = taskGate
    return taskGate
}
