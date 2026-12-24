package com.shlok.ezer.settings.ui.models

import com.shlok.ezer.ui.components.SubPages
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.runtime.LaunchedEffect
import com.shlok.ezer.ui.openInSystemBrowser
import com.shlok.ezer.settings.Vendor
import com.shlok.ezer.settings.Vendors
import com.shlok.ezer.ui.theme.EzerType
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shlok.ezer.core.model.OpenAiVideos
import com.shlok.ezer.core.model.VideoBackend
import com.shlok.ezer.core.model.VideoBackends
import com.shlok.ezer.core.model.VideoRequest
import com.shlok.ezer.settings.Ability
import com.shlok.ezer.settings.Provider
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.VideoChoice
import com.shlok.ezer.settings.VideoProviders
import com.shlok.ezer.settings.VideoSelection
import com.shlok.ezer.settings.VideoSettings
import com.shlok.ezer.settings.videoModel
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.InputRow
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.Page
import com.shlok.ezer.ui.components.RadioRow
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.TileTone
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import kotlinx.coroutines.CancellationException
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.settings

@Composable
fun VideoModelScreen(
    store: ProviderStore,
    onBack: () -> Unit,
    settings: VideoSettings = VideoSettings.get(LocalContext.current),
    onAsk: (VendorDirectoryRequest.Ask) -> Unit = {},
) {
    val context = LocalContext.current
    var keyFor by rememberSaveable { mutableStateOf<String?>(null) }
    val asked by VideoVendorRequest.pending.collectAsStateWithLifecycle()
    LaunchedEffect(asked) {
        val id = asked ?: return@LaunchedEffect
        VideoVendorRequest.pending.value = null
        val backends = Vendors.all.firstOrNull { it.id == id }?.video.orEmpty()
        if (settings.state.value.services.none { it.backendId in backends }) keyFor = id
    }
    SubPages(keyFor?.takeIf { id -> Vendors.all.any { it.id == id } }, onClose = { keyFor = null }, page = { id ->
        VideoVendorKeyPage(Vendors.all.first { it.id == id }, settings, onDone = { keyFor = null })
    }) {
        VideoModelPage(store, settings, onBack, onAsk = { ask ->
            if (ask.vendor != null && Vendors.all.firstOrNull { it.id == ask.vendor }?.let(::ownVideoKeyPage) == true) keyFor = ask.vendor
            else onAsk(ask)
        })
    }

}

@Composable
private fun VideoModelPage(store: ProviderStore, settings: VideoSettings, onBack: () -> Unit, onAsk: (VendorDirectoryRequest.Ask) -> Unit) {
    val state by settings.state.collectAsStateWithLifecycle()
    val providers by store.providers.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val c = EzerTheme.colors
    val trials = remember(scope) { MediaTrials<VideoChoice>(scope) }
    val tests by trials.states.collectAsStateWithLifecycle()
    val compatible = VideoProviders.compatible(providers)
    val selection = VideoProviders.resolve(state.choice, providers, state.services)
    val target = when (selection) {
        is VideoSelection.Ready -> selection.target
        is VideoSelection.NoModel -> selection.target
        else -> null
    }
    val choice = state.choice
    val backends = compatible.associate { (p, b) -> p.id to b } +
        state.services.mapNotNull { s -> VideoBackends.of(s.backendId)?.let { s.id to it } }
    val groups = compatible.map { (p, b) -> MediaGroup(p.id, ModelsCopy.providerName(p), b.models, b.modelHint) } +
        state.services.map { s ->
            val b = VideoBackends.of(s.backendId)
            MediaGroup(s.id, s.name, b?.models.orEmpty(), b?.modelHint ?: "", onDelete = { settings.removeService(s.id) })
        }

    val backups = MediaBackups(
        S.settings.videoBackupTitle, choice?.takeIf { target != null }?.let { MediaPick(it.providerId, it.model) },
        state.backups.map { MediaPick(it.providerId, it.model) }, VideoSettings.MAX_BACKUPS,
        save = { picks ->
            settings.setBackups(picks.mapNotNull { p ->
                state.backups.firstOrNull { it.providerId == p.group && it.model == p.model }
                    ?: backends[p.group]?.let { VideoChoice(p.group, p.model, it.id) }
            })
        },
    )
    MediaBackupPages(backups, groups, Ability.Video, VendorFilter.Video, providers, onAsk, ::ownVideoKeyPage) { pickBackup ->
        Page(S.settings.roleVideo, onBack) {
            Text(S.settings.videoHint, Modifier.padding(top = 4.dp, bottom = 12.dp), style = EzerType.Body, color = EzerTheme.colors.ink2)
            if (selection is VideoSelection.Stale) FooterNote(S.settings.videoChoiceStale, Modifier.padding(bottom = 8.dp))
            GroupCard {
                RadioRow(
                    S.settings.videoNone, selected = choice == null, first = true, subtitle = S.settings.videoNoneSub,
                    onClick = { settings.setChoice(null) },
                    modifier = Modifier.testTag("video-none"),
                )
            }
            MediaModelGroups(
                groups, target?.id, choice?.model?.takeIf { target != null },
                onPick = { g, m ->
                    val b = backends[g.id] ?: return@MediaModelGroups
                    settings.setChoice(VideoChoice(g.id, m, b.id))
                },
                test = choice?.let { tests[it] } ?: MediaTest.Idle,
                onTest = {
                    val current = choice?.takeIf { it == settings.state.value.choice } ?: return@MediaModelGroups
                    val ready = VideoProviders.resolve(current, store.providers.value, settings.state.value.services) as? VideoSelection.Ready
                        ?: return@MediaModelGroups
                    val port = store.videoModel(current, settings)
                    val caps = ready.capabilities
                    trials.start(current) {
                        if (port == null) return@start MediaTest.Failed(S.settings.videoTestFailed(reason = S.settings.videoTestNoKey))
                        try {
                            val out = port.generate(
                                VideoRequest(
                                    "A red apple slowly rotating on a white table",
                                    caps.durations.first, caps.aspects.first(),
                                    caps.resolutions.minBy { r -> r.filter(Char::isDigit).toIntOrNull() ?: Int.MAX_VALUE },
                                ),
                            )
                            if (out.url == null && out.bytes == null) MediaTest.Failed(S.settings.videoTestFailed(reason = "no video")) else MediaTest.Ok
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            MediaTest.Failed(S.settings.videoTestFailed(reason = e.message ?: e.javaClass.simpleName))
                        }
                    }
                },
                copy = MediaTryCopy(S.settings.videoTry, S.settings.videoTrying, S.settings.videoServiceDelete),
                idleNote = S.settings.videoTestNote,
            )
            MediaBackupList(backups, groups, "video-backup", pickBackup)
            MediaAddProvider(Ability.Video, VendorFilter.Video, providers, noneConnected = groups.isEmpty(), onAsk = onAsk, ownKeyPage = ::ownVideoKeyPage)
        }
    }
}

object VideoVendorRequest {
    val pending = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
}

internal fun ownVideoKeyPage(v: Vendor): Boolean =
    v.presets.isEmpty() && v.video.any { VideoBackends.of(it)?.defaultBaseUrl != null }

@Composable
private fun VideoVendorKeyPage(vendor: Vendor, settings: VideoSettings, onDone: () -> Unit) {
    val c = EzerTheme.colors
    val context = LocalContext.current
    val backend = vendor.video.firstNotNullOfOrNull { VideoBackends.of(it) } ?: return
    val url = backend.defaultBaseUrl ?: return
    var key by remember { mutableStateOf("") }
    Page(vendor.name, onDone) {
        GroupCard(Modifier.padding(top = 8.dp)) {
            androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 12.dp)) {
                Text(S.settings.modelsUrl, style = EzerType.Body, color = c.ink)
                Text(url, Modifier.padding(top = 4.dp), fontSize = 13.5.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, color = c.ink2)
            }
            InputRow("API Key", key, onChange = { key = it }, placeholder = "sk-…", secret = true, first = false, modifier = Modifier.testTag("video-vendor-key"))
        }
        vendor.keyUrl?.let { site ->
            Text(
                ModelSetupCopy.KEY_WEBSITE + " ↗",
                Modifier.padding(start = 16.dp, top = 8.dp).clickable { openInSystemBrowser(context, site) },
                style = EzerType.Caption, color = c.ink,
            )
        }
        FooterNote(S.settings.modelsKeyNote)
        EzerButton(
            S.design.save,
            onClick = { settings.addService(vendor.name, url, key.trim(), backend.id, backend.models.first()); onDone() },
            enabled = key.isNotBlank(),
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp).testTag("video-vendor-save"),
        )
    }
}
