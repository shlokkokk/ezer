package com.shlok.ezer.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.layout.ParentDataModifier
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.ParentDataModifierNode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

@Composable
fun EzerTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = LocalTextStyle.current,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    prefix: (@Composable () -> Unit)? = null,
    suffix: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    secret: Boolean = false,
) {
    var tfv by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(TextFieldValue(value)) }
    if (tfv.text != value) tfv = tfv.copy(text = value, selection = androidx.compose.ui.text.TextRange(value.length))
    EzerTextField(tfv, { tfv = it; if (it.text != value) onValueChange(it.text) }, modifier, enabled, readOnly, textStyle, label, placeholder,
        leadingIcon, trailingIcon, prefix, suffix, supportingText, isError, visualTransformation, keyboardOptions, keyboardActions,
        singleLine, maxLines, minLines, secret)
}

@Composable
fun EzerTextField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = LocalTextStyle.current,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    prefix: (@Composable () -> Unit)? = null,
    suffix: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    secret: Boolean = false,
) {
    val c = EzerTheme.colors
    val reveal = rememberReveal(saved = secret && remember { value.text.isNotEmpty() })
    val revealed = reveal.shown
    val visual = if (secret && !revealed) PasswordVisualTransformation() else visualTransformation
    val keyboard = if (secret && keyboardOptions.keyboardType == KeyboardType.Unspecified) {
        keyboardOptions.copy(keyboardType = KeyboardType.Password, autoCorrectEnabled = false)
    } else keyboardOptions
    val trailing: (@Composable () -> Unit)? = if (!secret) trailingIcon else ({
        Row(verticalAlignment = Alignment.CenterVertically) {
            trailingIcon?.invoke()
            SecretToggle(revealed, reveal::toggle, enabled = enabled)
        }
    })
    val reduce = EzerTheme.reduceMotion
    val touch = remember { MutableInteractionSource() }
    val writing by touch.collectIsFocusedAsState()
    val labelColor by animateColorAsState(if (isError) c.bad else c.ink2, EzerMotion.switch(reduce), label = "tf-label")
    val supportColor by animateColorAsState(if (isError) c.bad else c.ink3, EzerMotion.switch(reduce), label = "tf-support")
    val base = EzerType.Body.merge(textStyle).let { it.copy(color = it.color.takeOrElse { c.ink }) }
    val (outer, field) = remember(modifier) { modifier.splitPlace() }
    Column(outer.alpha(if (enabled) 1f else 0.5f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BasicTextField(
            value, onValueChange, field.fillMaxWidth(),
            enabled = enabled, readOnly = readOnly, textStyle = base,
            keyboardOptions = keyboard, keyboardActions = keyboardActions,
            singleLine = singleLine, maxLines = maxLines, minLines = minLines, interactionSource = touch,
            visualTransformation = visual, cursorBrush = SolidColor(c.accent),
            // The label is a part of the field, so a screen reader says it and a tap on it opens the keyboard.
            decorationBox = { inner -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (label != null) CompositionLocalProvider(LocalContentColor provides labelColor, LocalTextStyle provides EzerType.Label) {
                    label()
                }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .fieldBox(writing, isError)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val adorn: @Composable (@Composable () -> Unit) -> Unit = { slot ->
                        CompositionLocalProvider(LocalContentColor provides c.ink3, LocalTextStyle provides base.copy(color = c.ink3)) { slot() }
                    }
                    leadingIcon?.let { adorn(it) }
                    prefix?.let { adorn(it) }
                    Box(Modifier.weight(1f)) {
                        if (value.text.isEmpty() && placeholder != null) adorn(placeholder)
                        inner()
                    }
                    suffix?.let { adorn(it) }
                    trailing?.let { adorn(it) }
                }
            } },
        )
        AnimatedVisibility(
            visible = supportingText != null,
            enter = if (reduce) EnterTransition.None else expandVertically(tween(EzerMotion.SWITCH_MS, easing = EzerMotion.Decelerate)) + fadeIn(tween(EzerMotion.SWITCH_MS, easing = EzerMotion.Decelerate)),
            exit = if (reduce) ExitTransition.None else shrinkVertically(tween(EzerMotion.PAGE_MS, easing = EzerMotion.Decelerate)) + fadeOut(tween(EzerMotion.SWITCH_MS, easing = EzerMotion.Decelerate)),
        ) {
            if (supportingText != null) {
                CompositionLocalProvider(LocalContentColor provides supportColor, LocalTextStyle provides EzerType.Hint) {
                    supportingText()
                }
            }
        }
    }
}

/** Place and size are for all of it, with label and note. The rest, such as a tag or the focus, is for the field alone. */
private fun Modifier.splitPlace(): Pair<Modifier, Modifier> =
    foldIn(Modifier as Modifier to Modifier as Modifier) { (outer, field), e ->
        val node = (e as? ModifierNodeElement<*>)?.create()
        if (e is ParentDataModifier || node is ParentDataModifierNode || node is LayoutModifierNode) outer.then(e) to field
        else outer to field.then(e)
    }

@Composable
fun SecretToggle(revealed: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val label = (if (revealed) S.design.hide else S.design.show)
    Box(
        modifier.size(32.dp).clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onToggle),
        contentAlignment = Alignment.Center,
    ) {
        Icon(if (revealed) EzerIcons.EyeOff else EzerIcons.Eye, label, Modifier.size(18.dp), tint = EzerTheme.colors.ink3)
    }
}

/** An empty field shows its hint as a text of its own, so a screen reader needs it as the name of the field. */
fun Modifier.nameWhenEmpty(value: CharSequence, hint: String): Modifier =
    if (value.isEmpty()) semantics { contentDescription = hint } else this

/** What a screen reader calls a field without a label of its own, for example the only one in a dialog. */
fun Modifier.fieldName(name: String): Modifier = semantics { contentDescription = name }
