package com.shlok.ezer

import android.content.Context
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.shlok.ezer.browser.ui.PageAskSlot
import com.shlok.ezer.capsule.PageAskMode
import com.shlok.ezer.capsule.ui.PageAskBar
import com.shlok.ezer.capsule.ui.PageAskOverlay
import com.shlok.ezer.capsule.ui.PageChat
import com.shlok.ezer.contracts.PageAskHost
import kotlinx.coroutines.CoroutineScope

internal class EzerPageAsk(context: Context, page: PageAskHost, scope: CoroutineScope) : PageAskSlot {
    private val chat = PageChat(context.applicationContext, page, scope)

    override val barOnly: Boolean get() = chat.mode == PageAskMode.Bar
    override fun onPage(url: String?) = chat.onPage(url)
    override fun touched() = chat.touched()
    override fun askAbout(text: String) = chat.askAbout(text)

    @Composable
    override fun BoxScope.Overlay(site: String, pageTitle: String) = PageAskOverlay(chat, site, pageTitle)

    @Composable
    override fun Bar(modifier: Modifier) = PageAskBar(chat, modifier)
}
