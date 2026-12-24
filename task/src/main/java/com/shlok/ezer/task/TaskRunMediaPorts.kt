package com.shlok.ezer.task

import com.shlok.ezer.strings.taskEngine
import com.shlok.ezer.strings.S
import com.shlok.ezer.contracts.TaskVoiceAccess
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.imageModelWithBackups
import com.shlok.ezer.settings.videoModelWithBackups

/** Image, video, speech and transcription ports of one run. Each is built when a tool first asks for it. */
internal class TaskRunMediaPorts(private val run: TaskRun) {
    /** Tells the screen when a job of this task moved on to a backup model. */
    val switches = com.shlok.ezer.core.model.ModelSwitches { now ->
        run.runState._switches.value = now
        now.lastOrNull()?.let { run.statusNote(S.taskEngine.modelSwitched(failed = it.failed, next = it.next)) }
    }

    val audioSettings by lazy { com.shlok.ezer.settings.VoiceSettings.get(run.service) }

    private val voice get() = TaskVoiceAccess.of(run.service)

    private val legacyTranscribePort by lazy {
        voice.legacyTranscribePort(run.service, run.conversationId, run::readWorkspaceAudio)
    }

    val transcribePort: com.shlok.ezer.core.cap.transcribe.TranscribePort?
        get() {
            if (!OriginCapabilities.of(run.provenance).media) return null
            return taskTranscribePort(
                run.provenance,
                voice.isSttMigrated(run.service),
                hasBatchModel = { voice.hasBatchSttModel(run.service) },
                legacyPort = { legacyTranscribePort },
                migratedPort = {
                    voice.migratedTranscribePort(run.service, run.conversationId, run::readWorkspaceAudio, switches)
                },
            )
        }

    val imageSettings by lazy { com.shlok.ezer.settings.ImageModelSettings.get(run.service) }

    val imagePort by lazy {
        if (!imageSettings.state.value.active || !OriginCapabilities.of(run.provenance).media) null
        else com.shlok.ezer.settings.ProviderStore.get(run.service).imageModelWithBackups(imageSettings, switches)?.let { model ->
            com.shlok.ezer.media.AndroidImagePort(run.service, run.conversationId, model, model.capabilities, onGenerated = run.runState::addPhoto, onSaved = run.runState::addSaved)
        }
    }

    val videoPort by lazy {
        if (!OriginCapabilities.of(run.provenance).media) null
        else com.shlok.ezer.media.AndroidVideoPort(run.service, run.conversationId)
    }

    val videoSettings by lazy { com.shlok.ezer.settings.VideoSettings.get(run.service) }

    val videoGenerationPort by lazy {
        if (!videoSettings.state.value.active || !OriginCapabilities.of(run.provenance).media) null
        else com.shlok.ezer.settings.ProviderStore.get(run.service).videoModelWithBackups(videoSettings, switches)?.let { model ->
            com.shlok.ezer.media.AndroidVideoGenerationPort(
                run.service, run.conversationId, model,
                com.shlok.ezer.settings.ProviderStore.modelHttp,
                onProgress = { stage -> run.statusNote(videoStageText(stage)) },
                onGenerated = run::addVideo,
            )
        }
    }

    val audioPort by lazy {
        val state = audioSettings.state.value
        if (!state.enabled || !OriginCapabilities.of(run.provenance).media) null
        else {
            if (voice.isTtsMigrated(run.service)) run.migratedAudioPort(voice, state) else run.legacyAudioPort(state)
        }
    }
}
