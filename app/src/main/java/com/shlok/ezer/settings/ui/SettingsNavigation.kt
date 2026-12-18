package com.shlok.ezer.settings.ui

enum class SettingsPage { Home, Advanced, AppAccess, PhoneOps, MessagingChannels, Telegram, Discord, Slack, AppPace, Capsule, CapsuleEntries, Language, Recommendations, Sandbox, Plugins, EnvVars, SelfCheck, ComputerAccess, McpServers, Root, Developer, DeviceDirectories, RunStats, Proactive, ProactiveDiag, Backup, WebSearch, Permissions }

internal fun SettingsPage.parent(): SettingsPage = when (this) {
    SettingsPage.Home -> SettingsPage.Home
    SettingsPage.Advanced, SettingsPage.PhoneOps,
    SettingsPage.MessagingChannels, SettingsPage.Capsule,
    SettingsPage.Language, SettingsPage.Recommendations,
    SettingsPage.Proactive, SettingsPage.Backup, SettingsPage.WebSearch,
    SettingsPage.ComputerAccess, SettingsPage.McpServers, SettingsPage.Permissions -> SettingsPage.Home
    SettingsPage.Telegram, SettingsPage.Discord, SettingsPage.Slack -> SettingsPage.MessagingChannels
    SettingsPage.CapsuleEntries -> SettingsPage.Capsule
    SettingsPage.Sandbox, SettingsPage.Plugins,
    SettingsPage.Root, SettingsPage.Developer -> SettingsPage.Advanced
    SettingsPage.EnvVars -> SettingsPage.Plugins
    SettingsPage.DeviceDirectories, SettingsPage.AppAccess, SettingsPage.SelfCheck, SettingsPage.AppPace -> SettingsPage.PhoneOps
    SettingsPage.RunStats, SettingsPage.ProactiveDiag -> SettingsPage.Developer
}

internal fun SettingsPage.backTo(entry: SettingsPage?, jump: SettingsJump? = null): SettingsPage? = when {
    this == entry -> null
    jump != null && jump.to == this -> jump.from
    else -> parent()
}

internal data class SettingsJump(val from: SettingsPage, val to: SettingsPage)

/** Depth in the settings hierarchy for directional NavSlide transitions. */
internal fun SettingsPage.depth(): Int = when (this) {
    SettingsPage.Home -> 0
    else -> 1 + parent().depth()
}
