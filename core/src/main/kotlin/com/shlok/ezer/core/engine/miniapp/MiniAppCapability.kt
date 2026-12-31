package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.CapabilityKey
import com.shlok.ezer.core.capability.CapabilityStatus
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.miniapp.IndexApp
import com.shlok.ezer.core.miniapp.MiniAppPort
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.ToolContext

const val MINIAPP = "miniapp"

/** Capability exposing the five mini app agent tools and tracking signals and destructive-save confirmations. */
internal class MiniAppCapability(
    val port: MiniAppPort,
    val spec: RunSpec,
    private val mentioned: (String) -> Boolean = { false },
) : Capability {
    private val signalBuf = LinkedHashMap<String, MutableSet<String>>()
    private val known = LinkedHashMap<String, Pair<String, Boolean>>()
    private var lossState = LossState.None

    private enum class LossState { None, Refused, Agreed }

    override val id: String = MINIAPP
    override val folds: Boolean = true

    override fun status(): CapabilityStatus = CapabilityStatus.Available

    override fun tools(): List<AgentTool> = MiniAppGroup.tools

    override fun sections(env: PromptEnv): List<String> =
        if (env.isOpen(id) && tools().any { it.name in env.offered }) listOf(env.gate(Prompts.capability(MINIAPP))) else emptyList()

    override fun preload(task: String): Boolean {
        if (spec.miniappScope != null) return true
        // Damaged app data must not keep a task from starting. The tools report it when they are used.
        return runCatching { port.boundTo(spec.threadId) != null || port.list().also(::remember).any { it.name.isNotBlank() && mentioned(it.name) } }
            .getOrDefault(false)
    }

    override fun onTaskStart(ctx: ToolContext) {
        ctx[KEY] = this
    }

    override fun onTaskEnd(ctx: ToolContext) {
        val snapshot = synchronized(this) {
            val copy = signalBuf.mapValues { it.value.toSet() }
            signalBuf.clear()
            copy
        }
        // What nobody watched says nothing about how well the app serves the user.
        if (spec.provenance.origin !in USER_PRESENT) return
        snapshot.forEach { (app, signals) -> runCatching { port.signals(app, signals) } }
    }

    @Synchronized
    fun note(appId: String, signal: String) {
        signalBuf.getOrPut(appId) { LinkedHashSet() }.add(signal)
    }

    @Synchronized
    fun lossRefused() {
        lossState = LossState.Refused
    }

    @Synchronized
    fun lossAgreed(): Boolean = lossState == LossState.Agreed

    @Synchronized
    fun lossSaved() {
        lossState = LossState.None
    }

    val writer: String
        get() = spec.miniappFeed?.takeIf { spec.miniappScope != null }?.let { "feed:$it" } ?: "ezer:${spec.id.value}"

    override fun userWords(text: String): String =
        if (spec.miniappScope != null) Feeds.ownGoal(text) else text

    override fun onUserAnswered(ctx: ToolContext) {
        synchronized(this) {
            if (lossState == LossState.Refused) lossState = LossState.Agreed
        }
    }

    @Synchronized
    fun remember(apps: List<IndexApp>) {
        apps.forEach { a ->
            known[a.id] = a.name to a.foreign
        }
    }

    @Synchronized
    fun nameOf(id: String): String = known[id]?.first ?: run {
        remember(port.list())
        known[id]?.first ?: id
    }

    @Synchronized
    fun foreign(id: String): Boolean = known[id]?.second ?: run {
        remember(port.list())
        known[id]?.second ?: true
    }

    @Synchronized
    fun named(id: String, name: String, foreign: Boolean) {
        known[id] = name to foreign
    }

    internal companion object {
        val KEY = CapabilityKey<MiniAppCapability>(MINIAPP)
        val USER_PRESENT = setOf(RunOrigin.Ui, RunOrigin.Channel, RunOrigin.Mcp)
    }
}
