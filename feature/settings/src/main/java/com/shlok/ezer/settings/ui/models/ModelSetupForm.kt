package com.shlok.ezer.settings.ui.models

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shlok.ezer.core.engine.model.KeyText
import com.shlok.ezer.settings.ProviderConfig
import com.shlok.ezer.settings.ProviderKeySites
import com.shlok.ezer.settings.ProviderPresets
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.settings
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.Hairline
import com.shlok.ezer.ui.components.InputRow
import com.shlok.ezer.ui.components.Link
import com.shlok.ezer.ui.components.SelectChip
import com.shlok.ezer.ui.components.fieldBox
import com.shlok.ezer.ui.components.nameWhenEmpty
import com.shlok.ezer.ui.components.rememberReveal
import com.shlok.ezer.ui.openInSystemBrowser
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun KindRow(f: AddForm, setKind: (ProviderConfig.Kind) -> Unit) {
    val c = EzerTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(ModelSetupCopy.KIND, Modifier.padding(end = 12.dp), style = EzerType.Body, color = c.ink)
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ProviderConfig.Kind.withApiKey.forEach { k -> SelectChip(ModelsCopy.kindLabel(k), f.kind == k, { setKind(k) }, small = true) }
        }
    }
}

@Composable
internal fun AccountIdField(f: AddForm, setAccountId: (String) -> Unit) {
    val c = EzerTheme.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset).padding(top = 10.dp, bottom = 4.dp)) {
        Text(S.settings.modelSetupAccountId, style = EzerType.Body, color = c.ink, modifier = Modifier.padding(bottom = 6.dp))
        Box(Modifier.fillMaxWidth().fieldBox().padding(horizontal = 14.dp, vertical = 12.dp)) {
            if (f.accountId.isEmpty()) {
                Text(S.settings.modelSetupAccountIdPlaceholder, style = EzerType.Body, color = c.ink3)
            }
            androidx.compose.foundation.text.BasicTextField(
                value = f.accountId,
                onValueChange = setAccountId,
                modifier = Modifier.fillMaxWidth().testTag("setup-account-id").nameWhenEmpty(f.accountId, S.settings.modelSetupAccountId),
                singleLine = true,
                textStyle = EzerType.Body.copy(color = c.ink, fontFamily = FontFamily.Monospace),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false),
            )
        }
    }
}

@Composable
internal fun ApiKeyField(f: AddForm, setApiKey: (String) -> Unit, topHairline: Boolean, keySite: Boolean = true) {
    val c = EzerTheme.colors
    val reveal = rememberReveal(saved = remember { f.apiKey.isNotEmpty() })
    val showKey = reveal.shown
    val parsedKeys = remember(f.apiKey) { com.shlok.ezer.core.engine.model.KeyPool.shared.parseKeys(f.apiKey) }
    val poolActive = parsedKeys.size > 1
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = EzerTheme.rowInset)
            .padding(bottom = 2.dp)
    ) {
        if (topHairline) Hairline(start = 0.dp)
        Row(
            Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                ModelSetupCopy.API_KEY,
                style = EzerType.Label, color = c.ink2,
                modifier = Modifier.weight(1f),
            )
            Link(if (showKey) S.design.hide else S.design.show, { reveal.toggle() })
        }
        // One line until more is written: a second key makes it grow.
        Box(
            Modifier
                .fillMaxWidth()
                .fieldBox()
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            if (f.apiKey.isEmpty()) {
                Text(
                    if (f.keyRequired) ModelSetupCopy.KEY_POOL_HINT
                    else ModelSetupCopy.KEY_OPTIONAL,
                    style = EzerType.Body, color = c.ink3, lineHeight = 20.sp,
                )
            }
            androidx.compose.foundation.text.BasicTextField(
                value = f.apiKey,
                onValueChange = { raw ->
                    val accepted = com.shlok.ezer.core.engine.model.KeyText.accept(raw)
                    setApiKey(accepted.text)
                },
                modifier = Modifier.fillMaxWidth().testTag("setup-api-key").nameWhenEmpty(f.apiKey, if (f.keyRequired) ModelSetupCopy.KEY_POOL_HINT else ModelSetupCopy.KEY_OPTIONAL),
                maxLines = 5,
                textStyle = EzerType.Body.copy(
                    color = c.ink,
                    fontFamily = if (!showKey) null else androidx.compose.ui.text.font.FontFamily.Monospace,
                ),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(c.accent),
                visualTransformation = if (showKey) androidx.compose.ui.text.input.VisualTransformation.None
                                       else androidx.compose.ui.text.input.PasswordVisualTransformation(),
            )
        }
        // Live pool feedback
        when {
            f.apiKey.isBlank() && f.keyRequired -> Text(
                S.settings.modelKeySeveral, Modifier.padding(top = 6.dp), style = EzerType.Caption, color = c.ink3,
            )
            poolActive -> Text(
                KeyPoolCopy.detectedSetup(parsedKeys.size),
                Modifier.padding(top = 6.dp).testTag("setup-key-notice"),
                style = EzerType.Caption, color = c.ok,
            )
            f.keyNotice == com.shlok.ezer.core.engine.model.KeyText.Notice.IllegalCharacters -> Text(
                ModelSetupCopy.KEY_ILLEGAL,
                Modifier.padding(top = 6.dp).testTag("setup-key-notice-illegal"),
                style = EzerType.Caption, color = c.bad,
            )
            f.keyNotice == com.shlok.ezer.core.engine.model.KeyText.Notice.InvisibleRemoved -> Text(
                ModelSetupCopy.KEY_INVISIBLE_REMOVED,
                Modifier.padding(top = 6.dp).testTag("setup-key-notice"),
                style = EzerType.Caption, color = c.ink2,
            )
            f.apiKey.isNotBlank() -> Text(
                S.settings.modelKeyOneReady,
                Modifier.padding(top = 6.dp),
                style = EzerType.Caption, color = c.ok,
            )
        }
        if (keySite) ProviderKeySites.forBaseUrl(f.baseUrl)?.let { url ->
            val context = LocalContext.current
            Link(ModelSetupCopy.KEY_WEBSITE, { openInSystemBrowser(context, url) }, Modifier.testTag("setup-key-website"))
        }
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
internal fun ApiKeyNoticeNote(notice: KeyText.Notice, tag: String = "setup-key-notice") {
    val c = EzerTheme.colors
    when (notice) {
        KeyText.Notice.None -> Unit
        KeyText.Notice.InvisibleRemoved ->
            FooterNote(ModelSetupCopy.KEY_INVISIBLE_REMOVED, Modifier.testTag(tag), color = c.ink2)
        KeyText.Notice.IllegalCharacters ->
            FooterNote(ModelSetupCopy.KEY_ILLEGAL, Modifier.testTag("$tag-illegal"), color = c.bad)
    }
}

@Composable
internal fun PresetSuggestion(f: AddForm, label: String, onUse: () -> Unit) {
    val c = EzerTheme.colors
    FooterNote(ModelSetupCopy.presetSuggestion(f), Modifier.padding(top = 2.dp).testTag("setup-preset-hint"), color = c.warn)
    Link(ModelSetupCopy.usePreset(label), onUse, Modifier.padding(start = 8.dp, bottom = 8.dp).testTag("setup-use-preset"))
}
