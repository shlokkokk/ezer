package com.shlok.ezer.core.engine.screen

import com.shlok.ezer.core.screen.uistate.AppCopy
import com.shlok.ezer.core.screen.uistate.ChoiceOption
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.uistate.UserProfile

/** Second copies of apps, which live with another user of the phone. Which of these users belong to the one who holds it. */
object AppCopies {
    const val FLAG_GUEST: Int = 0x4
    const val FLAG_DISABLED: Int = 0x40
    const val FLAG_QUIET_MODE: Int = 0x80
    const val FLAG_EPHEMERAL: Int = 0x100
    const val FLAG_DEMO: Int = 0x200
    const val NO_PROFILE_GROUP: Int = -10_000
    const val TYPE_MANAGED: String = "android.os.usertype.profile.MANAGED"

    private const val EXCLUDED_FLAGS = FLAG_GUEST or FLAG_DISABLED or FLAG_EPHEMERAL or FLAG_DEMO
    private val EXCLUDED_NAMES = setOf("GUEST", "DEMO", "EPHEMERAL", "DISABLED")
    private val DUMP_USER = Regex("UserInfo\\{(\\d+):")
    private val DUMP_PARENT = Regex(" parentId=(-?\\d+)")
    private val DUMP_FLAGS = Regex("^\\s*Flags:\\s*-?\\d+\\s*\\(([^)]*)\\)")

    /** [flagNames]: null when unknown. [mediaShared]: shares its pictures with its parent. */
    data class User(
        val id: Int, val flags: Int, val type: String?, val profileGroupId: Int, val running: Boolean, val unlocked: Boolean = true, val quiet: Boolean = false,
        val mediaShared: Boolean? = null, val hidden: Boolean? = null, val flagNames: List<String>? = null, val parentId: Int? = null,
    )

    enum class Verdict { Copy, Self, Private, Flags, Stopped, Locked, Quiet, NotLinked, NotCopy }

    data class Dumped(val flagNames: List<String>?, val parentId: Int?)

    /** Whether the apps of [user] are copies of those of the user [current], who belongs to [currentGroup]. */
    fun verdict(user: User, current: Int, currentGroup: Int): Verdict {
        val names = user.flagNames.orEmpty().map { it.uppercase() }
        // What a bit stands for differs between phones, so the names count where the phone told them.
        val bits = if (user.flagNames == null) user.flags else 0
        val type = user.type.orEmpty()
        return when {
            user.id == current -> Verdict.Self
            // What was hidden on purpose stays hidden, whatever else is true of it.
            user.hidden == true || names.any { "HIDDEN" in it || "PRIVATE" in it } || "private" in type.lowercase() -> Verdict.Private
            bits and EXCLUDED_FLAGS != 0 || names.any { it in EXCLUDED_NAMES } -> Verdict.Flags
            !user.running -> Verdict.Stopped
            !user.unlocked -> Verdict.Locked
            user.quiet || user.flags and FLAG_QUIET_MODE != 0 || "QUIET_MODE" in names -> Verdict.Quiet
            user.parentId != current && (user.profileGroupId == NO_PROFILE_GROUP || user.profileGroupId != currentGroup) -> Verdict.NotLinked
            type == TYPE_MANAGED || "clone" in type.lowercase() || names.any { "CLONE" in it } || user.mediaShared == true -> Verdict.Copy
            else -> Verdict.NotCopy
        }
    }

    /** The group of [user]. One that was never put into a group leads its own. */
    fun groupOf(user: Int, users: List<User>): Int = users.firstOrNull { it.id == user }?.profileGroupId?.takeIf { it != NO_PROFILE_GROUP } ?: user

    fun usable(current: Int, users: List<User>): List<Int> = groupOf(current, users).let { group -> users.filter { verdict(it, current, group) == Verdict.Copy }.map { it.id } }

    /** For the log: no names. */
    fun summary(current: Int, users: List<User>): String {
        val group = groupOf(current, users)
        val others = users.filter { it.id != current }
        if (others.isEmpty()) return "no other users"
        return "${others.size} other, ${usable(current, users).size} usable: " + others.joinToString("; ") { u ->
            listOfNotNull(
                "${u.id}", "flags=0x${u.flags.toString(16)}", u.flagNames?.joinToString("|", "(", ")"), "type=${u.type ?: "?"}", "group=${u.profileGroupId}", u.parentId?.let { "parent=$it" },
                if (!u.running) "stopped" else if (u.unlocked) "unlocked" else "locked", "-> ${verdict(u, current, group).name.lowercase()}",
            ).joinToString(" ")
        }
    }

    /** What `dumpsys user` says about each user. */
    fun parseDumpsys(output: String): Map<Int, Dumped> {
        val all = LinkedHashMap<Int, Dumped>()
        var id: Int? = null
        for (line in output.lines()) {
            val user = DUMP_USER.find(line)?.groupValues?.get(1)
            if (user != null) {
                id = user.toIntOrNull()
                id?.let { all[it] = Dumped(null, DUMP_PARENT.find(line)?.groupValues?.get(1)?.toIntOrNull()) }
                continue
            }
            val names = DUMP_FLAGS.find(line)?.groupValues?.get(1) ?: continue
            val told = names.split('|').map { it.trim() }.filter { it.isNotEmpty() }
            id?.let { i -> all[i] = all.getValue(i).copy(flagNames = told) }
        }
        return all
    }

    /** One entry for each app of the user, package and name, that another user has as well. */
    fun copies(apps: List<Pair<String, String>>, users: List<UserProfile>, packages: Map<Int, Set<String>>): List<AppCopy> =
        apps.flatMap { (pkg, _) -> users.filter { pkg in packages[it.id].orEmpty() }.map { AppCopy(pkg, it.id, it.name) } }
}

/** The window that asks which copy of an app to open. */
object LaunchChooser {
    /** What it offers, or null when it is another window. [profiles]: the names of the other users, which copies carry. */
    fun options(appLabel: String, elements: List<UiElement>, profiles: List<String>): List<ChoiceOption>? {
        val names = optionIndices(appLabel, elements)?.map { elements[it].name.trim() } ?: return null
        val app = key(appLabel)
        val others = profiles.map(::key).filter { it.isNotEmpty() }
        return names.map { name ->
            val key = key(name)
            ChoiceOption(name, when {
                others.any { it in key } -> true
                key == app && names.count { key(it) == app } == 1 -> false
                else -> null
            })
        }
    }

    fun optionIndices(appLabel: String, elements: List<UiElement>): List<Int>? {
        val app = key(appLabel)
        if (app.isEmpty()) return null
        return elements.indices.filter { elements[it].clickable && app in key(elements[it].name) }.takeIf { it.isNotEmpty() }
    }

    private fun key(text: String) = text.lowercase().filterNot(Char::isWhitespace)
}
