package com.shlok.ezer.setup.ui

import androidx.compose.animation.core.Animatable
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.shlok.ezer.contracts.Onboarding
import com.shlok.ezer.contracts.OnboardingStep
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.setup
import com.shlok.ezer.ui.components.EzerButton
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
    PageBackground {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars).windowInsetsPadding(WindowInsets.navigationBars)) {
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(top = 32.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(28.dp),
            ) {
                Column {
                    Image(rememberEzerLogoPainter(), null, Modifier.size(56.dp).clip(RoundedCornerShape(EzerRadius.Bubble)), contentScale = ContentScale.Crop)
                    Text(S.setup.welcomeTitle, Modifier.padding(top = 18.dp), style = EzerType.LargeTitle, color = c.ink)
                    Text(S.setup.welcomeLead, Modifier.padding(top = 6.dp), style = EzerType.Value, color = c.ink2)
                }
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    WelcomeCopy.EXAMPLES.forEachIndexed { i, example -> Asked(example, i) }
                }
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

/** A request as it looks in the chat, and below it how Ezer does it. They come in one after the other. */
@Composable
private fun Asked(example: WelcomeCopy.Example, index: Int) {
    val c = EzerTheme.colors
    val still = EzerTheme.reduceMotion
    val shown = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(Unit) {
        delay(120L * index)
        shown.animateTo(1f, EzerMotion.expressive(still))
    }
    Column(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.graphicsLayer {
            alpha = shown.value.coerceIn(0f, 1f)
            translationY = (1f - shown.value) * 18.dp.toPx()
        },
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
