package com.shlok.ezer

import com.shlok.ezer.cap.sandbox.SandboxDirs
import com.shlok.ezer.cap.sandbox.ShareExporter
import com.shlok.ezer.cap.web.WebFiles
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.media.ChatMedia
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.app

internal class StartupChore(val dispatcher: CoroutineDispatcher, val run: suspend () -> Unit)

internal fun runStartupChores(scope: CoroutineScope, chores: List<StartupChore>) {
    for (chore in chores) scope.launch(chore.dispatcher) { runCatching { chore.run() } }
}

internal fun EzerApp.startupChores(): List<StartupChore> {
    val io = Dispatchers.IO
    val default = Dispatchers.Default
    return listOf(
        StartupChore(io) {
            runCatching { sharedDrafts.cleanup() }
            runCatching { com.shlok.ezer.chat.PersonalHistoryImport.run(filesDir, conversations, S.app.personalHistoryTitle) }
                .onFailure { EzerLog.w("EzerImport", "Could not import personal assistant history", it) }
            // Older versions kept a list of download mirrors here.
            runCatching { java.io.File(filesDir, "update-mirrors.json").delete() }
            runCatching { com.shlok.ezer.task.AndroidDeviceFiles.cleanupStaging(SandboxDirs(this)) }
                .onFailure { EzerLog.w("EzerImport", "Could not clean device import staging", it) }
            runCatching {
                val voice = com.shlok.ezer.voice.model.VoiceModelEnvironment.get(this)
                val packs = voice.voicePacks
                if (packs != null) {
                    val catalog = voice.voicePackCatalog!!()
                    packs.cleanup(catalog)
                    com.shlok.ezer.voice.ondevice.VoicePackInstaller.restoreInstalled(catalog, packs, voice.catalog)
                }
            }.onFailure { EzerLog.w("EzerVoice", "Could not clean voice packs", it) }
        },
        StartupChore(io) { keepSearchReady() },
        StartupChore(default) { ShareExporter(this).cleanPending() },
        StartupChore(default) { com.shlok.ezer.cap.audio.AudioExporter(this).cleanPending() },
        StartupChore(default) { com.shlok.ezer.media.AudioShareExporter(this).cleanPending() },
        StartupChore(default) { com.shlok.ezer.cap.image.ImageExporter(this).cleanPending() },
        StartupChore(default) { com.shlok.ezer.media.ShareFileExporter(this).cleanPending() },
        StartupChore(default) { com.shlok.ezer.media.VideoExporter(this).cleanPending() },
        StartupChore(default) { WebFiles.clearStale(this, SandboxDirs(this).gate) },
        StartupChore(io) { File(cacheDir, ChatMedia.VIDEO_PLAY_DIR).deleteRecursively() },
        StartupChore(io) { File(cacheDir, com.shlok.ezer.media.AndroidVideoGenerationPort.CACHE_DIR).deleteRecursively() },
        StartupChore(io) { com.shlok.ezer.calls.CallRecordings.cleanupTemp(File(filesDir, "call-recordings")) },
        StartupChore(io) { com.shlok.ezer.settings.EnvVarStore.get(this).all() }, // locks the plain file of older versions
        StartupChore(io) { com.shlok.ezer.calls.CallRecordings.playbackCopy(this).delete() },
        StartupChore(io) { apkUpdater.dropInstalled() },
    )
}

/** The first search waits for nothing: what was said is written down ahead, a little after each change. */
private suspend fun EzerApp.keepSearchReady() = kotlinx.coroutines.coroutineScope {
    val search = conversations.search
    search.index = com.shlok.ezer.chat.MessageIndex(File(noBackupFilesDir, "search/messages.db"))
    launch { conversations.deletions.collect(search::forget) }
    kotlinx.coroutines.delay(SEARCH_AFTER_START_MS)
    search.prepare(conversations.list(includeArchived = true))
    conversations.changes.conflate().collect {
        kotlinx.coroutines.delay(SEARCH_AFTER_CHANGE_MS)
        search.prepare(conversations.list(includeArchived = true))
    }
}

private const val SEARCH_AFTER_START_MS = 5_000L
private const val SEARCH_AFTER_CHANGE_MS = 10_000L
