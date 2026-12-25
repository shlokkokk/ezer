package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.DeviceIdentity
import com.shlok.ezer.core.device.DeviceProfile
import com.shlok.ezer.core.device.access.AppAccessState
import com.shlok.ezer.core.device.adb.AdbHosts
import com.shlok.ezer.core.device.adb.LocalPortScan
import com.shlok.ezer.core.device.shell.AccessibilityList
import com.shlok.ezer.core.device.shell.Backoff
import com.shlok.ezer.core.device.shell.BootRestore
import com.shlok.ezer.core.device.shell.BuiltinShellFailure
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.core.device.shell.DevtoolsSocket
import com.shlok.ezer.core.device.shell.HelperHandoff
import com.shlok.ezer.core.device.shell.KeyInjection
import com.shlok.ezer.core.device.shell.PairingCode
import com.shlok.ezer.core.device.shell.PairingScreen
import com.shlok.ezer.core.device.shell.PermissionCommands
import com.shlok.ezer.core.device.shell.PhoneSetupFlow
import com.shlok.ezer.core.device.shell.RecoveryCapability
import com.shlok.ezer.core.device.shell.RecoveryConsent
import com.shlok.ezer.core.device.shell.RecoveryInputs
import com.shlok.ezer.core.device.shell.RecoveryPolicy
import com.shlok.ezer.core.device.shell.RestoreWish
import com.shlok.ezer.core.device.shell.SetupInputs
import com.shlok.ezer.core.device.shell.SetupStep
import com.shlok.ezer.core.device.shell.SuProbe
import com.shlok.ezer.core.device.shell.WirelessDebuggingAutoOn
import com.shlok.ezer.core.device.shell.WirelessDebuggingAvailability
import com.shlok.ezer.core.selfcheck.DeviceFacts
import com.shlok.ezer.core.selfcheck.SelfCheckReport
import com.shlok.ezer.core.selfcheck.SelfCheckRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Feeds hundreds of fixed-seed inputs through old and new device modules by their public interface.
 * Every difference must match an explicitly intended improvement or bug fix.
 */
class DeviceOldNewTest {

    private val intendedDiffs = LinkedHashSet<String>()

    @Test
    fun fixedSeedComparisonAcrossAllPureFunctions() {
        val rng = Random(70707)

        // 1. Phone identity & profiles (80 cases)
        val manufacturers = listOf("Samsung", "Google", "Xiaomi", "Redmi", "OPPO", "OnePlus", "realme", "vivo", "HONOR", "HUAWEI", "Nokia", "")
        val products = listOf("sdk_gphone64_arm64", "sdk_phone_x86", "a54x", "marble")
        val oneUiCodes = listOf("60101", "50100", "bad", null)
        repeat(80) {
            val mfg = manufacturers[rng.nextInt(manufacturers.size)]
            val brand = manufacturers[rng.nextInt(manufacturers.size)]
            val prod = products[rng.nextInt(products.size)]
            val mdl = if (rng.nextBoolean()) "$mfg X${rng.nextInt(100)}" else "Model${rng.nextInt(100)}"
            assertEquals(DeviceIdentity.modelName(mfg, mdl), PhoneIdentityResolver.modelName(mfg, mdl))
            assertEquals(DeviceProfile.family(mfg, brand, prod), PhoneIdentityResolver.family(mfg, brand, prod))

            val props = mapOf(
                "ro.build.version.oneui" to oneUiCodes[rng.nextInt(oneUiCodes.size)],
                "ro.mi.os.version.name" to if (rng.nextBoolean()) "OS2.0.1" else null,
                "ro.miui.ui.version.name" to if (rng.nextBoolean()) "V14.0.5" else null,
            )
            val oldProf = DeviceProfile.resolve(mfg, brand, prod, "Display", "V14.0.5") { props[it] }
            val newProf = PhoneIdentityResolver.resolve(mfg, brand, prod, "Display", "V14.0.5") { props[it] }
            assertEquals(oldProf, newProf)
        }

        // 2. App access (80 cases)
        val pkgs = listOf("com.whatsapp", "com.bank.app", "", "  ", "com.ezer.test")
        repeat(80) {
            val avail = rng.nextInt(5) != 0
            val blocked = if (rng.nextBoolean()) setOf("com.bank.app") else emptySet()
            val share = if (rng.nextBoolean()) setOf("com.bank.app", "com.whatsapp") else emptySet()
            val state = AppAccessState(blocked = blocked, shareAllowed = share, available = avail)
            val pkg = pkgs[rng.nextInt(pkgs.size)]

            val oldDenial = state.denial(pkg)?.code
            val newDenial = AppAccessGuard.denial(state, pkg)?.code
            if (!avail && oldDenial != newDenial && newDenial == AppAccessGuard.CODE_UNAVAILABLE) {
                intendedDiffs += "bug_g_unavailable_app_access"
            } else {
                assertEquals(oldDenial, newDenial)
            }

            val oldShare = state.canShare(pkg)
            val newShare = AppAccessGuard.canShare(state, pkg)
            if (!avail && oldShare && !newShare) {
                intendedDiffs += "bug_g_unavailable_app_access"
            } else {
                assertEquals(oldShare, newShare)
            }
        }

        // 3. Pairing codes, ports, screen readings, hosts, ranges (120 cases)
        val codeInputs = listOf("123456", "123 456", "123-456", "123\u2013456", "12345", "abcdef", "Code 123456", "")
        val hostInputs = listOf("localhost", "localhost.", "127.0.0.1", "[::1]", "::ffff:127.0.0.1", "127.1", "0x7f.0.0.1", "example.com", "8.8.8.8")
        repeat(120) {
            val ci = codeInputs[rng.nextInt(codeInputs.size)]
            assertEquals(PairingCode.normalize(ci), PairingCodeParser.normalize(ci))

            val portStr = rng.nextInt(-10, 70_000).toString()
            assertEquals(PairingCode.port(portStr), PairingCodeParser.port(portStr))

            val h = hostInputs[rng.nextInt(hostInputs.size)]
            val expectedLocal = h in setOf("localhost", "localhost.", "127.0.0.1", "[::1]", "::ffff:127.0.0.1")
            assertEquals(expectedLocal, AdbHostCheck.isOwnAddress(h))

            val rangeTxt = if (rng.nextBoolean()) "${rng.nextInt(500, 35_000)} ${rng.nextInt(35_000, 66_000)}" else "bad"
            assertEquals(LocalPortScan.parseRange(rangeTxt), AdbPortScanner.parseRange(rangeTxt))

            val screenTexts = listOf("123 456", "192.168.1.5:${rng.nextInt(30_000, 50_000)}", "Code 654321")
            assertEquals(PairingScreen.read(screenTexts), PairingScreenParser.read(screenTexts))
        }

        // 4. Quoting, exit codes, accessibility list, su probe, devtools (80 cases)
        val exitSamples = listOf("ok\n__ezer_exit=0\n", "fail\n__ezer_exit=1\n", "abc__ezer_exit=0", "plain", "")
        repeat(80) {
            val s = exitSamples[rng.nextInt(exitSamples.size)]
            val oldCode = PermissionCommands.exitCode(s)
            val newCode = CommandQuoting.exitCode(s)
            if (s == "abc__ezer_exit=0" && oldCode == null && newCode == 0) {
                intendedDiffs += "bug_c_exit_code_no_newline"
            } else {
                assertEquals(oldCode, newCode)
            }

            val rawA11y = "com.talkback/.Svc:com.shlok.ezer/.Old"
            val comp = "com.shlok.ezer/com.shlok.ezer.cap.phone.a11y.ScreenAccessibilityService"
            assertEquals(AccessibilityList.entries(rawA11y), AccessibilityListOps.entries(rawA11y))
            assertEquals(AccessibilityList.contains(rawA11y, comp), AccessibilityListOps.contains(rawA11y, comp))
            assertEquals(AccessibilityList.with(rawA11y, comp), AccessibilityListOps.with(rawA11y, comp))
            assertEquals(AccessibilityList.without(rawA11y, comp), AccessibilityListOps.without(rawA11y, comp))

            val sockName = "webview_devtools_remote_${rng.nextInt(0, 5000)}"
            assertEquals(DevtoolsSocket.pidOf(sockName), DevtoolsSocketHelper.pidOf(sockName))
            val ki = rng.nextInt(0, 5)
            assertEquals(KeyInjection.diagnostics(ki), KeyInjectionDiag.diagnostics(ki))
            val removes = rng.nextBoolean()
            assertEquals(WirelessDebuggingAvailability.missing("0", removes), WirelessMissingCheck.missing("0", removes))
            assertEquals(SuProbe.answer("uid=2000(shell)", false, 2000), SuProbeHelper.answer("uid=2000(shell)", false, 2000))
        }

        // 5. Policies, setup flow, self-check device judge (80 cases)
        val statuses = listOf(
            BuiltinShellStatus.NotPaired,
            BuiltinShellStatus.Connecting,
            BuiltinShellStatus.Running,
            BuiltinShellStatus.Failed(BuiltinShellFailure.ConnectFailed),
            BuiltinShellStatus.Failed(BuiltinShellFailure.WrongCode),
        )
        val mismatches = mutableListOf<String>()
        fun checkEq(label: String, expected: Any?, actual: Any?) {
            if (expected != actual) {
                val msg = "$label: expected=$expected actual=$actual"
                if (mismatches.size < 40 && msg !in mismatches) mismatches += msg
            }
        }

        repeat(80) { iter ->
            val f = rng.nextInt(0, 7)
            checkEq("Backoff($f)", Backoff().delayAfter(f), BackoffDelay.delayAfter(Backoff(), f))

            val st = statuses[rng.nextInt(statuses.size)]
            val ri = RecoveryInputs(rng.nextBoolean(), if (rng.nextBoolean()) true else false, st)
            checkEq("RecoveryPolicy($ri, $f)", RecoveryPolicy.decide(ri, f), RecoveryPolicyEngine.decide(ri, f))

            val si = SetupInputs(
                developerOptions = rng.nextBoolean(),
                wirelessDebugging = if (rng.nextBoolean()) true else false,
                status = st,
                usbDebugging = rng.nextBoolean(),
                accessibility = rng.nextBoolean(),
                accessibilityFirst = rng.nextBoolean(),
            )
            checkEq("SetupFlow($si)", PhoneSetupFlow.view(si), SetupFlowModel.view(si))

            val consent = RecoveryConsent(applied = setOf(RecoveryCapability.RestoreAfterReboot))
            val sdk = rng.nextInt(29, 36)
            val holds = rng.nextBoolean()
            checkEq(
                "BootRestore($sdk,$holds)",
                BootRestore.gate(sdk, consent, holds).name,
                BootRestoreGate.gate(sdk, consent, holds).name,
            )
            val b1 = rng.nextBoolean(); val b2 = rng.nextBoolean(); val b3 = rng.nextBoolean(); val b4 = rng.nextBoolean()
            checkEq(
                "RestoreWish($b1,$b2,$b3,$b4)",
                RestoreWish.of(b1, b2, b3, b4),
                RestoreWishEngine.of(b1, b2, b3, b4),
            )
            val w1 = rng.nextBoolean(); val w2 = rng.nextBoolean(); val w3 = rng.nextBoolean()
            val writes = rng.nextInt(0, 4); val since = rng.nextLong(0, 20_000L)
            checkEq(
                "WirelessAutoOn($w1,$w2,$w3,$writes,$since)",
                WirelessDebuggingAutoOn.decide(w1, w2, w3, null, writes, since),
                WirelessAutoOn.decide(w1, w2, w3, null, writes, since),
            )

            val facts = DeviceFacts("Google", "Pixel 8", "14", rng.nextInt(29, 36), listOf("arm64-v8a"), 8_000_000_000L, 1080, 2400, rng.nextBoolean(), "0.1.67", "68")
            val oldJudge = SelfCheckRunner.judgeDevice(facts)
            val newJudge = SelfCheckEngine.judgeDevice(facts)
            checkEq("SelfCheck.status($iter)", oldJudge.status, newJudge.status)
            checkEq("SelfCheck.advice($iter)", oldJudge.advice, newJudge.advice)
            if (oldJudge.detail != newJudge.detail) intendedDiffs += "selfcheck_device_detail_wording"
            checkEq("SelfCheck.issueTitle($iter)", SelfCheckReport.issueTitle(facts), SelfCheckReportRenderer.issueTitle(facts))
            val uid = rng.nextInt(0, 15_000)
            checkEq("Handoff.callerClass($uid)", HelperHandoff.callerClass(uid), HandoffProtocol.callerClass(uid))
        }
        assertTrue("Mismatches:\n" + mismatches.joinToString("\n"), mismatches.isEmpty())

        assertTrue("Expected Bug G intended diff to be exercised", intendedDiffs.contains("bug_g_unavailable_app_access"))
        assertEquals(0, CommandQuoting.exitCode("abc__ezer_exit=0"))
    }
}
