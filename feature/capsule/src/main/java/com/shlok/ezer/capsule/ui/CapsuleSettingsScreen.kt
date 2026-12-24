package com.shlok.ezer.capsule.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import com.shlok.ezer.ui.components.Hairline
import com.shlok.ezer.ui.theme.EzerType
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
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.capsule
import com.shlok.ezer.strings.design

object CapsuleSettingsCopy {
    val TITLE: String get() = S.design.capsuleSettingsTitle
    
    val BACKGROUND: String get() = S.capsule.settingsBackground
    val IDLE_OPACITY: String get() = S.design.capsuleIdleOpacity
    val CARD_SIZE: String get() = S.design.capsuleCardSize

    fun scaleLabel(scale: CapsuleCardScale): String = when (scale) {
        CapsuleCardScale.Small -> S.capsule.cardSizeSmall
        CapsuleCardScale.Normal -> S.capsule.cardSizeNormal
        CapsuleCardScale.Large -> S.capsule.cardSizeLarge
        CapsuleCardScale.XLarge -> S.capsule.cardSizeXlarge
    }

    fun label(mode: CapsuleMode): String = when (mode) {
        CapsuleMode.Off -> S.capsule.modeOff
        CapsuleMode.DuringTasks -> S.capsule.modeTasks
        CapsuleMode.Always -> S.capsule.modeAlways
    }

    fun detail(mode: CapsuleMode): String = when (mode) {
        CapsuleMode.Off -> S.capsule.modeOffDetail
        CapsuleMode.DuringTasks -> S.capsule.modeTasksDetail
        CapsuleMode.Always -> S.capsule.modeAlwaysDetail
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
            GroupLabel(S.capsule.style)
            GroupCard {
                RadioRow(
                    S.capsule.styleClassic,
                    selected = style == CapsuleStyle.Classic,
                    onClick = { flags.setCapsuleStyle(CapsuleStyle.Classic) },
                    subtitle = S.capsule.styleClassicDetail,
                    first = true,
                    modifier = Modifier.testTag("capsule-style-classic"),
                )
                RadioRow(
                    S.capsule.styleIsland,
                    selected = style == CapsuleStyle.DynamicIsland,
                    onClick = { flags.setCapsuleStyle(CapsuleStyle.DynamicIsland) },
                    subtitle = S.capsule.styleIslandDetail,
                    modifier = Modifier.testTag("capsule-style-island"),
                )
            }
            GroupCard {
                ListRow(EzerIcons.More, S.design.capsuleEntriesTitle, first = true, onClick = onOpenEntries,
                    modifier = Modifier.testTag("capsule-entries")) { RowChevron() }
            }
            GroupLabel(S.capsule.lookGroup)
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
                ListRow(EzerIcons.EyeOff, S.design.capsuleHideAtEdge, first = true,
                    onClick = { flags.setCapsuleHideAtEdge(!hideAtEdge) },
                    modifier = Modifier.focusHighlightTarget(SettingsFocusKey.CAPSULE_HIDE_AT_EDGE)) {
                    EzerSwitch(hideAtEdge, flags::setCapsuleHideAtEdge, Modifier.testTag("capsule-hide-at-edge"))
                }
                ListRow(EzerIcons.Screens, S.design.capsuleHideFullscreen,
                    onClick = { flags.setCapsuleHideFullscreen(!hideFullscreen) },
                    modifier = Modifier.focusHighlightTarget(SettingsFocusKey.CAPSULE_HIDE_FULLSCREEN)) {
                    EzerSwitch(hideFullscreen, flags::setCapsuleHideFullscreen, Modifier.testTag("capsule-hide-fullscreen"))
                }
                ListRow(EzerIcons.Apps, S.design.capsuleTileEnabled,
                    onClick = { setQuickSettings(!quickSettings) },
                    modifier = Modifier.focusHighlightTarget(SettingsFocusKey.CAPSULE_QUICK_SETTINGS)) {
                    EzerSwitch(quickSettings, ::setQuickSettings, Modifier.testTag("capsule-quick-settings"))
                }
            }
        }
        GroupLabel(S.capsule.assistantGroup)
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
