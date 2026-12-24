package com.shlok.ezer.settings.ui

import androidx.compose.runtime.saveable.listSaver

enum class SettingsPage { Home, Advanced, AppAccess, PhoneOps, MessagingChannels, Telegram, Discord, Slack, AppPace, Capsule, CapsuleEntries, Language, Recommendations, Sandbox, Plugins, EnvVars, SelfCheck, ComputerAccess, McpServers, Root, Developer, DeviceDirectories, RunStats, Proactive, ProactiveDiag, Backup, WebSearch, Permissions, Assistant, VoiceCalls, Connections, Safety, App, People, Trusted }

internal fun SettingsPage.parent(): SettingsPage = when (this) {
    SettingsPage.Home -> SettingsPage.Home
    SettingsPage.Assistant, SettingsPage.VoiceCalls, SettingsPage.PhoneOps, SettingsPage.Capsule,
    SettingsPage.Connections, SettingsPage.Safety, SettingsPage.App, SettingsPage.WebSearch -> SettingsPage.Home
    SettingsPage.Recommendations, SettingsPage.Proactive -> SettingsPage.Assistant
    SettingsPage.MessagingChannels, SettingsPage.ComputerAccess, SettingsPage.McpServers -> SettingsPage.Connections
    SettingsPage.Permissions, SettingsPage.AppAccess, SettingsPage.People, SettingsPage.Trusted -> SettingsPage.Safety
    SettingsPage.EnvVars -> SettingsPage.Plugins
    // Advanced has no page of its own any more. The name stays, because it may be saved.
    SettingsPage.Language, SettingsPage.Backup, SettingsPage.Advanced, SettingsPage.Sandbox, SettingsPage.Plugins,
    SettingsPage.Root, SettingsPage.Developer -> SettingsPage.App
    SettingsPage.Telegram, SettingsPage.Discord, SettingsPage.Slack -> SettingsPage.MessagingChannels
    SettingsPage.CapsuleEntries -> SettingsPage.Capsule
    SettingsPage.DeviceDirectories, SettingsPage.SelfCheck, SettingsPage.AppPace -> SettingsPage.PhoneOps
    SettingsPage.RunStats, SettingsPage.ProactiveDiag -> SettingsPage.Developer
}

/** The pages opened one after another, the shown one last. Back always returns to the page it was opened from. */
internal data class SettingsTrail(val pages: List<SettingsPage>) {
    val page: SettingsPage get() = pages.last()

    /** A page that is already open further back is returned to, so the trail never runs in circles. */
    fun open(next: SettingsPage): SettingsTrail {
        val at = pages.indexOf(next)
        return SettingsTrail(if (at < 0) pages + next else pages.take(at + 1))
    }

    /** Null when back leaves settings. */
    fun back(): SettingsTrail? = if (pages.size > 1) SettingsTrail(pages.dropLast(1)) else null

    companion object {
        fun from(first: SettingsPage?) = SettingsTrail(listOf(first ?: SettingsPage.Home))

        /** Empty means none is waiting. */
        val WaitingSaver = listSaver<SettingsTrail?, String>(
            save = { trail -> trail?.pages.orEmpty().map { it.name } },
            restore = { names -> names.mapNotNull { n -> SettingsPage.entries.find { it.name == n } }.takeIf { it.isNotEmpty() }?.let(::SettingsTrail) },
        )

        val Saver = listSaver<SettingsTrail, String>(
            save = { trail -> trail.pages.map { it.name } },
            restore = { names -> SettingsTrail(names.mapNotNull { n -> SettingsPage.entries.find { it.name == n } }.ifEmpty { listOf(SettingsPage.Home) }) },
        )
    }
}

/** What the slide shows: the same page can lie at a different depth, depending on where it was opened. */
internal data class ShownPage(val page: SettingsPage, val depth: Int)

/** How deep the page lies when opened through its sections. */
internal fun SettingsPage.depth(): Int = when (this) {
    SettingsPage.Home -> 0
    else -> 1 + parent().depth()
}
