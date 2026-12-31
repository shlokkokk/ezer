package com.shlok.ezer.voice.ui

import android.content.Context
import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shlok.ezer.download.DownloadPhase
import com.shlok.ezer.download.DownloadProgress
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.voiceEngine
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EmptyNote
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.Page
import com.shlok.ezer.ui.components.PillTone
import com.shlok.ezer.ui.components.Question
import com.shlok.ezer.ui.components.StatusPill
import com.shlok.ezer.ui.components.rememberAsk
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerIcons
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
    Page(S.voiceEngine.packsTitle, onBack) {
        if (viewModel.visible) VoicePacksSection(viewModel)
        else EmptyNote(S.voiceEngine.packsNone, Modifier.testTag("voice-packs-none"), icon = EzerIcons.Mic)
    }
}

@Composable
fun VoicePacksSection(viewModel: VoicePacksViewModel) {
    if (!viewModel.visible) return
    val context = LocalContext.current
    val cards by viewModel.cards.collectAsStateWithLifecycle()
    val prompt by viewModel.prompt.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    var deleting by remember { mutableStateOf<VoicePackEntry?>(null) }
    LifecycleResumeEffect(viewModel) {
        viewModel.refresh()
        onPauseOrDispose {}
    }

    Column(Modifier.testTag("voice-packs")) {
        Text(
            S.voiceEngine.packsLead, Modifier.padding(top = 4.dp, bottom = 12.dp),
            style = EzerType.Body, color = EzerTheme.colors.ink2,
        )
        notice?.let { n ->
            FooterNote(noticeText(n), Modifier.padding(bottom = 8.dp).testTag("voice-pack-notice"), color = EzerTheme.colors.bad)
        }
        val shown = @Composable { card: VoicePackCard ->
            VoicePackItem(
                card,
                onDownload = { viewModel.download(card.entry) },
                onCancel = { viewModel.cancel(card.entry) },
                onDelete = { deleting = card.entry },
            )
        }
        // What is on the phone comes first, then the one that suits its language, then the rest.
        val (here, others) = cards.partition { it.status == VoicePackStatus.Installed || it.status == VoicePackStatus.UpdateAvailable }
        val (best, rest) = others.partition { it.recommended }
        for ((label, group) in listOf(S.voiceEngine.packsHere to here, S.voiceEngine.packsBest to best, S.voiceEngine.packsOthers to rest)) {
            if (group.isEmpty()) continue
            GroupLabel(label)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { for (card in group) key(card.entry.id) { shown(card) } }
        }
    }

    (prompt as? VoicePackPrompt.Metered)?.let { p ->
        EzerDialog(
            onDismissRequest = viewModel::dismissPrompt,
            title = { Text(S.voiceEngine.packMeteredTitle) },
            text = { Text(S.voiceEngine.packMeteredBody(size = size(context, p.bytes))) },
            dismissButton = { TextButton(onClick = viewModel::dismissPrompt) { Text(S.design.cancel) } },
            confirmButton = {
                TextButton(onClick = viewModel::confirmMetered, modifier = Modifier.testTag("voice-pack-metered-confirm")) {
                    Text(S.voiceEngine.packMeteredConfirm)
                }
            },
        )
    }

    deleting?.let { entry ->
        EzerDialog(
            onDismissRequest = { deleting = null },
            title = { Text(S.voiceEngine.packDeleteTitle(pack = entry.displayName)) },
            text = { Text(S.voiceEngine.packDeleteBody) },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(S.design.cancel) } },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleting = null
                        viewModel.delete(entry)
                    },
                    modifier = Modifier.testTag("voice-pack-delete-confirm"),
                ) { Text(S.voiceEngine.packDelete, color = EzerTheme.colors.bad) }
            },
        )
    }
}

/** One pack: what it is good at in plain words, how large it is and which languages it hears. While it loads, the card fills up. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VoicePackItem(card: VoicePackCard, onDownload: () -> Unit, onCancel: () -> Unit, onDelete: () -> Unit) {
    val c = EzerTheme.colors
    val context = LocalContext.current
    val entry = card.entry
    val id = entry.id
    val progress = card.progress
    val downloading = progress != null && progress.phase != DownloadPhase.Failed
    val failed = progress?.phase == DownloadPhase.Failed
    val fraction = progress?.fraction()
    val installed = card.status == VoicePackStatus.Installed || card.status == VoicePackStatus.UpdateAvailable
    val reduce = EzerTheme.reduceMotion
    var allLanguages by rememberSaveable(id) { mutableStateOf(false) }
    val ask = rememberAsk()
    val filled by animateFloatAsState(if (downloading) fraction ?: 0f else 0f, EzerMotion.standard(EzerTheme.reduceMotion), label = "pack-fill")
    Box(Modifier.fillMaxWidth().clip(EzerShapes.Card).background(if (card.recommended && !installed) c.accentSoft else c.fill).testTag("voice-pack-$id")) {
        if (downloading) {
            val name = entry.displayName
            val state = fraction?.let { S.voiceEngine.packStatusDownloadingPercent(percent = (it * 100).toInt()) } ?: S.voiceEngine.packStatusDownloading
            Box(
                Modifier.matchParentSize().testTag("voice-pack-progress-$id").semantics { contentDescription = name; stateDescription = state }
                    .drawBehind {
                        val wide = size.width * filled
                        drawRect(c.accent.copy(alpha = 0.16f), Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - wide else 0f, 0f), Size(wide, size.height))
                    },
            )
        }
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Text(goodAt(id) ?: entry.displayName, style = EzerType.BodyStrong, color = c.ink)
                if (card.recommended) StatusPill(S.voiceEngine.packRecommended, PillTone.Accent, Modifier.testTag("voice-pack-recommended-$id"))
            }
            val meta = when (card.status) {
                VoicePackStatus.Installed -> S.voiceEngine.packStateHere
                VoicePackStatus.UpdateAvailable -> S.voiceEngine.packStateUpdate
                else -> size(context, entry.totalBytes)
            }
            Text(if (goodAt(id) == null) meta else "${entry.displayName} · $meta", Modifier.testTag("voice-pack-status-$id"), style = EzerType.Caption, color = c.ink2)
            val many = entry.languages.size > MAX_NAMED_LANGUAGES
            if (!many) Text(languagesText(entry), style = EzerType.Caption, color = c.ink2)
            val problem = when {
                card.status == VoicePackStatus.Corrupt -> S.voiceEngine.packStatusCorrupt
                failed -> S.voiceEngine.packDownloadFailed
                else -> null
            }
            problem?.let { Text(it, Modifier.testTag("voice-pack-failed-$id"), style = EzerType.Caption, color = c.bad) }
            FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val load = @Composable { label: String ->
                    EzerButton(label, onDownload, Modifier.testTag("voice-pack-download-$id"), kind = if (card.recommended) ButtonKind.Primary else ButtonKind.Secondary, size = ButtonSize.Small, maxLines = 2)
                }
                val delete = @Composable { EzerButton(S.voiceEngine.packDelete, onDelete, Modifier.testTag("voice-pack-delete-$id"), kind = ButtonKind.Secondary, size = ButtonSize.Small, maxLines = 2) }
                when {
                    downloading -> EzerButton(
                        fraction?.let { S.voiceEngine.packCancelPercent(percent = (it * 100).toInt()) } ?: S.voiceEngine.packCancel,
                        { ask(Question(S.voiceEngine.packCancelTitle, S.voiceEngine.packCancelBody(pack = entry.displayName), S.voiceEngine.packCancelYes), onCancel) },
                        Modifier.testTag("voice-pack-cancel-$id"), kind = ButtonKind.Secondary, size = ButtonSize.Small, maxLines = 2,
                    )
                    card.status == VoicePackStatus.Installed -> delete()
                    card.status == VoicePackStatus.UpdateAvailable -> { load(S.voiceEngine.packUpdate); delete() }
                    card.status == VoicePackStatus.Corrupt -> load(S.voiceEngine.packRedownload)
                    failed -> load(S.voiceEngine.packRetry)
                    else -> load(S.voiceEngine.packDownload)
                }
                if (many) EzerButton(languagesText(entry), { allLanguages = !allLanguages }, Modifier.testTag("voice-pack-languages-$id"), kind = ButtonKind.Text, size = ButtonSize.Small, maxLines = 2)
            }
            if (many) AnimatedVisibility(
                allLanguages, enter = expandVertically(EzerMotion.expressive(reduce)) + fadeIn(EzerMotion.quick(reduce)),
                exit = shrinkVertically(EzerMotion.standard(reduce)) + fadeOut(EzerMotion.quick(reduce)),
            ) { Text(languageNames(entry), Modifier.padding(top = 4.dp), style = EzerType.Caption, color = c.ink2) }
        }
    }
}

/** What a pack is good at. The name of a model says nothing to most people, so it stands below. A pack not known here shows its name. */
private fun goodAt(id: String): String? = when (id) {
    "sensevoice-small-int8" -> S.voiceEngine.packGoodSensevoice
    "dolphin-base-ctc-int8" -> S.voiceEngine.packGoodDolphinBase
    "dolphin-small-ctc-int8" -> S.voiceEngine.packGoodDolphinSmall
    "whisper-base-int8" -> S.voiceEngine.packGoodWhisperBase
    "whisper-small-int8" -> S.voiceEngine.packGoodWhisperSmall
    else -> null
}

/** Every language of a pack in the words of the app's language, in its order. */
@Composable
private fun languageNames(entry: VoicePackEntry): String {
    val locale = androidx.compose.ui.platform.LocalLocale.current.platformLocale
    return remember(entry, locale) {
        entry.languages.map { Locale.forLanguageTag(it).getDisplayLanguage(locale).ifBlank { it } }
            .sortedWith(java.text.Collator.getInstance(locale)).joinToString(if (locale.language == "ja") "\u3001" else ", ")
    }
}

@Composable
fun languagesText(entry: VoicePackEntry): String {
    val locale = androidx.compose.ui.platform.LocalLocale.current.platformLocale
    return if (entry.languages.size <= MAX_NAMED_LANGUAGES) {
        entry.languages.joinToString(if (locale.language == "ja") "\u3001" else ", ") { code ->
            Locale.forLanguageTag(code).getDisplayLanguage(locale).ifBlank { code }
        }
    } else S.voiceEngine.packLanguagesCount(count = entry.languages.size)
}

private const val MAX_NAMED_LANGUAGES = 5

@Composable
private fun noticeText(n: VoicePackNotice): String {
    val context = LocalContext.current
    return when (n) {
        is VoicePackNotice.NoSpace -> S.voiceEngine.packNoSpace(needed = size(context, n.needed), free = size(context, n.free))
        VoicePackNotice.Unsupported -> S.voiceEngine.packUnsupported
        VoicePackNotice.NotStarted -> S.voiceEngine.packNotStarted
        VoicePackNotice.DeleteFailed -> S.voiceEngine.packDeleteFailed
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
    val label = S.voiceEngine.packNeedsDownload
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
