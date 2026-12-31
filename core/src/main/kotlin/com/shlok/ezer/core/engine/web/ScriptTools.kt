package com.shlok.ezer.core.engine.web

import com.shlok.ezer.core.engine.knowledge.SiteCommandFile
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.core.engine.screen.Untrusted
import com.shlok.ezer.core.engine.tool.ArgError
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.fail
import com.shlok.ezer.core.tool.failCode
import com.shlok.ezer.core.tool.int
import com.shlok.ezer.core.tool.obj
import com.shlok.ezer.core.tool.ok
import com.shlok.ezer.core.tool.str
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val MIN_TIMEOUT_MS = 1_000
private val READ_TIMEOUT = int("Time limit, $MIN_TIMEOUT_MS-$READ_SCRIPT_MAX_TIMEOUT_MS ms (default $READ_SCRIPT_DEFAULT_TIMEOUT_MS).", MIN_TIMEOUT_MS, READ_SCRIPT_MAX_TIMEOUT_MS)

private fun Args.readTimeout(): Long = (int("timeoutMs", MIN_TIMEOUT_MS, READ_SCRIPT_MAX_TIMEOUT_MS) ?: READ_SCRIPT_DEFAULT_TIMEOUT_MS).toLong()

private suspend fun readWith(what: String, authored: String?, port: WebPort, script: String, args: JsonObject?, timeoutMs: Long): ToolExecution = when (val r = port.evaluate(script, timeoutMs, args)) {
    is EvalJs.Failed -> fail(r.error, r.message)
    is EvalJs.Ok -> ok {
        put("result", Untrusted.wrap(r.json)); put("truncated", r.truncated)
        if (r.fresh) put("state", "new")
    }.let { it.with(observations = readFromPage(what, r.json, port, authored)) }
}

/** What a script brought, for the check at the end. [authored]: the script, whose own words prove nothing when they come back in its result. */
private suspend fun readFromPage(what: String, result: String, port: WebPort, authored: String?): List<Observation> {
    val url = try { port.tabs().firstOrNull { it.current }?.url } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    return fromPage(ObsKind.Read, "$what (${url ?: "current page"})\n$result", url?.let(Place::page), authored = authored)
}

internal object EvaluateJsTool : WebTool(
    "web_evaluate_js", Verb.EvaluateJs, Risk.Read, "Read page data",
    linkedMapOf(
        "script" to str("JavaScript, 1-$EVAL_SCRIPT_MAX_CHARS characters: one expression (e.g. `document.title`), or the body of an async function that returns the result."),
        "timeoutMs" to READ_TIMEOUT,
    ), listOf("script"), listOf("result_max" to EVAL_RESULT_MAX_CHARS, "default_seconds" to READ_SCRIPT_DEFAULT_TIMEOUT_MS / 1000),
) {
    override suspend fun work(a: Args, port: WebPort, ctx: ToolContext): ToolExecution {
        val script = a.str("script", max = EVAL_SCRIPT_MAX_CHARS)!!
        PageScriptProtocol.codeProblem(script)?.let { throw ArgError("script", it) }
        return readWith("Page data script result", script, port, script, null, a.readTimeout())
    }
}

/** Runs a read script that comes with what Ezer knows about the site. */
internal object SiteCommandTool : WebTool(
    "web_run_site_command", Verb.SiteCommand, Risk.Read, "Run site command",
    linkedMapOf(
        "name" to str("Command name, as listed for the current site."), "args" to obj("Arguments the command declares, name to value (omit when it takes none)."),
        "timeoutMs" to READ_TIMEOUT,
    ), listOf("name"), listOf("result_max" to EVAL_RESULT_MAX_CHARS),
) {
    override fun available(ctx: ToolContext) = super.available(ctx) && ctx.config.skills?.hasSiteCommands() == true

    override suspend fun work(a: Args, port: WebPort, ctx: ToolContext): ToolExecution {
        val name = a.str("name", max = 40)!!.trim()
        val given = a.obj("args")
        val timeout = a.readTimeout()
        val host = port.tabs().firstOrNull { it.current }?.url?.let(WebUrlPolicy::host) ?: return failCode("no_tab_open")
        val all = ctx.config.skills?.siteCommands(host).orEmpty()
        val command = all.firstOrNull { it.decl.name == name } ?: return fail("unknown_command", if (all.isEmpty()) "$host has no site commands. Read the page with web_evaluate_js or web_read_page."
            else "$host has no command '$name'. It has: ${all.joinToString { it.decl.name }}.")
        val args = given ?: JsonObject(emptyMap())
        SiteCommandFile.checkArgs(command.decl, args)?.let { throw ArgError("args", it) }
        return readWith("Site command result", given?.toString(), port, command.body, args, timeout)
    }
}

internal object PageScriptTool : WebTool(
    "web_script", Verb.Script, Risk.Write, null,
    linkedMapOf(
        "code" to buildJsonObject {
            put("type", "string"); put("minLength", 1); put("maxLength", SCRIPT_CODE_MAX_CHARS)
            put("description", "Body of an async function, e.g. `const s = await ezer.snapshot(); return s.elements.filter(e => e.role === 'link').map(e => e.name);`")
        },
        "timeoutMs" to buildJsonObject {
            put("type", "integer"); put("minimum", MIN_TIMEOUT_MS); put("maximum", SCRIPT_MAX_TIMEOUT_MS)
            put("description", "Time limit for the whole script, $MIN_TIMEOUT_MS-$SCRIPT_MAX_TIMEOUT_MS ms (default $SCRIPT_DEFAULT_TIMEOUT_MS).")
        },
    ), listOf("code"), listOf("max_actions" to SCRIPT_MAX_ACTIONS, "max_reads" to SCRIPT_MAX_READS, "max_seconds" to SCRIPT_MAX_TIMEOUT_MS / 1000),
) {
    override val composite get() = true

    override suspend fun work(a: Args, port: WebPort, ctx: ToolContext): ToolExecution {
        val code = a.str("code", max = SCRIPT_CODE_MAX_CHARS)!!
        PageScriptProtocol.codeProblem(code)?.let { throw ArgError("code", it) }
        val timeout = (a.int("timeoutMs", MIN_TIMEOUT_MS, SCRIPT_MAX_TIMEOUT_MS) ?: SCRIPT_DEFAULT_TIMEOUT_MS).toLong()
        val calls = ScriptCalls(ctx.callId, ctx.sub, ctx.tools)
        val run = try {
            port.runScript(code, timeout, calls)
        } catch (e: ScriptAbort) {
            ScriptRun.Failed(e.error, e.message.orEmpty())
        } catch (_: DevtoolsUnavailable) {
            ScriptRun.Failed(DEVTOOLS_UNAVAILABLE, "Page scripts need the page's DevTools connection, which is not available here.")
        }
        val content = calls.content(run)
        val result = content.text("result")?.takeIf { it != "null" } ?: return ToolExecution(content)
        val framed = Untrusted.wrapWithin(result, EVAL_RESULT_MAX_CHARS)
        val cut = content.flag("truncated") || unwrapped(framed).length < result.length
        return ToolExecution(JsonObject(content + mapOf("result" to JsonPrimitive(framed), "truncated" to JsonPrimitive(cut))))
            .with(observations = readFromPage("Page script result", result, port, code))
    }
}
