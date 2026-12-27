package com.shlok.ezer.core.engine.screen.session

import com.shlok.ezer.core.capability.CapabilityKey
import com.shlok.ezer.core.engine.screen.Resolved
import com.shlok.ezer.core.engine.screen.sight.LocateRegistry
import com.shlok.ezer.core.engine.screen.sight.Locator
import com.shlok.ezer.core.prompt.Feedback
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.OpenedElsewhere
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.Surface
import com.shlok.ezer.core.screen.uistate.SurfaceFocus
import com.shlok.ezer.core.tool.FAILURE_MESSAGES
import com.shlok.ezer.core.tool.HINT_NOT_SETTLED
import com.shlok.ezer.core.tool.HINT_TAP_UNCHANGED
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolDispatcher
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.fail
import com.shlok.ezer.core.tool.refExpired
import com.shlok.ezer.core.tool.switchHint
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The screens of a task in the context its tools run in. */
internal val INTERFACES = CapabilityKey<Interfaces>("interfaces")

internal val ToolContext.interfaces: Interfaces get() = this[INTERFACES] ?: error("interfaces not attached")
internal val ToolDispatcher.interfaces: Interfaces get() = ctx.interfaces
internal val ToolContext.sessions: Map<String, ScreenSession> get() = this[INTERFACES]?.sessions.orEmpty()
internal val ToolContext.focus: SurfaceFocus get() = interfaces.focus
internal val ToolContext.session: ScreenSession get() = interfaces.session
internal val ToolContext.screen: ScreenPort get() = session.screen
internal val ToolContext.surface: Surface get() = session.surface
internal val ToolContext.lastSnapshot: ScreenSnapshot? get() = session.lastSnapshot
internal val ToolContext.located: LocateRegistry get() = session.located
internal val ToolContext.locatedInfo: MutableMap<String, Located> get() = session.locatedInfo
internal var ToolContext.described: Boolean
    get() = session.described
    set(v) { session.described = v }
internal val ToolContext.locator: Locator? get() = session.locator
internal fun ToolContext.clearLocated() = session.clearLocated()

/** The result of an action, as the model gets it. */
internal fun ToolContext.action(r: ActionResult, reportsEffect: Boolean = false): ToolExecution = when (r) {
    is ActionResult.Failed -> when {
        r.reason == "ref_expired" -> refExpired(Feedback["ref_expired"], "element_lost")
        else -> {
            val code = r.reason.takeIf(CODE::matches) ?: "action_failed"
            val message = FAILURE_MESSAGES[code] ?: Feedback.format("action_failed", "reason" to r.reason)
            fail(code, listOfNotNull(message, r.hint).joinToString(" "))
        }
    }
    is ActionResult.Ok -> {
        if (r.appSwitched != null && !r.switchedByTarget) refusedPay = null
        ToolExecution(done(r, reportsEffect), changed = r.changed)
    }
}

private fun done(r: ActionResult.Ok, reportsEffect: Boolean): JsonObject {
    val copyMissed = when {
        r.requestedUser == null || r.profileUser == null || r.requestedUser == r.profileUser -> null
        r.inProfile == OpenedElsewhere.MAIN_PROFILE -> Feedback["profile.main_not_requested"]
        else -> Feedback.format("profile.copy_not_requested", "user" to r.profileUser, "wanted" to r.requestedUser)
    }
    val hint = listOfNotNull(
        HINT_TAP_UNCHANGED.takeIf { r.changed == false && !reportsEffect && r.opened == null && r.hint == null },
        HINT_NOT_SETTLED.takeIf { r.settled == false },
        r.coveredBy?.let { Feedback.format("covered_by", "pkg" to it) },
        r.opened?.let(::openedHint),
        if (r.opened == null) r.appSwitched?.let { switchHint(it, r.switchedByTarget) } else null,
        if (r.opened == null) r.chooser?.let { Feedback.format("launch.chooser", "pkg" to it.packageName) } else null,
        copyMissed ?: if (r.requestedUser == null && r.inProfile == OpenedElsewhere.OTHER_PROFILE) Feedback["profile.other"] else null,
        r.hint,
    ).joinToString(" ")
    return buildJsonObject {
        put("ok", true)
        r.changed?.let { put("changed", it) }
        r.appSwitched?.let { put("app_switched", it) }
        if (r.appSwitched != null && r.switchedByTarget) put("opened_by_target", true)
        if (r.relocated) put("relocated", true)
        r.relocatedTo?.let { put("relocatedTo", it) }
        if (r.settled == false) put("settled", false)
        r.coveredBy?.let { put("coveredBy", it) }
        r.chooser?.let { put("chooser", it.toJson()) }
        r.opened?.let { put("opened", it.toJson()) }
        r.inProfile?.let { put("inProfile", it) }
        r.profileUser?.let { put("profileUser", it) }
        if (r.requestedUser != null && r.profileUser != null) put("requestedCopy", r.requestedUser == r.profileUser)
        if (hint.isNotEmpty()) put("hint", hint)
    }
}

/** What to do now that an action opened something on the user's own screen. */
fun openedHint(o: OpenedElsewhere): String? {
    val app = "app" to (o.app ?: o.packageName)
    return when {
        o.closed -> Feedback["spill.picker_closed"]
        o.byUser -> Feedback.format("spill.user_done", app)
        o.pulledBack -> Feedback.format("spill.pulled_back", app)
        o.picker -> Feedback.format("spill.user_picking", app)
        o.needsUser -> Feedback.format("spill.user_popup", app)
        else -> Feedback.format("spill.in_use", app)
    }
}

/** Does [act] with the ref the phone knows. [ref] is null when none was given. */
internal suspend fun ToolContext.withPortRef(ref: Pair<String, String>?, act: suspend (Pair<String, String>?) -> ToolExecution): ToolExecution {
    val refs = session.stabilizer
    if (ref == null || refs == null) return act(ref)
    return when (val at = refs.resolve(ref.first, ref.second)) {
        is Resolved.Stale -> refExpired(Feedback["ref_expired"], at.cause.wire)
        is Resolved.Current -> {
            val done = act(at.portRef to at.portSnapshotId)
            val r = done.with(record = JsonObject(done.record + portIds(at)))
            if (!at.relocated || r.content["ok"] != JsonPrimitive(true) || "relocated" in r.content) r else r.with(JsonObject(r.content + ("relocated" to JsonPrimitive(true))))
        }
    }
}

/** The screen the model has read, or a new look when it has read none. */
internal suspend fun ToolContext.lastOrSnapshot(): ScreenSnapshot = lastSnapshot ?: session.snapshot()

/** The app or site a question to the user is about. */
internal fun ToolContext.confirmTarget(given: String): String = surface.declaredTarget(given)

private val CODE = Regex("^[a-z][a-z0-9_]*$")
