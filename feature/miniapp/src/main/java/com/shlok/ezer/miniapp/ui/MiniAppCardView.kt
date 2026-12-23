package com.shlok.ezer.miniapp.ui

import com.shlok.ezer.design.R as DesignR
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shlok.ezer.feature.miniapp.R
import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.MiniAppMark
import com.shlok.ezer.miniapp.MiniAppActivity
import com.shlok.ezer.miniapp.MiniApps
import com.shlok.ezer.ui.components.DirectionalIcon
import com.shlok.ezer.ui.components.cardSurface
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal sealed interface MiniAppChatItem {
    val id: String
    val name: String

    data class Card(override val id: String, override val name: String) : MiniAppChatItem
    data class Wrote(override val id: String, override val name: String, val batch: Long) : MiniAppChatItem
}

internal fun miniAppChatItems(marks: List<MiniAppMark>): List<MiniAppChatItem> {
    val lastName = marks.filter { it.batch == null }.associate { it.id to it.name }
    val seen = HashSet<Pair<String, Long?>>()
    return marks.mapNotNull { m ->
        val batch = m.batch
        if (!seen.add(m.id to batch)) null
        else if (batch == null) MiniAppChatItem.Card(m.id, lastName.getValue(m.id))
        else MiniAppChatItem.Wrote(m.id, m.name, batch)
    }
}

@Composable
fun MiniAppCards(marks: List<MiniAppMark>) {
    val context = LocalContext.current
    val items = remember(marks) { miniAppChatItems(marks) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { item ->
            when (item) {
                is MiniAppChatItem.Card -> AppCard(item) { MiniAppActivity.open(context, item.id) }
                is MiniAppChatItem.Wrote -> WroteLine(item)
            }
        }
    }
}

@Composable
private fun AppCard(item: MiniAppChatItem.Card, onOpen: () -> Unit) {
    val c = EzerTheme.colors
    Row(
        Modifier.fillMaxWidth().cardSurface(c, EzerShapes.Card).clip(EzerShapes.Card)
            .clickable(onClickLabel = stringResource(R.string.miniapp_chat_open, item.name), role = Role.Button, onClick = onOpen)
            .testTag("chat-miniapp-${item.id}")
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MiniAppIcon(item.id, item.name, version = 0, size = 36.dp)
        Column(Modifier.weight(1f)) {
            Text(item.name, style = EzerType.Body, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(stringResource(DesignR.string.miniapp_flag_title), style = EzerType.Hint, color = c.ink3, maxLines = 1)
        }
        DirectionalIcon(EzerIcons.Chevron, null, Modifier.size(16.dp), tint = c.ink3)
    }
}

@Composable
private fun WroteLine(item: MiniAppChatItem.Wrote) {
    val c = EzerTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val text = stringResource(R.string.miniapp_chat_wrote, item.name)
    var undone by rememberSaveable(item.id, item.batch) { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().testTag("chat-miniapp-wrote-${item.id}-${item.batch}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text, style = EzerType.Hint, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false).clip(EzerShapes.Micro)
                .clickable(onClickLabel = stringResource(R.string.miniapp_chat_open, item.name), role = Role.Button) {
                    MiniAppActivity.open(context, item.id)
                },
        )
        Text("·", style = EzerType.Hint, color = c.ink3)
        if (undone) {
            Text(stringResource(R.string.miniapp_ui_undone), style = EzerType.Hint, color = c.ink3, modifier = Modifier.testTag("chat-miniapp-undone"))
        } else {
            Text(
                stringResource(R.string.miniapp_chat_undo), style = EzerType.Hint, color = c.accent,
                modifier = Modifier.clip(EzerShapes.Micro).clickable(enabled = !busy, role = Role.Button) {
                    busy = true
                    scope.launch {
                        val r = withContext(Dispatchers.IO) {
                            runCatching { MiniApps.get(context).port.undo(item.id, item.batch, "user") }.getOrNull()
                        }
                        busy = false
                        if (undoneBy(r)) undone = true
                        else Toast.makeText(context, R.string.miniapp_chat_undo_failed, Toast.LENGTH_SHORT).show()
                    }
                }.testTag("chat-miniapp-undo").padding(horizontal = 2.dp),
            )
        }
    }
}

internal fun undoneBy(r: ActionResult?): Boolean =
    r is ActionResult.Wrote || (r is ActionResult.Rejected && r.code == "already_undone")
