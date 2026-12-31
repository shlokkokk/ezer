package com.shlok.ezer.settings.ui

import com.shlok.ezer.settings.ui.models.ModelsPlace
import com.shlok.ezer.contracts.SettingsFocusKey
import com.shlok.ezer.settings.ui.SettingsDestination.ModelRoute
import com.shlok.ezer.settings.ui.SettingsDestination.Page
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.device
import com.shlok.ezer.strings.platform
import com.shlok.ezer.strings.voiceEngine
import com.shlok.ezer.strings.settings

internal object SettingsSearchIndex {
    private val ASSISTANT = S.settings::sectionAssistant
    private val MODEL = S.settings::model
    private val VOICE = S.settings::sectionVoice
    private val PHONE = S.device::settingsPhoneOps
    private val CAPSULE = S.design::capsuleSettingsTitle
    private val CONNECTIONS = S.settings::sectionConnections
    private val SAFETY = S.settings::sectionSafety
    private val APP = S.settings::sectionApp
    private val PERMISSIONS = S.settings::permissions
    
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

    private fun modelsAt(id: String, place: ModelsPlace, title: () -> String, vararg aliases: () -> String) =
        SettingsSearchEntry(id, SettingsDestination.ModelsAt(place), title, listOf(MODEL), aliases = aliases.toList())

    val entries: List<SettingsSearchEntry> = listOf(
        SettingsSearchEntry("section_assistant", Page(SettingsPage.Assistant), ASSISTANT),
        SettingsSearchEntry("models", SettingsDestination.Models, MODEL),
        SettingsSearchEntry("section_voice", Page(SettingsPage.VoiceCalls), VOICE),
        SettingsSearchEntry("section_connections", Page(SettingsPage.Connections), CONNECTIONS),
        SettingsSearchEntry("section_safety", Page(SettingsPage.Safety), SAFETY),
        SettingsSearchEntry("section_app", Page(SettingsPage.App), APP),
        modelsAt("model_main", ModelsPlace.Main, S.settings::roleMain, S.settings::searchBackupModel),
        modelsAt("model_vision", ModelsPlace.Vision, S.settings::roleVision, S.settings::searchBackupModel),
        modelsAt("model_light", ModelsPlace.Light, S.settings::roleLight, S.settings::searchBackupModel),
        modelsAt("model_decision", ModelsPlace.Decision, S.settings::modelsDecision),
        modelsAt("model_groups", ModelsPlace.Groups, S.settings::modelsGroups),
        modelsAt("model_providers", ModelsPlace.Providers, S.settings::modelsProviders, S.settings::modelKeysTitle),
        modelsAt("model_compare", ModelsPlace.Compare, S.settings::compareTitle),
        SettingsSearchEntry("voice_auto_read", ModelRoute(SettingsModelRoute.Voice), S.settings::voiceAutoRead, listOf(VOICE, S.voiceEngine::hubTts), SettingsRequirement.ModelSubPages),
        SettingsSearchEntry("voice_speed", ModelRoute(SettingsModelRoute.Voice), S.settings::voiceSpeed, listOf(VOICE, S.voiceEngine::hubTts), SettingsRequirement.ModelSubPages),
        modelRoute("usage", SettingsModelRoute.Usage, S.settings::usageTitle),
        modelRoute("task_limit", SettingsModelRoute.Usage, S.settings::taskLimit, listOf(MODEL, S.settings::usageTitle)),
        modelRoute("task_weeks", SettingsModelRoute.Usage, S.settings::weeksTitle, listOf(MODEL, S.settings::usageTitle)),
        modelRoute("voice_stt", SettingsModelRoute.Speech, S.voiceEngine::hubStt, listOf(VOICE)),
        modelRoute("voice_tts", SettingsModelRoute.Voice, S.voiceEngine::hubTts, listOf(VOICE)),
        modelRoute("call_mode", SettingsModelRoute.CallMode, S.voiceEngine::hubCallMode, listOf(VOICE)),
        modelRoute("voice_services", SettingsModelRoute.VoiceServices, S.voiceEngine::hubServices, listOf(VOICE)),
        modelRoute("voice_packs", SettingsModelRoute.VoicePacks, S.voiceEngine::packsTitle, listOf(VOICE)),
        modelRoute("realtime_voice", SettingsModelRoute.RealtimeVoice, S.voiceEngine::hubRealtime, listOf(VOICE, S.voiceEngine::hubCallMode)),
        modelRoute("call_think", SettingsModelRoute.CallThink, S.settings::callThinking, listOf(VOICE, S.voiceEngine::hubCallMode)),
        SettingsSearchEntry("phone_calls", SettingsDestination.Calls, S.settings::phoneCalls, listOf(VOICE)),
        modelRoute("image_model", SettingsModelRoute.Image, S.settings::roleImage),
        modelRoute("video_model", SettingsModelRoute.Video, S.settings::roleVideo),
        SettingsSearchEntry("web_search", Page(SettingsPage.WebSearch), S.settings::webSearchTitle, listOf(MODEL)),

        SettingsSearchEntry("phone_ops", Page(SettingsPage.PhoneOps), PHONE, emptyList()),
        SettingsSearchEntry(
            "helper", Page(SettingsPage.PhoneOps, SettingsFocusKey.WIRELESS), S.settings::phoneConnection, listOf(PHONE),
            SettingsRequirement.Recovery,
            aliases = listOf(S.design::selfcheckCheckHelper, S.settings::phoneTransportWireless, S.settings::phoneStartUsb),
        ),
        pageItem(SettingsPage.PhoneOps, SettingsFocusKey.SHIZUKU, S.settings::phoneShizukuGroup, listOf(PHONE, S.settings::phoneConnection), SettingsRequirement.Recovery),
        pageItem(SettingsPage.PhoneOps, SettingsFocusKey.SPLASH_SKIP, S.settings::splashSkip, listOf(PHONE)),
        pageItem(SettingsPage.PhoneOps, SettingsFocusKey.PHONE_CONTROL_PAUSED, S.settings::phoneControlPause, listOf(PHONE)),
        pageItem(SettingsPage.PhoneOps, SettingsFocusKey.LOCK_SCREEN_TASKS, S.design::deviceLocalTitle, listOf(PHONE, S.design::plansScreenOffTitle)),
        pageItem(SettingsPage.PhoneOps, SettingsFocusKey.LOCK_SCREEN_CREDENTIAL, S.design::deviceAccessCredential, listOf(PHONE, S.design::plansScreenOffTitle)),
        pageItem(SettingsPage.Safety, SettingsFocusKey.APPROVAL, S.platform::approvalTitle, listOf(SAFETY)),
        SettingsSearchEntry("permissions", Page(SettingsPage.Permissions), S.settings::permissions, listOf(SAFETY)),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.ACCESSIBILITY, S.settings::a11y, listOf(SAFETY, PERMISSIONS)),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.PERM_NOTIFICATIONS, S.settings::permNotifications, listOf(SAFETY, PERMISSIONS)),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.SCREEN_OFF_BATTERY, S.settings::permBattery, listOf(SAFETY, PERMISSIONS)),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.SCREEN_OFF_ALARM, S.settings::plansScreenOffAlarm, listOf(SAFETY, PERMISSIONS)),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.PERM_NOTIFICATION_ACCESS, S.settings::permListener, listOf(SAFETY, PERMISSIONS)),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.PERM_PHONE, S.settings::permPhone, listOf(SAFETY, PERMISSIONS)),
        pageItem(SettingsPage.Permissions, SettingsFocusKey.PERM_CONTACTS, S.settings::permContacts, listOf(SAFETY, PERMISSIONS)),
        SettingsSearchEntry("device_directories", Page(SettingsPage.DeviceDirectories), S.settings::deviceDirsEntry, listOf(PHONE, S.settings::phoneOpsGroupWork)),
        SettingsSearchEntry("app_access", Page(SettingsPage.AppAccess), S.settings::appaccessTitle, listOf(SAFETY)),
        SettingsSearchEntry("people", Page(SettingsPage.People), S.settings::peopleTitle, listOf(SAFETY)),
        SettingsSearchEntry("trusted", Page(SettingsPage.Trusted), S.settings::trustedTitle, listOf(SAFETY)),
        SettingsSearchEntry("proactive", Page(SettingsPage.Proactive), S.design::proactiveTitle, listOf(ASSISTANT)),
        SettingsSearchEntry("proactive_apps", Page(SettingsPage.Proactive), S.design::proactiveAppsTitle, listOf(ASSISTANT, S.design::proactiveTitle)),
        SettingsSearchEntry("proactive_diag", Page(SettingsPage.ProactiveDiag), S.design::proactiveDiagTitle, listOf(APP, S.settings::developer), SettingsRequirement.Developer),
        SettingsSearchEntry("messaging_channels", Page(SettingsPage.MessagingChannels), S.design::messagingChannelsTitle, listOf(CONNECTIONS)),
        SettingsSearchEntry("telegram", Page(SettingsPage.Telegram), S.design::telegramTitle, listOf(CONNECTIONS, S.design::messagingChannelsTitle)),
        SettingsSearchEntry("discord", Page(SettingsPage.Discord), S.design::discordTitle, listOf(CONNECTIONS, S.design::messagingChannelsTitle)),
        SettingsSearchEntry("slack", Page(SettingsPage.Slack), S.design::slackTitle, listOf(CONNECTIONS, S.design::messagingChannelsTitle)),

        pageItem(SettingsPage.PhoneOps, SettingsFocusKey.OPERATING_PACE, S.settings::pace, listOf(PHONE, S.settings::phoneOpsGroupWork)),
        SettingsSearchEntry("app_pace", Page(SettingsPage.AppPace), S.settings::pacePerApp, listOf(PHONE, S.settings::pace)),

        SettingsSearchEntry("capsule", Page(SettingsPage.Capsule), CAPSULE, emptyList()),
        pageItem(SettingsPage.Capsule, SettingsFocusKey.CAPSULE_IDLE_OPACITY, S.design::capsuleIdleOpacity, listOf(CAPSULE)),
        pageItem(SettingsPage.Capsule, SettingsFocusKey.CAPSULE_CARD_SIZE, S.design::capsuleCardSize, listOf(CAPSULE)),
        pageItem(SettingsPage.Capsule, SettingsFocusKey.CAPSULE_HIDE_AT_EDGE, S.design::capsuleHideAtEdge, listOf(CAPSULE)),
        pageItem(SettingsPage.Capsule, SettingsFocusKey.CAPSULE_HIDE_FULLSCREEN, S.design::capsuleHideFullscreen, listOf(CAPSULE)),
        pageItem(SettingsPage.Capsule, SettingsFocusKey.CAPSULE_QUICK_SETTINGS, S.design::capsuleTileEnabled, listOf(CAPSULE)),
        SettingsSearchEntry("capsule_entries", Page(SettingsPage.CapsuleEntries), S.design::capsuleEntriesTitle, listOf(CAPSULE)),
        pageItem(SettingsPage.CapsuleEntries, SettingsFocusKey.CAPSULE_HOLD_TO_TALK, S.design::capsuleEntriesHoldToTalk, listOf(CAPSULE, S.design::capsuleEntriesTitle)),

        SettingsSearchEntry("language", Page(SettingsPage.Language), S.settings::languageAppearance, listOf(APP)),
        pageItem(
            SettingsPage.Language,
            SettingsFocusKey.APPEARANCE,
            S.settings::appearanceGroup,
            listOf(APP, S.settings::languageAppearance),
            aliases = listOf(S.settings::appearanceLight, S.settings::appearanceDark),
        ),
        pageItem(SettingsPage.Language, SettingsFocusKey.ACCENT_COLOR, S.settings::accentGroup, listOf(APP, S.settings::languageAppearance)),
        pageItem(SettingsPage.Language, SettingsFocusKey.BACKGROUND_SKIN, S.settings::skinGroup, listOf(APP, S.settings::languageAppearance)),
        pageItem(SettingsPage.Language, SettingsFocusKey.CUSTOM_LOGO, S.settings::logoGroup, listOf(APP, S.settings::languageAppearance)),
        pageItem(SettingsPage.Language, SettingsFocusKey.TOUCH_FEEDBACK, S.settings::touchFeedback, listOf(APP, S.settings::languageAppearance)),
        pageItem(SettingsPage.Language, SettingsFocusKey.HOME_TITLES, S.settings::homeTitles, listOf(APP, S.settings::languageAppearance)),
        pageItem(SettingsPage.Language, SettingsFocusKey.APP_LANGUAGE, S.settings::languageTitle, listOf(APP, S.settings::languageAppearance)),

        SettingsSearchEntry("personas", SettingsDestination.Personas, S.design::personaTitle, listOf(ASSISTANT), SettingsRequirement.Personas),

        SettingsSearchEntry("backup", Page(SettingsPage.Backup), S.design::backupTitle, listOf(APP)),

        SettingsSearchEntry("computer_access", Page(SettingsPage.ComputerAccess), S.design::mcpTitle, listOf(CONNECTIONS)),
        SettingsSearchEntry("mcp_servers", Page(SettingsPage.McpServers), S.design::mcpServersTitle, listOf(CONNECTIONS), SettingsRequirement.McpServers),
        SettingsSearchEntry("skills", SettingsDestination.Skills, S.design::memorySkills, listOf(ASSISTANT), SettingsRequirement.Memory),
        SettingsSearchEntry("memory", SettingsDestination.Memory, S.design::memoryMemory, listOf(ASSISTANT), SettingsRequirement.Memory),
        SettingsSearchEntry("plugins", Page(SettingsPage.Plugins), S.design::pluginsTitle, listOf(APP)),
        SettingsSearchEntry("root", Page(SettingsPage.Root), S.device::phoneRootGroup, listOf(APP), SettingsRequirement.Root),
        SettingsSearchEntry("env_vars", Page(SettingsPage.EnvVars), S.design::envVarsTitle, listOf(APP, S.design::pluginsTitle)),
        SettingsSearchEntry("proxy", SettingsDestination.Proxy, S.settings::netProxy, listOf(APP)),
        SettingsSearchEntry(
            "sandbox", Page(SettingsPage.Sandbox), S.settings::sandbox, listOf(APP), SettingsRequirement.Sandbox,
            aliases = listOf(S.settings::sandboxAliases),
        ),
        pageItem(SettingsPage.Sandbox, SettingsFocusKey.SANDBOX_NETWORK, S.settings::sandboxNetwork, listOf(APP, S.settings::sandbox), SettingsRequirement.Sandbox),
        pageItem(SettingsPage.Sandbox, SettingsFocusKey.SANDBOX_USAGE, S.settings::sandboxUsage, listOf(APP, S.settings::sandbox), SettingsRequirement.Sandbox),
        pageItem(SettingsPage.Sandbox, SettingsFocusKey.SANDBOX_RESET, S.settings::sandboxReset, listOf(APP, S.settings::sandbox), SettingsRequirement.Sandbox),
        SettingsSearchEntry("self_check", Page(SettingsPage.SelfCheck), S.design::selfcheckTitle, listOf(PHONE), SettingsRequirement.Recovery),
        SettingsSearchEntry("developer", Page(SettingsPage.Developer), S.settings::developer, listOf(APP), SettingsRequirement.Developer),
        SettingsSearchEntry("run_stats", Page(SettingsPage.RunStats), S.design::metricsTitle, listOf(APP, S.settings::developer), SettingsRequirement.Developer),

        SettingsSearchEntry("about", SettingsDestination.About, S.design::settingsAbout, listOf(APP)),

        SettingsSearchEntry("plans", SettingsDestination.Plans, S.design::drawerPlans, listOf(SIDEBAR)),
        SettingsSearchEntry("miniapps", SettingsDestination.MiniApps, S.design::miniappFlagTitle, listOf(SIDEBAR)),
        SettingsSearchEntry("files", SettingsDestination.Files, S.design::fileLibraryTitle, listOf(SIDEBAR)),
        SettingsSearchEntry("recommendations", Page(SettingsPage.Recommendations), S.design::recommendationsTitle, listOf(ASSISTANT)),
    )

    
    val unindexedPages: Map<SettingsPage, String> = mapOf(
        SettingsPage.Home to "Settings home itself; the search box lives on this page",
        SettingsPage.Advanced to "Its rows moved to the app page; only the saved name is left",
    )

    
    fun available(have: Set<SettingsRequirement>, extras: List<SettingsSearchExtra> = emptyList()): List<SettingsSearchEntry> =
        entries.filter { e -> e.requires.let { it == null || it in have } } +
            extras.map { SettingsSearchEntry(it.id, SettingsDestination.Extra(it), it.title, it.path) }

    
    fun resolve(entries: List<SettingsSearchEntry>): List<SettingsSearchItem> =
        entries.map { e ->
            SettingsSearchItem(e, e.title(), e.path.joinToString(PATH_SEPARATOR) { it() }, e.aliases.map { it() })
        }

    private const val PATH_SEPARATOR = " › "
}
