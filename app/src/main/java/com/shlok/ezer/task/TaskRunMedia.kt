package com.shlok.ezer.task

import com.shlok.ezer.R
import com.shlok.ezer.cap.sandbox.SandboxDirs
import com.shlok.ezer.chat.WorkspaceResolver
import com.shlok.ezer.core.cap.transcribe.TranscribeError
import com.shlok.ezer.core.cap.transcribe.TranscribePort
import com.shlok.ezer.core.model.TtsCapabilities
import com.shlok.ezer.core.model.TtsModel
import com.shlok.ezer.core.model.VideoJobStage
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.workspace.SandboxPaths
import com.shlok.ezer.media.AndroidAudioPort
import com.shlok.ezer.media.AndroidVideoPort
import com.shlok.ezer.media.ShareFileExporter
import com.shlok.ezer.media.ShareableFile
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.VoiceSettingsState
import com.shlok.ezer.settings.ttsModel
import com.shlok.ezer.voice.VoicePlayer
import com.shlok.ezer.voice.model.SttSelectionController
import com.shlok.ezer.voice.model.VoiceModelEnvironment
import com.shlok.ezer.voice.model.VoiceModelError
import com.shlok.ezer.voice.model.settingsProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Resolve file-transcription exposure when phone tools are assembled; a stale voice selection only removes this tool. */
internal fun taskTranscribePort(
    run: RunProvenance,
    stt: SttSelectionController,
    legacyPort: () -> TranscribePort?,
    migratedPort: () -> TranscribePort,
): TranscribePort? {
    if (!OriginCapabilities.of(run).media) return null
    if (!stt.migrated) return legacyPort()
    return try {
        if (stt.batchModel() == null) null else migratedPort()
    } catch (_: VoiceModelError) {
        null
    }
}

internal suspend fun TaskRun.readWorkspaceAudio(path: String): ByteArray {
    val prefix = SandboxPaths.WORKSPACE + "/"
    val p = path.trim()
    val rel = if (p.startsWith(prefix)) p.removePrefix(prefix) else ""
    if (rel.isEmpty() || rel.split('/').any { it.isEmpty() || it == "." || it == ".." }) {
        throw TranscribeError.Unsupported("the path must be under ${SandboxPaths.WORKSPACE}")
    }
    val dirs = SandboxDirs(service)
    val workspace = dirs.workspace(workspaceKey)
    return dirs.tree.shared {
        withContext(Dispatchers.IO) {
            dirs.gate.openRead(workspace, rel).use { g ->
                if (g.size > 25L * 1024 * 1024) {
                    throw TranscribeError.TooLarge(g.size)
                }
                g.read(0, g.size.toInt())
            }
        }
    }
}

internal suspend fun TaskRun.shareWorkspaceImage(path: String): ShareableFile? = withContext(Dispatchers.IO) {
    val trimmed = path.trim()
    val prefix = SandboxPaths.WORKSPACE + "/"
    if (!trimmed.startsWith(prefix)) return@withContext null
    val rel = trimmed.removePrefix(prefix)
    if (rel.isEmpty() || rel.split('/').any { it.isEmpty() || it == "." || it == ".." }) return@withContext null
    val dirs = SandboxDirs(service)
    val bytes = dirs.tree.shared {
        dirs.gate.openRead(dirs.workspace(WorkspaceResolver.resolveFor(service, conversationId)), rel).use { g ->
            if (g.size > 20L * 1024 * 1024) null else g.read(0, g.size.toInt())
        }
    } ?: return@withContext null
    val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    val mime = opts.outMimeType?.takeIf { it.startsWith("image/") } ?: return@withContext null
    ShareFileExporter(service).save(bytes, mime, trimmed.substringAfterLast('/'))
}

internal suspend fun TaskRun.shareWorkspaceVideo(path: String): ShareableFile? = withContext(Dispatchers.IO) {
    val trimmed = path.trim()
    val prefix = SandboxPaths.WORKSPACE + "/"
    if (!trimmed.startsWith(prefix)) return@withContext null
    val rel = trimmed.removePrefix(prefix)
    if (rel.isEmpty() || rel.split('/').any { it.isEmpty() || it == "." || it == ".." }) return@withContext null
    val mime = android.webkit.MimeTypeMap.getSingleton()
        .getMimeTypeFromExtension(trimmed.substringAfterLast('.', "").lowercase())
        ?.takeIf { it.startsWith("video/") } ?: return@withContext null
    val dirs = SandboxDirs(service)
    dirs.tree.shared {
        dirs.gate.openRead(dirs.workspace(WorkspaceResolver.resolveFor(service, conversationId)), rel).use { g ->
            if (g.size > AndroidVideoPort.MAX_BYTES) null
            else ShareFileExporter(service).save(g.input(), mime, trimmed.substringAfterLast('/'))
        }
    }
}

internal fun TaskRun.legacyAudioPort(state: VoiceSettingsState): AndroidAudioPort? {
    val choice = state.choice ?: return null
    return audioSettings.capabilities()?.let { caps ->
        ProviderStore.get(service).ttsModel(choice, caps)?.let { model ->
            buildAudioPort(model, caps, choice.voice, choice.speed)
        }
    }
}

internal fun TaskRun.migratedAudioPort(
    voiceModels: VoiceModelEnvironment,
    state: VoiceSettingsState,
): AndroidAudioPort? {
    val ref = voiceModels.tts.current() ?: return null
    return try {
        val protocol = voiceModels.tts.requireModel(ref).model.tts?.protocol
            ?.let { it.settingsProtocol() } ?: return null
        val caps = audioSettings.capabilities(protocol)
        val model = voiceModels.tts.createSpeaker(service, ref, caps)
        buildAudioPort(model, caps, state.voice, state.speed)
    } catch (_: VoiceModelError) {
        null
    }
}

internal fun TaskRun.buildAudioPort(
    model: TtsModel,
    caps: TtsCapabilities,
    defaultVoice: String,
    defaultSpeed: Float,
): AndroidAudioPort =
    AndroidAudioPort(
        service, conversationId, model, caps, onSaved = ::addSavedAudio,
        onGenerated = ::addAudio, defaultVoice = defaultVoice.ifBlank { null }, defaultSpeed = defaultSpeed,
        onSpeak = { response -> VoicePlayer.of(service).play(response.bytes, response.mime) },
        resolveWorkspace = { workspaceKey },
    )

internal fun videoStageText(stage: VideoJobStage): Int = when (stage) {
    VideoJobStage.Submitted -> R.string.task_video_submitted
    VideoJobStage.Queued -> R.string.task_video_queued
    VideoJobStage.Running -> R.string.task_video_running
}
