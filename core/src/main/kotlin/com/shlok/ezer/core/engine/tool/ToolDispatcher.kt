package com.shlok.ezer.core.engine.tool

import com.shlok.ezer.core.tool.ActionPass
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
import com.shlok.ezer.core.agent.count
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.engine.run.ManualControl
import com.shlok.ezer.core.engine.safety.verify.Evidence
import com.shlok.ezer.core.engine.screen.user.UserScreen
import com.shlok.ezer.core.engine.screen.visual.Shots
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.person.Given
import com.shlok.ezer.core.person.OutsideGuard
import com.shlok.ezer.core.person.Person
import com.shlok.ezer.core.person.PersonGuard
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.GateTarget
import com.shlok.ezer.core.safety.gate.SecretText
import com.shlok.ezer.core.safety.guard.OffScreenGuard
import com.shlok.ezer.core.screen.observation.CORE_SOURCE
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.core.screen.observation.Trust
import com.shlok.ezer.core.engine.screen.sight.ModelImage
import com.shlok.ezer.core.screen.vision.VisionService
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.EvidenceLog
import com.shlok.ezer.core.tool.HandBack
import com.shlok.ezer.core.tool.HandBackOutcome
import com.shlok.ezer.core.tool.Recipient
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.SubActions
import com.shlok.ezer.core.tool.ToolConfig
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.ToolIndex
import com.shlok.ezer.core.tool.Until
import com.shlok.ezer.core.tool.UntilOutcome
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.parseArgs
import com.shlok.ezer.core.tool.readOnly
import com.shlok.ezer.core.tool.writesScreen
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonObject
import com.shlok.ezer.core.action.Risk as StepRisk

/**
 * The tools of one task and everything a task knows because of them: what may be called now, which screen is in use, what was read and done,
 * and which codes stay hidden. Tools that change something are only run by the entry for actions.
 */
class ToolDispatcher internal constructor(
    private val capabilities: List<Capability>, tools: List<AgentTool>, private val sections: List<PromptSections>, config: ToolConfig,
    surfaceLayer: (ToolContext) -> SurfaceLayer, former: FormerNames.Table = OLD_TOOL_NAMES,
) {
    private val evidenceLog = EvidenceLog()
    private val shots = Shots()
    internal val ctx: ToolContext
    private val surfaces: SurfaceLayer
    private val book: ToolBook
    private val hands: Hands
    private val runner: ToolRunner

    /** Names that tools had before, for saved texts and for a model that remembers them. */
    val legacy: FormerNames

    /** Hears of everything new the task has seen. */
    var observer: ((Observation) -> Unit)? = null

    init {
        val usable = ToolBook.usable(tools)
        ctx = ToolContext(config, evidenceLog, ToolIndex(usable), capabilities.firstNotNullOfOrNull { it.scripts }, shots)
        surfaces = surfaceLayer(ctx)
        capabilities.forEach { it.onTaskStart(ctx) }
        val folding = capabilities.filter { it.folds }
        book = ToolBook(usable, ctx, folding.map { it.id }, folding.filter { it.family != null }.mapTo(mutableSetOf()) { it.id },
            capabilities.filter { it.dynamicAvailability }.mapTo(mutableSetOf()) { it.id })
        hands = Hands(book)
        legacy = FormerNames(ctx.tools.names, former)
        runner = ToolRunner(book, legacy, surfaces, ctx, hands) { observer?.invoke(it) }
    }

    private val inUse: Capability? get() = capabilities.firstOrNull { it.id == surface }

    // The list of tools

    val index: ToolIndex get() = ctx.tools
    val expanded: Set<String> get() = book.expanded
    val used: Set<String> get() = book.used

    fun expand(group: String): Boolean = book.open(group)

    /** Opens what [task] will need, and what the turn before had open, so that the first answer can already use it. */
    fun preload(task: String, previous: Collection<String>): List<String> {
        val words = PageValues.plain(task)
        return capabilities.filter { it.folds && (it.id in previous || it.preload(words)) }.map { it.id }.filter(book::open)
    }

    fun offeredNow(screenExtra: List<ToolSpec> = emptyList(), all: Boolean = false): List<ToolSpec> = book.offered(screenExtra, all)
    fun definitions(): List<ToolSpec> = book.definitions()
    fun batchable(): List<String> = book.batchable()
    internal fun declared(name: String): AgentTool? = book.declared(name)

    fun promptSections(specs: List<ToolSpec>, all: Boolean = false): List<String> {
        val offered = specs.mapTo(mutableSetOf()) { it.name }
        val open = if (all) null else capabilities.filter { !it.folds || it.id in expanded }.mapTo(mutableSetOf()) { it.id }
        val screens = capabilities.filter { c -> c.family != null && offered.any { ctx.tools[it]?.capability == c.id } }
        val env = PromptEnv(offered, inlineScreen, screens.size, open, screens.count { open == null || it.id in open })
        return sections.flatMap { it.sections(env) }
    }

    // What a tool is like

    fun verb(name: String?): Verb? = ctx.tools.verb(name)
    fun writesScreen(name: String): Boolean = declared(name)?.writesScreen == true
    fun offScreen(name: String): Boolean = declared(name)?.offScreen == true
    fun composite(name: String): Boolean = declared(name)?.composite == true

    /** It keeps its own time, because it waits for the user or runs other steps. */
    fun boundedInside(name: String): Boolean = declared(name)?.boundedInside == true
    fun surfaceOf(name: String): String? = surfaces.surfaceOf(declared(name))
    fun declaredRisk(name: String): Risk? = declared(name)?.risk
    fun gateTarget(name: String): GateTarget? = declared(name)?.let { t -> t.gateTarget.takeIf { t.risk == Risk.External } }
    fun approvalRisk(name: String, args: JsonObject = JsonObject(emptyMap())): StepRisk? = declared(name)?.approvalRisk(args)
    fun askFirst(name: String, args: JsonObject): ConfirmationRequest? = declared(name)?.askFirst(args)
    fun recipient(name: String, args: JsonObject): Recipient? = declared(name)?.recipient(args)
    fun label(name: String): String? = declared(name)?.label

    /** The words the model gave the user for this step. */
    fun callReason(name: String, args: JsonObject): String? =
        if (declared(name)?.def?.ownReason == true) null else args.textAt("reason")?.trim()?.ifEmpty { null }

    // What the task was given

    val vision: VisionService? get() = ctx.config.vision
    val seesImages: Boolean get() = ctx.config.visionEnabled
    val inlineScreen: Boolean get() = ctx.config.inlineScreen
    val utterances: UserUtterances? get() = ctx.config.utterances
    val secrets: SecretText get() = ctx.config.secrets
    internal val skillCatalog: GuideCatalog? get() = ctx.config.skills
    internal val sendsAllowed: Boolean get() = ctx.config.runSpec?.sendsAllowed == true
    val savedChanges: List<Change> get() = ctx.savedChanges

    fun scriptsOffered(): Boolean = ctx.scripts?.offered() == true
    fun userWords(text: String): String = capabilities.fold(text) { words, c -> c.userWords(words) }
    fun offScreenGuard(): OffScreenGuard? = capabilities.firstNotNullOfOrNull { it.guard() }

    // Who a step may write to

    private val planned = ctx.config.runSpec?.people.orEmpty()
    internal val persons: PersonGuard? = ctx.config.people?.let { known ->
        PersonGuard(known, { utterances?.all.orEmpty() }, { utterances?.before.orEmpty() }, planned) { ctx.ask }
    }
    internal val outside: OutsideGuard? = outsideGuard()

    init {
        ctx.persons = persons
    }

    /** Only where the words of the user are known: without them everything would look strange. */
    private fun outsideGuard(): OutsideGuard? {
        val said = utterances ?: return null
        val known = ctx.config.people ?: return null
        var contacts: List<Person>? = null
        val given = Given(
            words = { said.all + said.before + planned.map { it.name } }, people = { contacts ?: (known.contacts() + planned).also { contacts = it } },
            remembered = ::remembered, secret = secrets::holds,
        )
        return OutsideGuard(given, known) { ctx.ask }
    }

    /** What the user had Ezer remember. A guess Ezer made by itself is not among it: it can come from a page. */
    private fun remembered(): List<String> {
        val kept = ctx.config.memory?.items?.value.orEmpty().filter { it.status == MemoryStatus.active && it.source.type != MemoryContext.INFERRED }
        return kept.map { it.content } + ctx.config.profile?.snapshot().orEmpty().map { it.text }
    }

    // Links

    fun linkAllowed(action: String?, uri: String?, pkg: String?): Boolean =
        LinkRules.check(action, uri, pkg) == null && (action != null || ctx.linkListed(uri, pkg))

    fun allowLinks(links: List<Link>) = links.forEach { ctx.allowedLinks += it.uri to it.packageName }

    fun allowLinks(guide: KnowledgeEntry) {
        allowLinks(guide.links)
        for (app in guide.packages) guide.webDomains.forEach { ctx.linkSites += app to it }
    }

    // Making a step

    /** Set while the user can take the screen into their own hands. */
    var manualControl: ManualControl? by hands::control

    /** Makes a step. Only the entry for actions has a [pass]. */
    suspend fun execute(call: Part.ToolCall, @Suppress("UNUSED_PARAMETER") pass: ActionPass, step: Int? = null, sub: SubActions? = null): ToolExecution = runner.run(call, step, sub)

    suspend fun executeRead(call: Part.ToolCall, step: Int? = null): ToolExecution {
        val tool = declared(call.name)
        return if (tool == null || tool.readOnly && tool.readOnly(parseArgs(call.argsJson))) runner.run(call, step, null)
            else failed("not_a_read", Feedback.format("not_a_read", "tool" to call.name), recoverable = false)
    }

    internal suspend fun <T> withScreenControl(name: String, successful: (T) -> Boolean, block: suspend () -> T): T = hands.off(name, successful, block)
    internal fun filled(verb: Verb?, args: JsonObject): JsonObject = runner.filled(verb, args)

    fun aim(name: String, args: JsonObject) = surfaces.enter(declared(name)?.aimAt(args))
    fun release(succeeded: Boolean) = surfaces.leave(succeeded)
    fun misaimed(name: String, args: JsonObject): ToolExecution? = declared(name)?.let { surfaces.misaimed(it, args, ctx.tools) }

    /** Around a step that sends something. [done] is false when it did not go out for certain. */
    fun outwardStart(site: String) { inUse?.onOutwardStart(ctx, site) }
    fun outwardEnd(site: String, done: Boolean) { inUse?.onOutwardEnd(ctx, site, done) }

    /** The pause a person would make before touching this screen. */
    internal suspend fun beforeWrite(tool: String, outward: Boolean): Paced = hands.plain { inUse?.beforeWrite(ctx, verb(tool), outward) ?: Paced.NONE }
    internal fun afterWrite(tool: String, result: JsonObject) { inUse?.afterWrite(ctx, verb(tool), result) }

    fun observeMcpCalls(onStarted: (String) -> (() -> Unit)) { ctx.onMcpCallStarted = onStarted }
    fun taskEnded() = capabilities.forEach { it.onTaskEnd(ctx) }

    // The screen in use

    val surface: String get() = surfaces.current
    var captureTargets: Boolean by surfaces::captureTargets

    suspend fun placeMode(): String? = surfaces.mode()
    fun setVisibleObservations(readIds: Set<String>) = surfaces.setVisible(readIds)
    fun portRecord(tool: String, args: JsonObject): JsonObject = surfaces.portRecord(declared(tool), args)
    suspend fun settle(timeoutMs: Long) = surfaces.settle(timeoutMs)
    suspend fun visibleText(): List<String> = surfaces.visibleText().map(secrets::hide)
    suspend fun waitUntil(until: Until, clock: () -> Long, interrupted: () -> Boolean): UntilOutcome = surfaces.waitUntil(until, clock, interrupted)
    suspend fun imageNow(): Pair<ByteArray, Int>? = surfaces.imageNow()

    suspend fun lookNow(): Glance? = surfaces.viewNow()?.let { look ->
        Glance(secrets.hide(look.content) as JsonObject, look.image, look.imageId, runner.remember(look.observations, surface))
    }

    fun modelImage(img: ByteArray, screenshotId: Int?): Part = ModelImage.part(img, ctx.config.imageOps, screenshotId)
    internal fun keepsRecallImages(): Boolean = shots.recalls.any { it.png != null }

    // What the task has seen and done

    fun ledgerMark(): Int = evidenceLog.ledger.lastId
    fun readSince(mark: Int): Boolean = evidenceLog.ledger.readSince(mark)

    /** What the user has on their own screen. Its words are nobody's orders. */
    fun noteUserScreen(screen: UserScreen) {
        if (screen.blocked || screen.lines.isEmpty()) return
        val lines = screen.lines.map { it.text }
        lines.forEach { outside?.read(it) }
        evidenceLog.observe(Observation(ObsKind.Read, lines.joinToString("\n"), source = CORE_SOURCE, place = screen.packageName?.let(Place::app), trust = Trust.Untrusted))
    }

    fun noteUserAnswer(prompt: String, answer: String) {
        evidenceLog.observe(Observation(ObsKind.UserSaid, "Asked the user \"${prompt.takeWhole(ASKED_CHARS)}\", the user answered: $answer", source = CORE_SOURCE))
        capabilities.forEach { it.onUserAnswered(ctx) }
    }

    fun noteTakeover(reason: String, back: HandBack) {
        evidenceLog.noteTakeover("${runner.label()} ${ctx.tools.nameOf(Verb.HandToUser)}($reason) " + when (back.outcome) {
            HandBackOutcome.complete -> if (back.userFinished) "The user says they finished it themselves (unverified)" else "The user handed back control (unverified)"
            HandBackOutcome.skipped -> "Takeover was skipped"
            HandBackOutcome.timeout -> "Takeover timed out with no one responding"
            HandBackOutcome.aborted -> "The task was cancelled"
        })
        if (back.outcome == HandBackOutcome.complete) capabilities.forEach { it.onUserAnswered(ctx) }
    }

    /** All that speaks for or against an answer. [fresh]: with another look at the screen, for an answer that is about what is there now. */
    suspend fun evidence(withImage: Boolean = false, fresh: Boolean = true): Evidence {
        val look = if (fresh) inUse?.freshLook(ctx, withImage) else null
        val log = evidenceLog
        return Evidence(
            look?.observations.orEmpty().map { it.copy(text = secrets.hide(it.text)) }, look?.image, log.ledger.copy(), log.actionLog.toList(),
            look?.protected == true, ctx.appOpened, log.takeovers.toList(), userFacts = log.userFacts.toList(),
        )
    }

    private companion object {
        const val ASKED_CHARS = 200
    }
}
