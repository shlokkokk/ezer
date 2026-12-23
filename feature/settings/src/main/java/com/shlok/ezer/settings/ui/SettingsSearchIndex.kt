package com.shlok.ezer.settings.ui

import com.shlok.ezer.feature.settings.R
import com.shlok.ezer.voice.R as VoiceR
import com.shlok.ezer.device.R as DeviceR
import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.settings.ui.SettingsDestination.ModelRoute
import com.shlok.ezer.settings.ui.SettingsDestination.Page

internal object SettingsSearchIndex {
    private val MODEL = R.string.settings_model
    private val PERMISSIONS = R.string.settings_permissions
    private val ADVANCED = R.string.settings_advanced
    
    private val SIDEBAR = R.string.settings_path_sidebar

    private fun pageItem(
        page: SettingsPage,
        key: String,
        title: Int,
        path: List<Int>,
        requires: SettingsRequirement? = null,
        aliases: List<Int> = emptyList(),
    ) = SettingsSearchEntry(key, Page(page, key), title, path, requires, aliases)

    private fun modelRoute(
        id: String,
        route: SettingsModelRoute,
        title: Int,
        path: List<Int> = listOf(MODEL),
    ) = SettingsSearchEntry(id, ModelRoute(route), title, path, SettingsRequirement.ModelSubPages)

    val entries: List<SettingsSearchEntry> = listOf(
        SettingsSearchEntry("models", SettingsDestination.Models, MODEL),
        modelRoute("usage", SettingsModelRoute.Usage, R.string.usage_title),
        modelRoute("voice_stt", SettingsModelRoute.Speech, VoiceR.string.voice_hub_stt, listOf(MODEL, VoiceR.string.voice_hub_group)),
        modelRoute("voice_tts", SettingsModelRoute.Voice, VoiceR.string.voice_hub_tts, listOf(MODEL, VoiceR.string.voice_hub_group)),
        modelRoute("call_mode", SettingsModelRoute.CallMode, VoiceR.string.voice_hub_call_mode, listOf(MODEL, VoiceR.string.voice_hub_group)),
        modelRoute("voice_services", SettingsModelRoute.VoiceServices, VoiceR.string.voice_hub_services, listOf(MODEL, R.string.models_providers)),
        modelRoute("image_model", SettingsModelRoute.Image, R.string.role_image),
        modelRoute("video_model", SettingsModelRoute.Video, R.string.role_video),
        SettingsSearchEntry("web_search", Page(SettingsPage.WebSearch), R.string.web_search_title, listOf(MODEL)),

        SettingsSearchEntry("phone_ops", Page(SettingsPage.PhoneOps), DeviceR.string.settings_phone_ops, emptyList()),
        SettingsSearchEntry(
            "helper", Page(SettingsPage.PhoneOps, SettingsFocusKey.WIRELESS), R.string.phone_connection, listOf(DeviceR.string.settings_phone_ops),
            SettingsRequirement.Recovery,
            aliases = listOf(DesignR.string.selfcheck_check_helper, R.string.phone_transport_wireless, R.string.phone_start_usb),
        ),
        pageItem(SettingsPage.PhoneOps, SettingsFocusKey.SHIZUKU, R.string.phone_shizuku_group, listOf(DeviceR.string.settings_phone_ops, R.string.phone_connection), SettingsRequirement.Recovery),
        pageItem(SettingsPage.PhoneOps, SettingsFocusKey.SPLASH_SKIP, R.string.settings_splash_skip, listOf(DeviceR.string.settings_phone_ops)),
        pageItem(SettingsPage.PhoneOps, SettingsFocusKey.LOCK_SCREEN_TASKS, DesignR.string.device_local_title, listOf(DeviceR.string.settings_phone_ops, DesignR.string.plans_screen_off_title)),
        pageItem(SettingsPage.PhoneOps, SettingsFocusKey.LOCK_SCREEN_CREDENTIAL, DesignR.string.device_access_credential, listOf(DeviceR.string.settings_phone_ops, DesignR.string.plans_screen_off_title)),
        SettingsSearchEntry("permissions", Page(SettingsPage.Permissions), R.string.settings_permissions, emptyList()),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.ACCESSIBILITY, R.string.settings_a11y, listOf(PERMISSIONS)),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.PERM_NOTIFICATIONS, R.string.perm_notifications, listOf(PERMISSIONS)),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.SCREEN_OFF_BATTERY, R.string.perm_battery, listOf(PERMISSIONS)),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.SCREEN_OFF_ALARM, R.string.plans_screen_off_alarm, listOf(PERMISSIONS)),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.PERM_NOTIFICATION_ACCESS, R.string.perm_listener, listOf(PERMISSIONS)),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.PERM_PHONE, R.string.perm_phone, listOf(PERMISSIONS)),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.PERM_CONTACTS, R.string.perm_contacts, listOf(PERMISSIONS)),
        SettingsSearchEntry("device_directories", Page(SettingsPage.DeviceDirectories), R.string.device_dirs_entry, listOf(DeviceR.string.settings_phone_ops, R.string.phone_ops_group_work)),
        SettingsSearchEntry("app_access", Page(SettingsPage.AppAccess), R.string.appaccess_title, listOf(DeviceR.string.settings_phone_ops)),
        SettingsSearchEntry("proactive", Page(SettingsPage.Proactive), DesignR.string.proactive_title, emptyList()),
        SettingsSearchEntry("proactive_apps", Page(SettingsPage.Proactive), DesignR.string.proactive_apps_title, listOf(DesignR.string.proactive_title)),
        SettingsSearchEntry("proactive_diag", Page(SettingsPage.ProactiveDiag), DesignR.string.proactive_diag_title, listOf(ADVANCED, R.string.settings_developer), SettingsRequirement.Developer),
        SettingsSearchEntry("messaging_channels", Page(SettingsPage.MessagingChannels), DesignR.string.messaging_channels_title, emptyList()),
        SettingsSearchEntry("telegram", Page(SettingsPage.Telegram), DesignR.string.telegram_title, listOf(DesignR.string.messaging_channels_title)),
        SettingsSearchEntry("discord", Page(SettingsPage.Discord), DesignR.string.discord_title, listOf(DesignR.string.messaging_channels_title)),
        SettingsSearchEntry("slack", Page(SettingsPage.Slack), DesignR.string.slack_title, listOf(DesignR.string.messaging_channels_title)),

        pageItem(SettingsPage.PhoneOps, SettingsFocusKey.OPERATING_PACE, R.string.settings_pace, listOf(DeviceR.string.settings_phone_ops, R.string.phone_ops_group_work)),
        SettingsSearchEntry("app_pace", Page(SettingsPage.AppPace), R.string.settings_pace_per_app, listOf(DeviceR.string.settings_phone_ops, R.string.settings_pace)),

        SettingsSearchEntry("capsule", Page(SettingsPage.Capsule), DesignR.string.capsule_settings_title, emptyList()),
        pageItem(SettingsPage.Capsule, SettingsFocusKey.CAPSULE_IDLE_OPACITY, DesignR.string.capsule_idle_opacity, listOf(DesignR.string.capsule_settings_title)),
        pageItem(SettingsPage.Capsule, SettingsFocusKey.CAPSULE_CARD_SIZE, DesignR.string.capsule_card_size, listOf(DesignR.string.capsule_settings_title)),
        pageItem(SettingsPage.Capsule, SettingsFocusKey.CAPSULE_HIDE_AT_EDGE, DesignR.string.capsule_hide_at_edge, listOf(DesignR.string.capsule_settings_title)),
        pageItem(SettingsPage.Capsule, SettingsFocusKey.CAPSULE_HIDE_FULLSCREEN, DesignR.string.capsule_hide_fullscreen, listOf(DesignR.string.capsule_settings_title)),
        pageItem(SettingsPage.Capsule, SettingsFocusKey.CAPSULE_QUICK_SETTINGS, DesignR.string.capsule_tile_enabled, listOf(DesignR.string.capsule_settings_title)),
        SettingsSearchEntry("capsule_entries", Page(SettingsPage.CapsuleEntries), DesignR.string.capsule_entries_title, listOf(DesignR.string.capsule_settings_title)),
        pageItem(SettingsPage.CapsuleEntries, SettingsFocusKey.CAPSULE_HOLD_TO_TALK, DesignR.string.capsule_entries_hold_to_talk, listOf(DesignR.string.capsule_settings_title, DesignR.string.capsule_entries_title)),

        SettingsSearchEntry("language", Page(SettingsPage.Language), R.string.settings_language_appearance, emptyList()),
        pageItem(
            SettingsPage.Language,
            SettingsFocusKey.APPEARANCE,
            R.string.appearance_group,
            listOf(R.string.settings_language_appearance),
            aliases = listOf(R.string.appearance_light, R.string.appearance_dark),
        ),
        pageItem(SettingsPage.Language, SettingsFocusKey.ACCENT_COLOR, R.string.accent_group, listOf(R.string.settings_language_appearance)),
        pageItem(SettingsPage.Language, SettingsFocusKey.BACKGROUND_SKIN, R.string.skin_group, listOf(R.string.settings_language_appearance)),
        pageItem(SettingsPage.Language, SettingsFocusKey.CUSTOM_LOGO, R.string.logo_group, listOf(R.string.settings_language_appearance)),
        pageItem(SettingsPage.Language, SettingsFocusKey.APP_LANGUAGE, R.string.language_title, listOf(R.string.settings_language_appearance)),

        SettingsSearchEntry("personas", SettingsDestination.Personas, DesignR.string.persona_title, emptyList(), SettingsRequirement.Personas),

        SettingsSearchEntry("backup", Page(SettingsPage.Backup), DesignR.string.backup_title, emptyList()),

        SettingsSearchEntry("advanced", Page(SettingsPage.Advanced), ADVANCED, emptyList()),
        SettingsSearchEntry("computer_access", Page(SettingsPage.ComputerAccess), DesignR.string.mcp_title, emptyList()),
        SettingsSearchEntry("mcp_servers", Page(SettingsPage.McpServers), DesignR.string.mcp_servers_title, emptyList(), SettingsRequirement.McpServers),
        SettingsSearchEntry("skills", SettingsDestination.Skills, DesignR.string.memory_skills, emptyList(), SettingsRequirement.Memory),
        SettingsSearchEntry("memory", SettingsDestination.Memory, DesignR.string.memory_memory, emptyList(), SettingsRequirement.Memory),
        SettingsSearchEntry("plugins", Page(SettingsPage.Plugins), DesignR.string.plugins_title, listOf(ADVANCED, R.string.settings_extensions)),
        SettingsSearchEntry("root", Page(SettingsPage.Root), DeviceR.string.phone_root_group, listOf(ADVANCED, R.string.settings_extensions), SettingsRequirement.Root),
        SettingsSearchEntry("env_vars", Page(SettingsPage.EnvVars), DesignR.string.env_vars_title, listOf(ADVANCED, R.string.settings_extensions, DesignR.string.plugins_title)),
        SettingsSearchEntry("proxy", SettingsDestination.Proxy, R.string.net_proxy, listOf(ADVANCED, R.string.settings_advanced_other)),
        SettingsSearchEntry(
            "sandbox", Page(SettingsPage.Sandbox), R.string.settings_sandbox, listOf(ADVANCED, R.string.settings_extensions), SettingsRequirement.Sandbox,
            aliases = listOf(R.string.settings_sandbox_aliases),
        ),
        pageItem(SettingsPage.Sandbox, SettingsFocusKey.SANDBOX_NETWORK, R.string.sandbox_network, listOf(ADVANCED, R.string.settings_sandbox), SettingsRequirement.Sandbox),
        pageItem(SettingsPage.Sandbox, SettingsFocusKey.SANDBOX_USAGE, R.string.sandbox_usage, listOf(ADVANCED, R.string.settings_sandbox), SettingsRequirement.Sandbox),
        pageItem(SettingsPage.Sandbox, SettingsFocusKey.SANDBOX_RESET, R.string.sandbox_reset, listOf(ADVANCED, R.string.settings_sandbox), SettingsRequirement.Sandbox),
        SettingsSearchEntry("self_check", Page(SettingsPage.SelfCheck), DesignR.string.selfcheck_title, listOf(DeviceR.string.settings_phone_ops), SettingsRequirement.Recovery),
        SettingsSearchEntry("developer", Page(SettingsPage.Developer), R.string.settings_developer, listOf(ADVANCED, R.string.settings_advanced_other), SettingsRequirement.Developer),
        SettingsSearchEntry("run_stats", Page(SettingsPage.RunStats), DesignR.string.metrics_title, listOf(ADVANCED, R.string.settings_developer), SettingsRequirement.Developer),

        SettingsSearchEntry("about", SettingsDestination.About, DesignR.string.settings_about, emptyList()),

        SettingsSearchEntry("plans", SettingsDestination.Plans, DesignR.string.drawer_plans, listOf(SIDEBAR)),
        SettingsSearchEntry("miniapps", SettingsDestination.MiniApps, DesignR.string.miniapp_flag_title, listOf(SIDEBAR)),
        SettingsSearchEntry("files", SettingsDestination.Files, DesignR.string.file_library_title, listOf(SIDEBAR)),
        SettingsSearchEntry("recommendations", Page(SettingsPage.Recommendations), DesignR.string.recommendations_title, listOf(SIDEBAR)),
    )

    
    val unindexedPages: Map<SettingsPage, String> = mapOf(
        SettingsPage.Home to "Settings home itself; the search box lives on this page",
    )

    
    fun available(have: Set<SettingsRequirement>): List<SettingsSearchEntry> =
        entries.filter { e -> e.requires.let { it == null || it in have } }

    
    fun resolve(entries: List<SettingsSearchEntry>, text: (Int) -> String): List<SettingsSearchItem> =
        entries.map { e ->
            SettingsSearchItem(e, text(e.title), e.path.joinToString(PATH_SEPARATOR) { text(it) }, e.aliases.map(text))
        }

    private const val PATH_SEPARATOR = " › "
}
