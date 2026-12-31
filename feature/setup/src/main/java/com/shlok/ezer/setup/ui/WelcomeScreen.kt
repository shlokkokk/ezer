package com.shlok.ezer.setup.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.shlok.ezer.contracts.Onboarding
import com.shlok.ezer.contracts.OnboardingStep
import com.shlok.ezer.core.engine.prompt.PersonaPrompt
import com.shlok.ezer.settings.PersonaStore
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.setup
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.InputRow
import com.shlok.ezer.ui.components.PageBackground
import com.shlok.ezer.ui.components.ProgressDots
import com.shlok.ezer.ui.components.rememberEzerLogoPainter
import com.shlok.ezer.ui.components.softEnd
import com.shlok.ezer.ui.theme.EzerRadius
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

/** The first page: what can be asked, shown the way it is asked, and what is still to do before the first chat. */
@Composable
fun WelcomeScreen(personas: PersonaStore? = (LocalContext.current.applicationContext as? PersonaStore.Owner)?.personas, onStart: () -> Unit) {
    val c = EzerTheme.colors
    val scroll = rememberScrollState()
    PageBackground {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars).windowInsetsPadding(WindowInsets.navigationBars)) {
            BoxWithConstraints(Modifier.weight(1f)) {
                val view = constraints.maxHeight
                // Where room is short the steps are only named: each of them explains itself on its own page.
                val roomy = maxHeight >= (if (personas == null) 640.dp else 740.dp)
                val least = STAGE_MIN + STAGE_TEXT * (LocalDensity.current.fontScale - 1f).coerceAtLeast(0f)
                StageBetween(
                    view, least, STAGE_MAX, Modifier.softEnd(scroll).verticalScroll(scroll),
                    head = {
                        Column(Modifier.padding(horizontal = 24.dp).padding(top = 24.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                Image(rememberEzerLogoPainter(), null, Modifier.size(48.dp).clip(RoundedCornerShape(EzerRadius.Tile)), contentScale = ContentScale.Crop)
                                Text(S.setup.welcomeTitle, Modifier.weight(1f), style = EzerType.LargeTitle, color = c.ink)
                            }
                            Text(S.setup.welcomeLead, Modifier.padding(top = 12.dp), style = EzerType.Value, color = c.ink2)
                            personas?.let { AssistantName(it) }
                        }
                    },
                    stage = { WelcomeStage() },
                    foot = {
                        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(S.setup.welcomeNext, style = EzerType.BodyStrong, color = c.ink)
                            Step(1, S.setup.welcomeStepModel, S.setup.welcomeStepModelBody.takeIf { roomy })
                            Step(2, S.setup.welcomeStepPhone, S.setup.welcomeStepPhoneBody.takeIf { roomy })
                        }
                    },
                )
            }
            Column(Modifier.fillMaxWidth().padding(start = EzerTheme.rowInset, end = EzerTheme.rowInset, top = 8.dp, bottom = 12.dp)) {
                ProgressDots(Onboarding.DOTS, Onboarding.dot(OnboardingStep.Welcome), Modifier.padding(bottom = 14.dp))
                EzerButton(S.setup.welcomeStart, onStart, Modifier.fillMaxWidth().testTag("welcome-start"))
            }
        }
    }
}

/** The title above greets with the name while it is typed. A name that cannot be used is not taken. */
@Composable
private fun AssistantName(store: PersonaStore) {
    var name by rememberSaveable { mutableStateOf(store.assistant.value.takeIf { it != PersonaPrompt.DEFAULT_NICKNAME }.orEmpty()) }
    val fine = PersonaPrompt.nicknameAccepted(name)
    var writing by remember { mutableStateOf(false) }
    GroupCard(
        Modifier.padding(top = 16.dp).onFocusChanged { writing = it.hasFocus }, note = if (fine) S.setup.welcomeNameNote.takeIf { writing } else S.setup.welcomeNameWrong(most = PersonaPrompt.MAX_NICKNAME),
        noteColor = if (fine) Color.Unspecified else EzerTheme.colors.bad,
    ) {
        InputRow(
            S.setup.welcomeName, name, { name = it.replace('\n', ' '); if (PersonaPrompt.nicknameAccepted(name)) store.call(name) },
            placeholder = PersonaPrompt.DEFAULT_NICKNAME, first = true, modifier = Modifier.testTag("welcome-name"),
        )
    }
}

private val STAGE_MIN = 276.dp
/** What the stage needs more when the text is twice as large. */
private val STAGE_TEXT = 110.dp
private val STAGE_MAX = 480.dp

/** [stage] takes what [head] and [foot] leave of the [view], within its limits. What does not fit is scrolled to. */
@Composable
private fun StageBetween(
    view: Int, least: Dp, most: Dp, modifier: Modifier, head: @Composable () -> Unit, stage: @Composable () -> Unit, foot: @Composable () -> Unit,
) = Layout({ Box { head() }; Box { stage() }; Box { foot() } }, modifier) { parts, limits ->
    val gap = 20.dp.roundToPx()
    val loose = limits.copy(minHeight = 0)
    val top = parts[0].measure(loose)
    val bottom = parts[2].measure(loose)
    val room = (view - top.height - bottom.height - 2 * gap).coerceIn(least.roundToPx(), maxOf(least, most).roundToPx())
    val middle = parts[1].measure(loose.copy(minHeight = room, maxHeight = room))
    val used = top.height + room + bottom.height + 2 * gap
    // On a tall screen the rest is shared, so that nothing hangs at the top.
    val spare = (view - used).coerceAtLeast(0) / 3
    layout(limits.maxWidth, maxOf(view, used)) {
        top.placeRelative(0, spare / 2)
        middle.placeRelative(0, spare / 2 + top.height + gap + spare / 2)
        bottom.placeRelative(0, spare + top.height + room + 2 * gap + spare / 2)
    }
}

@Composable
private fun Step(number: Int, title: String, body: String?) {
    val c = EzerTheme.colors
    Row(Modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.defaultMinSize(24.dp, 24.dp).background(c.accentSoft, CircleShape).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
            Text("$number", style = EzerType.Label, color = c.accent)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = EzerType.Body, color = c.ink)
            if (body != null) Text(body, style = EzerType.Caption, color = c.ink3)
        }
    }
}
