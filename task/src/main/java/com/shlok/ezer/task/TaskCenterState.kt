package com.shlok.ezer.task

import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.Flow
import com.shlok.ezer.contracts.SteerNote
import com.shlok.ezer.contracts.SteerState
import android.graphics.Bitmap
import com.shlok.ezer.contracts.SharedFile
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.engine.remote.RemoteSteer
import com.shlok.ezer.takeover.Takeover
import com.shlok.ezer.core.engine.model.ModelSwitch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn


val SteerState.unconsumed: Boolean get() = this == SteerState.Pending || this == SteerState.Received


internal fun remoteSteers(notes: List<SteerNote>, finished: Boolean = false): List<RemoteSteer> = notes.filter { it.remote }.map {
    RemoteSteer(it.id, when (it.state) {
        SteerState.Pending, SteerState.Received -> if (finished) "not_applied" else "received"
        SteerState.Joined -> "joined"
        SteerState.Next, SteerState.Cancelled, SteerState.Withdrawn -> "not_applied"
    })
}

class SteerJoin {
    @Volatile private var cut: String? = null
    @Volatile private var done: String? = null

    fun interrupted(text: String) { cut = text }

    fun finished(text: String) { done = text }

    
    fun joined(notes: List<SteerNote>, id: String): List<SteerNote> {
        val c = cut.also { cut = null }
        val d = done.also { done = null }
        return notes.map {
            if (it.id == id) it.copy(state = SteerState.Joined, interrupted = c ?: it.interrupted, finished = d ?: it.finished) else it
        }
    }
}

class TaskCenterState(lowRam: Boolean) {
    val shownLock = Any()
    @Volatile var shownRun: TaskRun? = null

    val _runs = MutableStateFlow<List<TaskRun>>(emptyList())
    val runs: StateFlow<List<TaskRun>> = _runs.asStateFlow()
    val _activeConversations = MutableStateFlow<List<String>>(emptyList())
    val activeConversations: StateFlow<List<String>> = _activeConversations.asStateFlow()
    val _shownTask = MutableStateFlow<Pair<String, TaskState>?>(null)
    val shownTask: StateFlow<Pair<String, TaskState>?> = _shownTask.asStateFlow()
    fun run(conversationId: String): TaskRun? = _runs.value.firstOrNull { it.conversationId == conversationId }

    /** What the task of [conversationId] does. A card can be on the screen before its task is in the list, so it waits for it. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun activitiesOf(conversationId: String): Flow<List<RunEvent.Activity>> =
        _runs.map { all -> all.firstOrNull { it.conversationId == conversationId } }.distinctUntilChanged { a, b -> a === b }
            .flatMapLatest { it?.activities ?: flowOf(emptyList()) }
    
    fun asking(threadId: String): TaskRun? =
        _runs.value.firstOrNull { it.askThread == threadId && it.activeAsk != null } ?: run(threadId)
    fun show(conversationId: String) { run(conversationId)?.show() }

    
    val _parallelLimit = MutableStateFlow(ParallelLimit(TaskCapacity.max(lowRam), null))
    val parallelLimit: StateFlow<ParallelLimit> = _parallelLimit.asStateFlow()

    val _state = MutableStateFlow<TaskState>(TaskState.Idle)
    val state: StateFlow<TaskState> = _state.asStateFlow()
    val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    val _takeoverStage = MutableStateFlow(Takeover.Stage.None)
    val takeoverStage: StateFlow<Takeover.Stage> = _takeoverStage.asStateFlow()
    val _conversationId = MutableStateFlow<String?>(null)
    val conversationId: StateFlow<String?> = _conversationId.asStateFlow()
    val _runId = MutableStateFlow<String?>(null)
    val _sharedFiles = MutableStateFlow<List<SharedFile>>(emptyList())
    val sharedFiles: StateFlow<List<SharedFile>> = _sharedFiles.asStateFlow()
    
    val _audios = MutableStateFlow<List<com.shlok.ezer.core.agent.GeneratedAudio>>(emptyList())
    val audios: StateFlow<List<com.shlok.ezer.core.agent.GeneratedAudio>> = _audios.asStateFlow()
    
    val _photos = MutableStateFlow<List<com.shlok.ezer.core.agent.GeneratedPhoto>>(emptyList())
    val photos: StateFlow<List<com.shlok.ezer.core.agent.GeneratedPhoto>> = _photos.asStateFlow()
    
    val _videos = MutableStateFlow<List<com.shlok.ezer.core.agent.GeneratedVideo>>(emptyList())
    val videos: StateFlow<List<com.shlok.ezer.core.agent.GeneratedVideo>> = _videos.asStateFlow()
    val _miniapps = MutableStateFlow<List<com.shlok.ezer.core.miniapp.MiniAppMark>>(emptyList())
    val miniapps: StateFlow<List<com.shlok.ezer.core.miniapp.MiniAppMark>> = _miniapps.asStateFlow()
    val _endedRunId = MutableStateFlow<String?>(null)
    val endedRunId: StateFlow<String?> = _endedRunId.asStateFlow()
    val _endedRunIds = MutableStateFlow<Map<String, String?>>(emptyMap())
    val endedRunIds: StateFlow<Map<String, String?>> = _endedRunIds.asStateFlow()
    
    val _activities = MutableStateFlow<List<RunEvent.Activity>>(emptyList())
    val activities: StateFlow<List<RunEvent.Activity>> = _activities.asStateFlow()
    
    val _switches = MutableStateFlow<List<ModelSwitch>>(emptyList())

    /** Jobs of the shown task that run on a backup model right now. */
    val switches: StateFlow<List<ModelSwitch>> = _switches.asStateFlow()
    val _steers = MutableStateFlow<List<SteerNote>>(emptyList())
    val steers: StateFlow<List<SteerNote>> = _steers.asStateFlow()
    
    val _summarizing = MutableStateFlow<Set<String>>(emptySet())
    val summarizing: StateFlow<Set<String>> = _summarizing.asStateFlow()
    
    val _closing = MutableStateFlow<Set<String>>(emptySet())
    val closing: StateFlow<Set<String>> = _closing.asStateFlow()
    val _frames = MutableStateFlow<Bitmap?>(null)
    val frames: StateFlow<Bitmap?> = _frames.asStateFlow()
    
    val _pipInput = MutableStateFlow<com.shlok.ezer.cap.phone.display.PipInput?>(null)
    val pipInput: StateFlow<com.shlok.ezer.cap.phone.display.PipInput?> = _pipInput.asStateFlow()
    
    val _pipSoundOn = MutableStateFlow(false)
    val pipSoundOn: StateFlow<Boolean> = _pipSoundOn.asStateFlow()

    interface Owner {
        val taskState: TaskCenterState
    }

    companion object {
        fun of(context: android.content.Context): TaskCenterState = (context.applicationContext as? Owner)?.taskState
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement TaskCenterState.Owner")
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
fun TaskCenterState.screenConversations(scope: CoroutineScope): StateFlow<Set<String>> =
    runs.flatMapLatest { list ->
        if (list.isEmpty()) flowOf(emptySet())
        else combine(list.map { run ->
            combine(run.displayId, run.webOpen) { display, web -> run.conversationId.takeIf { display >= 0 || web } }
        }) { ids -> ids.filterNotNull().toSet() }
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptySet())

/** Jobs that go on with a backup model right now, by the conversation they run in. */
@OptIn(ExperimentalCoroutinesApi::class)
fun TaskCenterState.modelSwitches(scope: CoroutineScope): StateFlow<Map<String, List<ModelSwitch>>> =
    runs.flatMapLatest { list ->
        if (list.isEmpty()) flowOf(emptyMap())
        else combine(list.map { run -> run.runState.switches.map { run.conversationId to it } }) { all ->
            all.filter { it.second.isNotEmpty() }.groupBy({ it.first }) { it.second }.mapValues { it.value.flatten() }
        }
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyMap())
