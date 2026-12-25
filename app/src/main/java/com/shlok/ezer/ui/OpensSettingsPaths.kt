package com.shlok.ezer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import com.shlok.ezer.settings.FeatureFlags
import com.shlok.ezer.settings.ui.SettingsFinder
import com.shlok.ezer.settings.ui.SettingsRoute
import com.shlok.ezer.ui.components.LocalSettingsPaths
import com.shlok.ezer.ui.components.SettingsPaths

/**
 * A way to a settings page, named in a text, opens on top of the page the text is on, so back returns to the text.
 * Not while Ezer is being set up: the steps there have an order.
 */
@Composable
internal fun OpensSettingsPaths(nav: NavStack, setup: Boolean, navigator: ShellSettingsNavigator) {
    val paths = LocalSettingsPaths.current
    val flags = FeatureFlags.get(LocalContext.current)
    val at = nav.current
    DisposableEffect(paths, at, setup, navigator) {
        paths.guide = if (setup) null else SettingsPaths.Guide(waysFrom(at, SettingsFinder.ways(settingsOfOtherFeatures, flags.persona()))) { openSetting(it, nav, navigator) }
        onDispose { paths.guide = null }
    }
}

/** Without the ways to the page that is open: such a link would do nothing. */
internal fun waysFrom(at: AppRoute, all: Map<String, String>): Map<String, String> = all.filterValues { id ->
    val to = SettingsFinder.target(id, settingsOfOtherFeatures)
    val stays = to is SettingsFinder.Target.Route && when (to.route) {
        SettingsRoute.Models, is SettingsRoute.ModelsAt -> at == AppRoute.Models
        else -> pageOf(to.route)?.name == at.name
    }
    to != null && !stays
}

/** The page [route] shows, found by asking the table of the shell with a stack of its own. */
private fun pageOf(route: SettingsRoute): AppRoute? = when (route) {
    // These also leave a note for the page they open.
    is SettingsRoute.ModelsAt, is SettingsRoute.CallsAt, is SettingsRoute.Conversation -> null
    else -> NavStack().also { ShellSettingsNavigator(it, { null }, {}).open(route) }.current
}

internal fun openSetting(id: String, nav: NavStack, navigator: ShellSettingsNavigator) {
    when (val to = SettingsFinder.target(id, settingsOfOtherFeatures)) {
        is SettingsFinder.Target.Page -> nav.push(AppRoute.Settings(to.page, to.item))
        is SettingsFinder.Target.Route -> navigator.open(to.route)
        SettingsFinder.Target.Asked -> {
            SettingsFinder.ask(id)
            if (nav.current !is AppRoute.Settings) nav.push(AppRoute.Settings())
        }
        null -> Unit
    }
}
