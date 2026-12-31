package com.shlok.ezer.i18n

import com.shlok.ezer.core.engine.assembly.knownTools
import com.shlok.ezer.core.engine.assembly.legacyNames
import com.shlok.ezer.core.engine.tool.FormerNames
import com.shlok.ezer.core.tool.ToolIndex
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.platform

class ToolLabels(tools: () -> ToolIndex = ::knownTools, legacy: () -> FormerNames = ::legacyNames) {
    constructor(tools: ToolIndex) : this({ tools })

    private val tools by lazy(tools)
    private val legacy by lazy(legacy)

    fun label(tool: String): String {
        val info = tools[tool] ?: legacy.resolve(tool)?.let { tools[it] }
        val words = info?.let { BY_NAME[it.name] ?: BY_VERB[it.verb] }
        return words?.invoke() ?: info?.label ?: tool
    }

    companion object {
        
        val BY_NAME: Map<String, () -> String> = mapOf(
            "web_wait_for" to S.platform::toolWaitPage,
        )

        
        val BY_VERB: Map<Verb, () -> String> = mapOf(
            Verb.ListApps to S.platform::toolListApps,
            Verb.LaunchApp to S.platform::toolOpenApp,
            Verb.TakeUserApp to S.platform::toolTakeUserApp,
            Verb.PresentToUser to S.platform::toolPresentToUser,
            Verb.ShareText to S.platform::toolShareText,
            Verb.ShareAudio to S.platform::toolShareAudio,
            Verb.ShareImage to S.platform::toolShareImage,
            Verb.AudioGenerate to S.platform::toolAudioGenerate,
            Verb.AudioSave to S.platform::toolAudioSave,
            Verb.AudioTranscribe to S.platform::toolAudioTranscribe,
            Verb.Speak to S.platform::toolSpeak,
            Verb.ShareVideo to S.platform::toolShareVideo,
            Verb.VideoGenerate to S.platform::toolVideoGenerate,
            Verb.VideoFrames to S.platform::toolVideoFrames,
            Verb.VideoInfo to S.platform::toolVideoInfo,
            Verb.VideoSave to S.platform::toolVideoSave,
            Verb.SetAlarm to S.platform::toolSetAlarm,
            Verb.SetTimer to S.platform::toolSetTimer,
            Verb.ShowAlarms to S.platform::toolShowAlarms,
            Verb.AddCalendarEvent to S.platform::toolAddCalendarEvent,
            Verb.BulkAddCalendarEvents to S.platform::toolCalendarBulkInsert,
            Verb.SetWheel to S.platform::toolSetWheel,
            Verb.PhoneFind to S.platform::toolScrollFind,
            Verb.WaitFor to S.platform::toolWaitCondition,
            Verb.PhoneEvent to S.platform::toolWaitEvent,
            Verb.PhoneExtract to S.platform::toolExtract,
            Verb.PhoneDialog to S.platform::toolCheckDialog,
            Verb.PhoneGesture to S.platform::toolGesture,
            Verb.PhoneCommand to S.platform::toolShell,
            Verb.RootCommand to S.platform::toolRoot,
            Verb.CallState to S.platform::callsToolState,
            Verb.CallDial to S.platform::callsToolDial,
            Verb.CallAnswer to S.platform::callsAnswer,
            Verb.CallHangup to S.platform::callsToolHangup,
            Verb.CallTakeover to S.platform::callsTakeover,
            Verb.Query to S.platform::toolFindElement,
            Verb.Collect to S.platform::toolCollect,
            Verb.PhoneRun to S.platform::toolPhoneRun,
            Verb.ListDeviceFiles to S.platform::toolListDeviceFiles,
            Verb.SearchDeviceFiles to S.platform::toolSearchDeviceFiles,
            Verb.CopyDeviceFile to S.platform::toolCopyDeviceFile,
            Verb.CopyMediaToWorkspace to S.platform::toolCopyMedia,
            Verb.RunCommand to S.platform::toolProcessFiles,
            Verb.RunBundledScript to S.platform::toolRunScript,
            Verb.ReadFile to S.platform::toolReadFile,
            Verb.ViewImage to S.platform::toolViewImage,
            Verb.WriteFile to S.platform::toolWriteFile,
            Verb.SearchFiles to S.platform::toolSearchFiles,
            Verb.EditFile to S.platform::toolEditFile,
            Verb.ListFiles to S.platform::toolListFiles,
            Verb.JobStatus to S.platform::toolJobStatus,
            Verb.JobOutput to S.platform::toolJobOutput,
            Verb.JobStop to S.platform::toolJobStop,
            Verb.ShareFile to S.platform::toolHandOverFile,

            Verb.PhoneDataRead to S.platform::toolPhoneDataRead,
            Verb.PhoneDataWrite to S.platform::toolPhoneDataWrite,
            Verb.SmsSend to S.platform::toolSmsSend,
            Verb.AppActionsFind to S.platform::toolAppActionsFind,
            Verb.AppActionRun to S.platform::toolAppActionRun,
            Verb.ImageGenerate to S.platform::toolImageGenerate,
            Verb.ImageEdit to S.platform::toolImageEdit,
            Verb.ImageSave to S.platform::toolImageSave,
            Verb.Navigate to S.platform::toolOpenPage,
            Verb.WebSearch to S.platform::webSearchAction,
            Verb.Tabs to S.platform::toolSwitchTab,
            Verb.SiteMode to S.platform::toolSwitchVersion,
            Verb.KeepOpen to S.platform::toolKeepPage,
            Verb.AppAfterTask to S.platform::toolAppAfterTask,
            Verb.WebFetch to S.platform::toolReadPage,
            Verb.ReadPage to S.platform::toolReadPage,
            Verb.Downloads to S.platform::toolDownloads,
            Verb.Capture to S.platform::toolNetwork,
            Verb.EvaluateJs to S.platform::toolReadScript,
            Verb.SiteCommand to S.platform::toolSiteCommand,
            Verb.Upload to S.platform::toolUpload,
            Verb.HandleObstacle to S.platform::toolObstacle,
            Verb.KnowledgeSearch to S.platform::toolFindKnowledge,
            Verb.SkillSearch to S.platform::toolFindSkill,
            Verb.KnowledgeRead to S.platform::toolReadKnowledge,
            Verb.SkillRead to S.platform::toolReadSkill,
            Verb.SkillSave to S.platform::toolSaveSkill,
            Verb.SkillImport to S.platform::toolImportSkill,
            Verb.MemorySearch to S.platform::toolMemorySearch,
            Verb.MemorySave to S.platform::toolMemorySave,
            Verb.MemoryEdit to S.platform::toolMemoryEdit,
            Verb.SettingsList to S.platform::toolListSettings,
            Verb.SettingsSet to S.platform::toolSetSetting,
            Verb.SelfStatus to S.platform::toolEzerStatus,
            Verb.SelfOpenScreen to S.platform::toolEzerOpenScreen,
            Verb.SelfOpenFile to S.platform::toolEzerOpenFile,
            Verb.SelfNotify to S.platform::toolEzerNotify,
            Verb.SelfCopy to S.platform::toolEzerCopy,
            Verb.SelfOpenBrowser to S.platform::toolEzerOpenInBrowser,
            Verb.SelfSearch to S.platform::toolEzerSearchInBrowser,
            Verb.SelfSites to S.platform::toolEzerSites,
            Verb.SelfUserPage to S.platform::toolEzerUserPage,
            Verb.SelfLogin to S.platform::toolEzerLoginSite,
            Verb.SelfConfirmLogin to S.platform::toolEzerConfirmLogin,
            Verb.SelfFavorites to S.platform::toolEzerFavorites,
            Verb.EndNotDone to S.platform::toolExplainFailure,
            Verb.AskUser to S.platform::toolAskUser,
            Verb.HandToUser to S.platform::toolTakeover,
            Verb.RequestConfirmation to S.platform::toolConfirm,
            Verb.AskForList to S.platform::toolConfirm,
            Verb.Wait to S.platform::toolWait,
            Verb.Diagnose to S.platform::toolDiagnose,
            Verb.Back to S.platform::toolBack,
            Verb.PressKey to S.platform::toolPressKey,
            Verb.Observe to S.platform::toolObserve,
            Verb.ListElements to S.platform::toolListElements,
            Verb.Screenshot to S.platform::toolScreenshot,
            Verb.Scroll to S.platform::toolScroll,
            Verb.Swipe to S.platform::toolSwipe,
            Verb.Tap to S.platform::toolTap,
            Verb.TypeText to S.platform::toolType,
            Verb.ClearText to S.platform::toolClear,
            Verb.ChannelSendOwner to S.platform::toolChannelOwner,
            Verb.MiniAppOpen to S.platform::toolMiniappOpen,
            Verb.MiniAppQuery to S.platform::toolMiniappQuery,
            Verb.MiniAppRun to S.platform::toolMiniappRun,
            Verb.MiniAppUndo to S.platform::toolMiniappUndo,
            Verb.MiniAppSave to S.platform::toolMiniappSave,
            Verb.OpenLink to S.platform::toolOpenLink,
            Verb.SpawnAgent to S.platform::toolSpawnAgent,
            Verb.ScheduleTask to S.platform::toolScheduleTask,
            Verb.ProfileEdit to S.platform::toolProfileEdit,
            Verb.DoEach to S.platform::toolDoEach,
            Verb.HistoryRead to S.platform::toolHistoryRead,
            Verb.NoticesRead to S.platform::toolNoticesRead,
            Verb.ViewUserScreen to S.platform::toolViewUserScreen,
            Verb.ViewPastScreens to S.platform::toolViewPastScreens,
            Verb.Describe to S.platform::toolDescribeScreen,
            Verb.FindVisually to S.platform::toolFindVisually,
            Verb.Script to S.platform::toolWebScript,
            Verb.Interact to S.platform::toolWebInteract,
            Verb.TaskMemorySearch to S.platform::toolTaskMemorySearch,
            Verb.TaskMemoryTimeline to S.platform::toolTaskMemoryTimeline,
            Verb.TaskMemoryStep to S.platform::toolTaskMemoryStep,

            Verb.UpdateDeviceDirectoryDescription to S.platform::toolUpdateDirectoryDescription,
        )
    }
}
