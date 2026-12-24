package com.shlok.ezer.miniapp.ui

import android.text.format.Formatter
import com.shlok.ezer.ui.components.ErrorNote
import com.shlok.ezer.ui.components.LoadingNote
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.shlok.ezer.feature.miniapp.R
import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.miniapp.MarketApp
import com.shlok.ezer.miniapp.MiniAppImportActivity
import com.shlok.ezer.miniapp.MiniAppMarket
import com.shlok.ezer.miniapp.MiniAppTransfer
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.EmptyNote
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EzerTextField
import com.shlok.ezer.ui.components.RowActions
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.SubPage
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun MiniAppsPage(onBack: () -> Unit, onNew: () -> Unit) {
    val context = LocalContext.current
    var market by rememberSaveable { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { MiniAppImportActivity.openUri(context, it) }
    }
    if (market) {
        BackHandler { market = false }
        MiniAppMarketScreen(onBack = { market = false })
        return
    }
    MiniAppsScreen(
        onBack = onBack,
        onNew = onNew,
        extraActions = listOf(
            MiniAppsAction(stringResource(R.string.miniapp_import), EzerIcons.Download, "miniapps-import") { pick.launch("*/*") },
            MiniAppsAction(stringResource(R.string.miniapp_directory), EzerIcons.Lines, "miniapps-directory") { market = true },
        ),
    )
}

@Composable
internal fun MiniAppMarketScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val market = remember { MiniAppMarket() }
    var repo by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { repo = withContext(Dispatchers.IO) { MiniAppMarket.repo(context) } }
    var editing by rememberSaveable { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var fetching by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }

    SubPage(stringResource(R.string.miniapp_market_title), onBack) {
        val current = repo
        GroupLabel(stringResource(R.string.miniapp_market_repo))
        GroupCard {
            ListRow(null, current?.ifEmpty { stringResource(R.string.miniapp_market_repo_none) } ?: "", first = true, onClick = { editing = true }) {
                RowChevron()
            }
        }
        when {
            current == null -> LoadingNote()
            current.isEmpty() -> {
                EmptyNote(stringResource(R.string.miniapp_market_no_repo))
                RowActions { EzerButton(stringResource(R.string.miniapp_market_set_repo), { editing = true }, size = ButtonSize.Small) }
            }
            else -> {
                val index = key(current, refresh) { load { market.list(current) } }
                GroupLabel(stringResource(R.string.miniapp_market_apps))
                GroupCard {
                    when {
                        index.error != null -> ErrorNote(stringResource(R.string.miniapp_market_failed), onRetry = { refresh++ })
                        index.value == null -> LoadingNote()
                        index.value.isEmpty() -> EmptyNote(stringResource(R.string.miniapp_market_empty))
                        else -> index.value.forEachIndexed { i, app ->
                            ListRow(
                                null, app.title, app.description.ifBlank { null }, first = i == 0,
                                detail = Formatter.formatShortFileSize(context, app.bytes),
                            ) {
                                EzerButton(
                                    stringResource(R.string.miniapp_market_get),
                                    {
                                        fetching = app.name
                                        problem = null
                                        scope.launch {
                                            get(context, market, current, app)?.let { problem = it }
                                            fetching = null
                                        }
                                    },
                                    Modifier.testTag("miniapp-market-get-${app.name}"),
                                    size = ButtonSize.Small,
                                    enabled = fetching == null,
                                )
                            }
                        }
                    }
                }
                problem?.let { FooterNote(it, color = EzerTheme.colors.bad) }
                FooterNote(stringResource(R.string.miniapp_market_note))
            }
        }
    }
    if (editing) {
        MiniAppRepoDialog(repo.orEmpty(), onDismiss = { editing = false }) { value ->
            editing = false
            repo = value
            scope.launch(Dispatchers.IO) { MiniAppMarket.setRepo(context, value) }
        }
    }
}

private suspend fun get(context: android.content.Context, market: MiniAppMarket, repo: String, app: MarketApp): String? = try {
    val bytes = withContext(Dispatchers.IO) { market.download(repo, app) }
    MiniAppImportActivity.openHanded(context, MiniAppTransfer.handoff(bytes, AppOrigin.Directory))
    null
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    context.getString(R.string.miniapp_market_download_failed)
}

private class Load<T>(val value: T? = null, val error: Exception? = null)

@Composable
private fun <T> load(fetch: () -> T): Load<T> = produceState(Load<T>()) {
    value = try {
        Load(value = withContext(Dispatchers.IO) { fetch() })
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Load(error = e)
    }
}.value

@Composable
private fun MiniAppRepoDialog(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var value by rememberSaveable { mutableStateOf(initial) }
    val trimmed = value.trim()
    EzerDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.miniapp_market_repo)) },
        text = {
            EzerTextField(
                value, { value = it }, Modifier.fillMaxWidth().testTag("miniapp-repo-field"), singleLine = true,
                label = { Text("GitHub") }, placeholder = { Text("owner/repository") },
                supportingText = { Text(stringResource(R.string.miniapp_market_repo_hint)) },
            )
        },
        confirmButton = {
            TextButton({ onSave(trimmed) }, enabled = trimmed.isEmpty() || MiniAppMarket.validRepo(trimmed)) { Text(stringResource(DesignR.string.save)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(DesignR.string.cancel)) } },
    )
}
