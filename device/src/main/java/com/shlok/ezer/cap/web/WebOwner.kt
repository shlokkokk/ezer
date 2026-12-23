package com.shlok.ezer.cap.web

import android.content.Context
import com.shlok.ezer.cap.web.cdp.WebDevtools

interface WebOwner {
    val webDevtools: WebDevtools
    val webSites: SiteRegistry
    
    val tabBudget: TabBudget
    
    val pageKeeper: PageKeeper

    companion object {
        fun of(context: Context): WebOwner = context.applicationContext as? WebOwner
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement WebOwner to give the browser's shared state")
    }
}
