package com.shlok.ezer.core.engine.tool

import kotlinx.serialization.json.JsonObject

/**
 * Names that tools had before. For something saved they still find the tool. For the model they never run anything: it is told the present name.
 * [present] are the tools there are now, and none of them is ever read as an old name.
 */
class FormerNames(present: Collection<String>, table: Table = OLD_TOOL_NAMES) {
    /**
     * [renamed]: an old name to what it is now, several when two tools shared it. [split]: an old name whose work is done by two tools now.
     * [retired]: an old name to what to do instead.
     */
    class Table(val renamed: Map<String, List<String>>, val split: Map<String, List<String>> = emptyMap(), val retired: Map<String, String> = emptyMap())

    private val here = present.toSet()
    private val split = table.split.filterKeys { it !in here }
    private val now = (table.renamed + split).filterKeys { it !in here }.mapValues { (_, to) -> to.filter(here::contains) }.filterValues { it.isNotEmpty() }
    private val retired = table.retired.filterKeys { it !in here }

    val names: Set<String> get() = now.keys

    fun replacements(name: String): List<String> = now[name].orEmpty()

    /** [args] can say which of several is meant. */
    fun replacements(name: String, args: JsonObject): List<String> {
        val all = replacements(name)
        if (name !in split) return all
        val kind = args.textAt("kind") ?: args.textAt("name")?.substringBefore(':', "")
        return KINDS[kind?.trim()?.lowercase()]?.let { area -> all.filter { it.startsWith(area) } }?.ifEmpty { null } ?: all
    }

    fun retiredAs(name: String): String? = retired[name]

    /** The present name of something saved. When two tools shared the old name, the first one that [accept] takes. */
    fun resolve(name: String, accept: (String) -> Boolean = { true }): String? = replacements(name).firstOrNull(accept)

    /** Brings the text of a guide up to date. A bare word that could be an ordinary one ("tap") stays. */
    fun rewrite(given: String): String {
        // "Call `finish`" turns into what to do instead. Without the word before it, only a quoted name is surely one.
        val text = retired.entries.fold(given) { t, (name, now) -> Regex("(?:\\b[Cc]all\\s+)?`" + name + "`|\\b[Cc]all\\s+" + name + "\\b").replace(t, Regex.escapeReplacement(now)) }
        return BARE.replace(QUOTED.replace(text) { m -> instead(m.groupValues[1], "`") ?: m.value }) { m -> instead(m.value, "") ?: m.value }
    }

    private fun instead(name: String, quote: String): String? =
        retired[name] ?: now[name]?.joinToString(" / ") { quote + it + quote }

    private companion object {
        val QUOTED = Regex("`([a-z][a-z0-9_]*)`")
        val BARE = Regex("(?<![A-Za-z0-9_`])[a-z][a-z0-9]*(?:_[a-z0-9]+)+(?![A-Za-z0-9_`])")
        val KINDS = mapOf("app" to "knowledge_", "site" to "knowledge_", "skill" to "skill_", "personal" to "skill_")
    }
}

private val PHONE_AND_WEB = mapOf(
    "observe" to "observe", "dump_elements" to "list_elements", "screenshot" to "screenshot", "screen_description" to "describe",
    "locate_on_screen" to "find_visually", "tap" to "tap", "scroll" to "scroll", "swipe" to "swipe", "type_text" to "type_text",
    "clear_text" to "clear_text", "back" to "back", "press_key" to "press_key", "check_screen" to "diagnose",
)
private val PHONE_ONLY = listOf(
    "set_wheel", "list_apps", "launch_app", "take_user_app", "present_to_user", "app_after_task", "share_text", "share_audio", "share_image",
    "share_video", "open_link", "set_alarm", "set_timer", "show_alarms", "add_calendar_event", "calendar_bulk_insert",
)
private val WEB_ONLY = listOf(
    "navigate", "read_page", "evaluate_js", "run_site_command", "tabs", "downloads", "upload", "site_mode", "script", "interact", "capture", "keep_open",
)

/** Saved routes, records and guides use these, so an entry is never taken out. */
val OLD_TOOL_NAMES = FormerNames.Table(
    renamed = buildMap {
        PHONE_AND_WEB.forEach { (was, now) -> put(was, listOf("phone_$now", "web_$now")) }
        PHONE_ONLY.forEach { put(it, listOf("phone_$it")) }
        WEB_ONLY.forEach { put("browser_$it", listOf("web_$it")) }
        put("browser_wait", listOf("web_wait_for"))
        PHONE_AND_WEB.filter { (was, now) -> was != now }.forEach { (was, now) -> for (on in listOf("phone_", "web_")) put(on + was, listOf(on + now)) }
        put("run_script", listOf("run_bundled_script"))
        put("report_barrier", listOf("handle_obstacle"))
        put("report_failure", listOf("end_not_done"))
        put("request_input", listOf("ask_user"))
        put("user_takeover", listOf("hand_to_user"))
        put("recall_screenshot", listOf("view_past_screens"))
        put("list_folder_files", listOf("list_device_files"))
        put("list_device_directory_hints", listOf("list_device_files"))
    },
    split = mapOf("find_skills" to listOf("knowledge_search", "skill_search"), "skill_view" to listOf("knowledge_read", "skill_read")),
    retired = mapOf("finish" to "reply to the user with your answer as text, without calling any tool", "phone_ask_app_ai" to "read the app's own screens yourself"),
)
