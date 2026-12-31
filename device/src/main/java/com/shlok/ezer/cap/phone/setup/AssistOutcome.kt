package com.shlok.ezer.cap.phone.setup

import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.device

/** How the automatic setup ended. Each way to fail names the place, so the user knows what to do and where to go on. */
enum class AssistOutcome {
    Done,

    /** The user took over, or accessibility went away. Nothing to explain. */
    Stopped,
    NeedsComputer,
    SettingsClosed,
    LeftSettings,
    DeveloperOptions,
    UsbDebugging,
    WirelessRow,
    WirelessSwitch,
    NoWifi,
    PairingRow;

    val failed: Boolean get() = this != Done && this != Stopped && this != NeedsComputer

    val why: String get() = when (this) {
        Done, Stopped, NeedsComputer -> ""
        SettingsClosed -> S.device.assistSettingsClosed
        LeftSettings -> S.device.assistLeftSettings
        DeveloperOptions -> S.device.assistDeveloperOptions
        UsbDebugging -> S.device.assistUsbDebugging
        WirelessRow -> S.device.assistWirelessRow
        WirelessSwitch -> S.device.assistWirelessSwitch
        NoWifi -> S.device.assistNoWifi
        PairingRow -> S.device.assistPairingRow
    }

    companion object {
        /** Where the way from Developer options to the pairing code ended. The furthest thing that worked decides. */
        fun wireless(enabled: Boolean?, tapped: Boolean, wifi: Boolean): AssistOutcome = when {
            enabled == true -> PairingRow
            !wifi -> NoWifi
            tapped -> WirelessSwitch
            else -> WirelessRow
        }
    }
}
