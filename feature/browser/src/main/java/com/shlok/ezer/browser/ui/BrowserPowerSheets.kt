package com.shlok.ezer.browser.ui

import androidx.compose.foundation.background
import com.shlok.ezer.ui.components.EzerSheet
import com.shlok.ezer.ui.components.EmptyNote
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.shlok.ezer.feature.browser.R
import com.shlok.ezer.device.R as DeviceR
import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.browser.BrowserTab
import com.shlok.ezer.browser.FindState
import com.shlok.ezer.browser.RecentItem
import com.shlok.ezer.browser.SiteFace
import com.shlok.ezer.browser.StartPageModel
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.ui.components.Hairline
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserMenuSheet(tabsCount: Int, onDismiss: () -> Unit, onTabs: () -> Unit, onHistory: () -> Unit, onClearData: () -> Unit) {
    val c = EzerTheme.colors
    EzerSheet(
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp).testTag("browser-menu")) {
            fun act(f: () -> Unit): () -> Unit = { onDismiss(); f() }
            ListRow(
                EzerIcons.Apps, tr(R.string.browser_tabs), detail = tabsCount.takeIf { it > 0 }?.toString(),
                first = true, onClick = act(onTabs),
            )
            ListRow(EzerIcons.Clock, tr(R.string.browser_history), onClick = act(onHistory))
            ListRow(EzerIcons.Trash, tr(R.string.browser_clear_data), onClick = act(onClearData))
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
                Text(tr(R.string.browser_tabs), Modifier.weight(1f), style = EzerType.Title, color = c.ink)
                Text(
                    tr(R.string.browser_new_tab),
                    Modifier.clip(EzerShapes.Pill).clickable(role = Role.Button, onClick = onNew).padding(horizontal = 10.dp, vertical = 8.dp),
                    style = EzerType.BodyStrong, color = c.accent,
                )
            }
            if (tabs.isEmpty()) {
                EmptyNote(tr(R.string.browser_no_tabs))
            }
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                tabs.forEachIndexed { i, t ->
                    if (i > 0) Hairline(start = 56.dp)
                    ListRow(
                        EzerIcons.Globe,
                        t.title.ifBlank { tr(R.string.browser_new_tab) },
                        subtitle = t.host ?: t.url,
                        first = true,
                        titleColor = if (t.active) c.accent else Color.Unspecified,
                        onClick = { onSelect(t.id) },
                        trailing = {
                            val close = tr(R.string.browser_close_tab)
                            Box(
                                Modifier.size(36.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = close) { onClose(t.id) },
                                contentAlignment = Alignment.Center,
                            ) { Icon(EzerIcons.Close, close, Modifier.size(16.dp), tint = c.ink3) }
                        },
                    )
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
                Text(tr(R.string.browser_history), Modifier.weight(1f), style = EzerType.Title, color = c.ink)
                if (pages.isNotEmpty()) {
                    Text(
                        if (editing) tr(DeviceR.string.done) else tr(R.string.browser_edit),
                        Modifier.clip(EzerShapes.Pill).clickable(role = Role.Button) { editing = !editing }.padding(horizontal = 10.dp, vertical = 8.dp),
                        style = EzerType.BodyStrong, color = c.accent,
                    )
                }
            }
            if (pages.isEmpty()) {
                Text(
                    tr(R.string.browser_no_recent), Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
                    style = EzerType.Body, color = c.ink3,
                )
            }
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                pages.forEachIndexed { i, r ->
                    if (i > 0) Hairline(start = 56.dp)
                    ListRow(
                        if (r.search) EzerIcons.Search else EzerIcons.Globe,
                        r.title, subtitle = r.subtitle, detail = StartPageModel.relativeTime(r.openedAtMs, now),
                        first = true,
                        onClick = { if (!editing) onOpen(r) },
                        trailing = {
                            if (editing) {
                                val remove = tr(R.string.browser_remove_site, r.title)
                                Box(
                                    Modifier.size(36.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = remove) { onRemove(r) },
                                    contentAlignment = Alignment.Center,
                                ) { Icon(EzerIcons.Close, remove, Modifier.size(16.dp), tint = c.ink3) }
                            }
                        },
                    )
                }
            }
            if (pages.isNotEmpty()) {
                TextButton(
                    onClick = { clearing = true }, modifier = Modifier.padding(start = 12.dp, top = 4.dp),
                ) { Text(tr(R.string.browser_clear_history), color = c.bad) }
            }
        }
    }
    if (clearing) {
        EzerDialog(
            onDismissRequest = { clearing = false },
            title = { Text(tr(R.string.browser_clear_history_q)) },
            confirmButton = {
                TextButton(onClick = { clearing = false; editing = false; onClear() }) { Text(tr(DesignR.string.clear)) }
            },
            dismissButton = { TextButton(onClick = { clearing = false }) { Text(tr(DesignR.string.cancel)) } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClearDataSheet(onDismiss: () -> Unit, onClear: (history: Boolean, siteData: Boolean, cache: Boolean) -> Unit) {
    val c = EzerTheme.colors
    var history by rememberSaveable { mutableStateOf(true) }
    var siteData by rememberSaveable { mutableStateOf(true) }
    var cache by rememberSaveable { mutableStateOf(true) }
    EzerSheet(
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp).testTag("browser-clear-data")) {
            Text(
                tr(R.string.browser_clear_data), Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 8.dp),
                style = EzerType.Title, color = c.ink,
            )
            ListRow(EzerIcons.Clock, tr(R.string.browser_history), first = true, trailing = { EzerSwitch(history, { history = it }) })
            ListRow(
                EzerIcons.Globe, tr(R.string.browser_clear_site_data), note = tr(R.string.browser_clear_site_data_sub),
                trailing = { EzerSwitch(siteData, { siteData = it }) },
            )
            ListRow(EzerIcons.Refresh, tr(R.string.browser_clear_cache), trailing = { EzerSwitch(cache, { cache = it }) })
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TextButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text(tr(DesignR.string.cancel)) }
                TextButton(
                    onClick = { onClear(history, siteData, cache) },
                    enabled = history || siteData || cache,
                    modifier = Modifier.weight(1f),
                ) { Text(tr(DesignR.string.clear)) }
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
            Modifier.weight(1f).height(40.dp).background(c.fill, EzerShapes.Pill).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(EzerIcons.Search, null, Modifier.size(16.dp), tint = c.ink3)
            BasicTextField(
                text, { text = it },
                Modifier.weight(1f).padding(horizontal = 8.dp).focusRequester(focus).testTag("browser-find-input"),
                singleLine = true,
                textStyle = EzerType.Body.copy(color = c.ink, textDirection = androidx.compose.ui.text.style.TextDirection.Content),
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            )
        }
        val count = when {
            find.query.isBlank() -> ""
            find.matches == 0 -> tr(DesignR.string.browser_find_no_matches)
            else -> "${find.index}/${find.matches}"
        }
        if (count.isNotEmpty()) {
            Text(count, style = EzerType.Hint, color = c.ink3, maxLines = 1, modifier = Modifier.padding(horizontal = 2.dp))
        }
        FindAction(EzerIcons.Back, tr(R.string.browser_find_prev), onPrev)
        FindAction(EzerIcons.Forward, tr(R.string.browser_find_next), onNext)
        FindAction(EzerIcons.Close, tr(R.string.browser_find_close), onClose)
    }
}

@Composable
private fun FindAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(36.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, Modifier.size(17.dp), tint = EzerTheme.colors.ink3) }
}
