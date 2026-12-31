package com.shlok.ezer.settings.ui

import androidx.compose.runtime.Composable
import com.shlok.ezer.settings.ui.models.ModelsPlace

/**
 * Pure navigation routes that settings screens can request from the app shell
 * without importing chat, task, voice, calls, or capsule feature screens directly.
 */
sealed interface SettingsRoute {
    data object Models : SettingsRoute

    /** A page below the models page, which lies under it. */
    data class ModelsAt(val place: ModelsPlace) : SettingsRoute
    data object WebSearch : SettingsRoute
    data object Memory : SettingsRoute
    data object Skills : SettingsRoute
    data object Files : SettingsRoute
    data object Plans : SettingsRoute
    data object MiniApps : SettingsRoute
    data object About : SettingsRoute
    data object Personas : SettingsRoute
    data object Voice : SettingsRoute
    data object Calls : SettingsRoute

    /** A page below "AI phone calls". Only the shell knows them, so it also names it. */
    data class CallsAt(val place: String) : SettingsRoute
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
    /** Names of the channels only the user can bring back. */
    val channelsAsking: List<String> = emptyList(),
    val hasDiscord: Boolean = false,
    val hasSlack: Boolean = false,
    val telegramBadge: (@Composable () -> Unit)? = null,
    val discordBadge: (@Composable () -> Unit)? = null,
    val slackBadge: (@Composable () -> Unit)? = null,
    val readNotices: Boolean = false,
    /** Reading is on, but Android took the access away. */
    val noticesBlocked: Boolean = false,
    /** Null while it is not known. */
    val callsOn: Boolean? = null,
    val callStepsLeft: Int = 0,
    /** The wake-up phrase is chosen, but the phone does not let Ezer listen. */
    val wakeBlocked: Boolean = false,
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
    /** Ways to start talking without opening the app: the assistant button and the wake-up phrase. */
    val handsFree: (@Composable () -> Unit)? = null,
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
    /** Settings on pages of other features, so the search finds them too. */
    val search: List<SettingsSearchExtra> = emptyList(),
)

/** One thing to find: on a [page] of the settings, or behind a [route]. [path] names the pages above it. */
data class SettingsSearchExtra(
    val id: String,
    val title: () -> String,
    val path: List<() -> String>,
    val page: SettingsPage? = null,
    val route: SettingsRoute? = null,
)
