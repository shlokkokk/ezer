package com.shlok.ezer.cap.phone.setup

import com.shlok.ezer.core.engine.device.RestoreWishEngine
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.cap.phone.shell.HelperHub
import com.shlok.ezer.core.device.shell.A11yObservation
import com.shlok.ezer.core.device.shell.RecoveryCapability
import com.shlok.ezer.core.device.shell.RecoveryConsent
import com.shlok.ezer.core.device.shell.RestoreWish
import com.shlok.ezer.core.engine.device.RestoreWishSenderEngine
import com.shlok.ezer.shell.IEzerShell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch

class RestoreWishSync(
    private val hub: HelperHub,
    
    private val capsuleAlways: Flow<Boolean>,
    private val taskRunning: Flow<Boolean>,
    private val consent: Flow<RecoveryConsent>,
    private val accessibility: Flow<A11yObservation>,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sender = RestoreWishSenderEngine<IEzerShell> { shell, wish ->
        runCatching { shell.setRestoreWish(RestoreWishEngine.flags(wish)) }
            .onFailure { EzerLog.w(TAG, "cannot hand the restore wish to the helper", it) }
            .isSuccess
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun start() {
        var lastOn: Boolean? = null
        val accessibilityOn = accessibility.map { it.enabled }.distinctUntilChanged().mapLatest { on ->
            if (!on && lastOn == true) delay(OFF_SETTLE_MS)
            lastOn = on
            on
        }
        val wishes = combine(capsuleAlways, taskRunning, consent, accessibilityOn) { always, busy, c, on ->
            RestoreWishEngine.of(always, busy, c.wants(RecoveryCapability.Accessibility), on)
        }.distinctUntilChanged()
        scope.launch { combine(hub.shell, wishes, ::Pair).collect { (shell, wish) -> sender.update(shell, wish) } }
    }

    private companion object {
        const val TAG = "EzerRestoreWish"
        const val OFF_SETTLE_MS = 3_000L
    }
}
