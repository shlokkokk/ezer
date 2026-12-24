package com.shlok.ezer.contracts

interface SystemPermissionAccess {
    fun callsEnabled(): Boolean
    fun proactiveEnabled(): Boolean
    fun proactiveAuthorized(): Boolean
    fun canScheduleExactAlarms(): Boolean

    interface Owner {
        val systemPermissionAccess: SystemPermissionAccess
    }
}
