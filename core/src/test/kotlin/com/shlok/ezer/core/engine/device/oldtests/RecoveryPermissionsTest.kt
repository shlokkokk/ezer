package com.shlok.ezer.core.engine.device.oldtests

import com.shlok.ezer.core.device.*
import com.shlok.ezer.core.device.access.*
import com.shlok.ezer.core.device.adb.*
import com.shlok.ezer.core.device.shell.*
import com.shlok.ezer.core.engine.device.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryPermissionsTest {
    private val pkg = "org.example.app"
    private val ezer = CommandQuoting.accessibilityService(pkg)
    private val other = "com.example.reader/.ReaderService"

    private class Store(initial: RecoveryConsent = RecoveryConsent()) : RecoveryConsentStore {
        override val consent = MutableStateFlow(initial)
        override fun save(consent: RecoveryConsent) { this.consent.value = consent }
    }

    
    private class FakeShell(var a11y: String? = null, val failOn: String? = null, val failAt: Int? = null) : ShellCommandRunner {
        private val PUT_LIST = "settings put secure enabled_accessibility_services "
        private val DELETE_LIST = "settings delete secure enabled_accessibility_services"
        val ran = mutableListOf<String>()
        private var reads = 0

        /** What the given read of the list answers instead of the list. */
        var badRead: ((Int) -> String?)? = null
        override suspend fun exec(command: String): String {
            if (command.startsWith(CommandQuoting.READ_ACCESSIBILITY)) {
                reads++
                return badRead?.invoke(reads) ?: ((a11y ?: "null") + "\n" + if ("echo" in command) CommandQuoting.EXIT_MARK + "0\n" else "")
            }
            val bare = command.substringBefore(" 2>&1;")
            ran += bare
            val code = if (failOn != null && bare.contains(failOn) || ran.size == failAt) 255 else 0
            if (code == 0 && bare.startsWith(PUT_LIST)) a11y = bare.removePrefix(PUT_LIST).trim('\'')
            if (code == 0 && bare == DELETE_LIST) a11y = null
            return (if (code == 0) "" else "Exception occurred\n") + CommandQuoting.EXIT_MARK + code + "\n"
        }
    }

    @Test
    fun accessibilityComponentKeepsTheClassNamespaceWithAnApplicationIdSuffix() {
        assertEquals("com.shlok.ezer/.a11y.EzerAccessibilityService", CommandQuoting.accessibilityService("com.shlok.ezer"))
        assertEquals(
            "com.shlok.ezer.compat/com.shlok.ezer.a11y.EzerAccessibilityService",
            CommandQuoting.accessibilityService("com.shlok.ezer.compat"),
        )
    }

    @Test
    fun commandsAreTheExpectedShellCommands() {
        assertEquals("pm grant $pkg android.permission.WRITE_SECURE_SETTINGS", CommandQuoting.grantWriteSecureSettings(pkg))
        assertEquals("pm revoke $pkg android.permission.WRITE_SECURE_SETTINGS", CommandQuoting.revokeWriteSecureSettings(pkg))
        assertEquals("cmd deviceidle whitelist +$pkg", CommandQuoting.whitelistAdd(pkg))
        assertEquals("cmd deviceidle whitelist -$pkg", CommandQuoting.whitelistRemove(pkg))
        assertEquals(
            listOf("settings put secure enabled_accessibility_services '$other:$ezer'", "settings put secure accessibility_enabled 1"),
            CommandQuoting.writeAccessibility("$other:$ezer"),
        )
        assertEquals(
            listOf("settings delete secure enabled_accessibility_services", "settings put secure accessibility_enabled 0"),
            CommandQuoting.writeAccessibility(""),
        )
    }

    @Test
    fun quotingSurvivesOddCharacters() {
        assertEquals("'a\$b'", CommandQuoting.quote("a\$b"))
        assertEquals("'it'\\''s'", CommandQuoting.quote("it's"))
    }

    @Test
    fun exitCodeParsing() {
        assertEquals(0, CommandQuoting.exitCode("Added: x\n${CommandQuoting.EXIT_MARK}0\n"))
        assertEquals(255, CommandQuoting.exitCode("boom\n${CommandQuoting.EXIT_MARK}255"))
        assertEquals(null, CommandQuoting.exitCode("no marker at all"))
        assertTrue(CommandQuoting.checked("pm grant x y").endsWith("2>&1; echo ${CommandQuoting.EXIT_MARK}\$?"))
    }

    private val all = RecoveryCapability.entries.toSet()
    private val a11y = RecoveryCapability.Accessibility
    private val battery = RecoveryCapability.BatteryWhitelist
    private val restore = RecoveryCapability.RestoreAfterReboot
    private val autoOn = RecoveryCapability.AutoWirelessDebugging

    @Test
    fun turningOnRunsItsCommandsAndRecordsIt() = runTest {
        val shell = FakeShell(a11y = other)
        val store = Store(RecoveryConsent(declined = all))
        val p = RecoveryPermissionsEngine({ shell }, store, pkg)

        assertEquals(PermissionResult.Done, p.set(a11y, true))
        assertEquals(CommandQuoting.writeAccessibility("$other:$ezer"), shell.ran)
        assertEquals(PermissionResult.Done, p.set(battery, true))
        assertEquals(PermissionResult.Done, p.set(restore, true))
        assertEquals(RecoveryConsent(applied = setOf(a11y, battery, restore), declined = setOf(autoOn)), store.consent.value)
        assertTrue(CommandQuoting.whitelistAdd(pkg) in shell.ran)
        assertTrue(CommandQuoting.grantWriteSecureSettings(pkg) in shell.ran)
    }

    @Test
    fun switchOffRevertsOnlyThatOneThingAndRemembersTheChoice() = runTest {
        val shell = FakeShell(a11y = "$other:$ezer")
        val store = Store(RecoveryConsent(applied = setOf(a11y, battery, restore), declined = setOf(autoOn)))
        val p = RecoveryPermissionsEngine({ shell }, store, pkg)

        assertEquals(PermissionResult.Done, p.set(battery, false))
        assertEquals(listOf(CommandQuoting.whitelistRemove(pkg)), shell.ran)
        assertEquals(RecoveryConsent(applied = setOf(a11y, restore), declined = setOf(battery, autoOn)), store.consent.value)

        shell.ran.clear()
        p.set(restore, false)
        assertEquals(listOf(CommandQuoting.revokeWriteSecureSettings(pkg)), shell.ran)

        shell.ran.clear()
        p.set(a11y, false)
        assertEquals(CommandQuoting.writeAccessibility(other), shell.ran)
        assertEquals(RecoveryConsent(declined = all), store.consent.value)
    }

    @Test
    fun withoutRunnerChoicesAreRecordedButNothingRuns() = runTest {
        val store = Store(RecoveryConsent(declined = setOf(a11y)))
        val p = RecoveryPermissionsEngine({ null }, store, pkg)
        assertEquals(PermissionResult.NoRunner, p.set(a11y, true))
        assertTrue(store.consent.value.wants(a11y))
        assertEquals(listOf(a11y, battery, restore, autoOn), store.consent.value.pending)
        assertEquals(PermissionResult.Done, p.set(battery, false))
        assertEquals(RecoveryConsent(declined = setOf(battery)), store.consent.value)
    }

    @Test
    fun withoutRunnerAnAppliedOneCannotBeTurnedOff() = runTest {
        val store = Store(RecoveryConsent(applied = setOf(battery)))
        assertEquals(PermissionResult.NoRunner, RecoveryPermissionsEngine({ null }, store, pkg).set(battery, false))
        assertEquals(RecoveryConsent(applied = setOf(battery)), store.consent.value)
    }

    @Test
    fun failedCommandKeepsTheOldState() = runTest {
        val store = Store(RecoveryConsent(declined = setOf(restore)))
        val p = RecoveryPermissionsEngine({ FakeShell(failOn = "pm grant") }, store, pkg)
        val r = p.set(restore, true)
        assertTrue(r is PermissionResult.Failed)
        assertEquals("still wanted, not given", RecoveryConsent(), store.consent.value)
    }

    
    @Test
    fun failureCarriesTheCommandAndTheSystemReason() = runTest {
        val shell = ShellCommandRunner { cmd ->
            if (cmd.startsWith("pm grant")) {
                "Exception occurred while executing 'grant':\njava.lang.SecurityException: grant blocked by permission monitor\n" +
                    "\tat com.android.server.pm.Foo.bar(Foo.java:1)\n${CommandQuoting.EXIT_MARK}255\n"
            } else "null\n${CommandQuoting.EXIT_MARK}0\n"
        }
        val expected = "${CommandQuoting.grantWriteSecureSettings(pkg)}: Exception occurred while executing 'grant': " +
            "java.lang.SecurityException: grant blocked by permission monitor"
        assertEquals(PermissionResult.Failed(expected), RecoveryPermissionsEngine({ shell }, Store(), pkg).set(restore, true))

        val p = RecoveryPermissionsEngine({ shell }, Store(), pkg)
        assertEquals(PermissionResult.Failed(expected), p.applyPending())
        assertEquals(mapOf(restore to expected, autoOn to expected), p.autoFailed.value)
        assertEquals("exit 1", CommandQuoting.reason("${CommandQuoting.EXIT_MARK}1\n"))
        assertEquals(PermissionResult.Failed("${CommandQuoting.whitelistAdd(pkg)}: connection closed"), RecoveryPermissionsEngine({ ShellCommandRunner { error("connection closed") } }, Store(), pkg).set(battery, true))
    }

    @Test
    fun runnerThatThrowsIsAFailureNotACrash() = runTest {
        val store = Store()
        val p = RecoveryPermissionsEngine({ ShellCommandRunner { error("connection closed") } }, store, pkg)
        assertTrue(p.set(battery, true) is PermissionResult.Failed)
        assertEquals(RecoveryConsent(), store.consent.value)
    }

    @Test
    fun applyPendingTurnsOnUntouchedOnesOnly() = runTest {
        val shell = FakeShell(a11y = other)
        val store = Store(RecoveryConsent(applied = setOf(restore, autoOn), declined = setOf(battery)))
        val p = RecoveryPermissionsEngine({ shell }, store, pkg)

        assertEquals(PermissionResult.Done, p.applyPending())
        assertEquals(CommandQuoting.writeAccessibility("$other:$ezer"), shell.ran)
        assertEquals(RecoveryConsent(applied = setOf(a11y, restore, autoOn), declined = setOf(battery)), store.consent.value)
        assertTrue(p.autoFailed.value.isEmpty())

        shell.ran.clear()
        assertEquals(PermissionResult.Done, p.applyPending())
        assertTrue(shell.ran.isEmpty())
    }

    @Test
    fun applyPendingWithoutRunnerDoesNothing() = runTest {
        val store = Store()
        val p = RecoveryPermissionsEngine({ null }, store, pkg)
        assertEquals(PermissionResult.NoRunner, p.applyPending())
        assertEquals(RecoveryConsent(), store.consent.value)
        assertTrue(p.autoFailed.value.isEmpty())
    }

    @Test
    fun applyPendingRecordsFailuresQuietlyAndClearsThemLater() = runTest {
        var shell = FakeShell(failOn = "deviceidle")
        val store = Store()
        val p = RecoveryPermissionsEngine({ shell }, store, pkg)

        assertTrue(p.applyPending() is PermissionResult.Failed)
        assertEquals(RecoveryConsent(applied = setOf(a11y, restore, autoOn)), store.consent.value)
        assertEquals(setOf(battery), p.autoFailed.value.keys)

        shell = FakeShell()
        assertEquals(PermissionResult.Done, p.applyPending())
        assertEquals(listOf(CommandQuoting.whitelistAdd(pkg)), shell.ran)
        assertTrue(p.autoFailed.value.isEmpty())
    }

    @Test
    fun appliesEachTimeTheHelperBecomesRunning() = runTest {
        val shell = FakeShell()
        val status = MutableStateFlow<BuiltinShellStatus>(BuiltinShellStatus.NotPaired)
        val store = Store(RecoveryConsent(declined = setOf(a11y, restore, autoOn)))
        val p = RecoveryPermissionsEngine({ shell }, store, pkg)
        val job = launch { p.applyWhenRunning(status) }

        runCurrent()
        assertTrue(shell.ran.isEmpty())
        status.value = BuiltinShellStatus.Connecting
        runCurrent()
        assertTrue(shell.ran.isEmpty())

        status.value = BuiltinShellStatus.Running
        runCurrent()
        assertEquals(listOf(CommandQuoting.whitelistAdd(pkg)), shell.ran)

        status.value = BuiltinShellStatus.Connecting
        runCurrent()
        store.save(store.consent.value.copy(applied = emptySet()))
        status.value = BuiltinShellStatus.Running
        runCurrent()
        assertEquals(listOf(CommandQuoting.whitelistAdd(pkg), CommandQuoting.whitelistAdd(pkg)), shell.ran)
        job.cancel()
    }

    @Test
    fun unpairRevokesEverythingThatWasApplied() = runTest {
        val shell = FakeShell(a11y = "$ezer:$other")
        val store = Store(RecoveryConsent(applied = all))
        val p = RecoveryPermissionsEngine({ shell }, store, pkg)

        assertEquals(PermissionResult.Done, p.revokeAll())
        assertEquals(RecoveryConsent(), store.consent.value)
        assertTrue(CommandQuoting.revokeWriteSecureSettings(pkg) in shell.ran)
        assertTrue(CommandQuoting.whitelistRemove(pkg) in shell.ran)
        assertTrue(shell.ran.containsAll(CommandQuoting.writeAccessibility(other)))
    }

    @Test
    fun theTwoSwitchesThatTurnOnWirelessDebuggingShareOnePermission() = runTest {
        val shell = FakeShell()
        val store = Store(RecoveryConsent(applied = setOf(restore, autoOn)))
        val p = RecoveryPermissionsEngine({ shell }, store, pkg)

        assertEquals(PermissionResult.Done, p.set(restore, false))
        assertEquals(emptyList<String>(), shell.ran)
        assertEquals(RecoveryConsent(applied = setOf(autoOn), declined = setOf(restore)), store.consent.value)
        assertEquals(PermissionResult.Done, p.set(autoOn, false))
        assertEquals(listOf(CommandQuoting.revokeWriteSecureSettings(pkg)), shell.ran)
        assertEquals(RecoveryConsent(declined = setOf(restore, autoOn)), store.consent.value)
        shell.ran.clear()
        assertEquals(PermissionResult.Done, p.set(autoOn, true))
        assertEquals(listOf(CommandQuoting.grantWriteSecureSettings(pkg)), shell.ran)
    }

    @Test
    fun unpairRevokesTheSharedPermissionOnce() = runTest {
        val shell = FakeShell()
        val p = RecoveryPermissionsEngine({ shell }, Store(RecoveryConsent(applied = setOf(restore, autoOn))), pkg)
        assertEquals(PermissionResult.Done, p.revokeAll())
        assertEquals(listOf(CommandQuoting.revokeWriteSecureSettings(pkg)), shell.ran)
    }

    @Test
    fun unpairLeavesAloneWhatEzerNeverTurnedOn() = runTest {
        val shell = FakeShell(a11y = "$ezer:$other")
        val p = RecoveryPermissionsEngine({ shell }, Store(), pkg)
        p.revokeAll()
        assertEquals(listOf(CommandQuoting.revokeWriteSecureSettings(pkg)), shell.ran)
    }

    @Test
    fun unpairThenRePairKeepsTheUsersChoices() = runTest {
        val shell = FakeShell(a11y = other)
        val store = Store(RecoveryConsent(applied = setOf(a11y, restore), declined = setOf(battery)))
        val p = RecoveryPermissionsEngine({ shell }, store, pkg)

        p.revokeAll()
        assertEquals(RecoveryConsent(declined = setOf(battery)), store.consent.value)

        shell.ran.clear()
        shell.a11y = other
        assertEquals(PermissionResult.Done, p.applyPending())
        assertEquals(RecoveryConsent(applied = setOf(a11y, restore, autoOn), declined = setOf(battery)), store.consent.value)
        assertFalse(CommandQuoting.whitelistAdd(pkg) in shell.ran)
    }

    @Test
    fun unpairClearsAppliedEvenWithoutRunnerOrOnFailure() = runTest {
        val store = Store(RecoveryConsent(applied = setOf(a11y, restore)))
        assertEquals(PermissionResult.NoRunner, RecoveryPermissionsEngine({ null }, store, pkg).revokeAll())
        assertEquals("a right that is still given stays on record", RecoveryConsent(applied = setOf(a11y, restore)), store.consent.value)

        val store2 = Store(RecoveryConsent(applied = setOf(battery, restore)))
        val shell = FakeShell(failOn = "deviceidle")
        assertTrue(RecoveryPermissionsEngine({ shell }, store2, pkg).revokeAll() is PermissionResult.Failed)
        assertEquals(RecoveryConsent(applied = setOf(battery)), store2.consent.value)
        assertTrue(CommandQuoting.revokeWriteSecureSettings(pkg) in shell.ran)
    }

    @Test
    fun consentHelpers() {
        val fresh = RecoveryConsent()
        assertTrue(RecoveryCapability.entries.all(fresh::wants))
        assertEquals(RecoveryCapability.entries, fresh.pending)

        val c = fresh.chose(battery, false).withApplied(a11y, true)
        assertFalse(c.wants(battery))
        assertTrue(c.isApplied(a11y))
        assertEquals(listOf(restore, autoOn), c.pending)
        assertEquals(fresh, c.chose(battery, true).withApplied(a11y, false))
    }

    @Test
    fun restartAccessibilityRemovesThenAddsBackKeepingOthers() = runTest {
        val shell = FakeShell(a11y = "$other:$ezer:com.example.b/.B")
        val store = Store(RecoveryConsent(applied = setOf(a11y)))
        val p = RecoveryPermissionsEngine({ shell }, store, pkg)

        assertEquals(PermissionResult.Done, p.restartAccessibility(gapMs = 1_000))
        assertEquals(
            CommandQuoting.writeAccessibility("$other:com.example.b/.B") +
                CommandQuoting.writeAccessibility("$other:com.example.b/.B:$ezer"),
            shell.ran,
        )
        assertEquals(RecoveryConsent(applied = setOf(a11y)), store.consent.value)
    }

    @Test
    fun restartAccessibilityWhenEzerIsTheOnlyService() = runTest {
        val shell = FakeShell(a11y = ezer)
        assertEquals(PermissionResult.Done, RecoveryPermissionsEngine({ shell }, Store(), pkg).restartAccessibility(0))
        assertEquals(CommandQuoting.writeAccessibility("") + CommandQuoting.writeAccessibility(ezer), shell.ran)
    }

    @Test
    fun restartAccessibilityAddsItBackWhenMissing() = runTest {
        val shell = FakeShell(a11y = other)
        assertEquals(PermissionResult.Done, RecoveryPermissionsEngine({ shell }, Store(), pkg).restartAccessibility(0))
        assertEquals(CommandQuoting.writeAccessibility("$other:$ezer"), shell.ran)
        assertEquals(PermissionResult.NoRunner, RecoveryPermissionsEngine({ null }, Store(), pkg).restartAccessibility(0))
    }

    @Test
    fun restartAccessibilityStopsWhenRemovalFails() = runTest {
        val shell = FakeShell(a11y = "$other:$ezer", failOn = "enabled_accessibility_services")
        assertTrue(RecoveryPermissionsEngine({ shell }, Store(), pkg).restartAccessibility(0) is PermissionResult.Failed)
        assertEquals("$other:$ezer", shell.a11y)
    }

    @Test
    fun restartAccessibilityRestoresTheListWhenAddingBackFails() = runTest {
        val shell = FakeShell(a11y = "$other:$ezer", failAt = 3)
        assertTrue(RecoveryPermissionsEngine({ shell }, Store(), pkg).restartAccessibility(0) is PermissionResult.Failed)
        assertEquals(
            CommandQuoting.writeAccessibility(other) + CommandQuoting.writeAccessibility("$other:$ezer").first() +
                CommandQuoting.writeAccessibility("$other:$ezer"),
            shell.ran,
        )
        assertEquals("$other:$ezer", shell.a11y)
    }

    private val unreadable = listOf(
        "", "null\n", "cmd: Failure calling service settings: Broken pipe (32)\n${CommandQuoting.EXIT_MARK}32\n",
        "cmd: Failure calling service settings: Broken pipe (32)\n${CommandQuoting.EXIT_MARK}0\n",
        "Exception occurred\n${CommandQuoting.EXIT_MARK}255\n",
    )

    @Test
    fun aListThatCannotBeReadIsNeverWritten() = runTest {
        for (answer in unreadable) {
            val shell = FakeShell(a11y = "$other:$ezer").apply { badRead = { answer } }
            val p = RecoveryPermissionsEngine({ shell }, Store(), pkg)
            assertTrue(answer, p.set(a11y, true) is PermissionResult.Failed)
            assertTrue(answer, p.set(a11y, false) is PermissionResult.Failed)
            assertTrue(answer, p.restartAccessibility(0) is PermissionResult.Failed)
            assertEquals(answer, emptyList<String>(), shell.ran)
            assertEquals(answer, "$other:$ezer", shell.a11y)
        }
    }

    @Test
    fun aRestartPutsTheListBackWhenTheSecondReadFails() = runTest {
        for (answer in unreadable + null) {
            val shell = FakeShell(a11y = "$other:$ezer").apply { badRead = { n -> if (n == 2) answer ?: error("connection closed") else null } }
            assertEquals(PermissionResult.Done, RecoveryPermissionsEngine({ shell }, Store(), pkg).restartAccessibility(0))
            assertEquals("$answer", "$other:$ezer", shell.a11y)
        }
    }

    @Test
    fun anEmptyListIsStillAList() = runTest {
        for (empty in listOf(null, "")) {
            val shell = FakeShell(a11y = empty)
            assertEquals(PermissionResult.Done, RecoveryPermissionsEngine({ shell }, Store(), pkg).set(a11y, true))
            assertEquals(ezer, shell.a11y)
        }
    }

    @Test
    fun theExitCodeIsFoundBehindALineWithoutAnEnd() {
        assertEquals(0, CommandQuoting.exitCode("abc${CommandQuoting.EXIT_MARK}0\n"))
        assertEquals("abc", CommandQuoting.reason("abc${CommandQuoting.EXIT_MARK}1\n"))
    }
}
