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

data class SettingsRowSummaries(
    val pluginsCount: Int = 0,
    val connectedChannels: Int = 0,
    val hasDiscord: Boolean = false,
    val hasSlack: Boolean = false,
    val telegramBadge: (@Composable () -> Unit)? = null,
    val discordBadge: (@Composable () -> Unit)? = null,
    val slackBadge: (@Composable () -> Unit)? = null,
    val readNotices: Boolean = false,
    val computerAccess: Boolean? = null,
    val connectedAis: Int = 0,
    val mcpServersCount: Int? = null,
    val memoryCount: Int? = null,
    val skillsCount: Int? = null,
    val capsuleModeLabel: String = "",
    val aboutTrailing: (@Composable androidx.compose.foundation.layout.RowScope.() -> Unit)? = null,
)

/**
 * Optional shell-supplied UI slots embedded inside settings pages so `settings`
 * can stay decoupled from concrete feature composables.
 */
data class SettingsSlots(
    val screenOff: (@Composable (onOpenPermission: (String) -> Unit) -> Unit)? = null,
    val recommendations: (@Composable (onBack: () -> Unit, onUse: (String) -> Unit) -> Unit)? = null,
    val capsule: (@Composable (onBack: () -> Unit, onOpenEntries: () -> Unit) -> Unit)? = null,
    val capsuleEntries: (@Composable (onBack: () -> Unit) -> Unit)? = null,
    val proactive: (@Composable (onBack: () -> Unit, onOpenPermission: (String) -> Unit) -> Unit)? = null,
    val proactiveDiag: (@Composable (onBack: () -> Unit) -> Unit)? = null,
    val runStats: (@Composable (onBack: () -> Unit) -> Unit)? = null,
    val computerAccess: (@Composable (onBack: () -> Unit, onOpenConversation: ((String) -> Unit)?) -> Unit)? = null,
    val mcpServers: (@Composable (onBack: () -> Unit) -> Unit)? = null,
    val telegram: (@Composable (onBack: () -> Unit) -> Unit)? = null,
    val discord: (@Composable (onBack: () -> Unit) -> Unit)? = null,
    val slack: (@Composable (onBack: () -> Unit) -> Unit)? = null,
    val selfCheck: (@Composable (com.shlok.ezer.settings.SystemStatus, onBack: () -> Unit) -> Unit)? = null,
    val developerTraceRows: (@Composable () -> Unit)? = null,
    val rowSummaries: (@Composable (updateVersion: String?, versionName: String) -> SettingsRowSummaries)? = null,
    val onMiniAppSelfTest: (suspend () -> List<String>)? = null,
    val plugins: (@Composable (onBack: () -> Unit, envVarCount: Int, onOpenEnvVars: () -> Unit) -> Unit)? = null,
    val deviceDirectories: (@Composable (onBack: () -> Unit) -> Unit)? = null,
    val backup: (@Composable (onBack: () -> Unit) -> Unit)? = null,
    val onOpenTerminal: (com.shlok.ezer.cap.sandbox.WorkspaceUsage) -> Unit = {},
    val grantNoticeAccess: suspend () -> Boolean = { false },
    val onOpenUrl: (String) -> Unit = {},
)
