package com.shlok.ezer.settings.ui.models

import android.net.Uri
import com.shlok.ezer.feature.settings.R
import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.i18n.tr
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import com.shlok.ezer.ui.components.EzerDialog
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shlok.ezer.core.model.ApiKeyText
import com.shlok.ezer.settings.ProviderConfig
import com.shlok.ezer.settings.ProviderKeySites
import com.shlok.ezer.settings.ProviderPresets
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.Hairline
import com.shlok.ezer.ui.components.InputRow
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.SelectChip
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.ui.openInSystemBrowser

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun KindRow(f: AddForm, setKind: (ProviderConfig.Kind) -> Unit) {
    val c = EzerTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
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
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 10.dp, bottom = 4.dp)) {
        Text(stringResource(R.string.model_setup_account_id), style = EzerType.Body, color = c.ink, modifier = Modifier.padding(bottom = 6.dp))
        Box(Modifier.fillMaxWidth().background(c.fill, EzerShapes.Button).padding(horizontal = 14.dp, vertical = 12.dp)) {
            if (f.accountId.isEmpty()) {
                Text(stringResource(R.string.model_setup_account_id_placeholder), style = EzerType.Body, color = c.ink3)
            }
            androidx.compose.foundation.text.BasicTextField(
                value = f.accountId,
                onValueChange = setAccountId,
                modifier = Modifier.fillMaxWidth().testTag("setup-account-id"),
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
    var showKey by remember { mutableStateOf(false) }
    val parsedKeys = remember(f.apiKey) { com.shlok.ezer.core.model.KeyPoolManager.shared.parseKeys(f.apiKey) }
    val poolActive = parsedKeys.size > 1
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 2.dp)
    ) {
        if (topHairline) Hairline(start = 0.dp)
        Row(
            Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                ModelSetupCopy.API_KEY,
                style = EzerType.Body, color = c.ink,
                modifier = Modifier.weight(1f),
            )
            Text(
                if (showKey) stringResource(DesignR.string.hide) else stringResource(DesignR.string.show),
                Modifier.clickable { showKey = !showKey }.padding(start = 8.dp),
                fontSize = 13.sp, color = c.ink,
            )
        }
        // Large text area for single or multi-key paste
        Box(
            Modifier
                .fillMaxWidth()
                .background(c.fill, EzerShapes.Button)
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
                    val accepted = com.shlok.ezer.core.model.ApiKeyText.accept(raw)
                    setApiKey(accepted.text)
                },
                modifier = Modifier.fillMaxWidth().testTag("setup-api-key"),
                minLines = 2,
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
            poolActive -> Text(
                KeyPoolCopy.detectedSetup(parsedKeys.size),
                Modifier.padding(top = 6.dp).testTag("setup-key-notice"),
                style = EzerType.Caption, color = c.ok,
            )
            f.keyNotice == com.shlok.ezer.core.model.ApiKeyText.Notice.IllegalCharacters -> Text(
                ModelSetupCopy.KEY_ILLEGAL,
                Modifier.padding(top = 6.dp).testTag("setup-key-notice-illegal"),
                style = EzerType.Caption, color = c.bad,
            )
            f.keyNotice == com.shlok.ezer.core.model.ApiKeyText.Notice.InvisibleRemoved -> Text(
                ModelSetupCopy.KEY_INVISIBLE_REMOVED,
                Modifier.padding(top = 6.dp).testTag("setup-key-notice"),
                style = EzerType.Caption, color = c.ink2,
            )
            f.apiKey.isNotBlank() -> Text(
                stringResource(R.string.model_key_one_ready),
                Modifier.padding(top = 6.dp),
                style = EzerType.Caption, color = c.ok,
            )
        }
        if (keySite) ProviderKeySites.forBaseUrl(f.baseUrl)?.let { url ->
            val context = LocalContext.current
            Text(
                ModelSetupCopy.KEY_WEBSITE,
                Modifier.padding(top = 6.dp).clickable { openInSystemBrowser(context, url) }.testTag("setup-key-website"),
                style = EzerType.Caption, color = c.ink,
            )
        }
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
internal fun ApiKeyNoticeNote(notice: ApiKeyText.Notice, tag: String = "setup-key-notice") {
    val c = EzerTheme.colors
    when (notice) {
        ApiKeyText.Notice.None -> Unit
        ApiKeyText.Notice.InvisibleRemoved ->
            FooterNote(ModelSetupCopy.KEY_INVISIBLE_REMOVED, Modifier.testTag(tag), color = c.ink2)
        ApiKeyText.Notice.IllegalCharacters ->
            FooterNote(ModelSetupCopy.KEY_ILLEGAL, Modifier.testTag("$tag-illegal"), color = c.bad)
    }
}

@Composable
internal fun PresetSuggestion(f: AddForm, label: String, onUse: () -> Unit) {
    val c = EzerTheme.colors
    FooterNote(ModelSetupCopy.presetSuggestion(f), Modifier.padding(top = 2.dp).testTag("setup-preset-hint"), color = c.warn)
    Text(
        ModelSetupCopy.usePreset(label),
        Modifier.padding(start = 16.dp, bottom = 12.dp).clickable(onClick = onUse).testTag("setup-use-preset").padding(vertical = 4.dp),
        style = EzerType.Label, color = c.ink,
    )
}
