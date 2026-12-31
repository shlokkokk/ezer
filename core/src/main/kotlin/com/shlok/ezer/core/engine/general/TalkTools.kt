package com.shlok.ezer.core.engine.general

import com.shlok.ezer.core.engine.tool.ArgProblem
import com.shlok.ezer.core.engine.tool.Leaves
import com.shlok.ezer.core.engine.tool.RunningCall
import com.shlok.ezer.core.engine.tool.ToolArgs
import com.shlok.ezer.core.engine.tool.ToolSheet
import com.shlok.ezer.core.engine.tool.failed
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.tool.Outcome
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What a task has in front of it. */
interface ScreenChoice {
    /** The kinds of screen of this task, like `phone` and `web`. With only one there is nothing to choose. */
    val kinds: List<String>

    /** The one the last screen tool worked on. */
    val current: String?

    /** The app or site in front on [kind], or on the one used last. Null when nobody can say. */
    suspend fun inFront(kind: String?): String?
}

private fun ScreenChoice.field(): Array<Pair<String, JsonObject>> =
    if (kinds.size < 2) emptyArray() else arrayOf("surface" to textField("Which screen this is about. Default: the screen your latest screen tool acted on.", kinds))

private fun ToolArgs.checkScreen(screens: ScreenChoice): String? = if (screens.kinds.size > 1) choice("surface", screens.kinds) else null

private const val FIELD = 200

internal class AskUserTool : GeneralTool("ask_user", Verb.AskUser, Risk.Read, Leaves.Task, "Ask you a question") {
    override val sheet = sheet(
        "prompt" to textField("The question to show the user."),
        "options" to textsField("Optional 2-8 answer choices.", 2, 8), required = listOf("prompt"),
    )

    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val question = args.text("prompt", max = 1000)!!.trim()
        val options = args.texts("options", 2..8, FIELD)?.distinct()
        if (options != null && options.size < 2) throw ArgProblem("options", "must have at least 2 different choices")
        return ToolExecution(buildJsonObject { put("ok", true); put("asked", true) }, outcome = Outcome.Input(question, options))
    }
}

/** The purchase the model wanted to ask about last, although a payment is not asked about. The hand-over for it shows the same words. */
internal open class WantedPayment {
    @Volatile protected open var last: ConfirmationRequest? = null
    fun remember(request: ConfirmationRequest) { last = request }

    /** Only once: the next purchase is another one. */
    fun take(): ConfirmationRequest? = last.also { last = null }
}

internal class RequestConfirmationTool(private val screens: ScreenChoice, private val wanted: WantedPayment, private val appOf: (String) -> String) :
    GeneralTool("request_confirmation", Verb.RequestConfirmation, Risk.Read, Leaves.Task, "Ask for your approval") {
    override val sheet = sheet(
        "action" to textField("Kind of action that pays the money (order for placing an order or checking out).", KINDS),
        "target" to textField("Who or where the money goes (shop, seller, service), as shown on screen. At most 200 characters."),
        "content" to textField("What is bought: item, spec, quantity. At most 200 characters."),
        "amount" to textField("Amount and currency the user will pay, as shown on screen."),
        "app" to textField("Where the action happens, as on screen now: ${if ("web" in screens.kinds) "on the phone screen, the exact package name of the app; on the web screen, the site host shown as currentSite (e.g. shop.example.com)." else "the exact package name of the app."}"),
        *screens.field(), required = listOf("action", "target", "content", "amount", "app"),
    )

    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val surface = args.checkScreen(screens)
        val action = IrrevAction.valueOf(if (args.text("action")?.trim() == IrrevAction.pay.name) IrrevAction.pay.name else args.choice("action", KINDS)!!)
        val request = ConfirmationRequest(action, args.text("target")!!.short(FIELD), args.text("content")!!.short(FIELD),
            args.text("amount")!!.short(FIELD), args.text("app")!!.trim())
        if (action == IrrevAction.pay) {
            wanted.remember(request)
            return failed("payment_requires_takeover", Feedback["payment_takeover"])
        }
        // An approval here lets one paying step through, so it is not given away for a step that costs nothing.
        if (request.amount!!.none(Char::isDigit)) throw ArgProblem("amount", "required: the total the user will pay, as shown on screen. " +
            "An action that pays no money (a free booking or sign-up, a cancellation, a refund) needs no approval: do it directly")
        val site = (surface ?: screens.current) == "web"
        // The name under which the approval is looked for when the step comes.
        val app = appOf(request.app)
        if (!PACKAGE.matches(app) && !(site && SITE.matches(app)))
            throw ArgProblem("app", if (site) "must be an Android package name or a site host" else "must be an Android package name")
        return ToolExecution(buildJsonObject { put("ok", true); put("asked", true) }, outcome = Outcome.Confirm(request.copy(app = app), screens.inFront(surface)))
    }

    private companion object {
        val KINDS = IrrevAction.entries.filter { it != IrrevAction.pay }.map { it.name }
        val PACKAGE = Regex("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+")
        val SITE = Regex("[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?)+")
    }
}

internal class HandToUserTool(private val screens: ScreenChoice, private val wanted: WantedPayment) :
    GeneralTool("hand_to_user", Verb.HandToUser, Risk.Write, Leaves.Task, "Ask you to take over") {
    override val withScreens get() = true
    override val sheet: ToolSheet = sheet(
        "reason" to textField("Why the user is needed.", REASONS),
        "message" to textField("Tell the user what to do and where the task stopped. For payment: the item, spec, quantity, the amount shown on screen and the address."),
        "item" to textField("For payment: the item, spec and quantity, as shown on screen."),
        "amount" to textField("For payment: the amount the user will pay, with currency, as shown on screen."),
        "address" to textField("For payment: the delivery address shown on screen, if any."),
        *screens.field(), required = listOf("reason", "message"),
    )

    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        args.checkScreen(screens)
        val reason = args.choice("reason", REASONS, FORMER)!!
        val known = if (reason == PAYMENT) wanted.take() else null
        fun words(name: String) = args.text(name)?.short(FIELD)
        return ToolExecution(buildJsonObject { put("ok", true); put("handedOver", true) }, outcome = Outcome.Takeover(
            reason, args.text("message", max = 1000)!!, words("item") ?: known?.content, words("amount") ?: known?.amount, words("address")))
    }

    private companion object {
        const val PAYMENT = "payment"
        val REASONS = listOf("captcha", "login", "access_blocked", PAYMENT, "decision", "other")

        /** Words of older guides. */
        val FORMER = mapOf("password_required" to "login", "2fa" to "login", "manual_review" to "other", "risk_control" to "access_blocked")
    }
}

internal class HandleObstacleTool(private val screens: ScreenChoice) :
    GeneralTool("handle_obstacle", Verb.HandleObstacle, Risk.Read, Leaves.Task, "Hit an obstacle") {
    override val withScreens get() = true
    override val sheet = sheet(
        "kind" to textField("What is in the way: popup = a promotion, guide or update dialog that can be closed; login = a sign-in wall; captcha = a human-verification puzzle; " +
            "access_blocked = the app or site is limiting access (too many requests, unusual activity, or a verification that keeps coming back); " +
            "payment = paying, entering a password or an identity check.", KINDS),
        "reason" to textField("What on the screen shows it."),
        *screens.field(), required = listOf("kind"),
    )

    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        args.checkScreen(screens)
        args.text("reason", max = 300)
        val kind = args.choice("kind", KINDS)!!
        return answer { put("kind", kind); put("hint", Feedback["barrier.$kind"]) }
    }

    private companion object { val KINDS = listOf("popup", "login", "captcha", "access_blocked", "payment") }
}

internal class EndNotDoneTool : GeneralTool("end_not_done", Verb.EndNotDone, Risk.Read, Leaves.Task, "Explain why it didn’t work") {
    override val sheet = sheet(
        "message" to textField("The concrete blocker, what was and was not completed, and the screen's current state."),
        "subtype" to textField("Failure kind (default $USUAL).", KINDS),
        "recoverable" to flagField("Whether a retry could still succeed (default false)."), required = listOf("message"),
    )

    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val end = Outcome.Failure(args.text("message", max = 8000)!!, args.choice("subtype", KINDS) ?: USUAL, args.flag("recoverable") ?: false)
        return ToolExecution(buildJsonObject {
            put("ok", false); put("reported", true); put("subtype", end.subtype); put("recoverable", end.recoverable); put("counts_as_failure", false)
        }, outcome = end)
    }

    private companion object {
        const val USUAL = "interaction_failed"
        val KINDS = listOf("blocked", "login_incomplete", "captcha_incomplete", "route_failed", "device_unavailable", USUAL)
    }
}
