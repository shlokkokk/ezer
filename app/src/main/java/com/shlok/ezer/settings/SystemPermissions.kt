package com.shlok.ezer.settings

import android.Manifest
import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import com.shlok.ezer.cap.phone.PhoneServices
import com.shlok.ezer.contracts.SettingsFocusKey
import com.shlok.ezer.contracts.SystemPermissionAccess
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.core.device.shell.PermissionCommands
import com.shlok.ezer.settings.AccessibilityState
import com.shlok.ezer.settings.Prerequisites
import com.shlok.ezer.settings.SystemStatus

enum class SystemPermission(val focusKey: String) {
    Accessibility(SettingsFocusKey.ACCESSIBILITY),
    Notifications(SettingsFocusKey.PERM_NOTIFICATIONS),
    Battery(SettingsFocusKey.SCREEN_OFF_BATTERY),
    ExactAlarm(SettingsFocusKey.SCREEN_OFF_ALARM),
    NotificationAccess(SettingsFocusKey.PERM_NOTIFICATION_ACCESS),
    Phone(SettingsFocusKey.PERM_PHONE),
    Contacts(SettingsFocusKey.PERM_CONTACTS);

    
    val always: Boolean get() = this in listOf(Accessibility, Notifications, Battery, ExactAlarm)
}

enum class PermissionLevel { On, Partly, Off }

data class PermissionRow(val permission: SystemPermission, val level: PermissionLevel, val used: Boolean, val lowered: Int = 0) {
    val missing: Boolean get() = used && (level == PermissionLevel.Off || lowered > 0)
}

object SystemPermissions {
    val PHONE = listOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.CALL_PHONE)
    val CONTACTS = listOf(Manifest.permission.READ_CONTACTS)

    fun read(context: Context, status: SystemStatus): List<PermissionRow> {
        val access = (context.applicationContext as? SystemPermissionAccess.Owner)?.systemPermissionAccess
        val callsOn = access?.callsEnabled() ?: false
        val proactiveEnabled = access?.proactiveEnabled() ?: false
        val proactiveAuthorized = access?.proactiveAuthorized() ?: false
        val exactAlarm = access?.canScheduleExactAlarms() ?: true
        val modern = status.sdkInt >= Prerequisites.MIN_SDK
        return SystemPermission.entries.map { p ->
            val level = when (p) {
                SystemPermission.Accessibility -> on(status.accessibility == AccessibilityState.On)
                SystemPermission.Notifications -> on(notificationsOn(context))
                SystemPermission.Battery -> battery(context)
                SystemPermission.ExactAlarm -> on(exactAlarm)
                SystemPermission.NotificationAccess -> on(proactiveAuthorized)
                SystemPermission.Phone -> on(granted(context, PHONE))
                SystemPermission.Contacts -> on(granted(context, CONTACTS))
            }
            val used = when (p) {
                SystemPermission.Accessibility -> modern
                SystemPermission.NotificationAccess -> proactiveEnabled
                SystemPermission.Phone, SystemPermission.Contacts -> callsOn
                else -> true
            }
            val lowered = if (p == SystemPermission.Notifications && level == PermissionLevel.On) {
                listOf(status.attentionLowered, status.resultLowered).count { it }
            } else 0
            PermissionRow(p, level, used, lowered)
        }
    }

    fun missing(context: Context, status: SystemStatus): List<SystemPermission> =
        read(context, status).filter { it.missing }.map { it.permission }

    fun notificationsOn(context: Context): Boolean = runCatching {
        val granted = Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        granted && context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() != false
    }.getOrDefault(true)

    
    fun battery(context: Context): PermissionLevel = runCatching {
        val activity = context.getSystemService(ActivityManager::class.java)
        val power = context.getSystemService(PowerManager::class.java)
        when {
            activity?.isBackgroundRestricted == true -> PermissionLevel.Off
            power?.isIgnoringBatteryOptimizations(context.packageName) == false -> PermissionLevel.Partly
            else -> PermissionLevel.On
        }
    }.getOrDefault(PermissionLevel.On)

    fun granted(context: Context, permissions: List<String>): Boolean =
        permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun on(b: Boolean) = if (b) PermissionLevel.On else PermissionLevel.Off

    
    suspend fun grantViaHelper(context: Context, p: SystemPermission): Boolean {
        val services = PhoneServices.of(context)
        if (services.shellControl.status.value != BuiltinShellStatus.Running) return false
        val pkg = context.packageName
        val user = Process.myUid() / 100_000
        val commands = when (p) {
            SystemPermission.Notifications ->
                if (Build.VERSION.SDK_INT >= 33) listOf("pm grant --user $user $pkg ${Manifest.permission.POST_NOTIFICATIONS}") else return false
            SystemPermission.Battery -> listOf("appops set --user $user $pkg RUN_ANY_IN_BACKGROUND allow", PermissionCommands.whitelistAdd(pkg))
            SystemPermission.ExactAlarm ->
                if (Build.VERSION.SDK_INT >= 31) listOf("appops set --user $user $pkg SCHEDULE_EXACT_ALARM allow") else return false
            SystemPermission.Phone -> PHONE.map { "pm grant --user $user $pkg $it" }
            SystemPermission.Contacts -> CONTACTS.map { "pm grant --user $user $pkg $it" }
            SystemPermission.Accessibility, SystemPermission.NotificationAccess -> return false
        }
        return runCatching {
            commands.all { cmd ->
                PermissionCommands.exitCode(services.shellManager.commandRunner.exec(PermissionCommands.checked(cmd))) == 0
            }
        }.getOrDefault(false)
    }
}
