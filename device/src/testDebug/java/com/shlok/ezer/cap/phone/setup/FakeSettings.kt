package com.shlok.ezer.cap.phone.setup

import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import org.robolectric.Shadows.shadowOf

/** One entry of a settings page. [onTap] is the row, [onSwitch] a switch of its own; without one the switch belongs to the row. */
internal class Entry(
    val label: String,
    val id: String? = null,
    val switch: (() -> Boolean)? = null,
    val onSwitch: (() -> Unit)? = null,
    val switchLabelled: Boolean = true,
    val clickable: Boolean = true,
    val onTap: (() -> Unit)? = null,
)

internal class Page(val title: String, val entries: () -> List<Entry>, var top: Int = 0)

/** A phone's settings app: pages with lists longer than the screen, windows of the system in front, and words in [language]. */
internal class FakeSettings(private val language: Map<String, String> = emptyMap(), private val named: Map<String, String> = emptyMap()) : SettingsView {
    override val settings = "com.android.settings"
    override val ownPackage = "com.shlok.ezer"
    override var connected = true
    var developer = false
    var usb = false
    var wireless = false
    var wifi = true
    var pairingOpen = false
    val said = mutableListOf<String>()

    /** An app other than settings in front. */
    var other: String? = null

    /** A window over the page, as (control id, what happens when the user answers after so many looks). */
    private var dialog: String? = null
    private var looksLeft = 0
    private var answer: () -> Unit = {}
    private val pages = mutableListOf<Page>()
    private var tapTargets = listOf<Pair<Rect, () -> Unit>>()

    fun word(english: String): String = language[english] ?: english
    fun open(page: Page) { pages += page }
    fun ask(control: String, looks: Int = 3, answer: () -> Unit) { dialog = control; looksLeft = looks; this.answer = answer }

    override fun labels(english: Set<String>, vararg names: String): Set<String> =
        english + english.mapNotNull { language[it] } + names.mapNotNull { named[it] }

    override fun developerOptions() = developer
    override fun usbDebugging() = usb
    override fun wirelessDebugging() = wireless
    override fun onWifi() = wifi

    override suspend fun tap(x: Float, y: Float): Boolean {
        val hit = tapTargets.lastOrNull { it.first.contains(x.toInt(), y.toInt()) } ?: return true
        hit.second()
        return true
    }

    override fun focused(): FocusedPage? {
        other?.let { return FocusedPage(it, null, node(it, "android.widget.FrameLayout")) }
        dialog?.let { control ->
            if (looksLeft-- <= 0) { dialog = null; answer() }
            else return node(settings, "android.widget.FrameLayout").let { root ->
                root.child(node(settings, "android.widget.Button", id = control, clickable = true))
                FocusedPage(settings, null, root)
            }
        }
        val page = pages.lastOrNull() ?: return null
        return FocusedPage(settings, page.title, draw(page))
    }

    private fun draw(page: Page): AccessibilityNodeInfo {
        val targets = mutableListOf<Pair<Rect, () -> Unit>>()
        val root = node(settings, "android.widget.FrameLayout", bounds = Rect(0, 0, WIDTH, ROW * (SHOWN + 1)))
        root.child(node(settings, "android.widget.TextView", page.title, bounds = Rect(0, 0, WIDTH, ROW)))
        val all = page.entries()
        val last = (all.size - SHOWN).coerceAtLeast(0)
        page.top = page.top.coerceIn(0, last)
        val list = node(settings, "androidx.recyclerview.widget.RecyclerView", bounds = Rect(0, ROW, WIDTH, ROW * (SHOWN + 1)))
        list.isScrollable = last > 0
        if (page.top < last) list.addAction(AccessibilityAction.ACTION_SCROLL_FORWARD)
        if (page.top > 0) list.addAction(AccessibilityAction.ACTION_SCROLL_BACKWARD)
        shadowOf(list).setOnPerformActionListener { action, _: Bundle? ->
            when (action) {
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> page.top += SHOWN - 1
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> page.top -= SHOWN - 1
                else -> return@setOnPerformActionListener false
            }
            true
        }
        all.drop(page.top).take(SHOWN).forEachIndexed { i, entry ->
            val y = ROW * (i + 1)
            val bounds = Rect(0, y, WIDTH, y + ROW)
            val tap = entry.onTap ?: entry.switch?.let { { if (entry.onSwitch == null) Unit } } ?: {}
            val row = node(settings, "android.widget.LinearLayout", id = entry.id, clickable = entry.clickable, bounds = bounds, onClick = tap)
            row.child(node(settings, "android.widget.TextView", entry.label, bounds = Rect(20, y + 10, 600, y + ROW - 10)))
            targets += bounds to tap
            entry.switch?.let { on ->
                val toggle = node(settings, "android.widget.Switch", clickable = entry.onSwitch != null, bounds = Rect(800, y + 10, 980, y + ROW - 10),
                    onClick = entry.onSwitch)
                if (entry.switchLabelled) toggle.contentDescription = entry.label
                @Suppress("DEPRECATION")
                run { toggle.isCheckable = true; toggle.isChecked = on() }
                entry.onSwitch?.let { targets += Rect(800, y + 10, 980, y + ROW - 10) to it }
                row.child(toggle)
            }
            list.child(row)
        }
        root.child(list)
        tapTargets = targets
        return root
    }

    private fun AccessibilityNodeInfo.child(node: AccessibilityNodeInfo) = shadowOf(this).addChild(node)

    @Suppress("DEPRECATION")
    private fun node(
        pkg: String, kind: String, text: String? = null, id: String? = null, clickable: Boolean = false,
        bounds: Rect = Rect(0, 0, WIDTH, ROW), onClick: (() -> Unit)? = null,
    ): AccessibilityNodeInfo = AccessibilityNodeInfo.obtain().apply {
        packageName = pkg
        className = kind
        this.text = text
        viewIdResourceName = id?.let { if (':' in it) it else "$pkg:id/$it" }
        isEnabled = true
        isVisibleToUser = true
        isClickable = clickable
        setBoundsInScreen(bounds)
        shadowOf(this).setRefreshReturnValue(true)
        shadowOf(this).setOnPerformActionListener { action, _: Bundle? ->
            if (action == AccessibilityNodeInfo.ACTION_CLICK && clickable && onClick != null) { onClick(); true } else false
        }
    }

    private companion object {
        const val WIDTH = 1000
        const val ROW = 100
        const val SHOWN = 7
    }
}
