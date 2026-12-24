package com.shlok.ezer.settings.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.shlok.ezer.core.safety.gate.EarnedTrust
import com.shlok.ezer.i18n.dayText
import com.shlok.ezer.settings.trust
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
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Whom Ezer writes to without asking first, and until when. The one place to see and end it. */
@Composable
internal fun TrustedScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val trust = remember { trust(context) }
    val scope = rememberCoroutineScope()
    val entries by produceState<List<EarnedTrust.Entry>?>(null) { trust.changes().flowOn(Dispatchers.IO).collect { value = it } }
    TrustedPage(entries, onBack, { scope.launch(Dispatchers.IO) { trust.forget(it.app, it.to) } }) { pkg ->
        runCatching { context.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() } }.getOrDefault(pkg)
    }
}

@Composable
internal fun TrustedPage(
    entries: List<EarnedTrust.Entry>?, onBack: () -> Unit, onForget: (EarnedTrust.Entry) -> Unit, today: LocalDate = LocalDate.now(), appName: (String) -> String,
) = PageScaffold(S.settings.trustedTitle, onBack) {
    val ask = rememberAsk()
    PageIntro(S.settings.trustedIntro)
    if (entries == null) return@PageScaffold
    if (entries.isEmpty()) {
        EmptyNote(S.settings.trustedEmpty(count = EarnedTrust.ENOUGH), Modifier.testTag("trusted-empty"), EzerIcons.Person)
        return@PageScaffold
    }
    GroupCard {
        entries.forEachIndexed { index, one ->
            val app = remember(one.app) { appName(one.app) }
            val day = dayText(Instant.ofEpochMilli(one.until).atZone(ZoneId.systemDefault()).toLocalDate(), today)
            ListRow(EzerIcons.Person, one.to, S.settings.trustedLine(app = app, day = day), first = index == 0) {
                BarIconButton(
                    EzerIcons.Trash, S.settings.trustedForget(name = one.to),
                    { ask(Question(S.settings.trustedForgetTitle(name = one.to), S.settings.trustedForgetBody(app = app), S.settings.trustedForgetYes)) { onForget(one) } },
                    modifier = Modifier.testTag("trusted-forget-$index"), tint = EzerTheme.colors.ink3, iconSize = EzerSize.TileIcon,
                )
            }
        }
    }
}
