package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.CredentialKind
import com.shlok.ezer.core.device.DeviceCredential
import com.shlok.ezer.core.device.DeviceIdentity
import com.shlok.ezer.core.device.DeviceProfile
import com.shlok.ezer.core.device.VendorFamily
import com.shlok.ezer.core.device.access.AppAccessDenied
import com.shlok.ezer.core.device.access.AppAccessState
import com.shlok.ezer.core.device.adb.AdbIdentity
import com.shlok.ezer.core.device.adb.AdbPairing
import com.shlok.ezer.core.device.adb.AdbPairingException
import com.shlok.ezer.core.device.adb.AdbTls
import com.shlok.ezer.core.device.adb.LocalPortScan
import com.shlok.ezer.core.device.shell.*
import com.shlok.ezer.core.selfcheck.Advice
import com.shlok.ezer.core.selfcheck.CheckResult
import com.shlok.ezer.core.selfcheck.CheckStatus
import com.shlok.ezer.core.selfcheck.DeviceFacts
import com.shlok.ezer.core.selfcheck.SelfCheck
import com.shlok.ezer.core.selfcheck.SelfCheckDiagnostics
import com.shlok.ezer.core.selfcheck.SelfCheckReport
import com.shlok.ezer.core.selfcheck.SelfCheckRunner
import com.shlok.ezer.core.selfcheck.SelfCheckState
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

/** Everything that only decides or formats: old and new get the same few thousand inputs. */
class DeviceOldNewTest {
    private val r = Random(70_707)

    private fun <T> one(of: List<T>): T = of[r.nextInt(of.size)]
    private fun <T> one(vararg of: T): T = of[r.nextInt(of.size)]
    private fun flag() = r.nextBoolean()
    private fun words(from: List<String>, most: Int, glue: String = "") = List(r.nextInt(most + 1)) { one(from) }.joinToString(glue)

    @Test
    fun `phones are recognized as before`() {
        val d = Differences("phones", "a One UI number below 1.0 is no version", "EMUI by its short name")
        val makers = listOf("Samsung", " samsung ", "Google", "Xiaomi", "Redmi", "POCO", "OPPO", "OnePlus", "realme", "vivo", "iQOO", "HONOR", "HUAWEI", "Nokia", "", null, "Xiaomi Inc.", "notgoogle", "samsung-x")
        val versions = listOf(
            "OS2.0.1", "OS1", "V14.0.5", "V140", "14", "MIUI 13", "60101", "50100", "9999", "70000", "OriginOS 4", "OriginOS Ocean", "OriginOS", "Ocean 3",
            "EmotionUI_11.0.0", "4.2.0", " ", "", null, "V12", "13.1", "MagicOS 8.0", "realme UI 5.0", "RealmeUI 5.0", "RealmeUI-4", "realmeui_3.1", "MIUI-12", "ColorOS-_ 9", "HyperOS1.0", "OxygenOS", "EMUI 12", "HarmonyOS 3.0", "MagicOS_7", "x15.0", "15-1", "HyperOS 2", "ColorOS 14", "OxygenOS 13.1", "V816.0.1", "100.2", "1 2",
        )
        val keys = listOf(
            "ro.build.version.oneui", "ro.mi.os.version.name", "ro.miui.ui.version.name", "ro.build.version.realmeui", "ro.oxygen.version",
            "ro.build.version.oplusrom.display", "ro.product.version", "ro.build.version.oplusrom", "ro.build.version.opporom", "ro.honor.version.magic",
            "ro.build.version.magic", "ro.build.magic.version", "ro.build.version.magicos", "ro.vivo.os.build.display.id", "hw_sc.build.platform.version", "ro.build.version.emui",
        )
        repeat(6_000) {
            val (maker, brand) = one(makers) to one(makers)
            val product = one("sdk_gphone64_arm64", "sdk_phone_x86", "a54x", null, "SDK_GPHONE", " sdk_gphone1")
            d.same("family", DeviceProfile.family(maker, brand, product), PhoneIdentityResolver.family(maker, brand, product), listOf(maker, brand, product))
            val props = keys.associateWith { if (r.nextInt(3) == 0) one(versions) else null }
            val display = one(versions).orEmpty()
            val build = one(versions).orEmpty()
            val old = DeviceProfile.resolve(maker, brand, product, display, build, props::get)
            val new = PhoneIdentityResolver.resolve(maker, brand, product, display, build, props::get)
            d.same("profile", old, new, listOf(maker, brand, product, display, build, props.filterValues { it != null })) {
                when {
                    old.skinMajor == 0 && new.skin == null -> "a One UI number below 1.0 is no version"
                    old.skinVersion.orEmpty().startsWith("EMUI") && old == new.copy(skinMajor = null) -> "EMUI by its short name"
                    else -> null
                }
            }
            if (old == new) d.same("rom", old.rom, PhoneIdentityResolver.formatRom(old), old)
            val model = one("X1", "samsung S24", "SAMSUNG", "", " a ", "Pixel 8")
            d.same("model", DeviceIdentity.modelName(maker.orEmpty(), model), PhoneIdentityResolver.modelName(maker.orEmpty(), model), listOf(maker, model))
        }
        assertEquals(VendorFamily.entries.toSet(), makers.map { PhoneIdentityResolver.family(it, null) }.toSet())
        d.check()
    }

    @Test
    fun `only what is known to be allowed is allowed`() {
        val own = AppAccessState(blocked = setOf("com.a", "com.b"), shareAllowed = setOf("com.b"))
        fun code(state: AppAccessState, app: String?) = state.denial(app)?.code
        assertEquals(listOf("app_blocked", "app_blocked", null, "app_access_unverified", "app_access_unverified"), listOf("com.a", "com.b", "com.c", "  ", null).map { code(own, it) })
        assertEquals(listOf(null, null), listOf("com.a", null).map { code(AppAccessState(), it) })
        assertEquals(listOf(false, true, true), listOf("com.a", "com.b", "com.c").map(own::canShare))
        val unreadable = own.copy(available = false)
        assertEquals(List(3) { "app_access_unreadable" }, listOf("com.a", "com.c", null).map { code(unreadable, it) })
        assertEquals(List(3) { false }, listOf("com.a", "com.b", "com.c").map(unreadable::canShare))
        assertEquals("com.a", own.denial("com.a")?.packageName)
        for (code in listOf("app_blocked", "app_access_unverified", "app_access_protected", "app_access_unreadable")) assertEquals(true, AppAccessDenied.isAppAccessCode(code))
        for (code in listOf("app_access", "blocked", "app_blocked2", "")) assertEquals(false, AppAccessDenied.isAppAccessCode(code))
    }

    @Test
    fun `codes, ports, windows, hosts and ranges are read as before`() {
        val d = Differences("reading", "digits of other scripts in the pairing window", "an address with a leading zero is refused")
        val bits = listOf("1", "2", "23", "456", " ", "-", "\u2013", "\u2014", "\uFF0D", "\u2212", "\u0663", "\uFF15", "a", "\u00a0", "\t", "\n", "123456", "0")
        val lines = listOf(
            "123 456", "654321", "123-456", "Code 123456", "20241024", "IP 192.168.1.5:4000", "192.168.1.5:4000", "192.168.1.6:4000", "192.168.1.5:4001", "300.1.1.1:4000",
            "[fe80::1%wlan0]:4000", "[::1]:4002", "[1.2.3.4]:4000", "1.2.3.4:0", "1.2.3.4:70000", "1.2.3.4:4000.", "a1.2.3.4:4000", "1.2.3.4:4000 5.6.7.8:4001", "", "\u0661\u0662\u0663\u0664\u0665\u0666",
            "1.2.3.4:400000", "01.2.3.4:4000", "[g::1]:4000", "[::]:4000", "12:30", "1.2.3:4000", "(1.2.3.4:4000)", "1.2.3.4:4000\n123456", "1 2 3 4 5 6", "::1:4000", "[1::2::3]:4000",
        )
        val statuses = statuses()
        repeat(4_000) {
            val text = words(bits, 6)
            d.same("code", PairingCode.normalize(text), PairingCodeParser.normalize(text), text)
            val port = one(r.nextInt(-10, 70_000).toString(), " 80 ", "+80", "08", "", "a", "65535", "65536", "0", "\u0668\u0660", "99999999999")
            d.same("port", PairingCode.port(port), PairingCodeParser.port(port), port)
            val window = List(r.nextInt(4)) { one(lines) }
            val old = PairingScreen.read(window)
            val new = PairingScreenParser.read(window)
            d.same("window", old, new, window) { "digits of other scripts in the pairing window".takeIf { window.any { l -> l.any { it in '\u0661'..'\u0669' } } } }
            val status = one(statuses)
            val tried = if (flag()) setOf("123456") else emptySet()
            val found = flag()
            d.same("attempt", PairingScreen.attempt(old, found, status, tried), PairingScreenParser.attempt(old, found, status, tried), listOf(old, found, status, tried))
            val range = one("${r.nextInt(500, 40_000)} ${r.nextInt(500, 70_000)}", "bad", "1024\t1024", " 32768   60999\n", "1 2 3", "", null, "a 3000", "32768", "-5 60000", "+2000 3000")
            d.same("range", LocalPortScan.parseRange(range), AdbPortScanner.parseRange(range), range)
        }
        val hosts = listOf(
            "localhost", "LOCALHOST", "localhost.", "127.0.0.1", "127.8.9.1", "[::1]", "::1", "::ffff:127.0.0.1", "[::ffff:127.0.0.1]", "::ffff:7f00:1", "127.1", "0x7f.0.0.1", "0177.0.0.1",
            "127.0.0.01", "2130706433", "example.com", "8.8.8.8", "fe80::1%nowhere", "", " ", "[127.0.0.1]", "[localhost]", "::1%lo", "::1%nowhere", "0:0:0:0:0:0:0:1", "1::2::3", ":::1", "::", "0.0.0.0",
            "localhost..", "127.0.0.1.", "127.0.0.256", "[::1", "::1]", "%", "::%", "::1%", "12345::1", "::g", "::ffff:127.1", "::127.0.0.1", " 127.0.0.1", "\u0661.0.0.1", "0:0:0:0:0:ffff:127.0.0.1", "localhost%lo",
        ) + AdbHostCheck.phoneAddresses().map { java.net.InetAddress.getByAddress(it.bytes).hostAddress }
        for (host in hosts) d.same("host $host", callsOld(host), AdbHostCheck.isOwnAddress(host), host) { "an address with a leading zero is refused".takeIf { host == "127.0.0.01" } }
        d.check()
    }

    /** Whether the old pairing takes [host] for this phone: only then it gets as far as calling the closed port. */
    private fun callsOld(host: String): Boolean = try {
        oldPairing.pair(host, 1, "123456", 300)
        true
    } catch (e: AdbPairingException) {
        e.reason != AdbPairingException.Reason.NOT_LOCAL
    }

    private val oldPairing by lazy { AdbPairing(AdbTls(AdbIdentity.generate("x"), { _, _, n -> ByteArray(n) })) }

    private fun statuses(): List<BuiltinShellStatus> = listOf(
        BuiltinShellStatus.NotPaired, BuiltinShellStatus.WirelessDebuggingOff, BuiltinShellStatus.Connecting, BuiltinShellStatus.Running,
    ) + BuiltinShellFailure.entries.map { BuiltinShellStatus.Failed(it) } + BuiltinShellFix.entries.map { BuiltinShellStatus.Failed(BuiltinShellFailure.Unknown, it) }

    @Test
    fun `commands and answers of the shell are the same text`() {
        val d = Differences("quoting")
        val nasty = listOf("a", "'", "$(id)", "`id`", "\n", ";", " ", "\"", "\\", ".debug", "com.shlok.ezer", "\u00e9", "&&", "|", "#")
        val bits = listOf("__ezer_exit=", "__ezer_exit=0", "__ezer_exit=13", "\n", " ", "text", "at x.y", "\tat z", "... 3 more", "0", "-1", "\r\n", "error: no")
        repeat(3_000) {
            val value = words(nasty, 5)
            d.same("quote", PermissionCommands.quote(value), CommandQuoting.quote(value), value)
            d.same("checked", PermissionCommands.checked(value), CommandQuoting.checked(value), value)
            val output = words(bits, 6)
            d.same("exit", PermissionCommands.exitCode(output), CommandQuoting.exitCode(output), output)
            d.same("reason", PermissionCommands.reason(output), CommandQuoting.reason(output), output)
            val list = one(null, words(SERVICES + listOf("", " ", "null"), 5, ":"))
            val service = one(SERVICES)
            d.same("entries", AccessibilityList.entries(list), AccessibilityListOps.entries(list), list)
            d.same("contains", AccessibilityList.contains(list, service), AccessibilityListOps.contains(list, service), list to service)
            d.same("with", AccessibilityList.with(list, service), AccessibilityListOps.with(list, service), list to service)
            d.same("without", AccessibilityList.without(list, service), AccessibilityListOps.without(list, service), list to service)
            if (list != null) d.same("restore", RestoreCommands.accessibility(list, service), AccessibilityListOps.restore(list, service), list to service)
            d.same("write", PermissionCommands.writeAccessibility(list.orEmpty()), CommandQuoting.writeAccessibility(list.orEmpty()), list)
        }
        for (pkg in listOf("com.shlok.ezer", "com.shlok.ezer.debug", "a_b.C9")) {
            d.same("service", PermissionCommands.accessibilityService(pkg), CommandQuoting.accessibilityService(pkg))
            d.same("grant", PermissionCommands.grantWriteSecureSettings(pkg), CommandQuoting.grantWriteSecureSettings(pkg))
            d.same("revoke", PermissionCommands.revokeWriteSecureSettings(pkg), CommandQuoting.revokeWriteSecureSettings(pkg))
            d.same("add", PermissionCommands.whitelistAdd(pkg), CommandQuoting.whitelistAdd(pkg))
            d.same("remove", PermissionCommands.whitelistRemove(pkg), CommandQuoting.whitelistRemove(pkg))
        }
        d.check()
    }

    @Test
    fun `the hand-off uses the same commands, files, pins and checks`() {
        val d = Differences("handoff")
        val paths = listOf("/data/app/x/base.apk", "/a b/it's.apk", "/$(id)/`x`.apk")
        val scripts = listOf("/storage/emulated/0/Android/data/com.shlok.ezer/files/usb-start.sh", "/data/a b.sh", "/storage/emulated/0x/a.sh")
        repeat(400) {
            val (apk, pkg, uid) = Triple(one(paths), one("com.shlok.ezer", "com.shlok.ezer.debug"), r.nextInt(10_000, 1_100_000))
            val pin = one("ab12", "ab12,cd34", "")
            d.same("command", HelperHandoff.command(apk, pkg, uid, pin), HandoffProtocol.command(apk, pkg, uid, pin))
            d.same("root", HelperHandoff.rootCommand(apk, pkg, uid, pin), HandoffProtocol.rootCommand(apk, pkg, uid, pin))
            d.same("args", HelperHandoff.helperArgs(pkg, uid, pin), HandoffProtocol.helperArgs(pkg, uid, pin))
            val script = one(scripts)
            d.same("usb", HelperHandoff.usbCommand(script), HandoffProtocol.usbCommand(script), script)
            d.same("usb script", HelperHandoff.usbScriptCommand(script), HandoffProtocol.usbScriptCommand(script), script)
            d.same("stdin", HelperHandoff.stdinLine("ab").toList(), HandoffProtocol.stdinLine("ab").toList())
            val certs = List(r.nextInt(4)) { r.nextBytes(5) }
            d.same("pin", HelperHandoff.certPin(certs), HandoffProtocol.certPin(certs))
            fun someUid() = one(0, 2_000, 1_002_000, 10_123, 1_010_123, -1, -98_000, 1_000, 20_000, 100_000, 99_999, r.nextInt())
            val caller = someUid()
            d.same("class", HelperHandoff.callerClass(caller).name, HandoffProtocol.callerClass(caller).name, caller)
            d.same("root?", HelperHandoff.mustDropRoot(caller), HandoffProtocol.mustDropRoot(caller), caller)
            val (told, pid, toldPid) = Triple(one(caller, someUid()), r.nextInt(3), r.nextInt(3))
            val (theirs, binder) = one("/a.apk", "/b.apk", null) to flag()
            d.same(
                "check", HelperHandoff.check(caller, pid, told, toldPid, theirs, "/a.apk", binder)?.name,
                HandoffProtocol.check(caller, pid, told, toldPid, theirs, "/a.apk", binder)?.name, listOf(caller, pid, told, toldPid, theirs, binder),
            )
            val (oldNote, newNote) = HandoffDiagnostics() to HandoffDiag()
            val why = one(HelperHandoff.Reject.entries)
            oldNote.reject(why, caller); newNote.reject(HandoffProtocol.Reject.valueOf(why.name), caller)
            d.same("note", oldNote.lastRejection, newNote.lastRejection, why to caller)
        }
        d.same("reasons", HelperHandoff.Reject.entries.map { it.name }, HandoffProtocol.Reject.entries.map { it.name })
        fun constants(of: Any) = of.javaClass.declaredFields.filter { java.lang.reflect.Modifier.isPublic(it.modifiers) && it.name != "INSTANCE" }.associate { it.name to it.get(null) }
        d.same("fixed names", constants(HelperHandoff), constants(HandoffProtocol))
        d.same("key numbers", constants(KeyInjection), constants(KeyInjectionDiag))
        d.same("names", HelperHandoff.authority("a") to HelperHandoff.processName("a"), HandoffProtocol.authority("a") to HandoffProtocol.processName("a"))
        d.check()
    }

    @Test
    fun `nonces live and die at the same moments`() {
        val d = Differences("nonces")
        class Slots : NonceStore {
            var now = NonceSlots()
            override fun load() = now
            override fun save(slots: NonceSlots) { now = slots }
        }
        for (seed in 0 until 300) {
            val s = Random(seed)
            var boot = 1_000L
            var wall = 100_000_000L
            val (oldStore, newStore) = Slots() to Slots()
            var a = 0
            var b = 0
            val old = HandoffNonces(oldStore, { boot }, { wall }, { "n${a++}" })
            val new = HandoffNonceManager(newStore, { boot }, { wall }, { "n${b++}" })
            repeat(30) {
                val step = s.nextInt(8)
                val nonce = listOf("n${s.nextInt(a + 1)}", oldStore.now.launch, oldStore.now.usb, oldStore.now.resume, "", null)[s.nextInt(6)]
                val time = listOf(1L, 15_000L, 30_000L, 30_001L, 6 * 3_600_000L, 43_200_000L, 86_400_000L, -500L, -50_000L)[s.nextInt(9)]
                val both = when (step) {
                    0, 1 -> old.issueLaunch() to new.issueLaunch()
                    2 -> old.usbNonce() to new.usbNonce()
                    3 -> old.accept(nonce) to new.accept(nonce)
                    4, 5 -> old.matches(nonce) to new.matches(nonce)
                    6 -> Unit.also { boot = maxOf(0, boot + time); wall += time }.let { "" to "" }
                    else -> old.clear() to new.clear()
                }
                d.same("answer to $step", both.first, both.second, "seed $seed")
                d.same("slots after $step", oldStore.now, newStore.now, "seed $seed")
                d.same("resets", old.resets.value, new.resets.value, "seed $seed")
            }
        }
        d.check()
    }

    @Test
    fun `small helpers answer as before`() {
        val d = Differences("small")
        val outputs = listOf("uid=0(root) gid=0", "uid=2000(shell)", "2000", " 0 \n", "Permission denied", "", "x uid=10123", "abc\n2000\n", "uid=", "99999999999", "-1", "12a", "warning\nuid=0", "0\nuid=2000")
        repeat(1_500) {
            val out = words(outputs + "\n", 3)
            d.same("uid", SuProbe.uid(out), SuProbeHelper.uid(out), out)
            val (late, uid) = flag() to one(0, 2_000)
            d.same("answer", SuProbe.answer(out, late, uid), SuProbeHelper.answer(out, late, uid), out to late)
            val path = one(null, "", "/a:/b", "/a/:rel:/b", "/system/bin:/x", ":", "/")
            val have = SuProbe.DIRS.map { "$it/su" }.plus(listOf("/a/su", "/b/su", "/x/su", "rel/su", "/su")).filter { r.nextInt(5) == 0 }
            d.same("su", SuProbe.find(path) { it in have }, SuProbeHelper.find(path) { it in have }, path to have)
            val answer = one(SuAnswer.entries + null)
            val (on, there) = flag() to flag()
            d.same("root", RootStart.of(on, there, answer), SuProbeHelper.rootStartOf(on, there, answer), listOf(on, there, answer))
            d.same("grant", RootGrant.of(answer), SuProbeHelper.rootGrantOf(answer), answer)
            val socket = "webview_devtools_remote_" + one("1", "0", "007", "123", "", "a", "-4", "99999999999", " 5", "\u0665")
            d.same("socket", DevtoolsSocket.pidOf(socket), DevtoolsSocketHelper.pidOf(socket), socket)
            val status = one("Name:\tx\nUid:\t10123\t1\t2\n", "Uid: 5", " Uid:\t5", "", "Uid:\t", "Gid:\t4\nUid:\t77\t", "Uid:\n9")
            d.same("proc", DevtoolsSocket.procUid(status), DevtoolsSocketHelper.procUid(status), status)
            val (setting, vendor) = one(null, "0", "1", "", " 1", "2") to flag()
            d.same("missing", WirelessDebuggingAvailability.missing(setting, vendor), WirelessMissingCheck.missing(setting, vendor), setting to vendor)
            val key = one(null, 0, 1, 2, 3, 4, -1)
            d.same("key", KeyInjection.diagnostics(key), KeyInjectionDiag.diagnostics(key), key)
            val (kind, secret) = one(CredentialKind.entries) to words(listOf("1", "22", "a", " ", "~", "\u00e9", "\u0663", "12345678", "\n"), 12)
            d.same("credential", DeviceCredential.valid(kind, secret.toCharArray()), PhoneAccessEngine.isValidCredential(kind, secret.toCharArray()), kind to secret)
        }
        d.same("dirs", SuProbe.DIRS, SuProbeHelper.DIRS)
        for (s in RootStart.entries) d.same("root failure", s.failure, SuProbeHelper.failureOf(s), s)
        d.same("args", SuProbe.rootArgs("s", "c") + SuProbe.shellArgs("s", "c"), SuProbeHelper.rootArgs("s", "c") + SuProbeHelper.shellArgs("s", "c"))
        d.same("socket name", DevtoolsSocket.name(5), DevtoolsSocketHelper.name(5))
        d.check()
    }

    @Test
    fun `restarts, restores and the wireless switch are decided as before`() {
        val d = Differences("policies", CLOCK, "a negative time since the last switch counts as none")
        val statuses = statuses()
        fun rights() = RecoveryCapability.entries.filter { flag() }.toSet()
        repeat(4_000) {
            val n = r.nextInt(-1, 12)
            val backoff = Backoff(one(2_000L, 500L, 0L), one(60_000L, 3_000L), one(5, 1, 9))
            d.same("backoff", backoff.delayAfter(maxOf(n, 1)), BackoffDelay.delayAfter(backoff, maxOf(n, 1)), backoff to n)
            d.same("recovery wait", RecoveryPolicy.backoffMs(n), RecoveryPolicyEngine.backoffMs(n), n)
            val inputs = RecoveryInputs(flag(), one(true, false, null), one(statuses))
            d.same("recovery", RecoveryPolicy.decide(inputs, maxOf(n, 0)), RecoveryPolicyEngine.decide(inputs, maxOf(n, 0)), inputs to n)
            val consent = RecoveryConsent(rights(), rights())
            val (sdk, holds) = r.nextInt(28, 37) to flag()
            d.same("boot", BootRestore.gate(sdk, consent, holds).name, BootRestoreGate.gate(sdk, consent, holds).name, listOf(sdk, consent, holds))
            val (a, b, c) = Triple(flag(), flag(), flag())
            val e = flag()
            val wish = RestoreWish.of(a, b, c, e)
            d.same("wish", wish, RestoreWishEngine.of(a, b, c, e), listOf(a, b, c, e))
            d.same("flags", wish.flags, RestoreWishEngine.flags(wish), wish)
            d.same("from flags", RestoreWish.fromFlags(n), RestoreWishEngine.fromFlags(n), n)
            val blocked = one(AutoOnBlock.entries + null + null + null)
            val since = one(0L, 5_000L, 10_000L, 25_000L, 90_000L, -3_000L)
            d.same(
                "switch", WirelessDebuggingAutoOn.decide(a, b, c, blocked, maxOf(n, 0), since, e),
                WirelessAutoOn.decide(a, b, c, blocked, maxOf(n, 0), since, e), listOf(a, b, c, blocked, n, since, e),
            ) { "a negative time since the last switch counts as none".takeIf { since < 0 } }
            val seen = A11yObservation(a, b)
            d.same("loss", A11yStartCheck.loss(seen, c, e), A11yStartCheckEngine.loss(seen, c, e), listOf(seen, c, e))
        }
        for (seed in 0 until 200) {
            val s = Random(seed)
            val (old, new) = HelperRestorePolicy() to HelperRestorePolicyEngine()
            var now = 1_000_000L
            var wentBack = false
            val story = ArrayList<String>()
            repeat(25) {
                val step = listOf(1_000L, 60_000L, 300_000L, 599_999L, -5_000L)[s.nextInt(5)]
                // Half of the phones have a clock that only goes forward. There nothing may differ.
                if (step < 0 && seed % 2 == 0) wentBack = true
                now += if (step < 0 && seed % 2 != 0) 5_000L else step
                val wish = RestoreWish(s.nextInt(4) != 0, s.nextBoolean())
                val (back, forced) = (s.nextInt(6) == 0) to (s.nextInt(6) == 0)
                story += "$now ${wish.revive} $back $forced"
                d.same("helper restores", old.decide(wish, back, now, forced).name, new.decide(wish, back, now, forced).name, "seed $seed") { CLOCK.takeIf { wentBack } }
                val (o, n) = old.report(now) to new.report(now)
                d.same("report", listOf(o.lastRestoredAtMs, o.recent, o.gaveUpAtMs, o.empty), listOf(n.lastRestoredAtMs, n.recent, n.gaveUpAtMs, n.empty), "seed $seed $story") { CLOCK.takeIf { wentBack } }
            }
        }
        d.check()
    }

    @Test
    fun `the setup screen shows the same`() {
        val d = Differences("setup")
        val statuses = statuses()
        val found = listOf(PairingDiscovery.Idle, PairingDiscovery.Searching, PairingDiscovery.Found(4_000))
        repeat(20_000) {
            val i = SetupInputs(
                developerOptions = r.nextInt(4) != 0, wirelessDebugging = one(true, true, false, null), status = one(one(statuses), one(statuses.take(4))), discovery = one(found),
                notificationsAllowed = flag(), pairingChannel = one(PairingChannelHealth.entries), repair = r.nextInt(4) == 0, usbDebugging = r.nextInt(4) != 0, accessibility = r.nextInt(4) != 0,
                accessibilitySkipped = flag(), restrictedSettings = flag(), confirmed = SetupStep.entries.filter { r.nextInt(5) == 0 }.toSet(),
                revisit = if (flag()) null else one(SetupStep.entries), wirelessMissing = r.nextInt(4) == 0, stalledMs = one(0L, 44_999L, 45_000L), usbAsked = r.nextInt(4) == 0,
                restart = one(HelperRestart.entries), developerSettingsMissing = r.nextInt(4) == 0, accessibilityFirst = flag(), accessibilityConfirmationPending = flag(),
            )
            val old = PhoneSetupFlow.view(i)
            val new = SetupFlowModel.view(i)
            fun part(name: String, of: (SetupView) -> Any?) = d.same(name, of(old), of(new), i)
            part("phase") { it.phase }
            part("current") { it.current }
            part("order") { it.order }
            part("failure") { it.failure }
            part("port") { it.portFound }
            part("notify") { it.notifyIssue }
            part("auto read") { it.autoRead }
            part("app info") { it.showAppInfo }
            part("suspect") { it.suspect }
            part("revisiting") { it.revisiting }
            part("usb") { it.usbFallback }
            part("restart") { it.restart }
            part("confirm") { it.canConfirmAccessibility }
            for (s in SetupStep.entries) part("mark $s") { it.marks[s] }
            d.same("order of marks", old.marks.keys.toList(), new.marks.keys.toList(), i)
            d.same("stall", PhoneSetupFlow.stallPoint(old), SetupFlowModel.stallPoint(old), old)
            d.same("unavailable", PhoneSetupFlow.unavailable(i), SetupFlowModel.unavailable(i), i)
            for (s in SetupStep.entries) d.same("detected $s", PhoneSetupFlow.detected(s, i), SetupFlowModel.detected(s, i), i)
            d.same("effective", PhoneSetupFlow.effectiveStatus(i.status, i.repair), SetupFlowModel.effectiveStatus(i.status, i.repair), i.status to i.repair)
        }
        d.same("revisitable", PhoneSetupFlow.REVISITABLE.toSet(), SetupFlowModel.REVISITABLE)
        d.same("confirmable", PhoneSetupFlow.CONFIRMABLE.toSet(), SetupFlowModel.CONFIRMABLE)
        d.check()
    }

    @Test
    fun `the self-check judges and reports with the same words`() {
        val d = Differences("report")
        val details = listOf("", "fine", "two\nlines  here", "x".repeat(250), "a".repeat(198) + "\uD83D\uDE00bc", " pad ", "Bearer abcdefghijklmnop", "token=abcdef123456")
        repeat(1_500) {
            val facts = DeviceFacts(
                one("Google", "samsung", ""), one("Pixel 8", "samsung S24", "A&B x"), one("14", "12L"), r.nextInt(28, 37), one(listOf("arm64-v8a"), listOf("x86_64", "arm64-v8a"), listOf("armeabi"), emptyList()),
                one(0L, 8_000_000_000L, 4_294_967_296L, 1L), 1080, 2400, one(true, false, null), "0.1.67", "68", developerOptionsPage = one(true, false, null), rom = one(null, "Google, skin unknown"),
            )
            val (o, n) = SelfCheckRunner.judgeDevice(facts) to SelfCheckEngine.judgeDevice(facts)
            d.same("judge", listOf(o.status, o.detail, o.advice), listOf(n.status, n.detail, n.advice), facts)
            val results = SelfCheck.entries.map { CheckResult(it, one(CheckStatus.entries), one(details), one(Advice.entries + null)) }
            val state = SelfCheckState(one(SelfCheckState.Phase.entries), results, one(facts, facts, null), r.nextLong(0, 100_000))
            d.same("report", SelfCheckReport.render(state), SelfCheckReportRenderer.render(state), state)
            d.same("title", SelfCheckReport.issueTitle(state.facts), SelfCheckReportRenderer.issueTitle(state.facts))
            d.same("url", SelfCheckReport.issueUrl("https://x/new", state.facts), SelfCheckReportRenderer.issueUrl("https://x/new", state.facts))
            val text = one(details + null)
            d.same("tail", SelfCheckDiagnostics.tail(text), SelfCheckReportRenderer.tail(text), text)
        }
        d.check()
    }

    private companion object {
        const val CLOCK = "restores are also counted when the clock was set back"
        val SERVICES = listOf("a.b/.Talk", "a.b/a.b.Talk", "c.d/x.Y", "c.d/.x.Y", "com.shlok.ezer/com.shlok.ezer.a11y.EzerAccessibilityService", "com.shlok.ezer/.a11y.EzerAccessibilityService")
    }
}
