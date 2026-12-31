package com.shlok.ezer.settings.ui

import com.shlok.ezer.ui.components.EzerSlider
import com.shlok.ezer.ui.theme.EzerTheme
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import com.shlok.ezer.contracts.ThemeAccent
import com.shlok.ezer.contracts.ThemeMode
import com.shlok.ezer.ui.components.SegmentedControl
import com.shlok.ezer.contracts.SkinBlur
import com.shlok.ezer.contracts.SkinSpec
import com.shlok.ezer.ui.components.EzerSwitch
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.RowValue
import kotlin.math.roundToInt
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.settings

@Composable
fun SandboxScreen(onBack: () -> Unit, onOpenTerminal: (com.shlok.ezer.cap.sandbox.WorkspaceUsage) -> Unit = {}) {
    PageScaffold(S.settings.sandbox, onBack) { AdvancedSettings(onOpenTerminal) }
}

fun appearanceLabel(mode: ThemeMode): String = (when (mode) {
        ThemeMode.System -> S.settings.appearanceSystem
        ThemeMode.Light -> S.settings.appearanceLight
        ThemeMode.Dark -> S.settings.appearanceDark
    })

@Composable
internal fun SkinControls(skin: SkinSpec, onChange: (SkinSpec) -> Unit) {
    val scrimLabel = S.settings.skinScrim
    ListRow(null, scrimLabel) { RowValue("${skin.scrim}%") }
    EzerSlider(
        value = skin.scrim.toFloat(),
        onValueChange = { v -> v.roundToInt().let { if (it != skin.scrim) onChange(skin.copy(scrim = it)) } },
        range = SkinSpec.MIN_SCRIM.toFloat()..SkinSpec.MAX_SCRIM.toFloat(),
        modifier = Modifier.padding(horizontal = EzerTheme.rowInset).semantics { contentDescription = scrimLabel }.testTag("skin-scrim"),
    )
    val positionLabel = S.settings.skinPosition
    ListRow(null, positionLabel)
    EzerSlider(
        value = skin.focus,
        onValueChange = { v -> ((v * 20).roundToInt() / 20f).let { if (it != skin.focus) onChange(skin.copy(focus = it)) } },
        range = -1f..1f,
        modifier = Modifier.padding(horizontal = EzerTheme.rowInset).semantics { contentDescription = positionLabel }.testTag("skin-position"),
    )
    ListRow(null, S.settings.skinBlur)
    SegmentedControl(
        listOf(S.settings.skinBlurOff, S.settings.skinBlurLight, S.settings.skinBlurStrong),
        selected = skin.blur.ordinal,
        onSelect = { onChange(skin.copy(blur = SkinBlur.entries[it])) },
        modifier = Modifier.padding(start = EzerTheme.rowInset, end = EzerTheme.rowInset, bottom = 12.dp),
    )
    ListRow(
        null, S.settings.skinAccentFollow, note = S.settings.skinAccentFollowSub,
    ) {
        EzerSwitch(skin.accentFromImage, { onChange(skin.copy(accentFromImage = it)) }, Modifier.testTag("skin-accent-follow"))
    }
}

fun accentLabel(accent: ThemeAccent): String = (when (accent) {
        ThemeAccent.Blue -> S.settings.accentBlue
        ThemeAccent.Indigo -> S.settings.accentIndigo
        ThemeAccent.Purple -> S.settings.accentPurple
        ThemeAccent.Pink -> S.settings.accentPink
        ThemeAccent.Teal -> S.settings.accentTeal
        ThemeAccent.Graphite -> S.settings.accentGraphite
        ThemeAccent.Wallpaper -> S.settings.accentWallpaper
    })
