package com.shlok.ezer.settings.ui

import com.shlok.ezer.design.R as DesignR
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.shlok.ezer.ui.components.SegmentedControl
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.shlok.ezer.feature.settings.R
import com.shlok.ezer.core.prompt.PersonaPrompt
import com.shlok.ezer.core.prompt.PersonaStyle
import com.shlok.ezer.settings.PersonaStore
import com.shlok.ezer.settings.changesNothing
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.InputRow
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.RadioRow
import com.shlok.ezer.ui.components.keepsKeyboard
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.settings.ui.models.pick

@Composable
fun PersonaScreen(store: PersonaStore, onBack: () -> Unit) {
    val c = EzerTheme.colors
    val active = remember { store.personas.value.firstOrNull { it.id == store.activeId.value } }
    val context = LocalContext.current
    val myStyle = stringResource(R.string.persona_my_style)
    val saveFailed = stringResource(R.string.persona_save_failed)

    var style by remember { mutableStateOf(active?.style ?: PersonaStyle.DEFAULT) }
    var prompt by remember { mutableStateOf(active?.prompt.orEmpty()) }
    var nickname by remember { mutableStateOf(active?.nickname.orEmpty()) }

    val tooLong = prompt.length > PersonaPrompt.MAX_PROMPT_CHARS
    val nicknameOk = PersonaPrompt.nicknameAccepted(nickname)
    fun persist() {
        val cur = store.personas.value.firstOrNull { it.id == store.activeId.value }
        val p = if (tooLong) cur?.prompt.orEmpty() else prompt.trim()
        val n = if (nicknameOk) nickname.trim() else cur?.nickname.orEmpty()
        if (cur != null && cur.style == style && cur.prompt == p && cur.nickname == n) return
        if (cur == null && style == PersonaStyle.DEFAULT && p.isEmpty() && n.isEmpty()) return
        if (store.editActive(myStyle) { it.copy(style = style, prompt = p, nickname = n) }.isFailure) {
            Toast.makeText(context, saveFailed, Toast.LENGTH_SHORT).show()
        }
    }
    val latestPersist by rememberUpdatedState(::persist)
    LifecycleResumeEffect(Unit) { onPauseOrDispose { latestPersist() } }

    PageScaffold(stringResource(DesignR.string.persona_title), onBack) {
        GroupCard(
            note = if (nicknameOk) stringResource(R.string.persona_nickname_about)
            else stringResource(R.string.persona_nickname_invalid, PersonaPrompt.MAX_NICKNAME),
            noteColor = if (nicknameOk) Color.Unspecified else c.bad,
        ) {
            InputRow(
                stringResource(R.string.persona_nickname), nickname, { nickname = it.replace('\n', ' ') },
                placeholder = PersonaPrompt.DEFAULT_NICKNAME, first = true, modifier = Modifier.testTag("persona-nickname"),
            )
        }

        GroupLabel(stringResource(R.string.persona_style_base))
        GroupCard {
            PersonaStyle.Base.entries.forEachIndexed { i, base ->
                RadioRow(
                    title = stringResource(baseLabel(base)), selected = style.base == base,
                    onClick = { style = style.copy(base = base); persist() },
                    note = stringResource(baseAbout(base)), first = i == 0,
                )
            }
        }

        GroupCard {
            levelOptions(style).forEachIndexed { i, o ->
                ListRow(null, stringResource(o.title), first = i == 0)
                SegmentedControl(
                    o.choices.map { stringResource(it) }, selected = o.selected,
                    onSelect = { style = o.pick(style, it); persist() },
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp).testTag("persona-opt-${o.tag}"),
                )
            }
        }

        GroupLabel(stringResource(R.string.persona_prompt))
        val nearLimit = prompt.length > PersonaPrompt.MAX_PROMPT_CHARS * 9 / 10
        val promptNote = listOfNotNull(
            if (tooLong) stringResource(R.string.persona_prompt_too_long, PersonaPrompt.MAX_PROMPT_CHARS)
            else if (nearLimit) stringResource(R.string.persona_counter, prompt.length) else null,
            stringResource(R.string.persona_applies_note),
        ).joinToString("\n")
        GroupCard(note = promptNote, noteColor = if (tooLong) c.bad else Color.Unspecified) {
            Box(Modifier.fillMaxWidth().heightIn(min = 132.dp).padding(horizontal = 16.dp, vertical = 14.dp)) {
                if (prompt.isEmpty()) Text(stringResource(R.string.persona_prompt_hint), style = EzerType.Body, color = c.ink3)
                BasicTextField(
                    prompt, { prompt = it },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 104.dp).keepsKeyboard().testTag("persona-prompt"),
                    textStyle = EzerType.Body.copy(color = c.ink, textDirection = TextDirection.Content),
                    cursorBrush = SolidColor(c.accent),
                )
            }
        }
    }
}

@Composable
internal fun personaSummaryValue(store: PersonaStore): String {
    val personas by store.personas.collectAsStateWithLifecycle()
    val activeId by store.activeId.collectAsStateWithLifecycle()
    val active = personas.firstOrNull { it.id == activeId }
    return when {
        active == null || active.changesNothing -> stringResource(R.string.persona_default)
        active.style.base != PersonaStyle.Base.Default -> stringResource(baseLabel(active.style.base))
        else -> stringResource(R.string.persona_adjusted)
    }
}

private class StyleOption(
    val tag: String,
    val title: Int,
    val about: Int?,
    val choices: List<Int>,
    val selected: Int,
    val pick: (PersonaStyle, Int) -> PersonaStyle,
)

private fun levelOptions(style: PersonaStyle): List<StyleOption> {
    val levels = PersonaStyle.Level.entries
    val scale = listOf(R.string.persona_level_less, R.string.persona_level_default, R.string.persona_level_more)
    fun level(
        tag: String, title: Int, about: Int?, value: PersonaStyle.Level, labels: List<Int> = scale,
        set: (PersonaStyle, PersonaStyle.Level) -> PersonaStyle,
    ) = StyleOption(tag, title, about, labels, levels.indexOf(value)) { s, i -> set(s, levels[i]) }
    return listOf(
        level("emoji", R.string.persona_opt_emoji, null, style.emoji) { s, v -> s.copy(emoji = v) },
        level(
            "length", R.string.persona_opt_length, R.string.persona_opt_length_about, style.length,
            listOf(R.string.persona_length_less, R.string.persona_level_default, R.string.persona_length_more),
        ) { s, v -> s.copy(length = v) },
        level(
            "progress", R.string.persona_opt_progress, R.string.persona_opt_progress_about, style.progress,
            listOf(R.string.persona_progress_less, R.string.persona_level_default, R.string.persona_progress_more),
        ) { s, v -> s.copy(progress = v) },
    )
}

private fun baseLabel(base: PersonaStyle.Base): Int = when (base) {
    PersonaStyle.Base.Default -> R.string.persona_level_default
    PersonaStyle.Base.Crisp -> R.string.persona_base_crisp
    PersonaStyle.Base.Warm -> R.string.persona_base_warm
    PersonaStyle.Base.Playful -> R.string.persona_base_playful
}

private fun baseAbout(base: PersonaStyle.Base): Int = when (base) {
    PersonaStyle.Base.Default -> R.string.persona_default_sub
    PersonaStyle.Base.Crisp -> R.string.persona_base_crisp_sub
    PersonaStyle.Base.Warm -> R.string.persona_base_warm_sub
    PersonaStyle.Base.Playful -> R.string.persona_base_playful_sub
}
