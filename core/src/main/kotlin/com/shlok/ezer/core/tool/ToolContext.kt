package com.shlok.ezer.core.tool

import com.shlok.ezer.core.engine.tool.EvidenceLog
import com.shlok.ezer.core.capability.CapabilityKey
import com.shlok.ezer.core.engine.knowledge.BundledScripts
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.engine.memory.Change
import com.shlok.ezer.core.engine.memory.MemoryStore
import com.shlok.ezer.core.engine.memory.ProfileStore
import com.shlok.ezer.core.engine.memory.UserUtterances
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.engine.screen.visual.Shots
import com.shlok.ezer.core.run.ChildRunHost
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.screen.vision.ImageOps
import com.shlok.ezer.core.screen.vision.VisionService
import com.shlok.ezer.core.trigger.ScheduleAdmin
import com.shlok.ezer.core.trigger.Scheduled
import com.shlok.ezer.core.trigger.TriggerDefinition

internal class ToolConfig(
    val visionEnabled: Boolean,
    val skills: GuideCatalog?,
    val recordFrames: Boolean,
    val vision: VisionService?,
    val inlineScreen: Boolean,
    
    val adaptiveVision: Boolean,
    val memory: MemoryStore?,
    val profile: ProfileStore?,
    val utterances: UserUtterances?,
    val conversationId: String?,
    val imageOps: ImageOps?,
    
    val scheduleTrigger: ((TriggerDefinition) -> Scheduled)? = null,
    val scheduleAdmin: ScheduleAdmin? = null,
    val runSpec: RunSpec? = null,
    val childHost: ChildRunHost? = null,
    
    val userScreens: com.shlok.ezer.core.engine.screen.user.UserScreenSource? = null,
    
    val personalSkills: com.shlok.ezer.core.engine.skills.PersonalSkills? = null,
    
    val selfConfig: com.shlok.ezer.core.self.SelfConfig? = null,
    
    val runRecords: com.shlok.ezer.core.run.record.RunRecords? = null,
    
    val webSearch: com.shlok.ezer.core.search.WebSearch? = null,
    
    val self: com.shlok.ezer.core.self.SelfPort? = null,
    
    val selfOperate: com.shlok.ezer.core.self.SelfPort? = null,
    /** Save a captured PNG in this task's workspace; screen tools do not depend on the sandbox capability. */
    val saveScreenshot: (suspend (String, ByteArray) -> String)? = null,
    
    val taskMemory: com.shlok.ezer.core.engine.memory.TaskMemoryStore? = null,
    
    val notices: com.shlok.ezer.core.engine.proactive.NoticeSource? = null,
    
    val skillFetch: com.shlok.ezer.core.engine.skills.SkillFetch? = null,
    
    val webFetch: com.shlok.ezer.core.search.WebFetch? = null,
    val people: com.shlok.ezer.core.person.PeoplePort? = null,
    val secrets: com.shlok.ezer.core.safety.gate.SecretText = com.shlok.ezer.core.safety.gate.SecretText(),
)

internal const val MAX_QUIET_MEMORY_REFUSALS = 12

internal class ToolContext(
    val config: ToolConfig,
    val evidence: EvidenceLog,
    
    val tools: ToolIndex,
    
    val scripts: BundledScripts?,
    val shots: Shots,
) {
    private val parts = HashMap<CapabilityKey<*>, Any>()

    
    @Suppress("UNCHECKED_CAST")
    operator fun <T : Any> get(key: CapabilityKey<T>): T? = parts[key] as T?

    operator fun <T : Any> set(key: CapabilityKey<T>, value: T) { parts[key] = value }

    
    var refusedPay: ConfirmationRequest? = null
    
    var appOpened = false
    
    var callId = ""
    
    var mcpConnector: String? = null
    
    var onMcpCallStarted: ((String) -> (() -> Unit))? = null
    
    var sub: SubActions? = null
    
    var ask: AskPort? = null

    /** Settles whom a new plan writes to. */
    var persons: com.shlok.ezer.core.person.PersonGuard? = null
    
    var selfNotifies = 0
    
    
    var currentStep: Int
        get() = shots.step
        set(v) { shots.step = v }

    
    val allowedLinks = mutableSetOf<Pair<String, String?>>()

    
    val linkSites = mutableSetOf<Pair<String, String>>()

    
    fun linkListed(uri: String?, pkg: String?): Boolean =
        (uri to pkg) in allowedLinks || LinkPolicy.onSite(uri, pkg, linkSites)

    private val saved = mutableListOf<Change>()
    val savedChanges: List<Change> get() = synchronized(saved) { saved.toList() }
    fun noteSaved(c: Change) = synchronized(saved) { saved += c }

    
    @Volatile private var memoryCandidates: List<String>? = null
    fun noteMemorySearch(ids: List<String>) { memoryCandidates = ids }
    fun memorySearchCandidates(): List<String>? = memoryCandidates

    private val memoryRefusals = mutableSetOf<String>()
    
    fun noteMemoryRefusal(key: String): Boolean =
        synchronized(memoryRefusals) { memoryRefusals.add(key) && memoryRefusals.size <= MAX_QUIET_MEMORY_REFUSALS }

    
    var reportsEffect = false

    
    var pacedWaitMs = 0L

    
    var idleScrolls = 0
}

internal fun capField(s: String): String = s.trim().let { if (it.length <= CONFIRM_FIELD_MAX) it else it.takeWhole(CONFIRM_FIELD_MAX - 1) + "…" }
