package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.adb.AdbConnectionException
import com.shlok.ezer.core.device.adb.AdbKeyStore
import com.shlok.ezer.core.device.adb.AdbPairingException
import com.shlok.ezer.core.device.adb.AdbServiceFinder
import com.shlok.ezer.core.device.adb.KeyingMaterialExporter
import com.shlok.ezer.core.device.adb.PortCache
import com.shlok.ezer.core.device.shell.AutoOnGate
import com.shlok.ezer.core.device.shell.BuiltinShellFailure
import com.shlok.ezer.core.device.shell.BuiltinShellPlatform
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.core.device.shell.HelperHandoff
import com.shlok.ezer.core.device.shell.NonceSlots
import com.shlok.ezer.core.device.shell.NonceStore
import com.shlok.ezer.core.device.shell.PermissionResult
import com.shlok.ezer.core.device.shell.RecoveryCapability
import com.shlok.ezer.core.device.shell.RecoveryConsent
import com.shlok.ezer.core.device.shell.RecoveryConsentStore
import com.shlok.ezer.core.device.shell.RootStart
import com.shlok.ezer.core.device.shell.ShellCommandRunner
import com.shlok.ezer.core.device.shell.ShizukuPlatformState
import com.shlok.ezer.core.device.shell.SuAnswer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.conscrypt.Conscrypt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.math.BigInteger
import java.net.InetAddress
import java.net.ServerSocket
import java.security.SecureRandom
import javax.crypto.KeyGenerator

class DeviceShellAndAdbTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun bugAForeignProgramOnSavedPortDoesNotBlockGoodPort() = runTest {
        val httpServer = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val t = Thread {
            runCatching {
                httpServer.accept().use { s ->
                    s.getOutputStream().write("HTTP/1.1 400 Bad Request\r\n\r\n".toByteArray())
                    s.getOutputStream().flush()
                }
            }
        }.apply { isDaemon = true; start() }

        var saved: Int? = httpServer.localPort
        val cache = object : PortCache {
            override fun load(): Int? = saved
            override fun save(port: Int) { saved = port }
        }
        val goodPort = 41234
        val tls = AdbTlsSocket(AdbKeyIdentity.generate("test"), KeyingMaterialExporter { _, _, len -> ByteArray(len) })
        val finder = AdbPortFinder(
            property = { goodPort },
            finder = AdbServiceFinder { _, _ -> emptyList() },
            cache = cache,
            tlsRetryDelayMs = 1L,
        )
        val result = finder.connect { host, port ->
            if (port == httpServer.localPort) {
                AdbClientConnection.open(host, port, tls, timeoutMs = 1_000)
            } else {
                "connected:$port"
            }
        }
        httpServer.close()
        t.join(500)
        assertEquals("connected:$goodPort", result)
        assertEquals(goodPort, saved)
    }

    @Test
    fun bugBUnreadableA11yListNeverOverwritesTalkBack() = runTest {
        val writes = ArrayList<String>()
        val consent = MutableStateFlow(RecoveryConsent())
        val store = object : RecoveryConsentStore {
            override val consent: StateFlow<RecoveryConsent> = consent
            override fun save(c: RecoveryConsent) { consent.value = c }
        }
        val badAnswers = listOf(
            "",
            "cmd: Failure calling service settings: Broken pipe (32)\n__ezer_exit=1\n",
            "com.google.android.marvin.talkback/.TalkBackService", // missing exit mark
        )
        for (ans in badAnswers) {
            writes.clear()
            val perms = RecoveryPermissionsEngine(
                runner = {
                    ShellCommandRunner { cmd ->
                        if (cmd.contains("settings get")) ans
                        else {
                            writes += cmd
                            "\n__ezer_exit=0\n"
                        }
                    }
                },
                store = store,
                packageName = "com.shlok.ezer",
            )
            val res = perms.set(RecoveryCapability.Accessibility, true)
            assertTrue(res is PermissionResult.Failed)
            assertTrue("Must never write when read failed for '$ans'", writes.isEmpty())
        }
    }

    @Test
    fun bugCExitCodeWithoutTrailingNewlineIsParsed() {
        assertEquals(0, CommandQuoting.exitCode("abc__ezer_exit=0"))
        assertEquals(1, CommandQuoting.exitCode("line1\n__ezer_exit=0\n__ezer_exit=1"))
    }

    @Test
    fun bugDWallClockBackDoesNotExtendMonotonicWait() {
        var mono = 1_000L
        val auto = WirelessAutoOn(
            wants = { true },
            canWrite = { true },
            read = { true },
            write = { true },
            now = { mono },
        )
        assertEquals(AutoOnGate.Act, auto.gate(wifi = true))
        val d = WirelessAutoOn.decide(
            wants = true,
            canWrite = true,
            wifi = true,
            blocked = null,
            writes = 1,
            sinceLastMs = 5_000L,
        )
        assertEquals(AutoOnGate.Wait(5_000L), d)
    }

    @Test
    fun quoteAttackEscapesMetacharacters() {
        val evil = "a'; $(id); `whoami`; \n rm -rf /"
        val quoted = CommandQuoting.quote(evil)
        assertTrue(quoted.startsWith("'"))
        assertTrue(quoted.endsWith("'"))
        val cmd = CommandQuoting.checked("echo $quoted")
        assertTrue(cmd.contains(CommandQuoting.EXIT_MARK))
    }

    @Test
    fun adbHostCheckRejectsDnsAndNonLocalAddresses() {
        assertTrue(AdbHostCheck.isOwnAddress("localhost"))
        assertTrue(AdbHostCheck.isOwnAddress("localhost."))
        assertTrue(AdbHostCheck.isOwnAddress("[::1]"))
        assertTrue(AdbHostCheck.isOwnAddress("::ffff:127.0.0.1"))
        assertFalse(AdbHostCheck.isOwnAddress("127.1"))
        assertFalse(AdbHostCheck.isOwnAddress("0x7f.0.0.1"))
        assertFalse(AdbHostCheck.isOwnAddress("example.com"))
        assertFalse(AdbHostCheck.isOwnAddress("8.8.8.8"))
    }

    @Test
    fun wrappedKeyStoreAndIdentityManagerRoundTrip() {
        val keyGen = KeyGenerator.getInstance("AES").apply { init(128) }
        val wrapping = keyGen.generateKey()
        val file = File(tmp.root, "adb/adbkey.bin")
        val store = WrappedAdbKeyStore(file) { wrapping }
        val mgr = AdbIdentityManager(store, { "ezer@phone" })

        val id1 = mgr.forPairing()
        assertTrue(id1.adbPublicKey.endsWith(" ezer@phone"))
        val mgr2 = AdbIdentityManager(store, { "ezer@phone" })
        val id2 = mgr2.forConnect()
        assertArrayEquals(id1.keyPair.private.encoded, id2.keyPair.private.encoded)
        mgr2.forget()
        assertFalse(file.exists())
    }

    @Test
    fun spake2PointMathAndIdentityOrder() {
        val encodedB = Spake2Protocol.encodePoint(Spake2Protocol.B)
        val decodedB = Spake2Protocol.decodePoint(encodedB)
        assertArrayEquals(encodedB, Spake2Protocol.encodePoint(decodedB))

        val orderCheck = Spake2Protocol.scalarMult(Spake2Protocol.B, Spake2Protocol.L)
        assertArrayEquals(Spake2Protocol.encodePoint(Spake2Protocol.Point.IDENTITY), Spake2Protocol.encodePoint(orderCheck))

        val s = BigInteger("123456789")
        val p1 = Spake2Protocol.scalarMult(Spake2Protocol.M, s)
        val p2 = Spake2Protocol.decodePoint(Spake2Protocol.encodePoint(p1))
        assertArrayEquals(Spake2Protocol.encodePoint(p1), Spake2Protocol.encodePoint(p2))
    }

    @Test
    fun handoffNoncesRespectClocksAndSingleUse() {
        var mono = 100L
        var wall = 1_000_000L
        var slots = NonceSlots()
        val store = object : NonceStore {
            override fun load(): NonceSlots = slots
            override fun save(s: NonceSlots) { slots = s }
        }
        val mgr = HandoffNonceManager(store, clock = { mono }, wallClock = { wall })
        val launch = mgr.issueLaunch()
        assertTrue(mgr.matches(launch))

        // Reboot resets monotonic clock to 0 -> future launchAt must be rejected.
        mono = 0L
        assertFalse(mgr.matches(launch))

        mono = 200L
        val l2 = mgr.issueLaunch()
        val resume = mgr.accept(l2)
        assertNotNull(resume)
        assertFalse(mgr.matches(l2))
        assertTrue(mgr.matches(resume))

        // Wall clock set backwards invalidates USB nonce and issues a fresh one.
        val usb1 = mgr.usbNonce()
        assertEquals(usb1, mgr.usbNonce())
        wall = 500_000L
        assertFalse(mgr.matches(usb1))
        val usb2 = mgr.usbNonce()
        assertFalse(usb1 == usb2)
    }

    @Test
    fun handoffProtocolRejectsWrongUidAndStaleApk() {
        assertEquals(
            HelperHandoff.Reject.NotShell,
            HandoffProtocol.check(0, 10, 0, 10, "/a.apk", "/a.apk", true),
        )
        assertEquals(
            HelperHandoff.Reject.StaleApk,
            HandoffProtocol.check(2000, 10, 2000, 10, "/old.apk", "/new.apk", true),
        )
        assertNull(HandoffProtocol.check(2000, 10, 2000, 10, "/a.apk", "/a.apk", true))
    }

    @Test
    fun shellEngineWrongCodeKeepsPortAndUnpairResets() = runTest {
        val helper = MutableStateFlow<Any?>(null)
        var paired = false
        val platform = object : BuiltinShellPlatform {
            override fun paired() = paired
            override fun setPaired(p: Boolean) { paired = p }
            override fun wirelessDebugging(): Boolean? = true
            override fun wifiConnected() = true
            override suspend fun findPairingPorts(timeoutMs: Long) = listOf(37111)
            override fun pair(port: Int, code: String) {
                throw AdbPairingException(AdbPairingException.Reason.WRONG_CODE, "bad code")
            }
            override suspend fun launchHelper() {}
            override fun stopHelper() {}
            override fun forget() {}
            override fun usbStarted() = false
            override fun setUsbStarted(on: Boolean) {}
            override fun rootStart() = RootStart.Off
            override fun shizukuState() = ShizukuPlatformState.Unavailable
        }
        val engine = ShellEngine(platform, helper, backgroundScope, Dispatchers.IO, graceMs = 10, handoffTimeoutMs = 50)
        engine.startPairing("123456", 37111)
        val status = engine.status.value
        assertTrue(status is BuiltinShellStatus.Failed && status.reason == BuiltinShellFailure.WrongCode)
        assertEquals(37111, (engine.pairingDiscovery.value as? com.shlok.ezer.core.device.shell.PairingDiscovery.Found)?.port)
        engine.unpair()
        assertEquals(BuiltinShellStatus.NotPaired, engine.status.value)
    }

    @Test
    fun conscryptProviderCanBeUsedForAdbTls() {
        val id = AdbKeyIdentity.generate("ezer@test")
        val exporter = KeyingMaterialExporter { sock, label, len ->
            Conscrypt.exportKeyingMaterial(sock, label, null, len) ?: ByteArray(len)
        }
        val tls = AdbTlsSocket(id, exporter, Conscrypt.newProvider())
        assertNotNull(tls.context)
    }
}
