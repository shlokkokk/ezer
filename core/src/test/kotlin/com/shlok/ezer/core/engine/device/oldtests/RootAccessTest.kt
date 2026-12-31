package com.shlok.ezer.core.engine.device.oldtests

import com.shlok.ezer.core.device.*
import com.shlok.ezer.core.device.access.*
import com.shlok.ezer.core.device.adb.*
import com.shlok.ezer.core.device.shell.*
import com.shlok.ezer.core.engine.device.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RootAccessTest {
    
    @Test
    fun findsSuOnPathThenInUsualPlaces() {
        assertEquals("/product/bin/su", SuProbeHelper.find("/product/bin:/system/bin") { it == "/product/bin/su" || it == "/system/bin/su" })
        assertEquals("/system/xbin/su", SuProbeHelper.find(null) { it == "/system/xbin/su" })
        assertEquals("/debug_ramdisk/su", SuProbeHelper.find("", setOf("/debug_ramdisk/su")::contains))
        assertNull(SuProbeHelper.find("/system/bin:/vendor/bin") { false })
        assertEquals("/system/bin/su", SuProbeHelper.find("bin::/system/bin/") { it == "bin/su" || it == "/system/bin/su" })
    }

    @Test
    fun readsTheUidFromIdOutput() {
        assertEquals(0, SuProbeHelper.uid("uid=0(root) gid=0(root) groups=0(root) context=u:r:su:s0"))
        assertEquals(2000, SuProbeHelper.uid("uid=2000(shell) gid=2000(shell)"))
        assertEquals(2000, SuProbeHelper.uid("2000\n"))
        assertEquals(0, SuProbeHelper.uid("some banner\n0\n"))
        assertNull(SuProbeHelper.uid(""))
        assertNull(SuProbeHelper.uid("Permission denied"))
    }

    
    @Test
    fun answerFromOutputAndTimeout() {
        assertEquals(SuAnswer.Granted, SuProbeHelper.answer("uid=0(root)", timedOut = false, expectUid = 0))
        assertEquals(SuAnswer.Granted, SuProbeHelper.answer("2000", timedOut = false, expectUid = 2000))
        assertEquals(SuAnswer.WrongUid, SuProbeHelper.answer("0", timedOut = false, expectUid = 2000))
        assertEquals(SuAnswer.Denied, SuProbeHelper.answer("Permission denied", timedOut = false, expectUid = 0))
        assertEquals(SuAnswer.Denied, SuProbeHelper.answer("", timedOut = false, expectUid = 0))
        assertEquals(SuAnswer.NoAnswer, SuProbeHelper.answer("", timedOut = true, expectUid = 0))
    }

    
    @Test
    fun suArguments() {
        assertEquals(listOf("/system/bin/su", "-c", "ls -l /data"), SuProbeHelper.rootArgs("/system/bin/su", "ls -l /data"))
        assertEquals(listOf("/sbin/su", "2000", "-c", "id -u; read n"), SuProbeHelper.shellArgs("/sbin/su", "id -u; read n"))
    }

    
    @Test
    fun rootStartGate() {
        assertEquals(RootStart.Off, SuProbeHelper.rootStartOf(enabled = false, suPresent = true, last = SuAnswer.Granted))
        assertEquals(RootStart.Off, SuProbeHelper.rootStartOf(enabled = true, suPresent = true, last = null))
        assertEquals(RootStart.Off, SuProbeHelper.rootStartOf(enabled = true, suPresent = false, last = null))
        assertEquals(RootStart.Ready, SuProbeHelper.rootStartOf(enabled = true, suPresent = true, last = SuAnswer.Granted))
        assertEquals(RootStart.Gone, SuProbeHelper.rootStartOf(enabled = true, suPresent = false, last = SuAnswer.Granted))
        assertEquals(RootStart.Denied, SuProbeHelper.rootStartOf(enabled = true, suPresent = true, last = SuAnswer.Denied))
        assertEquals(RootStart.NoAnswer, SuProbeHelper.rootStartOf(enabled = true, suPresent = true, last = SuAnswer.NoAnswer))
        assertEquals(RootStart.NoShellUid, SuProbeHelper.rootStartOf(enabled = true, suPresent = true, last = SuAnswer.WrongUid))
        assertNull(RootStart.Off.failure)
        assertNull(RootStart.Ready.failure)
        assertEquals(BuiltinShellFailure.RootDenied, RootStart.Denied.failure)
        assertEquals(BuiltinShellFailure.RootUnavailable, RootStart.Gone.failure)
        assertEquals(BuiltinShellFix.Retry, BuiltinShellFailure.RootDenied.defaultFix)
        assertEquals(BuiltinShellFix.Retry, BuiltinShellFailure.RootNoAnswer.defaultFix)
        assertEquals(BuiltinShellFix.RePair, BuiltinShellFailure.RootUnavailable.defaultFix)
        assertTrue(!BuiltinShellFailures.retryable(BuiltinShellFailure.RootDenied))
    }

    @Test
    fun grantStateFollowsTheAnswer() {
        assertEquals(RootGrant.Unknown, SuProbeHelper.rootGrantOf(null))
        assertEquals(RootGrant.Granted, SuProbeHelper.rootGrantOf(SuAnswer.Granted))
        assertEquals(RootGrant.Denied, SuProbeHelper.rootGrantOf(SuAnswer.Denied))
        assertEquals(RootGrant.NoAnswer, SuProbeHelper.rootGrantOf(SuAnswer.NoAnswer))
        assertEquals(RootGrant.NoShellUid, SuProbeHelper.rootGrantOf(SuAnswer.WrongUid))
    }

    
    @Test
    fun rootCommandPrintsTheUidFirstAndKeepsTheNonceOffTheCommandLine() {
        val c = HandoffProtocol.rootCommand("/data/app/x/base.apk", "com.shlok.ezer", 10123, "ab")
        assertTrue(c.startsWith("id -u; read n; "))
        assertEquals(c, "id -u; " + HandoffProtocol.command("/data/app/x/base.apk", "com.shlok.ezer", 10123, "ab"))
    }
}
