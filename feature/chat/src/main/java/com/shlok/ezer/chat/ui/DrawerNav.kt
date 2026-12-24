package com.shlok.ezer.chat.ui

import android.content.Context
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.onClick
import com.shlok.ezer.strings.chat

/** [short] fits under an icon, [label] is the full name. [about] is what a wide tile says while there is nothing new. */
internal data class DrawerEntry(
    val key: String, val icon: ImageVector, val label: String, val short: String, val about: String, val tag: String, val onClick: () -> Unit,
)

internal const val NAV_DIVIDER = "|"

internal val DefaultNavOrder = listOf("connect", "channels", "browser", "saved", "plans", NAV_DIVIDER, "files", "mini", "calls", "teach")

private val RaisedNav = listOf("connect", "channels", "browser")

internal fun normalizeNavOrder(saved: List<String>?, keys: List<String>): List<String> {
    val base = saved?.takeIf { NAV_DIVIDER in it }?.let { s -> if ("connect" in s) s else RaisedNav + (s - RaisedNav.toSet()) } ?: DefaultNavOrder
    val kept = base.filter { it == NAV_DIVIDER || it in keys }.distinct()
    return kept + keys.filter { it !in kept }
}

internal fun moveNav(order: List<String>, key: String, to: Int): List<String> {
    val rest = order - key
    return rest.toMutableList().apply { add(to.coerceIn(0, rest.size), key) }
}

internal fun pinNav(order: List<String>, key: String): List<String> = moveNav(order, key, (order - key).indexOf(NAV_DIVIDER))

internal fun unpinNav(order: List<String>, key: String): List<String> = moveNav(order, key, (order - key).indexOf(NAV_DIVIDER) + 1)

internal object DrawerNavPrefs {
    private const val PREFS = "drawer_nav"
    private const val ORDER = "order"
    private const val WIDE = "wide"
    private const val KNOWN = "board_known"
    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun order(context: Context): List<String>? = prefs(context).getString(ORDER, null)?.split(',')
    fun setOrder(context: Context, order: List<String>) = prefs(context).edit().putString(ORDER, order.joinToString(",")).apply()
    /** Null until a size was changed, and empty when every tile was made small. */
    fun wide(context: Context): Set<String>? = prefs(context).getString(WIDE, null)?.split(',')?.filter(String::isNotEmpty)?.toSet()
    fun setWide(context: Context, keys: Set<String>) = prefs(context).edit().putString(WIDE, keys.joinToString(",")).apply()
    /** Somebody held a tile before, so nobody has to be told. */
    fun boardKnown(context: Context): Boolean = prefs(context).getBoolean(KNOWN, false)
    fun setBoardKnown(context: Context) = prefs(context).edit().putBoolean(KNOWN, true).apply()
}
