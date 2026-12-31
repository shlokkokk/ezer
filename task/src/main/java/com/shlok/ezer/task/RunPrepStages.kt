package com.shlok.ezer.task

import android.os.SystemClock
import androidx.webkit.WebViewCompat
import com.shlok.ezer.cap.sandbox.SandboxDirs
import com.shlok.ezer.cap.web.KeptOrigin
import com.shlok.ezer.cap.web.LazyWebPort
import com.shlok.ezer.cap.web.WebStack
import com.shlok.ezer.cap.web.WebTab
import com.shlok.ezer.contracts.BrowserLoanAccess
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.agent.context.SystemPrompt
import com.shlok.ezer.core.engine.assembly.legacyNames
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.engine.knowledge.KnowledgeStore
import com.shlok.ezer.core.engine.memory.UserUtterances
import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.engine.web.WEB
import com.shlok.ezer.core.engine.prompt.PersonaPrompt
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.i18n.AppLanguage
import com.shlok.ezer.settings.FeatureFlags
import com.shlok.ezer.settings.MemorySwitches
import com.shlok.ezer.task.TaskRun.Companion.TAG
import com.shlok.ezer.task.TaskRun.Companion.WEB_FRAME_MS
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal suspend fun TaskRun.assembleModels(snapshot: TaskModelSnapshot): RunModels? {
    val model = snapshot.main ?: return null
    val pageLoan = if (provenance.origin == RunOrigin.Ui) {
        withContext(Dispatchers.Main) {
            (service.applicationContext as? BrowserLoanAccess.Owner)?.browserLoans?.claim(conversationId, key)
        }
    } else null
    val light = snapshot.light
    val decision = env.decisionModel(service, modelSwitches)
    val routedLight = light?.takeIf { snapshot.routeLightSeparately }
    val vision = snapshot.vision
    val visionFallbacks = snapshot.visionFallbacks
    val lightFallbacks = snapshot.lightFallbacks

    val (knowledge, skills) = withContext(Dispatchers.IO) {
        if (guest) return@withContext KnowledgeStore(KnowledgeStore.loadBundled()) to GuideCatalog.loadBundled()
        val learnedNotes = legacyNames().let { legacy -> memoryRuntime.appKnowledge().notes().mapValues { it.value.copy(text = legacy.rewrite(it.value.text)) } }
        KnowledgeStore(KnowledgeStore.loadBundled(), learnedNotes) to GuideCatalog.loadBundled()
    }
    return RunModels(model, pageLoan, light, decision, routedLight, vision, visionFallbacks, lightFallbacks,
        snapshot.mainFallbacks, knowledge, skills)
}

internal suspend fun TaskRun.assembleRecord(a: RunAssembly): RunRecord {
    var record by a::record
    var runRecords by a::runRecords
    val resources = a.resources
    val traces = a.traces
    val traceTicket = a.traceTicket
    val sink: RunSink = withContext(Dispatchers.IO) {
        runCatching {
            val runs = com.shlok.ezer.record.RunRecordStore.of(service.application).also { runRecords = it }
            runs.open(goal).also { opened ->
                record = opened
                runState._runId.value = opened.runId
                service.rememberRecord(this@assembleRecord, opened.runId)
                mcpExternalId?.let { ext ->
                    (service.application as? com.shlok.ezer.task.RemoteTaskHub.Owner)?.remoteTasks?.rememberRun(ext, opened.runId)
                }
            }
        }.onFailure { EzerLog.w(TAG, "run record unavailable, running without it", it) }.getOrNull()
    } ?: RunSink.NONE
    val trace = record?.takeIf { traceTicket != null }?.let { run ->
        resources.acquire(Dispatchers.IO, traces.store::finish) { traces.start(traceTicket, run.runId) }
    }
    return RunRecord(sink, trace)
}

internal suspend fun TaskRun.assembleMemory(m: RunModels, ph: RunPhone): RunMemory {
    val skills = m.skills
    val phoneScreen = ph.phoneScreen
    val apps = try { phoneScreen.listApps() } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
    val speed = FeatureFlags.get(service).speedFlags()
    val switches = MemorySwitches().let { sw ->
        sw.copy(learnSkills = env.evalHooks.learnSkills ?: sw.learnSkills, autoRemember = env.evalHooks.rememberMemory ?: sw.autoRemember)
    }.let { sw ->
        if (guest) sw.copy(useMemory = false, autoRemember = false, learnSkills = false, rememberTasks = false) else sw
    }
    val memory = if (switches.useMemory) withContext(Dispatchers.IO) { memoryRuntime.store() } else null
    val taskMemory = if (switches.taskMemoryEnabled) withContext(Dispatchers.IO) { memoryRuntime.taskMemory() } else null
    val profileSnapshot = if (switches.useMemory) withContext(Dispatchers.IO) {
        runCatching { memoryRuntime.profile().snapshot() }.onFailure { EzerLog.w(TAG, "profile unavailable", it) }.getOrDefault(emptyList())
    } else emptyList()
    val utterances = UserUtterances()
    val catalog = if (guest) skills else GuideCatalog.withPersonal(
        skills, memoryRuntime.skills(), legacyNames()::rewrite,
        plugins = (service.applicationContext as? com.shlok.ezer.contracts.PluginTaskAccess.Owner)
            ?.pluginTaskAccess?.skillsSnapshot(),
    )
    return RunMemory(apps, speed, switches, memory, taskMemory, profileSnapshot, utterances, catalog)
}

internal suspend fun TaskRun.assembleWeb(a: RunAssembly, ph: RunPhone): LazyWebPort? {
    var webStack by a::webStack
    var dispatcher by a::dispatcher
    val resources = a.resources
    val side = a.side
    val metrics = ph.metrics
    val webInstalled = runCatching { WebViewCompat.getCurrentWebViewPackage(service) != null }.getOrDefault(false)
    val web = if (!webInstalled) null else LazyWebPort {
        val stack = resources.acquire(Dispatchers.Main, WebStack::close) { WebStack.create(
                service, key, metrics.widthPixels, metrics.heightPixels, metrics.densityDpi,
                assetLoaders = env.evalHooks.webAssetLoaders,
                workspace = SandboxDirs(service).let { d -> WebStack.Workspace(d.workspace(workspaceKey), d.gate, d.tree) },
            ) }
        webStack = stack
        stack.keepOrigin = { KeptOrigin(conversationId, runState._runId.value, goal) }
        side.launch {
            var last: String? = null
            var hold = BlankHold()
            while (true) {
                delay(WEB_FRAME_MS)
                val surface = dispatcher?.surface
                if (surface == WEB) runState._phoneFrames.value = null
                if (surface != last) {
                    // Back from the web, the phone screen may stand still and send nothing new.
                    runState._frames.value = if (surface == WEB) null else runState.phonePicture.takeIf { a.previewAllowed() }
                    hold = BlankHold()
                    last = surface
                }
                val show = WebPreview.of(onWeb = surface == WEB, hasTab = stack.hasVisibleTab, handedOver = stack.handedOver || stack.onBorrowedTab)
                when (show) {
                    WebPreview.Frames -> withContext(Dispatchers.IO) { stack.host.latestFrame() }
                        ?.takeIf { hold.waitFor(it.looksEmpty(), SystemClock.elapsedRealtime()) == 0L }?.let { runState._frames.value = it }
                    WebPreview.Hidden, WebPreview.NoPage -> runState._frames.value = null
                    WebPreview.Off -> Unit
                }
                runState._webOpen.value = show.open
            }
        }
        stack.screen
    }
    return web
}

internal suspend fun TaskRun.lendPage(a: RunAssembly, m: RunModels, ph: RunPhone, web: LazyWebPort?) {
    var webStack by a::webStack
    var dispatcher by a::dispatcher
    val pageLoan = m.pageLoan
    val phoneScreen = ph.phoneScreen
    if (pageLoan != null && web != null && web.prepare()) webStack?.let { stack ->
        withContext(Dispatchers.Main) {
            stack.borrowedTouches = { pageLoan.touches }
            (service.applicationContext as? BrowserLoanAccess.Owner)?.browserLoans?.bind(pageLoan, object : BrowserLoanAccess.Borrower<WebTab> {
                override fun take(tab: WebTab) = stack.borrow(tab)
                override fun giveBack(tab: WebTab) = stack.giveBack(tab)
                override fun swap(prev: WebTab, next: WebTab) = stack.swapBorrowed(prev, next)
                override fun adopt(tab: WebTab) = stack.adopt(tab)
                override fun touched() {
                    if (stack.onBorrowedTab && !(phoneScreen.acquired && dispatcher?.surface != WEB)) phoneRuntime.userOnPage()
                }
            })
        }
    }
}

internal suspend fun TaskRun.assemblePrompt(a: RunAssembly, priorTurns: List<Turn>): RunPrompt {
    val userScreens = com.shlok.ezer.contracts.ConversationOps.of(service.application).userScreenSource(conversationId)
    val personas = com.shlok.ezer.settings.PersonaStore.of(service.application)
    val persona = if (conditionCheck || !FeatureFlags.get(service).persona() ||
        env.modelFactory !== TaskEnvironment.defaultModelFactory) null
    else personas.active()
    val assistant = if (env.modelFactory === TaskEnvironment.defaultModelFactory) personas.assistant(persona) else PersonaPrompt.DEFAULT_NICKNAME
    val personaLayer = persona?.let { PersonaPrompt.layer(it.name, it.prompt, it.style, assistant) }
    val appLang = AppLanguage.tag(service)
    val promptWithPersona = SystemPrompt.withPersona(SystemPrompt.identity(assistant), personaLayer)
    val groupPeer = channelPeer?.takeIf { it.group != null }
    val withGroup = groupPeer?.let { peer ->
        val owner = (service.applicationContext as? com.shlok.ezer.contracts.ChannelTaskAccess.Owner)
            ?.channelTaskAccess?.isOwnerSender(peer) == true
        SystemPrompt.inGroup(promptWithPersona, owner, peer.peerId)
    } ?: promptWithPersona
    val basePrompt = SystemPrompt.withLanguage(withGroup, appLang)
    val personaLabel = if (persona != null && (personaLayer != null || persona.nickname.isNotBlank())) {
        Redactor.text("${persona.name} · v${persona.revision}")
    } else null
    val plan = triggerWindowKey?.let { TriggerRuntime.plan(service, it) }
    val runSpec = RunSpec(RunId(key), goal, conversationId,
        priorTurns,
        provenance, if (conditionCheck) setOf("web", "sandbox") else null, readOnly = conditionCheck,
        preauthorizedCallNumber = preauthorizedCallNumber, people = plan?.people.orEmpty(), sendsAllowed = plan?.sendsAllowed == true,
        miniappScope = miniappScope.takeIf { !conditionCheck }, miniappFeed = miniappFeed.takeIf { !conditionCheck },
        guest = guest, replay = !env.evalHooks.skipReplay)
    return RunPrompt(userScreens, basePrompt, personaLabel, runSpec)
}
