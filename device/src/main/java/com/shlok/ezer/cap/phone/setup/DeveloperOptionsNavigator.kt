package com.shlok.ezer.cap.phone.setup

import com.shlok.ezer.device.SystemPackages
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import com.shlok.ezer.cap.phone.a11y.ScreenAccessibility
import com.shlok.ezer.cap.phone.a11y.breadthFirst
import com.shlok.ezer.cap.phone.a11y.selfAndAncestors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Continues a phone setup explicitly started by the user in Ezer. */
internal object DeveloperOptionsNavigator {
    private const val TIMEOUT_MS = 60_000L
    private const val WINDOW_DELAY_MS = 350L
    private const val TAP_DELAY_MS = 200L
    private const val MAX_NODES = 400
    private const val MAX_IDLE_CHECKS = 4

    /** A page that is not the one meant, or a switch nobody confirmed, gets longer: pages load and people read. */
    private const val MAX_LOST_CHECKS = 20

    private val aboutTitles = setOf(
        "About phone", "About device", "About tablet", "About emulated device",
        
    )
    private val developerTitles = setOf("Developer options")
    private val usbDebuggingTitles = setOf("USB debugging")
    private val systemPromptPackages = setOf("android", SystemPackages.SYSTEM_UI)
    private val modalIds = setOf("alertTitle", "button1", "button2", "password_entry", "pinEntry", "lockPattern", "lockPatternView", "lock_password")

    /** Package-pin the given intent to the system Settings app. Keep the wizard's manual fallback when resolution fails. */
    fun trustedSettingsIntent(context: Context, intent: Intent): Intent? {
        val pm = context.packageManager
        val settings = PhoneSettingsView.settingsPackage(pm) ?: return null
        val pinned = Intent(intent).setPackage(settings)
        return pinned.takeIf { PhoneSettingsView.systemPackageFor(pm, it) == settings }
    }

    /** Turn on the USB debugging switch and wait for the user to confirm any Android dialog. */
    suspend fun enableUsbDebugging(context: Context, service: ScreenAccessibility, onConfirmation: (Boolean) -> Unit): Boolean =
        withContext(Dispatchers.Main.immediate) {
            val view = PhoneSettingsView.of(context, service, developerTitles + usbDebuggingTitles) ?: return@withContext false
            enableUsbDebugging(view, onConfirmation)
        }

    suspend fun enableUsbDebugging(view: SettingsView, onConfirmation: (Boolean) -> Unit): Boolean {
        val titles = view.labels(developerTitles, "development_settings_title")
        val switchLabels = view.labels(usbDebuggingTitles, "enable_adb")
        val search = ListSearch()
        var tapped = false
        var lost = 0
        return awaitSettings(view, onConfirmation = onConfirmation, onAway = { lost = 0 }) { page ->
            val enabled = view.usbDebugging()
            when {
                enabled == true && page.matchesHeading(titles) -> return@awaitSettings Look.Ready
                enabled == false && !tapped && page.matchesHeading(titles) -> {
                    val toggle = page.findOffSwitch(switchLabels, exactLabel = true)
                    if (toggle != null) {
                        tapped = true
                        lost = 0
                        activate(toggle, view)
                        return@awaitSettings Look.Wait
                    }
                    if (search.next(page.nodes)) return@awaitSettings Look.Wait
                }
            }
            if (++lost >= MAX_LOST_CHECKS) Look.GiveUp else Look.Wait
        }
    }

    suspend fun hasForegroundSettings(service: ScreenAccessibility): Boolean {
        val view = PhoneSettingsView.of(service, service) ?: return false
        return view.connected && view.focused()?.settingsPage(view.settings) != null
    }

    suspend fun awaitSettingsAfterPairing(service: ScreenAccessibility): Boolean = withContext(Dispatchers.Main.immediate) {
        val view = PhoneSettingsView.of(service, service) ?: return@withContext false
        awaitSettings(view, timeoutMs = 2_000L, alreadyInSettings = true) { Look.Ready }
    }

    /** Called after opening the system Settings page specified by [profile]. */
    suspend fun enable(
        context: Context,
        profile: DeveloperOptionsProfile,
        onConfirmation: (Boolean) -> Unit,
    ): Boolean = withContext(Dispatchers.Main.immediate) {
        val service = ScreenAccessibility.instance.value ?: return@withContext false
        val view = PhoneSettingsView.of(context, service, aboutTitles + developerTitles + profile.targetLabels + profile.intermediateLabels)
            ?: return@withContext false
        enable(view, profile, onConfirmation)
    }

    suspend fun enable(view: SettingsView, profile: DeveloperOptionsProfile, onConfirmation: (Boolean) -> Unit): Boolean {
        val settings = view.settings
        val aboutLabels = view.labels(aboutTitles, "about_settings", "my_device_info", "device_info_settings")
        val developerLabels = view.labels(developerTitles, "development_settings_title")
        val intermediateLabels = view.labels(profile.intermediateLabels)
        val targetLabels = view.labels(profile.targetLabels, *profile.targetResourceNames.toTypedArray())
        val targetIds = profile.targetResourceNames.mapTo(mutableSetOf()) { "$settings:id/$it" }
        val mayScrollOn = if (profile.start == DeveloperOptionsStart.DeveloperOptions) developerLabels else aboutLabels
        var onIntermediatePage = false
        var openedIntermediate = false
        var targetActions = 0
        var search = ListSearch()
        var idleChecks = 0
        var lost = 0
        var settingsSeen = false

        return withTimeoutOrNull(TIMEOUT_MS) {
            delay(WINDOW_DELAY_MS)
            while (view.connected) {
                val enabled = view.developerOptions() ?: return@withTimeoutOrNull false
                val frame = view.focused()
                if (frame != null && frame.isOtherApplication(settings, view.ownPackage, settingsSeen)) {
                    return@withTimeoutOrNull false
                }
                settingsSeen = settingsSeen || frame?.packageName == settings
                val page = frame?.settingsPage(settings)
                onConfirmation(frame?.packageName in systemPromptPackages || frame?.packageName == settings && page == null)
                if (page == null) {
                    lost = 0
                    delay(WINDOW_DELAY_MS)
                    continue
                }
                if (enabled) return@withTimeoutOrNull true
                if (openedIntermediate && !onIntermediatePage && page.matchesHeading(intermediateLabels)) {
                    onIntermediatePage = true
                    search = ListSearch()
                }

                val inExpectedPage = page.matchesHeading(if (onIntermediatePage) intermediateLabels else mayScrollOn)
                if (!inExpectedPage || (openedIntermediate && !onIntermediatePage)) {
                    if (targetActions == 0 && ++lost >= MAX_LOST_CHECKS) return@withTimeoutOrNull false
                    delay(WINDOW_DELAY_MS)
                    continue
                }

                if (intermediateLabels.isNotEmpty() && !onIntermediatePage) {
                    val entry = page.findRow(intermediateLabels, emptySet())
                    if (entry != null) {
                        openedIntermediate = true
                        if (!activate(entry, view)) return@withTimeoutOrNull false
                        delay(WINDOW_DELAY_MS)
                        continue
                    }
                } else {
                    val maxActions = if (profile.action == DeveloperOptionsAction.TapVersion) profile.maxVersionTaps else 1
                    if (targetActions < maxActions) {
                        val target = when (profile.action) {
                            DeveloperOptionsAction.TapVersion -> page.findRow(targetLabels, targetIds)
                            DeveloperOptionsAction.EnableSwitch -> page.findOffSwitch(targetLabels)
                        }
                        if (target != null) {
                            targetActions++
                            if (!activate(target, view)) return@withTimeoutOrNull false
                            delay(TAP_DELAY_MS)
                            continue
                        }
                    }
                }

                // Once tapping has started, a missing node might be a credential or confirmation screen.
                // Wait for the actual setting instead of interacting with that screen.
                if (targetActions > 0 || !search.next(page.nodes)) {
                    if (targetActions == 0 && ++idleChecks >= MAX_IDLE_CHECKS) return@withTimeoutOrNull false
                    delay(WINDOW_DELAY_MS)
                }
            }
            false
        } ?: false
    }

    private enum class Look { Ready, Wait, GiveUp }

    private suspend fun awaitSettings(
        view: SettingsView,
        timeoutMs: Long = TIMEOUT_MS,
        alreadyInSettings: Boolean = false,
        onConfirmation: (Boolean) -> Unit = {},
        onAway: () -> Unit = {},
        look: suspend (SettingsPage) -> Look,
    ): Boolean {
        var settingsSeen = alreadyInSettings
        return withTimeoutOrNull(timeoutMs) {
            delay(WINDOW_DELAY_MS)
            while (view.connected) {
                val frame = view.focused()
                if (frame != null && frame.isOtherApplication(view.settings, view.ownPackage, settingsSeen)) return@withTimeoutOrNull false
                settingsSeen = settingsSeen || frame?.packageName == view.settings
                val page = frame?.settingsPage(view.settings)
                onConfirmation(frame?.packageName in systemPromptPackages || frame?.packageName == view.settings && page == null)
                if (page == null) onAway()
                else when (look(page)) {
                    Look.Ready -> return@withTimeoutOrNull true
                    Look.GiveUp -> return@withTimeoutOrNull false
                    Look.Wait -> Unit
                }
                delay(WINDOW_DELAY_MS)
            }
            false
        } ?: false
    }

    /** Some stock Settings layouts expose the label but omit ACTION_CLICK on the row. */
    private suspend fun activate(node: AccessibilityNodeInfo, view: SettingsView): Boolean {
        if (node.isClickable && node.runAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        val bounds = runCatching {
            val frame = view.focused() ?: return false
            if (frame.root.windowId != node.windowId || frame.settingsPage(view.settings) == null ||
                !node.refresh() || !node.isVisibleToUser || !node.isEnabled
            ) return false
            val rootBounds = Rect().also(frame.root::getBoundsInScreen)
            Rect().also(node::getBoundsInScreen).takeIf { it.intersect(rootBounds) && it.width() >= 2 && it.height() >= 2 }
        }.getOrNull() ?: return false
        return view.tap(bounds.exactCenterX(), bounds.exactCenterY())
    }

    private fun FocusedPage.isOtherApplication(settings: String, ezer: String, settingsSeen: Boolean): Boolean =
        packageName != settings && packageName !in systemPromptPackages && (settingsSeen || packageName != ezer)

    private fun FocusedPage.settingsPage(settings: String): SettingsPage? = runCatching {
        if (packageName != settings) return@runCatching null
        val nodes = root.breadthFirst(MAX_NODES).filter { it.packageName?.toString() == settings && it.isVisibleToUser }.toList()
        if (nodes.isEmpty() || nodes.any { it.isModalControl() }) null else SettingsPage(settings, title, nodes)
    }.getOrNull()

    private class SettingsPage(val pkg: String, val title: String?, val nodes: List<AccessibilityNodeInfo>) {
        fun matchesHeading(labels: Set<String>): Boolean = runCatching {
            title.matches(labels) || nodes.any { node ->
                node.matches(labels) && node.selfAndAncestors(3).none { it.isClickable || it.isCheckable }
            }
        }.getOrDefault(false)

        fun findRow(labels: Set<String>, ids: Set<String>): AccessibilityNodeInfo? = runCatching {
            nodes.asSequence()
                .filter { it.isEnabled && !it.isCheckable && (it.matches(labels) || it.viewIdResourceName in ids) }
                .mapNotNull { node ->
                    node.selfAndAncestors(3).firstOrNull { it.clickableIn(pkg) && !it.isCheckable }
                        ?: node.takeIf { it.className == "android.widget.TextView" && it.matches(labels) }
                }
                .distinct().take(2).toList().singleOrNull()
        }.getOrNull()

        fun findOffSwitch(labels: Set<String>, exactLabel: Boolean = false): AccessibilityNodeInfo? = runCatching {
            val switches = nodes.filter { it.clickableIn(pkg) && it.isCheckable && !it.isChecked && it.className?.endsWith("Switch") == true }
            switches.filter { node ->
                val relatedLabel = node.parent?.breadthFirst(12)?.any { label ->
                    label.packageName?.toString() == pkg && label.isVisibleToUser && !label.isCheckable && label.matches(labels)
                } == true
                node.matches(labels) || relatedLabel || !exactLabel && labels.any { node.contentDescription?.contains(it, ignoreCase = true) == true }
            }.singleOrNull()
        }.getOrNull()
    }

    private fun AccessibilityNodeInfo.isModalControl(): Boolean =
        isPassword || viewIdResourceName?.substringAfterLast('/') in modalIds

    private fun AccessibilityNodeInfo.clickableIn(pkg: String): Boolean =
        packageName?.toString() == pkg && isVisibleToUser && isEnabled && isClickable

    private fun AccessibilityNodeInfo.matches(labels: Set<String>): Boolean = text.matches(labels) || contentDescription.matches(labels)

    private fun CharSequence?.matches(labels: Set<String>): Boolean = this != null && labels.any { it.equals(trim().toString(), ignoreCase = true) }

    private fun AccessibilityNodeInfo.runAction(action: Int): Boolean = runCatching { performAction(action) }.getOrDefault(false)
}
