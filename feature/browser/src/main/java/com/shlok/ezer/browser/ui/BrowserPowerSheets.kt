package com.shlok.ezer.browser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.shlok.ezer.browser.BrowserTab
import com.shlok.ezer.browser.FindState
import com.shlok.ezer.browser.RecentItem
import com.shlok.ezer.browser.SiteFace
import com.shlok.ezer.browser.StartPageModel
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.browser
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.device
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ConfirmDialog
import com.shlok.ezer.ui.components.EmptyNote
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerSheet
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.Hairline
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.Question
import com.shlok.ezer.ui.components.fieldBox
import com.shlok.ezer.ui.components.nameWhenEmpty
import com.shlok.ezer.ui.components.rememberAsk
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserMenuSheet(tabsCount: Int, onDismiss: () -> Unit, onTabs: () -> Unit, onHistory: () -> Unit, onClearData: () -> Unit, onDownloads: () -> Unit = {}) {
    val c = EzerTheme.colors
    EzerSheet(
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp).testTag("browser-menu")) {
            fun act(f: () -> Unit): () -> Unit = { onDismiss(); f() }
            ListRow(
                EzerIcons.Apps, S.browser.tabs, detail = tabsCount.takeIf { it > 0 }?.toString(),
                first = true, onClick = act(onTabs),
            )
            ListRow(EzerIcons.Clock, S.browser.history, onClick = act(onHistory))
            ListRow(EzerIcons.Download, S.browser.downloads, onClick = act(onDownloads))
            ListRow(EzerIcons.Trash, S.browser.clearData, onClick = act(onClearData))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TabsSheet(
    tabs: List<BrowserTab>,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
    onClose: (String) -> Unit,
    onNew: () -> Unit,
    face: ((String) -> SiteFace)? = null,
) {
    val c = EzerTheme.colors
    EzerSheet(
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp).testTag("browser-tabs")) {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(S.browser.tabs, Modifier.weight(1f), style = EzerType.Title, color = c.ink)
                Text(
                    S.browser.newTab,
                    Modifier.clip(EzerShapes.Pill).clickable(role = Role.Button, onClick = onNew).heightIn(min = 48.dp).wrapContentHeight().padding(horizontal = 12.dp),
                    style = EzerType.BodyStrong, color = c.accent,
                )
            }
            if (tabs.isEmpty()) {
                EmptyNote(S.browser.noTabs)
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                tabs.forEachIndexed { i, t ->
                    val site = t.host
                    Box(Modifier.padding(horizontal = 8.dp, vertical = 2.dp).clip(EzerShapes.Card).background(if (t.active) c.accentSoft else Color.Transparent)) {
                        SmallRow(
                            t.title.ifBlank { S.browser.newTab }, site ?: t.url, onClick = { onSelect(t.id) },
                            lead = { if (face != null && site != null) SiteTile(face(site), 28.dp, MiniShape, InitialSmall) else SearchMini(EzerIcons.Globe) },
                            trailing = { CrossButton(S.browser.closeTab) { onClose(t.id) } },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistorySheet(
    pages: List<RecentItem>,
    now: Long,
    onDismiss: () -> Unit,
    onOpen: (RecentItem) -> Unit,
    onRemove: (RecentItem) -> Unit,
    onClear: () -> Unit,
    face: ((String) -> SiteFace)? = null,
) {
    val c = EzerTheme.colors
    var editing by rememberSaveable { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    EzerSheet(
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp).testTag("browser-history")) {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(S.browser.history, Modifier.weight(1f), style = EzerType.Title, color = c.ink)
                if (pages.isNotEmpty()) {
                    Text(
                        if (editing) S.device.done else S.browser.edit,
                        Modifier.clip(EzerShapes.Pill).clickable(role = Role.Button) { editing = !editing }.heightIn(min = 48.dp).wrapContentHeight().padding(horizontal = 12.dp),
                        style = EzerType.BodyStrong, color = c.accent,
                    )
                }
            }
            if (pages.isEmpty()) {
                Text(
                    S.browser.noRecent, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
                    style = EzerType.Body, color = c.ink3,
                )
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                pages.forEachIndexed { i, r ->
                    if (i > 0) Hairline(start = 56.dp)
                    val site = r.host
                    SmallRow(
                        r.title, r.subtitle, onClick = { if (!editing) onOpen(r) },
                        lead = {
                            if (!r.search && face != null && site != null) SiteTile(face(site), 28.dp, MiniShape, InitialSmall)
                            else SearchMini(if (r.search) EzerIcons.Search else EzerIcons.Globe)
                        },
                        trailing = {
                            if (editing) CrossButton(S.browser.removeSite(site = r.title)) { onRemove(r) }
                            else Text(StartPageModel.relativeTime(r.openedAtMs, now), style = EzerType.Hint, color = c.ink3)
                        },
                    )
                }
            }
            if (pages.isNotEmpty()) {
                TextButton(
                    onClick = { clearing = true }, modifier = Modifier.padding(start = 12.dp, top = 4.dp),
                ) { Text(S.browser.clearHistory, color = c.bad) }
            }
        }
    }
    if (clearing) {
        ConfirmDialog(
            Question(S.browser.clearHistoryQ, S.browser.clearHistoryBody, S.design.clear),
            onConfirm = { clearing = false; editing = false; onClear() }, onDismiss = { clearing = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClearDataSheet(onDismiss: () -> Unit, onClear: (history: Boolean, siteData: Boolean, cache: Boolean) -> Unit) {
    val c = EzerTheme.colors
    var history by rememberSaveable { mutableStateOf(true) }
    var siteData by rememberSaveable { mutableStateOf(false) }
    val ask = rememberAsk()
    var cache by rememberSaveable { mutableStateOf(true) }
    EzerSheet(
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp).testTag("browser-clear-data")) {
            Text(
                S.browser.clearData, Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 8.dp),
                style = EzerType.Title, color = c.ink,
            )
            ListRow(EzerIcons.Clock, S.browser.history, first = true, trailing = { EzerSwitch(history, { history = it }, Modifier.semantics { contentDescription = S.browser.history }) })
            ListRow(
                EzerIcons.Globe, S.browser.clearSiteData, note = S.browser.clearSiteDataSub,
                trailing = { EzerSwitch(siteData, { siteData = it }, Modifier.semantics { contentDescription = S.browser.clearSiteData }) },
            )
            ListRow(EzerIcons.Refresh, S.browser.clearCache, trailing = { EzerSwitch(cache, { cache = it }, Modifier.semantics { contentDescription = S.browser.clearCache }) })
            Row(Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                EzerButton(S.design.cancel, onDismiss, Modifier.weight(1f), kind = ButtonKind.Tonal, maxLines = 2)
                EzerButton(
                    S.design.clear,
                    {
                        val lost = if (siteData) S.browser.clearDataBodySites else S.browser.clearDataBody
                        ask(Question(S.browser.clearDataTitle, lost, S.design.clear)) { onClear(history, siteData, cache) }
                    },
                    Modifier.weight(1f), enabled = history || siteData || cache, maxLines = 2,
                )
            }
        }
    }
}

@Composable
fun BrowserFindBar(find: FindState, onQuery: (String) -> Unit, onPrev: () -> Unit, onNext: () -> Unit, onClose: () -> Unit) {
    val c = EzerTheme.colors
    var text by remember(find.active) { mutableStateOf(find.query) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(text) {
        delay(200)
        onQuery(text)
    }
    Row(
        Modifier.fillMaxWidth().background(c.surface).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            Modifier.weight(1f).fieldBox().heightIn(min = 48.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(EzerIcons.Search, null, Modifier.size(16.dp), tint = c.ink3)
            BasicTextField(
                text, { text = it },
                Modifier.weight(1f).padding(horizontal = 8.dp).focusRequester(focus).testTag("browser-find-input").nameWhenEmpty(text, S.browser.find),
                singleLine = true,
                textStyle = EzerType.Body.copy(color = c.ink, textDirection = androidx.compose.ui.text.style.TextDirection.Content),
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            )
        }
        val count = when {
            find.query.isBlank() -> ""
            find.matches == 0 -> S.design.browserFindNoMatches
            else -> "${find.index}/${find.matches}"
        }
        if (count.isNotEmpty()) {
            Text(count, style = EzerType.Hint, color = c.ink3, maxLines = 1, modifier = Modifier.padding(horizontal = 2.dp))
        }
        FindAction(EzerIcons.Back, S.browser.findPrev, onPrev)
        FindAction(EzerIcons.Forward, S.browser.findNext, onNext)
        FindAction(EzerIcons.Close, S.browser.findClose, onClose)
    }
}

@Composable
private fun FindAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, Modifier.size(18.dp), tint = EzerTheme.colors.ink2) }
}

/** The cross at the end of a row, named for a screen reader by what it takes away. */
@Composable
internal fun CrossButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(EzerIcons.Close, label, Modifier.size(16.dp), tint = EzerTheme.colors.ink2) }
}
