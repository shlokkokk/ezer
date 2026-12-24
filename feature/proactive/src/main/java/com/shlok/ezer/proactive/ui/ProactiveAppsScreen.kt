package com.shlok.ezer.proactive.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shlok.ezer.feature.proactive.R
import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.ui.components.LazyPage
import com.shlok.ezer.ui.components.card
import com.shlok.ezer.ui.components.AppIcon
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.SearchField
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerSize
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

@Composable
internal fun ProactiveAppsScreen(
    apps: List<Pair<String, String>>?,
    allowed: Set<String>,
    
    auto: Boolean,
    
    unreadable: Boolean,
    unsaved: Boolean,
    onReading: (String, Boolean) -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    var search by rememberSaveable { mutableStateOf("") }
    val reading = rememberSaveable { ArrayList(allowed) }.toSet()
    var confirmOff by remember { mutableStateOf<List<String>?>(null) }
    val state = rememberLazyListState()

    val shown = apps.orEmpty().filter { (pkg, name) -> search.isBlank() || name.contains(search, true) || pkg.contains(search, true) }
        .sortedBy { it.second.lowercase() }
    val inReading = shown.filter { it.first in reading }
    val others = shown.filter { it.first !in reading }
    val readingTitle = stringResource(R.string.proactive_apps_reading, inReading.size)
    val othersTitle = stringResource(R.string.proactive_apps_others, others.size)
    val noneLabel = stringResource(R.string.proactive_apps_none)
    val searchHint = stringResource(R.string.proactive_apps_search)
    val unreadableNote = stringResource(R.string.proactive_apps_unreadable)
    val unsavedNote = stringResource(R.string.proactive_apps_unsaved)
    val autoNote = stringResource(R.string.proactive_apps_auto_note)

    LazyPage(stringResource(DesignR.string.proactive_apps_title), onBack, state) {
        item(key = "search", contentType = 3) {
            SearchField(search, { search = it }, searchHint, Modifier.padding(bottom = 4.dp).testTag("proactive-search"))
        }
        if (unreadable) item(key = "unreadable") { FooterNote(unreadableNote) }
        if (unsaved) item(key = "unsaved") { FooterNote(unsavedNote) }
        if (apps == null) return@LazyPage
        section("reading", readingTitle, inReading,
            action = noneLabel.takeIf { inReading.any { it.first in allowed } },
            onAction = { confirmOff = inReading.map { it.first }.filter { it in allowed } },
            allowed = allowed, onReading = onReading,
        )
        if (auto && inReading.isNotEmpty() && search.isBlank()) item(key = "auto") { FooterNote(autoNote) }
        section("others", othersTitle, others, action = null, onAction = {}, allowed = allowed, onReading = onReading)
    }

    confirmOff?.let { pkgs ->
        EzerDialog(
            onDismissRequest = { confirmOff = null },
            title = { Text(pluralStringResource(R.plurals.proactive_apps_none_q, pkgs.size, pkgs.size)) },
            text = { Text(stringResource(R.string.proactive_apps_none_body)) },
            confirmButton = {
                TextButton({ pkgs.forEach { onReading(it, false) }; confirmOff = null }, Modifier.testTag("proactive-apps-none-confirm")) {
                    Text(stringResource(R.string.proactive_apps_none), color = EzerTheme.colors.bad)
                }
            },
            dismissButton = { TextButton({ confirmOff = null }) { Text(stringResource(DesignR.string.cancel)) } },
        )
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.section(
    id: String, title: String, rows: List<Pair<String, String>>,
    action: String?, onAction: () -> Unit,
    allowed: Set<String>, onReading: (String, Boolean) -> Unit,
) {
    if (rows.isEmpty()) return
    item(key = "label:$id", contentType = 2) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f).padding(vertical = 8.dp), style = EzerType.Label, color = EzerTheme.colors.ink3)
            if (action != null) {
                Text(
                    action,
                    Modifier.clickable(role = Role.Button, onClick = onAction).padding(horizontal = 4.dp, vertical = 8.dp).testTag("proactive-apps-$id-action"),
                    style = EzerType.Label, color = EzerTheme.colors.ink,
                )
            }
        }
    }
    card(id) {
        rows.forEach { (pkg, name) ->
            row(pkg) { first -> AppPickRow(pkg, name, pkg in allowed, first) { onReading(pkg, it) } }
        }
    }
}

@Composable
private fun AppPickRow(pkg: String, name: String, on: Boolean, first: Boolean, onChange: (Boolean) -> Unit) {
    val c = EzerTheme.colors
    val hairStart = with(LocalDensity.current) { 60.dp.toPx() }
    Row(
        Modifier.fillMaxWidth()
            .drawBehind { if (!first) drawLine(c.hair, Offset(hairStart, 0f), Offset(size.width, 0f), strokeWidth = 1f) }
            .clickable(role = Role.Checkbox) { onChange(!on) }
            .semantics { selected = on }
            .heightIn(min = EzerSize.RowMin)
            .padding(horizontal = 16.dp)
            .testTag("proactive-app-$pkg"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(pkg)
        Spacer(Modifier.width(14.dp))
        Text(name, Modifier.weight(1f).padding(vertical = 11.dp), style = EzerType.Body, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.width(12.dp))
        CheckCircle(on)
    }
}

@Composable
private fun CheckCircle(on: Boolean) {
    val c = EzerTheme.colors
    if (on) {
        Box(Modifier.size(24.dp).background(c.ink, CircleShape), contentAlignment = Alignment.Center) {
            Icon(EzerIcons.Check, null, Modifier.size(15.dp), tint = c.surface)
        }
    } else {
        Box(Modifier.size(24.dp).border(1.8.dp, c.ink3.copy(alpha = 0.5f), CircleShape))
    }
}
