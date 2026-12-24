package com.shlok.ezer.capsule.ui

import com.shlok.ezer.design.R as DesignR
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import com.shlok.ezer.ui.components.Hairline
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.feature.capsule.R
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.shlok.ezer.capsule.CapsulePrefs
import androidx.compose.foundation.layout.size
import com.shlok.ezer.ui.components.EzerSwitch
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.shlok.ezer.capsule.CapsuleCardScale
import com.shlok.ezer.capsule.CapsuleIdleOpacity
import com.shlok.ezer.capsule.CapsuleMode
import com.shlok.ezer.capsule.CapsuleStyle
import com.shlok.ezer.capsule.CapsuleTileService
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.RadioRow
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.contracts.SettingsFocusKey
import com.shlok.ezer.ui.components.focusHighlightTarget
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import kotlin.math.roundToInt

object CapsuleSettingsCopy {
    val TITLE: String get() = tr(DesignR.string.capsule_settings_title)
    
    val BACKGROUND: String get() = tr(R.string.capsule_settings_background)
    val IDLE_OPACITY: String get() = tr(DesignR.string.capsule_idle_opacity)
    val CARD_SIZE: String get() = tr(DesignR.string.capsule_card_size)

    fun scaleLabel(scale: CapsuleCardScale): String = when (scale) {
        CapsuleCardScale.Small -> tr(R.string.capsule_card_size_small)
        CapsuleCardScale.Normal -> tr(R.string.capsule_card_size_normal)
        CapsuleCardScale.Large -> tr(R.string.capsule_card_size_large)
        CapsuleCardScale.XLarge -> tr(R.string.capsule_card_size_xlarge)
    }

    fun label(mode: CapsuleMode): String = when (mode) {
        CapsuleMode.Off -> tr(R.string.capsule_mode_off)
        CapsuleMode.DuringTasks -> tr(R.string.capsule_mode_tasks)
        CapsuleMode.Always -> tr(R.string.capsule_mode_always)
    }

    fun detail(mode: CapsuleMode): String = when (mode) {
        CapsuleMode.Off -> tr(R.string.capsule_mode_off_detail)
        CapsuleMode.DuringTasks -> tr(R.string.capsule_mode_tasks_detail)
        CapsuleMode.Always -> tr(R.string.capsule_mode_always_detail)
    }
}

@Composable
fun CapsuleScreen(
    mode: CapsuleMode,
    onMode: (CapsuleMode) -> Unit,
    onBack: () -> Unit,
    idleOpacity: CapsuleIdleOpacity = CapsuleIdleOpacity.DEFAULT,
    onIdleOpacity: (CapsuleIdleOpacity) -> Unit = {},
    cardScale: CapsuleCardScale = CapsuleCardScale.DEFAULT,
    onCardScale: (CapsuleCardScale) -> Unit = {},
    onOpenEntries: () -> Unit = {},
    assistantRole: @Composable () -> Unit = {},
) {
    val context = LocalContext.current
    val flags = remember { CapsulePrefs.get(context) }
    val hideAtEdge by remember(flags) { flags.capsuleHideAtEdgeChanges() }.collectAsStateWithLifecycle(flags.capsuleHideAtEdge())
    val hideFullscreen by remember(flags) { flags.capsuleHideFullscreenChanges() }.collectAsStateWithLifecycle(flags.capsuleHideFullscreen())
    val style by remember(flags) { flags.capsuleStyleChanges() }.collectAsStateWithLifecycle(flags.capsuleStyle())
    var quickSettings by remember { mutableStateOf(CapsuleTileService.isAvailable(context)) }
    fun setQuickSettings(on: Boolean) {
        CapsuleTileService.setAvailable(context, on)
        quickSettings = CapsuleTileService.isAvailable(context)
    }
    PageScaffold(CapsuleSettingsCopy.TITLE, onBack) {
        GroupCard {
            CapsuleMode.entries.forEachIndexed { i, m ->
                RadioRow(
                    CapsuleSettingsCopy.label(m), selected = m == mode, onClick = { onMode(m) },
                    subtitle = CapsuleSettingsCopy.detail(m), first = i == 0,
                )
            }
        }
        if (mode != CapsuleMode.Off) {
            GroupLabel(stringResource(R.string.capsule_style))
            GroupCard {
                RadioRow(
                    stringResource(R.string.capsule_style_classic),
                    selected = style == CapsuleStyle.Classic,
                    onClick = { flags.setCapsuleStyle(CapsuleStyle.Classic) },
                    subtitle = stringResource(R.string.capsule_style_classic_detail),
                    first = true,
                    modifier = Modifier.testTag("capsule-style-classic"),
                )
                RadioRow(
                    stringResource(R.string.capsule_style_island),
                    selected = style == CapsuleStyle.DynamicIsland,
                    onClick = { flags.setCapsuleStyle(CapsuleStyle.DynamicIsland) },
                    subtitle = stringResource(R.string.capsule_style_island_detail),
                    modifier = Modifier.testTag("capsule-style-island"),
                )
            }
            GroupCard {
                ListRow(EzerIcons.More, stringResource(DesignR.string.capsule_entries_title), first = true, onClick = onOpenEntries,
                    modifier = Modifier.testTag("capsule-entries")) { RowChevron() }
            }
            GroupLabel(stringResource(R.string.capsule_look_group))
            GroupCard {
                StepSlider(
                    CapsuleSettingsCopy.IDLE_OPACITY, "${idleOpacity.percent}%",
                    CapsuleIdleOpacity.entries.indexOf(idleOpacity),
                    onStep = { onIdleOpacity(CapsuleIdleOpacity.entries[it.coerceIn(CapsuleIdleOpacity.entries.indices)]) },
                    Modifier.focusHighlightTarget(SettingsFocusKey.CAPSULE_IDLE_OPACITY), tag = "capsule-idle-opacity",
                )
                Hairline(start = 16.dp)
                StepSlider(
                    CapsuleSettingsCopy.CARD_SIZE, CapsuleSettingsCopy.scaleLabel(cardScale),
                    CapsuleCardScale.entries.indexOf(cardScale),
                    onStep = { onCardScale(CapsuleCardScale.entries[it.coerceIn(CapsuleCardScale.entries.indices)]) },
                    Modifier.focusHighlightTarget(SettingsFocusKey.CAPSULE_CARD_SIZE), tag = "capsule-card-size",
                )
            }
            GroupCard {
                ListRow(EzerIcons.EyeOff, stringResource(DesignR.string.capsule_hide_at_edge), first = true,
                    onClick = { flags.setCapsuleHideAtEdge(!hideAtEdge) },
                    modifier = Modifier.focusHighlightTarget(SettingsFocusKey.CAPSULE_HIDE_AT_EDGE)) {
                    EzerSwitch(hideAtEdge, flags::setCapsuleHideAtEdge, Modifier.testTag("capsule-hide-at-edge"))
                }
                ListRow(EzerIcons.Screens, stringResource(DesignR.string.capsule_hide_fullscreen),
                    onClick = { flags.setCapsuleHideFullscreen(!hideFullscreen) },
                    modifier = Modifier.focusHighlightTarget(SettingsFocusKey.CAPSULE_HIDE_FULLSCREEN)) {
                    EzerSwitch(hideFullscreen, flags::setCapsuleHideFullscreen, Modifier.testTag("capsule-hide-fullscreen"))
                }
                ListRow(EzerIcons.Apps, stringResource(DesignR.string.capsule_tile_enabled),
                    onClick = { setQuickSettings(!quickSettings) },
                    modifier = Modifier.focusHighlightTarget(SettingsFocusKey.CAPSULE_QUICK_SETTINGS)) {
                    EzerSwitch(quickSettings, ::setQuickSettings, Modifier.testTag("capsule-quick-settings"))
                }
            }
        }
        GroupLabel(stringResource(R.string.capsule_assistant_group))
        assistantRole()
        if (mode != CapsuleMode.Off) FooterNote(CapsuleSettingsCopy.BACKGROUND)
    }
}

@Composable
private fun StepSlider(title: String, value: String, index: Int, onStep: (Int) -> Unit, modifier: Modifier, tag: String) {
    val c = EzerTheme.colors
    Column(modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = EzerType.Body, color = c.ink)
            Text(value, style = EzerType.Value, color = c.ink3)
        }
        Slider(
            value = index.toFloat(),
            onValueChange = { onStep(it.roundToInt()) },
            valueRange = 0f..3f,
            steps = 2,
            modifier = Modifier.testTag(tag),
        )
    }
}
