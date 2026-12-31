package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.core.device.shell.PermissionResult
import com.shlok.ezer.core.device.shell.RecoveryCapability
import com.shlok.ezer.core.device.shell.RecoveryConsent
import com.shlok.ezer.core.device.shell.RecoveryConsentStore
import com.shlok.ezer.core.device.shell.ShellCommandRunner
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Gives Ezer the rights it needs to repair itself, one command at a time, and takes them back. */
class RecoveryPermissionsEngine(
    private val runner: () -> ShellCommandRunner?,
    private val store: RecoveryConsentStore,
    packageName: String,
) {
    private val pkg = packageName
    private val service = CommandQuoting.accessibilityService(packageName)
    private val oneAtATime = Mutex()
    private val _autoFailed = MutableStateFlow<Map<RecoveryCapability, String>>(emptyMap())
    /** Why a right could not be given without the user asking for it. */
    val autoFailed: StateFlow<Map<RecoveryCapability, String>> = _autoFailed.asStateFlow()

    suspend fun set(capability: RecoveryCapability, on: Boolean): PermissionResult = oneAtATime.withLock {
        val shell = runner()
        when {
            on -> {
                save { it.chose(capability, true) }
                if (shell == null) PermissionResult.NoRunner else apply(shell, capability)
            }
            shell == null && !store.consent.value.isApplied(capability) -> {
                save { it.chose(capability, false) }
                forgetFailure(capability)
                PermissionResult.Done
            }
            shell == null -> PermissionResult.NoRunner
            else -> takeBack(shell, capability) { it.chose(capability, false).withApplied(capability, false) }
        }
    }

    suspend fun applyPending(): PermissionResult = oneAtATime.withLock {
        val shell = runner() ?: return@withLock PermissionResult.NoRunner
        firstProblem(store.consent.value.pending.map { c -> apply(shell, c).also { remember(c, it) } })
    }

    suspend fun applyWhenRunning(status: Flow<BuiltinShellStatus>) {
        status.distinctUntilChanged().collect { if (it == BuiltinShellStatus.Running) applyPending() }
    }

    /** Takes every right on record back, and the permission to write settings in any case. Without a shell nothing is forgotten. */
    suspend fun revokeAll(): PermissionResult = oneAtATime.withLock {
        val shell = runner() ?: return@withLock PermissionResult.NoRunner
        val results = ArrayList<PermissionResult>()
        for (c in store.consent.value.applied) {
            if (!c.writesSecureSettings) results += takeBack(shell, c) { it.withApplied(c, false) }
        }
        val sharing = RecoveryCapability.entries.filter { it.writesSecureSettings }
        results += takeBack(shell, sharing.first(), evenIfShared = true) { sharing.fold(it) { all, c -> all.withApplied(c, false) } }
        _autoFailed.value = emptyMap()
        firstProblem(results)
    }

    /** The user switched our service off or on in the system settings. That choice holds until the user changes it. */
    suspend fun accessibilitySwitchedByUser(on: Boolean) = oneAtATime.withLock {
        val c = RecoveryCapability.Accessibility
        save { it.chose(c, on).withApplied(c, on) }
        forgetFailure(c)
    }

    /**
     * Takes our service out of the list and puts it back after [gapMs]. Once it is out, neither a cancel nor a broken
     * read may leave it out. The list is read again after the gap, so a service switched on meanwhile is kept.
     */
    suspend fun restartAccessibility(gapMs: Long): PermissionResult = oneAtATime.withLock {
        val shell = runner() ?: return@withLock PermissionResult.NoRunner
        val before = readList(shell) ?: return@withLock UNREADABLE
        if (!AccessibilityListOps.contains(before, service)) return@withLock writeList(shell, AccessibilityListOps.with(before, service))
        withContext(NonCancellable) {
            val out = writeList(shell, AccessibilityListOps.without(before, service))
            if (out == PermissionResult.Done) delay(gapMs)
            val now = readList(shell) ?: before
            val back = writeList(shell, AccessibilityListOps.with(now, service))
            // One more try with the list of before: our service must not stay out because of one failed command.
            if (out != PermissionResult.Done) return@withContext out
            if (back != PermissionResult.Done) writeList(shell, before)
            back
        }
    }

    private suspend fun apply(shell: ShellCommandRunner, capability: RecoveryCapability): PermissionResult {
        val result = when (capability) {
            RecoveryCapability.Accessibility -> {
                val list = readList(shell)
                if (list == null) UNREADABLE else writeList(shell, AccessibilityListOps.with(list, service))
            }
            RecoveryCapability.BatteryWhitelist -> run(shell, listOf(CommandQuoting.whitelistAdd(pkg)))
            else -> run(shell, listOf(CommandQuoting.grantWriteSecureSettings(pkg)))
        }
        if (result == PermissionResult.Done) {
            save { it.withApplied(capability, true) }
            forgetFailure(capability)
        }
        return result
    }

    private suspend fun takeBack(
        shell: ShellCommandRunner,
        capability: RecoveryCapability,
        evenIfShared: Boolean = false,
        change: (RecoveryConsent) -> RecoveryConsent,
    ): PermissionResult {
        val result = when (capability) {
            RecoveryCapability.Accessibility -> {
                val list = readList(shell)
                if (list == null) UNREADABLE else writeList(shell, AccessibilityListOps.without(list, service))
            }
            RecoveryCapability.BatteryWhitelist -> run(shell, listOf(CommandQuoting.whitelistRemove(pkg)))
            else -> if (!evenIfShared && sharedRightInUse(except = capability)) PermissionResult.Done
            else run(shell, listOf(CommandQuoting.revokeWriteSecureSettings(pkg)))
        }
        if (result == PermissionResult.Done) {
            save(change)
            forgetFailure(capability)
        }
        return result
    }

    private fun sharedRightInUse(except: RecoveryCapability): Boolean =
        RecoveryCapability.entries.any { it != except && it.writesSecureSettings && store.consent.value.isApplied(it) }

    private suspend fun readList(shell: ShellCommandRunner): String? =
        ask(shell, CommandQuoting.READ_ACCESSIBILITY).getOrNull()?.let(AccessibilityListOps::read)

    private suspend fun writeList(shell: ShellCommandRunner, list: String) = run(shell, CommandQuoting.writeAccessibility(list))

    private suspend fun run(shell: ShellCommandRunner, commands: List<String>): PermissionResult {
        for (command in commands) {
            val output = ask(shell, command).getOrElse { return PermissionResult.Failed("$command: ${it.message ?: it.javaClass.simpleName}") }
            if (CommandQuoting.exitCode(output) != 0) return PermissionResult.Failed("$command: ${CommandQuoting.reason(output)}")
        }
        return PermissionResult.Done
    }

    private suspend fun ask(shell: ShellCommandRunner, command: String): Result<String> = try {
        Result.success(shell.exec(CommandQuoting.checked(command)))
    } catch (e: Exception) {
        passOnCancel(e)
        Result.failure(e)
    }

    private fun save(change: (RecoveryConsent) -> RecoveryConsent) {
        val now = store.consent.value
        val next = change(now)
        if (next != now) store.save(next)
    }

    private fun remember(capability: RecoveryCapability, result: PermissionResult) {
        if (result is PermissionResult.Failed) _autoFailed.value += capability to result.detail else forgetFailure(capability)
    }

    private fun forgetFailure(capability: RecoveryCapability) {
        _autoFailed.value -= capability
    }

    private fun firstProblem(results: List<PermissionResult>): PermissionResult =
        results.firstOrNull { it != PermissionResult.Done } ?: PermissionResult.Done

    private companion object {
        val UNREADABLE = PermissionResult.Failed("could not read the list of accessibility services, nothing was changed")
    }
}
