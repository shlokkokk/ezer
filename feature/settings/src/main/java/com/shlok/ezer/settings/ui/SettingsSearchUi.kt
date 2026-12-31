package com.shlok.ezer.settings.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.shlok.ezer.ui.components.EmptyNote
import com.shlok.ezer.ui.components.FoundText
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.Hairline
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.SearchField
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerSize
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.settings

@Composable
internal fun SettingsSearchBar(query: String, onQuery: (String) -> Unit, onFocus: (Boolean) -> Unit = {}) {
    SearchField(
        query, onQuery, S.settings.searchHint,
        Modifier.testTag("settings-search-input").onFocusChanged { onFocus(it.isFocused) },
        onClear = { onQuery("") }, clearTag = "settings-search-clear",
    )
}

/** What was opened from the search before, to go back to with one tap. Shows while the empty search box has the cursor. */
@Composable
internal fun SettingsSearchAgain(recent: List<String>, available: List<SettingsSearchEntry>, onOpen: (SettingsSearchEntry) -> Unit) {
    val items = remember(available, recent) {
        SettingsSearchIndex.resolve(recent.mapNotNull { id -> available.find { it.id == id } }.take(AGAIN_ROWS))
    }
    if (items.isEmpty()) return
    GroupLabel(S.settings.searchAgain)
    GroupCard(Modifier.testTag("settings-search-again")) {
        items.forEachIndexed { i, item ->
            if (i > 0) Hairline(EzerTheme.rowInset)
            SettingsSearchResultRow(SettingsSearchHit(item, emptyList(), emptyList())) { onOpen(item.entry) }
        }
    }
}

@Composable
internal fun SettingsSearchResults(
    query: String,
    available: List<SettingsSearchEntry>,
    recent: List<String>,
    onOpen: (SettingsSearchEntry) -> Unit,
) {
    val resources = LocalContext.current.resources
    val configuration = LocalConfiguration.current
    val items = remember(available, resources, configuration) { SettingsSearchIndex.resolve(available) }
    val hits = remember(items, query, recent) { SettingsSearch.search(items, query, recent) }
    if (hits.isEmpty()) {
        EmptyNote(S.settings.searchEmpty, Modifier.testTag("settings-search-empty"), icon = EzerIcons.Search)
        return
    }
    GroupCard(Modifier.testTag("settings-search-results")) {
        hits.forEachIndexed { i, hit ->
            // A row keeps its pen line while more is typed, also when it moves up.
            key(hit.item.entry.id) {
                if (i > 0) Hairline(EzerTheme.rowInset)
                SettingsSearchResultRow(hit) { onOpen(hit.item.entry) }
            }
        }
    }
}

@Composable
private fun SettingsSearchResultRow(hit: SettingsSearchHit, onClick: () -> Unit) {
    val c = EzerTheme.colors
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = EzerSize.RowMin).padding(horizontal = EzerTheme.rowInset)
            .testTag("settings-search-${hit.item.entry.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f).padding(vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            FoundText(
                hit.item.title, hit.titleMatches, Modifier.testTag("settings-found-title"), style = EzerType.Body,
                color = if (hit.titleMatches.isEmpty()) c.ink else c.ink2,
            )
            if (hit.item.path.isNotEmpty()) FoundText(hit.item.path, hit.pathMatches, style = EzerType.Caption, color = c.ink3, pen = false)
        }
        if (hit.again) Icon(EzerIcons.Clock, S.settings.searchAgain, Modifier.size(16.dp).testTag("settings-found-again"), tint = c.ink3)
        RowChevron()
    }
}

private const val AGAIN_ROWS = 4
