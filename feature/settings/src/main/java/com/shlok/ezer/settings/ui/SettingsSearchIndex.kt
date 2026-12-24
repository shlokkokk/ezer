package com.shlok.ezer.settings.ui

import com.shlok.ezer.contracts.SettingsFocusKey
import com.shlok.ezer.settings.ui.SettingsDestination.ModelRoute
import com.shlok.ezer.settings.ui.SettingsDestination.Page
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.device
import com.shlok.ezer.strings.voiceEngine
import com.shlok.ezer.strings.settings

internal object SettingsSearchIndex {
    private val MODEL = S.settings::model
    private val PERMISSIONS = S.settings::permissions
    private val ADVANCED = S.settings::advanced
    
    private val SIDEBAR = S.settings::pathSidebar

    private fun pageItem(
        page: SettingsPage,
        key: String,
        title: () -> String,
        path: List<() -> String>,
        requires: SettingsRequirement? = null,
        aliases: List<() -> String> = emptyList(),
    ) = SettingsSearchEntry(key, Page(page, key), title, path, requires, aliases)

    private fun modelRoute(
        id: String,
        route: SettingsModelRoute,
        title: () -> String,
        path: List<() -> String> = listOf(MODEL),
    ) = SettingsSearchEntry(id, ModelRoute(route), title, path, SettingsRequirement.ModelSubPages)

    val entries: List<SettingsSearchEntry> = listOf(
        SettingsSearchEntry("models", SettingsDestination.Models, MODEL),
        modelRoute("usage", SettingsModelRoute.Usage, S.settings::usageTitle),
        modelRoute("voice_stt", SettingsModelRoute.Speech, S.voiceEngine::hubStt, listOf(MODEL, S.voiceEngine::hubGroup)),
        modelRoute("voice_tts", SettingsModelRoute.Voice, S.voiceEngine::hubTts, listOf(MODEL, S.voiceEngine::hubGroup)),
        modelRoute("call_mode", SettingsModelRoute.CallMode, S.voiceEngine::hubCallMode, listOf(MODEL, S.voiceEngine::hubGroup)),
        modelRoute("voice_services", SettingsModelRoute.VoiceServices, S.voiceEngine::hubServices, listOf(MODEL, S.settings::modelsProviders)),
        modelRoute("image_model", SettingsModelRoute.Image, S.settings::roleImage),
        modelRoute("video_model", SettingsModelRoute.Video, S.settings::roleVideo),
        SettingsSearchEntry("web_search", Page(SettingsPage.WebSearch), S.settings::webSearchTitle, listOf(MODEL)),

        SettingsSearchEntry("phone_ops", Page(SettingsPage.PhoneOps), S.device::settingsPhoneOps, emptyList()),
        SettingsSearchEntry(
            "helper", Page(SettingsPage.PhoneOps, SettingsFocusKey.WIRELESS), S.settings::phoneConnection, listOf(S.device::settingsPhoneOps),
            SettingsRequirement.Recovery,
            aliases = listOf(S.design::selfcheckCheckHelper, S.settings::phoneTransportWireless, S.settings::phoneStartUsb),
        ),
        pageItem(SettingsPage.PhoneOps, SettingsFocusKey.SHIZUKU, S.settings::phoneShizukuGroup, listOf(S.device::settingsPhoneOps, S.settings::phoneConnection), SettingsRequirement.Recovery),
        pageItem(SettingsPage.PhoneOps, SettingsFocusKey.SPLASH_SKIP, S.settings::splashSkip, listOf(S.device::settingsPhoneOps)),
        pageItem(SettingsPage.PhoneOps, SettingsFocusKey.LOCK_SCREEN_TASKS, S.design::deviceLocalTitle, listOf(S.device::settingsPhoneOps, S.design::plansScreenOffTitle)),
        pageItem(SettingsPage.PhoneOps, SettingsFocusKey.LOCK_SCREEN_CREDENTIAL, S.design::deviceAccessCredential, listOf(S.device::settingsPhoneOps, S.design::plansScreenOffTitle)),
        SettingsSearchEntry("permissions", Page(SettingsPage.Permissions), S.settings::permissions, emptyList()),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.ACCESSIBILITY, S.settings::a11y, listOf(PERMISSIONS)),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.PERM_NOTIFICATIONS, S.settings::permNotifications, listOf(PERMISSIONS)),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.SCREEN_OFF_BATTERY, S.settings::permBattery, listOf(PERMISSIONS)),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.SCREEN_OFF_ALARM, S.settings::plansScreenOffAlarm, listOf(PERMISSIONS)),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.PERM_NOTIFICATION_ACCESS, S.settings::permListener, listOf(PERMISSIONS)),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.PERM_PHONE, S.settings::permPhone, listOf(PERMISSIONS)),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.PERM_CONTACTS, S.settings::permContacts, listOf(PERMISSIONS)),
        SettingsSearchEntry("device_directories", Page(SettingsPage.DeviceDirectories), S.settings::deviceDirsEntry, listOf(S.device::settingsPhoneOps, S.settings::phoneOpsGroupWork)),
        SettingsSearchEntry("app_access", Page(SettingsPage.AppAccess), S.settings::appaccessTitle, listOf(S.device::settingsPhoneOps)),
        SettingsSearchEntry("proactive", Page(SettingsPage.Proactive), S.design::proactiveTitle, emptyList()),
        SettingsSearchEntry("proactive_apps", Page(SettingsPage.Proactive), S.design::proactiveAppsTitle, listOf(S.design::proactiveTitle)),
        SettingsSearchEntry("proactive_diag", Page(SettingsPage.ProactiveDiag), S.design::proactiveDiagTitle, listOf(ADVANCED, S.settings::developer), SettingsRequirement.Developer),
        SettingsSearchEntry("messaging_channels", Page(SettingsPage.MessagingChannels), S.design::messagingChannelsTitle, emptyList()),
        SettingsSearchEntry("telegram", Page(SettingsPage.Telegram), S.design::telegramTitle, listOf(S.design::messagingChannelsTitle)),
        SettingsSearchEntry("discord", Page(SettingsPage.Discord), S.design::discordTitle, listOf(S.design::messagingChannelsTitle)),
        SettingsSearchEntry("slack", Page(SettingsPage.Slack), S.design::slackTitle, listOf(S.design::messagingChannelsTitle)),

        pageItem(SettingsPage.PhoneOps, SettingsFocusKey.OPERATING_PACE, S.settings::pace, listOf(S.device::settingsPhoneOps, S.settings::phoneOpsGroupWork)),
        SettingsSearchEntry("app_pace", Page(SettingsPage.AppPace), S.settings::pacePerApp, listOf(S.device::settingsPhoneOps, S.settings::pace)),

        SettingsSearchEntry("capsule", Page(SettingsPage.Capsule), S.design::capsuleSettingsTitle, emptyList()),
        pageItem(SettingsPage.Capsule, SettingsFocusKey.CAPSULE_IDLE_OPACITY, S.design::capsuleIdleOpacity, listOf(S.design::capsuleSettingsTitle)),
        pageItem(SettingsPage.Capsule, SettingsFocusKey.CAPSULE_CARD_SIZE, S.design::capsuleCardSize, listOf(S.design::capsuleSettingsTitle)),
        pageItem(SettingsPage.Capsule, SettingsFocusKey.CAPSULE_HIDE_AT_EDGE, S.design::capsuleHideAtEdge, listOf(S.design::capsuleSettingsTitle)),
        pageItem(SettingsPage.Capsule, SettingsFocusKey.CAPSULE_HIDE_FULLSCREEN, S.design::capsuleHideFullscreen, listOf(S.design::capsuleSettingsTitle)),
        pageItem(SettingsPage.Capsule, SettingsFocusKey.CAPSULE_QUICK_SETTINGS, S.design::capsuleTileEnabled, listOf(S.design::capsuleSettingsTitle)),
        SettingsSearchEntry("capsule_entries", Page(SettingsPage.CapsuleEntries), S.design::capsuleEntriesTitle, listOf(S.design::capsuleSettingsTitle)),
        pageItem(SettingsPage.CapsuleEntries, SettingsFocusKey.CAPSULE_HOLD_TO_TALK, S.design::capsuleEntriesHoldToTalk, listOf(S.design::capsuleSettingsTitle, S.design::capsuleEntriesTitle)),

        SettingsSearchEntry("language", Page(SettingsPage.Language), S.settings::languageAppearance, emptyList()),
        pageItem(
            SettingsPage.Language,
            SettingsFocusKey.APPEARANCE,
            S.settings::appearanceGroup,
            listOf(S.settings::languageAppearance),
            aliases = listOf(S.settings::appearanceLight, S.settings::appearanceDark),
        ),
        pageItem(SettingsPage.Language, SettingsFocusKey.ACCENT_COLOR, S.settings::accentGroup, listOf(S.settings::languageAppearance)),
        pageItem(SettingsPage.Language, SettingsFocusKey.BACKGROUND_SKIN, S.settings::skinGroup, listOf(S.settings::languageAppearance)),
        pageItem(SettingsPage.Language, SettingsFocusKey.CUSTOM_LOGO, S.settings::logoGroup, listOf(S.settings::languageAppearance)),
        pageItem(SettingsPage.Language, SettingsFocusKey.APP_LANGUAGE, S.settings::languageTitle, listOf(S.settings::languageAppearance)),

        SettingsSearchEntry("personas", SettingsDestination.Personas, S.design::personaTitle, emptyList(), SettingsRequirement.Personas),

        SettingsSearchEntry("backup", Page(SettingsPage.Backup), S.design::backupTitle, emptyList()),

        SettingsSearchEntry("advanced", Page(SettingsPage.Advanced), ADVANCED, emptyList()),
        SettingsSearchEntry("computer_access", Page(SettingsPage.ComputerAccess), S.design::mcpTitle, emptyList()),
        SettingsSearchEntry("mcp_servers", Page(SettingsPage.McpServers), S.design::mcpServersTitle, emptyList(), SettingsRequirement.McpServers),
        SettingsSearchEntry("skills", SettingsDestination.Skills, S.design::memorySkills, emptyList(), SettingsRequirement.Memory),
        SettingsSearchEntry("memory", SettingsDestination.Memory, S.design::memoryMemory, emptyList(), SettingsRequirement.Memory),
        SettingsSearchEntry("plugins", Page(SettingsPage.Plugins), S.design::pluginsTitle, listOf(ADVANCED, S.settings::extensions)),
        SettingsSearchEntry("root", Page(SettingsPage.Root), S.device::phoneRootGroup, listOf(ADVANCED, S.settings::extensions), SettingsRequirement.Root),
        SettingsSearchEntry("env_vars", Page(SettingsPage.EnvVars), S.design::envVarsTitle, listOf(ADVANCED, S.settings::extensions, S.design::pluginsTitle)),
        SettingsSearchEntry("proxy", SettingsDestination.Proxy, S.settings::netProxy, listOf(ADVANCED, S.settings::advancedOther)),
        SettingsSearchEntry(
            "sandbox", Page(SettingsPage.Sandbox), S.settings::sandbox, listOf(ADVANCED, S.settings::extensions), SettingsRequirement.Sandbox,
            aliases = listOf(S.settings::sandboxAliases),
        ),
        pageItem(SettingsPage.Sandbox, SettingsFocusKey.SANDBOX_NETWORK, S.settings::sandboxNetwork, listOf(ADVANCED, S.settings::sandbox), SettingsRequirement.Sandbox),
        pageItem(SettingsPage.Sandbox, SettingsFocusKey.SANDBOX_USAGE, S.settings::sandboxUsage, listOf(ADVANCED, S.settings::sandbox), SettingsRequirement.Sandbox),
        pageItem(SettingsPage.Sandbox, SettingsFocusKey.SANDBOX_RESET, S.settings::sandboxReset, listOf(ADVANCED, S.settings::sandbox), SettingsRequirement.Sandbox),
        SettingsSearchEntry("self_check", Page(SettingsPage.SelfCheck), S.design::selfcheckTitle, listOf(S.device::settingsPhoneOps), SettingsRequirement.Recovery),
        SettingsSearchEntry("developer", Page(SettingsPage.Developer), S.settings::developer, listOf(ADVANCED, S.settings::advancedOther), SettingsRequirement.Developer),
        SettingsSearchEntry("run_stats", Page(SettingsPage.RunStats), S.design::metricsTitle, listOf(ADVANCED, S.settings::developer), SettingsRequirement.Developer),

        SettingsSearchEntry("about", SettingsDestination.About, S.design::settingsAbout, emptyList()),

        SettingsSearchEntry("plans", SettingsDestination.Plans, S.design::drawerPlans, listOf(SIDEBAR)),
        SettingsSearchEntry("miniapps", SettingsDestination.MiniApps, S.design::miniappFlagTitle, listOf(SIDEBAR)),
        SettingsSearchEntry("files", SettingsDestination.Files, S.design::fileLibraryTitle, listOf(SIDEBAR)),
        SettingsSearchEntry("recommendations", Page(SettingsPage.Recommendations), S.design::recommendationsTitle, listOf(SIDEBAR)),
    )

    
    val unindexedPages: Map<SettingsPage, String> = mapOf(
        SettingsPage.Home to "Settings home itself; the search box lives on this page",
    )

    
    fun available(have: Set<SettingsRequirement>): List<SettingsSearchEntry> =
        entries.filter { e -> e.requires.let { it == null || it in have } }

    
    fun resolve(entries: List<SettingsSearchEntry>): List<SettingsSearchItem> =
        entries.map { e ->
            SettingsSearchItem(e, e.title(), e.path.joinToString(PATH_SEPARATOR) { it() }, e.aliases.map { it() })
        }

    private const val PATH_SEPARATOR = " › "
}
