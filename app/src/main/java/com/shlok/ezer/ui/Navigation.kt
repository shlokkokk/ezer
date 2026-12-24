package com.shlok.ezer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.shlok.ezer.settings.ui.SettingsPage
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Every page of the main window, with what it was opened for. Saved with the window, so a page comes back with the same
 * content after the process was closed. Written to disk by its class name: a renamed page is forgotten, not misread.
 */
@Serializable
sealed interface AppRoute {
    /** One page of the same [name] is on top at a time, and its scroll place is kept under this name. */
    val name: String

    @Serializable
    data object Chat : AppRoute { override val name get() = "Chat" }

    /** [open] and [focus] are used once: the shell clears them when the settings page has shown them. */
    @Serializable
    data class Settings(val open: SettingsPage? = null, val focus: String? = null) : AppRoute {
        override val name get() = "Settings"
    }

    @Serializable
    data object Memory : AppRoute { override val name get() = "Memory" }

    @Serializable
    data object Skills : AppRoute { override val name get() = "Skills" }

    @Serializable
    data object Plans : AppRoute { override val name get() = "Plans" }

    @Serializable
    data object Browser : AppRoute { override val name get() = "Browser" }

    /** The files of [conversation] are listed first. */
    @Serializable
    data class Files(val conversation: String? = null, val fromDrawer: Boolean = false) : AppRoute {
        override val name get() = "Files"
    }

    @Serializable
    data class Run(val runId: String) : AppRoute {
        override val name get() = "Run"
    }

    @Serializable
    data class Source(val runId: String) : AppRoute {
        override val name get() = "Source"
    }

    @Serializable
    data class PhoneSetup(val repair: Boolean = false) : AppRoute {
        override val name get() = "PhoneSetup"
    }

    @Serializable
    data object Models : AppRoute { override val name get() = "Models" }

    @Serializable
    data object Usage : AppRoute { override val name get() = "Usage" }

    @Serializable
    data object SpeechModel : AppRoute { override val name get() = "SpeechModel" }

    @Serializable
    data object VoiceModel : AppRoute { override val name get() = "VoiceModel" }

    @Serializable
    data object ImageModel : AppRoute { override val name get() = "ImageModel" }

    @Serializable
    data object Welcome : AppRoute { override val name get() = "Welcome" }

    @Serializable
    data object ModelSetup : AppRoute { override val name get() = "ModelSetup" }

    @Serializable
    data object About : AppRoute { override val name get() = "About" }

    @Serializable
    data object License : AppRoute { override val name get() = "License" }

    @Serializable
    data object UpdateMirrors : AppRoute { override val name get() = "UpdateMirrors" }

    @Serializable
    data object Teach : AppRoute { override val name get() = "Teach" }

    /** Opens on the record of [historyCallId], if there is one. */
    @Serializable
    data class Calls(val historyCallId: String? = null) : AppRoute {
        override val name get() = "Calls"
    }

    @Serializable
    data class Report(val runId: String) : AppRoute {
        override val name get() = "Report"
    }

    /** Starts at [screenshotId], or at the beginning. */
    @Serializable
    data class Playback(val runId: String, val screenshotId: Int? = null) : AppRoute {
        override val name get() = "Playback"
    }

    @Serializable
    data object Persona : AppRoute { override val name get() = "Persona" }

    @Serializable
    data object VoiceCatalog : AppRoute { override val name get() = "VoiceCatalog" }

    @Serializable
    data object RealtimeVoice : AppRoute { override val name get() = "RealtimeVoice" }

    @Serializable
    data object VoiceServices : AppRoute { override val name get() = "VoiceServices" }

    @Serializable
    data object CallMode : AppRoute { override val name get() = "CallMode" }

    @Serializable
    data object CallThink : AppRoute { override val name get() = "CallThink" }

    @Serializable
    data object VoiceCall : AppRoute { override val name get() = "VoiceCall" }

    @Serializable
    data object VideoModel : AppRoute { override val name get() = "VideoModel" }

    @Serializable
    data object VoicePacks : AppRoute { override val name get() = "VoicePacks" }

    @Serializable
    data object MiniApps : AppRoute { override val name get() = "MiniApps" }
}

internal fun com.shlok.ezer.core.self.SelfScreen.route(): AppRoute = when (this) {
    com.shlok.ezer.core.self.SelfScreen.Chat -> AppRoute.Chat
    com.shlok.ezer.core.self.SelfScreen.Settings -> AppRoute.Settings()
    com.shlok.ezer.core.self.SelfScreen.Memory -> AppRoute.Memory
    com.shlok.ezer.core.self.SelfScreen.Plans -> AppRoute.Plans
    com.shlok.ezer.core.self.SelfScreen.Browser -> AppRoute.Browser
    com.shlok.ezer.core.self.SelfScreen.Models -> AppRoute.Models
    com.shlok.ezer.core.self.SelfScreen.Usage -> AppRoute.Usage
    com.shlok.ezer.core.self.SelfScreen.About -> AppRoute.About
}

enum class PageStyle {
    
    PlainList,
    
    Own,
}

val AppRoute.style: PageStyle
    get() = when (this) {
        is AppRoute.Settings, AppRoute.Models, AppRoute.Usage, AppRoute.SpeechModel, AppRoute.VoiceModel, AppRoute.ImageModel, AppRoute.VideoModel,
        AppRoute.VoicePacks, AppRoute.VoiceServices, AppRoute.VoiceCatalog, AppRoute.RealtimeVoice, AppRoute.CallMode, AppRoute.CallThink,
        AppRoute.Persona, AppRoute.About, AppRoute.License, AppRoute.UpdateMirrors, AppRoute.Browser, is AppRoute.Files, AppRoute.Memory, AppRoute.Skills,
        AppRoute.Plans, AppRoute.MiniApps, is AppRoute.PhoneSetup, AppRoute.Teach, is AppRoute.Calls,
        -> PageStyle.PlainList
        AppRoute.Chat, AppRoute.Welcome, AppRoute.ModelSetup, AppRoute.VoiceCall, is AppRoute.Run, is AppRoute.Source,
        is AppRoute.Report, is AppRoute.Playback,
        -> PageStyle.Own
    }

@Composable
fun RouteStyle(style: PageStyle, content: @Composable () -> Unit) {
    when (style) {
        PageStyle.PlainList -> com.shlok.ezer.ui.components.PlainListTheme(content)
        PageStyle.Own -> content()
    }
}

@Stable
class NavStack(initial: List<AppRoute> = listOf(AppRoute.Chat), fromDrawer: Boolean = false) {
    var stack: List<AppRoute> by mutableStateOf(normalize(initial))
        private set

    
    private var fromDrawer = fromDrawer && stack.size > 1

    
    var reopenDrawer: Boolean by mutableStateOf(false)
        private set

    
    var resetSerial: Int by mutableStateOf(0)
        private set

    val current: AppRoute get() = stack.last()
    val canGoBack: Boolean get() = stack.size > 1

    
    fun push(route: AppRoute) {
        if (route == AppRoute.Chat) return reset()
        stack = (if (current.name == route.name) stack.dropLast(1) else stack) + route
    }

    
    fun pushFromDrawer(route: AppRoute) {
        fromDrawer = true
        push(route)
    }

    fun back(): Boolean {
        if (!canGoBack) return false
        stack = stack.dropLast(1)
        if (!canGoBack && fromDrawer) {
            fromDrawer = false
            reopenDrawer = true
        }
        return true
    }

    
    fun bringToTop(route: AppRoute) {
        if (route == AppRoute.Chat) return reset()
        val at = stack.indexOfFirst { it.name == route.name }
        stack = (if (at < 0) stack else stack.take(at)) + route
    }

    
    fun leave(route: AppRoute) {
        if (route == AppRoute.Chat || route !in stack) return
        if (current == route) back() else stack = stack - route
    }

    /** [route] was opened for something that is done now. The page stays, and coming back to it does not repeat it. */
    fun settle(route: AppRoute, settled: AppRoute) {
        stack = stack.map { if (it == route) settled else it }
    }

    fun drawerReopened() {
        reopenDrawer = false
    }

    
    fun show(route: AppRoute) {
        fromDrawer = false
        stack = normalize(listOf(route))
    }

    
    fun reset() {
        fromDrawer = false
        reopenDrawer = false
        stack = listOf(AppRoute.Chat)
        resetSerial++
    }

    companion object {
        private const val DRAWER_MARK = "fromDrawer"

        private fun normalize(list: List<AppRoute>): List<AppRoute> =
            listOf(AppRoute.Chat) + list.filter { it != AppRoute.Chat }

        val Saver: Saver<NavStack, ArrayList<String>> = Saver(
            save = { ArrayList(it.stack.map(AppRouteCodec::encode) + listOfNotNull(DRAWER_MARK.takeIf { _ -> it.fromDrawer })) },
            restore = { names ->
                NavStack(names.mapNotNull(AppRouteCodec::decode), fromDrawer = DRAWER_MARK in names)
            },
        )
    }
}

internal object AppRouteCodec {
    /** Pages saved by a version that wrote only their names. Pages that need an id are missing: the id is not known. */
    private val byName: Map<String, AppRoute> = listOf(
        AppRoute.Chat, AppRoute.Settings(), AppRoute.Memory, AppRoute.Skills, AppRoute.Plans, AppRoute.Browser,
        AppRoute.Files(), AppRoute.PhoneSetup(), AppRoute.Models, AppRoute.Usage, AppRoute.SpeechModel,
        AppRoute.VoiceModel, AppRoute.ImageModel, AppRoute.Welcome, AppRoute.ModelSetup, AppRoute.About,
        AppRoute.License, AppRoute.UpdateMirrors, AppRoute.Teach, AppRoute.Calls(), AppRoute.Persona,
        AppRoute.VoiceCatalog, AppRoute.RealtimeVoice, AppRoute.VoiceServices, AppRoute.CallMode,
        AppRoute.CallThink, AppRoute.VoiceCall, AppRoute.VideoModel, AppRoute.VoicePacks, AppRoute.MiniApps,
    ).associateBy { it.name }

    fun encode(route: AppRoute): String = Json.encodeToString(AppRoute.serializer(), route)

    /** Null for anything this version does not know. */
    fun decode(saved: String): AppRoute? =
        byName[saved] ?: try {
            Json.decodeFromString(AppRoute.serializer(), saved)
        } catch (_: IllegalArgumentException) {
            null
        }
}

@Composable
fun rememberNavStack(first: AppRoute = AppRoute.Chat): NavStack =
    rememberSaveable(saver = NavStack.Saver) { NavStack(listOf(first)) }
