package com.shlok.ezer.cap.phone.setup

import android.content.Context
import com.shlok.ezer.cap.phone.PhoneServices
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.core.device.shell.PermissionCommands

/** Runs permission commands through the built-in shell helper. True only when the helper runs and every command worked. */
suspend fun runViaHelper(context: Context, commands: List<String>): Boolean {
    val services = PhoneServices.of(context)
    if (commands.isEmpty() || services.shellControl.status.value != BuiltinShellStatus.Running) return false
    return runCatching {
        commands.all { cmd ->
            PermissionCommands.exitCode(services.shellManager.commandRunner.exec(PermissionCommands.checked(cmd))) == 0
        }
    }.getOrDefault(false)
}
