package com.shlok.ezer.task

import com.shlok.ezer.contracts.SteerNote
import android.graphics.Bitmap
import com.shlok.ezer.cap.phone.display.PipInput
import com.shlok.ezer.contracts.SharedFile
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.agent.GeneratedAudio
import com.shlok.ezer.core.agent.GeneratedPhoto
import com.shlok.ezer.core.media.SavedImage
import com.shlok.ezer.core.agent.GeneratedVideo
import com.shlok.ezer.core.miniapp.MiniAppMark
import com.shlok.ezer.core.model.SavedAudio
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.takeover.Takeover
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class TaskRunState(
    private val service: TaskService,
    private val conversationId: String,
    private val env: TaskEnvironment,
    private val shownRef: () -> Boolean,
) {
    internal inner class Mirrored<T>(initial: T, private val shown: MutableStateFlow<T>) {
        private val own = MutableStateFlow(initial)
        val flow: StateFlow<T> = own.asStateFlow()
        var value: T
            get() = own.value
            set(v) {
                synchronized(service.taskState.shownLock) {
                    own.value = v
                    if (shownRef()) shown.value = v
                }
            }
        fun copyOut() { shown.value = own.value }
    }

    internal val _runId = Mirrored<String?>(null, service.taskState._runId)
    internal val _sharedFiles = Mirrored<List<SharedFile>>(emptyList(), service.taskState._sharedFiles)
    internal val _audios = Mirrored<List<GeneratedAudio>>(emptyList(), service.taskState._audios)
    internal val _photos = Mirrored<List<GeneratedPhoto>>(emptyList(), service.taskState._photos)
    internal val _videos = Mirrored<List<GeneratedVideo>>(emptyList(), service.taskState._videos)
    internal val _miniapps = Mirrored<List<MiniAppMark>>(emptyList(), service.taskState._miniapps)
    internal val _state = Mirrored<TaskState>(TaskState.Running(0, TaskService.PREPARING), service.taskState._state)
    
    internal val _tagged = Mirrored<Pair<String, TaskState>?>(conversationId to _state.value, service.taskState._shownTask)
    internal val _takeoverStage = Mirrored(Takeover.Stage.None, service.taskState._takeoverStage)
    internal val _frames = Mirrored<Bitmap?>(null, service.taskState._frames)
    
    /** The last picture of the phone screen that may be shown. The screen sends no new one when it does not change. */
    @Volatile internal var phonePicture: Bitmap? = null
    internal val _phoneFrames = MutableStateFlow<Bitmap?>(null)
    internal val _activities = Mirrored<List<RunEvent.Activity>>(emptyList(), service.taskState._activities)
    
    internal val activityLog = ArrayList<RunEvent.Activity>()
    internal val _steers = Mirrored<List<SteerNote>>(emptyList(), service.taskState._steers)
    internal val _switches = Mirrored<List<com.shlok.ezer.core.engine.model.ModelSwitch>>(emptyList(), service.taskState._switches)
    internal val _displayId = Mirrored(-1, env.agentDisplayId)
    
    internal val _pipInput = Mirrored<PipInput?>(null, service.taskState._pipInput)
    
    internal val _pipSoundOn = Mirrored(false, service.taskState._pipSoundOn)
    
    internal val _appShown = Mirrored(false, env.agentAppShown)
    
    internal val _webOpen = Mirrored(false, env.webScreenOpen)

    val state: StateFlow<TaskState> = _state.flow
    val runId: StateFlow<String?> = _runId.flow
    
    val sharedFiles: StateFlow<List<SharedFile>> = _sharedFiles.flow
    
    val audios: StateFlow<List<GeneratedAudio>> = _audios.flow
    
    val photos: StateFlow<List<GeneratedPhoto>> = _photos.flow
    
    val videos: StateFlow<List<GeneratedVideo>> = _videos.flow
    
    val miniapps: StateFlow<List<MiniAppMark>> = _miniapps.flow
    val takeoverStage: StateFlow<Takeover.Stage> = _takeoverStage.flow
    val frames: StateFlow<Bitmap?> = _frames.flow
    val phoneFrames: StateFlow<Bitmap?> = _phoneFrames.asStateFlow()
    
    val activities: StateFlow<List<RunEvent.Activity>> = _activities.flow
    
    val displayId: StateFlow<Int> = _displayId.flow
    val pipInput: StateFlow<PipInput?> = _pipInput.flow
    val pipSoundOn: StateFlow<Boolean> = _pipSoundOn.flow
    val webOpen: StateFlow<Boolean> = _webOpen.flow
    
    val steers: StateFlow<List<SteerNote>> = _steers.flow

    /** Jobs of this task that run on a backup model right now. */
    val switches: StateFlow<List<com.shlok.ezer.core.engine.model.ModelSwitch>> = _switches.flow

    
    private val mirrored = listOf(_runId, _sharedFiles, _audios, _photos, _videos, _miniapps, _tagged, _state, _takeoverStage, _frames, _displayId, _pipInput, _pipSoundOn, _appShown, _webOpen, _activities, _steers, _switches)

    
    internal val publishLock = Any()
    internal var ended = false

    internal fun setState(s: TaskState) = synchronized(service.taskState.shownLock) {
        _tagged.value = conversationId to s
        _state.value = s
    }

    
    internal fun copyOut() = synchronized(service.taskState.shownLock) {
        mirrored.forEach { it.copyOut() }
    }

    
    internal fun shownState(): TaskState? = synchronized(publishLock) { if (ended) null else _state.value }

    internal fun logView(n: Int): List<RunEvent.Activity> = object : AbstractList<RunEvent.Activity>() {
        override val size = n
        override fun get(index: Int): RunEvent.Activity = synchronized(activityLog) { activityLog[index] }
    }

    
    fun addShared(f: SharedFile) = synchronized(service.taskState.shownLock) { _sharedFiles.value = _sharedFiles.value + f }

    
    fun addAudio(a: GeneratedAudio) = synchronized(service.taskState.shownLock) {
        _audios.value = _audios.value + a
    }

    
    fun addVideo(v: GeneratedVideo) = synchronized(service.taskState.shownLock) {
        _videos.value = _videos.value + v
    }

    
    fun addMiniApp(m: MiniAppMark) = synchronized(service.taskState.shownLock) {
        _miniapps.value = _miniapps.value + m
    }

    
    fun addSavedAudio(s: SavedAudio) {
        addShared(SharedFile(s.savedAs.substringAfterLast('/'), s.bytes, s.savedAs, s.uri))
    }

    
    fun addPhoto(p: GeneratedPhoto) = synchronized(service.taskState.shownLock) {
        _photos.value = _photos.value + p
    }

    
    fun addSaved(s: SavedImage) {
        addShared(SharedFile(s.savedAs.substringAfterLast('/'), s.bytes, s.savedAs, s.uri))
    }

    fun clearTakeoverStage() { _takeoverStage.value = Takeover.Stage.None }

    fun draftText(): String? = (_state.value as? TaskState.Running)?.preview?.takeIf(String::isNotBlank)

    fun hasStopMaterial(draft: String?): Boolean = synchronized(activityLog) { activityLog.isNotEmpty() } || !draft.isNullOrBlank()
}
