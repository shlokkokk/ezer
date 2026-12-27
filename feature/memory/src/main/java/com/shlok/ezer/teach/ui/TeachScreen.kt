package com.shlok.ezer.teach.ui

import com.shlok.ezer.ui.components.nameWhenEmpty
import com.shlok.ezer.ui.components.DrawnCheck
import com.shlok.ezer.ui.components.rememberAsk
import com.shlok.ezer.ui.components.Question
import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.engine.knowledge.FrontMatter
import com.shlok.ezer.core.engine.skills.PersonalSkill
import com.shlok.ezer.core.engine.teach.TeachPhase
import com.shlok.ezer.core.engine.teach.TeachSession
import com.shlok.ezer.teach.TeachNotice
import com.shlok.ezer.teach.TeachRuntime
import com.shlok.ezer.teach.TeachUi
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerCard
import com.shlok.ezer.ui.components.PageBackground
import com.shlok.ezer.ui.components.TopBar
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.memory.ui.SkillReadingView
import com.shlok.ezer.memory.ui.skillPreviewBody
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.memory
import com.shlok.ezer.strings.design

internal data class TeachSummaryView(
    val display: String,
    val description: String,
    val body: String,
    val folded: List<String>,
    val basic: Boolean,
)

@Composable
fun TeachScreen(runtime: TeachRuntime, onBack: () -> Unit, onBackToChat: () -> Unit) {
    val ui by runtime.ui.collectAsStateWithLifecycle()
    val session = ui.session
    val ask = rememberAsk()
    val discard = { ask(Question(S.memory.teachDiscardTitle, S.memory.teachDiscardBody, S.memory.teachDiscard)) { runtime.discard() } }
    PageBackground { Column(Modifier.fillMaxSize()) {
        TopBar(S.design.teachTitle, EzerIcons.Back, onBack, S.design.back)
        Notice(ui.notice)
        val draft = ui.draft
        when (session?.phase) {
            null, TeachPhase.Idle, TeachPhase.Ready -> Intro(ui.hint.orEmpty(), runtime)
            TeachPhase.Recording, TeachPhase.Paused -> Live(runtime, session.phase, session.steps.size, discard)
            TeachPhase.Interrupted -> Interrupted(runtime, discard)
            TeachPhase.Drafting -> Summarizing(failed = false, notice = ui.notice, onRetry = runtime::retry, onDiscard = discard)
            TeachPhase.Reviewing -> if (draft != null) {
                TeachSummaryPage(
                    view = summaryView(draft, ui),
                    onAccept = { runtime.accept() },
                    onRedo = {
                        ask(Question(S.memory.teachRedoTitle, S.memory.teachRedoBody, S.memory.teachRedoYes)) { teachAgain(runtime, session.goal) }
                    },
                    onDiscard = discard,
                )
            } else {
                Summarizing(failed = true, notice = ui.notice, onRetry = runtime::retry, onDiscard = discard)
            }
            TeachPhase.Saved -> if (showDone(session, ui.hint)) TeachDonePage(
                name = ui.acceptedName ?: metaValue(draft, "display") ?: session.goal,
                description = metaValue(draft, "description").orEmpty(),
                onBackToChat = onBackToChat,
                onTeachAgain = { teachAgain(runtime, "") },
            ) else Intro(ui.hint.orEmpty(), runtime)
        }
    } }
}

internal fun showDone(session: TeachSession?, hint: String?): Boolean =
    session?.phase == TeachPhase.Saved && (hint.isNullOrBlank() || hint == session.goal)

@Composable
private fun Intro(hint: String, runtime: TeachRuntime) {
    val context = LocalContext.current
    TeachIntroPage(hint) { goal ->
        val problem = runtime.start(goal)
        if (problem == null) (context as? Activity)?.moveTaskToBack(true)
    }
}

@Composable
private fun Notice(notice: TeachNotice?) {
    val text = when (notice) {
        TeachNotice.Busy -> S.memory.teachBusy
        TeachNotice.NoAccessibility -> S.memory.teachNeedA11y
        TeachNotice.NeedGoal -> S.memory.teachNeedGoal
        TeachNotice.SecretGoal -> S.memory.teachSecretGoal
        TeachNotice.DraftFailed -> S.memory.teachDraftFailed
        TeachNotice.NoSteps -> S.memory.teachNoSteps
        TeachNotice.SecretNote -> S.memory.teachSensitiveNote
        TeachNotice.NoVisibleStop -> S.memory.teachNoVisible
        TeachNotice.WatchLost -> S.memory.teachWatchLost
        null -> return
    }
    Text(text, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = EzerTheme.colors.warn, style = EzerType.Body)
}

@Composable
internal fun TeachIntroPage(initial: String, onStart: (String) -> Unit) {
    val c = EzerTheme.colors
    var goal by rememberSaveable(initial) { mutableStateOf(initial) }
    var detailed by remember { mutableStateOf(false) }
    var empty by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = EzerTheme.rowInset).testTag("teach-form"),
        ) {
            Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(EzerIcons.Hand, null, Modifier.size(34.dp), tint = c.ink)
                Spacer(Modifier.height(10.dp))
                Text(S.memory.teachIntroTitle, style = EzerType.Title, color = c.ink)
                Spacer(Modifier.height(4.dp))
                Text(S.memory.teachIntroBody, style = EzerType.Caption, color = c.ink3, textAlign = TextAlign.Center)
            }
            EzerCard {
                TeachStep(1, S.memory.teachStep1, S.memory.teachStep1Note, first = true)
                TeachStep(2, S.memory.teachStep2, S.memory.teachStep2Note)
                TeachStep(3, S.memory.teachStep3, S.memory.teachStep3Note)
            }
            Text(
                S.memory.teachGoodFor,
                Modifier.padding(start = EzerTheme.rowInset, end = EzerTheme.rowInset, top = 8.dp), style = EzerType.Caption, color = c.ink3,
            )
            Text(
                S.memory.teachGoalLabel,
                Modifier.padding(start = 16.dp, top = 20.dp, bottom = 6.dp), style = EzerType.Caption, color = c.ink3,
            )
            Box(
                Modifier.fillMaxWidth().background(if (empty) c.badSoft else c.surface, RoundedCornerShape(18.dp))
                    .padding(horizontal = EzerTheme.rowInset, vertical = 14.dp),
            ) {
                if (goal.isEmpty()) Text(S.memory.teachGoalHint, style = EzerType.Body, color = c.ink3)
                BasicTextField(
                    goal, { goal = it; empty = false },
                    Modifier.fillMaxWidth().testTag("teach-goal").nameWhenEmpty(goal, S.memory.teachGoalHint),
                    textStyle = EzerType.Body.copy(color = c.ink),
                    cursorBrush = SolidColor(c.ink),
                )
            }
            if (empty) {
                Text(S.memory.teachNeedGoal, Modifier.padding(start = 16.dp, top = 6.dp), style = EzerType.Caption, color = c.bad)
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 16.dp).clip(EzerShapes.Tile)
                    .clickable { detailed = !detailed }.padding(horizontal = 4.dp, vertical = 4.dp).testTag("teach-disclosure"),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(EzerIcons.Shield, null, Modifier.size(15.dp).padding(top = 1.dp), tint = c.ink3)
                Text(
                    if (detailed) S.memory.teachDisclosure else S.memory.teachDisclosureShort,
                    style = EzerType.Caption, color = c.ink3,
                )
            }
        }
        InkButton(
            S.memory.teachStart,
            { if (goal.isBlank()) empty = true else onStart(goal) },
            Modifier.padding(start = EzerTheme.rowInset, end = EzerTheme.rowInset, top = 8.dp, bottom = 16.dp).testTag("teach-start"),
        )
    }
}

@Composable
private fun TeachStep(n: Int, title: String, note: String, first: Boolean = false) {
    val c = EzerTheme.colors
    Row(
        Modifier.fillMaxWidth()
            .then(if (first) Modifier else Modifier.drawBehind {
                drawLine(c.hair, Offset(52.dp.toPx(), 0f), Offset(size.width, 0f), strokeWidth = 0.5.dp.toPx())
            })
            .padding(horizontal = EzerTheme.rowInset, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(22.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)).background(c.ink, CircleShape), contentAlignment = Alignment.Center) {
            Text("$n", style = EzerType.Caption, color = c.surface)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = EzerType.Body, color = c.ink)
            Text(note, style = EzerType.Caption, color = c.ink3)
        }
    }
}

@Composable
internal fun InkButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = EzerTheme.colors
    Box(
        modifier.fillMaxWidth().height(EzerSize.Button).clip(EzerShapes.Button).background(c.ink)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = EzerType.BodyStrong, color = c.surface) }
}

@Composable
private fun Live(runtime: TeachRuntime, phase: TeachPhase, steps: Int, onDiscard: () -> Unit) {
    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            if (phase == TeachPhase.Recording) S.memory.teachLearning else S.memory.teachPaused,
            style = EzerType.Title, color = EzerTheme.colors.ink,
        )
        Text(S.memory.teachNotification, style = EzerType.Body, color = EzerTheme.colors.ink2)
        Text(steps.toString(), style = EzerType.Hint, color = EzerTheme.colors.ink3)
        val context = LocalContext.current
        if (phase == TeachPhase.Recording) EzerButton(S.memory.teachPause, runtime::pause, size = ButtonSize.Medium)
        else EzerButton(S.memory.teachResume, {
            if (runtime.resume() == null) (context as? Activity)?.moveTaskToBack(true)
        }, kind = ButtonKind.Primary, size = ButtonSize.Medium)
        EzerButton(S.memory.teachEnd, runtime::end, kind = ButtonKind.Primary, size = ButtonSize.Medium)
        EzerButton(S.memory.teachDiscard, onDiscard, kind = ButtonKind.Tonal, size = ButtonSize.Medium)
    }
}

@Composable
private fun Interrupted(runtime: TeachRuntime, onDiscard: () -> Unit) {
    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val context = LocalContext.current
        Text(S.memory.teachInterrupted, style = EzerType.Body, color = EzerTheme.colors.ink)
        EzerButton(S.memory.teachResume, {
            if (runtime.resume() == null) (context as? Activity)?.moveTaskToBack(true)
        }, kind = ButtonKind.Primary, size = ButtonSize.Medium)
        EzerButton(S.memory.teachEnd, runtime::end, size = ButtonSize.Medium)
        EzerButton(S.memory.teachDiscard, onDiscard, kind = ButtonKind.Tonal, size = ButtonSize.Medium)
    }
}

@Composable
internal fun Summarizing(failed: Boolean, notice: TeachNotice?, onRetry: () -> Unit, onDiscard: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (failed) {
            Text(
                if (notice == TeachNotice.NoSteps) S.memory.teachNoStepsAgain else S.memory.teachDraftFailed,
                style = EzerType.Title, color = EzerTheme.colors.ink,
            )
            EzerButton(
                S.memory.teachRetry, onRetry,
                kind = ButtonKind.Primary, size = ButtonSize.Medium,
                modifier = Modifier.testTag("teach-retry"),
            )
        } else {
            Text(S.memory.teachSummarizing, style = EzerType.Title, color = EzerTheme.colors.ink)
            Text(S.memory.teachSummaryHead, style = EzerType.Body, color = EzerTheme.colors.ink2)
        }
        EzerButton(
            S.memory.teachDiscard, onDiscard, kind = ButtonKind.Tonal, size = ButtonSize.Medium,
            modifier = Modifier.testTag("teach-discard"),
        )
    }
}

@Composable
internal fun TeachSummaryPage(
    view: TeachSummaryView,
    onAccept: () -> Unit,
    onRedo: () -> Unit,
    onDiscard: () -> Unit,
) {
    var foldedOpen by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp).padding(top = 8.dp).testTag("teach-summary"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(S.memory.teachSummaryReady, style = EzerType.Label, color = EzerTheme.colors.ink3)
            Text(view.display, style = EzerType.Title, color = EzerTheme.colors.ink)
            if (view.description.isNotBlank()) {
                Text(view.description, style = EzerType.Caption, color = EzerTheme.colors.ink2)
            }
            Text(S.memory.teachSummaryHead, style = EzerType.Hint, color = EzerTheme.colors.ink3)
            if (view.folded.isNotEmpty()) {
                EzerCard(Modifier.clickable { foldedOpen = !foldedOpen }.testTag("teach-folded")) {
                    Text(
                        S.memory.teachFoldedN(count = view.folded.size),
                        Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        style = EzerType.Label, color = EzerTheme.colors.ink,
                    )
                    if (foldedOpen) {
                        view.folded.forEach {
                            Text(
                                "· $it",
                                Modifier.padding(start = 12.dp, end = 12.dp, bottom = 4.dp),
                                style = EzerType.Hint, color = EzerTheme.colors.ink3,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }
            if (view.basic) {
                Text(S.memory.teachBasicNote, style = EzerType.Caption, color = EzerTheme.colors.warn)
            }
            SkillReadingView(view.body)
            Spacer(Modifier.height(8.dp))
        }
        Column(
            Modifier.padding(horizontal = 20.dp).padding(top = 8.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            InkButton(S.memory.teachAccept, onAccept, Modifier.testTag("teach-accept"))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    S.memory.teachRedo,
                    Modifier.clickable(onClick = onRedo).padding(8.dp).testTag("teach-redo"),
                    style = EzerType.Label, color = EzerTheme.colors.ink3,
                )
                Text(
                    S.memory.teachDiscard,
                    Modifier.clickable(onClick = onDiscard).padding(8.dp).testTag("teach-discard"),
                    style = EzerType.Label,
                    color = EzerTheme.colors.ink3,
                )
            }
        }
    }
}

@Composable
internal fun TeachDonePage(
    name: String,
    description: String,
    onBackToChat: () -> Unit,
    onTeachAgain: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().padding(20.dp).testTag("teach-done"),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        DrawnCheck(EzerTheme.colors.ok, Modifier.size(36.dp))
        Text(S.memory.teachAcceptedTitle, style = EzerType.Label, color = EzerTheme.colors.ink3)
        Text(
            S.memory.teachAcceptedBody(skill = name),
            style = EzerType.Title, color = EzerTheme.colors.ink, textAlign = TextAlign.Center,
        )
        if (description.isNotBlank()) {
            Text(description, style = EzerType.Body, color = EzerTheme.colors.ink2, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(8.dp))
        InkButton(S.memory.teachBackChat, onBackToChat, Modifier.testTag("teach-back-chat"))
        EzerButton(
            S.memory.teachTeachAgain, onTeachAgain,
            kind = ButtonKind.Tonal, modifier = Modifier.fillMaxWidth().testTag("teach-again"),
        )
    }
}

private fun teachAgain(runtime: TeachRuntime, goal: String) {
    runtime.discard()
    runtime.prefill(goal)
}

private fun summaryView(draft: PersonalSkill, ui: TeachUi) = TeachSummaryView(
    display = metaValue(draft, "display") ?: draft.name,
    description = metaValue(draft, "description").orEmpty(),
    body = skillPreviewBody(draft.markdown),
    folded = ui.folded,
    basic = ui.basic,
)

private fun metaValue(draft: PersonalSkill?, field: String): String? =
    draft?.let { (FrontMatter.parse(it.markdown).first[field] as? String)?.takeIf { v -> v.isNotBlank() } }
