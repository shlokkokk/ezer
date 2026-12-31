package com.shlok.ezer.miniapp

import android.content.Context
import com.shlok.ezer.cap.sandbox.AndroidSandbox
import com.shlok.ezer.cap.sandbox.SandboxDirs
import com.shlok.ezer.cap.sandbox.SandboxState
import com.shlok.ezer.contracts.WorkspaceKey
import com.shlok.ezer.core.sandbox.SandboxStatus
import com.shlok.ezer.core.miniapp.MiniAppHost
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.engine.workspace.WorkspacePaths as SandboxPaths
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.modelFor
import com.shlok.ezer.settings.readTimeoutMsFor
import com.shlok.ezer.task.TaskService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class AndroidMiniAppHost(context: Context) : MiniAppHost {
    private val app = context.applicationContext

    override fun scriptsAvailable(): Boolean = SandboxState.get(app).status.value !is SandboxStatus.Unsupported

    override suspend fun askEzer(appId: String, goal: String): String {
        val conversation = MiniApps.get(app).conversationFor(appId) ?: error("no mini app $appId")
        TaskService.startFromPage(app, goal, conversation)
        return "started"
    }

    override suspend fun ai(appId: String, prompt: String): String {
        val reply = model().complete(
            Prompts.role("miniapp_ai"),
            listOf(Message(Role.User, listOf(Part.Text(prompt)), Author.Ezer)),
            emptyList(),
        )
        return reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }.trim()
    }

    
    override fun aiQuietMs(appId: String): Long {
        val providers = ProviderStore.get(app)
        val read = if (providers.modelFor(ModelRole.Light) != null) providers.readTimeoutMsFor(ModelRole.Light)
            else providers.readTimeoutMsFor(ModelRole.Main)
        return (read ?: return MiniAppHost.DEFAULT_AI_QUIET_MS) + MiniAppHost.AI_QUIET_MARGIN_MS
    }

    
    override suspend fun script(appId: String, file: File, input: String): String {
        val sandbox = AndroidSandbox(app, SandboxState.get(app))
        val status = sandbox.awaitReady(READY_WAIT_MS)
        if (status !is SandboxStatus.Ready) error("the sandbox is not ready ($status)")
        val pkg = generateSequence(file.parentFile) { it.parentFile }.firstOrNull { File(it, APP_JSON).isFile }
            ?: error("${file.name} is not inside a mini app version")
        val script = file.relativeTo(pkg).invariantSeparatorsPath
        val workspace = WORKSPACE_PREFIX + appId
        val dirs = SandboxDirs(app)
        sandbox.tree.shared {
            withContext(Dispatchers.IO) {
                val ws = dirs.workspace(WorkspaceKey.Conversation(workspace)).apply { mkdirs() }
                runCatching { dirs.gate.deleteTree(ws, SCRIPTS) }
                val copies = pkg.resolve(SCRIPTS).walkTopDown().filter { it.isFile }.map { it.relativeTo(pkg).invariantSeparatorsPath }.toSet() + script
                copies.forEach { rel -> dirs.gate.replace(ws, rel, pkg.resolve(rel).readBytes()) }
                dirs.gate.replace(ws, INPUT, input.toByteArray(Charsets.UTF_8))
            }
        }
        val root = SandboxPaths.WORKSPACE
        val r = sandbox.run(workspace, listOf("python3", "$root/$script", "$root/$INPUT"), null, SCRIPT_TIMEOUT_MS) {}
        if (r.timedOut) error("the script ran longer than ${SCRIPT_TIMEOUT_MS / 1000} s")
        if (r.exitCode != 0) error("the script exited with code ${r.exitCode}: ${r.output.trim().takeLast(ERROR_TAIL)}")
        return r.output
    }

    private fun model(): ChatModel {
        val providers = ProviderStore.get(app)
        return providers.modelFor(ModelRole.Light) ?: providers.modelFor(ModelRole.Main) ?: error("no model is set up")
    }

    private companion object {
        const val APP_JSON = "app.json"
        const val SCRIPTS = "scripts"
        const val INPUT = ".ezer/miniapp-input.json"
        const val WORKSPACE_PREFIX = "miniapp-"

        
        const val SCRIPT_TIMEOUT_MS = 60_000L

        
        const val READY_WAIT_MS = 120_000L

        
        const val ERROR_TAIL = 500
    }
}
