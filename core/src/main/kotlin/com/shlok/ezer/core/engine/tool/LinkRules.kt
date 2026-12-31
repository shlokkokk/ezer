package com.shlok.ezer.core.engine.tool

import java.util.Locale

/** Which links and settings pages a task may open, and which site belongs to which app. */
object LinkRules {
    const val APP_DETAILS = "android.settings.APPLICATION_DETAILS_SETTINGS"

    /** In the order the model reads them. */
    val SETTINGS_ACTIONS: Set<String> = """
        SETTINGS WIFI_SETTINGS BLUETOOTH_SETTINGS DISPLAY_SETTINGS SOUND_SETTINGS BATTERY_SAVER_SETTINGS APPLICATION_DETAILS_SETTINGS APPLICATION_SETTINGS
        DATE_SETTINGS LOCALE_SETTINGS DEVICE_INFO_SETTINGS LOCATION_SOURCE_SETTINGS INTERNAL_STORAGE_SETTINGS ACCESSIBILITY_SETTINGS NFC_SETTINGS
        AIRPLANE_MODE_SETTINGS DATA_USAGE_SETTINGS NOTIFICATION_SETTINGS ZEN_MODE_SETTINGS CAST_SETTINGS HOTSPOT_SETTINGS VPN_SETTINGS
        MANAGE_DEFAULT_APPS_SETTINGS
    """.trim().split(Regex("\\s+")).mapTo(LinkedHashSet()) { "android.settings.$it" }

    /** Links that reach into files, other apps' parts or a page itself, and not to a place an app shows. */
    val BLOCKED_SCHEMES: Set<String> = setOf("intent", "file", "content", "javascript", "data", "about", "blob")

    val PACKAGE = Regex("^[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+$")

    private val ACTION = Regex("^android\\.settings\\.[A-Z0-9_]+$")
    private val SCHEME = Regex("^([A-Za-z][A-Za-z0-9+.-]*):")
    private val WEB = setOf("http", "https")
    private const val PACKAGE_LINK = "package:"
    private const val LONGEST = 2_000

    /** Null when it may be opened, else what is wrong with it. */
    fun check(action: String?, uri: String?, pkg: String?): String? = when {
        action == null && uri == null -> "Give uri, or action for an Android settings page."
        pkg != null && !PACKAGE.matches(pkg) -> "package must be an Android package name."
        uri != null && (uri.length > LONGEST || uri.any { it.isWhitespace() || it.isISOControl() }) -> "uri must be at most $LONGEST characters without spaces."
        action != null -> page(action, uri, pkg)
        else -> link(uri!!, pkg)
    }

    private fun page(action: String, uri: String?, pkg: String?): String? = when {
        !ACTION.matches(action) -> "action must be an Android settings action (android.settings.*), e.g. ${SETTINGS_ACTIONS.take(3).joinToString()}."
        pkg != null -> "package is not used with action."
        uri != null && !(uri.startsWith(PACKAGE_LINK) && PACKAGE.matches(uri.removePrefix(PACKAGE_LINK))) -> "With action, uri can only be package:<package name>, e.g. package:com.example.app."
        uri == null && action == APP_DETAILS -> "$APP_DETAILS needs uri package:<package name>, e.g. package:com.example.app."
        else -> null
    }

    private fun link(uri: String, pkg: String?): String? {
        val scheme = SCHEME.find(uri)?.groupValues?.get(1)?.lowercase(Locale.ROOT)
        return when {
            scheme == null -> "uri must start with a scheme, e.g. https:// or app://."
            scheme in BLOCKED_SCHEMES -> "$scheme: links are not supported by phone_open_link."
            "$scheme:" == PACKAGE_LINK -> "package: uris are only for action $APP_DETAILS."
            scheme in WEB && pkg == null -> "A web link needs package (the app that should open it); otherwise it would open in a browser."
            else -> null
        }
    }

    /** Whether [uri] leads to a site that belongs to the app [pkg]. [sites] are pairs of app and domain. */
    fun onSite(uri: String?, pkg: String?, sites: Set<Pair<String, String>>): Boolean {
        val web = WebAddress.of(uri ?: return false) ?: return false
        if (pkg == null || web.named || web.port != null) return false
        return sites.any { (app, domain) -> app == pkg && (web.host == domain || web.host.endsWith(".$domain")) }
    }
}
