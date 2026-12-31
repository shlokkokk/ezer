package com.shlok.ezer.settings.ui

import com.shlok.ezer.ui.components.rememberAsk
import com.shlok.ezer.ui.components.Question
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import com.shlok.ezer.ui.components.AppIcon
import com.shlok.ezer.ui.theme.EzerSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shlok.ezer.cap.phone.a11y.launchableApps
import com.shlok.ezer.core.device.access.*
import com.shlok.ezer.settings.AppAccessStore
import com.shlok.ezer.ui.components.*
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.settings

private class Failure(val message: () -> String, val detail: String? = null)

internal enum class AppAccessListMode { Loading, EmptySearch, EmptyApps, Content }

internal data class AppAccessSections(val blocked: List<Pair<String, String>>, val allowed: List<Pair<String, String>>) {
    val isEmpty: Boolean get() = blocked.isEmpty() && allowed.isEmpty()
}

internal fun appAccessSections(apps: List<Pair<String, String>>, blocked: Set<String>, query: String): AppAccessSections {
    val needle = query.trim()
    val visible = apps.filter { (pkg, label) ->
        needle.isEmpty() || pkg.contains(needle, ignoreCase = true) || label.contains(needle, ignoreCase = true)
    }
    val (off, on) = visible.partition { it.first in blocked }
    return AppAccessSections(off, on)
}

internal fun resolveAppAccessListMode(
    loaded: Boolean,
    hasApps: Boolean,
    hasVisible: Boolean,
    query: String,
    hasFailure: Boolean,
): AppAccessListMode? = when {
    !loaded -> AppAccessListMode.Loading
    hasVisible -> AppAccessListMode.Content
    query.isNotBlank() -> AppAccessListMode.EmptySearch
    !hasApps && !hasFailure -> AppAccessListMode.EmptyApps
    else -> null
}

internal fun formatFailureMessage(base: String, detail: String?): String =
    detail?.takeIf { it.isNotBlank() }?.let { "$base: $it" } ?: base

@Composable
fun AppAccessScreen(
    onBack: () -> Unit,
    store: AppAccessStore? = null,
) {
    val context = LocalContext.current
    val accessStore = store ?: com.shlok.ezer.settings.AppAccessStore.of(context)
    val state by accessStore.state.collectAsStateWithLifecycle()
    val c = EzerTheme.colors
    var apps by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var failure by remember { mutableStateOf<Failure?>(null) }
    DisposableEffect(accessStore) { val protection = accessStore.protectUi(); onDispose { protection.close() } }

    fun save(action: () -> Unit) {
        runCatching(action)
            .onSuccess { failure = null }
            .onFailure { failure = Failure(S.settings::appaccessErrorSave, it.message) }
    }
    LaunchedEffect(Unit) {
        try {
            apps = withContext(Dispatchers.IO) { launchableApps(context.packageManager, context.packageName) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = Failure(S.settings::appaccessErrorLoad, e.message)
        } finally {
            loaded = true
        }
    }

    PageScaffold(S.settings.appaccessTitle, onBack, modifier = Modifier.imePadding()) {
        PageIntro(S.settings.appaccessIntro)
        failure?.let { f ->
            NoticeBanner(
                formatFailureMessage(f.message(), f.detail),
                Modifier.padding(bottom = 12.dp).testTag("appaccess-error"),
            )
        }
        val ask = rememberAsk()
        if (!state.available) {
            StateCard(
                icon = EzerIcons.Exclaim,
                title = S.settings.appaccessUnavailableTitle,
                subtitle = S.settings.appaccessUnavailable,
                tone = TileTone.Bad,
                modifier = Modifier.testTag("appaccess-unavailable"),
            )
            GroupCard {
                ListRow(
                    icon = EzerIcons.Refresh,
                    title = S.settings.appaccessReset,
                    first = true,
                    titleColor = c.bad,
                    tone = TileTone.Bad,
                    onClick = { ask(Question(S.settings.appaccessResetTitle, S.settings.appaccessResetBody, S.settings.reset)) { save { accessStore.reset() } } },
                    modifier = Modifier.testTag("appaccess-reset"),
                )
            }
            return@PageScaffold
        }
        Box(Modifier.padding(bottom = 12.dp)) {
            SearchField(
                value = search,
                onValueChange = { search = it },
                placeholder = S.settings.appaccessSearch,
                modifier = Modifier.testTag("appaccess-search"),
                onClear = { search = "" },
                clearTag = "appaccess-search-clear",
            )
        }
        val sections = remember(apps, state.blocked, search) { appAccessSections(apps, state.blocked, search) }
        when (resolveAppAccessListMode(loaded, apps.isNotEmpty(), !sections.isEmpty, search, failure != null)) {
            AppAccessListMode.Loading -> LoadingNote(S.settings.appaccessLoading, Modifier.testTag("appaccess-loading"))
            AppAccessListMode.EmptySearch -> {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 28.dp)
                        .testTag("appaccess-empty-search"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(S.settings.appaccessEmptySearch, style = EzerType.Body, color = c.ink3, textAlign = TextAlign.Center)
                    EzerButton(
                        text = S.settings.appaccessClearSearch,
                        onClick = { search = "" },
                        kind = ButtonKind.Tonal,
                        size = ButtonSize.Small,
                        modifier = Modifier.testTag("appaccess-empty-clear-search"),
                    )
                }
            }
            AppAccessListMode.EmptyApps -> EmptyNote(S.settings.appaccessEmptyApps, Modifier.testTag("appaccess-empty-apps"), icon = EzerIcons.Apps)
            AppAccessListMode.Content -> {
                listOf(
                    S.settings.appaccessBlocked to sections.blocked,
                    S.settings.appaccessAllApps to sections.allowed,
                ).filter { it.second.isNotEmpty() }.forEach { (title, rows) ->
                    GroupLabel("${title} · ${rows.size}")
                    GroupCard {
                        rows.forEachIndexed { index, (pkg, label) ->
                            val blocked = pkg in state.blocked
                            AppAccessRow(pkg, label, first = index == 0, onClick = { save { accessStore.setBlocked(pkg, !blocked) } }) {
                                EzerSwitch(
                                    checked = !blocked,
                                    onCheckedChange = { allowed -> save { accessStore.setBlocked(pkg, !allowed) } },
                                    modifier = Modifier.testTag("appaccess-switch-$pkg"),
                                )
                            }
                            if (pkg in state.shareAllowed) {
                                RowActions {
                                    EzerButton(
                                        text = S.settings.appaccessRevokeShare(app = label),
                                        onClick = { save { accessStore.setShareAllowed(pkg, false) } },
                                        kind = ButtonKind.Tonal,
                                        size = ButtonSize.Small,
                                        maxLines = 2,
                                        modifier = Modifier.testTag("appaccess-revoke-share-$pkg"),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            null -> Unit
        }
    }
}

@Composable
private fun AppAccessRow(pkg: String, label: String, first: Boolean, onClick: () -> Unit, trailing: @Composable () -> Unit) {
    val c = EzerTheme.colors
    val hairStart = with(LocalDensity.current) { 60.dp.toPx() }
    Row(
        Modifier.fillMaxWidth()
            .drawBehind { if (!first) drawLine(c.hair, Offset(hairStart, 0f), Offset(size.width, 0f), strokeWidth = 1f) }
            .clickable(onClick = onClick)
            .heightIn(min = EzerSize.RowMin)
            .padding(horizontal = EzerTheme.rowInset)
            .testTag("appaccess-row-$pkg"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(pkg)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
            Text(label, style = EzerType.Body, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(12.dp))
        trailing()
    }
}
