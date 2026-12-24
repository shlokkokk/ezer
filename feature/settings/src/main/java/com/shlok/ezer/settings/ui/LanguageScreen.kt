package com.shlok.ezer.settings.ui

import com.shlok.ezer.ui.components.SubPages
import com.shlok.ezer.contracts.SettingsFocusKey
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.RowValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import com.shlok.ezer.settings.FeatureFlags
import com.shlok.ezer.contracts.ThemeAccent
import com.shlok.ezer.contracts.ThemeMode
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import com.shlok.ezer.ui.components.showNotice
import com.shlok.ezer.ui.theme.WallpaperAccent
import com.shlok.ezer.ui.theme.accentTone
import com.shlok.ezer.ui.theme.SkinImage
import com.shlok.ezer.ui.theme.LogoImage
import com.shlok.ezer.ui.components.EzerLogo
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.draw.clip
import androidx.compose.material3.Icon
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.RadioRow
import com.shlok.ezer.ui.components.focusHighlightTarget
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.settings.ui.language.ENGLISH_HINT
import com.shlok.ezer.settings.ui.language.LanguagePacksScreen
import com.shlok.ezer.settings.ui.language.languageName
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.settings

/** On the first page of the settings. */
@Composable
internal fun LanguageAppearanceRow(language: String?, first: Boolean = false, onClick: () -> Unit) =
    ListRow(EzerIcons.Globe, S.settings.languageAppearance, subtitle = ENGLISH_HINT.takeIf { it !in S.settings.languageAppearance }, first = first, onClick = onClick) {
        RowValue(languageName(language))
        RowChevron()
    }

@Composable
fun LanguageScreen(language: String?, onLanguage: (String?) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val flags = remember { FeatureFlags.get(context) }
    val themeMode by remember(flags) { flags.themeModeChanges() }.collectAsStateWithLifecycle(flags.themeMode())
    val themeAccent by remember(flags) { flags.themeAccentChanges() }.collectAsStateWithLifecycle(flags.themeAccent())
    val skin by remember(flags) { flags.skinChanges() }.collectAsStateWithLifecycle(flags.skin())
    val scope = rememberCoroutineScope()
    val pickSkin = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val imported = SkinImage.import(context, uri)
            if (imported == null) {
                context.showNotice(S.settings.skinFailed)
            } else {
                flags.setSkin(flags.skin().copy(version = System.currentTimeMillis(), focus = 0f, hue = imported.hue))
            }
        }
    }
    val logoVersion by remember(flags) { flags.logoVersionChanges() }.collectAsStateWithLifecycle(flags.logoVersion())
    val pickLogo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val importedVersion = LogoImage.import(context, uri)
            if (importedVersion == null) context.showNotice(S.settings.skinFailed)
            else flags.setLogoVersion(importedVersion)
        }
    }
    var languageOpen by rememberSaveable { mutableStateOf(false) }
    SubPages(
        "languages".takeIf { languageOpen }, onClose = { languageOpen = false },
        page = { LanguagePacksScreen(language, onLanguage, onBack = { languageOpen = false }) },
    ) {
        PageScaffold(S.settings.appearanceTitle, onBack) {
            GroupCard {
                ListRow(
                    // In English too, so it can be found in a language the reader does not know.
                    EzerIcons.Globe, S.settings.languageTitle, first = true, subtitle = ENGLISH_HINT.takeIf { it != S.settings.languageTitle }, onClick = { languageOpen = true },
                    modifier = Modifier.focusHighlightTarget(SettingsFocusKey.APP_LANGUAGE).testTag("language-row"),
                ) {
                    RowValue(languageName(language))
                    RowChevron()
                }
            }
            GroupLabel(S.settings.appearanceGroup)
            GroupCard {
                Column(Modifier.fillMaxWidth().focusHighlightTarget(SettingsFocusKey.APPEARANCE)) {
                    ThemeMode.entries.forEachIndexed { idx, m ->
                        RadioRow(
                            appearanceLabel(m), selected = m == themeMode, first = idx == 0,
                            note = if (m == ThemeMode.System) S.settings.appearanceSystemDetail else null,
                            onClick = {
                                if (m != themeMode) flags.setThemeMode(m)
                            },
                        )
                    }
                }
            }
            GroupLabel(S.settings.accentGroup)
            GroupCard {
                AccentSwatches(themeAccent, enabled = skin.accentHue == null, onPick = { if (it != themeAccent) flags.setThemeAccent(it) })
            }
            GroupLabel(S.settings.appearanceImagesGroup)
            GroupCard {
                Column(Modifier.fillMaxWidth().focusHighlightTarget(SettingsFocusKey.BACKGROUND_SKIN)) {
                    ListRow(
                        null, S.settings.skinGroup, first = true,
                        onClick = { pickSkin.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    ) {
                        RowValue(if (skin.active) S.settings.skinChange else S.design.settingsNotSet)
                        RowChevron()
                    }
                    if (skin.active) {
                        ListRow(null, S.settings.skinClear, onClick = {
                            SkinImage.clear(context)
                            flags.setSkin(flags.skin().copy(version = 0L, hue = null))
                        }, modifier = Modifier.testTag("skin-clear"))
                        SkinControls(skin, flags::setSkin)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            GroupCard {
                Column(Modifier.fillMaxWidth().focusHighlightTarget(SettingsFocusKey.CUSTOM_LOGO)) {
                    ListRow(
                        null, S.settings.logoGroup, first = true,
                        note = S.settings.logoAbout,
                        onClick = { pickLogo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    ) {
                        EzerLogo(28.dp)
                        RowChevron()
                    }
                    if (logoVersion != 0L) ListRow(null, S.settings.logoReset, onClick = {
                        LogoImage.clear(context)
                        flags.setLogoVersion(0L)
                    })
                }
            }
            Spacer(Modifier.height(12.dp))
            GroupCard(note = S.settings.touchFeedbackNote) {
                val touchFeedback by remember(flags) { flags.touchFeedbackChanges() }.collectAsStateWithLifecycle(flags.touchFeedback())
                ListRow(null, S.settings.touchFeedback, first = true, modifier = Modifier.focusHighlightTarget(SettingsFocusKey.TOUCH_FEEDBACK)) {
                    EzerSwitch(touchFeedback, flags::setTouchFeedback, Modifier.testTag("touch-feedback"))
                }
            }
            GroupLabel(S.settings.homeGroup)
            GroupCard(note = S.settings.homeTitlesNote) {
                val titles by remember(flags) { flags.homeTitlesChanges() }.collectAsStateWithLifecycle(flags.homeTitles())
                ListRow(null, S.settings.homeTitles, first = true, modifier = Modifier.focusHighlightTarget(SettingsFocusKey.HOME_TITLES)) {
                    EzerSwitch(titles, flags::setHomeTitles, Modifier.testTag("home-titles"))
                }
            }
        }
    }
}

@Composable
private fun AccentSwatches(selected: ThemeAccent, enabled: Boolean, onPick: (ThemeAccent) -> Unit) {
    val c = EzerTheme.colors
    val dark = c.isDark
    Column(Modifier.fillMaxWidth().focusHighlightTarget(SettingsFocusKey.ACCENT_COLOR).alpha(if (enabled) 1f else 0.4f)) {
        val context = LocalContext.current
        remember(context) { WallpaperAccent.read(context) }
        androidx.compose.foundation.layout.FlowRow(
            Modifier.fillMaxWidth().padding(start = EzerTheme.rowInset, end = EzerTheme.rowInset, top = 16.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ThemeAccent.entries.filter { it != ThemeAccent.Wallpaper || WallpaperAccent.available }.forEach { a ->
                val on = a == selected
                val label = accentLabel(a)
                Box(
                    Modifier.size(36.dp)
                        .then(if (on) Modifier.border(2.dp, c.ink, CircleShape).padding(4.dp) else Modifier)
                        .clip(CircleShape).background(accentTone(a, dark).first)
                        .selectable(on, enabled = enabled, role = Role.RadioButton, onClick = { onPick(a) })
                        .semantics { contentDescription = label }
                        .testTag("accent-${a.name.lowercase()}"),
                    contentAlignment = Alignment.Center,
                ) {
                    if (on) Icon(EzerIcons.Check, null, Modifier.size(16.dp), tint = accentTone(a, dark).second)
                }
            }
        }
        val name = accentLabel(selected)
        Text(
            if (!enabled) S.settings.accentFromSkin else if (selected == ThemeAccent.Blue) "$name · ${S.settings.accentDefault}" else name,
            Modifier.padding(start = EzerTheme.rowInset, end = EzerTheme.rowInset, bottom = 14.dp),
            style = EzerType.Caption, color = c.ink3,
        )
    }
}
