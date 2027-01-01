package com.shlok.ezer.settings.ui.models

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.shlok.ezer.settings.ModelOption
import com.shlok.ezer.settings.ModelOptions
import com.shlok.ezer.settings.Provider
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.settings
import com.shlok.ezer.ui.components.ModelIdStyle
import com.shlok.ezer.ui.components.RadioMark
import com.shlok.ezer.ui.components.Spinner
import com.shlok.ezer.ui.components.topHairline
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

/** The models that can do the job first, the newest of them on top. The rest is folded away, except for the one in use. */
internal object ModelsInOrder {
    fun of(p: Provider, options: List<ModelOption>, forVision: Boolean, split: Boolean, inUse: (String) -> Boolean): Pair<List<ModelOption>, List<ModelOption>> {
        if (!split) return options to emptyList()
        val byId = options.associateBy { it.id }
        val ordered = (ModelOptions.candidates(options, ModelOptions.familyOf(p.baseUrl)).mapNotNull(byId::get) + options).distinctBy { it.id }
        val (good, rest) = ordered.partition { inUse(it.id) || !ModelOptions.looksNonChat(it) && if (forVision) it.seesForSure else it.canBeMain && it.toolCallsKnown }
        return if (good.none { !inUse(it.id) }) options to emptyList() else good.sortedBy { !inUse(it.id) } to rest
    }

    private val ModelOption.seesForSure get() = capabilities.vision && (visionKnown || visionByUser != null)
}

/**
 * One model to choose. A tap tests it first, which takes a while: the row then turns blue and its circle runs, and all others stay as they
 * are and can be tapped. When it cannot be used, the reason stands right here.
 */
@Composable
internal fun ModelPickRow(option: ModelOption, selected: Boolean, first: Boolean, forVision: Boolean, tried: ListState?, onClick: () -> Unit) {
    val c = EzerTheme.colors
    val still = EzerTheme.reduceMotion
    val running = tried == ListState.Running
    val failed = (tried as? ListState.Failed)?.message
    val back by animateColorAsState(if (running) c.accentSoft else Color.Transparent, EzerMotion.standard(still), label = "tried")
    Row(
        Modifier.fillMaxWidth().topHairline(first, 50.dp, c.hair).background(back)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = EzerTheme.dims.rowMin).padding(horizontal = EzerTheme.rowInset),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (running) Spinner(Modifier.size(22.dp), spinning = !still, track = c.accent.copy(alpha = 0.25f), head = c.accent) else RadioMark(selected)
        }
        Column(Modifier.weight(1f).padding(vertical = 11.dp)) {
            Text(option.id, style = ModelIdStyle, color = c.ink)
            Text(ModelSetupCopy.tags(option, forVision).joinToString(" · ") { it.first }, Modifier.padding(top = 3.dp), style = EzerType.Caption, color = c.ink3)
            // Kept while it folds away.
            var said by remember { mutableStateOf("") }
            val now = if (running) S.settings.modelPickTesting else failed
            if (now != null) said = now
            AnimatedVisibility(
                now != null, enter = expandVertically(EzerMotion.standard(still)) + fadeIn(EzerMotion.standard(still)),
                exit = shrinkVertically(EzerMotion.standard(still)) + fadeOut(EzerMotion.standard(still)),
            ) {
                Text(
                    said, Modifier.padding(top = 6.dp).testTag("model-tried").semantics { liveRegion = LiveRegionMode.Polite },
                    style = EzerType.Caption, color = if (running) c.accent else c.bad,
                )
            }
        }
    }
}
