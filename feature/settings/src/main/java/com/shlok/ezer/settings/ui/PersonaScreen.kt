package com.shlok.ezer.settings.ui

import com.shlok.ezer.ui.components.fieldBox
import com.shlok.ezer.ui.components.nameWhenEmpty
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.shlok.ezer.ui.components.SegmentedControl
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
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.engine.prompt.PersonaPrompt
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
import com.shlok.ezer.ui.components.showNotice
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.settings.ui.models.pick
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.settings

@Composable
fun PersonaScreen(store: PersonaStore, onBack: () -> Unit) {
    val c = EzerTheme.colors
    val active = remember { store.personas.value.firstOrNull { it.id == store.activeId.value } }
    val context = LocalContext.current
    val myStyle = S.settings.personaMyStyle
    val saveFailed = S.settings.personaSaveFailed

    var style by remember { mutableStateOf(active?.style ?: PersonaStyle.DEFAULT) }
    var prompt by remember { mutableStateOf(active?.prompt.orEmpty()) }
    var nickname by remember { mutableStateOf(store.assistant.value.takeIf { it != PersonaPrompt.DEFAULT_NICKNAME }.orEmpty()) }

    val tooLong = prompt.length > PersonaPrompt.MAX_PROMPT_CHARS
    val nicknameOk = PersonaPrompt.nicknameAccepted(nickname)
    fun persist() {
        val cur = store.personas.value.firstOrNull { it.id == store.activeId.value }
        val p = if (tooLong) cur?.prompt.orEmpty() else prompt.trim()
        if (nicknameOk && store.call(nickname).isFailure) return context.showNotice(saveFailed)
        if (cur != null && cur.style == style && cur.prompt == p) return
        if (cur == null && style == PersonaStyle.DEFAULT && p.isEmpty()) return
        if (store.editActive(myStyle) { it.copy(style = style, prompt = p) }.isFailure) context.showNotice(saveFailed)
    }
    val latestPersist by rememberUpdatedState(::persist)
    LifecycleResumeEffect(Unit) { onPauseOrDispose { latestPersist() } }

    PageScaffold(S.design.personaTitle, onBack) {
        GroupCard(
            note = if (nicknameOk) S.settings.personaNicknameAbout
            else if (PersonaPrompt.imitates(nickname)) S.settings.personaNicknameTaken
            else S.settings.personaNicknameInvalid(most = PersonaPrompt.MAX_NICKNAME),
            noteColor = if (nicknameOk) Color.Unspecified else c.bad,
        ) {
            InputRow(
                S.settings.personaNickname, nickname, { nickname = it.replace('\n', ' ') },
                placeholder = PersonaPrompt.DEFAULT_NICKNAME, first = true, modifier = Modifier.testTag("persona-nickname"),
            )
        }

        GroupLabel(S.settings.personaStyleBase)
        GroupCard {
            PersonaStyle.Base.entries.forEachIndexed { i, base ->
                RadioRow(
                    title = baseLabel(base), selected = style.base == base,
                    onClick = { style = style.copy(base = base); persist() },
                    note = baseAbout(base), first = i == 0,
                )
            }
        }

        GroupCard {
            levelOptions(style).forEachIndexed { i, o ->
                ListRow(null, o.title(), first = i == 0)
                SegmentedControl(
                    o.choices.map { it() }, selected = o.selected,
                    onSelect = { style = o.pick(style, it); persist() },
                    modifier = Modifier.padding(start = EzerTheme.rowInset, end = EzerTheme.rowInset, bottom = 12.dp).testTag("persona-opt-${o.tag}"),
                )
            }
        }

        GroupLabel(S.settings.personaPrompt)
        val nearLimit = prompt.length > PersonaPrompt.MAX_PROMPT_CHARS * 9 / 10
        val promptNote = listOfNotNull(
            if (tooLong) S.settings.personaPromptTooLong(most = PersonaPrompt.MAX_PROMPT_CHARS)
            else if (nearLimit) S.settings.personaCounter(length = prompt.length) else null,
            S.settings.personaAppliesNote,
        ).joinToString("\n")
        GroupCard(note = promptNote, noteColor = if (tooLong) c.bad else Color.Unspecified) {
            Box(Modifier.padding(horizontal = EzerTheme.rowInset, vertical = 8.dp).fillMaxWidth().fieldBox().heightIn(min = 132.dp).padding(horizontal = 12.dp, vertical = 12.dp)) {
                if (prompt.isEmpty()) Text(S.settings.personaPromptHint, style = EzerType.Body, color = c.ink3)
                BasicTextField(
                    prompt, { prompt = it },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 104.dp).keepsKeyboard().testTag("persona-prompt").nameWhenEmpty(prompt, S.settings.personaPromptHint),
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
        active == null || active.changesNothing -> S.settings.personaDefault
        active.style.base != PersonaStyle.Base.Default -> baseLabel(active.style.base)
        else -> S.settings.personaAdjusted
    }
}

private class StyleOption(
    val tag: String,
    val title: () -> String,
    val about: (() -> String)?,
    val choices: List<() -> String>,
    val selected: Int,
    val pick: (PersonaStyle, Int) -> PersonaStyle,
)

private fun levelOptions(style: PersonaStyle): List<StyleOption> {
    val levels = PersonaStyle.Level.entries
    val scale = listOf(S.settings::personaLevelLess, S.settings::personaLevelDefault, S.settings::personaLevelMore)
    fun level(
        tag: String, title: () -> String, about: (() -> String)?, value: PersonaStyle.Level, labels: List<() -> String> = scale,
        set: (PersonaStyle, PersonaStyle.Level) -> PersonaStyle,
    ) = StyleOption(tag, title, about, labels, levels.indexOf(value)) { s, i -> set(s, levels[i]) }
    return listOf(
        level("emoji", S.settings::personaOptEmoji, null, style.emoji) { s, v -> s.copy(emoji = v) },
        level(
            "length", S.settings::personaOptLength, S.settings::personaOptLengthAbout, style.length,
            listOf(S.settings::personaLengthLess, S.settings::personaLevelDefault, S.settings::personaLengthMore),
        ) { s, v -> s.copy(length = v) },
        level(
            "progress", S.settings::personaOptProgress, S.settings::personaOptProgressAbout, style.progress,
            listOf(S.settings::personaProgressLess, S.settings::personaLevelDefault, S.settings::personaProgressMore),
        ) { s, v -> s.copy(progress = v) },
    )
}

private fun baseLabel(base: PersonaStyle.Base): String = when (base) {
    PersonaStyle.Base.Default -> S.settings.personaLevelDefault
    PersonaStyle.Base.Crisp -> S.settings.personaBaseCrisp
    PersonaStyle.Base.Warm -> S.settings.personaBaseWarm
    PersonaStyle.Base.Playful -> S.settings.personaBasePlayful
}

private fun baseAbout(base: PersonaStyle.Base): String = when (base) {
    PersonaStyle.Base.Default -> S.settings.personaDefaultSub
    PersonaStyle.Base.Crisp -> S.settings.personaBaseCrispSub
    PersonaStyle.Base.Warm -> S.settings.personaBaseWarmSub
    PersonaStyle.Base.Playful -> S.settings.personaBasePlayfulSub
}
