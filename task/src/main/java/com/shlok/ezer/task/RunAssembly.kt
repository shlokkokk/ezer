package com.shlok.ezer.task

import android.os.IBinder
import android.util.DisplayMetrics
import com.shlok.ezer.cap.phone.a11y.LazyPhoneScreen
import com.shlok.ezer.cap.web.WebStack
import com.shlok.ezer.cap.web.WebTab
import com.shlok.ezer.contracts.BrowserLoanAccess
import com.shlok.ezer.core.action.ApprovalSettings
import com.shlok.ezer.core.engine.phone.AppPacePlan
import com.shlok.ezer.core.device.access.AppAccessDenied
import com.shlok.ezer.core.engine.action.TaskApproval
import com.shlok.ezer.core.engine.agent.loop.SpeedFlags
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.engine.knowledge.KnowledgeStore
import com.shlok.ezer.core.engine.memory.MemoryStore
import com.shlok.ezer.core.engine.memory.ProfileEntry
import com.shlok.ezer.core.engine.memory.TaskMemoryStore
import com.shlok.ezer.core.engine.memory.UserUtterances
import com.shlok.ezer.core.engine.model.RunCost
import com.shlok.ezer.core.engine.model.RunUsageTally
import com.shlok.ezer.core.engine.run.ResourceScope
import com.shlok.ezer.core.engine.run.trace.RunTrace
import com.shlok.ezer.core.engine.screen.user.UserScreenSource
import com.shlok.ezer.core.engine.tool.ToolDispatcher
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.decision.DecisionModel
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.record.DetailedTraces
import com.shlok.ezer.record.RunHandle
import com.shlok.ezer.record.RunRecordStore
import com.shlok.ezer.settings.MemorySwitches
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow

internal class RunAssembly(
    tokenLimit: Long?,
    val traces: DetailedTraces,
    val side: CoroutineScope,
) {
    val resources = ResourceScope()
    val traceTicket = traces.ticket()
    val tally = RunUsageTally(cost = RunCost(), limit = tokenLimit)
    var connection: com.shlok.ezer.cap.phone.shell.ShellBinding? = null
    var watcher: DeviceStateWatcher? = null
    var mute: AudioMute? = null
    var afterTask: com.shlok.ezer.core.engine.screen.access.AfterTaskMarks? = null
    var shellDeath: IBinder.DeathRecipient? = null
    var shellBinder: IBinder? = null
    var record: RunHandle? = null
    var runRecords: RunRecordStore? = null
    var webStack: WebStack? = null
    var dispatcher: ToolDispatcher? = null
    var mcpEvents: AutoCloseable? = null
    var liveFeed: AutoCloseable? = null
    var accessGuard: com.shlok.ezer.core.engine.screen.access.AppAccessScreenPort? = null

    private var approvals: ApprovalSettings? = null

    /** One for the task and its helpers, taken once: what the mode was at the start counts for all of them. */
    fun approvals(run: TaskRun): ApprovalSettings =
        approvals ?: TaskApproval { com.shlok.ezer.chat.approvalMode(run.service, run.conversationId) }.also { approvals = it }

    suspend fun previewAllowed(): Boolean {
        val guard = accessGuard ?: return false
        return try {
            guard.checkAppAccess()
            true
        } catch (e: CancellationException) { throw e }
        catch (_: AppAccessDenied) { false }
    }
}

internal class RunModels(
    val model: ChatModel,
    val pageLoan: BrowserLoanAccess.LoanHandle?,
    val light: ChatModel?,
    val decision: DecisionModel?,
    val routedLight: ChatModel?,
    val vision: ChatModel?,
    val visionFallbacks: List<ChatModel>,
    val lightFallbacks: List<ChatModel>,
    val mainFallbacks: List<ChatModel>,
    val knowledge: KnowledgeStore,
    val skills: GuideCatalog,
)

internal class RunPhone(
    val appAccess: com.shlok.ezer.settings.AppAccessStore,
    val metrics: DisplayMetrics,
    val pace: AppPacePlan,
    val shellUp: MutableStateFlow<Boolean>,
    val states: DeviceStateWatcher,
    val phoneScreen: LazyPhoneScreen,
    val accessedPhone: com.shlok.ezer.core.engine.screen.access.AppAccessScreenPort,
)

internal class RunRecord(val sink: RunSink, val trace: RunTrace?)

internal class RunMemory(
    val apps: List<Pair<String, String>>,
    val speed: SpeedFlags,
    val switches: MemorySwitches,
    val memory: MemoryStore?,
    val taskMemory: TaskMemoryStore?,
    val profileSnapshot: List<ProfileEntry>,
    val utterances: UserUtterances,
    val catalog: GuideCatalog,
)

internal class RunPrompt(val userScreens: UserScreenSource, val basePrompt: String, val personaLabel: String?, val runSpec: RunSpec)

internal class RunTools(val promptTransform: suspend (String) -> String, val tools: ToolDispatcher)
