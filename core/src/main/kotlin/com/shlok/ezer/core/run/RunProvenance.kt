package com.shlok.ezer.core.run

enum class RunOrigin { Ui, Channel, Trigger, Mcp, Child }

enum class Attendance { Present, Reachable, Unattended }

data class RunProvenance(
    val origin: RunOrigin = RunOrigin.Ui,
    val attendance: Attendance = Attendance.Present,
    
    val groupChat: Boolean = false,
    
    val ownerParent: Boolean = false,
) {
    
    val ownerTask: Boolean get() = !groupChat && (origin in OWNER_ORIGINS || origin == RunOrigin.Child && ownerParent)

    private companion object {
        val OWNER_ORIGINS = setOf(RunOrigin.Ui, RunOrigin.Channel, RunOrigin.Trigger)
    }
}
