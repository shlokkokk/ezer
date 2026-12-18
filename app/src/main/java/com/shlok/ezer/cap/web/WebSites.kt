package com.shlok.ezer.cap.web

import android.content.Context
import android.webkit.WebView

object WebSites {
    fun registry(context: Context): SiteRegistry = WebOwner.of(context).webSites

    
    fun clearCache(context: Context, open: List<WebView> = emptyList()) {
        open.firstOrNull()?.let {
            runCatching { it.clearCache(true) }
            return
        }
        val tmp = WebTab(context.applicationContext, "clear", "settings")
        try {
            runCatching { tmp.view.clearCache(true) }
        } finally {
            tmp.destroy()
        }
    }
}
