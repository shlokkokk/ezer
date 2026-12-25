package com.shlok.ezer.task.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.shlok.ezer.core.person.Person
import com.shlok.ezer.core.person.PersonSearch
import com.shlok.ezer.core.trigger.PlanDraft
import com.shlok.ezer.platform.findActivity
import com.shlok.ezer.settings.PhoneContacts
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.task
import com.shlok.ezer.ui.components.BarIconButton
import com.shlok.ezer.ui.components.ConfirmDialog
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.EzerTextField
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.Question
import com.shlok.ezer.ui.components.keepsKeyboard
import com.shlok.ezer.ui.components.named
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerSize
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

/** Whom the plan writes to: chosen here, so that nothing is unclear when it runs and nobody is there to ask. */
@Composable
internal fun PlanPeopleField(draft: PlanDraft, asksFirst: Boolean, onChange: (PlanDraft) -> Unit) {
    val context = LocalContext.current
    val contacts = remember { PhoneContacts(context) }
    var allowed by remember { mutableStateOf(contacts.allowed) }
    var refused by rememberSaveable { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) { allowed = contacts.allowed; onPauseOrDispose {} }
    val people by produceState(emptyList<Person>(), allowed) { value = contacts.all() }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it; refused = !it }
    PlanPeople(draft, asksFirst, people, onChange, onAllow = {
        // Android shows its question only twice. After that only the settings of the phone help.
        if (refused && context.findActivity()?.shouldShowRequestPermissionRationale(Manifest.permission.READ_CONTACTS) == false) {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName)))
        } else launcher.launch(Manifest.permission.READ_CONTACTS)
    }.takeIf { !allowed })
}

/** [onAllow] is null when the contacts may be read. */
@Composable
internal fun PlanPeople(draft: PlanDraft, asksFirst: Boolean, contacts: List<Person>, onChange: (PlanDraft) -> Unit, onAllow: (() -> Unit)?) {
    val c = EzerTheme.colors
    var typed by rememberSaveable { mutableStateOf("") }
    /** The open name that is being settled. */
    var settling by rememberSaveable { mutableStateOf<String?>(null) }
    /** The name of somebody new, while the question about them is open. */
    var askAbout by rememberSaveable { mutableStateOf<String?>(null) }
    fun pick(p: Person) {
        // The yes was given for the people before. Whoever is new needs one of their own, right here and not while the plan runs.
        val askAgain = draft.sendsAllowed && p !in draft.people
        onChange(draft.copy(people = (draft.people + p).distinct(), openPeople = draft.openPeople - setOfNotNull(settling),
            sendsAllowed = draft.sendsAllowed && !askAgain))
        typed = ""; settling = null
        if (askAgain && asksFirst) askAbout = p.name.named()
    }
    askAbout?.let { name ->
        ConfirmDialog(
            Question(S.task.plansToAlsoTitle(name = name), S.task.plansToAlsoBody(name = name), S.task.plansToAlsoYes, tag = "plan-to-also-yes", danger = false),
            onConfirm = { askAbout = null; onChange(draft.copy(sendsAllowed = true)) }, onDismiss = { askAbout = null }, stay = S.task.plansToAlsoNo,
        )
    }
    GroupLabel(S.task.plansTo)
    GroupCard {
        draft.people.forEachIndexed { i, p ->
            PersonRow(p, "plan-to-$i") {
                BarIconButton(EzerIcons.XMark, S.task.plansToRemove(name = p.name), {
                    val left = draft.people - p
                    onChange(draft.copy(people = left, sendsAllowed = draft.sendsAllowed && left.isNotEmpty()))
                }, modifier = Modifier.testTag("plan-to-remove-$i"), tint = c.ink3, iconSize = EzerSize.TileIcon)
            }
        }
        draft.openPeople.forEachIndexed { i, name ->
            ListRow(
                EzerIcons.Person, name, first = i == 0 && draft.people.isEmpty(), detail = S.task.plansToChoose, detailColor = c.warn,
                onClick = { settling = name; typed = name }, modifier = Modifier.testTag("plan-to-open-$i"),
            ) {
                BarIconButton(EzerIcons.XMark, S.task.plansToRemove(name = name), { onChange(draft.copy(openPeople = draft.openPeople - name)) },
                    tint = c.ink3, iconSize = EzerSize.TileIcon)
            }
        }
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            EzerTextField(
                value = typed, onValueChange = { typed = it.take(NAME_MAX); if (it.isBlank()) settling = null },
                modifier = Modifier.fillMaxWidth().testTag("plan-to-input").keepsKeyboard(),
                label = { Text(S.task.plansToHint) }, singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, autoCorrectEnabled = false),
            )
        }
        val found = remember(typed, contacts, draft.people) { PersonSearch.closest(typed, contacts).filterNot { it in draft.people } }
        val number = PersonSearch.number(typed)?.takeIf { n -> found.none { it.has(n.name) } && draft.people.none { it.has(n.name) } }
        (found + listOfNotNull(number)).forEachIndexed { i, p -> PersonRow(p, "plan-to-found-$i", onClick = { pick(p) }) }
        if (onAllow != null) {
            ListRow(EzerIcons.Lock, S.task.plansToAllow, S.task.plansToAllowSub, onClick = onAllow, modifier = Modifier.testTag("plan-to-allow"))
        } else if (typed.isNotBlank() && found.isEmpty() && number == null) {
            Text(S.task.plansToNobody, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp).testTag("plan-to-nobody"), style = EzerType.Caption, color = c.ink3)
        }
        if (asksFirst && draft.people.isNotEmpty()) {
            ListRow(null, S.task.plansToAlways, S.task.plansToAlwaysSub) {
                EzerSwitch(draft.sendsAllowed, { onChange(draft.copy(sendsAllowed = it)) }, Modifier.testTag("plan-to-always"))
            }
        }
    }
    FooterNote(S.task.plansToFoot)
}

private const val NAME_MAX = 80

@Composable
private fun PersonRow(person: Person, tag: String, onClick: (() -> Unit)? = null, trailing: @Composable () -> Unit = {}) {
    val c = EzerTheme.colors
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = EzerSize.RowMin).padding(horizontal = EzerTheme.rowInset, vertical = 8.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PersonPhoto(person)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(person.name, style = EzerType.Body, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            person.numbers.firstOrNull()?.takeIf { it != person.name }?.let { Text(it, style = EzerType.Caption, color = c.ink3, maxLines = 1) }
        }
        trailing()
    }
}

@Composable
private fun PersonPhoto(person: Person) {
    val c = EzerTheme.colors
    val context = LocalContext.current
    val photo by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, person.contact) { value = PhoneContacts(context).photo(person)?.asImageBitmap() }
    Box(Modifier.size(36.dp).clip(CircleShape).background(c.fill), contentAlignment = Alignment.Center) {
        Text(person.name.firstOrNull(Char::isLetter)?.uppercase() ?: "#", style = EzerType.Body, color = c.ink2)
        photo?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}
