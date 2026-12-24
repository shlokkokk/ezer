package com.shlok.ezer.settings.ui

/** The settings for a search that lies outside of them. */
object SettingsFinder {
    class Found(val id: String, val title: String, val path: String, val aliases: List<String>)

    private var asked: String? = null

    /** Left out is what only some phones or builds have: the settings know that, this does not. */
    fun all(extras: List<SettingsSearchExtra>, personas: Boolean): List<Found> {
        val have = setOf(SettingsRequirement.McpServers, SettingsRequirement.Memory, SettingsRequirement.ModelSubPages) +
            (if (personas) setOf(SettingsRequirement.Personas) else emptySet())
        return SettingsSearchIndex.resolve(SettingsSearchIndex.available(have, extras)).map { Found(it.entry.id, it.title, it.path, it.aliases) }
    }

    /** The settings that open next go there, with the pages above it below. */
    fun ask(id: String) { asked = id }

    internal fun take(): String? = asked.also { asked = null }
}
