package com.shlok.ezer.settings.ui.models

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.model.ImageAspect
import com.shlok.ezer.core.model.ImageRequest
import com.shlok.ezer.settings.ImageChoice
import com.shlok.ezer.settings.ImageModelSettings
import com.shlok.ezer.settings.ImageProtocol
import com.shlok.ezer.settings.Provider
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.canGenerateImages
import com.shlok.ezer.settings.Ability
import com.shlok.ezer.settings.Vendors
import com.shlok.ezer.ui.components.SelectChip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import com.shlok.ezer.settings.imageModel
import com.shlok.ezer.settings.imageProtocol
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
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.CancellationException
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.settings

@Composable
fun ImageModelScreen(
    store: ProviderStore,
    onBack: () -> Unit,
    settings: ImageModelSettings = ImageModelSettings.get(LocalContext.current),
    onAsk: (VendorDirectoryRequest.Ask) -> Unit = {},
) {
    val context = LocalContext.current
    val state by settings.state.collectAsStateWithLifecycle()
    val providers by store.providers.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val trials = remember(scope) { MediaTrials<ImageChoice>(scope) }
    val tests by trials.states.collectAsStateWithLifecycle()
    val eligible = providers.filter(Provider::canGenerateImages)
    val choice = state.choice?.takeIf { selected ->
        eligible.any { it.id == selected.providerId } || state.services.any { it.id == selected.providerId }
    }
    val groups = eligible.map { p ->
        val offered = Vendors.of(p)?.imageFor(p)?.models.orEmpty()
        MediaGroup(p.id, ModelsCopy.providerName(p), offered, offered.firstOrNull() ?: "gpt-image-1")
    } + state.services.map { s ->
        MediaGroup(s.id, s.name, emptyList(), "gpt-image-1", onDelete = { settings.removeService(s.id) })
    }

    val backups = MediaBackups(
        S.settings.imageBackupTitle, choice?.let { MediaPick(it.providerId, it.model) },
        state.backups.map { MediaPick(it.providerId, it.model) }, ImageModelSettings.MAX_BACKUPS,
        save = { picks ->
            settings.setBackups(picks.mapNotNull { p ->
                state.backups.firstOrNull { it.providerId == p.group && it.model == p.model }
                    ?: (eligible.firstOrNull { it.id == p.group }?.imageProtocol() ?: settings.service(p.group)?.protocol)
                        ?.let { ImageChoice(p.group, p.model, it) }
            })
        },
    )
    MediaBackupPages(backups, groups, Ability.Image, VendorFilter.Image, providers, onAsk) { pickBackup ->
        Page(S.settings.roleImage, onBack) {
            Text(S.settings.imageHint, Modifier.padding(top = 4.dp, bottom = 12.dp), style = EzerType.Body, color = EzerTheme.colors.ink2)
            GroupCard {
                RadioRow(
                    S.settings.imageNone, selected = choice == null, first = true, subtitle = S.settings.imageNoneSub,
                    onClick = { settings.setChoice(null) },
                    modifier = Modifier.testTag("image-none"),
                )
            }
            MediaModelGroups(
                groups, choice?.providerId, choice?.model,
                onPick = { g, m ->
                    val protocol = eligible.firstOrNull { it.id == g.id }?.imageProtocol() ?: settings.service(g.id)?.protocol ?: return@MediaModelGroups
                    settings.setChoice(ImageChoice(g.id, m, protocol))
                },
                test = choice?.let { tests[it] } ?: MediaTest.Idle,
                onTest = {
                    val selected = choice?.takeIf { it == settings.state.value.choice } ?: return@MediaModelGroups
                    val caps = settings.capabilities() ?: return@MediaModelGroups
                    val port = store.imageModel(selected, caps, settings) ?: return@MediaModelGroups
                    trials.start(selected) {
                        try {
                            val response = port.generate(ImageRequest("A small red apple on a white table", ImageAspect.Square, 1))
                            if (response.images.isEmpty()) MediaTest.Failed(S.settings.imageTestFailed(reason = "no image")) else MediaTest.Ok
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            MediaTest.Failed(S.settings.imageTestFailed(reason = e.message ?: e.javaClass.simpleName))
                        }
                    }
                },
                copy = MediaTryCopy(S.settings.imageTry, S.settings.imageTrying, S.settings.imageServiceDelete),
            )
            MediaBackupList(backups, groups, "image-backup", pickBackup)
            MediaAddProvider(Ability.Image, VendorFilter.Image, providers, noneConnected = groups.isEmpty(), onAsk = onAsk)
        }
    }
}
