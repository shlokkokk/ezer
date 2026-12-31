package com.shlok.ezer.calls

import com.shlok.ezer.core.engine.device.PhoneIdentityResolver
import com.shlok.ezer.core.device.DeviceProfile
import com.shlok.ezer.core.device.VendorFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.calls

class CallAudioConflictsTest {
    private fun record(report: CallAudioReport? = null, failed: Boolean = false) = CallRecord(
        "id", "10086", CallDirection.OUTGOING, 0L, 1L, "call ended", emptyList(), audioReport = report, audioFailed = failed,
    )
    private fun report(speech: Long = 0L, received: Long = 0L, pipe: Long = 0L, device: Long? = null) =
        CallAudioReport(speech, 0L, CallAudioReport.Turn.NONE, received, pipe, device)

    @Test
    fun vendorHintFollowsTheDeviceProfileFamily() {
        val xiaomi = S.calls.audioConflictHintXiaomi
        assertEquals(xiaomi, CallAudioConflicts.vendorHint(PhoneIdentityResolver.family("Xiaomi", "Redmi")))
        assertEquals(xiaomi, CallAudioConflicts.vendorHint(PhoneIdentityResolver.family("unknown", "POCO")))
        assertEquals(null, CallAudioConflicts.vendorHint(PhoneIdentityResolver.family("HONOR", "HONOR")))
        assertEquals(null, CallAudioConflicts.vendorHint(PhoneIdentityResolver.family(null, null)))
        assertEquals(null, CallAudioConflicts.vendorHint(PhoneIdentityResolver.family("Xiaomi", "Xiaomi", "sdk_gphone64_arm64")))
        VendorFamily.entries.filter { it != VendorFamily.Xiaomi }.forEach { assertEquals(null, CallAudioConflicts.vendorHint(it)) }
    }

    @Test
    fun oneWayCallsAreFlaggedWhicheverDirectionIsMissing() {
        assertTrue(CallAudioConflicts.oneWay(record(failed = true)))
        assertTrue(CallAudioConflicts.oneWay(record(report(speech = 0L, received = 4_000L, pipe = 4_000L, device = 4_000L))))
        assertTrue(CallAudioConflicts.oneWay(record(report(speech = 2L, received = 4_000L, pipe = 4_000L, device = 0L))))
    }

    @Test
    fun twoWayCallsAndCallsWithoutAudioAreNotFlagged() {
        assertFalse(CallAudioConflicts.oneWay(record(report(speech = 3L, received = 4_000L, pipe = 4_000L, device = 4_000L))))
        assertFalse(CallAudioConflicts.oneWay(record()))
        assertFalse(CallAudioConflicts.oneWay(record(report(speech = 1L, device = null))))
    }
}
