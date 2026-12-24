package com.shlok.ezer.miniapp.ui

import com.shlok.ezer.design.R as DesignR
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.shlok.ezer.feature.miniapp.R
import com.shlok.ezer.core.miniapp.MiniAppEntry
import com.shlok.ezer.miniapp.MiniAppActivity
import com.shlok.ezer.miniapp.MiniApps
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MiniAppsAction(val label: String, val icon: ImageVector, val tag: String, val onClick: () -> Unit)

private const val COLUMNS = 4

@Composable
fun MiniAppsScreen(onBack: () -> Unit, onNew: () -> Unit, extraActions: List<MiniAppsAction> = emptyList()) {
    val context = LocalContext.current
    val mini = remember { MiniApps.get(context) }
    val changes by mini.changes.collectAsStateWithLifecycle()
    var resumes by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) resumes++ }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val apps by produceState<List<MiniAppEntry>?>(null, changes, resumes) {
        value = withContext(Dispatchers.IO) { runCatching { recent(mini.store.list()) }.getOrDefault(emptyList()) }
    }
    val actions = listOf(MiniAppsAction(stringResource(R.string.miniapp_new), EzerIcons.Plus, "miniapps-new", onNew)) + extraActions

    PageScaffold(stringResource(DesignR.string.miniapp_flag_title), onBack, modifier = Modifier.testTag("miniapps-page")) {
        val list = apps
        if (list != null && list.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                list.chunked(COLUMNS).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { e -> AppTile(e, Modifier.weight(1f)) { MiniAppActivity.open(context, e.id) } }
                        repeat(COLUMNS - row.size) { Box(Modifier.weight(1f)) }
                    }
                }
            }
        }
        GroupCard {
            actions.forEachIndexed { i, a -> ListRow(a.icon, a.label, first = i == 0, onClick = a.onClick, modifier = Modifier.testTag(a.tag)) }
        }
        if (list != null && list.isEmpty()) FooterNote(stringResource(R.string.miniapp_list_empty))
    }
}

@Composable
private fun AppTile(e: MiniAppEntry, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(EzerShapes.Chip).clickable(role = Role.Button, onClickLabel = e.name, onClick = onClick)
            .testTag("miniapps-app-${e.id}").padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        MiniAppIcon(e.id, e.name, e.version, MiniAppIconSize)
        Text(e.name, style = EzerType.Hint, color = EzerTheme.colors.ink, maxLines = 2, overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp))
    }
}

internal fun recent(apps: List<MiniAppEntry>): List<MiniAppEntry> =
    apps.sortedWith(compareByDescending<MiniAppEntry> { it.usedMs }.thenByDescending { it.createdMs })
