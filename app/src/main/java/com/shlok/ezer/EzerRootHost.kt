package com.shlok.ezer

import android.content.Context
import com.shlok.ezer.about.AutomaticUpdates
import com.shlok.ezer.about.UpdateChecker
import com.shlok.ezer.calls.CallRuntime
import com.shlok.ezer.chat.ui.ChatViewModel
import com.shlok.ezer.contracts.AppScopeOwner
import com.shlok.ezer.core.engine.model.UsageLedger
import com.shlok.ezer.frontdesk.DeskRegistry
import com.shlok.ezer.record.RunRecordStore
import com.shlok.ezer.self.SelfUi
import com.shlok.ezer.settings.McpServerStore
import com.shlok.ezer.settings.PersonaStore
import com.shlok.ezer.task.TaskCenterState
import com.shlok.ezer.task.TaskEnvironment
import com.shlok.ezer.teach.TeachRuntime
import com.shlok.ezer.voice.VoiceInput

/**
 * What the main screen needs from the application, and nothing else.
 * Every member is read when a page uses it, so holding the host creates no lazy object.
 */
interface EzerRootHost :
    AppScopeOwner,
    AutomaticUpdates.Owner,
    CallRuntime.Owner,
    ChatViewModel.Owner,
    McpServerStore.Owner,
    PersonaStore.Owner,
    RunRecordStore.Owner,
    SelfUi.Owner,
    TaskCenterState.Owner,
    TaskEnvironment.Owner,
    TeachRuntime.Owner,
    UpdateChecker.Owner,
    VoiceInput.Owner {
    val desks: DeskRegistry
    val usage: UsageLedger

    /** Null until something needed calls. Asking starts nothing. */
    val callsOrNull: CallRuntime?

    companion object {
        fun of(context: Context): EzerRootHost = context.applicationContext as? EzerRootHost
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement EzerRootHost")
    }
}
