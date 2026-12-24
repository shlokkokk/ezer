package com.shlok.ezer.settings.ui.models

import com.shlok.ezer.strings.platform
import com.shlok.ezer.ui.components.named
import com.shlok.ezer.ui.components.rememberAsk
import com.shlok.ezer.ui.components.Question
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shlok.ezer.settings.Ability
import com.shlok.ezer.settings.Provider
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.InputRow
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.RadioRow
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.TileTone
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.settings

internal class MediaGroup(
    val id: String,
    val name: String,
    
    val models: List<String>,
    
    val example: String,
    
    val onDelete: (() -> Unit)? = null,
)

internal class MediaTryCopy(val idle: String, val running: String, val deleteService: String)

@Composable
internal fun MediaModelGroups(
    groups: List<MediaGroup>,
    selectedGroup: String?,
    selectedModel: String?,
    onPick: (MediaGroup, String) -> Unit,
    test: MediaTest = MediaTest.Idle,
    onTest: (() -> Unit)? = null,
    copy: MediaTryCopy? = null,
    
    idleNote: String? = null,
) {
    val ask = rememberAsk()
    groups.forEach { g ->
        GroupLabel(g.name)
        GroupCard {
            val shown = g.models + listOfNotNull(selectedModel?.takeIf { g.id == selectedGroup && it.isNotBlank() && it !in g.models })
            shown.forEachIndexed { i, m ->
                val on = g.id == selectedGroup && m == selectedModel
                val below = when {
                    !on -> null
                    test is MediaTest.Failed -> test.reason to true
                    test == MediaTest.Idle && idleNote != null -> idleNote to false
                    else -> null
                }
                RadioRow(
                    m, selected = on, first = i == 0, onClick = { onPick(g, m) },
                    below = below?.let { (text, bad) ->
                        { Text(text, fontSize = 13.sp, lineHeight = 18.sp, color = if (bad) EzerTheme.colors.bad else EzerTheme.colors.ink3) }
                    },
                    modifier = Modifier.testTag("media-model-$m"),
                ) { if (on && copy != null && onTest != null) MediaTryPill(test, copy.idle, copy.running, onTest) }
            }
            var name by rememberSaveable(g.id) { mutableStateOf("") }
            InputRow(ModelsCopy.MODEL_NAME, name, { name = it }, g.example, first = shown.isEmpty(),
                modifier = Modifier.testTag("media-manual-${g.id}")) {
                Text(
                    ModelsCopy.USE,
                    Modifier.clickable(enabled = name.isNotBlank()) { onPick(g, name.trim()); name = "" }.testTag("media-manual-use-${g.id}"),
                    color = if (name.isNotBlank()) EzerTheme.colors.accent else EzerTheme.colors.ink3, fontSize = 15.sp,
                )
            }
            g.onDelete?.let { delete ->
                if (copy != null) ListRow(EzerIcons.Trash, copy.deleteService, titleColor = EzerTheme.colors.bad, tone = TileTone.Bad, onClick = {
                    val body = if (g.id == selectedGroup) S.settings.mediaServiceDeleteBodyUsed else S.settings.mediaServiceDeleteBody
                    ask(Question(S.settings.mediaServiceDeleteTitle(service = g.name.named()), body, S.platform.confirmDelete), delete)
                })
            }
        }
    }
}

@Composable
internal fun MediaTryPill(test: MediaTest, idle: String, running: String, onTest: () -> Unit, stoppable: Boolean = false, tag: String = "media-try") {
    val c = EzerTheme.colors
    val (bg, fg) = when (test) {
        MediaTest.Ok -> c.ok.copy(alpha = 0.12f) to c.ok
        is MediaTest.Failed -> c.bad.copy(alpha = 0.12f) to c.bad
        else -> c.fill to c.ink
    }
    Row(
        Modifier.clip(RoundedCornerShape(15.dp)).background(bg)
            .clickable(enabled = stoppable || test != MediaTest.Running, onClick = onTest)
            .padding(horizontal = 12.dp, vertical = 6.dp).testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (test == MediaTest.Running) CircularProgressIndicator(Modifier.size(12.dp), color = c.ink2, strokeWidth = 1.5.dp)
        Text(
            when (test) {
                MediaTest.Idle -> idle
                MediaTest.Running -> running
                MediaTest.Ok -> S.settings.mediaTestOk
                is MediaTest.Failed -> S.settings.mediaTestFailed
            },
            fontSize = 13.5.sp, color = fg, maxLines = 1,
        )
    }
}

@Composable
internal fun MediaAddProvider(
    ability: Ability, filter: VendorFilter, providers: List<Provider>, noneConnected: Boolean, onAsk: (VendorDirectoryRequest.Ask) -> Unit,
    ownKeyPage: (com.shlok.ezer.settings.Vendor) -> Boolean = { false },
) {
    if (noneConnected) {
        FooterNote(if (ability == Ability.Image) S.settings.imageNoneConnected else S.settings.videoNoneConnected, Modifier.padding(top = 8.dp))
        UnconnectedVendors(ability, providers, onAsk, ownKeyPage)
    }
    GroupCard(Modifier.padding(top = 12.dp)) {
        ListRow(
            EzerIcons.Plus, S.settings.modelsAddProvider, subtitle = S.settings.mediaAddProviderSub(filter = filterName(filter)), first = true,
            onClick = { onAsk(VendorDirectoryRequest.Ask(ability)) }, modifier = Modifier.testTag("media-add-provider"),
        ) { RowChevron() }
    }
}
