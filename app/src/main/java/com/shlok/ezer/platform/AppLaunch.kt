package com.shlok.ezer.platform

import android.content.ComponentName
import android.content.Context
import android.content.Intent

/**
 * Resolves app entry component names and launch intents through the platform layer
 * so lower layers (`cap`, services) never reference `MainActivity` directly.
 */
object AppLaunch {
    const val MAIN_PAGE_CLASS = "com.shlok.ezer.ui.MainActivity"
    const val SELF_CHECK_PAGE_CLASS = "com.shlok.ezer.selfcheck.SelfCheckTargetActivity"

    fun mainIntent(context: Context): Intent =
        Intent(Intent.ACTION_MAIN).setComponent(ComponentName(context.packageName, MAIN_PAGE_CLASS))

    /** Opens the main page without an action, for intents that carry extras or flags of their own. */
    fun mainPage(context: Context): Intent = Intent().setClassName(context, MAIN_PAGE_CLASS)
}
