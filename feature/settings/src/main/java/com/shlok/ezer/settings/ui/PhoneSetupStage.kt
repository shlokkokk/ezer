package com.shlok.ezer.settings.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.shlok.ezer.cap.phone.setup.PhoneSetupCopy
import com.shlok.ezer.cap.phone.setup.SettingsWords
import com.shlok.ezer.core.device.shell.BuiltinShellFailure
import com.shlok.ezer.core.device.shell.BuiltinShellFix
import com.shlok.ezer.core.engine.device.PairingCodeParser
import com.shlok.ezer.core.device.shell.PairingNotifyIssue
import com.shlok.ezer.core.engine.device.SetupFlowModel
import com.shlok.ezer.core.device.shell.SetupPhase
import com.shlok.ezer.core.device.shell.SetupStep
import com.shlok.ezer.core.device.shell.SetupView
import com.shlok.ezer.core.device.shell.StepMark
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.Strings
import com.shlok.ezer.strings.settings
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerTextField
import com.shlok.ezer.ui.components.Hairline
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.keepsKeyboard
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerSize
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** How far the setup is: one piece per step, filled as each is done. */
@Composable
internal fun SetupRail(view: SetupView, stage: SetupStep) {
    val c = EzerTheme.colors
    val reduce = EzerTheme.reduceMotion
    val place = view.order.indexOf(stage) + 1
    val said = S.settings.phoneStepOf(step = place, all = view.order.size)
    Column(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 18.dp).semantics(mergeDescendants = true) { contentDescription = said }.testTag("setup-rail")) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            view.order.forEach { step ->
                val mark = view.marks.getValue(step)
                val part by animateFloatAsState(
                    if (mark == StepMark.Done) 1f else if (step == stage) 0.4f else 0f, EzerMotion.standard(reduce), label = "rail",
                )
                val ink = if (mark == StepMark.Failed) c.bad else c.ink
                val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                Box(Modifier.weight(1f).height(4.dp).clip(CircleShape).background(c.hair).drawBehind {
                    val filled = size.width * part
                    drawRect(ink, topLeft = Offset(if (rtl) size.width - filled else 0f, 0f), size = Size(filled, size.height))
                })
            }
        }
        Text(said, Modifier.padding(top = 10.dp).clearAndSetSemantics {}, style = EzerType.Caption, color = c.ink3)
    }
}

/** The next step comes in from the side it lies on. The one that leaves keeps what it showed until it is gone. */
@Composable
internal fun StageChange(stage: SetupStep, view: SetupView, content: @Composable (SetupStep, SetupView) -> Unit) {
    val reduce = EzerTheme.reduceMotion
    AnimatedContent(
        stage to view, Modifier.fillMaxWidth().testTag("setup-stage"),
        transitionSpec = {
            if (reduce) ContentTransform(fadeIn(snap()), fadeOut(snap()))
            else {
                val side = if (targetState.first >= initialState.first) 1 else -1
                ContentTransform(
                    slideInHorizontally(EzerMotion.standard(false)) { side * it / 5 } + fadeIn(EzerMotion.quick(false)),
                    slideOutHorizontally(EzerMotion.standard(false)) { -side * it / 5 } + fadeOut(EzerMotion.quick(false)),
                )
            }
        },
        label = "setup-stage",
        contentKey = { it.first },
    ) { (step, shown) -> Column(Modifier.fillMaxWidth()) { content(step, shown) } }
}

@Composable
internal fun StageTitle(step: SetupStep) {
    val c = EzerTheme.colors
    Text(PhoneSetupCopy.step(step).title, Modifier.semantics { heading() }, style = EzerType.Heading, color = c.ink)
}

/** The row of Android's settings this step is about, with the name this phone gives it and what to do with it. */
@Composable
internal fun LookFor(step: SetupStep) {
    val context = LocalContext.current
    val words by produceState<SettingsWords?>(null) { value = withContext(Dispatchers.IO) { SettingsWords.of(context) } }
    val w = words
    val (name, hint) = when (step) {
        SetupStep.DeveloperOptions -> (w?.buildNumber ?: S.settings.phoneLookBuild) to S.settings.phoneLookSevenTimes
        SetupStep.UsbDebugging -> (w?.usbDebugging ?: S.settings.phoneRunUsb) to null
        SetupStep.WirelessDebugging -> (w?.wirelessDebugging ?: S.settings.phoneRunWireless) to null
        SetupStep.PairingCode -> (w?.pairingCode ?: S.settings.phoneLookPair) to null
        SetupStep.Accessibility -> Strings.assistant to null
        SetupStep.Connect -> return
    }
    val c = EzerTheme.colors
    val arrived = remember { mutableStateOf(false) }
    LaunchedEffect(step) { arrived.value = true }
    val said = S.settings.phoneLookFor(name = name)
    Column(
        Modifier.padding(top = 14.dp).fillMaxWidth().clip(EzerShapes.Card).background(c.fill).padding(vertical = 14.dp)
            .testTag("setup-look-for").clearAndSetSemantics { contentDescription = said },
    ) {
        OtherRow(0.46f)
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 10.dp).fillMaxWidth().background(c.surface, EzerShapes.Chip)
                .border(1.5.dp, c.ink, EzerShapes.Chip).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(name, style = EzerType.BodyStrong, color = c.ink)
                hint?.let { Text(it, style = EzerType.Caption, color = c.ink2) }
            }
            when (step) {
                SetupStep.DeveloperOptions -> Unit
                SetupStep.PairingCode -> RowChevron()
                else -> DrawnSwitch(arrived.value)
            }
        }
        OtherRow(0.62f)
    }
}

/** A row that does not matter, so only its shape is there. */
@Composable
private fun OtherRow(width: Float) {
    val c = EzerTheme.colors
    Box(Modifier.padding(horizontal = 24.dp).fillMaxWidth(width).height(7.dp).background(c.ink3.copy(alpha = 0.22f), CircleShape))
}

/** A picture of a switch that goes on once, so nobody mistakes it for one to tap. */
@Composable
private fun DrawnSwitch(on: Boolean) {
    val c = EzerTheme.colors
    val at by animateFloatAsState(if (on) 1f else 0f, EzerMotion.expressive(EzerTheme.reduceMotion), label = "drawn-switch")
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(Modifier.size(width = 38.dp, height = 22.dp)) {
        drawRoundRect(lerp(c.ink3, c.ink, at.coerceIn(0f, 1f)), cornerRadius = CornerRadius(size.height / 2))
        val r = size.height / 2
        val from = if (rtl) size.width - r else r
        val to = if (rtl) r else size.width - r
        drawCircle(c.surface, r * 0.76f, Offset(from + (to - from) * at, r))
    }
}

/** The phone while its settings are gone through: each row gets its tick, and the one being worked on stands out. */
@Composable
internal fun SetupPhone(done: Int, active: Int, tall: Dp = EzerTheme.dims.rowMin * 2.7f) {
    val c = EzerTheme.colors
    val reduce = EzerTheme.reduceMotion
    val ticks = List(PHONE_ROWS) { i -> animateFloatAsState(if (i < done) 1f else 0f, EzerMotion.expressive(reduce), label = "tick-$i") }
    val place by animateFloatAsState(active.coerceIn(0, PHONE_ROWS - 1).toFloat(), EzerMotion.standard(reduce), label = "place")
    Canvas(Modifier.size(width = tall * 0.56f, height = tall).testTag("setup-phone")) {
        val line = 2.5.dp.toPx()
        val round = CornerRadius(size.width * 0.17f)
        drawRoundRect(c.surface, Offset(line / 2, line / 2), Size(size.width - line, size.height - line), round)
        drawRoundRect(c.ink, Offset(line / 2, line / 2), Size(size.width - line, size.height - line), round, style = Stroke(line))
        drawLine(c.ink, Offset(size.width * 0.4f, size.height * 0.07f), Offset(size.width * 0.6f, size.height * 0.07f), line * 1.4f, StrokeCap.Round)
        val top = size.height * 0.17f
        val row = size.height * 0.185f
        val side = size.width * 0.12f
        drawRoundRect(
            c.fill, Offset(side * 0.6f, top + row * place + row * 0.06f), Size(size.width - side * 1.2f, row * 0.88f), CornerRadius(row * 0.26f),
        )
        ticks.forEachIndexed { i, tick ->
            val y = top + row * (i + 0.5f)
            val r = row * 0.2f
            val centre = Offset(side + r, y)
            drawCircle(c.ink3.copy(alpha = 0.6f), r, centre, style = Stroke(line * 0.6f))
            val t = tick.value.coerceIn(0f, 1f)
            if (t > 0f) {
                drawCircle(c.ink, r * t, centre)
                drawPath(Path().apply {
                    moveTo(centre.x - r * 0.42f, y + r * 0.02f)
                    lineTo(centre.x - r * 0.1f, y + r * 0.36f)
                    lineTo(centre.x + r * 0.46f, y - r * 0.32f)
                }, c.surface.copy(alpha = t), style = Stroke(line * 0.7f, cap = StrokeCap.Round))
            }
            val from = side + r * 2.9f
            drawLine(
                lerp(c.ink3.copy(alpha = 0.4f), c.ink, t), Offset(from, y),
                Offset(from + (size.width - side - from) * ROW_LENGTHS[i], y), line * 1.3f, StrokeCap.Round,
            )
        }
    }
}

private const val PHONE_ROWS = 4
private val ROW_LENGTHS = listOf(0.86f, 0.62f, 0.94f, 0.7f)

/** One line per step. What is done can be opened again. */
@Composable
internal fun StepRow(step: SetupStep, number: Int, mark: StepMark, now: Boolean, first: Boolean, onClick: (() -> Unit)?) {
    val c = EzerTheme.colors
    val copy = PhoneSetupCopy.step(step)
    val value = when (mark) {
        StepMark.Done -> copy.done
        StepMark.Skipped -> PhoneSetupCopy.ACCESSIBILITY_SKIPPED
        else -> null
    }
    Column(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).testTag("setup-step-${step.name}")) {
        if (!first) Hairline(start = 60.dp)
        Row(
            Modifier.fillMaxWidth().heightIn(min = EzerSize.RowMin).padding(horizontal = EzerTheme.rowInset, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            StepMarker(number, mark, expanded = false)
            Text(copy.title, Modifier.weight(1f), style = if (now) EzerType.BodyStrong else EzerType.Body, color = if (now || mark == StepMark.Done) c.ink else c.ink3)
            value?.let { Text(it, style = EzerType.Caption, color = c.ink3) }
            if (onClick != null) RowChevron()
        }
    }
}

internal class StepAction(val text: String, val tag: String, val primary: Boolean, val onClick: () -> Unit)

@Composable
internal fun CurrentStepBody(
    step: SetupStep,
    view: SetupView,
    onStepAction: (SetupStep) -> Unit,
    onFailureFix: (BuiltinShellFix) -> Unit,
    onAllowNotifications: () -> Unit,
    onOpenPairingChannel: () -> Unit,
    headsUpLowered: Boolean,
    onOpenHeadsUp: () -> Unit,
    onConfirmStep: (SetupStep) -> Unit,
    onSubmit: (String, Int?) -> Unit,
    onAppInfo: () -> Unit,
    onSkipAccessibility: () -> Unit,
    onRevisit: (SetupStep?) -> Unit,
    onDiagnostics: (() -> Unit)?,
    onConnectPort: ((Int) -> Unit)?,
    assistPairing: Boolean,
    assistAccessibility: Boolean,
    assistDeveloperOptions: Boolean,
    onManualDeveloperOptions: () -> Unit,
    onAskUsb: (() -> Unit)?,
) {
    val c = EzerTheme.colors
    val copy = PhoneSetupCopy.step(step)
    if (view.canConfirmAccessibility && step == SetupStep.Accessibility) {
        BodyText(S.settings.phoneStepA11yConfirmBody)
        StepActions(listOf(StepAction(PhoneSetupCopy.TURNED_ON_NEXT, "setup-confirm", true) { onConfirmStep(step) }))
        return
    }
    val actions = mutableListOf<StepAction>()
    var manualOpen by rememberSaveable(step) { mutableStateOf(false) }
    view.failure?.let { f ->
        val fc = PhoneSetupCopy.failure(f.reason)
        Column(Modifier.padding(top = 14.dp).fillMaxWidth().background(c.badSoft, EzerShapes.Chip).padding(horizontal = 12.dp, vertical = 9.dp)) {
            Text(fc.title, style = EzerType.BodyStrong, color = c.bad)
            Text(fc.body, Modifier.padding(top = 2.dp), style = EzerType.Caption, color = c.ink2)
        }
        if (f.fix != BuiltinShellFix.RunUsbCommand || !view.usbFallback) {
            actions += StepAction(PhoneSetupCopy.fixLabel(f.fix), "setup-fix", true) { onFailureFix(f.fix) }
        }
        if (view.phase == SetupPhase.Failed) onDiagnostics?.let { actions += StepAction(PhoneSetupCopy.DIAGNOSTICS, "setup-diagnostics-failed", false, it) }
    }
    view.suspect?.let { s ->
        Notice(PhoneSetupCopy.suspect(s), "setup-suspect")
        actions += StepAction(PhoneSetupCopy.goBackTo(s.step), "setup-suspect-back", view.failure == null) { onRevisit(s.step) }
    }
    val fixNotificationsFirst = step == SetupStep.PairingCode && view.needsNotifications && !view.autoRead
    if (step == SetupStep.PairingCode) {
        when (view.notifyIssue) {
            PairingNotifyIssue.NotificationsOff -> {
                Notice(PhoneSetupCopy.NEED_NOTIFICATIONS, null)
                actions += StepAction(PhoneSetupCopy.ALLOW_NOTIFICATIONS, "setup-notify-fix", fixNotificationsFirst, onAllowNotifications)
            }
            PairingNotifyIssue.ChannelOff -> {
                Notice(PhoneSetupCopy.PAIRING_CHANNEL_OFF, null)
                actions += StepAction(PhoneSetupCopy.OPEN_PAIRING_CHANNEL, "setup-notify-fix", fixNotificationsFirst, onOpenPairingChannel)
            }
            PairingNotifyIssue.NotHeadsUp -> if (!view.autoRead) {
                Notice(PhoneSetupCopy.PAIRING_LOWERED, "setup-pairing-lowered")
                actions += StepAction(PhoneSetupCopy.OPEN_HEADS_UP, "setup-pairing-lowered-open", false, onOpenPairingChannel)
            }
            null -> Unit
        }
        if (headsUpLowered && !view.needsNotifications) {
            Notice(PhoneSetupCopy.HEADS_UP_LOWERED, "setup-heads-up")
            actions += StepAction(PhoneSetupCopy.OPEN_HEADS_UP, "setup-heads-up-open", false, onOpenHeadsUp)
        }
    }

    val assistedDeveloper = assistDeveloperOptions && step == SetupStep.DeveloperOptions
    val a11y = step == SetupStep.Accessibility
    when {
        step == SetupStep.PairingCode && (assistPairing || view.autoRead) -> BodyText(
            if (assistPairing) S.settings.phoneStepPairAssistedBody else PhoneSetupCopy.AUTO_READ_HINT, "setup-pairing-hint",
        )
        step == SetupStep.PairingCode -> NotifyGuide()
        a11y && assistAccessibility -> BodyText(S.settings.phoneStepA11yAssistedBody)
        assistedDeveloper -> BodyText(S.settings.phoneStepDevAssistedBody)
        assistPairing && step == SetupStep.WirelessDebugging -> BodyText(S.settings.phoneStepWirelessAssistedBody)
        step == SetupStep.Connect && view.failure != null -> Unit
        else -> BodyText(copy.body)
    }
    if (step == SetupStep.PairingCode && view.portFound && !view.autoRead) {
        Text(PhoneSetupCopy.PORT_FOUND, Modifier.padding(top = 4.dp), style = EzerType.Caption, color = c.ok)
    }

    val skipFirst = a11y && !assistAccessibility
    if (skipFirst) actions += StepAction(PhoneSetupCopy.ACCESSIBILITY_SKIP, "setup-skip-a11y", true, onSkipAccessibility)
    val ownAction = copy.action
    if (view.failure == null && ownAction != null) {
        val action = when {
            assistedDeveloper -> S.settings.phoneStepDevAssistedAction
            assistPairing -> S.settings.phonePairAssistedAction
            else -> ownAction
        }
        actions += StepAction(action, "setup-action", !skipFirst && !fixNotificationsFirst) { onStepAction(step) }
        if (assistedDeveloper) actions += StepAction(PhoneSetupCopy.DEV_MANUAL, "setup-dev-manual", false, onManualDeveloperOptions)
    }
    if (a11y && view.showAppInfo) actions += StepAction(PhoneSetupCopy.APP_INFO, "setup-app-info", false, onAppInfo)
    if (a11y && !skipFirst) actions += StepAction(PhoneSetupCopy.ACCESSIBILITY_SKIP_MANUAL, "setup-skip-a11y", false, onSkipAccessibility)
    if (step in SetupFlowModel.CONFIRMABLE) actions += StepAction(PhoneSetupCopy.TURNED_ON_NEXT, "setup-confirm", false) { onConfirmStep(step) }
    if (step == SetupStep.PairingCode) actions += StepAction(PhoneSetupCopy.MANUAL_TOGGLE, "setup-manual", false) { manualOpen = !manualOpen }
    if (view.revisiting) actions += StepAction(PhoneSetupCopy.REVISIT_BACK, "setup-revisit-back", false) { onRevisit(null) }
    StepActions(actions)
    if (step == SetupStep.WirelessDebugging) onAskUsb?.let { AskLink(PhoneSetupCopy.USB_ASK, "setup-usb-ask", it) }

    if (step == SetupStep.PairingCode && manualOpen) ManualCode(askPort = !view.portFound, onSubmit = onSubmit)
    if (step == SetupStep.Connect && view.failure?.reason == BuiltinShellFailure.ConnectFailed) onConnectPort?.let { ConnectPort(it) }
    Trouble(PhoneSetupCopy.trouble(step, assistedDeveloper, view.autoRead))
}

@Composable
private fun BodyText(text: String, tag: String? = null) {
    Text(text, Modifier.padding(top = 14.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier), style = EzerType.Body, color = EzerTheme.colors.ink2)
}

@Composable
internal fun Notice(text: String, tag: String?) {
    Text(
        text,
        Modifier.padding(top = 8.dp).fillMaxWidth().background(EzerTheme.colors.warnSoft, EzerShapes.Chip)
            .padding(horizontal = 12.dp, vertical = 9.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier),
        style = EzerType.Caption, color = EzerTheme.colors.ink,
    )
}

/** The one thing to do now as wide as the page, the ways around it smaller below. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StepActions(actions: List<StepAction>) {
    if (actions.isEmpty()) return
    val primary = actions.firstOrNull { it.primary }
    val others = actions.filter { it !== primary }
    primary?.let { EzerButton(it.text, it.onClick, Modifier.padding(top = 16.dp).fillMaxWidth().testTag(it.tag), maxLines = 3) }
    if (others.isNotEmpty()) FlowRow(
        Modifier.padding(top = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        others.forEach { EzerButton(it.text, it.onClick, Modifier.testTag(it.tag), kind = ButtonKind.Tonal, size = ButtonSize.Medium, maxLines = 3) }
    }
}

@Composable
private fun AskLink(text: String, tag: String, onClick: () -> Unit) {
    val c = EzerTheme.colors
    Row(Modifier.padding(top = 10.dp).heightIn(min = 36.dp).clickable(onClick = onClick).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = EzerType.Caption, color = c.ink2)
        Spacer(Modifier.width(6.dp))
        RowChevron()
    }
}

@Composable
private fun Trouble(lines: List<String>) {
    if (lines.isEmpty()) return
    val c = EzerTheme.colors
    var open by rememberSaveable(lines) { mutableStateOf(false) }
    Text(
        PhoneSetupCopy.TROUBLE, Modifier.padding(top = 6.dp).clickable { open = !open }.padding(vertical = 4.dp).testTag("setup-trouble"),
        style = EzerType.Hint, color = c.ink3,
    )
    if (!open) return
    lines.forEach { Text("· $it", Modifier.padding(top = 2.dp), style = EzerType.Hint, color = c.ink2) }
}

@Composable
private fun ManualCode(askPort: Boolean, onSubmit: (String, Int?) -> Unit) {
    var code by rememberSaveable { mutableStateOf("") }
    var port by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    Text(PhoneSetupCopy.MANUAL_HINT, Modifier.padding(top = 4.dp), style = EzerType.Hint, color = EzerTheme.colors.ink3)
    EzerTextField(
        code, { code = it; error = null }, Modifier.fillMaxWidth().padding(top = 6.dp).keepsKeyboard().testTag("setup-code"),
        label = { Text(PhoneSetupCopy.CODE_LABEL) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
    )
    if (askPort) {
        EzerTextField(
            port, { port = it; error = null }, Modifier.fillMaxWidth().padding(top = 6.dp).keepsKeyboard().testTag("setup-port"),
            label = { Text(PhoneSetupCopy.PORT_LABEL) }, supportingText = { Text(PhoneSetupCopy.PORT_HINT) }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
    }
    error?.let { Text(it, Modifier.padding(top = 4.dp), style = EzerType.Hint, color = EzerTheme.colors.bad) }
    PillButton(PhoneSetupCopy.SUBMIT, primary = true, tag = "setup-submit") {
        val c = PairingCodeParser.normalize(code)
        val p = if (askPort && port.isNotBlank()) PairingCodeParser.port(port) else null
        error = when {
            c == null -> PhoneSetupCopy.CODE_INVALID
            askPort && port.isNotBlank() && p == null -> PhoneSetupCopy.PORT_INVALID
            else -> null
        }
        if (error == null && c != null) onSubmit(c, p)
    }
}

internal object ConnectPortInput {
    fun parse(text: String): Int? {
        val tail = text.substringAfterLast(':')
        val digits = tail.filterNot { it.isWhitespace() }
        return PairingCodeParser.port(digits)
    }
}

@Composable
private fun ConnectPort(onConnect: (Int) -> Unit) {
    var port by rememberSaveable { mutableStateOf("") }
    var invalid by remember { mutableStateOf(false) }
    EzerTextField(
        port, { port = it; invalid = false }, Modifier.fillMaxWidth().padding(top = 10.dp).keepsKeyboard().testTag("setup-connect-port"),
        label = { Text(PhoneSetupCopy.CONNECT_PORT_LABEL) },
        supportingText = { Text(if (invalid) PhoneSetupCopy.PORT_INVALID else PhoneSetupCopy.CONNECT_PORT_HINT, color = if (invalid) EzerTheme.colors.bad else EzerTheme.colors.ink3) },
        singleLine = true, isError = invalid,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
    PillButton(PhoneSetupCopy.CONNECT_PORT_SUBMIT, primary = false, tag = "setup-connect-port-submit") {
        val p = ConnectPortInput.parse(port)
        invalid = p == null
        if (p != null) onConnect(p)
    }
}

@Composable
internal fun WorkingLine(scanning: Boolean) {
    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CircularProgressIndicator(Modifier.size(14.dp), color = EzerTheme.colors.accent, strokeWidth = 2.dp)
        Text(
            if (scanning) PhoneSetupCopy.SCANNING_PORTS else PhoneSetupCopy.WORKING, Modifier.testTag("setup-working"),
            style = EzerType.Caption, color = EzerTheme.colors.ink2,
        )
    }
}

@Composable
private fun PillButton(text: String, primary: Boolean, tag: String? = null, onClick: () -> Unit) {
    EzerButton(
        text, onClick, Modifier.padding(top = 10.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier),
        kind = if (primary) ButtonKind.Primary else ButtonKind.Tonal, size = ButtonSize.Small,
    )
}
