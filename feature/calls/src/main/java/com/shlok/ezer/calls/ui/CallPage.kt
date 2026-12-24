package com.shlok.ezer.calls.ui

/** The pages behind the call settings, in the order they lie on top of each other. */
internal enum class CallPage { Preferences, Checklist, Audio }

internal fun callPages(settings: Boolean, checklist: Boolean, audio: Boolean): List<CallPage> = buildList {
    if (settings) add(CallPage.Preferences)
    if (checklist) add(CallPage.Checklist)
    if (audio) add(CallPage.Audio)
}
