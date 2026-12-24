package com.shlok.ezer.voice.ui

import android.content.Context
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.shlok.ezer.voice.R
import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.download.DownloadPhase
import com.shlok.ezer.download.DownloadProgress
import com.shlok.ezer.ui.components.Page
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.PillTone
import com.shlok.ezer.ui.components.StatusPill
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.voice.model.VoiceCatalogSnapshot
import com.shlok.ezer.voice.model.VoiceModelEnvironment
import com.shlok.ezer.voice.ondevice.OnDeviceCatalog
import com.shlok.ezer.voice.ondevice.VoicePackEntry
import com.shlok.ezer.voice.ondevice.VoicePackStatus
import java.util.Locale

@Composable
fun VoicePacksScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val viewModel = remember { VoicePacksViewModel.forApp(context, scope) }
    Page(stringResource(R.string.voice_packs_title), onBack) {
        VoicePacksSection(viewModel)
    }
}

@Composable
fun VoicePacksSection(viewModel: VoicePacksViewModel) {
    if (!viewModel.visible) return
    val context = LocalContext.current
    val cards by viewModel.cards.collectAsStateWithLifecycle()
    val prompt by viewModel.prompt.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    val mirrorEnabled by viewModel.mirrorEnabled.collectAsStateWithLifecycle()
    var deleting by remember { mutableStateOf<VoicePackEntry?>(null) }
    LifecycleResumeEffect(viewModel) {
        viewModel.refresh()
        onPauseOrDispose {}
    }

    Column(Modifier.testTag("voice-packs")) {
        Text(
            stringResource(R.string.voice_packs_lead), Modifier.padding(top = 4.dp, bottom = 12.dp),
            style = EzerType.Body, color = EzerTheme.colors.ink2,
        )
        notice?.let { n ->
            FooterNote(noticeText(n), Modifier.padding(bottom = 8.dp).testTag("voice-pack-notice"), color = EzerTheme.colors.bad)
        }
        GroupCard {
            cards.forEachIndexed { i, card ->
                VoicePackRow(
                    card, first = i == 0, mirrorEnabled = mirrorEnabled,
                    onDownload = { viewModel.download(card.entry) },
                    onCancel = { viewModel.cancel(card.entry) },
                    onDelete = { deleting = card.entry },
                )
            }
        }
        GroupCard(Modifier.padding(top = 12.dp)) {
            ListRow(
                null, stringResource(R.string.voice_pack_mirror), subtitle = stringResource(R.string.voice_pack_mirror_note), first = true,
            ) {
                EzerSwitch(mirrorEnabled, viewModel::setMirrorEnabled, Modifier.testTag("voice-pack-mirror-switch"))
            }
        }
    }

    (prompt as? VoicePackPrompt.Metered)?.let { p ->
        EzerDialog(
            onDismissRequest = viewModel::dismissPrompt,
            title = { Text(stringResource(R.string.voice_pack_metered_title)) },
            text = { Text(stringResource(R.string.voice_pack_metered_body, size(context, p.bytes))) },
            dismissButton = { TextButton(onClick = viewModel::dismissPrompt) { Text(stringResource(DesignR.string.cancel)) } },
            confirmButton = {
                TextButton(onClick = viewModel::confirmMetered, modifier = Modifier.testTag("voice-pack-metered-confirm")) {
                    Text(stringResource(R.string.voice_pack_metered_confirm))
                }
            },
        )
    }

    deleting?.let { entry ->
        EzerDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.voice_pack_delete_title)) },
            text = { Text(stringResource(R.string.voice_pack_delete_body, entry.displayName)) },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(DesignR.string.cancel)) } },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleting = null
                        viewModel.delete(entry)
                    },
                    modifier = Modifier.testTag("voice-pack-delete-confirm"),
                ) { Text(stringResource(R.string.voice_pack_delete), color = EzerTheme.colors.bad) }
            },
        )
    }
}

@Composable
private fun VoicePackRow(
    card: VoicePackCard,
    first: Boolean,
    mirrorEnabled: Boolean,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    val c = EzerTheme.colors
    val context = LocalContext.current
    val entry = card.entry
    val id = entry.id
    val progress = card.progress
    val downloading = progress != null && progress.phase != DownloadPhase.Failed
    val failed = progress?.phase == DownloadPhase.Failed
    val fraction = progress?.fraction()
    val languages = languagesText(entry)
    val meta = when (card.status) {
        VoicePackStatus.Installed -> stringResource(R.string.voice_pack_row_installed, languages)
        VoicePackStatus.UpdateAvailable -> stringResource(R.string.voice_pack_row_update, languages)
        VoicePackStatus.Corrupt -> languages
        VoicePackStatus.NotInstalled -> stringResource(R.string.voice_pack_meta, languages, size(context, entry.totalBytes))
    }
    Column(
        Modifier.fillMaxWidth().testTag("voice-pack-$id")
            .then(if (first) Modifier else Modifier.topDivider(c.hair))
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(entry.displayName, style = EzerType.Body, color = c.ink)
                    if (card.recommended) StatusPill(stringResource(R.string.voice_pack_recommended), PillTone.Accent, Modifier.testTag("voice-pack-recommended-$id"))
                }
                Text(meta, Modifier.padding(top = 2.dp).testTag("voice-pack-status-$id"), fontSize = 13.sp, lineHeight = 18.sp, color = c.ink3)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                when {
                    downloading -> PackPill(
                        fraction?.let { stringResource(R.string.voice_pack_cancel_percent, (it * 100).toInt()) } ?: stringResource(R.string.voice_pack_cancel),
                        "voice-pack-cancel-$id", onCancel,
                    )
                    card.status == VoicePackStatus.Installed -> PackPill(stringResource(R.string.voice_pack_delete), "voice-pack-delete-$id", onDelete, c.bad)
                    card.status == VoicePackStatus.UpdateAvailable -> {
                        PackPill(stringResource(R.string.voice_pack_update), "voice-pack-download-$id", onDownload)
                        PackPill(stringResource(R.string.voice_pack_delete), "voice-pack-delete-$id", onDelete, c.bad)
                    }
                    card.status == VoicePackStatus.Corrupt -> PackPill(stringResource(R.string.voice_pack_redownload), "voice-pack-download-$id", onDownload)
                    failed -> PackPill(stringResource(R.string.voice_pack_retry), "voice-pack-download-$id", onDownload)
                    else -> PackPill(stringResource(R.string.voice_pack_download), "voice-pack-download-$id", onDownload)
                }
            }
        }
        if (downloading) {
            val name = entry.displayName
            val state = fraction?.let { stringResource(R.string.voice_pack_status_downloading_percent, (it * 100).toInt()) }
                ?: stringResource(R.string.voice_pack_status_downloading)
            val bar = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("voice-pack-progress-$id")
                .semantics {
                    contentDescription = name
                    stateDescription = state
                }
            if (fraction != null) LinearProgressIndicator(progress = { fraction }, modifier = bar)
            else LinearProgressIndicator(modifier = bar)
        }
        val problem = when {
            card.status == VoicePackStatus.Corrupt -> stringResource(R.string.voice_pack_status_corrupt)
            failed -> stringResource(if (mirrorEnabled) R.string.voice_pack_download_failed else R.string.voice_pack_download_failed_mirror_off)
            else -> null
        }
        problem?.let {
            Text(it, Modifier.padding(top = 6.dp).testTag("voice-pack-failed-$id"), fontSize = 13.sp, lineHeight = 18.sp, color = c.bad)
        }
    }
}

@Composable
private fun PackPill(label: String, tag: String, onClick: () -> Unit, color: Color = EzerTheme.colors.ink) {
    Text(
        label,
        Modifier.clip(RoundedCornerShape(15.dp)).background(EzerTheme.colors.fill).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp).testTag(tag),
        fontSize = 13.5.sp, color = color, maxLines = 1,
    )
}

private fun Modifier.topDivider(color: Color): Modifier = drawBehind {
    drawLine(color, Offset(16.dp.toPx(), 0f), Offset(this.size.width, 0f), 0.5.dp.toPx())
}

@Composable
fun languagesText(entry: VoicePackEntry): String {
    val locale = androidx.compose.ui.platform.LocalLocale.current.platformLocale
    return if (entry.languages.size <= MAX_NAMED_LANGUAGES) {
        entry.languages.joinToString(if (locale.language == "ja") "\u3001" else ", ") { code ->
            Locale.forLanguageTag(code).getDisplayLanguage(locale).ifBlank { code }
        }
    } else stringResource(R.string.voice_pack_languages_count, entry.languages.size)
}

private const val MAX_NAMED_LANGUAGES = 5

@Composable
private fun noticeText(n: VoicePackNotice): String {
    val context = LocalContext.current
    return when (n) {
        is VoicePackNotice.NoSpace -> stringResource(R.string.voice_pack_no_space, size(context, n.needed), size(context, n.free))
        VoicePackNotice.Unsupported -> stringResource(R.string.voice_pack_unsupported)
        VoicePackNotice.NotStarted -> stringResource(R.string.voice_pack_not_started)
        VoicePackNotice.DeleteFailed -> stringResource(R.string.voice_pack_delete_failed)
        VoicePackNotice.MirrorSaveFailed -> stringResource(DesignR.string.about_mirrors_save_failed)
    }
}

@Composable
fun rememberResumeCount(): Int {
    var count by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        count++
        onPauseOrDispose {}
    }
    return count
}

@Composable
fun voicePackBadge(environment: VoiceModelEnvironment, snapshot: VoiceCatalogSnapshot, resumed: Int): (VoiceOption) -> String? {
    val label = stringResource(R.string.voice_pack_needs_download)
    val missing = remember(snapshot, resumed) {
        snapshot.models.filter { it.serviceId == OnDeviceCatalog.SERVICE_ID }
            .filter { environment.voicePackNeedsDownload(OnDeviceCatalog.ref(it.id)) }
            .mapTo(HashSet()) { it.id }
    }
    return { option -> label.takeIf { OnDeviceCatalog.isOnDevice(option.ref) && option.ref.modelId in missing } }
}

private fun DownloadProgress.fraction(): Float? =
    if (totalBytes > 0) (doneBytes.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f) else null

private fun size(context: Context, bytes: Long): String = Formatter.formatShortFileSize(context, bytes)
