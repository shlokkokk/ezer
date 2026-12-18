package com.shlok.ezer.core.device.shell

object WirelessDebuggingAvailability {
    fun missing(settingValue: String?, vendorRemovesIt: Boolean): Boolean =
        settingValue == null || (settingValue != "1" && vendorRemovesIt)
}
