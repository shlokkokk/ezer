package com.shlok.ezer.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.CompositionLocalProvider
import com.shlok.ezer.ui.theme.LocalFlatGroup
import com.shlok.ezer.ui.theme.LocalRowInset
import com.shlok.ezer.ui.theme.LocalPageMargin
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerRadius
import com.shlok.ezer.ui.theme.EzerSpace
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design

@Composable
fun LazyPage(
    title: String, onBack: () -> Unit, state: LazyListState, right: (@Composable RowScope.() -> Unit)? = null,
    between: Dp = 0.dp, listModifier: Modifier = Modifier, content: LazyListScope.() -> Unit,
) {
    PageBackground {
        Column(Modifier.fillMaxSize()) {
            val collapse = rememberTitleCollapse(state)
            TopBar(title, EzerIcons.Back, onBack, S.design.back, right = right, collapse = collapse)
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val sides = pageSides(maxWidth)
                LazyColumn(
                    listModifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars),
                    state = state, verticalArrangement = Arrangement.spacedBy(between),
                    contentPadding = PaddingValues(start = sides, end = sides, bottom = EzerSpace.S24),
                ) {
                    item(key = "page-title", contentType = 3) { PageTitle(title, collapse) }
                    content()
                }
            }
        }
    }
}

class CardRows {
    class Entry(val key: String?, val isRow: Boolean, val content: @Composable (first: Boolean) -> Unit)

    val entries = ArrayList<Entry>()

    
    fun row(key: String? = null, content: @Composable (first: Boolean) -> Unit) {
        entries += Entry(key, true, content)
    }

    fun note(content: @Composable () -> Unit) {
        entries += Entry(null, false) { content() }
    }
}

private fun cardRowShape(i: Int, n: Int): RoundedCornerShape {
    val r = EzerRadius.Card
    return RoundedCornerShape(
        topStart = if (i == 0) r else 0.dp, topEnd = if (i == 0) r else 0.dp,
        bottomStart = if (i == n - 1) r else 0.dp, bottomEnd = if (i == n - 1) r else 0.dp,
    )
}

fun LazyListScope.card(id: String, build: CardRows.() -> Unit) {
    val entries = CardRows().apply(build).entries
    if (entries.isEmpty()) return
    val firstRow = entries.indexOfFirst { it.isRow }
    val seen = HashSet<String>()
    val keys = entries.mapIndexed { i, e -> e.key?.let { "$id/k:$it" }?.takeIf(seen::add) ?: "$id/#$i" }
    itemsIndexed(entries, key = { i, _ -> keys[i] }, contentType = { _, e -> if (e.isRow) 1 else 0 }) { i, e ->
        val margin = LocalPageMargin.current
        val gap = if (i == entries.lastIndex) 12.dp else 0.dp
        if (margin != null) Box(Modifier.fillMaxWidth().bleed(margin).padding(bottom = gap)) {
            CompositionLocalProvider(LocalPageMargin provides null, LocalRowInset provides margin, LocalFlatGroup provides true) { e.content(i == firstRow) }
        } else Box(
            Modifier.fillMaxWidth().padding(bottom = gap)
                .clip(cardRowShape(i, entries.size)).background(EzerTheme.colors.surface),
        ) { Contained { e.content(i == firstRow) } }
    }
}

fun LazyListScope.label(id: String, text: @Composable () -> String) {
    item(key = "label:$id", contentType = 2) { GroupLabel(text()) }
}
