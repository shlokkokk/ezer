package com.shlok.ezer.settings.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design

/** The settings for a search that lies outside of them. */
object SettingsFinder {
    class Found(val id: String, val title: String, val path: String, val aliases: List<String>)

    /** Seen by settings that are open already, too. */
    internal var asked: String? by mutableStateOf(null)
        private set

    /** Left out is what only some phones or builds have: the settings know that, this does not. */
    fun all(extras: List<SettingsSearchExtra>, personas: Boolean): List<Found> {
        return SettingsSearchIndex.resolve(here(extras, personas)).map { Found(it.entry.id, it.title, it.path, it.aliases) }
    }

    private fun here(extras: List<SettingsSearchExtra>, personas: Boolean) = SettingsSearchIndex.available(
        setOf(SettingsRequirement.McpServers, SettingsRequirement.Memory, SettingsRequirement.ModelSubPages) +
            (if (personas) setOf(SettingsRequirement.Personas) else emptySet()),
        extras,
    )

    /**
     * Each way as a text names it, from "Settings" on, with the id of where it leads. A group that is no page of its own may be
     * left out of the way.
     */
    fun ways(extras: List<SettingsSearchExtra>, personas: Boolean): Map<String, String> = buildMap {
        val entries = here(extras, personas)
        val pages = entries.map { it.title }.toSet()
        for (short in listOf(false, true)) for (e in entries) {
            val names = listOf(S.design.settingsTitle) + e.path.filter { !short || it in pages }.map { it() } + e.title()
            putIfAbsent(names.joinToString(" › "), e.id)
        }
    }

    /** Where a tapped way leads. */
    sealed interface Target {
        data class Page(val page: SettingsPage, val item: String?) : Target
        data class Route(val route: SettingsRoute) : Target

        /** Only the settings themselves can open it: ask for it, then show them. */
        data object Asked : Target
    }

    fun target(id: String, extras: List<SettingsSearchExtra>): Target? =
        when (val to = SettingsSearchIndex.available(SettingsRequirement.entries.toSet(), extras).find { it.id == id }?.destination) {
            null -> null
            is SettingsDestination.Page -> Target.Page(to.page, to.item)
            SettingsDestination.Proxy -> Target.Asked
            else -> to.way().run { routes.lastOrNull()?.let(Target::Route) ?: Target.Page(trail.page, null) }
        }

    /** The settings that open next go there, with the pages above it below. */
    fun ask(id: String) { asked = id }

    /** What was asked for is not wanted any more. */
    fun forget() { asked = null }

    internal fun take(): String? = asked.also { asked = null }
}
