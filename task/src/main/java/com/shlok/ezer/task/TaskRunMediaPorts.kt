package com.shlok.ezer.task

import com.shlok.ezer.contracts.TaskVoiceAccess
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.imageModel
import com.shlok.ezer.settings.videoModel

/** Image, video, speech and transcription ports of one run. Each is built when a tool first asks for it. */
internal class TaskRunMediaPorts(private val run: TaskRun) {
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
                    voice.migratedTranscribePort(run.service, run.conversationId, run::readWorkspaceAudio)
                },
            )
        }

    val imageSettings by lazy { com.shlok.ezer.settings.ImageModelSettings.get(run.service) }

    val imagePort by lazy {
        val state = imageSettings.state.value
        val choice = state.choice
        if (!state.active || choice == null || !OriginCapabilities.of(run.provenance).media) null
        else imageSettings.capabilities()?.let { caps ->
            com.shlok.ezer.settings.ProviderStore.get(run.service).imageModel(choice, caps, imageSettings)?.let { model ->
                com.shlok.ezer.media.AndroidImagePort(run.service, run.conversationId, model, caps, onGenerated = run.runState::addPhoto, onSaved = run.runState::addSaved)
            }
        }
    }

    val videoPort by lazy {
        if (!OriginCapabilities.of(run.provenance).media) null
        else com.shlok.ezer.media.AndroidVideoPort(run.service, run.conversationId)
    }

    val videoSettings by lazy { com.shlok.ezer.settings.VideoSettings.get(run.service) }

    val videoGenerationPort by lazy {
        val state = videoSettings.state.value
        if (!state.active || !OriginCapabilities.of(run.provenance).media) null
        else com.shlok.ezer.settings.ProviderStore.get(run.service).videoModel(state.choice, videoSettings)?.let { model ->
            com.shlok.ezer.media.AndroidVideoGenerationPort(
                run.service, run.conversationId, model,
                com.shlok.ezer.settings.ProviderStore.modelHttp,
                onProgress = { stage -> run.statusNote(tr(videoStageText(stage))) },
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
