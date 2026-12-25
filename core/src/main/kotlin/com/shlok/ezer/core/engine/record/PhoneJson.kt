package com.shlok.ezer.core.engine.record

import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.ChoiceOption
import com.shlok.ezer.core.screen.uistate.LaunchChoice
import com.shlok.ezer.core.screen.uistate.OpenedElsewhere
import com.shlok.ezer.core.screen.uistate.PageDialog
import com.shlok.ezer.core.screen.uistate.ScreenCheck
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.ScreenState
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.uistate.UiTreeNode
import com.shlok.ezer.core.screen.uistate.UiWindowTree
import com.shlok.ezer.core.screen.uistate.Verification
import com.shlok.ezer.core.screen.uistate.WebInfo
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement

/** What a screen gives back, as it is written down. Values that are the usual ones are left out. */
internal object PhoneJson {
    @Serializable
    private data class Element(
        val ref: String, val role: String, val name: String = "", val x: Int = 0, val y: Int = 0, val bounds: List<Int> = emptyList(), val id: String? = null,
        val clickable: Boolean = false, val editable: Boolean = false, val scrollable: Boolean = false, val hint: Boolean = false,
        val focused: Boolean = false, val shortcuts: List<String> = emptyList(), val secret: Boolean = false, val placeholder: String? = null,
        val searchField: Boolean = false, val states: Set<String> = emptySet(), val href: String? = null, val longClickable: Boolean = false,
    )

    @Serializable
    private data class Node(
        val role: String, val bounds: List<Int> = emptyList(), val ref: String? = null, val text: String? = null, val description: String? = null,
        val hintText: String? = null, val id: String? = null, val clickable: Boolean = false, val editable: Boolean = false,
        val scrollable: Boolean = false, val checkable: Boolean = false, val checked: Boolean = false, val selected: Boolean = false,
        val enabled: Boolean = true, val focused: Boolean = false, val secret: Boolean = false, val wheel: Boolean = false,
        val longClickable: Boolean = false, val children: List<Node> = emptyList(),
    )

    @Serializable
    private data class Window(
        val id: Int, val type: String, val layer: Int = 0, val title: String? = null, val app: String? = null, val active: Boolean = false,
        val focused: Boolean = false, val nodes: List<Node> = emptyList(),
    )

    @Serializable private data class Dialog(val kind: String, val message: String = "", val defaultText: String? = null)

    @Serializable
    private data class Page(
        val url: String, val title: String = "", val tab: String = "", val httpStatus: Int? = null, val truncated: Boolean = false,
        val omitted: Int = 0, val dialog: Dialog? = null,
    )

    @Serializable
    private data class Opened(
        val packageName: String, val app: String? = null, val pulledBack: Boolean = false, val inProfile: String? = null, val picker: Boolean = false,
        val closed: Boolean = false, val byUser: Boolean = false, val needsUser: Boolean = false,
    )

    @Serializable
    private data class Shot(
        val snapshotId: String, val packageName: String? = null, val elements: List<Element> = emptyList(), val width: Int = 0, val height: Int = 0,
        val changedDuringRead: Boolean = false, val isProtected: Boolean = false, val hasWindow: Boolean = true, val web: Page? = null,
        val unreadableApp: String? = null, val windows: List<Window> = emptyList(), val opened: Opened? = null, val captureError: String? = null,
    )

    @Serializable private data class Choice(val label: String, val clone: Boolean? = null)

    @Serializable
    private data class Done(
        val failed: String? = null, val changed: Boolean? = null, val appSwitched: String? = null, val relocated: Boolean = false,
        val relocatedTo: String? = null, val switchedByTarget: Boolean = false, val verification: String? = null, val hint: String? = null,
        val secret: Boolean = false, val settled: Boolean? = null, val coveredBy: String? = null, val chooserApp: String? = null,
        val chooser: List<Choice> = emptyList(), val opened: Opened? = null, val inProfile: String? = null, val profileUser: Int? = null,
        val requestedUser: Int? = null,
    )

    @Serializable
    private data class Check(val state: String, val app: String? = null, val needsHuman: Boolean = false, val takeoverReason: String? = null, val cause: String? = null)

    fun snapshot(s: ScreenSnapshot): JsonElement = LENIENT.encodeToJsonElement(Shot(
        s.snapshotId, s.packageName, s.elements.map(::element), s.width, s.height, s.changedDuringRead, s.protected, s.hasWindow,
        s.web?.let { w -> Page(w.url, w.title, w.tabId, w.httpStatus, w.truncated, w.omitted, w.dialog?.let { Dialog(it.kind, it.message, it.defaultText) }) },
        s.unreadableApp, s.windows.map { w -> Window(w.id, w.type, w.layer, w.title, w.packageName, w.active, w.focused, w.nodes.map(::node)) },
        s.opened?.let(::opened), s.captureError,
    ))

    fun snapshot(json: JsonElement): ScreenSnapshot = LENIENT.decodeFromJsonElement<Shot>(json).let { s ->
        ScreenSnapshot(
            s.snapshotId, s.packageName, s.elements.map(::element), s.width, s.height, s.changedDuringRead, s.isProtected, s.hasWindow,
            s.web?.let { w -> WebInfo(w.url, w.title, w.tab, w.httpStatus, w.truncated, w.omitted, w.dialog?.let { PageDialog(it.kind, it.message, it.defaultText) }) },
            s.unreadableApp, s.windows.map { w -> UiWindowTree(w.id, w.type, w.layer, w.title, w.app, w.active, w.focused, w.nodes.map(::node)) },
            s.opened?.let(::opened), s.captureError,
        )
    }

    private fun element(e: UiElement) = Element(e.ref, e.role, e.name, e.centerX, e.centerY, e.bounds, e.resourceId, e.clickable, e.editable, e.scrollable,
        e.hint, e.focused, e.keyShortcuts, e.secret, e.placeholder, e.searchField, e.states, e.href, e.longClickable)

    private fun element(e: Element) = UiElement(e.ref, e.role, e.name, e.x, e.y, e.bounds, e.id, e.clickable, e.editable, e.scrollable,
        e.hint, e.focused, e.shortcuts, e.secret, e.placeholder, e.searchField, e.states, e.href, e.longClickable)

    private fun node(n: UiTreeNode): Node = Node(n.role, n.bounds, n.ref, n.text, n.description, n.hintText, n.resourceId, n.clickable, n.editable, n.scrollable,
        n.checkable, n.checked, n.selected, n.enabled, n.focused, n.secret, n.wheel, n.longClickable, n.children.map(::node))

    private fun node(n: Node): UiTreeNode = UiTreeNode(n.role, n.bounds, n.ref, n.text, n.description, n.hintText, n.id, n.clickable, n.editable, n.scrollable,
        n.checkable, n.checked, n.selected, n.enabled, n.focused, n.secret, n.wheel, n.longClickable, n.children.map(::node))

    private fun opened(o: OpenedElsewhere) = Opened(o.packageName, o.app, o.pulledBack, o.inProfile, o.picker, o.closed, o.byUser, o.needsUser)
    private fun opened(o: Opened) = OpenedElsewhere(o.packageName, o.app, o.pulledBack, o.inProfile, o.picker, o.closed, o.byUser, o.needsUser)

    fun action(r: ActionResult): JsonElement = LENIENT.encodeToJsonElement(when (r) {
        is ActionResult.Failed -> Done(failed = r.reason, hint = r.hint)
        is ActionResult.Ok -> Done(null, r.changed, r.appSwitched, r.relocated, r.relocatedTo, r.switchedByTarget, r.verification?.wire, r.hint, r.secret,
            r.settled, r.coveredBy, r.chooser?.packageName, r.chooser?.options.orEmpty().map { Choice(it.label, it.clone) }, r.opened?.let(::opened),
            r.inProfile, r.profileUser, r.requestedUser)
    })

    fun action(json: JsonElement): ActionResult = LENIENT.decodeFromJsonElement<Done>(json).let { d ->
        if (d.failed != null) ActionResult.Failed(d.failed, d.hint)
        else ActionResult.Ok(d.changed, d.appSwitched, d.relocated, d.relocatedTo, d.switchedByTarget,
            d.verification?.let { w -> Verification.entries.first { it.wire == w } }, d.hint, d.secret, d.settled, d.coveredBy,
            d.chooserApp?.let { app -> LaunchChoice(app, d.chooser.map { ChoiceOption(it.label, it.clone) }) }, d.opened?.let(::opened),
            d.inProfile, d.profileUser, d.requestedUser)
    }

    fun check(c: ScreenCheck): JsonElement = LENIENT.encodeToJsonElement(Check(c.state.wire, c.currentApp, c.needsHuman, c.takeoverReason, c.cause))
    fun check(json: JsonElement): ScreenCheck = LENIENT.decodeFromJsonElement<Check>(json).let { c ->
        ScreenCheck(ScreenState.entries.first { it.wire == c.state }, c.app, c.needsHuman, c.takeoverReason, c.cause)
    }
}
