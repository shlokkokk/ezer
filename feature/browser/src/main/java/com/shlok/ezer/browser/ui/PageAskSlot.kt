package com.shlok.ezer.browser.ui

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Asking about the open page. The app fills it in, so the browser does not know chat or the capsule. */
interface PageAskSlot {
    /** True while only the bar under the page shows. False while a panel or card covers part of the page. */
    val barOnly: Boolean
    fun onPage(url: String?)
    fun touched()
    fun askAbout(text: String)

    @Composable
    fun BoxScope.Overlay(site: String, pageTitle: String)

    @Composable
    fun Bar(modifier: Modifier)
}
