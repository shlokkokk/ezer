package com.shlok.ezer.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.shlok.ezer.platform.InAppLinks
import com.shlok.ezer.ui.components.showNotice
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design

fun openInBrowser(context: Context, url: String) {
    val web = url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)
    if (web && InAppLinks.open?.invoke(url) == true) return
    openInSystemBrowser(context, url)
}

/** For a link the user comes back from to go on where they were: a page in Ezer would take the place of the half-filled form. */
fun openInSystemBrowser(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
    } catch (e: ActivityNotFoundException) {
        context.showNotice(S.design.aboutNoBrowser)
    }
}
