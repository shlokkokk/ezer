package com.shlok.ezer.contracts

interface SystemPermissionAccess {
    fun callsEnabled(): Boolean
    /** Steps left before AI phone calls work, 0 while they are off. */
    fun callStepsLeft(): Int = 0
    fun proactiveEnabled(): Boolean
    fun proactiveAuthorized(): Boolean
    fun canScheduleExactAlarms(): Boolean

    interface Owner {
        val systemPermissionAccess: SystemPermissionAccess
    }
}
