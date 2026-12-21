package com.shlok.ezer.chat

import android.net.Uri
import com.shlok.ezer.EzerApp
import com.shlok.ezer.R
import com.shlok.ezer.cap.sandbox.AndroidSandbox
import com.shlok.ezer.cap.sandbox.Attachments
import com.shlok.ezer.cap.sandbox.SandboxDirs
import com.shlok.ezer.cap.sandbox.SandboxState
import com.shlok.ezer.chat.ui.AttachFiles
import com.shlok.ezer.chat.ui.ChatCopy
import com.shlok.ezer.chat.ui.ChatViewModel
import com.shlok.ezer.chat.ui.TaskActions
import com.shlok.ezer.core.cap.sandbox.SandboxStatus
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.i18n.AppLanguage
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.memory.AppLearningActions
import com.shlok.ezer.platform.AppLabels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

internal fun chatViewModel(app: EzerApp): ChatViewModel = with(app) {
        ChatViewModel(
            CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            taskState.state,
            taskState.takeoverStage,
            object : TaskActions {
                override fun start(goal: String, conversationId: String) = taskControl.start(goal, conversationId)
                override fun steer(conversationId: String, messageId: String, text: String) = taskControl.steer(conversationId, messageId, text)
                override fun enqueueFollowUp(conversationId: String, messageId: String, text: String, startIfIdle: Boolean) =
                    taskControl.enqueueFollowUp(conversationId, messageId, text, startIfIdle)
                override fun cancelFollowUp(conversationId: String, messageId: String): Boolean =
                    taskControl.cancelFollowUp(conversationId, messageId)
                override fun drainFollowUps(conversationId: String) = taskControl.drainFollowUps(conversationId)
                override fun withdrawSteer(conversationId: String, messageId: String) = taskControl.withdrawSteer(conversationId, messageId)
                override fun show(conversationId: String) = taskState.show(conversationId)

                override fun cancelIn(conversationId: String) = taskControl.stop(conversationId)
                override fun resumeIn(conversationId: String) = taskControl.resume(conversationId)
                override fun takeOverIn(conversationId: String) = taskControl.takeOver(conversationId)
                override fun handBackIn(conversationId: String) = taskControl.handBack(conversationId)
                override fun finishedMyselfIn(conversationId: String) = taskControl.finishedMyself(conversationId)
                override fun skipIn(conversationId: String) = taskControl.skip(conversationId)
                override fun answerIn(conversationId: String, text: String) = taskControl.answer(conversationId, text)
                override fun approveIn(conversationId: String, key: Int) = taskControl.approve(conversationId, key)
                override fun approveForTaskIn(conversationId: String, key: Int) = taskControl.approveForTask(conversationId, key)
                override fun declineIn(conversationId: String, key: Int) = taskControl.decline(conversationId, key)
                override fun togglePipSoundIn(conversationId: String) { taskState.run(conversationId)?.togglePipSound() }
            },
            conversations,
            mainModels = com.shlok.ezer.chat.ui.ProviderMainModelCatalog(providers),
            ownerAnswer = { id, text -> ownerQuestions.answerIn(id, text) },
            followUps = followUpQueue.changes,
            appLabel = { AppLabels.label(app, it) },
            screenOpen = tasks.previewOpen
                .stateIn(appScope, SharingStarted.Eagerly, tasks.agentAppShown.value || tasks.webScreenOpen.value),
            endedRunId = taskState.endedRunId,
            liveRunId = { taskState.run(it)?.runId?.value },
            endedRunIds = taskState.endedRunIds,
            shownTask = taskState.shownTask,
            activeConversations = taskState.activeConversations,
            runGoal = { taskState.run(it)?.shownGoal },
            runState = { taskState.run(it)?.state },
            runStage = { taskState.run(it)?.takeoverStage },
            runActivities = { taskState.run(it)?.activities },
            runOrigin = { id ->
                taskState.runs.value.firstOrNull { it.runId.value == id }?.provenance?.origin
                    ?.takeIf { it != com.shlok.ezer.core.run.RunOrigin.Ui }?.name?.lowercase()
                    ?: runRecords.reader().summary(id)?.origin
            },
            runNotes = memory.notes,
            learning = AppLearningActions(app, memory),
            memoryItems = memory.items(),
            sandboxReady = SandboxState.get(app).status.map { it !is SandboxStatus.Unsupported }
                .stateIn(appScope, SharingStarted.Eagerly, SandboxState.get(app).status.value !is SandboxStatus.Unsupported),
            sharedFiles = taskState.sharedFiles,
            generatedAudios = taskState.audios,
            generatedVideos = taskState.videos,
            generatedMiniApps = taskState.miniapps,
            playAudio = { id, path -> chatMedia.playWorkspaceAudio(id, path) },
            generatedPhotos = taskState.photos,
            playVideo = { id, path -> chatMedia.playWorkspaceVideo(id, path) },
            videoPosterLoader = { id, path -> chatMedia.videoPoster(id, path) },
            activities = taskState.activities,
            steers = taskState.steers,
            summarizing = taskState.summarizing,
            importAttachments = { id, uris ->
                val sandbox = AndroidSandbox(app, SandboxState.get(app))
                val dirs = SandboxDirs(app)
                val key = workspaceResolver.resolve(id)
                Attachments.importInto(app, uris.map(Uri::parse), dirs.workspace(key), dirs.gate, dirs.tree,
                    freeBytes = sandbox::freeBytes, workspaceBytes = { sandbox.workspaceBytes(key) })
            },
            describeAttachments = { uris -> AttachFiles.describe(app, uris) },
            deletionImpact = conversationDeleter::impact,
            removeConversation = { id -> followUpQueue.dropConversation(id); conversationDeleter.delete(id) },
            keptPage = pageKeeper.page,
            closeKept = { pageKeeper.close(com.shlok.ezer.core.cap.web.KeptPageClose.User) },
            branchWorkspace = AndroidBranchWorkspace(app),
            branchTitle = { base -> ChatCopy.branchTitle(base, tr(R.string.chat_branch_title_suffix)) },
            sharedDrafts = sharedDrafts,
            sharedDraftUri = { attachment ->
                sharedDrafts.attachmentFile(attachment.fileName)?.let { file ->
                    androidx.core.content.FileProvider.getUriForFile(
                        app, com.shlok.ezer.chat.AttachFilesProvider.authority(app.packageName), file, attachment.name,
                    ).toString()
                }.orEmpty()
            },
            teaching = { teach.blocksTasks() },
            onTeachingBlocked = {
                android.widget.Toast.makeText(app, tr(R.string.teach_blocked_task), android.widget.Toast.LENGTH_LONG).show()
            },
            voiceReady = voiceSettings.state.map { it.enabled && it.choice != null }
                .stateIn(appScope, SharingStarted.Eagerly, voiceSettings.state.value.enabled && voiceSettings.state.value.choice != null),
            autoRead = voiceSettings.state.map { it.enabled && it.autoRead }
                .stateIn(appScope, SharingStarted.Eagerly, voiceSettings.state.value.let { it.enabled && it.autoRead }),
            voicePlayback = voicePlayer.state,
            speakText = { text -> chatMedia.speak(text) },
            stopVoice = { voicePlayer.stop() },
            voiceFailed = voicePlayer::fail,
            projectStore = projects,
            projectDeletionImpact = projectDeleter::impact,
            removeProject = { pid ->
                projectDeleter.memberConversationIds(pid).forEach(followUpQueue::dropConversation)
                projectDeleter.delete(pid)
            },
            workspaceResolver = workspaceResolver,
            desk = com.shlok.ezer.chat.ui.DeskChatDeps(
                desk = { id -> desks.desk(id) },
                executor = { id, words -> desks.executor(id, words) },
                brain = { id, mainOverride -> com.shlok.ezer.frontdesk.textDeskBrain(app, id, mainOverride) },
                title = { id, first -> com.shlok.ezer.frontdesk.titleDeskConversation(app, id, first) },
                turns = deskTurns,
            ),
        )
}
