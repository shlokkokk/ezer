package com.shlok.ezer.settings

import android.content.Context
import android.content.SharedPreferences
import com.shlok.ezer.contracts.SystemPermissionAccess
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Turns on the permissions Ezer needs once phone control can do it, each one a single time. A permission that was on before, or
 * that the user refused, is left alone afterwards: whoever turns one off wants it off.
 */
class AutoPermissions(
    private val prefs: SharedPreferences,
    private val isOn: (SystemPermission) -> Boolean,
    private val isUsed: (SystemPermission) -> Boolean,
    private val turnOn: suspend (SystemPermission) -> Boolean,
) {
    /** Says how many were turned on. */
    suspend fun run(): Int = oneAtATime.withLock {
        var changed = 0
        for (p in WANTED) {
            if (!isUsed(p)) continue
            if (isOn(p)) settle(prefs, p)
            else if (!settled(p) && turnOn(p)) {
                settle(prefs, p)
                changed++
            }
        }
        changed
    }

    private fun settled(p: SystemPermission) = prefs.getBoolean(p.name, false)

    companion object {
        private const val PREFS = "auto_permissions"
        private val WANTED = listOf(SystemPermission.Notifications, SystemPermission.ExactAlarm, SystemPermission.Phone, SystemPermission.Contacts)
        private val oneAtATime = Mutex()

        private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        private fun settle(prefs: SharedPreferences, p: SystemPermission) {
            if (!prefs.getBoolean(p.name, false)) prefs.edit().putBoolean(p.name, true).apply()
        }

        /** The user said no to [p] in Android's own question. */
        fun refused(context: Context, p: SystemPermission) = settle(prefs(context), p)

        /** [shell] runs commands with phone control and says whether all of them worked. */
        fun of(context: Context, shell: suspend (List<String>) -> Boolean): AutoPermissions {
            val app = context.applicationContext
            val access = (app as? SystemPermissionAccess.Owner)?.systemPermissionAccess
            return AutoPermissions(
                prefs(app),
                isOn = { p ->
                    when (p) {
                        SystemPermission.Notifications -> SystemPermissions.notificationsOn(app)
                        SystemPermission.ExactAlarm -> access?.canScheduleExactAlarms() ?: true
                        SystemPermission.Phone -> SystemPermissions.granted(app, SystemPermissions.PHONE)
                        SystemPermission.Contacts -> SystemPermissions.granted(app, SystemPermissions.CONTACTS)
                        else -> true
                    }
                },
                isUsed = { p -> if (p == SystemPermission.Phone || p == SystemPermission.Contacts) access?.callsEnabled() == true else true },
                turnOn = { p -> SystemPermissions.grantCommands(app, p).let { it.isNotEmpty() && shell(it) } },
            )
        }
    }
}
