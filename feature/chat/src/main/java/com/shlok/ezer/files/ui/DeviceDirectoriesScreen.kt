package com.shlok.ezer.files.ui

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.shlok.ezer.cap.phone.shell.HelperHub
import com.shlok.ezer.cap.sandbox.GrantedFolderFiles
import com.shlok.ezer.core.cap.sandbox.FolderFiles
import com.shlok.ezer.settings.DeviceDirectoryStore
import com.shlok.ezer.contracts.FolderWriteAccess as WriteAccess
import com.shlok.ezer.ui.components.*
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.chat

/** OpenDocumentTree drops result flags. Only persist what both the user and the provider allowed. */
internal class FolderGrantPicker(write: Boolean) : ActivityResultContract<Unit, Pair<Uri, Int>?>() {
    private val modes = Intent.FLAG_GRANT_READ_URI_PERMISSION or (if (write) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
    override fun createIntent(context: Context, input: Unit) = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        .addFlags(modes or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
    override fun parseResult(resultCode: Int, intent: Intent?): Pair<Uri, Int>? {
        if (resultCode != Activity.RESULT_OK || intent == null) return null
        return intent.data?.let { it to (intent.flags and modes) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceDirectoriesScreen(store: DeviceDirectoryStore, hub: HelperHub, onBack: () -> Unit) {
    val context = LocalContext.current
    val folders = remember(context, store) { GrantedFolderFiles(context.applicationContext, store) }
    val scope = rememberCoroutineScope()
    val lock = remember { Mutex() }
    val shell by hub.shell.collectAsStateWithLifecycle()
    var loaded by remember { mutableStateOf<List<GrantedFolderFiles.Grant>?>(null) }
    val grants = loaded.orEmpty()
    var download by remember { mutableStateOf(store.download().enabled) }
    var descriptions by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<(() -> String)?>(null) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<GrantedFolderFiles.Grant?>(null) }
    var replacing by rememberSaveable { mutableStateOf<String?>(null) }

    fun refresh(reloadGrants: Boolean = true, action: (() -> Unit)? = null) {
        scope.launch {
            lock.withLock {
                busy = true
                try {
                    if (action != null) {
                        error = null
                        withContext(Dispatchers.IO) { action() }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: IllegalStateException) {
                    error = S.chat::deviceDirsWriteFailed
                } catch (_: Exception) {
                    error = S.chat::folderGrantError
                }
                // Refresh even if a save failed: the provider or the effective write policy may have changed.
                try {
                    if (reloadGrants) loaded = withContext(Dispatchers.IO) { folders.grants() }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    loaded = null
                    error = S.chat::folderGrantError
                } finally {
                    if (error != null) selected = null
                    busy = false
                }
            }
        }
    }
    val picker = rememberLauncherForActivityResult(remember { FolderGrantPicker(write = true) }) { result ->
        val oldPath = replacing
        replacing = null
        if (result != null) refresh { folders.authorize(result.first, result.second, replacing = oldPath) }
    }
    fun pick(path: String? = null) {
        replacing = path
        try { picker.launch(Unit) } catch (_: ActivityNotFoundException) { error = S.chat::folderGrantError }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh() }
    LaunchedEffect(grants) {
        store.changes().collect {
            download = store.download().enabled
            descriptions = (grants.map { it.path } + FolderFiles.DOWNLOAD).associateWith(store::description)
        }
    }
    val c = EzerTheme.colors
    PageScaffold(S.chat.deviceDirsTitle, onBack) {
        error?.let { NoticeBanner(it(), Modifier.padding(bottom = 8.dp)) }
        GroupLabel(S.chat.deviceDirsGroup)
        GroupCard(note = S.chat.deviceDirsFooter) {
            if (busy && loaded == null) LoadingNote()
            grants.forEachIndexed { index, grant ->
                val status = when {
                    !grant.available -> S.chat.deviceDirsUnreadable
                    grant.writable -> S.chat.folderGrantWritable
                    else -> S.chat.deviceDirsAvailable
                }
                ListRow(
                    EzerIcons.Folder, grant.name, folderLabel(grant.displayLocation, grant.name),
                    first = index == 0, titleMaxLines = 2,
                    detail = descriptions[grant.path]?.preview(),
                    onClick = if (busy) null else ({ selected = grant.path }),
                ) {
                    RowValue(status, if (grant.available) ValueTone.Plain else ValueTone.Bad)
                    RowChevron()
                }
            }
            ListRow(
                EzerIcons.Plus, S.chat.deviceDirsAdd, first = grants.isEmpty(),
                tone = TileTone.Accent, titleColor = if (busy) c.ink3 else c.ink,
                onClick = if (busy) null else ({ pick() }),
            )
        }
        GroupLabel(S.design.selfcheckCheckHelper)
        GroupCard(note = S.chat.deviceDirsDownloadNote) {
            val change: (Boolean) -> Unit = { enabled ->
                refresh(reloadGrants = false) {
                    store.setDownload(enabled)
                    hub.syncDownload()
                }
            }
            val label = S.chat.deviceDirsDownload
            ListRow(
                EzerIcons.Download, label, first = true,
                detail = if (download && shell == null) S.chat.deviceDirsDisconnected else null,
                detailColor = c.warn, onClick = if (busy) null else ({ change(!download) }),
            ) {
                EzerSwitch(download, change, Modifier.semantics { contentDescription = label }, enabled = !busy)
            }
            if (download) {
                ListRow(
                    EzerIcons.Edit, S.chat.deviceDirsDescription,
                    descriptions[FolderFiles.DOWNLOAD]?.preview(),
                    onClick = if (busy) null else ({ editing = FolderFiles.DOWNLOAD }),
                ) { RowChevron() }
            }
        }
    }
    grants.find { it.path == selected }?.let { grant ->
        EzerSheet(onDismissRequest = { selected = null }) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(bottom = 8.dp)) {
                Text(grant.name, Modifier.padding(horizontal = 16.dp), style = EzerType.BodyStrong, color = c.ink,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(folderLabel(grant.displayLocation, grant.name), Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 8.dp),
                    style = EzerType.Caption, color = c.ink3)
                if (grant.available) {
                    val label = S.chat.deviceDirsAllowWrite
                    val supported = grant.access != WriteAccess.ProviderReadOnly
                    val change: (Boolean) -> Unit = { enabled -> refresh { folders.setWriteEnabled(grant.path, enabled) } }
                    ListRow(
                        EzerIcons.Shield, label, first = true,
                        subtitle = if (supported) null else S.chat.deviceDirsProviderReadOnly,
                        onClick = if (supported && !busy) ({ change(!grant.writable) }) else null,
                    ) {
                        EzerSwitch(grant.writable, change, Modifier.semantics { contentDescription = label }, enabled = supported && !busy)
                    }
                }
                ListRow(EzerIcons.Edit, S.chat.deviceDirsDescription, first = !grant.available, onClick = {
                    selected = null
                    editing = grant.path
                })
                ListRow(EzerIcons.Folder, S.chat.deviceDirsRepick, onClick = {
                    selected = null
                    pick(grant.path)
                })
                ListRow(EzerIcons.Trash, S.chat.deviceDirsRemove, titleColor = c.bad, onClick = {
                    selected = null
                    removing = grant
                })
            }
        }
    }
    removing?.let { grant ->
        EzerDialog(
            onDismissRequest = { removing = null },
            title = { Text(grant.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column {
                    Text(folderLabel(grant.displayLocation), Modifier.padding(bottom = 12.dp), style = EzerType.Caption, color = c.ink3)
                    Text(S.chat.deviceDirsRemoveHint)
                }
            },
            confirmButton = {
                TextButton({
                    removing = null
                    refresh { folders.revoke(grant.uri) }
                }) { Text(S.chat.deviceDirsRemove, color = c.bad) }
            },
            dismissButton = { TextButton({ removing = null }) { Text(S.chat.deviceDirsCancel) } },
        )
    }
    val path = editing ?: return
    val grant = grants.find { it.path == path }
    if (grant == null && !(path == FolderFiles.DOWNLOAD && download)) {
        if (loaded != null) LaunchedEffect(path) { editing = null }
        return
    }
    var description by rememberSaveable(path) { mutableStateOf(store.description(path)) }
    EzerDialog(
        onDismissRequest = { editing = null },
        title = { Text(grant?.name ?: "Download", maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            KeyboardDismissArea {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    grant?.let {
                        Text(folderLabel(it.displayLocation, it.name), Modifier.padding(bottom = 12.dp), style = EzerType.Caption, color = c.ink3)
                    }
                    EzerTextField(
                        description, { description = it.take(500) }, Modifier.fillMaxWidth(),
                        label = { Text(S.chat.deviceDirsDescription) },
                        supportingText = { Text("${description.length} / 500") },
                        minLines = 2, maxLines = 5,
                    )
                }
            }
        },
        confirmButton = {
            TextButton({
                editing = null
                refresh(reloadGrants = false) { store.updateDescription(path, description) }
            }, enabled = !busy) { Text(S.chat.deviceDirsSave) }
        },
        dismissButton = { TextButton({ editing = null }) { Text(S.chat.deviceDirsCancel) } },
    )
}

private fun String.preview(): String = lineSequence().joinToString(" ").let {
    if (it.length > 48) it.take(48) + "…" else it
}

@Composable
internal fun folderLabel(location: String, name: String? = null): String {
    if (" / " in location) {
        val volume = location.substringBefore(" / ")
        val storage = if (volume == "primary") S.chat.deviceDirsInternal else volume
        val path = location.substringAfter(" / ")
        val parent = when (name) {
            null -> path
            path -> ""
            else -> path.removeSuffix("/$name")
        }
        return if (parent.isBlank()) storage else "$storage / $parent"
    }
    if (" · " !in location) return location
    // An opaque document ID has no path. Show the provider's name and keep its short disambiguator.
    val authority = location.substringBefore(" · ")
    val pm = LocalContext.current.packageManager
    val provider by produceState(authority, authority) {
        value = withContext(Dispatchers.IO) {
            runCatching { pm.resolveContentProvider(authority, 0)?.loadLabel(pm)?.toString() }.getOrNull() ?: authority
        }
    }
    return "$provider · ${location.substringAfter(" · ")}"
}
