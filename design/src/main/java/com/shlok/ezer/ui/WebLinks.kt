package com.shlok.ezer.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.shlok.ezer.design.R
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.platform.InAppLinks

fun openInBrowser(context: Context, url: String) {
    val web = url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)
    if (web && InAppLinks.open?.invoke(url) == true) return
    openInSystemBrowser(context, url)
}

fun openInSystemBrowser(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, tr(R.string.about_no_browser), Toast.LENGTH_SHORT).show()
    }
}
