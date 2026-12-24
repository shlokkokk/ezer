package com.shlok.ezer.settings.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.shlok.ezer.settings.ChosenPeople
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.settings
import com.shlok.ezer.ui.components.BarIconButton
import com.shlok.ezer.ui.components.EmptyNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.PageIntro
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.Question
import com.shlok.ezer.ui.components.rememberAsk
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerSize
import com.shlok.ezer.ui.theme.EzerTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch

@Composable
internal fun PeopleScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val people = remember { ChosenPeople.get(context) }
    val scope = rememberCoroutineScope()
    val choices by produceState<List<ChosenPeople.Choice>?>(null) { people.changes().flowOn(Dispatchers.IO).collect { value = it } }
    PeoplePage(choices, onBack, { scope.launch(Dispatchers.IO) { people.forget(it) } }) { pkg ->
        runCatching { context.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() } }.getOrNull()
    }
}

/** [choices] is null while they are being read. [appName] knows no name for an app that is gone, or for a text message or call. */
@Composable
internal fun PeoplePage(choices: List<ChosenPeople.Choice>?, onBack: () -> Unit, onForget: (ChosenPeople.Choice) -> Unit, appName: (String) -> String?) =
    PageScaffold(S.settings.peopleTitle, onBack) {
        val ask = rememberAsk()
        PageIntro(S.settings.peopleIntro)
        if (choices == null) return@PageScaffold
        if (choices.isEmpty()) {
            EmptyNote(S.settings.peopleEmpty, Modifier.testTag("people-empty"), EzerIcons.Person)
            return@PageScaffold
        }
        GroupCard {
            choices.forEachIndexed { index, choice ->
                val name = listOfNotNull(choice.person.name, choice.person.numbers.firstOrNull()).distinct().joinToString(" · ")
                val app = remember(choice.app) { appName(choice.app) }
                val line = if (app == null) S.settings.peopleLineNoApp(name = choice.said) else S.settings.peopleLine(name = choice.said, app = app)
                ListRow(EzerIcons.Person, name, line, first = index == 0) {
                    BarIconButton(
                        EzerIcons.Trash, S.settings.peopleForget(name = choice.person.name),
                        { ask(Question(S.settings.peopleForgetTitle, S.settings.peopleForgetBody(name = choice.said), S.settings.peopleForgetYes)) { onForget(choice) } },
                        modifier = Modifier.testTag("people-forget-$index"), tint = EzerTheme.colors.ink3, iconSize = EzerSize.TileIcon,
                    )
                }
            }
        }
    }
