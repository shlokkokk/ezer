package com.shlok.ezer.core.cap.appactions

import com.shlok.ezer.core.action.ActionRisk
import com.shlok.ezer.core.action.AskWords
import com.shlok.ezer.core.action.Risk as ApprovalRisk
import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.CapabilityKey
import com.shlok.ezer.core.capability.CapabilityStatus
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.device.access.AppAccessPolicy
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.prompt.Feedback
import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.screen.observation.Untrusted
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.engine.tool.ArgError
import com.shlok.ezer.core.tool.*
import kotlinx.serialization.json.*

const val APP_ACTIONS = "app_actions"

/** The way to the phone's own list of app actions. Only there on phones that have one. */
interface AppActionsPort {
    /** The list when it is known and still right, without asking the phone. */
    val known: AppActionIndex?

    /** Asks the phone when needed. Null when it could not answer now. */
    suspend fun index(): AppActionIndex?

    suspend fun run(action: AppAction, parameters: JsonObject): AppActionAnswer

    /** The next [index] asks the phone again. */
    fun forget()
}

internal class AppActionsCapability(val port: AppActionsPort, val access: AppAccessPolicy) : Capability {
    override val id = APP_ACTIONS
    override val folds = true
    override fun status() = CapabilityStatus.Available
    override fun tools(): List<AgentTool> = AppActionsGroup.tools
    override fun sections(env: PromptEnv): List<String> =
        if (env.isOpen(id) && tools().any { it.name in env.offered }) listOf(env.gate(Prompts.capability(APP_ACTIONS))) else emptyList()
    override fun onTaskStart(ctx: ToolContext) { ctx[KEY] = this }

    private val refused = mutableMapOf<Pair<String, String>, Int>()
    private val unsure = mutableSetOf<Pair<String, String>>()

    fun mayHaveHappened(a: AppAction) = (a.app to a.id) in unsure
    fun givenUp(a: AppAction) = (refused[a.app to a.id] ?: 0) >= TRIES

    fun note(a: AppAction, answer: AppActionAnswer) {
        val key = a.app to a.id
        when (answer) {
            is AppActionAnswer.Done -> refused.remove(key)
            is AppActionAnswer.NotDone -> refused.merge(key, 1, Int::plus)
            is AppActionAnswer.Unsure -> if (a.kind == AppActionKind.Reads) refused.merge(key, 1, Int::plus) else unsure += key
        }
    }

    companion object {
        val KEY = CapabilityKey<AppActionsCapability>(APP_ACTIONS)
        /** Every try of a change is a question to the owner, so guessing ends soon. */
        const val TRIES = 3
    }
}

internal object AppActionsGroup {
    val tools: List<AgentTool> = listOf(AppActionsFind, AppActionRun)
}

private interface AppActionTool : AgentTool {
    override val capability get() = APP_ACTIONS
    override val offScreen get() = true
    override fun available(ctx: ToolContext) = ctx[AppActionsCapability.KEY] != null
}

internal object AppActionsFind : AppActionTool {
    override val verb = Verb.AppActionsFind
    override val label = "Look for app actions"
    override val risk = Risk.Read
    override val entry = Entry.Opens
    override val def = ToolDef("phone_actions_find", Prompts.tool("phone_actions_find"), mapOf(
        "app" to str("Package name or a part of it. Leave out to see which apps offer actions."),
        "query" to str("Words to match in the action's name or description."),
    ), emptyList())

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val app = a.str("app", max = 200)?.trim()?.lowercase()
        val words = a.str("query", max = 200)?.lowercase()?.split(Regex("\\W+"))?.filter { it.isNotEmpty() }.orEmpty()
        val own = ctx[AppActionsCapability.KEY]!!
        val access = own.access.current()
        if (!access.available) access.denial(app)?.let { throw it }
        val all = own.port.index()?.without(access::isBlocked) ?: return fail("app_actions_unavailable", Feedback["app_actions.unavailable"])
        val found = all.actions.filter { x ->
            (app == null || app in x.app.lowercase()) && words.all { it in x.name.lowercase() || it in x.description.lowercase() }
        }
        if (found.isEmpty()) return ToolExecution(buildJsonObject {
            put("ok", true); put("actions", buildJsonArray { }); put("hint", Feedback["app_actions.none"])
        })
        val detailed = app != null || words.isNotEmpty()
        val text = if (detailed) details(found) else found.groupBy { it.app }.entries.joinToString("\n") { (pkg, l) -> "$pkg: ${l.joinToString { it.name }}" }
        return ToolExecution(buildJsonObject {
            put("ok", true); put("count", found.size)
            put("actions", Untrusted.wrapWithin(text, MAX_CHARS))
            val hints = listOfNotNull(
                Feedback["app_actions.narrow"].takeIf { !detailed || text.length > MAX_CHARS - Untrusted.OVERHEAD },
                Feedback["app_actions.undescribed"].takeIf { detailed && found.any { it.parameters == null } },
            )
            if (hints.isNotEmpty()) put("hint", hints.joinToString(" "))
        })
    }

    private fun details(found: List<AppAction>): String = found.sortedBy { it.app }.joinToString("\n\n") { x ->
        buildString {
            append("app: ").append(x.app).append("\naction: ").append(x.id).append("\ndoes: ").append(DOES.getValue(x.kind))
            if (x.description.isNotEmpty()) append("\nabout: ").append(x.description)
            append("\nparameters: ").append(when {
                x.parameters == null -> "not described"
                x.parameters.isEmpty() -> "none"
                else -> x.parameters.joinToString { "${it.name}${if (it.required) "" else "?"}: ${it.type}" }
            })
        }
    }

    private const val MAX_CHARS = 20_000
    private val DOES = mapOf(
        AppActionKind.Reads to "reads", AppActionKind.Shows to "shows", AppActionKind.Changes to "changes",
        AppActionKind.Final to "changes for good", AppActionKind.Person to "reaches a person or costs money, use the app's screen",
    )
}

internal object AppActionRun : AppActionTool {
    override val verb = Verb.AppActionRun
    override val label = "Run an app action"
    override val risk = Risk.Write
    override val logged = true
    override val wideTarget = true
    override val def = ToolDef("phone_action_run", Prompts.tool("phone_action_run"), mapOf(
        "app" to str("Package name from phone_actions_find."),
        "action" to str("The full action id from phone_actions_find."),
        "parameters" to buildJsonObject {
            put("type", "object"); put("description", "The action's parameters by name. Leave out when it has none."); put("additionalProperties", true)
        },
    ), listOf("app", "action"))

    private fun kind(args: JsonObject) = AppActionKind.of(args.argStr("action").orEmpty())

    override fun approvalRisk(args: JsonObject): ApprovalRisk = when (kind(args)) {
        // An action that reaches a person never runs, see [execute]. A question first would be answered for nothing.
        AppActionKind.Reads, AppActionKind.Person -> ApprovalRisk(ActionRisk.Read)
        AppActionKind.Shows, AppActionKind.Changes -> ApprovalRisk(ActionRisk.Change)
        AppActionKind.Final -> ApprovalRisk(ActionRisk.Irreversible)
    }

    override fun askFirst(args: JsonObject): ConfirmationRequest? = when (kind(args)) {
        AppActionKind.Reads, AppActionKind.Shows, AppActionKind.Person -> null
        AppActionKind.Changes -> ask(IrrevAction.other, args)
        AppActionKind.Final -> ask(IrrevAction.delete.takeIf { AppActionKind.nameOf(args.argStr("action").orEmpty()).startsWith("delete") } ?: IrrevAction.other, args)
    }

    private fun ask(action: IrrevAction, args: JsonObject): ConfirmationRequest {
        val shown = buildJsonObject {
            put("app", args.argStr("app").orEmpty())
            put("action", AppActionKind.nameOf(args.argStr("action").orEmpty()))
            (args["parameters"] as? JsonObject)?.forEach { (k, v) -> put("· $k", v) }
        }
        return ConfirmationRequest(action, "", AskWords.lines(label, shown), null, "ezer:$APP_ACTIONS")
    }

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val app = a.str("app", max = 300)!!.trim()
        val id = a.str("action", max = 1_000)!!.trim()
        val parameters = when (val p = a.o["parameters"]) {
            null, is JsonNull -> JsonObject(emptyMap())
            is JsonObject -> p
            else -> throw ArgError("parameters", "must be an object")
        }
        if (parameters.toString().length > PARAMETERS_MAX) throw ArgError("parameters", "must be at most $PARAMETERS_MAX characters")
        val own = ctx[AppActionsCapability.KEY]!!
        own.access.current().denial(app)?.let { throw it }
        val index = own.port.index() ?: return fail("app_actions_unavailable", Feedback["app_actions.unavailable"])
        val action = index.find(app, id) ?: return fail("unknown_action", Feedback["app_actions.unknown"])
        // The owner was asked by the id alone. When the public name of the action says something stricter, that question was too mild.
        if (action.kind == AppActionKind.Person || action.kind > AppActionKind.of(id)) return fail("use_app_screen", Feedback["app_actions.use_screen"])
        if (own.mayHaveHappened(action)) return fail("may_have_happened", Feedback["app_actions.unsure"])
        if (own.givenUp(action)) return fail("use_app_screen", Feedback["app_actions.given_up"])
        val answer = own.port.run(action, parameters)
        own.note(action, answer)
        return when (answer) {
            is AppActionAnswer.Done -> ToolExecution(buildJsonObject {
                put("ok", true)
                if (action.kind > AppActionKind.Shows) { put("changed", true); put("action", action.name) }
                put("result", Untrusted.wrapWithin(answer.text, RESULT_MAX))
            })
            is AppActionAnswer.NotDone -> {
                if (answer.gone) own.port.forget()
                failed("not_done", answer, Feedback["app_actions.not_done"])
            }
            is AppActionAnswer.Unsure ->
                if (action.kind == AppActionKind.Reads) failed("not_done", answer, Feedback["app_actions.not_done"])
                else failed("may_have_happened", answer, Feedback["app_actions.unsure"])
        }
    }

    private fun failed(error: String, answer: AppActionAnswer, hint: String) = ToolExecution(buildJsonObject {
        put("ok", false); put("error", error); put("message", Untrusted.wrapWithin(answer.text.takeWhole(ERROR_MAX), ERROR_MAX + 100)); put("hint", hint)
    })

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? =
        listOfNotNull(o.argStr("app"), o.argStr("action")?.let(AppActionKind::nameOf)).joinToString(" ")

    private const val PARAMETERS_MAX = 20_000
    private const val RESULT_MAX = 30_000
    private const val ERROR_MAX = 1_500
}
