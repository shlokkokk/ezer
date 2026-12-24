package com.shlok.ezer.settings.ui

import com.shlok.ezer.contracts.SettingsFocusKey
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.shlok.ezer.i18n.uiLocale
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.RowValue
import java.util.Locale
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
import com.shlok.ezer.i18n.AppLanguage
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
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.RadioRow
import com.shlok.ezer.ui.components.focusHighlightTarget
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.settings

@Composable
fun LanguageScreen(language: AppLanguage, onLanguage: (AppLanguage) -> Unit, onBack: () -> Unit) {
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
    if (languageOpen) {
        BackHandler { languageOpen = false }
        return LanguagePickScreen(language, onLanguage, onBack = { languageOpen = false })
    }
    PageScaffold(S.settings.appearanceTitle, onBack) {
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
        GroupLabel(S.settings.languageTitle)
        GroupCard {
            ListRow(
                null, S.settings.languageTitle, first = true, onClick = { languageOpen = true },
                modifier = Modifier.focusHighlightTarget(SettingsFocusKey.APP_LANGUAGE).testTag("language-row"),
            ) {
                RowValue(languageLabel(language))
                RowChevron()
            }
        }
    }
}

@Composable
private fun AccentSwatches(selected: ThemeAccent, enabled: Boolean, onPick: (ThemeAccent) -> Unit) {
    val c = EzerTheme.colors
    val dark = c.isDark
    Column(Modifier.fillMaxWidth().focusHighlightTarget(SettingsFocusKey.ACCENT_COLOR).alpha(if (enabled) 1f else 0.4f)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ThemeAccent.entries.forEach { a ->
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
                    if (on) Icon(EzerIcons.Check, null, Modifier.size(16.dp), tint = Color.White)
                }
            }
        }
        val name = accentLabel(selected)
        Text(
            if (selected == ThemeAccent.Blue) "$name · ${S.settings.accentDefault}" else name,
            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
            style = EzerType.Caption, color = c.ink3,
        )
    }
}

@Composable
private fun LanguagePickScreen(language: AppLanguage, onLanguage: (AppLanguage) -> Unit, onBack: () -> Unit) {
    val ui = uiLocale()
    PageScaffold(S.settings.languageTitle, onBack) {
        GroupCard {
            Column(Modifier.fillMaxWidth().focusHighlightTarget(SettingsFocusKey.APP_LANGUAGE)) {
                AppLanguage.entries.filter { it.hasUiPack }.forEachIndexed { i, l ->
                    RadioRow(
                        languageLabel(l), selected = l == language, first = i == 0,
                        subtitle = languageHint(l, ui),
                        onClick = { if (l != language) onLanguage(l) },
                    )
                }
            }
        }
    }
}

internal fun languageHint(l: AppLanguage, ui: Locale): String? {
    val tag = l.tag ?: return null
    val loc = Locale.forLanguageTag(tag)
    if (loc.language == ui.language) return null
    return loc.getDisplayName(ui).replaceFirstChar { it.titlecase(ui) }
}

@Composable
fun languageLabel(l: AppLanguage): String = (when (l) {
        AppLanguage.System -> S.settings.languageSystem
        AppLanguage.Uyghur -> S.settings.languageUyghur
        AppLanguage.UyghurLatin -> S.settings.languageUyghurLatin
        AppLanguage.Arabic -> S.settings.languageArabic
        AppLanguage.Persian -> S.settings.languagePersian
        AppLanguage.English -> S.settings.languageEnglish
        AppLanguage.Japanese -> S.settings.languageJapanese
        AppLanguage.Korean -> S.settings.languageKorean
        AppLanguage.Spanish -> S.settings.languageSpanish
        AppLanguage.Portuguese -> S.settings.languagePortuguese
        AppLanguage.Russian -> S.settings.languageRussian
        AppLanguage.Indonesian -> S.settings.languageIndonesian
        AppLanguage.Turkish -> S.settings.languageTurkish
        AppLanguage.Vietnamese -> S.settings.languageVietnamese
    })

