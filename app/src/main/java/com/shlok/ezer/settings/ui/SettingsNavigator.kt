package com.shlok.ezer.settings.ui

import androidx.compose.runtime.Composable

/**
 * Pure navigation routes that settings screens can request from the app shell
 * without importing chat, task, voice, calls, or capsule feature screens directly.
 */
sealed interface SettingsRoute {
    data object Models : SettingsRoute
    data object Memory : SettingsRoute
    data object Skills : SettingsRoute
    data object Files : SettingsRoute
    data object Plans : SettingsRoute
    data object MiniApps : SettingsRoute
    data object About : SettingsRoute
    data object Personas : SettingsRoute
    data object Voice : SettingsRoute
    data object Calls : SettingsRoute
    data object Capsule : SettingsRoute
    data class Conversation(val conversationId: String) : SettingsRoute
    data class ModelRoute(val route: SettingsModelRoute) : SettingsRoute
}

/**
 * Narrow navigator contract used by settings screens to open destinations outside `settings`.
 */
fun interface SettingsNavigator {
    fun open(route: SettingsRoute)

    companion object {
        val NoOp: SettingsNavigator = SettingsNavigator {}
    }
}

/**
 * Optional shell-supplied UI slots embedded inside settings pages so `settings`
 * can stay decoupled from concrete feature composables.
 */
data class SettingsSlots(
    val screenOff: (@Composable (onOpenPermission: (String) -> Unit) -> Unit)? = null,
)
