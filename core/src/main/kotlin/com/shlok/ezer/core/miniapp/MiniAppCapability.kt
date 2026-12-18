package com.shlok.ezer.core.miniapp

import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.CapabilityKey
import com.shlok.ezer.core.capability.CapabilityStatus
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.ToolContext

const val MINIAPP = "miniapp"

internal class MiniAppCapability(
    val port: MiniAppPort,
    val spec: RunSpec,
    private val mentioned: (String) -> Boolean,
) : Capability {
    private val signals = LinkedHashMap<String, MutableSet<String>>()

    
    @Synchronized fun note(id: String, signal: String) {
        signals.getOrPut(id) { linkedSetOf() } += signal
    }

    @Synchronized private fun drain(): Map<String, Set<String>> = signals.mapValues { it.value.toSet() }.also { signals.clear() }

    private var lossRefused = false
    private var answeredSinceRefusal = false

    
    @Synchronized fun lossRefused() {
        lossRefused = true
        answeredSinceRefusal = false
    }

    
    @Synchronized fun lossAgreed(): Boolean = lossRefused && answeredSinceRefusal

    
    @Synchronized fun lossSaved() {
        lossRefused = false
        answeredSinceRefusal = false
    }

    
    val writer: String get() = spec.miniappFeed?.takeIf { spec.miniappScope != null }?.let { "feed:$it" } ?: "ezer:${spec.id.value}"

    
    override fun userWords(text: String): String = if (spec.miniappScope != null) Feeds.ownGoal(text) else text

    
    override fun onUserAnswered(ctx: ToolContext) {
        synchronized(this) { if (lossRefused) answeredSinceRefusal = true }
    }

    private val known = HashMap<String, IndexApp>()

    
    @Synchronized fun remember(apps: List<IndexApp>) {
        apps.forEach { known[it.id] = it }
    }

    
    @Synchronized private fun known(id: String): IndexApp? = known[id] ?: run {
        remember(port.list())
        known[id]
    }

    
    fun nameOf(id: String): String = known(id)?.name ?: id

    
    fun foreign(id: String): Boolean = known(id)?.foreign ?: true

    
    @Synchronized fun named(id: String, name: String, foreign: Boolean) {
        known[id] = known[id]?.copy(name = name, foreign = foreign) ?: IndexApp(id, name, "", emptyMap(), 0, 0, foreign)
    }

    override val id = MINIAPP
    override val folds = true

    override fun status(): CapabilityStatus = CapabilityStatus.Available

    override fun tools(): List<AgentTool> = MiniAppGroup.tools

    override fun sections(env: PromptEnv): List<String> =
        if (env.isOpen(id) && tools().any { it.name in env.offered }) listOf(env.gate(Prompts.capability(MINIAPP))) else emptyList()

    
    override fun preload(task: String): Boolean =
        spec.miniappScope != null || runCatching { port.boundTo(spec.threadId) != null || port.list().also(::remember).any { mentioned(it.name) } }.getOrDefault(false)

    override fun onTaskStart(ctx: ToolContext) {
        ctx[KEY] = this
    }

    
    override fun onTaskEnd(ctx: ToolContext) {
        val found = drain()
        if (spec.provenance.origin !in USER_PRESENT) return
        found.forEach { (app, s) -> runCatching { port.signals(app, s) } }
    }

    companion object {
        val KEY = CapabilityKey<MiniAppCapability>(MINIAPP)

        
        val USER_PRESENT = setOf(RunOrigin.Ui, RunOrigin.Channel, RunOrigin.Mcp)
    }
}
