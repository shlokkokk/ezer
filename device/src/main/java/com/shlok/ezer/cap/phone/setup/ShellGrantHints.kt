package com.shlok.ezer.cap.phone.setup

import com.shlok.ezer.core.device.VendorFamily
import com.shlok.ezer.device.DeviceProfiles
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.device

object ShellGrantHints {
    fun hintFor(family: VendorFamily = DeviceProfiles.family): String =
        when (family) {
            VendorFamily.Oplus -> S.device.recHintOplus
            VendorFamily.Xiaomi -> S.device.recHintXiaomi
            else -> S.device.recHintGeneric
        }
}
