package com.shlok.ezer.ui.components

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design

@Composable
fun Page(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    val scrollState = rememberSaveable(saver = androidx.compose.foundation.ScrollState.Saver) {
        androidx.compose.foundation.ScrollState(0)
    }
    PageBackground {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars).windowInsetsPadding(WindowInsets.ime)) {
            val collapse = rememberTitleCollapse(scrollState)
            TopBar(title, EzerIcons.Back, onBack, S.design.back, collapse = collapse)
            val page = remember(scrollState) { PageScroll(scrollState) }
            PageColumn(Modifier.weight(1f).onGloballyPositioned { page.viewport = it.boundsInWindow() }.verticalScroll(scrollState)) {
                PageTitle(title, collapse)
                CompositionLocalProvider(LocalPageScroll provides page) { content() }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}
