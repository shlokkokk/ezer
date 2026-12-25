package com.shlok.ezer.ui

import com.shlok.ezer.calls.ui.CallPlace
import com.shlok.ezer.settings.ui.SettingsModelRoute
import com.shlok.ezer.settings.ui.SettingsPage
import com.shlok.ezer.settings.ui.SettingsRoute
import com.shlok.ezer.settings.ui.SettingsSearchExtra
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.about
import com.shlok.ezer.strings.calls
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.mcp
import com.shlok.ezer.strings.memory
import com.shlok.ezer.strings.settings
import com.shlok.ezer.strings.tools
import com.shlok.ezer.strings.voice
import com.shlok.ezer.strings.voiceEngine

private val VOICE = S.settings::sectionVoice
private val CALLS = listOf(VOICE, S.settings::phoneCalls)
private val CALL_MODE = listOf(VOICE, S.voiceEngine::hubCallMode)
private val APP = S.settings::sectionApp

private fun calls(id: String, title: () -> String, place: CallPlace? = null, below: List<() -> String> = emptyList()) =
    SettingsSearchExtra(id, title, CALLS + below, route = place?.let { SettingsRoute.CallsAt(it.name) } ?: SettingsRoute.Calls)

private fun callMode(id: String, title: () -> String) =
    SettingsSearchExtra(id, title, CALL_MODE, route = SettingsRoute.ModelRoute(SettingsModelRoute.CallMode))

/** What the search in the settings also finds: settings on pages the settings module does not know. */
internal val settingsOfOtherFeatures: List<SettingsSearchExtra> = listOf(
    calls("calls_answer", S.calls::ruleScope),
    calls("calls_personally", S.calls::bypassTitle),
    calls("calls_greeting", S.calls::greeting),
    calls("calls_resume", S.calls::autoResume),
    calls("calls_voice", S.calls::voiceTitle, CallPlace.Voice, listOf(S.calls::settingsTitle)),
    calls("calls_instructions", S.calls::instructionsEntry, CallPlace.Rules),
    calls("calls_persona", S.calls::callPersonaTitle, CallPlace.Persona),
    calls("calls_templates", S.calls::callTemplatesTitle, CallPlace.Templates),
    calls("calls_settings", S.calls::settingsTitle, CallPlace.Preferences),
    calls("calls_sim", S.calls::defaultSimSettings, CallPlace.Preferences, listOf(S.calls::settingsTitle)),
    calls("calls_summary", S.calls::summaryEnable, CallPlace.Preferences, listOf(S.calls::settingsTitle)),
    calls("calls_recording", S.calls::recordingEnable, CallPlace.Preferences, listOf(S.calls::settingsTitle)),
    calls("calls_checklist", S.calls::checklistTitle, CallPlace.Checklist),
    calls("calls_audio", S.calls::audioTitle, CallPlace.Audio, listOf(S.calls::checklistTitle)),
    callMode("call_mode_silence", S.calls::callModeSilence),
    callMode("call_mode_barge", S.calls::callModeBarge),
    SettingsSearchExtra("backup_export", S.tools::backupExport, listOf(APP, S.design::backupTitle), SettingsPage.Backup),
    SettingsSearchExtra("backup_import", S.tools::backupImport, listOf(APP, S.design::backupTitle), SettingsPage.Backup),
    SettingsSearchExtra("auto_update", S.about::autoUpdate, listOf(APP, S.design::settingsAbout), route = SettingsRoute.About),
    SettingsSearchExtra("full_log", S.about::fullLog, listOf(APP, S.design::settingsAbout), route = SettingsRoute.About),
    SettingsSearchExtra("assistant_role", S.voice::assistantRoleTitle, listOf(S.settings::sectionVoice), SettingsPage.VoiceCalls),
    SettingsSearchExtra("wake_phrase", S.voice::wakeTitle, listOf(S.settings::sectionVoice), SettingsPage.VoiceCalls),
    SettingsSearchExtra("wake_locked", S.voice::wakeLockedTitle, listOf(S.settings::sectionVoice, S.voice::wakeTitle), SettingsPage.VoiceCalls),
    SettingsSearchExtra("mcp_relay", S.mcp::relayRow, listOf(S.settings::sectionConnections, S.design::mcpTitle), SettingsPage.ComputerAccess),
    SettingsSearchExtra("mcp_custom", S.mcp::catalogCustom, listOf(S.settings::sectionConnections, S.design::mcpServersTitle), SettingsPage.McpServers),
    SettingsSearchExtra("skill_import", S.memory::skillsImport, listOf(S.settings::sectionAssistant, S.design::memorySkills), route = SettingsRoute.Skills),
)
