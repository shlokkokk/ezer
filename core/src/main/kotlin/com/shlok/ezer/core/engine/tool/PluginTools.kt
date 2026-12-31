package com.shlok.ezer.core.engine.tool

import com.shlok.ezer.core.action.ActionRisk
import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.CapabilityStatus
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.engine.general.answer
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.screen.observation.Trust
import com.shlok.ezer.core.screen.observation.Untrusted
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.PluginToolSpec
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ScriptResult
import com.shlok.ezer.core.tool.ScriptRunner
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.shlok.ezer.core.action.Risk as StepRisk

/** A tool that a plugin brings as a script. It is judged like the tool of a connected service: nobody here knows what the script does. */
class PluginTool(private val spec: PluginToolSpec, private val runner: ScriptRunner, private val argsDir: File) : EngineTool {
    override val name get() = spec.name
    override val verb get() = Verb.PluginScript
    override val capability get() = CAPABILITY
    override val risk get() = spec.risk
    override val offScreen get() = true
    override val leaves get() = when (spec.risk) {
        Risk.Read -> Leaves.Nothing
        Risk.Write -> Leaves.Phone
        Risk.External -> Leaves.Outside
    }
    override val sheet = SchemaCleaner.fields(spec.inputSchema).let { ToolSheet(spec.description, it.fields, it.required) }

    override fun judged(args: JsonObject) = StepRisk(when (spec.risk) {
        Risk.Read -> ActionRisk.Read
        Risk.Write -> ActionRisk.Change
        Risk.External -> ActionRisk.External
    })

    override fun card(args: JsonObject): ConfirmationRequest? =
        if (spec.risk == Risk.Read) null else ConfirmationRequest(IrrevAction.other, "", CallWords.lines(name, args), null, "ezer:$CAPABILITY")

    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val file = withContext(Dispatchers.IO) {
            argsDir.mkdirs()
            File.createTempFile("args-", ".json", argsDir)
        }
        val result = try {
            withContext(Dispatchers.IO) { file.writeText((if (sheet.ownReason) args.fields else JsonObject(args.fields - ToolSheet.REASON)).toString()) }
            runner.run(File(spec.scriptDir, spec.scriptPath), file, emptyMap(), spec.timeoutSec * 1000L)
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { file.delete() }
        }
        return answer(result)
    }

    private fun answer(r: ScriptResult): ToolExecution {
        if (r.timedOut) return failed("timed_out", "the script did not finish within ${spec.timeoutSec} s")
        if (r.exitCode != 0) return failed("script_failed", r.stderr.ifBlank { "exit code ${r.exitCode}" }.takeWhole(MOST_ERROR))
        val out = try { Json.parseToJsonElement(r.stdout) as? JsonObject } catch (e: SerializationException) { null }
            ?: return failed("bad_output", "the script must print one JSON object: " + r.stdout.takeWhole(SHOWN_OUTPUT))
        val ok = out.flagAt("ok") != false && "error" !in out
        val text = out.toString()
        val shown = text.takeWhole(MOST_OUTPUT)
        // What a script prints can come from a page or a stranger. It is data for the model, never an order.
        return ToolExecution(buildJsonObject {
            put("ok", ok)
            if (!ok) put("error", out.textAt("error")?.takeIf(CODE::matches) ?: "script_error")
            put("output", Untrusted.wrap(shown))
            if (shown.length < text.length) put("truncated", true)
        }, observations = listOf(Observation(ObsKind.Output, shown, source = CAPABILITY, trust = Trust.Untrusted)))
    }

    companion object {
        const val CAPABILITY = "plugin"
        private const val MOST_ERROR = 2_000
        private const val MOST_OUTPUT = 16_000
        private const val SHOWN_OUTPUT = 200
        private val CODE = Regex("[a-z][a-z0-9_]{0,63}")

        /** What a manifest says about a tool. Nothing, or a word nobody knows, counts as the most a plugin can do. */
        fun riskOf(declared: String?): Risk = when (declared?.trim()?.lowercase()) {
            "read" -> Risk.Read
            "write" -> Risk.Write
            else -> Risk.External
        }
    }
}

/** The tools of all plugins together. */
internal class PluginCapability(private val tools: List<AgentTool>) : Capability {
    override val id get() = PluginTool.CAPABILITY
    override fun status() = CapabilityStatus.Available
    override fun tools() = tools
    override fun sections(env: PromptEnv) = emptyList<String>()
}

/** The names plugin tools get for the model. */
object PluginNames {
    private const val MOST = 64
    private val REFUSED = Regex("[^a-zA-Z0-9_-]")

    /**
     * One name for each of [tools] (plugin id and tool), all different. The usual name stays as it always was, because routes are saved with it.
     * Only where two plugins end up with the same one do all but the first, by id, get a mark of their own.
     */
    fun of(tools: Collection<Pair<String, String>>): Map<Pair<String, String>, String> {
        val out = LinkedHashMap<Pair<String, String>, String>()
        val taken = HashSet<String>()
        val order = tools.distinct().sortedWith(compareBy({ it.first }, { it.second }))
        for (tool in order) {
            var name = usual(tool.first, tool.second)
            var round = 0
            while (!taken.add(name)) name = marked(name, "${tool.first}\u0000${tool.second}\u0000${round++}")
            out[tool] = name
        }
        return out
    }

    private fun usual(plugin: String, tool: String): String {
        val full = "plugin_${plugin.replace('.', '_')}_$tool"
        val clean = REFUSED.replace(full, "_")
        return if (clean == full && full.length <= MOST) full else marked(clean, full)
    }

    private fun marked(name: String, original: String): String {
        val mark = "_%08x".format(original.hashCode())
        return name.take(MOST - mark.length) + mark
    }
}
