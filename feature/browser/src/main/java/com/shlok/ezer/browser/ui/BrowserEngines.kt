package com.shlok.ezer.browser.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.shlok.ezer.browser.CustomSearchEngine
import com.shlok.ezer.browser.SearchEngine
import com.shlok.ezer.browser.SearchEngineSpec
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.browser
import com.shlok.ezer.strings.design
import com.shlok.ezer.ui.components.BrandTile
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EzerTextField
import com.shlok.ezer.ui.components.Question
import com.shlok.ezer.ui.components.named
import com.shlok.ezer.ui.components.rememberAsk
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

/** Who answers a search, as a button in the search box. A tap opens the others in place, a choice closes them again. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EngineSwitch(
    engine: SearchEngineSpec, custom: List<CustomSearchEngine>, open: Boolean, onOpen: (Boolean) -> Unit,
    onPick: (SearchEngineSpec) -> Unit, onAdd: () -> Unit, onRemove: (CustomSearchEngine) -> Unit, end: @Composable () -> Unit = {},
) {
    val c = EzerTheme.colors
    val reduce = EzerTheme.reduceMotion
    val turn by animateFloatAsState(if (open) 270f else 90f, EzerMotion.standard(reduce), label = "engine-turn")
    val ask = rememberAsk()
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Box(Modifier.weight(1f)) { Row(
            Modifier.clip(EzerShapes.Pill).background(c.surface).border(1.dp, c.edge, EzerShapes.Pill)
                .clickable(role = Role.Button, onClickLabel = S.browser.engineChoose) { onOpen(!open) }.testTag("browser-engine")
                .heightIn(min = 48.dp).padding(start = 10.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BrandTile(engine.id, engine.displayName)
            Text(S.browser.engineNote(engine = engine.displayName), Modifier.weight(1f, fill = false).padding(vertical = 6.dp), style = EzerType.BodyStrong, color = c.ink)
            Icon(EzerIcons.Chevron, null, Modifier.size(18.dp).graphicsLayer { rotationZ = turn }, tint = c.ink2)
          } }
          end()
        }
        AnimatedVisibility(
            open,
            enter = expandVertically(EzerMotion.expressive(reduce)) + fadeIn(EzerMotion.quick(reduce)),
            exit = shrinkVertically(EzerMotion.standard(reduce)) + fadeOut(EzerMotion.quick(reduce)),
        ) {
            FlowRow(
                Modifier.fillMaxWidth().padding(top = 10.dp).testTag("browser-engine-picker"),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (e in SearchEngine.entries + custom) {
                    EngineChoice(e, chosen = e.id == engine.id, onPick = { onPick(e) }, onRemove = (e as? CustomSearchEngine)?.let { own ->
                        { ask(Question(S.browser.engineRemoveTitle(engine = own.displayName.named()), S.browser.engineRemoveBody, S.browser.engineRemove)) { onRemove(own) } }
                    })
                }
                Row(
                    Modifier.clip(EzerShapes.Pill).background(c.surface).border(1.dp, c.edge, EzerShapes.Pill).clickable(role = Role.Button, onClick = onAdd).testTag("browser-engine-add")
                        .heightIn(min = 48.dp).padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(EzerIcons.Plus, null, Modifier.size(18.dp), tint = c.ink2)
                    Text(S.browser.engineCustomAdd, Modifier.padding(vertical = 6.dp), style = EzerType.Body, color = c.ink)
                }
            }
        }
    }
}

@Composable
private fun EngineChoice(engine: SearchEngineSpec, chosen: Boolean, onPick: () -> Unit, onRemove: (() -> Unit)?) {
    val c = EzerTheme.colors
    val edge by animateColorAsState(if (chosen) c.ink else c.edge, EzerMotion.switch(EzerTheme.reduceMotion), label = "engine-edge")
    Row(
        Modifier.clip(EzerShapes.Pill).background(c.surface).border(if (chosen) 2.dp else 1.dp, edge, EzerShapes.Pill).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f, fill = false).selectable(chosen, role = Role.RadioButton, onClick = onPick).heightIn(min = 48.dp)
                .padding(start = 10.dp, end = if (onRemove == null) 16.dp else 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BrandTile(engine.id, engine.displayName)
            Text(engine.displayName, Modifier.padding(vertical = 6.dp), style = if (chosen) EzerType.BodyStrong else EzerType.Body, color = c.ink)
        }
        if (onRemove != null) {
            val remove = S.browser.engineCustomRemove(engine = engine.displayName)
            Box(
                Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = remove, onClick = onRemove).testTag("browser-engine-remove"),
                contentAlignment = Alignment.Center,
            ) { Icon(EzerIcons.Close, remove, Modifier.size(16.dp), tint = c.ink2) }
        }
    }
}

@Composable
internal fun CustomEngineDialog(onSave: (CustomSearchEngine) -> Unit, onDismiss: () -> Unit) {
    val c = EzerTheme.colors
    var name by rememberSaveable { mutableStateOf("") }
    var url by rememberSaveable { mutableStateOf("") }
    var invalid by rememberSaveable { mutableStateOf(false) }
    EzerDialog(
        onDismissRequest = onDismiss,
        title = { Text(S.browser.engineCustomAdd) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                EzerTextField(
                    name, { name = it; invalid = false }, Modifier.fillMaxWidth().testTag("browser-engine-name"),
                    singleLine = true, placeholder = { Text(S.browser.engineCustomName) },
                )
                EzerTextField(
                    url, { url = it; invalid = false }, Modifier.fillMaxWidth().testTag("browser-engine-url"),
                    singleLine = true, placeholder = { Text(S.browser.engineCustomUrl) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                )
                Text(S.browser.engineCustomHint, style = EzerType.Hint, color = c.ink3)
                if (invalid) Text(S.browser.engineCustomInvalid, style = EzerType.Hint, color = c.warn)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val engine = CustomSearchEngine.create(name, url)
                    if (engine == null) invalid = true else onSave(engine)
                },
                modifier = Modifier.testTag("browser-engine-save"),
            ) { Text(S.design.add) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(S.design.cancel) } },
    )
}
