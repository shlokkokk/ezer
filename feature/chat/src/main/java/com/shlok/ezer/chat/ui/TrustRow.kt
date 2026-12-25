package com.shlok.ezer.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.shlok.ezer.chat.ExchangeStatus
import com.shlok.ezer.core.safety.gate.EarnedTrust
import com.shlok.ezer.settings.trust
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.tapPaths
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Under a finished task: the offer to stop asking about somebody the owner said yes to again and again. */
internal fun LazyListScope.trustRow(ui: ChatUi) {
    val chat = ui.conversationId ?: return
    if (ui.exchanges.lastOrNull()?.status !is ExchangeStatus.Done) return
    item("trust") {
        val context = LocalContext.current
        val trust = remember(context) { trust(context) }
        val scope = rememberCoroutineScope()
        val offer by produceState<EarnedTrust.Entry?>(null, chat) { trust.changes().map { trust.offer(chat) }.flowOn(Dispatchers.IO).collect { value = it } }
        offer?.let { one ->
            TrustOffer(one.to, appName(context, one.app), one.yes, onStop = { scope.launch(Dispatchers.IO) { trust.accept(one) } }, onKeep = { scope.launch(Dispatchers.IO) { trust.refuse(one) } })
        }
    }
}

private fun appName(context: android.content.Context, pkg: String): String =
    runCatching { context.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() } }.getOrDefault(pkg)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TrustOffer(to: String, app: String, times: Int, onStop: () -> Unit, onKeep: () -> Unit) {
    val c = EzerTheme.colors
    Column(
        Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 8.dp).clip(EzerShapes.Card).background(c.neutralSoft)
            .padding(14.dp).testTag("trust-offer"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(S.chat.trustTitle(name = to, app = app, count = times), style = EzerType.BodyStrong, color = c.ink)
        Text(tapPaths(S.chat.trustBody(name = to)), style = EzerType.Caption, color = c.ink2)
        FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            EzerButton(S.chat.trustStop, onStop, Modifier.testTag("trust-stop"), kind = ButtonKind.Primary, size = ButtonSize.Small)
            EzerButton(S.chat.trustKeep, onKeep, Modifier.testTag("trust-keep"), kind = ButtonKind.Secondary, size = ButtonSize.Small)
        }
    }
}
