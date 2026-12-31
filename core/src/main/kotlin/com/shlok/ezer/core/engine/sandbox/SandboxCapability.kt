package com.shlok.ezer.core.engine.sandbox

import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.CapabilityKey
import com.shlok.ezer.core.capability.CapabilityStatus
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.engine.knowledge.BundledScripts
import com.shlok.ezer.core.engine.knowledge.ScriptManifest
import com.shlok.ezer.core.engine.knowledge.ScriptState
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.safety.guard.OffScreenGuard
import com.shlok.ezer.core.sandbox.SandboxPort
import com.shlok.ezer.core.sandbox.SandboxStatus
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.ToolContext

/** Everything a task can do in the Linux sandbox. One for each task. */
internal class SandboxCapability(
    private val port: SandboxPort?, private val workspaceOf: () -> String, seesPictures: Boolean = false, news: SandboxNews = SandboxNews(), folderAccess: Boolean = false,
    private val budgetMs: Long = CommandLimits.BUDGET_MS, waitMs: Long = 120_000,
) : Capability {
    val session: SandboxSession? = port?.let { SandboxSession(it, workspaceOf, seesPictures, news, folderAccess, waitMs) }
    val commands: CommandRunner? = session?.let(::CommandRunner)
    val jobs: JobTools? = session?.let(::JobTools)
    val folders: FolderTexts? = session?.let(::FolderTexts)
    val sharing: FileSharing? = if (session != null && folders != null) FileSharing(session, folders) else null
    val pictures: PictureFiles? = port?.let { PictureFiles(it.files) }

    override val id: String get() = ID
    override val folds: Boolean get() = true

    override fun status(): CapabilityStatus = when (val status = port?.status()) {
        null -> CapabilityStatus.Unavailable("no sandbox")
        is SandboxStatus.Ready -> CapabilityStatus.Available
        is SandboxStatus.NotInstalled -> CapabilityStatus.Degraded("not installed")
        is SandboxStatus.Installing -> CapabilityStatus.Degraded(status.step)
        is SandboxStatus.Broken -> CapabilityStatus.Unavailable(status.reason)
        is SandboxStatus.Unsupported -> CapabilityStatus.Unavailable(status.reason)
    }

    override fun tools(): List<AgentTool> = SandboxTools.all

    /** A task that names a file of the workspace needs the tools from its first step. */
    override fun preload(task: String): Boolean = session?.supported == true && "/workspace/" in task

    override fun sections(env: PromptEnv): List<String> {
        if (!env.isOpen(id) || SandboxTools.all.none { it.name in env.offered }) return emptyList()
        val activePort = port?.takeIf { session?.supported == true }
        val text = Prompts.fill(env.gate(Prompts.capability(id)), mapOf("network" to if (activePort?.networkAllowed() == true) NETWORK_ON else NETWORK_OFF))
        val more = listOfNotNull(SHARED.takeIf { workspaceOf().startsWith(PROJECT) }, PREPARING.takeIf { activePort?.status() !is SandboxStatus.Ready })
        return listOf(text + more.joinToString("") { "\n- $it" })
    }

    override val scripts: BundledScripts = object : BundledScripts {
        override fun offered() = session?.supported == true
        override suspend fun ready(): Boolean {
            val p = port ?: return false
            if (p.status() !is SandboxStatus.Ready) return false
            p.prepare()
            return true
        }
        override fun scripts(skillDir: String) = port?.scriptManifest(skillDir).orEmpty().map { entry ->
            val (runnable, why) = ScriptManifest.effectiveRunnable(entry, port?.networkAllowed() == true)
            ScriptState(entry.file, runnable, why)
        }
    }

    override fun onTaskStart(ctx: ToolContext) { if (session != null) ctx[KEY] = this }
    override fun onTaskEnd(ctx: ToolContext) { session?.jobs?.stopAll() }
    override fun guard(): OffScreenGuard = CommandLimits(budgetMs)

    companion object {
        const val ID = "sandbox"
        val KEY = CapabilityKey<SandboxCapability>("engine_sandbox")
        private const val PROJECT = "p:"
        private const val SHARED = "This conversation belongs to a project: all conversations in the same project share /workspace, so files created or updated by other conversations in this project may already be present."
        private const val PREPARING =
            "The environment is still being set up in the background. The first tool call waits for it (up to about two minutes); if it is still not ready, the tool says so."
        private const val NETWORK_ON = "on. The user allowed the sandbox to use the network; anything you send out leaves the phone, so only fetch what the task needs."
        private const val NETWORK_OFF = "off. Commands cannot reach the internet (no pip/npm/apk installs, no downloads). If the task really needs the network, " +
            "tell the user they can turn on \"Allow scripts to go online\" in Ezer's settings."
    }
}
