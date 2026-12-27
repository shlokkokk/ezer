package com.shlok.ezer.task

import com.shlok.ezer.cap.sandbox.SandboxDirs
import com.shlok.ezer.core.media.TranscribeError
import com.shlok.ezer.core.media.TranscribePort
import com.shlok.ezer.core.model.TtsCapabilities
import com.shlok.ezer.core.model.TtsModel
import com.shlok.ezer.core.model.VideoJobStage
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.engine.workspace.WorkspacePaths as SandboxPaths
import com.shlok.ezer.media.AndroidAudioPort
import com.shlok.ezer.media.AndroidVideoPort
import com.shlok.ezer.media.ShareFileExporter
import com.shlok.ezer.media.ShareableFile
import com.shlok.ezer.contracts.TaskVoiceAccess
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.TtsProtocol
import com.shlok.ezer.settings.VoiceSettingsState
import com.shlok.ezer.settings.ttsModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.taskEngine

/** Resolve file-transcription exposure when phone tools are assembled; a stale voice selection only removes this tool. */
internal fun taskTranscribePort(
    run: RunProvenance,
    isMigrated: Boolean,
    hasBatchModel: () -> Boolean,
    legacyPort: () -> TranscribePort?,
    migratedPort: () -> TranscribePort,
): TranscribePort? {
    if (!OriginCapabilities.of(run).media) return null
    if (!isMigrated) return legacyPort()
    return if (hasBatchModel()) migratedPort() else null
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
        dirs.gate.openRead(dirs.workspace(workspaceKey), rel).use { g ->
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
        dirs.gate.openRead(dirs.workspace(workspaceKey), rel).use { g ->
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
    voice: TaskVoiceAccess,
    state: VoiceSettingsState,
): AndroidAudioPort? {
    val (model, caps) = voice.migratedTtsModel(service) { name ->
        audioSettings.capabilities(TtsProtocol.valueOf(name))
    } ?: return null
    return buildAudioPort(model, caps, state.voice, state.speed)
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
        onSpeak = { response -> TaskVoiceAccess.of(service).playTtsResponse(service, response.bytes, response.mime) },
        resolveWorkspace = { workspaceKey },
    )

internal fun videoStageText(stage: VideoJobStage): String = when (stage) {
    VideoJobStage.Submitted -> S.taskEngine.videoSubmitted
    VideoJobStage.Queued -> S.taskEngine.videoQueued
    VideoJobStage.Running -> S.taskEngine.videoRunning
}
