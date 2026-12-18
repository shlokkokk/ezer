package com.shlok.ezer.core.cap.phone

import com.shlok.ezer.core.screen.uistate.ScreenFamily
import com.shlok.ezer.core.screen.uistate.tools.ScreenTool
import com.shlok.ezer.core.tool.AgentTool

const val PHONE = "phone"

const val PHONE_SNAPSHOT_PREFIX = "p"

internal val PHONE_FAMILY = ScreenFamily(PHONE, snapshotPrefix = PHONE_SNAPSHOT_PREFIX, routable = true, sandboxCallable = true, ownPrompts = setOf("observe", "back", "scroll", "type_text", "clear_text"))

internal interface PhoneTool : AgentTool {
    override val capability: String get() = PHONE
    override val sandboxCallable: Boolean get() = true
}

internal object PhoneGroup {
    val tools: List<AgentTool> = ScreenTool.of(PHONE_FAMILY) + listOf(
        PhoneQuery, PhoneFind, PhoneExtract, PhoneCollect, PhoneWait, PhoneEventTool,
        PhoneDialog, PhoneGesture, SetWheel, PhoneRun, DoEach, PhoneCommand, ListApps, LaunchApp, TakeUserApp, PresentToUser, AppAfterTask, ShareText, ShareAudio, ShareImage, ShareVideo, OpenLink,
        SetAlarm, SetTimer, ShowAlarms, AddCalendarEvent, BulkAddCalendarEvents,
    )
}
