package com.shlok.ezer.setup.ui

import com.shlok.ezer.ui.components.softEnd
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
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
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerRadius
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.delay

/** The first page: what can be asked, shown the way it is asked, and what is still to do before the first chat. */
@Composable
fun WelcomeScreen(onStart: () -> Unit) {
    val c = EzerTheme.colors
    val scroll = rememberScrollState()
    PageBackground {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars).windowInsetsPadding(WindowInsets.navigationBars)) {
            Column(
                Modifier.weight(1f).softEnd(scroll).verticalScroll(scroll).padding(horizontal = 24.dp).padding(top = 32.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(28.dp),
            ) {
                Column {
                    Image(rememberEzerLogoPainter(), null, Modifier.size(56.dp).clip(RoundedCornerShape(EzerRadius.Bubble)), contentScale = ContentScale.Crop)
                    Text(S.setup.welcomeTitle, Modifier.padding(top = 18.dp), style = EzerType.LargeTitle, color = c.ink)
                    Text(S.setup.welcomeLead, Modifier.padding(top = 6.dp), style = EzerType.Value, color = c.ink2)
                    (LocalContext.current.applicationContext as? PersonaStore.Owner)?.personas?.let { AssistantName(it) }
                }
                Examples(WelcomeCopy.EXAMPLES)
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(S.setup.welcomeNext, style = EzerType.BodyStrong, color = c.ink)
                    Step(1, S.setup.welcomeStepModel, S.setup.welcomeStepModelBody)
                    Step(2, S.setup.welcomeStepPhone, S.setup.welcomeStepPhoneBody)
                }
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
    GroupCard(
        Modifier.padding(top = 18.dp), note = if (fine) S.setup.welcomeNameNote else S.setup.welcomeNameWrong(most = PersonaPrompt.MAX_NICKNAME),
        noteColor = if (fine) Color.Unspecified else EzerTheme.colors.bad,
    ) {
        InputRow(
            S.setup.welcomeName, name, { name = it.replace('\n', ' '); if (PersonaPrompt.nicknameAccepted(name)) store.call(name) },
            placeholder = PersonaPrompt.DEFAULT_NICKNAME, first = true, modifier = Modifier.testTag("welcome-name"),
        )
    }
}

/** One request at a time, in turn. All lie in the same place, so the page keeps its height and fits the screen. */
@Composable
private fun Examples(all: List<WelcomeCopy.Example>) {
    val still = EzerTheme.reduceMotion
    var now by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(still) {
        while (!still) {
            delay(EXAMPLE_MS)
            now = (now + 1) % all.size
        }
    }
    Box(Modifier.fillMaxWidth().testTag("welcome-examples")) {
        all.forEachIndexed { i, example ->
            val shown by animateFloatAsState(if (i == now) 1f else 0f, EzerMotion.expressive(still), label = "example")
            Asked(
                example,
                Modifier.graphicsLayer {
                    alpha = shown.coerceIn(0f, 1f)
                    // The next one comes from below, the last one leaves to the top, like messages in a chat.
                    translationY = (1f - shown) * 20.dp.toPx() * if (i == now) 1f else -1f
                }.then(if (i == now) Modifier else Modifier.clearAndSetSemantics {}),
            )
        }
    }
}

/** A request as it looks in the chat, and below it how Ezer does it. */
@Composable
private fun Asked(example: WelcomeCopy.Example, modifier: Modifier) {
    val c = EzerTheme.colors
    Column(
        modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            example.request,
            Modifier.padding(start = 32.dp).background(c.userBubble, RoundedCornerShape(EzerRadius.Bubble)).padding(horizontal = 16.dp, vertical = 10.dp),
            style = EzerType.Body, color = c.ink,
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(EzerIcons.Check, null, Modifier.size(16.dp), tint = c.ok)
            Text(example.how, style = EzerType.Caption, color = c.ink3)
        }
    }
}

private const val EXAMPLE_MS = 3_600L

@Composable
private fun Step(number: Int, title: String, body: String) {
    val c = EzerTheme.colors
    Row(Modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.defaultMinSize(24.dp, 24.dp).background(c.accentSoft, CircleShape).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
            Text("$number", style = EzerType.Label, color = c.accent)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = EzerType.Body, color = c.ink)
            Text(body, style = EzerType.Caption, color = c.ink3)
        }
    }
}

internal object WelcomeCopy {
    class Example(val request: String, val how: String)

    val EXAMPLES get() = listOf(
        Example(S.setup.welcomeAskApp, S.setup.welcomeAskAppHow),
        Example(S.setup.welcomeAskFile, S.setup.welcomeAskFileHow),
        Example(S.setup.welcomeAskPlan, S.setup.welcomeAskPlanHow),
    )
}
