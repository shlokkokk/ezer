package com.shlok.ezer.core.engine.agent.model

import com.shlok.ezer.core.engine.model.TokenEstimate
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.GroupStrategy
import com.shlok.ezer.core.model.MemberKey
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelGroup
import com.shlok.ezer.core.model.ModelNeed
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.PromptCaching
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.StreamingChatModel
import com.shlok.ezer.core.model.ToolSpec
import kotlin.random.Random
import kotlinx.coroutines.CancellationException

data class PoolMember(
    val key: MemberKey, val model: ChatModel, val priority: Int = 0, val weight: Int = 1, val costRank: Int? = null, val providerName: String = "",
) {
    val label: String get() = listOf(providerName, key.model).filter(String::isNotEmpty).joinToString(" · ")
}

/** One model or a group of them, from which each request takes the one that suits it. */
interface ModelPool {
    val members: List<PoolMember>

    /** Null for a single model. */
    val groupName: String?
    val capabilities: Capabilities

    /** In the order to try. Empty when none can do it now. */
    fun ordered(need: ModelNeed): List<PoolMember>
    fun noteResult(member: PoolMember, latencyMs: Long?, error: Throwable?)
    fun owns(model: ChatModel): Boolean = members.any { it.model === model }
}

class SingleMemberPool(override val members: List<PoolMember>) : ModelPool {
    constructor(model: ChatModel) : this(listOf(PoolMember(MemberKey("", model.name), model)))

    override val groupName: String? get() = null
    override val capabilities: Capabilities get() = members.first().model.capabilities
    override fun ordered(need: ModelNeed): List<PoolMember> = members
    override fun noteResult(member: PoolMember, latencyMs: Long?, error: Throwable?) = Unit
}

fun ChatModel.asPool(): ModelPool = this as? ModelPool ?: SingleMemberPool(this)

/** What a request asks of a model. */
internal fun needOf(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelNeed {
    val images = messages.sumOf { m -> m.parts.count { it is Part.Image } }
    val around = TokenEstimate.of(system) + tools.sumOf { TokenEstimate.of(it.name + it.description + it.parametersJsonSchema) }
    return ModelNeed(toolCalls = tools.isNotEmpty(), vision = images > 0, images = images, estimatedTokens = TokenEstimate.of(messages) + around)
}

/** A group that the user made. Outside of a task it can be asked like one model. */
class GroupPool(
    private val group: ModelGroup,
    override val members: List<PoolMember>,
    private val health: ModelHealthRegistry,
    private val stickyTable: StickyTable,
    stickyKey: String?,
    private val weightedWeights: MutableMap<MemberKey, Int> = HashMap(),
    private val random: Random = Random.Default,
    private val now: () -> Long = System::currentTimeMillis,
) : ModelPool, StreamingChatModel {
    override val groupName: String get() = group.name.ifBlank { group.id }
    override val name: String get() = groupName

    /** What the group can be relied on for: what all of them can, where any of them may get the request. */
    override val capabilities: Capabilities = members.map { it.model.capabilities }.let { all ->
        Capabilities(
            toolCalls = all.isNotEmpty() && all.all { it.toolCalls },
            groundingVerified = all.isNotEmpty() && all.all { it.groundingVerified },
            vision = members.minByOrNull { it.priority }?.model?.capabilities?.vision == true,
            reasoning = all.any { it.reasoning },
            promptCaching = all.firstOrNull()?.promptCaching ?: PromptCaching.Implicit,
            contextTokens = all.minOfOrNull { it.contextTokens } ?: 0,
            maxOutputTokens = all.mapNotNull { it.maxOutputTokens }.minOrNull(),
            maxImages = all.maxOfOrNull { it.maxImages } ?: 0,
            compactionTriggerTokens = null,
        )
    }

    private val conversation = stickyKey?.takeIf { group.sticky }
    private val byPriority = compareBy<PoolMember> { it.priority }.thenBy { members.indexOf(it) }

    override fun ordered(need: ModelNeed): List<PoolMember> {
        val able = members.filter { can(it, need) }
        if (able.isEmpty()) return emptyList()
        // The estimate of the length is rough: a model it does not fit is only left out while there is another.
        val fits = able.filter { need.estimatedTokens <= it.model.capabilities.contextTokens }.ifEmpty { able }
        val last = conversation?.let(stickyTable::get)?.let { key -> able.find { it.key == key } }
        val first = last ?: when (group.strategy) {
            GroupStrategy.Failover -> fits.minWith(byPriority)
            GroupStrategy.CostFirst -> fits.minWith(compareBy({ it.costRank ?: Int.MAX_VALUE }, { it.priority }))
            GroupStrategy.LeastLatency -> fastest(fits)
            GroupStrategy.Weighted -> nextByWeight(fits)
        }
        return listOf(first) + (if (last != null) able else fits).filter { it !== first }.sortedWith(byPriority)
    }

    private fun can(m: PoolMember, need: ModelNeed): Boolean = m.model.capabilities.let {
        (it.toolCalls || !need.toolCalls) && (it.vision || !need.vision) && need.images <= maxOf(it.maxImages, 0) && health.available(m.key)
    }

    /** Now and then one that is hardly known, or it would never get a chance. */
    private fun fastest(of: List<PoolMember>): PoolMember {
        val unknown = of.filter { health.snapshot(it.key).latencySamples < KNOWN_AFTER }
        return if (unknown.isNotEmpty() && random.nextDouble() < TRY_UNKNOWN) unknown.random(random) else of.minBy { health.snapshot(it.key).score() }
    }

    /** Everyone gains their weight, the one with the most goes first and pays for all: so the turns are spread evenly. */
    private fun nextByWeight(of: List<PoolMember>): PoolMember = synchronized(weightedWeights) {
        fun weight(m: PoolMember) = m.weight.coerceAtLeast(1)
        of.forEach { weightedWeights.merge(it.key, weight(it), Int::plus) }
        val first = of.maxBy { weightedWeights.getValue(it.key) }
        weightedWeights.merge(first.key, -of.sumOf(::weight), Int::plus)
        first
    }

    override fun noteResult(member: PoolMember, latencyMs: Long?, error: Throwable?) {
        if (error == null) health.noteSuccess(member.key, latencyMs ?: 0) else health.noteFailure(member.key, error)
        val key = conversation ?: return
        if (error == null) stickyTable.put(key, member.key) else if (FailoverPolicy.canFailover(error)) stickyTable.remove(key)
    }

    override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply = send(system, messages, tools, null)
    override suspend fun completeStreaming(system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit): ModelReply =
        send(system, messages, tools, onText)

    private suspend fun send(system: String, messages: List<Message>, tools: List<ToolSpec>, onText: ((String) -> Unit)?): ModelReply {
        val need = needOf(system, messages, tools)
        val view = stripForeignPrivate(messages)
        var failed: Exception? = null
        for (member in ordered(need)) {
            val start = now()
            try {
                return member.model.ask(system, view, tools, onText).also { noteResult(member, now() - start, null) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                noteResult(member, now() - start, e)
                onText?.invoke("")
                failed = e
                if (!FailoverPolicy.canFailover(e)) break
            }
        }
        throw failed ?: ModelError.GroupUnavailable(groupName, whyNone(need))
    }

    private fun whyNone(need: ModelNeed): String = when {
        members.isEmpty() -> "the group has no members"
        need.toolCalls && members.none { it.model.capabilities.toolCalls } -> "no member supports tool calls"
        need.vision && members.none { it.model.capabilities.vision } -> "no member supports vision"
        members.none { health.available(it.key) } -> "all members are cooling down"
        else -> "member context windows are too small"
    }

    private companion object {
        const val KNOWN_AFTER = 3
        const val TRY_UNKNOWN = 0.1
    }
}

/** Thoughts and marks belong to the model that made them. Another one would refuse them. */
internal fun stripForeignPrivate(messages: List<Message>): List<Message> = messages.map { m ->
    val own = m.role == Role.Assistant && m.parts.any { it is Part.Thinking || (it as? Part.ToolCall)?.opaque != null }
    if (!own) m else m.copy(parts = m.parts.filter { it !is Part.Thinking }.map { if (it is Part.ToolCall) it.copy(opaque = null) else it })
}
