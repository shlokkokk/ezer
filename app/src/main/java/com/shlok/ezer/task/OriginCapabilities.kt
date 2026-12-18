package com.shlok.ezer.task

import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance

data class OriginCapabilities(
    
    val childAgents: Boolean = false,
    
    val selfPort: Boolean = false,
    
    val deviceImports: Boolean = false,
    
    val schedule: Boolean = false,
    
    val scheduleAdmin: Boolean = false,
    
    val notices: Boolean = false,
    
    val channelOwner: Boolean = false,
    
    val media: Boolean = false,
) {
    companion object {
        fun of(run: RunProvenance): OriginCapabilities = when {
            run.ownerTask -> OriginCapabilities(childAgents = true, selfPort = run.origin == RunOrigin.Ui, deviceImports = true,
                schedule = run.origin != RunOrigin.Trigger, scheduleAdmin = run.origin != RunOrigin.Trigger,
                notices = true, channelOwner = true, media = true)
            run.origin == RunOrigin.Channel -> OriginCapabilities(schedule = true, scheduleAdmin = true)
            run.origin == RunOrigin.Mcp -> OriginCapabilities(childAgents = true)
            else -> OriginCapabilities()
        }
    }
}
