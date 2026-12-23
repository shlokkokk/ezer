package com.shlok.ezer.settings.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shlok.ezer.feature.settings.R
import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.cap.phone.a11y.launchableApps
import com.shlok.ezer.core.cap.phone.OperatingPace
import com.shlok.ezer.ui.components.LazyPage
import com.shlok.ezer.ui.components.card
import com.shlok.ezer.ui.components.label
import com.shlok.ezer.settings.FeatureFlags
import com.shlok.ezer.ui.components.AppIcon
import com.shlok.ezer.ui.components.LoadingNote
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.RadioRow
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.SearchField
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerSize
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

internal data class AppPaceItem(
    val packageName: String,
    val label: String,
    val pace: OperatingPace?,
)

internal fun appPaceGroups(
    installed: List<Pair<String, String>>,
    overrides: Map<String, OperatingPace>,
    pinned: Set<String>,
    query: String,
): Pair<List<AppPaceItem>, List<AppPaceItem>> {
    val needle = query.trim()
    val items = installed
        .filter { (pkg, label) -> needle.isEmpty() || pkg.contains(needle, true) || label.contains(needle, true) }
        .map { (pkg, label) -> AppPaceItem(pkg, label.takeIf { it.isNotBlank() } ?: pkg, overrides[pkg]) }
        .sortedWith(compareBy<AppPaceItem>({ it.label.lowercase(Locale.ROOT) }, { it.label }, { it.packageName }))
    return items.partition { it.packageName in pinned }
}

internal class AppPaceSaver(
    private val persist: (Map<String, OperatingPace>) -> Unit,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val pending = AtomicReference<Map<String, OperatingPace>?>(null)
    private val mutex = Mutex()

    fun enqueue(scope: CoroutineScope, next: Map<String, OperatingPace>) {
        pending.set(next)
        scope.launch(ioDispatcher + NonCancellable) {
            mutex.withLock {
                while (true) {
                    val snapshot = pending.getAndSet(null) ?: break
                    runCatching { persist(snapshot) }
                }
            }
        }
    }
}

@Composable
fun AppPaceScreen(
    global: OperatingPace,
    onGlobal: (OperatingPace) -> Unit,
    flags: FeatureFlags,
    onBack: () -> Unit,
    loadApps: (suspend () -> List<Pair<String, String>>)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saver = remember(flags) { AppPaceSaver(persist = flags::setAppPaceOverrides) }
    var overrides by remember { mutableStateOf<Map<String, OperatingPace>?>(null) }
    var pinned by remember { mutableStateOf<Set<String>>(emptySet()) }
    var apps by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var search by rememberSaveable { mutableStateOf("") }
    var editing by remember { mutableStateOf<AppPaceItem?>(null) }
    val state = rememberLazyListState()

    LaunchedEffect(flags) {
        val (loadedOverrides, loadedApps) = coroutineScope {
            val overridesDeferred = async(Dispatchers.IO) {
                try {
                    flags.appPaceOverrides()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyMap()
                }
            }
            val appsDeferred = async(Dispatchers.IO) {
                try {
                    if (loadApps != null) loadApps() else launchableApps(context.packageManager, context.packageName)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
            }
            overridesDeferred.await() to appsDeferred.await()
        }
        apps = loadedApps
        pinned = loadedOverrides.keys
        overrides = loadedOverrides
    }

    val current = overrides
    val (custom, others) = remember(current, pinned, apps, search) {
        current?.let { appPaceGroups(apps, it, pinned, search) } ?: (emptyList<AppPaceItem>() to emptyList())
    }
    val globalName = paceName(global)
    val followName = stringResource(R.string.settings_pace_follow_global)

    LazyPage(stringResource(R.string.settings_pace), onBack, state) {
        label("global") { stringResource(R.string.settings_pace_all_apps) }
        card("global") {
            OperatingPace.entries.forEach { p ->
                row(p.name) { first ->
                    RadioRow(paceLabel(p), selected = p == global, onClick = { onGlobal(p) }, subtitle = paceDetail(p), first = first,
                        modifier = Modifier.testTag("pace-global-${p.name.lowercase(Locale.ROOT)}"))
                }
            }
        }
        label("per-app") { stringResource(R.string.settings_pace_per_app) }
        item(key = "search", contentType = 3) {
            Column {
            Text(stringResource(R.string.settings_pace_per_app_sub), Modifier.padding(start = 4.dp, bottom = 8.dp), style = EzerType.Caption, color = EzerTheme.colors.ink3)
            SearchField(
                search, { search = it }, stringResource(R.string.settings_pace_per_app_search),
                Modifier.testTag("app-pace-search"),
            )
            Spacer(Modifier.height(12.dp))
            }
        }
        if (current == null) {
            item(key = "loading") { LoadingNote(stringResource(R.string.appaccess_loading), Modifier.testTag("app-pace-loading")) }
            return@LazyPage
        }
        if (custom.isNotEmpty()) {
            label("custom") { "${stringResource(R.string.settings_pace_per_app_custom)} · ${custom.size}" }
            card("custom") { custom.forEach { item -> row(item.packageName) { first -> AppPaceRow(item, item.pace?.let { paceName(it) } ?: followName, first) { editing = item } } } }
        }
        if (others.isNotEmpty()) {
            label("others") { stringResource(R.string.settings_pace_per_app_others, globalName) }
            card("others") { others.forEach { item -> row(item.packageName) { first -> AppPaceRow(item, item.pace?.let { paceName(it) } ?: followName, first) { editing = item } } } }
        }
    }

    editing?.let { item ->
        val now = current.orEmpty()[item.packageName]
        AppPaceEditDialog(
            item = item,
            current = now,
            globalName = globalName,
            onSelect = { pace ->
                val base = overrides.orEmpty()
                val next = if (pace == null) base - item.packageName else base + (item.packageName to pace)
                if (next != base) {
                    overrides = next
                    saver.enqueue(scope, next)
                }
                editing = null
            },
            onDismiss = { editing = null },
        )
    }
}

@Composable
private fun AppPaceRow(item: AppPaceItem, value: String, first: Boolean, onClick: () -> Unit) {
    val c = EzerTheme.colors
    val hairStart = with(LocalDensity.current) { 60.dp.toPx() }
    Row(
        Modifier.fillMaxWidth()
            .drawBehind { if (!first) drawLine(c.hair, Offset(hairStart, 0f), Offset(size.width, 0f), strokeWidth = 1f) }
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = EzerSize.RowMin)
            .padding(horizontal = 16.dp)
            .testTag("app-pace-row-${item.packageName}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(item.packageName)
        Spacer(Modifier.width(14.dp))
        Text(item.label, Modifier.weight(1f).padding(vertical = 11.dp), style = EzerType.Body, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.width(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(value, style = EzerType.Value, color = c.ink3, maxLines = 1)
            RowChevron()
        }
    }
}

@Composable
private fun AppPaceEditDialog(
    item: AppPaceItem,
    current: OperatingPace?,
    globalName: String,
    onSelect: (OperatingPace?) -> Unit,
    onDismiss: () -> Unit,
) {
    val c = EzerTheme.colors
    EzerDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(item.packageName)
                Spacer(Modifier.width(12.dp))
                Text(item.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.fillMaxWidth().clip(EzerShapes.Button).background(c.fill)) {
                    RadioRow(
                        title = stringResource(R.string.settings_pace_follow_global_now, globalName),
                        selected = current == null,
                        onClick = { onSelect(null) },
                        first = true,
                        modifier = Modifier.testTag("app-pace-option-global"),
                    )
                    OperatingPace.entries.forEach { pace ->
                        RadioRow(
                            title = paceName(pace),
                            selected = pace == current,
                            onClick = { onSelect(pace) },
                            first = false,
                            modifier = Modifier.testTag("app-pace-option-${pace.name.lowercase(Locale.ROOT)}"),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("app-pace-edit-cancel")) {
                Text(stringResource(DesignR.string.cancel))
            }
        },
    )
}

@Composable
internal fun paceName(p: OperatingPace): String = stringResource(
    when (p) {
        OperatingPace.FAST -> R.string.settings_pace_fast_short
        OperatingPace.STANDARD -> R.string.settings_pace_standard
        OperatingPace.HUMAN -> R.string.settings_pace_human
    },
)

@Composable
private fun paceLabel(p: OperatingPace): String = stringResource(
    when (p) {
        OperatingPace.FAST -> R.string.settings_pace_fast
        OperatingPace.STANDARD -> R.string.settings_pace_standard
        OperatingPace.HUMAN -> R.string.settings_pace_human
    },
)

@Composable
private fun paceDetail(p: OperatingPace): String = stringResource(
    when (p) {
        OperatingPace.FAST -> R.string.settings_pace_fast_detail
        OperatingPace.STANDARD -> R.string.settings_pace_standard_detail
        OperatingPace.HUMAN -> R.string.settings_pace_human_detail
    },
)
