package com.shlok.ezer.cap.phone.setup

import com.shlok.ezer.device.SystemPackages
import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import com.shlok.ezer.cap.phone.a11y.ScreenAccessibility
import com.shlok.ezer.cap.phone.a11y.breadthFirst
import com.shlok.ezer.cap.phone.a11y.selfAndAncestors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal object WirelessPairingNavigator {
    private const val TIMEOUT_MS = 60_000L
    private const val CHECK_INTERVAL_MS = 400L
    private const val SWITCH_SETTLE_MS = 1_200L
    private const val MAX_NODES = 400
    private const val MAX_ROW_NODES = 24
    private const val MAX_CLICK_ATTEMPTS = 2
    private const val MAX_OPEN_TAPS = 3
    private const val PAGE_OPENS_MS = 1_500L
    private const val MAX_IDLE_CHECKS = 20

    private val developerTitles = setOf("Developer options")
    private val wirelessTitles = setOf("Wireless debugging")
    private val wirelessSwitchTitles = setOf("Enable wireless debugging", "Use wireless debugging")
    private val pairingTitles = setOf("Pair device with pairing code")
    private val switchIds = setOf("android:id/switch_widget", "android:id/checkbox")
    private val dialogIds = setOf("alertTitle", "button1", "button2")
    private val consentPackages = setOf("android", SystemPackages.SYSTEM_UI)

    suspend fun openPairing(
        context: Context,
        layout: WirelessSetupLayout,
        onConfirmation: (Boolean) -> Unit,
    ): AssistOutcome = withContext(Dispatchers.Main.immediate) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return@withContext AssistOutcome.NeedsComputer
        val service = ScreenAccessibility.instance.value ?: return@withContext AssistOutcome.Stopped
        val view = PhoneSettingsView.of(context, service, developerTitles + wirelessTitles + wirelessSwitchTitles + pairingTitles)
            ?: return@withContext AssistOutcome.SettingsClosed
        walk(view, layout, onConfirmation)
    }

    /** From Developer options, or the Wireless debugging page, to the window with the pairing code. */
    suspend fun walk(view: SettingsView, layout: WirelessSetupLayout, onConfirmation: (Boolean) -> Unit): AssistOutcome {
        val settings = view.settings
        val developerLabels = view.labels(developerTitles, "development_settings_title")
        val wirelessLabels = view.labels(wirelessTitles, "enable_adb_wireless", "adb_wireless_settings")
        val switchLabels = wirelessLabels + view.labels(wirelessSwitchTitles, "wireless_debugging_main_switch_title")
        val pairingLabels = view.labels(pairingTitles, "adb_pair_method_code_title")
        var settingsSeen = false
        var wirelessAttempts = 0
        var openTaps = 0
        var enabledBefore: Boolean? = null
        var wirelessRowAt: Rect? = null
        var rowTurnedItOff = false
        var wirelessSwitchTapped = false
        var switchWindow: Int? = null
        var pairingRowVisible = false
        var pairingAttempts = 0
        val search = ListSearch()
        var idle = 0
        fun stoppedAt(): AssistOutcome =
            AssistOutcome.wireless(enabled = view.wirelessDebugging(), tapped = wirelessSwitchTapped, wifi = view.onWifi())
        return withTimeoutOrNull(TIMEOUT_MS) {
            delay(CHECK_INTERVAL_MS)
            while (view.connected) {
                val page = view.focused()
                val root = page?.root
                val foregroundPackage = page?.packageName
                if (settingsSeen && foregroundPackage != null && foregroundPackage != settings && foregroundPackage !in consentPackages) {
                    return@withTimeoutOrNull AssistOutcome.LeftSettings
                }
                val nodes = if (root != null && foregroundPackage == settings) {
                    settingsSeen = true
                    settingsNodes(root, settings)
                } else {
                    emptyList()
                }
                val hasDialog = nodes.any { it.isDialogControl() }
                onConfirmation(hasDialog || foregroundPackage in consentPackages || settingsSeen && wirelessSwitchTapped && nodes.isEmpty())
                if (nodes.isEmpty() || hasDialog) {
                    idle = 0
                    pairingRowVisible = false
                    switchWindow = null
                    delay(CHECK_INTERVAL_MS)
                    continue
                }

                val title = page?.title
                val developerPage = matchesHeading(title, nodes, developerLabels)
                val wirelessPage = !developerPage && matchesHeading(title, nodes, wirelessLabels)
                val enabled = view.wirelessDebugging()
                val wirelessRow = if (developerPage) findRow(nodes, settings, wirelessLabels, "toggle_adb_wireless") else null
                val wirelessLabel = if (developerPage) findLabel(nodes, wirelessLabels) else null
                val listSwitch = layout == WirelessSetupLayout.DeveloperOptionsSwitch && developerPage
                if (!wirelessSwitchTapped && enabled == false) {
                    val toggle = when {
                        listSwitch -> findListSwitch(wirelessRow, wirelessLabel, settings, switchLabels)
                        wirelessPage -> findOffSwitch(nodes.asSequence(), switchLabels, allowUnlabelled = layout != WirelessSetupLayout.Standard)
                        else -> null
                    }
                    if (toggle != null) {
                        if (switchWindow != toggle.windowId) {
                            switchWindow = toggle.windowId
                            delay(SWITCH_SETTLE_MS)
                            continue
                        }
                        wirelessSwitchTapped = true
                        idle = 0
                        val tapped = tapWirelessSwitch(view, toggle)
                        Log.i("EzerPairing", "automatic wireless debugging switch tap accepted=$tapped")
                        delay(CHECK_INTERVAL_MS)
                        continue
                    }
                    switchWindow = null
                }

                val pairingRow = if (wirelessPage && enabled == true) {
                    findRow(nodes, settings, pairingLabels, "adb_pair_method_code_pref") ?: findLabel(nodes, pairingLabels)
                } else {
                    null
                }
                if (pairingRow != null && pairingRowVisible) {
                    if (pairingRow.runAction(AccessibilityNodeInfo.ACTION_CLICK) || tapVisibleNode(view, pairingRow)) return@withTimeoutOrNull AssistOutcome.Done
                    if (++pairingAttempts == MAX_CLICK_ATTEMPTS) return@withTimeoutOrNull AssistOutcome.PairingRow
                }
                pairingRowVisible = pairingRow != null

                if (wirelessAttempts < MAX_CLICK_ATTEMPTS && developerPage) {
                    if (wirelessRow != null || wirelessLabel != null) {
                        // The settings scroll to the row by themselves and light it up. A tap while it still moves goes nowhere.
                        val at = Rect().also((wirelessLabel ?: wirelessRow)!!::getBoundsInScreen)
                        if (at != wirelessRowAt) {
                            wirelessRowAt = at
                            idle = 0
                            delay(CHECK_INTERVAL_MS)
                            continue
                        }
                        if (openTaps > 0 && enabled == false && enabledBefore == true) rowTurnedItOff = true
                        if ((!listSwitch || enabled == true) && !(rowTurnedItOff && enabled == true)) {
                            idle = 0
                            enabledBefore = enabled
                            val opened = if (wirelessRow?.hasSeparateSwitch(settings, wirelessLabels) == true && openTaps == 0) {
                                wirelessRow.runAction(AccessibilityNodeInfo.ACTION_CLICK)
                            } else if (layout != WirelessSetupLayout.Standard) {
                                wirelessLabel != null && tapVisibleNode(view, wirelessLabel)
                            } else {
                                // In the standard list the name opens the page and only the switch beside it switches. A finger on the name is the
                                // second way, for lists that say they were clicked and do nothing.
                                val target = wirelessRow ?: wirelessLabel
                                openTaps == 0 && target != null && target.isClickable && target.runAction(AccessibilityNodeInfo.ACTION_CLICK) ||
                                    (wirelessLabel ?: target)?.let { tapVisibleNode(view, it) } == true
                            }
                            // Accepted is not opened: the page gets a moment, and is tapped again when the list is still there.
                            if (opened) openTaps++ else wirelessAttempts++
                            if (openTaps >= MAX_OPEN_TAPS) wirelessAttempts = MAX_CLICK_ATTEMPTS
                            if (opened) delay(PAGE_OPENS_MS)
                            continue
                        }
                    } else if (search.next(nodes)) {
                        idle = 0
                        continue
                    }
                }
                // A page that shows nothing to do for this long does not change by itself, so say so instead of using up the minute.
                if (++idle >= MAX_IDLE_CHECKS) return@withTimeoutOrNull stoppedAt()
                delay(CHECK_INTERVAL_MS)
            }
            AssistOutcome.Stopped
        } ?: stoppedAt()
    }

    private fun settingsNodes(root: AccessibilityNodeInfo, settings: String): List<AccessibilityNodeInfo> =
        runCatching {
            root.breadthFirst(MAX_NODES).filter { it.isVisibleToUser && it.packageName?.toString() == settings }.toList()
        }.getOrDefault(emptyList())

    private fun findOffSwitch(nodes: Sequence<AccessibilityNodeInfo>, titles: Set<String>, allowUnlabelled: Boolean): AccessibilityNodeInfo? = runCatching {
        val switches = nodes.filter {
            it.isVisibleToUser && it.isEnabled && it.isCheckable && !it.isChecked &&
                (it.className?.endsWith("Switch") == true || it.viewIdResourceName in switchIds)
        }.toList()
        val labelled = switches.filter { it.matches(titles) || it.viewIdResourceName in switchIds }
        if (labelled.isEmpty() && allowUnlabelled) switches.singleOrNull() else labelled.singleOrNull()
    }.getOrNull()

    private fun findListSwitch(
        row: AccessibilityNodeInfo?,
        label: AccessibilityNodeInfo?,
        settings: String,
        titles: Set<String>,
    ): AccessibilityNodeInfo? {
        val own = row?.let { findOffSwitch(it.breadthFirst(MAX_ROW_NODES), titles, allowUnlabelled = true) }
        if (own != null) return own
        val anchor = label ?: return null
        val bounds = Rect().also(anchor::getBoundsInScreen)
        val adjacent = anchor.selfAndAncestors(2).last().breadthFirst(MAX_ROW_NODES).filter {
            it.packageName?.toString() == settings && Rect().also(it::getBoundsInScreen).exactCenterY() in bounds.top.toFloat()..bounds.bottom.toFloat()
        }
        return findOffSwitch(adjacent, titles, allowUnlabelled = false)
    }

    private suspend fun tapWirelessSwitch(view: SettingsView, toggle: AccessibilityNodeInfo): Boolean {
        if (view.focused()?.root?.windowId != toggle.windowId || !toggle.refresh() || toggle.isChecked || !toggle.isEnabled) return false
        // OriginOS routes touch through the switch's visible child, even when the row advertises ACTION_CLICK.
        val touchTarget = toggle.breadthFirst(MAX_ROW_NODES).singleOrNull {
            it.packageName?.toString() == view.settings && it.viewIdResourceName == "${view.settings}:id/switch_btn" &&
                it.isVisibleToUser && it.isEnabled
        }
        if (touchTarget != null) return tapVisibleNode(view, touchTarget)
        return toggle.runAction(AccessibilityNodeInfo.ACTION_CLICK) || tapVisibleNode(view, toggle)
    }

    private suspend fun tapVisibleNode(view: SettingsView, node: AccessibilityNodeInfo): Boolean {
        val page = view.focused() ?: return false
        if (page.root.windowId != node.windowId || !node.refresh() || !node.isVisibleToUser || !node.isEnabled) return false
        val settings = node.packageName?.toString() ?: return false
        if (settingsNodes(page.root, settings).any { it.isDialogControl() }) return false
        val bounds = Rect().also(node::getBoundsInScreen)
        if (bounds.isEmpty) return false
        return view.tap(bounds.exactCenterX(), bounds.exactCenterY())
    }

    private fun findRow(
        nodes: List<AccessibilityNodeInfo>,
        settings: String,
        titles: Set<String>,
        resourceName: String,
    ): AccessibilityNodeInfo? = runCatching {
        nodes.asSequence()
            .filter { it.isEnabled && !it.isSwitch() && (it.viewIdResourceName == "$settings:id/$resourceName" || it.matches(titles)) }
            .mapNotNull { node ->
                node.selfAndAncestors(3).firstOrNull {
                    it.packageName?.toString() == settings && it.isVisibleToUser && it.isEnabled && it.isClickable && !it.isSwitch()
                }
            }
            .distinct().take(2).toList().singleOrNull()
    }.getOrNull()

    private fun AccessibilityNodeInfo.matches(titles: Set<String>): Boolean = titles.any {
        it.equals(text?.toString()?.trim(), ignoreCase = true) ||
            it.equals(contentDescription?.toString()?.trim(), ignoreCase = true)
    }

    private fun AccessibilityNodeInfo.isDialogControl(): Boolean = viewIdResourceName?.substringAfterLast('/') in dialogIds

    private fun findLabel(nodes: List<AccessibilityNodeInfo>, labels: Set<String>): AccessibilityNodeInfo? =
        nodes.singleOrNull { it.className == "android.widget.TextView" && it.isEnabled && it.matches(labels) }

    private fun matchesHeading(title: String?, nodes: List<AccessibilityNodeInfo>, labels: Set<String>): Boolean =
        title in labels || nodes.any { node -> node.matches(labels) && node.selfAndAncestors(3).none { it.isClickable || it.isCheckable } }

    // OriginOS exposes the separate Wireless debugging switch as a clickable checkbox container.
    private fun AccessibilityNodeInfo.isSwitch(): Boolean =
        isCheckable || className?.endsWith("Switch") == true || viewIdResourceName in switchIds

    private fun AccessibilityNodeInfo.hasSeparateSwitch(settings: String, titles: Set<String>): Boolean = runCatching {
        breadthFirst(MAX_ROW_NODES).drop(1).any {
            it.packageName?.toString() == settings && it.isVisibleToUser && it.isSwitch() && it.isClickable &&
                (it.matches(titles) || it.viewIdResourceName in switchIds)
        }
    }.getOrDefault(false)

    private fun AccessibilityNodeInfo.runAction(action: Int): Boolean = runCatching { performAction(action) }.getOrDefault(false)
}
