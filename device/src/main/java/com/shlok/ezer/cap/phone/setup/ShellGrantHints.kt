package com.shlok.ezer.cap.phone.setup

import androidx.annotation.StringRes
import com.shlok.ezer.device.R
import com.shlok.ezer.core.device.VendorFamily
import com.shlok.ezer.device.DeviceProfiles

object ShellGrantHints {
    @StringRes
    fun hintFor(family: VendorFamily = DeviceProfiles.family): Int =
        when (family) {
            VendorFamily.Oplus -> R.string.rec_hint_oplus
            VendorFamily.Xiaomi -> R.string.rec_hint_xiaomi
            else -> R.string.rec_hint_generic
        }
}
