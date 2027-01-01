package com.shlok.ezer.about.ui

import com.shlok.ezer.ui.components.rememberAsk
import com.shlok.ezer.ui.components.Question
import android.content.Intent
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.compose.ui.Alignment
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import com.shlok.ezer.ui.theme.EzerShapes
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.shlok.ezer.ui.components.ButtonSize
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.shlok.ezer.about.ApkDownloadState
import com.shlok.ezer.download.ApkRejected
import com.shlok.ezer.download.DownloadPhase
import com.shlok.ezer.about.NotEnoughSpace
import com.shlok.ezer.about.ReleaseInfo
import com.shlok.ezer.about.UpdateNetwork
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.about

@Composable
internal fun UpdateDownloadControls(release: ReleaseInfo) {
    val context = LocalContext.current
    val updater = com.shlok.ezer.about.ApkUpdater.of(context)
    val automaticUpdates = com.shlok.ezer.about.AutomaticUpdates.of(context)
    val scope = rememberCoroutineScope()
    var state by remember(release.apkUrl) { mutableStateOf(ApkDownloadState()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<(() -> String)?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var refusal by remember(release) { mutableStateOf<ApkRejected.Reason?>(null) }

    fun run(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApkRejected) {
                automaticUpdates.dismiss(release)
                error = { refusalText(e.reason) }
            } catch (e: NotEnoughSpace) {
                error = { S.about.updateNoSpace(size = Formatter.formatShortFileSize(context, e.needed)) }
            } catch (_: Exception) {
                error = S.about::updateError
            } finally {
                busy = false
                refresh++
            }
        }
    }

    fun install() = run {
        val intent = withContext(Dispatchers.IO) { updater.installIntent(release) }
        context.startActivity(intent)
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (context.packageManager.canRequestPackageInstalls()) install()
    }

    // It looks all the time the page is open: a download can also begin by itself.
    LifecycleStartEffect(release.apkUrl, refresh) {
        val looking = lifecycleScope.launch {
            try {
                while (true) {
                    state = withContext(Dispatchers.IO) { updater.state(release) }
                    refusal = withContext(Dispatchers.IO) { updater.refusal(release) }
                    delay(1000)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = S.about::updateError
            }
        }
        onStopOrDispose { looking.cancel() }
    }

    val network by remember(automaticUpdates) { automaticUpdates.networks() }.collectAsStateWithLifecycle(automaticUpdates.network())
    val autoOn by automaticUpdates.enabled.collectAsStateWithLifecycle()
    val autoOnWifi = remember(autoOn, state, refresh) { automaticUpdates.willFetch(release) }
    UpdateDownloadActions(state, busy, error ?: refusal?.let { { refusalText(it) } }?.takeIf { state.phase == DownloadPhase.Failed || state.phase == DownloadPhase.Idle }, size = release.apkSize, autoOnWifi = autoOnWifi, network = network,
        onDownload = { over -> run { automaticUpdates.wanted(release); withContext(Dispatchers.IO) { updater.download(release, overData = over != UpdateNetwork.Free) } } },
        onCancel = {
            run {
                withContext(Dispatchers.IO) { updater.cancel() }
                automaticUpdates.dismiss(release)
            }
        },
        onInstall = {
            if (context.packageManager.canRequestPackageInstalls()) install()
            else run {
                permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
            }
        },
    )
}

internal fun sizeText(context: android.content.Context, size: Long?): String? =
    size?.takeIf { it > 0 }?.let { Formatter.formatShortFileSize(context, it) }

/** Says what it costs, so that the tap is the answer. */
internal fun overDataText(network: UpdateNetwork, size: String?): String = when {
    network == UpdateNetwork.MobileData && size != null -> S.about.updateOverDataSize(size = size)
    network == UpdateNetwork.MobileData -> S.about.updateOverData
    size != null -> S.about.updateOverLimitedSize(size = size)
    else -> S.about.updateOverLimited
}

private fun refusalText(reason: ApkRejected.Reason): String = when (reason) {
    ApkRejected.Reason.Corrupt -> S.about.updateBadFile
    ApkRejected.Reason.NotNewer -> S.about.updateNotNewer
    ApkRejected.Reason.Signer -> S.about.updateBadSigner
}

@Composable
internal fun UpdateDownloadActions(
    state: ApkDownloadState,
    busy: Boolean,
    
    error: (() -> String)?,
    onDownload: (UpdateNetwork) -> Unit,
    onInstall: () -> Unit,
    onCancel: () -> Unit,
    
    size: Long? = null,
    
    autoOnWifi: Boolean = false,
    network: UpdateNetwork = UpdateNetwork.Free,
) {
    val context = LocalContext.current
    val downloading = state.phase == DownloadPhase.Downloading
    val active = downloading || state.phase == DownloadPhase.Paused
    if (downloading && !busy) {
        DownloadProgress(state.percent)
    } else {
        val text = when {
            busy -> S.about.updateWorking
            state.phase == DownloadPhase.Ready -> S.about.updateInstall
            network != UpdateNetwork.Free -> overDataText(network, sizeText(context, size))
            state.phase == DownloadPhase.Paused || state.phase == DownloadPhase.Failed -> S.about.updateRetry
            size != null && size > 0 -> S.about.updateDownloadSize(size = Formatter.formatShortFileSize(context, size))
            else -> S.about.updateDownloadInApp
        }
        EzerButton(text, if (state.phase == DownloadPhase.Ready) onInstall else ({ onDownload(network) }),
            Modifier.fillMaxWidth().padding(top = 14.dp), enabled = !busy)
    }
    val ask = rememberAsk()
    if (active) {
        Text(
            S.about.updateCancel,
            Modifier.fillMaxWidth().padding(top = 6.dp).clip(EzerShapes.Tile)
                .clickable(enabled = !busy, role = Role.Button) {
                    ask(Question(S.about.updateCancelTitle, S.about.updateCancelBody, S.about.updateCancelYes), onCancel)
                }.padding(vertical = 8.dp),
            style = EzerType.Caption, color = EzerTheme.colors.ink3, textAlign = TextAlign.Center,
        )
    }
    val note: (() -> String)? = error ?: when {
        state.phase == DownloadPhase.Failed -> S.about::updateError
        state.phase == DownloadPhase.Paused && network != UpdateNetwork.Free -> S.about::updateWaitsForWifi
        state.phase == DownloadPhase.Idle && autoOnWifi && network != UpdateNetwork.Free -> S.about::updateOrWait
        state.phase == DownloadPhase.Idle && autoOnWifi -> S.about::updateWifiHint
        downloading -> S.about::updateGoesOn
        state.phase == DownloadPhase.Ready -> S.about::updateInstallHint
        else -> null
    }
    note?.let {
        Text(it(), Modifier.fillMaxWidth().padding(top = 8.dp), style = EzerType.Caption,
            color = EzerTheme.colors.ink3, textAlign = TextAlign.Center)
    }
}

@Composable
private fun DownloadProgress(percent: Int?) {
    val c = EzerTheme.colors
    val shape = ButtonSize.Large.shape
    Box(
        Modifier.padding(top = 14.dp).fillMaxWidth().height(ButtonSize.Large.height).clip(shape).background(c.fill, shape)
            .testTag("update-progress"),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.align(Alignment.CenterStart).fillMaxHeight().fillMaxWidth(((percent ?: 0) / 100f).coerceIn(0f, 1f))
            .background(c.ink.copy(alpha = 0.10f)))
        Text(
            percent?.let { S.about.updateProgress(percent = it) } ?: S.about.updateDownloading,
            style = ButtonSize.Large.text, color = c.ink,
        )
    }
}
