package com.shlok.ezer.cap.phone.setup

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.Resources
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.provider.Settings
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.shlok.ezer.cap.phone.a11y.ScreenAccessibility
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** The app in front. */
internal class FocusedPage(val packageName: String, val title: String?, val root: AccessibilityNodeInfo)

/** Everything the automatic setup sees and touches of a phone, so its way through the settings can be walked without one. */
internal interface SettingsView {
    val settings: String
    val ownPackage: String

    /** False once accessibility has gone or was started again. */
    val connected: Boolean

    /** Null while nothing or something other than an app is in front. */
    fun focused(): FocusedPage?
    suspend fun tap(x: Float, y: Float): Boolean

    /** What this phone's settings call the [english] labels and the resources with these [names], with the English ones. */
    fun labels(english: Set<String>, vararg names: String): Set<String>
    fun developerOptions(): Boolean?
    fun usbDebugging(): Boolean?
    fun wirelessDebugging(): Boolean?
    fun onWifi(): Boolean
}

internal class PhoneSettingsView private constructor(
    private val context: Context,
    private val service: ScreenAccessibility,
    override val settings: String,
    private val labels: SettingsLabels?,
) : SettingsView {
    override val ownPackage: String get() = context.packageName
    override val connected: Boolean get() = ScreenAccessibility.instance.value === service

    override fun focused(): FocusedPage? = runCatching {
        val window = service.windowsOn(Display.DEFAULT_DISPLAY).filter { it.isActive || it.isFocused }.maxByOrNull { it.layer } ?: return null
        if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION || !window.isActive || !window.isFocused) return null
        val root = window.root ?: return null
        FocusedPage(root.packageName?.toString() ?: return null, window.title?.toString()?.trim(), root)
    }.getOrNull()

    override suspend fun tap(x: Float, y: Float): Boolean = service.taps(Display.DEFAULT_DISPLAY, x, y, count = 1, holdMs = 50, gapMs = 0)

    override fun labels(english: Set<String>, vararg names: String): Set<String> =
        english + labels?.named(*names).orEmpty() + labels?.meaning(english).orEmpty()

    override fun developerOptions(): Boolean? = runCatching { DeveloperSettings.developerOptions(context.contentResolver) }.getOrNull()
    override fun usbDebugging(): Boolean? = runCatching { DeveloperSettings.usbDebugging(context.contentResolver) }.getOrNull()
    override fun wirelessDebugging(): Boolean? = runCatching { DeveloperSettings.wirelessDebugging(context.contentResolver) }.getOrNull()

    override fun onWifi(): Boolean = runCatching {
        val network = context.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        network.allNetworks.any { network.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
    }.getOrDefault(true)

    companion object {
        /** [english] are all the labels the way may ask for. */
        suspend fun of(context: Context, service: ScreenAccessibility, english: Set<String> = emptySet()): PhoneSettingsView? =
            withContext(Dispatchers.IO) {
                val settings = settingsPackage(context.packageManager) ?: return@withContext null
                PhoneSettingsView(context, service, settings, SettingsLabels.of(context, settings, english))
            }

        fun settingsPackage(pm: PackageManager): String? = systemPackageFor(pm, Intent(Settings.ACTION_SETTINGS))

        fun systemPackageFor(pm: PackageManager, intent: Intent): String? = runCatching {
            pm.resolveActivity(intent, PackageManager.MATCH_SYSTEM_ONLY or PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        }.getOrNull()
    }
}

/**
 * The words of an app in the language it is shown in. Makers name their resources as they like, so a label known only in English
 * is looked up in the app's English texts, and the same entries are then read in the phone's language.
 */
internal class SettingsLabels(private val shown: Resources, english: Resources?, private val pkg: String, wanted: Set<String>) {
    private val meanings: Map<String, Set<String>> = english?.let { find(it, wanted) }.orEmpty()

    fun meaning(english: Set<String>): Set<String> = english.flatMapTo(mutableSetOf()) { meanings[it.lowercase(Locale.ROOT)].orEmpty() }

    fun named(vararg names: String): Set<String> = names.mapNotNullTo(mutableSetOf()) { name ->
        runCatching { id(shown, name).takeIf { it != 0 }?.let(shown::getString)?.trim()?.takeIf(String::isNotEmpty) }.getOrNull()
    }

    private fun find(english: Resources, wanted: Set<String>): Map<String, Set<String>> {
        val keys = wanted.mapTo(mutableSetOf()) { it.lowercase(Locale.ROOT) }
        val known = KNOWN.firstNotNullOfOrNull { name -> id(shown, name).takeIf { it != 0 } }
        if (keys.isEmpty() || known == null) return emptyMap()
        val found = mutableMapOf<String, MutableSet<String>>()
        var missing = 0
        for (entry in 0..LAST_ENTRY) {
            val id = (known and TYPE) or entry
            val text = runCatching { english.getText(id).toString().trim() }.getOrNull()
            if (text == null) {
                if (++missing > MAX_GAP) break
                continue
            }
            missing = 0
            val key = text.lowercase(Locale.ROOT).takeIf { it in keys } ?: continue
            runCatching { shown.getText(id).toString().trim() }.getOrNull()?.takeIf(String::isNotEmpty)
                ?.let { found.getOrPut(key) { mutableSetOf() } += it }
        }
        return found
    }

    @SuppressLint("DiscouragedApi")
    private fun id(from: Resources, name: String): Int = runCatching { from.getIdentifier(name, "string", pkg) }.getOrDefault(0)

    companion object {
        private const val LAST_ENTRY = 0xffff
        private const val TYPE = 0xffff0000.toInt()
        private const val MAX_GAP = 2_000
        private val KNOWN = listOf("enable_adb", "development_settings_title", "build_number", "ok", "cancel")

        fun of(context: Context, settings: String, wanted: Set<String>): SettingsLabels? = runCatching {
            val app = context.createPackageContext(settings, 0)
            val language = app.resources.configuration.locales[0].language
            val english = if (language == Locale.ENGLISH.language) null
            else app.createConfigurationContext(Configuration(app.resources.configuration).apply { setLocale(Locale.US) }).resources
            SettingsLabels(app.resources, english, settings, wanted)
        }.getOrNull()
    }
}

/**
 * Looks through a list that does not fit the screen: down to its end, then up to its start, since Android may open it where it
 * was left. Says false when all of it was seen.
 */
internal class ListSearch(private val maxDown: Int = 10) {
    private var down = 0
    private var up = 0

    suspend fun next(nodes: List<AccessibilityNodeInfo>): Boolean {
        val moved = when {
            down < maxDown && up == 0 && nodes.scroll(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD) -> { down++; true }
            up < maxDown * 2 && nodes.scroll(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD) -> { up++; true }
            else -> false
        }
        if (moved) delay(SCROLL_MS)
        return moved
    }

    private fun List<AccessibilityNodeInfo>.scroll(action: AccessibilityNodeInfo.AccessibilityAction): Boolean = runCatching {
        firstOrNull { node -> node.isEnabled && node.isScrollable && node.actionList.any { it.id == action.id } }?.performAction(action.id) == true
    }.getOrDefault(false)

    private companion object {
        const val SCROLL_MS = 700L
    }
}
