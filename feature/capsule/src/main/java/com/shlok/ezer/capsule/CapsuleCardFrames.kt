package com.shlok.ezer.capsule

import kotlinx.coroutines.delay

import androidx.compose.runtime.produceState

import com.shlok.ezer.i18n.KeptPageCopy

import com.shlok.ezer.feature.capsule.R
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.shlok.ezer.task.ConfirmationCopy
import com.shlok.ezer.task.jumpTarget
import com.shlok.ezer.i18n.ScreenCopy
import com.shlok.ezer.settings.RecommendedTask
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.settings.TaskTemplate
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.EzerLogo
import com.shlok.ezer.ui.components.rememberSafeTap
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.Strings
import com.shlok.ezer.strings.capsule
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.taskEngine

@Composable
internal fun CardFrame(height: Dp, fixed: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    val c = EzerTheme.colors
    Column(
        Modifier.testTag("capsule-card").width(cardWidth()).then(if (fixed) Modifier.height(height) else Modifier.heightIn(max = height))
            .glass(c, CardShape, need = false).padding(12.dp),
        content = content,
    )
}

@Composable
internal fun Header(title: String, sub: String, actions: CardActions, handle: Modifier) {
    val c = EzerTheme.colors
    Row(handle.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        EzerLogo(28.dp, corner = 14.dp, defaultRes = R.drawable.ezer_capsule_bot)
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            Text(title, style = Title, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, style = Sub, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(EzerIcons.Close, CardCopy.COLLAPSE, actions::collapse)
    }
}

internal fun cardTitle(raw: String?): String = ScreenCopy.plain(raw.orEmpty()).let { if (it.length > TITLE_MAX) it.takeWhole(TITLE_MAX) + "…" else it }

@Composable
internal fun IdleHeader(card: CardView.Chat, actions: CardActions, handle: Modifier) {
    val c = EzerTheme.colors
    val continuing = !card.fresh && card.conversationId != null
    Row(handle.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        EzerLogo(28.dp, corner = 14.dp, defaultRes = R.drawable.ezer_capsule_bot)
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (continuing) S.capsule.cardContinuing(title = cardTitle(card.title)) else CardCopy.NEW_CHAT,
                Modifier.weight(1f, fill = false), style = Title, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (card.conversationId != null) {
                Text(" · ", style = Sub, color = c.ink3)
                TextLink(if (continuing) CardCopy.NEW_CHAT else CardCopy.CONTINUE_LAST) { actions.freshChat(continuing) }
            }
        }
        IconButton(EzerIcons.Close, CardCopy.COLLAPSE, actions::collapse)
    }
}

@Composable
private fun IconButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(32.dp).clip(EzerShapes.Pill).clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, Modifier.size(18.dp), tint = EzerTheme.colors.ink3)
    }
}

@Composable
internal fun SavedCard(
    tasks: List<RecommendedTask>, onPick: (RecommendedTask) -> Unit, onManage: () -> Unit, onClose: () -> Unit, height: Dp = Dp.Unspecified,
) {
    val c = EzerTheme.colors
    CardFrame(height, fixed = false) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            EzerLogo(28.dp, corner = 14.dp, defaultRes = R.drawable.ezer_capsule_bot)
            Text(S.design.recommendationsTitle, Modifier.weight(1f), style = Title, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            IconButton(EzerIcons.Close, CardCopy.COLLAPSE, onClose)
        }
        if (tasks.isEmpty()) {
            Text(S.capsule.arcSavedEmpty, Modifier.padding(top = 10.dp), style = Body, color = c.ink2)
            Box(Modifier.padding(top = 12.dp).testTag("capsule-saved-add")) { Action(S.capsule.arcSavedAdd, ButtonKind.Tonal, onManage) }
        } else Column(Modifier.testTag("capsule-saved").padding(top = 6.dp).weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            tasks.forEachIndexed { i, task ->
                if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(c.hair))
                val fill = CapsuleLauncher.savedAction(task) == SavedAction.Fill
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(EzerShapes.Chip).clickable(role = Role.Button) { onPick(task) }
                        .padding(horizontal = 4.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(task.title, Modifier.weight(1f), style = Body, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (fill) S.capsule.arcSavedFill else S.capsule.arcSavedSend,
                        style = Sub, color = if (fill) c.accent else c.ink3, maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
internal fun FillCard(
    fill: SavedFill, focusable: Boolean, onValue: (Int, String) -> Unit, onFocus: () -> Unit, onSend: () -> Unit, onClose: () -> Unit,
    height: Dp = Dp.Unspecified,
) {
    val c = EzerTheme.colors
    val first = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    CardFrame(height, fixed = false) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            EzerLogo(28.dp, corner = 14.dp, defaultRes = R.drawable.ezer_capsule_bot)
            Text(fill.task.title, Modifier.weight(1f), style = Title, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            IconButton(EzerIcons.Close, CardCopy.COLLAPSE, onClose)
        }
        Column(Modifier.testTag("capsule-fill").padding(top = 8.dp).weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            val last = fill.fields.lastIndex
            fill.fields.forEachIndexed { i, field ->
                EzerTextField(
                    fill.values[i], { onValue(i, it) },
                    Modifier.fillMaxWidth().padding(top = if (i == 0) 0.dp else 8.dp).testTag("capsule-fill-$i")
                        .then(if (i == 0) Modifier.focusRequester(first) else Modifier)
                        .onFocusChanged { if (it.isFocused) onFocus() },
                    label = { Text(field) }, maxLines = 4,
                    keyboardOptions = KeyboardOptions(imeAction = if (i == last) ImeAction.Send else ImeAction.Next),
                    keyboardActions = KeyboardActions(onSend = { if (fill.text != null) onSend() }),
                )
            }
            if (fill.tooMany) Text(
                S.design.taskFieldsTooMany(most = TaskTemplate.MAX_FIELDS), Modifier.padding(top = 8.dp), style = Sub, color = c.bad,
            )
        }
        EzerButton(
            CardCopy.SEND, onSend, Modifier.padding(top = 12.dp).fillMaxWidth().testTag("capsule-fill-send"),
            kind = ButtonKind.Primary, size = ButtonSize.Medium, enabled = fill.text != null,
        )
    }
    LaunchedEffect(focusable) {
        if (focusable && fill.fields.isNotEmpty()) {
            first.requestFocus()
            keyboard?.show()
        }
    }
}

@Composable
internal fun Detail(
    card: CardView.Detail, preview: Bitmap?, actions: CardActions, elapsed: @Composable (Long?) -> String?,
    height: Dp, handle: Modifier, input: @Composable () -> Unit, queuedCount: Int = 0, onQueued: (() -> Unit)? = null,
    switch: @Composable () -> Unit = {},
) {
    val c = EzerTheme.colors
    val r = card.run
    val sub = listOfNotNull(CapsuleCards.status(r.kind), elapsed(r.startedAt)).joinToString(" · ")
    CardFrame(height, fixed = false) {
        Header(ScreenCopy.plain(r.run.goal).ifBlank { Strings.assistant }, sub, actions, handle)
        switch()
        val screen = preview?.takeIf { CapsuleCards.showsScreen(card.content) }
        val config = LocalConfiguration.current
        val stepsMax = ScreenWidth / (screen?.let(::ratio) ?: ratio(config.screenWidthDp, config.screenHeightDp))
        Row(Modifier.padding(top = 10.dp).weight(1f, fill = false).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (screen != null) MiniScreen(screen) { actions.zoom(true) }
            Column(Modifier.weight(1f)) {
                val content = card.content
                if (content is CardContent.Working) Steps(content.steps, stepsMax) else {
                    Column(
                        Modifier.testTag("capsule-scroll").weight(1f, fill = false).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        when (content) {
                            is CardContent.Working -> Unit
                            is CardContent.Takeover -> {
                                Text(content.need, style = Strong, color = c.warn)
                                if (content.body.isNotEmpty()) Text(content.body, style = Body, color = c.ink2)
                                content.queueLine?.let { Text(it, style = Sub, color = c.ink3) }
                            }
                            is CardContent.Confirm -> {
                                Text(content.title, style = Strong, color = c.warn)
                                Text(content.body, style = Body, color = c.ink2)
                                if (content.spends) Text(ConfirmationCopy.NOTE, style = Sub, color = c.ink3)
                            }
                            is CardContent.Question -> Text(content.prompt, style = Body, color = c.ink)
                            is CardContent.Held -> Text(content.why, style = Body, color = c.ink2)
                            is CardContent.Result -> Unit
                        }
                    }
                    Pinned(content, r.run.key, actions)
                }
            }
        }
        QueuedLine(queuedCount, onQueued)
        input()
        FooterLinks(actions, CardCopy.SEE_PROCESS to { actions.openEzer(r.run.state.jumpTarget(r.run.conversationId)) })
    }
}

@Composable
internal fun KeptCard(card: CardView.Kept, preview: Bitmap?, actions: CardActions, height: Dp, handle: Modifier) {
    val c = EzerTheme.colors
    val p = card.page
    val now by produceState(System.currentTimeMillis(), p.id) {
        while (true) {
            delay(KEPT_TICK_MS)
            value = System.currentTimeMillis()
        }
    }
    CardFrame(height, fixed = false) {
        Header(S.capsule.keptCardTitle, S.capsule.keptCardLeft(time = KeptPageCopy.duration(p.closesAt - now)), actions, handle)
        Column(Modifier.padding(top = 10.dp).weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (preview != null) {
                val image = remember(preview) { preview.asImageBitmap() }
                Box(
                    Modifier.testTag("kept-live").fillMaxWidth().aspectRatio(ratio(preview)).clip(ScreenShape)
                        .border(1.dp, c.glassEdge, ScreenShape).background(Color.Black)
                        .clickable(role = Role.Image, onClickLabel = CardCopy.SCREEN) { actions.zoom(true) }
                        .semantics { contentDescription = S.capsule.keptCardLive },
                ) {
                    Image(image, null, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
                }
            }
            Text(p.host, style = Strong, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOf(S.capsule.keptCardFrom(chat = cardTitle(p.goal)), S.capsule.keptCardLive)
                    .joinToString(" · "),
                style = Sub, color = c.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        Row(Modifier.padding(top = 12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f).testTag("kept-open")) { Action(S.taskEngine.keptOpenChat, ButtonKind.Tonal) { actions.openEzer(p.conversationId) } }
            Box(
                Modifier.weight(1f).height(40.dp).testTag("kept-close").clip(EzerShapes.Pill).background(c.badSoft)
                    .clickable(role = Role.Button, onClick = actions::closeKeptPage),
                contentAlignment = Alignment.Center,
            ) { Text(S.taskEngine.keptClose, style = Strong, color = c.bad) }
        }
    }
}

private const val KEPT_TICK_MS = 30_000L

@Composable
internal fun Pinned(content: CardContent?, key: String, actions: CardActions) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (content) {
            is CardContent.Takeover -> {
                Spacer(Modifier.height(0.dp))
                if (content.canTakeOver) Action(CardCopy.TAKE_OVER, ButtonKind.Primary) { actions.takeOver(key) }
                Action(CardCopy.STOP, ButtonKind.Tonal) { actions.stop(key) }
            }
            is CardContent.Confirm -> {
                Spacer(Modifier.height(0.dp))
                val question = key to content.key
                Action(CardCopy.APPROVE_ONCE_ONLY, ButtonKind.Primary, rememberSafeTap(question) { actions.approve(key, content.key) })
                if (content.taskWide) Action(CardCopy.APPROVE_FOR_TASK, ButtonKind.Tonal, rememberSafeTap(question) { actions.approveForTask(key, content.key) })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EzerButton(CardCopy.DECLINE, { actions.decline(key, content.key) }, Modifier.weight(1f), kind = ButtonKind.Tonal, size = ButtonSize.Medium)
                    EzerButton(CardCopy.STOP, { actions.stop(key) }, Modifier.weight(1f).testTag("capsule-confirm-stop"), kind = ButtonKind.Tonal, size = ButtonSize.Medium)
                }
            }
            is CardContent.Question -> if (content.options.isNotEmpty()) {
                Spacer(Modifier.height(0.dp))
                content.options.forEach { o -> Action(o, ButtonKind.Tonal) { actions.answer(key, o) } }
            }
            is CardContent.Held -> if (content.resumable) {
                Spacer(Modifier.height(0.dp))
                Action(CardCopy.RESUME, ButtonKind.Primary) { actions.resume(key) }
            }
            else -> Unit
        }
    }
}
