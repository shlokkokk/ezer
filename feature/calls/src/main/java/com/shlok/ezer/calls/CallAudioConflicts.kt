package com.shlok.ezer.calls

import android.content.Context
import com.shlok.ezer.core.device.VendorFamily
import com.shlok.ezer.device.DeviceProfiles
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.calls

internal object CallAudioConflicts {
    
    fun vendorHint(family: VendorFamily): String? = when (family) {
        VendorFamily.Xiaomi -> S.calls.audioConflictHintXiaomi
        else -> null
    }

    
    fun oneWay(record: CallRecord): Boolean {
        if (record.audioFailed) return true
        val r = record.audioReport ?: return false
        return (r.receivedAudioBytes > 0L && r.speechStarts == 0L) || (r.pipeWrittenBytes > 0L && r.deviceAcceptedBytes == 0L)
    }

    fun hint(context: Context, family: VendorFamily = DeviceProfiles.family): String {
        val generic = S.calls.audioConflictHint
        return vendorHint(family)?.let { generic + "\n" + it } ?: generic
    }
}
