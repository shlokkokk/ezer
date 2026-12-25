package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.shell.A11yLoss
import com.shlok.ezer.core.device.shell.A11yObservation
import com.shlok.ezer.core.device.shell.AutoOnBlock
import com.shlok.ezer.core.device.shell.AutoOnGate
import com.shlok.ezer.core.device.shell.AutoOnSkip
import com.shlok.ezer.core.device.shell.BuiltinShellFailure
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.core.device.shell.PermissionResult
import com.shlok.ezer.core.device.shell.RecoveryCapability
import com.shlok.ezer.core.device.shell.RecoveryConsent
import com.shlok.ezer.core.device.shell.RecoveryConsentStore
import com.shlok.ezer.core.device.shell.RecoveryDecision
import com.shlok.ezer.core.device.shell.RecoveryInputs
import com.shlok.ezer.core.device.shell.RecoveryOutcome
import com.shlok.ezer.core.device.shell.RepairOutcome
import com.shlok.ezer.core.device.shell.RepairPhase
import com.shlok.ezer.core.device.shell.RestoreOutcome
import com.shlok.ezer.core.device.shell.RestoreWish
import com.shlok.ezer.core.device.shell.ShellCommandRunner
import com.shlok.ezer.core.device.shell.StopReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Safe shell command quoting and exit-code marker parsing (fixes Bug C: trailing line without newline). */
object CommandQuoting {
    const val WRITE_SECURE_SETTINGS = "android.permission.WRITE_SECURE_SETTINGS"
    const val READ_ACCESSIBILITY = "settings get secure enabled_accessibility_services"
    const val EXIT_MARK = "__ezer_exit="
    private const val A11Y_CLASS = "com.shlok.ezer.cap.phone.a11y.ScreenAccessibilityService"

    fun accessibilityService(pkg: String): String = "$pkg/$A11Y_CLASS"

    fun quote(s: String): String = "'" + s.replace("'", "'\"'\"'") + "'"

    fun checked(command: String): String = "$command; printf '\\n%s%d\\n' $EXIT_MARK $?"

    fun exitCode(output: String): Int? {
        var found: Int? = null
        for (line in output.lines()) {
            val idx = line.lastIndexOf(EXIT_MARK)
            if (idx >= 0) {
                val tail = line.substring(idx + EXIT_MARK.length).trim()
                val code = tail.toIntOrNull()
                if (code != null) found = code
            }
        }
        return found
    }

    fun stripExitMark(output: String): String {
        val lines = output.lines().toMutableList()
        for (i in lines.lastIndex downTo 0) {
            val idx = lines[i].lastIndexOf(EXIT_MARK)
            if (idx >= 0 && lines[i].substring(idx + EXIT_MARK.length).trim().toIntOrNull() != null) {
                val before = lines[i].substring(0, idx)
                if (before.isEmpty()) lines.removeAt(i) else lines[i] = before
                break
            }
        }
        return lines.joinToString("\n").trim()
    }

    fun reason(output: String): String =
        stripExitMark(output).lines().lastOrNull { it.isNotBlank() }?.trim().orEmpty().ifEmpty { "unknown error" }

    fun grantWriteSecureSettings(pkg: String): String =
        checked("pm grant ${quote(pkg)} $WRITE_SECURE_SETTINGS")

    fun revokeWriteSecureSettings(pkg: String): String =
        checked("pm revoke ${quote(pkg)} $WRITE_SECURE_SETTINGS")

    fun whitelistAdd(pkg: String): String =
        checked("dumpsys deviceidle whitelist +${quote(pkg)}")

    fun whitelistRemove(pkg: String): String =
        checked("dumpsys deviceidle whitelist -${quote(pkg)}")

    fun writeAccessibility(list: String): List<String> = listOf(
        checked("settings put secure enabled_accessibility_services ${quote(list)}"),
        checked("settings put secure accessibility_enabled 1"),
    )
}

/** Manipulates Android's colon-separated `enabled_accessibility_services` string safely. */
object AccessibilityListOps {
    fun entries(raw: String?): List<String> {
        val clean = raw?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) } ?: return emptyList()
        return clean.split(':').map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun contains(raw: String?, component: String): Boolean {
        val (pkg, cls) = splitComponent(component) ?: return false
        return entries(raw).any { entry ->
            val (ep, ec) = splitComponent(entry) ?: return@any false
            ep == pkg && expandClass(ep, ec) == expandClass(pkg, cls)
        }
    }

    fun with(raw: String?, component: String): String {
        val list = entries(raw)
        if (contains(raw, component)) return list.joinToString(":")
        return (list + component).joinToString(":")
    }

    fun without(raw: String?, component: String): String {
        val (pkg, cls) = splitComponent(component) ?: return entries(raw).joinToString(":")
        val target = expandClass(pkg, cls)
        return entries(raw).filterNot { entry ->
            val (ep, ec) = splitComponent(entry) ?: return@filterNot false
            ep == pkg && expandClass(ep, ec) == target
        }.joinToString(":")
    }

    private fun splitComponent(c: String): Pair<String, String>? {
        val slash = c.indexOf('/')
        if (slash <= 0 || slash >= c.lastIndex) return null
        return c.substring(0, slash) to c.substring(slash + 1)
    }

    private fun expandClass(pkg: String, cls: String): String =
        if (cls.startsWith(".")) "$pkg$cls" else cls
}

/**
 * Grants and repairs recovery permissions over shell.
 * Fix for Bug B: reads accessibility list with `checked`, requires exit code 0, and never writes if unreadable.
 */
class RecoveryPermissionsEngine(
    private val runner: () -> ShellCommandRunner?,
    private val store: RecoveryConsentStore,
    private val packageName: String,
) {
    private val lock = Mutex()
    private val _autoFailed = MutableStateFlow<Map<RecoveryCapability, String>>(emptyMap())
    val autoFailed: StateFlow<Map<RecoveryCapability, String>> = _autoFailed.asStateFlow()

    suspend fun set(capability: RecoveryCapability, on: Boolean): PermissionResult = lock.withLock {
        val exec = runner() ?: return@withLock PermissionResult.NoRunner
        val res = applyOne(exec, capability, on)
        if (res == PermissionResult.Done) {
            store.save(store.consent.value.withApplied(capability, on))
            _autoFailed.value = _autoFailed.value - capability
        } else if (res is PermissionResult.Failed) {
            _autoFailed.value = _autoFailed.value + (capability to res.detail)
        }
        res
    }

    suspend fun applyPending(): PermissionResult = lock.withLock {
        val exec = runner() ?: return@withLock PermissionResult.NoRunner
        var lastError: PermissionResult.Failed? = null
        for (cap in store.consent.value.pending) {
            when (val res = applyOne(exec, cap, on = true)) {
                PermissionResult.Done -> {
                    store.save(store.consent.value.withApplied(cap, true))
                    _autoFailed.value = _autoFailed.value - cap
                }
                PermissionResult.NoRunner -> return@withLock PermissionResult.NoRunner
                is PermissionResult.Failed -> {
                    _autoFailed.value = _autoFailed.value + (cap to res.detail)
                    lastError = res
                }
            }
        }
        lastError ?: PermissionResult.Done
    }

    suspend fun applyWhenRunning(status: Flow<BuiltinShellStatus>) {
        status.collect { s ->
            if (s == BuiltinShellStatus.Running && store.consent.value.pending.isNotEmpty()) {
                applyPending()
            }
        }
    }

    suspend fun revokeAll(): PermissionResult = lock.withLock {
        val exec = runner() ?: return@withLock PermissionResult.NoRunner
        var lastError: PermissionResult.Failed? = null
        for (cap in store.consent.value.applied.toList()) {
            when (val res = applyOne(exec, cap, on = false)) {
                PermissionResult.Done -> store.save(store.consent.value.withApplied(cap, false))
                PermissionResult.NoRunner -> return@withLock PermissionResult.NoRunner
                is PermissionResult.Failed -> lastError = res
            }
        }
        lastError ?: PermissionResult.Done
    }

    suspend fun restartAccessibility(gapMs: Long): PermissionResult = lock.withLock {
        val exec = runner() ?: return@withLock PermissionResult.NoRunner
        val component = CommandQuoting.accessibilityService(packageName)
        val before = readA11ySafely(exec) ?: return@withLock PermissionResult.Failed("cannot read accessibility services")
        val without = AccessibilityListOps.without(before, component)
        val offRes = runChecked(exec, CommandQuoting.checked("settings put secure enabled_accessibility_services ${CommandQuoting.quote(without)}"))
        if (offRes !is PermissionResult.Done) return@withLock offRes
        delay(gapMs)
        // Re-read after gap so any service enabled during the gap is preserved; fall back to `before` if unreadable.
        val after = readA11ySafely(exec) ?: before
        val restored = AccessibilityListOps.with(after, component)
        runAllChecked(exec, CommandQuoting.writeAccessibility(restored))
    }

    private suspend fun applyOne(exec: ShellCommandRunner, cap: RecoveryCapability, on: Boolean): PermissionResult {
        return when (cap) {
            RecoveryCapability.Accessibility -> {
                val component = CommandQuoting.accessibilityService(packageName)
                val current = readA11ySafely(exec)
                    ?: return PermissionResult.Failed("cannot read accessibility services")
                val updated = if (on) AccessibilityListOps.with(current, component) else AccessibilityListOps.without(current, component)
                if (on) {
                    runAllChecked(exec, CommandQuoting.writeAccessibility(updated))
                } else {
                    runChecked(exec, CommandQuoting.checked("settings put secure enabled_accessibility_services ${CommandQuoting.quote(updated)}"))
                }
            }
            RecoveryCapability.BatteryWhitelist -> {
                val cmd = if (on) CommandQuoting.whitelistAdd(packageName) else CommandQuoting.whitelistRemove(packageName)
                runChecked(exec, cmd)
            }
            RecoveryCapability.RestoreAfterReboot,
            RecoveryCapability.AutoWirelessDebugging,
            -> {
                val need = if (on) true else store.consent.value.applied.any { it != cap && it.writesSecureSettings }
                val cmd = if (need) CommandQuoting.grantWriteSecureSettings(packageName) else CommandQuoting.revokeWriteSecureSettings(packageName)
                runChecked(exec, cmd)
            }
        }
    }

    private suspend fun readA11ySafely(exec: ShellCommandRunner): String? {
        val raw = try {
            exec.exec(CommandQuoting.checked(CommandQuoting.READ_ACCESSIBILITY))
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            return null
        }
        if (CommandQuoting.exitCode(raw) != 0) return null
        return CommandQuoting.stripExitMark(raw)
    }

    private suspend fun runAllChecked(exec: ShellCommandRunner, commands: List<String>): PermissionResult {
        for (cmd in commands) {
            val res = runChecked(exec, cmd)
            if (res != PermissionResult.Done) return res
        }
        return PermissionResult.Done
    }

    private suspend fun runChecked(exec: ShellCommandRunner, command: String): PermissionResult {
        val out = try {
            exec.exec(command)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            return PermissionResult.Failed(t.message ?: t.javaClass.simpleName)
        }
        val code = CommandQuoting.exitCode(out)
        return if (code == 0) PermissionResult.Done else PermissionResult.Failed(CommandQuoting.reason(out))
    }
}

class AccessibilityRepairEngine(
    private val restart: suspend (gapMs: Long) -> PermissionResult,
    private val consent: () -> RecoveryConsent,
    private val direct: () -> Boolean = { false },
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _last = MutableStateFlow<RepairOutcome?>(null)
    val last: StateFlow<RepairOutcome?> = _last.asStateFlow()
    private val _phase = MutableStateFlow(RepairPhase.Idle)
    val phase: StateFlow<RepairPhase> = _phase.asStateFlow()

    suspend fun watch(
        service: StateFlow<A11yObservation>,
        helper: StateFlow<BuiltinShellStatus>,
        unlocked: StateFlow<Boolean> = MutableStateFlow(true),
    ) {
        var attempts = 0
        var gaveUp = false

        combine(service, helper, unlocked) { s, h, u -> Triple(s, h, u) }
            .distinctUntilChanged()
            .collect { (obs, hStatus, isUnlocked) ->
                if (!obs.stuck) {
                    attempts = 0
                    gaveUp = false
                    _phase.value = RepairPhase.Idle
                    return@collect
                }
                if (gaveUp || !isUnlocked || !consent().wants(RecoveryCapability.Accessibility)) return@collect
                if (hStatus != BuiltinShellStatus.Running && !direct()) return@collect

                _phase.value = RepairPhase.Pending
                delay(GRACE_MS)
                if (!service.value.stuck) {
                    _phase.value = RepairPhase.Idle
                    return@collect
                }

                while (attempts < MAX_ATTEMPTS && service.value.stuck) {
                    attempts++
                    _phase.value = RepairPhase.Repairing
                    val res = restart(GAP_MS)
                    _last.value = RepairOutcome(
                        restarted = res == PermissionResult.Done,
                        atMillis = now(),
                        attempts = attempts,
                        error = (res as? PermissionResult.Failed)?.detail,
                    )
                    if (res == PermissionResult.Done) {
                        delay(CONNECT_TIMEOUT_MS)
                        if (!service.value.stuck) {
                            attempts = 0
                            _phase.value = RepairPhase.Idle
                            return@collect
                        }
                    }
                    if (attempts < MAX_ATTEMPTS) {
                        delay(BACKOFF_MS)
                    }
                }
                gaveUp = true
                _phase.value = RepairPhase.Idle
            }
    }

    companion object {
        const val GRACE_MS = 3_000L
        const val MAX_ATTEMPTS = 3
        const val GAP_MS = 250L
        const val BACKOFF_MS = 2_000L
        const val CONNECT_TIMEOUT_MS = 5_000L
        const val WORST_CASE_MS = GRACE_MS + MAX_ATTEMPTS * (GAP_MS + CONNECT_TIMEOUT_MS + BACKOFF_MS)

        suspend fun <T : Any> awaitService(
            service: StateFlow<T?>,
            phase: StateFlow<RepairPhase>,
            baseMs: Long,
            capMs: Long = WORST_CASE_MS,
        ): T? {
            service.value?.let { return it }
            val waitMs = if (phase.value == RepairPhase.Idle) baseMs else capMs
            return kotlinx.coroutines.withTimeoutOrNull(waitMs) {
                service.first { it != null }
            }
        }
    }
}

object RecoveryPolicyEngine {
    const val MAX_ATTEMPTS = 5
    const val BASE_DELAY_MS = 2_000L
    const val MAX_DELAY_MS = 30_000L

    fun backoffMs(attempt: Int): Long {
        if (attempt <= 0) return BASE_DELAY_MS
        val shift = (attempt - 1).coerceAtMost(10)
        return (BASE_DELAY_MS shl shift).coerceAtMost(MAX_DELAY_MS)
    }

    fun decide(inputs: RecoveryInputs, attempts: Int): RecoveryDecision {
        if (inputs.status == BuiltinShellStatus.Running) return RecoveryDecision.Healthy
        if (!inputs.paired) return RecoveryDecision.Stop(StopReason.NotPaired)
        if (inputs.status == BuiltinShellStatus.NotPaired) return RecoveryDecision.Stop(StopReason.NotPaired)
        if (inputs.wirelessDebugging == false) return RecoveryDecision.Stop(StopReason.WirelessDebuggingOff)
        return when (val s = inputs.status) {
            BuiltinShellStatus.Running -> RecoveryDecision.Healthy
            BuiltinShellStatus.NotPaired -> RecoveryDecision.Stop(StopReason.NotPaired)
            BuiltinShellStatus.WirelessDebuggingOff -> RecoveryDecision.Stop(StopReason.WirelessDebuggingOff)
            BuiltinShellStatus.Connecting ->
                if (attempts >= MAX_ATTEMPTS) RecoveryDecision.Stop(StopReason.OutOfAttempts)
                else RecoveryDecision.Wait(backoffMs(attempts))
            is BuiltinShellStatus.Failed -> {
                val retryable = s.reason in setOf(
                    BuiltinShellFailure.ConnectFailed,
                    BuiltinShellFailure.HelperStartFailed,
                    BuiltinShellFailure.ShizukuBindFailed,
                    BuiltinShellFailure.Unknown,
                )
                if (!retryable) RecoveryDecision.Stop(StopReason.NeedsUser)
                else if (attempts >= MAX_ATTEMPTS) RecoveryDecision.Stop(StopReason.OutOfAttempts)
                else RecoveryDecision.Try(backoffMs(attempts))
            }
        }
    }

    suspend fun recover(
        inputs: suspend () -> RecoveryInputs,
        attempt: suspend () -> Unit,
        sleep: suspend (Long) -> Unit,
    ): RecoveryOutcome {
        var count = 0
        while (true) {
            when (val d = decide(inputs(), count)) {
                RecoveryDecision.Healthy -> return RecoveryOutcome(true, count, null)
                is RecoveryDecision.Stop -> return RecoveryOutcome(false, count, d.reason)
                is RecoveryDecision.Wait -> sleep(d.delayMs)
                is RecoveryDecision.Try -> {
                    count++
                    sleep(d.delayMs)
                    attempt()
                }
            }
        }
    }
}

object BootRestoreGate {
    const val MIN_SDK = 31

    enum class Gate { Act, Skip, PermissionMissing }

    fun gate(sdkInt: Int, consent: RecoveryConsent, holdsPermission: Boolean): Gate {
        if (sdkInt < MIN_SDK || !consent.wants(RecoveryCapability.RestoreAfterReboot)) return Gate.Skip
        return if (holdsPermission) Gate.Act else Gate.PermissionMissing
    }
}

object RestoreWishEngine {
    const val REVIVE = 1
    const val ACCESSIBILITY = 2

    fun fromFlags(flags: Int): RestoreWish = RestoreWish(
        revive = (flags and REVIVE) != 0,
        accessibility = (flags and ACCESSIBILITY) != 0,
    )

    fun of(
        capsuleAlways: Boolean,
        taskRunning: Boolean,
        accessibilityWanted: Boolean,
        accessibilityOn: Boolean,
    ): RestoreWish = RestoreWish(
        revive = capsuleAlways || taskRunning || accessibilityOn,
        accessibility = accessibilityWanted && accessibilityOn,
    )
}

class RestoreWishSenderEngine<T : Any>(private val send: (T, RestoreWish) -> Boolean) {
    private val lock = Any()
    private var lastTarget: T? = null
    private var lastWish: RestoreWish? = null

    fun update(current: T?, wish: RestoreWish) = synchronized(lock) {
        if (current == null) {
            lastTarget = null
            lastWish = null
            return@synchronized
        }
        if (current === lastTarget && wish == lastWish) return@synchronized
        if (send(current, wish)) {
            lastTarget = current
            lastWish = wish
        }
    }
}

class HelperRestorePolicyEngine(
    private val maxAttempts: Int = MAX_ATTEMPTS,
    private val windowMs: Long = WINDOW_MS,
) {
    enum class Decision { Restore, NotWanted, ForceStopped, AppBack, BackedOff }
    data class Report(val lastRestoredAtMs: Long, val recent: Int, val gaveUpAtMs: Long)

    private val lock = Any()
    private val timestamps = ArrayDeque<Long>()
    private var lastRestoredAt = 0L
    private var gaveUpAt = 0L

    fun decide(wish: RestoreWish, appBack: Boolean, now: Long, forceStopped: Boolean = false): Decision = synchronized(lock) {
        if (!wish.revive && !wish.accessibility) return@synchronized Decision.NotWanted
        if (forceStopped) return@synchronized Decision.ForceStopped
        if (appBack) return@synchronized Decision.AppBack
        while (timestamps.isNotEmpty() && now - timestamps.first() > windowMs) {
            timestamps.removeFirst()
        }
        if (timestamps.size >= maxAttempts) {
            if (gaveUpAt == 0L) gaveUpAt = now
            return@synchronized Decision.BackedOff
        }
        timestamps.addLast(now)
        lastRestoredAt = now
        Decision.Restore
    }

    fun report(now: Long): Report = synchronized(lock) {
        while (timestamps.isNotEmpty() && now - timestamps.first() > windowMs) {
            timestamps.removeFirst()
        }
        Report(lastRestoredAt, timestamps.size, gaveUpAt)
    }

    companion object {
        const val GRACE_MS = 8_000L
        const val MAX_ATTEMPTS = 3
        const val WINDOW_MS = 600_000L
    }
}

object A11yStartCheckEngine {
    const val CONNECT_WAIT_MS = 5_000L

    fun loss(initial: A11yObservation, connectedSoon: Boolean, expected: Boolean): A11yLoss? {
        if (!expected) return null
        if (!initial.enabled) return A11yLoss.Removed
        return if (!initial.connected && !connectedSoon) A11yLoss.Unbound else null
    }
}

/**
 * Switches wireless debugging on automatically when permitted and on Wi-Fi.
 * Fix for Bug D: uses monotonic clock by default so setting the phone clock back does not extend waits.
 */
class WirelessAutoOn(
    private val wants: () -> Boolean,
    private val canWrite: () -> Boolean,
    private val read: () -> Boolean?,
    private val write: () -> Boolean,
    private val usable: () -> Boolean = { true },
    private val now: () -> Long = { System.nanoTime() / 1_000_000L },
    private val settleMs: Long = 3_000L,
    private val pollMs: Long = 250L,
) {
    private val _blocked = MutableStateFlow<AutoOnBlock?>(null)
    val blocked: StateFlow<AutoOnBlock?> = _blocked.asStateFlow()

    @Volatile
    var refusal: String? = null
        private set

    @Volatile
    var writing: Boolean = false
        private set

    private var writes = 0
    private var lastWriteAt = 0L

    fun gate(wifi: Boolean): AutoOnGate = decide(
        wants = wants(),
        canWrite = canWrite(),
        wifi = wifi,
        blocked = _blocked.value,
        writes = writes,
        sinceLastMs = if (lastWriteAt == 0L) Long.MAX_VALUE else (now() - lastWriteAt).coerceAtLeast(0L),
        usable = usable(),
    )

    suspend fun turnOn(): Boolean {
        if (_blocked.value != null) return false
        if (writes >= MAX_WRITES) {
            _blocked.value = AutoOnBlock.GaveUp
            return false
        }
        writing = true
        return try {
            val ok = try {
                write()
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                refusal = t.message ?: t.javaClass.simpleName
                _blocked.value = AutoOnBlock.Refused
                return false
            }
            if (!ok) {
                _blocked.value = AutoOnBlock.Refused
                return false
            }
            writes++
            lastWriteAt = now()
            val deadline = now() + settleMs
            while (now() < deadline) {
                if (read() == false) {
                    _blocked.value = AutoOnBlock.NotAllowedHere
                    return false
                }
                delay(pollMs)
            }
            read() != false
        } finally {
            writing = false
        }
    }

    fun reset() {
        _blocked.value = null
        refusal = null
        writes = 0
        lastWriteAt = 0L
    }

    companion object {
        const val MAX_WRITES = 3
        private const val BASE_GAP_MS = 10_000L
        private const val MAX_GAP_MS = 300_000L

        fun gapAfter(writes: Int): Long {
            if (writes <= 0) return 0L
            val shift = (writes - 1).coerceAtMost(8)
            return (BASE_GAP_MS shl shift).coerceAtMost(MAX_GAP_MS)
        }

        fun decide(
            wants: Boolean,
            canWrite: Boolean,
            wifi: Boolean,
            blocked: AutoOnBlock?,
            writes: Int,
            sinceLastMs: Long,
            usable: Boolean = true,
        ): AutoOnGate = when {
            !wants -> AutoOnGate.Skip(AutoOnSkip.Declined)
            !canWrite -> AutoOnGate.Skip(AutoOnSkip.NoPermission)
            !usable -> AutoOnGate.Skip(AutoOnSkip.Unsupported)
            blocked != null -> AutoOnGate.Skip(AutoOnSkip.Blocked)
            writes >= MAX_WRITES -> AutoOnGate.Skip(AutoOnSkip.Blocked)
            !wifi -> AutoOnGate.Skip(AutoOnSkip.NoWifi)
            else -> {
                val gap = gapAfter(writes)
                if (sinceLastMs < gap) AutoOnGate.Wait(gap - sinceLastMs) else AutoOnGate.Act
            }
        }
    }
}
