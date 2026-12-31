package com.shlok.ezer.teach

import android.content.Context
import android.view.Display
import com.shlok.ezer.cap.phone.a11y.ScreenAccessibility
import com.shlok.ezer.contracts.AppIntentExtras
import com.shlok.ezer.core.engine.assembly.knownToolNames
import com.shlok.ezer.core.engine.assembly.knownTools
import com.shlok.ezer.core.engine.knowledge.FrontMatter
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.engine.skills.PersonalSkill
import com.shlok.ezer.core.engine.skills.PersonalSkills
import com.shlok.ezer.core.engine.teach.TeachDraft
import com.shlok.ezer.core.engine.teach.TeachObservation
import com.shlok.ezer.core.engine.teach.TeachPending
import com.shlok.ezer.core.engine.teach.TeachPhase
import com.shlok.ezer.core.engine.teach.TeachPublish
import com.shlok.ezer.core.engine.teach.TeachRecovery
import com.shlok.ezer.core.engine.teach.TeachRoute
import com.shlok.ezer.core.engine.teach.TeachSession
import com.shlok.ezer.core.engine.teach.TeachSkill
import com.shlok.ezer.core.engine.teach.TeachSummary
import com.shlok.ezer.core.engine.teach.TeachTrace
import com.shlok.ezer.core.engine.teach.TeachWatch
import com.shlok.ezer.core.engine.teach.teachGoalAccepted
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.modelFor
import com.shlok.ezer.task.TaskCenterState
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class TeachNotice { Busy, NoAccessibility, NeedGoal, SecretGoal, DraftFailed, NoSteps, SecretNote, NoVisibleStop, WatchLost }

data class TeachUi(
    val session: TeachSession? = null,
    val notice: TeachNotice? = null,
    
    val hint: String? = null,
    
    val draft: PersonalSkill? = null,
    
    val folded: List<String> = emptyList(),
    
    val basic: Boolean = false,
    val acceptedName: String? = null,
)

class TeachRuntime(
    private val app: Context,
    private val tasks: TaskCenterState,
) {
    private val files = TeachFiles(app.filesDir)
    private val chip = TeachChip(onPause = { pause() }, onResume = { resume() }, onEnd = { end(); openReview() })
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    private var session: TeachSession? = null
    
    private var work: Job? = null
    private var draft: PersonalSkill? = null
    private var folded: List<String> = emptyList()
    private var basic = false
    private val _ui = MutableStateFlow(TeachUi())
    val ui: StateFlow<TeachUi> = _ui.asStateFlow()

    init {
        ScreenAccessibility.addEventListener { service, event ->
            if (wantsEvents()) {
                val displayId = service.displayOf(event)
                if (displayId != Display.INVALID_DISPLAY) TeachEvents.capture(event, displayId)?.let(::offer)
            }
        }
        scope.launch {
            ScreenAccessibility.instance.collect { connected ->
                if (connected == null) interrupt()
            }
        }
    }

    fun recover() {
        val loaded = files.load() ?: return
        val next = TeachRecovery.afterLoad(loaded)
        val snapshot = synchronized(lock) {
            session = next
            if (next != loaded) files.save(next)
            next
        }
        when (next.phase) {
            TeachPhase.Drafting -> {
                publish(null)
                launchWork(snapshot)
            }
            TeachPhase.Reviewing -> scope.launch { restoreDraft(snapshot) }
            else -> publish(null)
        }
    }

    fun wantsEvents(): Boolean = synchronized(lock) { session?.phase?.collects() == true }

    fun blocksTasks(): Boolean = synchronized(lock) { session?.phase?.blocksTasks() == true }

    fun offer(event: TeachObservation) {
        val saved = synchronized(lock) {
            val cur = session ?: return
            val next = TeachTrace.reduce(cur, event, app.packageName)
            if (next === cur) return
            val grew = next.steps.size != cur.steps.size || next.phase != cur.phase || next.truncated != cur.truncated
            session = next
            publish(null)
            next.takeIf { grew }
        }
        saved?.let { files.save(it) }
    }

    fun prefill(text: String?) {
        val hint = text?.trim()?.takeIf { teachGoalAccepted(it) }
        _ui.value = _ui.value.copy(hint = hint)
    }

    fun start(goal: String): TeachNotice? {
        val clean = goal.trim()
        if (clean.isEmpty()) return fail(TeachNotice.NeedGoal)
        if (!teachGoalAccepted(clean)) return fail(TeachNotice.SecretGoal)
        if (busy()) return fail(TeachNotice.Busy)
        if (ScreenAccessibility.instance.value == null) return fail(TeachNotice.NoAccessibility)
        synchronized(lock) {
            val current = session
            if (current != null && current.phase != TeachPhase.Saved && current.phase != TeachPhase.Idle) return null
        }
        work?.cancel()
        if (!chip.show(TeachPhase.Recording)) return fail(TeachNotice.NoVisibleStop)
        synchronized(lock) {
            session = TeachSession(newId(), clean, TeachPhase.Recording, updatedAt = System.currentTimeMillis())
            draft = null
            folded = emptyList()
            basic = false
            files.save(session!!)
            publish(null)
        }
        _ui.value = _ui.value.copy(hint = null)
        TeachNotifier.tryShow(app, TeachPhase.Recording)
        com.shlok.ezer.contracts.CapsuleControlOwner.ofOrNull(app)?.yieldCapsuleToTeaching()
        return null
    }

    fun pause() {
        setPhase(TeachPhase.Paused, TeachPhase.Recording)
        if (synchronized(lock) { session?.phase } == TeachPhase.Paused && !chip.show(TeachPhase.Paused)) loseWatch()
    }

    fun resume(): TeachNotice? {
        if (busy()) return fail(TeachNotice.Busy)
        if (ScreenAccessibility.instance.value == null) return fail(TeachNotice.NoAccessibility)
        synchronized(lock) {
            val cur = session ?: return TeachNotice.NeedGoal
            if (cur.phase != TeachPhase.Paused && cur.phase != TeachPhase.Interrupted) return null
        }
        if (!TeachWatch.allowsCollecting(chip.show(TeachPhase.Recording))) return fail(TeachNotice.NoVisibleStop)
        synchronized(lock) {
            val cur = session
            if (cur == null || (cur.phase != TeachPhase.Paused && cur.phase != TeachPhase.Interrupted)) {
                chip.hide()
                return if (cur == null) TeachNotice.NeedGoal else null
            }
            session = cur.copy(phase = TeachPhase.Recording, updatedAt = System.currentTimeMillis())
            files.save(session!!)
            publish(null)
        }
        TeachNotifier.tryShow(app, TeachPhase.Recording)
        return null
    }

    
    fun end() {
        chip.hide()
        val snapshot = synchronized(lock) {
            val cur = session ?: return
            if (cur.phase != TeachPhase.Recording && cur.phase != TeachPhase.Paused && cur.phase != TeachPhase.Interrupted) return
            val next = cur.copy(phase = TeachPhase.Drafting, updatedAt = System.currentTimeMillis())
            session = next
            files.save(next)
            publish(null)
            next
        }
        TeachNotifier.cancel(app)
        launchWork(snapshot)
    }

    
    fun retry() {
        val snapshot = synchronized(lock) {
            val cur = session ?: return
            if (cur.phase != TeachPhase.Reviewing || cur.draftId != null) return
            val next = cur.copy(phase = TeachPhase.Drafting, updatedAt = System.currentTimeMillis())
            session = next
            files.save(next)
            publish(null)
            next
        }
        launchWork(snapshot)
    }

    
    fun accept(): TeachNotice? {
        val cur = synchronized(lock) { session } ?: return null
        val id = cur.draftId ?: return fail(TeachNotice.DraftFailed)
        val approved = runCatching { skills().approve(id) }.getOrNull() ?: return fail(TeachNotice.DraftFailed)
        val shown = (FrontMatter.parse(approved.markdown).first["display"] as? String)
            ?.takeIf { it.isNotBlank() } ?: approved.name
        synchronized(lock) {
            val live = session
            if (live?.id != cur.id) return null
            session = live.copy(phase = TeachPhase.Saved, acceptedName = shown, updatedAt = System.currentTimeMillis())
            files.save(session!!)
            publish(null)
        }
        return null
    }

    fun discard() {
        chip.hide()
        work?.cancel()
        val rejected = synchronized(lock) {
            val id = session?.draftId
            session = null
            draft = null
            folded = emptyList()
            basic = false
            files.delete()
            publish(null)
            id
        }
        TeachNotifier.cancel(app)
        if (rejected != null) skills().reject(rejected)
    }

    
    fun forget(skill: PersonalSkill) {
        val traceId = synchronized(lock) { session?.id ?: files.load()?.id } ?: return
        if (!TeachSkill.retiresTrace(skill, traceId)) return
        chip.hide()
        synchronized(lock) {
            if (session?.id == traceId) {
                session = null
                draft = null
                folded = emptyList()
                basic = false
                publish(null)
            }
            if (files.load()?.id == traceId) files.delete()
        }
    }

    private suspend fun summarize(snapshot: TeachSession) {
        val route = withContext(Dispatchers.IO) {
            try {
                foldRoute(snapshot)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        } ?: return failDraft(snapshot, TeachNotice.DraftFailed)
        if (route.steps.none { it.kind != null }) return failDraft(snapshot, TeachNotice.NoSteps)
        val existing = withContext(Dispatchers.IO) { TeachPending.find(skills().drafts(), snapshot.id) }
        if (existing != null) {
            adoptDraft(snapshot, route, existing.first, TeachDraft.Result(existing.second, byModel = snapshot.byModel ?: false))
            return
        }
        val outcome = withContext(Dispatchers.IO) {
            TeachSummary.run(
                current = { isCurrent(snapshot) },
                build = { build(snapshot, route, model()) },
                store = { draftId, result -> commitDraft(snapshot, route, draftId, result) },
                newId = ::newId,
            )
        }
        if (outcome == TeachSummary.Outcome.Failed) failDraft(snapshot, TeachNotice.DraftFailed)
    }

    
    private fun isCurrent(snapshot: TeachSession): Boolean = synchronized(lock) {
        val cur = session
        cur?.id == snapshot.id && cur.phase == TeachPhase.Drafting
    }

    
    private fun adoptDraft(snapshot: TeachSession, route: TeachRoute, draftId: String, result: TeachDraft.Result) {
        synchronized(lock) {
            val cur = session ?: return
            if (cur.id != snapshot.id || cur.phase != TeachPhase.Drafting) return
            applyDraft(cur, route, draftId, result)
        }
    }

    
    private fun commitDraft(snapshot: TeachSession, route: TeachRoute, draftId: String, result: TeachDraft.Result): Boolean =
        synchronized(lock) {
            val cur = session
            if (cur?.id != snapshot.id || cur.phase != TeachPhase.Drafting) return@synchronized false
            if (runCatching { TeachPublish.toPending(skills(), draftId, result.skill) }.isFailure) return@synchronized false
            applyDraft(cur, route, draftId, result)
            true
        }

    private fun applyDraft(cur: TeachSession, route: TeachRoute, draftId: String, result: TeachDraft.Result) {
        draft = result.skill
        folded = route.folded
        basic = !result.byModel
        session = cur.copy(
            phase = TeachPhase.Reviewing,
            draftId = draftId,
            byModel = result.byModel,
            updatedAt = System.currentTimeMillis(),
        )
        files.save(session!!)
        publish(null)
    }

    
    private fun launchWork(snapshot: TeachSession) {
        work?.cancel()
        work = scope.launch {
            try {
                summarize(snapshot)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                runCatching { failDraft(snapshot, TeachNotice.DraftFailed) }
            }
        }
    }

    
    private suspend fun restoreDraft(snapshot: TeachSession) {
        val found = try {
            withContext(Dispatchers.IO) {
                val drafts = skills().drafts()
                snapshot.draftId?.let { id -> drafts[id]?.let { id to it } } ?: TeachPending.find(drafts, snapshot.id)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (found == null) {
            publish(TeachNotice.DraftFailed)
            return
        }
        val routeFolded = try {
            withContext(Dispatchers.IO) { foldRoute(snapshot).folded }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
        val byModel = snapshot.byModel ?: withContext(Dispatchers.IO) { model() != null }
        synchronized(lock) {
            val cur = session ?: return
            if (cur.id != snapshot.id) return
            draft = found.second
            folded = routeFolded
            basic = !byModel
            session = cur.copy(phase = TeachPhase.Reviewing, draftId = found.first, byModel = byModel)
            files.save(session!!)
            publish(null)
        }
    }

    private fun failDraft(snapshot: TeachSession, notice: TeachNotice) {
        synchronized(lock) {
            val cur = session
            if (cur?.id != snapshot.id || cur.phase != TeachPhase.Drafting) return
            session = cur.copy(phase = TeachPhase.Reviewing, updatedAt = System.currentTimeMillis())
            runCatching { files.save(session!!) }
            publish(notice)
        }
    }

    private suspend fun build(snapshot: TeachSession, route: TeachRoute, chosen: ChatModel?): TeachDraft.Result? {
        val skills = skills()
        val bundled = GuideCatalog.loadBundled()
        val taken = { name: String ->
            skills.get(name) != null || skills.pending().any { it.name == name } || bundled.items.any { it.name == name }
        }
        return TeachDraft.draft(
            snapshot, route, chosen, knownToolNames(), knownTools().nameOf(Verb.RunBundledScript),
            bundled.runnableScripts(), taken, System.currentTimeMillis(),
        )
    }

    private fun foldRoute(snapshot: TeachSession): TeachRoute =
        TeachRoute.fold(snapshot.steps, TeachApps.launchers(app), TeachApps.defaultBrowsers(app)) { pkg ->
            TeachApps.label(app, pkg)
        }

    private fun model(): ChatModel? {
        val store = ProviderStore.get(app)
        return store.modelFor(ModelRole.Light) ?: store.modelFor(ModelRole.Main)
    }

    private fun skills(): PersonalSkills = com.shlok.ezer.memory.MemoryRuntime.of(app).skills()

    private fun interrupt() = loseWatch()

    
    private fun loseWatch() {
        chip.hide()
        val stopped = synchronized(lock) {
            val cur = session ?: return@synchronized false
            val next = TeachWatch.afterControlLost(cur.phase)
            if (next == cur.phase) return@synchronized false
            session = cur.copy(phase = next, updatedAt = System.currentTimeMillis())
            files.save(session!!)
            true
        }
        TeachNotifier.cancel(app)
        if (stopped) publish(TeachNotice.WatchLost)
    }

    private fun openReview() {
        val intent = com.shlok.ezer.task.TaskService.openAppIntent(app)
            .putExtra(AppIntentExtras.EXTRA_OPEN_TEACH, true)
        runCatching { app.startActivity(intent) }
    }

    private fun setPhase(next: TeachPhase, from: TeachPhase) {
        synchronized(lock) {
            val cur = session ?: return
            if (cur.phase != from) return
            session = cur.copy(phase = next, updatedAt = System.currentTimeMillis())
            files.save(session!!)
            publish(null)
        }
        TeachNotifier.tryShow(app, next)
    }

    private fun busy(): Boolean = tasks.busy.value || tasks.runs.value.isNotEmpty()

    private fun publish(notice: TeachNotice?) {
        _ui.value = _ui.value.copy(
            session = session,
            notice = notice,
            draft = draft,
            folded = folded,
            basic = basic,
            acceptedName = session?.acceptedName,
        )
    }

    private fun fail(notice: TeachNotice): TeachNotice {
        _ui.value = _ui.value.copy(notice = notice)
        return notice
    }

    private fun newId(): String = UUID.randomUUID().toString().replace("-", "")

    interface Owner {
        val teach: TeachRuntime

        /** Null until the app has made it. Asking does not make it. */
        val teachOrNull: TeachRuntime?
    }

    companion object {
        fun of(context: Context): TeachRuntime = (context.applicationContext as? Owner)?.teach
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement TeachRuntime.Owner")

        fun orNull(context: Context): TeachRuntime? =
            (context.applicationContext as? Owner)?.teachOrNull
    }
}
