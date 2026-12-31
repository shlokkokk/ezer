package com.shlok.ezer.core.engine.phone

import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.screen.uistate.APP_IN_USE_BY_OTHER_TASK
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.AppWait
import com.shlok.ezer.core.engine.screen.session.action
import com.shlok.ezer.core.engine.screen.session.screen
import com.shlok.ezer.core.engine.screen.session.session
import com.shlok.ezer.core.engine.tool.ArgError
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.Entry
import com.shlok.ezer.core.engine.tool.EvidenceLog
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.bool
import com.shlok.ezer.core.tool.failCode
import com.shlok.ezer.core.tool.int
import com.shlok.ezer.core.tool.ok
import com.shlok.ezer.core.tool.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal object ListApps : PhoneTool("phone_list_apps", Verb.ListApps, Risk.Read, "List installed apps") {
    override val entry get() = Entry.Alone

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val apps = ctx.screen.listApps()
        val copies = ctx.screen.appCopies().groupBy { it.packageName }
        val access = ctx.screen.appAccess.current()
        return ok {
            put("apps", JsonArray(apps.flatMap { (pkg, label) ->
                fun row(name: String, user: Int?) = buildJsonObject {
                    put("package", pkg); put("label", name)
                    user?.let { put("user", it) }
                    if (access.isBlocked(pkg)) put("blocked", true)
                    if (pkg in access.shareAllowed) put("screenShareAllowed", true)
                }
                listOf(row(label, null)) + copies[pkg].orEmpty().map { row(it.label(label), it.userId) }
            }))
        }
    }

    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog): List<Observation> {
        if (r.worked) for (app in r.content.list("apps")) if (!app.given("user")) log.appLabels[app.text("package").orEmpty()] = app.text("label").orEmpty()
        return emptyList()
    }
}

internal object LaunchApp : PhoneTool(
    "phone_launch_app", Verb.LaunchApp, Risk.Write, "Open app",
    linkedMapOf(
        "package" to str("Exact package name, e.g. com.example.app."), "cold" to bool("Restart the app first (default false)."),
        "user" to int("Only to open another copy of the app (a clone or work-profile copy): the user value of that copy's phone_list_apps entry. Leave out for the main app.", 0, MAX_USER),
        "wait" to int("Only when another task is using this app: seconds to wait for it to be free, then open it (at most 180). Leave out to get the in-use result at once.", 1, LaunchApp.MAX_WAIT_S),
    ),
    required = listOf("package"),
) {
    override val batchable get() = true
    override val routable get() = true
    override val entry get() = Entry.Opens
    override val showsScreenAfter get() = true
    override val logged get() = true

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val pkg = a.packageName()
        val user = a.int("user", 0, MAX_USER)
        val cold = a.bool("cold", false)
        val wait = a.int("wait", 1, MAX_WAIT_S)
        val screen = ctx.screen
        if (user != null && screen.appCopies().none { it.packageName == pkg && it.userId == user }) return failCode("copy_not_found")
        suspend fun open() = if (user == null) screen.openApp(pkg, cold) else screen.openAppCopy(pkg, user, cold)
        var result = open()
        if (wait != null && result is ActionResult.Failed && result.reason == APP_IN_USE_BY_OTHER_TASK) {
            when (screen.awaitAppFree(pkg, user, wait * 1_000L)) {
                AppWait.Free -> result = open()
                AppWait.WouldDeadlock -> return failCode(WAIT_WOULD_DEADLOCK)
                AppWait.TimedOut -> return failCode(WAIT_TIMED_OUT)
                AppWait.Unsupported -> {}
            }
        }
        ctx.refusedPay = null
        val done = ctx.action(result)
        if (result !is ActionResult.Ok) return done
        ctx.appOpened = true
        return ctx.skipSplashAd(pkg, result, done).unlessUnreadable(pkg, ctx)
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? = o.text("package")?.let { it + o.text("user")?.let { user -> " (user $user)" }.orEmpty() }

    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog): List<Observation> {
        if (!r.worked) return emptyList()
        val pkg = o.text("package") ?: return emptyList()
        return listOf(Observation(ObsKind.Fact, "$name opened $pkg${log.appLabels[pkg]?.let { " (app name \"$it\")" }.orEmpty()}${o.text("user")?.let { " (another copy, user $it)" }.orEmpty()}", source = PHONE))
    }

    const val WAIT_WOULD_DEADLOCK = "app_wait_would_deadlock"
    const val WAIT_TIMED_OUT = "app_wait_timed_out"
    const val MAX_WAIT_S = 180
}

private const val MAX_USER = 99_999

/** An app that is in front and shows nothing did open. Said at once, or the model opens it again and again. */
internal suspend fun ToolExecution.unlessUnreadable(pkg: String, ctx: ToolContext): ToolExecution {
    val seen = ctx.session.peek() ?: return this
    if (seen.unreadableApp != pkg || seen.elements.any { it.meaningful }) return this
    return with(content = JsonObject(content + ("readable" to JsonPrimitive(false)))).hinting(Feedback.format("unreadable_window", "app" to pkg))
}

/** Closes the ad an app opens with, and looks out for a late one while the task goes on. */
private suspend fun ToolContext.skipSplashAd(pkg: String, opened: ActionResult.Ok, done: ToolExecution): ToolExecution {
    val phone = phone ?: return done
    phone.stopSplashWatch()
    // Something else than the app is in front: a list of copies to choose from, or the user's own screen.
    if (opened.chooser != null || opened.opened != null) return done
    val tapped = SplashAdSkipper.run(screen, pkg).tapped
    phone.watchSplash(pkg)
    return if (tapped.isEmpty()) done else done.with(content = JsonObject(done.content + ("splashAdSkipped" to JsonPrimitive(tapped.size))))
}

internal object TakeUserApp : PhoneTool("phone_take_user_app", Verb.TakeUserApp, Risk.Write, "Take over the app on your screen") {
    override val entry get() = Entry.Opens
    override val showsScreenAfter get() = true
    override val logged get() = true
    override fun aimAt(o: JsonObject): String? = null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        ctx.refusedPay = null
        return ctx.action(ctx.screen.takeUserApp()).also { if (it.worked) ctx.appOpened = true }
    }
}

internal object PresentToUser : PhoneTool("phone_present_to_user", Verb.PresentToUser, Risk.Write, "Put the app back on your screen") {
    override val logged get() = true
    override fun aimAt(o: JsonObject): String? = null
    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution = ctx.action(ctx.screen.presentToUser())
}

internal object AppAfterTask : PhoneTool(
    "phone_app_after_task", Verb.AppAfterTask, Risk.Write, "Choose whether the app stays open afterwards",
    linkedMapOf(
        "package" to str("Exact package name of the app, e.g. com.example.app."),
        "action" to str("keep: leave it running in the background after the task (even if it is playing sound). close: close it when the task ends.", listOf("keep", "close")),
        "reason" to str("Why, in a few words (e.g. the user wants the music to keep playing; a one-time sign-in)."),
        "user" to int("Only for another copy of the app (a clone or work-profile copy): the user value of that copy's phone_list_apps entry. Leave out for the main app.", 0, MAX_USER),
    ),
    required = listOf("package", "action", "reason"),
) {
    override val logged get() = true
    override fun aimAt(o: JsonObject): String? = null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val pkg = a.packageName()
        val action = a.str("action")!!.takeIf { it == "keep" || it == "close" } ?: throw ArgError("action", "must be keep or close")
        val reason = a.str("reason", max = 200)!!
        val user = a.int("user", 0, MAX_USER)
        val marks = ctx.screen.afterTask ?: return failCode(AFTER_TASK_UNAVAILABLE)
        val before = marks.mark(pkg, user, action == "keep", reason)
        return ok {
            put("package", pkg)
            user?.let { put("user", it) }
            put("action", action)
            before?.takeIf { it.keep != (action == "keep") }?.let { put("replaces", if (it.keep) "keep" else "close") }
            put("hint", Feedback["after_task.$action"])
        }
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? = "${o.text("package")} ${o.text("action")}"

    const val AFTER_TASK_UNAVAILABLE = "after_task_unavailable"
}
