package com.shlok.ezer.core.engine.screen.session

import com.shlok.ezer.core.engine.screen.Resolved
import com.shlok.ezer.core.learn.replay.Anchors
import com.shlok.ezer.core.learn.replay.RouteAnchors
import com.shlok.ezer.core.learn.replay.Selector
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.tool.LOCATED_REF
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.argStr
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/** What the safety checks and the recording of a route get to know about an action. */
internal fun portIds(at: Resolved.Current) = buildJsonObject { put("portRef", at.portRef); put("portSnapshotId", at.portSnapshotId) }

internal class GateView {
    /** Where an action was done. [snapshot]: the screen it aimed at. */
    class Capture(val target: Selector?, val before: Anchors, val snapshot: ScreenSnapshot?)

    /** Of the last action. */
    var capture: Capture? = null

    /** The screen the model aims at, null when it is no longer known. */
    fun snapshotFor(session: ScreenSession, args: JsonObject): ScreenSnapshot? {
        val id = args.argStr("snapshotId") ?: return session.lastSnapshot
        // A ref that still holds means the element as it is now.
        val at = refOf(args)?.let { (ref, look) -> session.stabilizer?.resolve(ref, look) } as? Resolved.Current
        if (at?.relocated == true) return session.stabilizer?.latest?.screen?.copy(snapshotId = id)
        // Something found by sight is pressed on whatever is there now.
        if (refOf(args)?.let { (ref, look) -> session.located.get(ref, look) } != null) return session.lastSnapshot
        return session.recentSnapshots.lastOrNull { it.snapshotId == id }
    }

    /** What the ref is called on the phone itself. */
    fun portRecord(session: ScreenSession, args: JsonObject): JsonObject {
        val at = refOf(args)?.let { (ref, id) -> session.stabilizer?.resolve(ref, id) } as? Resolved.Current ?: return JsonObject(emptyMap())
        return portIds(at)
    }

    /** [args] with the point and the words in place of something found by sight. */
    fun gateArgs(session: ScreenSession, verb: Verb, args: JsonObject): JsonObject {
        val (ref, id) = seenRef(verb, args) ?: return args
        val (point, _) = session.located.get(ref, id) ?: return args
        val info = session.locatedInfo[ref]
        return buildJsonObject {
            args.forEach { (k, v) -> if (k != "ref" && k != "snapshotId") put(k, v) }
            put("x", point.x)
            put("y", point.y)
            info?.let { put("target", it.target) }
            info?.text?.let { put("text", it) }
        }
    }

    fun visionSourced(session: ScreenSession, verb: Verb, args: JsonObject): Boolean = verb == Verb.Tap && (seenRef(verb, args)?.let { (ref, id) -> session.located.get(ref, id) } != null || session.described && "ref" !in args && args.argStr("target") != null)

    /** What the picture shows there, when something backs it up. */
    fun confirmedSeen(session: ScreenSession, verb: Verb, args: JsonObject): String? {
        val (ref, id) = seenRef(verb, args)?.takeIf { (ref, id) -> session.located.get(ref, id) != null } ?: return null
        return session.locatedInfo[ref]?.takeIf { !it.unverified }?.seen
    }

    fun anchorsAfter(s: ScreenSnapshot): Anchors? = capture?.let { RouteAnchors.after(it.snapshot, s) }

    fun captureTarget(session: ScreenSession, verb: Verb, args: JsonObject): Capture {
        val s = snapshotFor(session, args)
        val e = s?.let { element(it, verb, gateArgs(session, verb, args)) }
        return Capture(if (s != null && e != null) RouteAnchors.selector(s, e) else null, (s ?: session.lastSnapshot).let { RouteAnchors.before(it, e) }, s ?: session.lastSnapshot)
    }

    private fun element(s: ScreenSnapshot, verb: Verb, args: JsonObject): UiElement? {
        args.argStr("ref")?.let { ref -> return s.elements.firstOrNull { it.ref == ref } }
        if (verb == Verb.TypeText || verb == Verb.ClearText) return s.elements.firstOrNull { it.editable && it.focused }
        fun n(key: String) = (args[key] as? JsonPrimitive)?.intOrNull
        val x = n("x")
        val y = n("y")
        return if (verb == Verb.Tap && x != null && y != null) RouteAnchors.elementAt(s, x, y) else null
    }

    private fun refOf(args: JsonObject): Pair<String, String>? = args.argStr("ref")?.let { ref -> args.argStr("snapshotId")?.let { ref to it } }

    private val SIGHT_VERBS = setOf(Verb.Tap, Verb.TypeText, Verb.ClearText)

    private fun seenRef(verb: Verb, args: JsonObject) = if (verb in SIGHT_VERBS) refOf(args)?.takeIf { LOCATED_REF.matches(it.first) } else null
}
