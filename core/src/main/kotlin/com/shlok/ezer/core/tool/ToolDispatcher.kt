package com.shlok.ezer.core.tool

import com.shlok.ezer.core.engine.tool.EvidenceLog
import com.shlok.ezer.core.engine.tool.ArgError
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.engine.tool.Glance
import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.Paced
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.capability.PromptSections
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.engine.knowledge.KnowledgeEntry
import com.shlok.ezer.core.engine.knowledge.Link
import com.shlok.ezer.core.engine.memory.Change
import com.shlok.ezer.core.engine.memory.MemoryContext
import com.shlok.ezer.core.engine.memory.MemoryStatus
import com.shlok.ezer.core.engine.memory.UserUtterances
import com.shlok.ezer.core.engine.miniapp.PageValues
import com.shlok.ezer.core.engine.run.SKIPPED_FOR_NEW_MESSAGE
import com.shlok.ezer.core.engine.run.waitOrSteer
import com.shlok.ezer.core.engine.safety.verify.Evidence
import com.shlok.ezer.core.engine.screen.visual.Shots
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.person.Given
import com.shlok.ezer.core.person.OutsideGuard
import com.shlok.ezer.core.person.Person
import com.shlok.ezer.core.person.PersonGuard
import com.shlok.ezer.core.prompt.Feedback
import com.shlok.ezer.core.safety.gate.GateTarget
import com.shlok.ezer.core.safety.gate.SecretText
import com.shlok.ezer.core.safety.guard.OffScreenGuard
import com.shlok.ezer.core.screen.observation.CORE_SOURCE
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.screen.vision.ImageOps
import com.shlok.ezer.core.screen.vision.ModelImage
import com.shlok.ezer.core.screen.vision.VisionService
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class ToolDispatcher internal constructor(
    private val capabilities: List<Capability>,
    tools: List<AgentTool>,
    private val sections: List<PromptSections>,
    config: ToolConfig,
    
    surfaceLayer: (ToolContext) -> SurfaceLayer,
    
    formerPrefix: Map<String, String> = emptyMap(),
    renamed: Map<String, String> = emptyMap(),
    
    retired: Map<String, String> = emptyMap(),
    
    moved: Map<String, List<String>> = emptyMap(),
    
    dynamicCapabilities: Set<String> = emptySet(),
) {
    private val evidenceLog = EvidenceLog()
    private val shots = Shots()
    internal val ctx = ToolContext(
        config, evidenceLog, ToolIndex(tools), capabilities.firstNotNullOfOrNull { it.scripts }, shots,
    )
    
    private val surfaces = surfaceLayer(ctx)

    init {
        capabilities.forEach { it.onTaskStart(ctx) }
    }

    
    private val folding: List<String> = capabilities.filter { it.folds }.map { it.id }
    private val screenGroups: Set<String> = capabilities.filter { it.folds && it.family != null }.map { it.id }.toSet()

    private fun groupOf(t: AgentTool): String? = when {
        t.capability in folding -> t.capability
        t.withScreens && screenGroups.isNotEmpty() -> ToolGroups.SCREENS
        else -> null
    }

    private val registry = ToolRegistry(ctx, tools, ::groupOf, dynamicCapabilities)

    
    private val opened = linkedSetOf<String>()
    
    private val usedGroups = linkedSetOf<String>()

    
    private val entryless: Set<String> by lazy { folding.filter { registry.members(it).isNotEmpty() && !registry.hasEntry(it) }.toSet() }

    
    val expanded: Set<String> get() = entryless + opened

    
    val used: Set<String> get() = usedGroups.toSet()

    
    fun expand(group: String): Boolean = group in folding && group !in entryless && registry.members(group).isNotEmpty() && opened.add(group)

    
    fun preload(task: String, previous: Collection<String>): List<String> {
        val words = PageValues.plain(task)
        return capabilities.filter { it.folds && (it.id in previous || it.preload(words)) }.map { it.id }.filter(::expand)
    }

    
    fun userWords(text: String): String = capabilities.fold(text) { t, c -> c.userWords(t) }

    private fun openSet(): Set<String> = expanded.let { e -> if (e.any { it in screenGroups }) e + ToolGroups.SCREENS else e }

    
    fun offeredNow(screenExtra: List<ToolSpec> = emptyList(), all: Boolean = false): List<ToolSpec> =
        registry.layered(if (all) folding.toSet() + ToolGroups.SCREENS else openSet(), if (screenGroups.isEmpty()) emptyMap() else mapOf(ToolGroups.SCREENS to screenExtra)).let {
            if (screenGroups.isEmpty()) it + screenExtra else it
        }

    
    val legacy = LegacyNames(ctx.tools, formerPrefix, renamed, retired, moved)

    
    val vision: VisionService? get() = ctx.config.vision
    
    val seesImages: Boolean get() = ctx.config.visionEnabled
    
    val inlineScreen: Boolean get() = ctx.config.inlineScreen
    
    val utterances: UserUtterances? get() = ctx.config.utterances

    internal val persons: PersonGuard? = ctx.config.people?.let { p -> PersonGuard(p, { utterances?.all.orEmpty() }, { utterances?.before.orEmpty() }, ctx.config.runSpec?.people.orEmpty()) { ctx.ask } }.also { ctx.persons = it }

    /** Only where the words of the user are known: without them everything would look strange. */
    internal val outside: OutsideGuard? = ctx.config.people?.takeIf { ctx.config.utterances != null }?.let { p ->
        val plan = ctx.config.runSpec?.people.orEmpty()
        var contacts: List<Person>? = null
        OutsideGuard(Given({ utterances!!.all + utterances!!.before + plan.map { it.name } }, { contacts ?: (p.contacts() + plan).also { contacts = it } }, ::remembered, secrets::holds), p) { ctx.ask }
    }

    private fun remembered(): List<String> =
        ctx.config.memory?.items?.value.orEmpty().filter { it.status == MemoryStatus.active && it.source.type != MemoryContext.INFERRED }.map { it.content } + ctx.config.profile?.snapshot().orEmpty().map { it.text }

    val secrets: SecretText get() = ctx.config.secrets

    internal val sendsAllowed: Boolean get() = ctx.config.runSpec?.sendsAllowed == true

    fun recipient(name: String, args: JsonObject): Recipient? = registry.declared(name)?.recipient(args)

    private val imageOps: ImageOps? get() = ctx.config.imageOps

    
    internal val skillCatalog: GuideCatalog? get() = ctx.config.skills
    
    val surface: String get() = surfaces.current

    
    suspend fun placeMode(): String? = surfaces.mode()

    
    fun scriptsOffered(): Boolean = ctx.scripts?.offered() == true

    
    fun promptSections(specs: List<ToolSpec>, all: Boolean = false): List<String> {
        val offered = specs.map { it.name }.toSet()
        val screens = capabilities.filter { it.family != null }.count { c -> offered.any { n -> ctx.tools[n]?.capability == c.id } }
        val open = if (all) null else capabilities.filter { !it.folds || it.id in expanded }.map { it.id }.toSet()
        val openScreens = capabilities.filter { it.family != null && (open == null || it.id in open) }
            .count { c -> offered.any { n -> ctx.tools[n]?.capability == c.id } }
        val env = PromptEnv(offered, inlineScreen, screens, open, openScreens)
        return sections.flatMap { it.sections(env) }
    }

    
    fun offScreenGuard(): OffScreenGuard? = capabilities.firstNotNullOfOrNull { it.guard() }

    fun definitions(): List<ToolSpec> = registry.definitions()

    
    fun writesScreen(name: String): Boolean = registry.declared(name)?.writesScreen == true

    
    fun offScreen(name: String): Boolean = registry.declared(name)?.offScreen == true

    
    fun callReason(name: String, args: JsonObject): String? {
        if (registry.declared(name)?.def?.ownReason == true) return null
        return (args["reason"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.ifEmpty { null }
    }

    
    val index: ToolIndex get() = ctx.tools

    
    fun batchable(): List<String> = registry.batchable()

    
    fun verb(name: String?): Verb? = ctx.tools.verb(name)

    
    fun surfaceOf(name: String): String? = surfaces.surfaceOf(registry.declared(name))

    
    fun composite(name: String): Boolean = registry.declared(name)?.composite == true

    
    fun boundedInside(name: String): Boolean = registry.declared(name)?.boundedInside == true

    
    fun gateTarget(name: String): GateTarget? = registry.declared(name)?.takeIf { it.risk == Risk.External }?.gateTarget

    
    fun setVisibleObservations(readIds: Set<String>) = surfaces.setVisible(readIds)

    
    fun aim(name: String, args: JsonObject) {
        surfaces.enter(registry.declared(name)?.aimAt(args))
    }

    
    fun release(succeeded: Boolean) = surfaces.leave(succeeded)

    
    fun misaimed(name: String, args: JsonObject): ToolExecution? = registry.declared(name)?.let { surfaces.misaimed(it, args, ctx.tools) }

    
    suspend fun executeRead(call: Part.ToolCall, step: Int? = null): ToolExecution {
        val tool = registry.declared(call.name)
        if (tool != null && (!tool.readOnly || !tool.readOnly(parseArgs(call.argsJson)))) {
            return fail("not_a_read", Feedback.format("not_a_read", "tool" to call.name), recoverable = false)
        }
        return dispatch(call, step, null)
    }

    
    @Suppress("UNUSED_PARAMETER")
    suspend fun execute(call: Part.ToolCall, pass: ActionPass, step: Int? = null, sub: SubActions? = null): ToolExecution = dispatch(call, step, sub)

    private var executed = 0

    
    var manualControl: com.shlok.ezer.core.engine.run.ManualControl? = null
    private val manualObserver = com.shlok.ezer.core.engine.run.ManualControl.Observer()

    private suspend fun dispatch(call: Part.ToolCall, step: Int?, sub: SubActions?): ToolExecution {
        return try { withScreenControl(call.name, successful = { it: ToolExecution -> it.content["ok"] != JsonPrimitive(false) }) {
            dispatchAutomatic(call, step, sub)
        } } catch (e: com.shlok.ezer.core.engine.run.ManualControl.Interrupted) {
            fail(com.shlok.ezer.core.engine.run.ManualControl.CHANGED, e.message.orEmpty(), recoverable = true)
        }
    }

    
    internal suspend fun <T> withScreenControl(name: String, successful: (T) -> Boolean, block: suspend () -> T): T {
        val control = manualControl ?: return block()
        if (offScreen(name) || composite(name)) return block()
        val verb = verb(name)
        val observation = verb in setOf(Verb.Observe, Verb.ListElements, Verb.Screenshot, Verb.ReadPage)
        return control.automatic(observation, refresh = observation && verb != Verb.ReadPage,
            refreshed = successful, observer = manualObserver, block = block)
    }

    private suspend fun dispatchAutomatic(call: Part.ToolCall, step: Int?, sub: SubActions?): ToolExecution {
        surfaces.skip()
        val tool = registry[call.name] ?: return unknown(call.name, parseArgs(call.argsJson))
        val group = groupOf(tool)
        if (group != null && group != ToolGroups.SCREENS && tool.entry != Entry.Alone) usedGroups += group
        val opening = when {
            group == null || tool.entry == Entry.Alone -> null
            group == ToolGroups.SCREENS -> surfaces.current.takeIf { it in screenGroups }
            else -> group
        }?.takeIf(::expand)
        val result = dispatchTool(tool, call, step, sub)
        val nextGroups = result.followUpTools.mapNotNull { verb ->
            ctx.tools.nameOf(verb)?.let { registry[it] }?.let(::groupOf)
        }.distinct().filter(::expand)
        val openings = listOfNotNull(opening) + nextGroups
        return if (openings.isEmpty()) result else result.with(content = JsonObject(result.content + (MORE_TOOLS to JsonPrimitive(openings.joinToString("\n") { opened ->
            Feedback.format("group_opened", "group" to opened,
                "examples" to registry.members(opened).filter { registry[it]?.entry == null }.take(4).joinToString())
        }))))
    }

    private suspend fun dispatchTool(tool: AgentTool, call: Part.ToolCall, step: Int?, sub: SubActions?): ToolExecution {
        val args = parseArgs(call.argsJson)
        val real = filled(tool.verb, args)
        return hidden(tool.verb, call, dispatchGiven(tool, if (real == args) call else call.copy(argsJson = real.toString()), step, sub))
    }

    /** The real codes and passwords for a step that writes them somewhere. */
    internal fun filled(verb: Verb?, args: JsonObject): JsonObject = if (verb in WRITES_SECRETS) secrets.fill(args) as JsonObject else args

    private fun hidden(verb: Verb, call: Part.ToolCall, r: ToolExecution): ToolExecution {
        if (verb == Verb.PhoneDataRead && "sms_code" in call.argsJson) r.content.argStr("code")?.let(secrets::code)
        val content = secrets.hide(r.content) as JsonObject
        val elements = r.screenElements?.let { secrets.hide(it) as JsonArray }
        return if (content == r.content && elements == r.screenElements) r else r.with(content = content, screenElements = elements)
    }

    private suspend fun dispatchGiven(tool: AgentTool, call: Part.ToolCall, step: Int?, sub: SubActions?): ToolExecution {
        val args = try {
            val el = if (call.argsJson.isBlank()) JsonObject(emptyMap()) else Json.parseToJsonElement(call.argsJson)
            Args(tool.def(ctx), el as? JsonObject ?: throw ArgError("arguments", "must be a JSON object"))
        } catch (e: ArgError) {
            return invalid(e)
        } catch (e: kotlinx.serialization.SerializationException) {
            return invalid(ArgError("arguments", "not valid JSON"))
        }
        shots.idAsSnapshot(args.o)?.let { return it }
        misaimed(call.name, args.o)?.let { return it }
        aim(call.name, args.o)
        var ok = false
        try {
            return run(tool, args, call, step, sub).also { ok = it.content["ok"] == JsonPrimitive(true) }
        } finally {
            release(ok)
        }
    }

    private suspend fun run(tool: AgentTool, args: Args, call: Part.ToolCall, step: Int?, sub: SubActions?): ToolExecution {
        executed++
        ctx.currentStep = step ?: executed
        evidenceLog.step = ctx.currentStep
        ctx.callId = call.id
        ctx.sub = sub
        val outerWait = ctx.pacedWaitMs
        val outerIdle = ctx.idleScrolls
        ctx.pacedWaitMs = 0
        ctx.idleScrolls = 0
        var mcpConnector: String? = null
        val result = surfaces.around(tool, args.o, inlineScreen) { reportsEffect ->
            val outerMcpConnector = ctx.mcpConnector
            ctx.mcpConnector = null
            ctx.reportsEffect = reportsEffect
            try {
                if (!tool.yieldsToSteer) tool.execute(args, ctx)
                else waitOrSteer { tool.execute(args, ctx) } ?: failCode(SKIPPED_FOR_NEW_MESSAGE)
            } catch (e: com.shlok.ezer.core.device.access.AppAccessDenied) {
                throw e
            } catch (e: ArgError) {
                invalid(e)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail("operation_failed", Feedback.format("operation_failed", "tool" to tool.name, "error" to (e.message ?: e::class.simpleName)))
            } finally {
                ctx.reportsEffect = false
                mcpConnector = ctx.mcpConnector
                ctx.mcpConnector = outerMcpConnector
            }
        }
        val waited = ctx.pacedWaitMs
        ctx.pacedWaitMs = outerWait + waited
        val idled = ctx.idleScrolls
        ctx.idleScrolls = outerIdle + idled
        val ok = result.content["ok"] == JsonPrimitive(true)
        if (tool.logged) evidenceLog.logAction(stepLabel(), tool.name, tool.logTarget(args.o, result, ctx), tool.logTyped(args.o, result)?.let(secrets::hide), result, tool.wideTarget)
        val seen = remember(result.observations + tool.observations(args.o, result, evidenceLog), tool.capability)
        if (tool.verb == Verb.TypeText && ok && result.content["secret"] == JsonPrimitive(false)) args.o.argStr("text")?.let(evidenceLog::noteTyped)
        val record = if (idled == 0 && mcpConnector == null) result.record else JsonObject(buildMap {
            putAll(result.record)
            if (idled > 0) put("idleScrolls", JsonPrimitive(idled))
            mcpConnector?.let { put("mcpConnector", JsonPrimitive(it)) }
        })
        return result.with(observations = seen, place = placeAfter(tool.verb, result.content), waitMs = waited, record = record)
    }

    
    private fun remember(observations: List<Observation>, capability: String?): List<Observation> =
        observations.mapNotNull { o -> evidenceLog.observe(o.copy(source = o.source ?: capability ?: CORE_SOURCE, text = secrets.hide(o.text)))?.also { observer?.invoke(it) } }

    
    var observer: ((Observation) -> Unit)? = null

    
    fun observeMcpCalls(onStarted: (String) -> (() -> Unit)) {
        ctx.onMcpCallStarted = onStarted
    }

    
    private fun unknown(name: String, args: JsonObject) = ToolExecution(buildJsonObject {
        put("ok", false); put("error", "unknown_tool"); put("tool", name)
        val now = legacy.replacements(name, args).filter { registry[it] != null }
        val instead = legacy.retiredAs(name)
        put("message", if (instead != null) Feedback.format("unknown_tool_retired", "name" to name, "instead" to instead)
            else if (now.isNotEmpty()) Feedback.format("unknown_tool_renamed", "name" to name, "tools" to now.joinToString(" or "))
            else Feedback.format("unknown_tool", "name" to name, "tools" to (registry.listedNames().joinToString())))
        put("recoverable", true)
    })

    
    fun ledgerMark(): Int = evidenceLog.ledger.lastId

    fun readSince(mark: Int): Boolean = evidenceLog.ledger.readSince(mark)

    
    internal fun declared(name: String): AgentTool? = registry.declared(name)

    
    fun declaredRisk(name: String): Risk? = registry.declared(name)?.risk
    
    fun approvalRisk(name: String, args: JsonObject = JsonObject(emptyMap())): com.shlok.ezer.core.action.Risk? =
        registry.declared(name)?.approvalRisk(args)

    fun label(name: String): String? = registry.declared(name)?.label

    fun askFirst(name: String, args: JsonObject): com.shlok.ezer.core.safety.gate.ConfirmationRequest? = registry.declared(name)?.askFirst(args)

    
    
    fun noteUserScreen(screen: com.shlok.ezer.core.engine.screen.user.UserScreen) {
        if (screen.blocked || screen.lines.isEmpty()) return
        screen.lines.forEach { outside?.read(it.text) }
        evidenceLog.observe(Observation(ObsKind.Read, screen.lines.joinToString("\n") { it.text }, source = CORE_SOURCE,
            place = screen.packageName?.let(com.shlok.ezer.core.screen.observation.Place::app),
            trust = com.shlok.ezer.core.screen.observation.Trust.Untrusted))
    }

    
    fun taskEnded() = capabilities.forEach { it.onTaskEnd(ctx) }

    fun noteUserAnswer(prompt: String, answer: String) {
        evidenceLog.observe(Observation(ObsKind.UserSaid, "Asked the user \"${prompt.take(200)}\", the user answered: $answer", source = CORE_SOURCE))
        capabilities.forEach { it.onUserAnswered(ctx) }
    }

    
    suspend fun evidence(withImage: Boolean = false, fresh: Boolean = true): Evidence {
        val e = evidenceLog
        val look = if (fresh) capabilities.firstOrNull { it.id == surface }?.freshLook(ctx, withImage) else null
        return Evidence(look?.observations.orEmpty().map { it.copy(text = secrets.hide(it.text)) }, look?.image, e.ledger.copy(), e.actionLog.toList(), look?.protected == true, ctx.appOpened,
            e.takeovers.toList(), userFacts = e.userFacts.toList())
    }

    
    var captureTargets: Boolean
        get() = surfaces.captureTargets
        set(v) { surfaces.captureTargets = v }

    
    fun portRecord(tool: String, args: JsonObject): JsonObject = surfaces.portRecord(registry.declared(tool), args)

    
    suspend fun settle(timeoutMs: Long) = surfaces.settle(timeoutMs)

    
    suspend fun visibleText(): List<String> = surfaces.visibleText().map(secrets::hide)

    
    suspend fun waitUntil(until: Until, clock: () -> Long, interrupted: () -> Boolean): UntilOutcome = surfaces.waitUntil(until, clock, interrupted)

    
    fun outwardStart(site: String) {
        capabilities.firstOrNull { it.id == surface }?.onOutwardStart(ctx, site)
    }

    
    fun outwardEnd(site: String, done: Boolean) {
        capabilities.firstOrNull { it.id == surface }?.onOutwardEnd(ctx, site, done)
    }

    
    internal suspend fun beforeWrite(tool: String, outward: Boolean): Paced {
        suspend fun prepare() = capabilities.firstOrNull { it.id == surface }?.beforeWrite(ctx, verb(tool), outward) ?: Paced.NONE
        return manualControl?.automatic(observer = manualObserver) { prepare() } ?: prepare()
    }

    
    internal fun afterWrite(tool: String, result: JsonObject) {
        capabilities.firstOrNull { it.id == surface }?.afterWrite(ctx, verb(tool), result)
    }

    
    fun noteTakeover(reason: String, back: HandBack) {
        val effect = when (back.outcome) {
            HandBackOutcome.complete -> if (back.userFinished) "The user says they finished it themselves (unverified)" else "The user handed back control (unverified)"
            HandBackOutcome.skipped -> "Takeover was skipped"
            HandBackOutcome.timeout -> "Takeover timed out with no one responding"
            HandBackOutcome.aborted -> "The task was cancelled"
        }
        evidenceLog.noteTakeover("${stepLabel()} ${ctx.tools.nameOf(Verb.HandToUser)}($reason) $effect")
        if (back.outcome == HandBackOutcome.complete) capabilities.forEach { it.onUserAnswered(ctx) }
    }

    
    private fun stepLabel() = if (ctx.currentStep > 0) "step ${ctx.currentStep}" else "replay"

    
    fun modelImage(img: ByteArray, screenshotId: Int?): Part = ModelImage.part(img, imageOps, screenshotId)

    
    suspend fun imageNow(): Pair<ByteArray, Int>? = surfaces.imageNow()

    

    
    suspend fun lookNow(): Glance? = surfaces.viewNow()?.let { v -> Glance(secrets.hide(v.content) as JsonObject, v.image, v.imageId, remember(v.observations, surface)) }

    
    fun linkAllowed(action: String?, uri: String?, pkg: String?): Boolean =
        LinkPolicy.check(action, uri, pkg) == null && (action != null || ctx.linkListed(uri, pkg))

    
    fun allowLinks(links: List<Link>) {
        links.forEach { ctx.allowedLinks += it.uri to it.packageName }
    }

    
    fun allowLinks(e: KnowledgeEntry) {
        allowLinks(e.links)
        e.packages.forEach { p -> e.webDomains.forEach { d -> ctx.linkSites += p to d } }
    }

    
    val savedChanges: List<Change> get() = ctx.savedChanges

    private companion object {
        
        const val MORE_TOOLS = "moreTools"

        /** Only these put the real code or password in the place of its stand-in: into a field, a message or the card the user reads. */
        val WRITES_SECRETS = setOf(Verb.TypeText, Verb.PhoneRun, Verb.SmsSend, Verb.RequestConfirmation)
    }

    
    internal fun keepsRecallImages(): Boolean = shots.recalls.any { it.png != null }
}
