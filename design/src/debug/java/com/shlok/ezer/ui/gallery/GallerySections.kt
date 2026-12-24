package com.shlok.ezer.ui.gallery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.shlok.ezer.ui.MarkdownText
import com.shlok.ezer.ui.QrCodeImage
import com.shlok.ezer.ui.components.ActionSheet
import com.shlok.ezer.ui.components.BarIconButton
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.ButtonSize
import com.shlok.ezer.ui.components.CapabilityTag
import com.shlok.ezer.ui.components.DetailNote
import com.shlok.ezer.ui.components.EmptyNote
import com.shlok.ezer.ui.components.ErrorNote
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EzerLogo
import com.shlok.ezer.ui.components.EzerSheet
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.EzerTextField
import com.shlok.ezer.ui.components.FoldRow
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.InputRow
import com.shlok.ezer.ui.components.Link
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.LoadingNote
import com.shlok.ezer.ui.components.NoticeBanner
import com.shlok.ezer.ui.components.NoticePill
import com.shlok.ezer.ui.components.PageIntro
import com.shlok.ezer.ui.components.PillTone
import com.shlok.ezer.ui.components.ProgressDots
import com.shlok.ezer.ui.components.RadioRow
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.components.RowValue
import com.shlok.ezer.ui.components.SearchField
import com.shlok.ezer.ui.components.SegmentedControl
import com.shlok.ezer.ui.components.SelectChip
import com.shlok.ezer.ui.components.SheetAction
import com.shlok.ezer.ui.components.StateCard
import com.shlok.ezer.ui.components.StatusPill
import com.shlok.ezer.ui.components.StepItem
import com.shlok.ezer.ui.components.StepState
import com.shlok.ezer.ui.components.TagTone
import com.shlok.ezer.ui.components.TileTone
import com.shlok.ezer.ui.components.UpdateDot
import com.shlok.ezer.ui.components.ValueTone
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerSpace
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design

/** The parts of the gallery. Each one is also a snapshot, so a new shared component belongs in one of them. */
enum class GallerySection(val title: () -> String, private val body: @Composable (long: Boolean) -> Unit) {
    Buttons(S.design::galleryButtons, { Buttons(it) }),
    Controls(S.design::galleryControls, { Controls(it) }),
    Rows(S.design::galleryRows, { Rows(it) }),
    States(S.design::galleryStates, { States(it) }),
    Fields(S.design::galleryFields, { Fields(it) }),
    Steps(S.design::gallerySteps, { Steps(it) }),
    Texts(S.design::galleryText, { Texts(it) }),
    Overlays(S.design::galleryOverlays, { Overlays(it) });

    @Composable
    fun Content(long: Boolean) = Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(EzerSpace.S8)) { body(long) }
}

@Composable
private fun sample(long: Boolean) = (if (long) S.design.gallerySampleLong else S.design.gallerySample)

@Composable
private fun sampleNote(long: Boolean) = (if (long) S.design.gallerySampleSubLong else S.design.gallerySampleSub)

@Composable
private fun Buttons(long: Boolean) {
    val text = sample(long)
    ButtonKind.entries.forEach { kind -> EzerButton(text, {}, Modifier.fillMaxWidth(), kind = kind) }
    EzerButton(S.design.galleryDisabled, {}, Modifier.fillMaxWidth(), enabled = false)
    ButtonSize.entries.forEach { size -> EzerButton(text, {}, size = size) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        BarIconButton(EzerIcons.Search, text, {})
        BarIconButton(EzerIcons.Bell, text, {}, badge = true)
        BarIconButton(EzerIcons.Trash, text, {}, enabled = false)
        Link(text, {})
    }
}

@Composable
private fun Controls(long: Boolean) {
    val text = sample(long)
    var segment by remember { mutableIntStateOf(0) }
    SegmentedControl(listOf(text, S.design.galleryOn, S.design.galleryDisabled), segment, { segment = it })
    Row(horizontalArrangement = Arrangement.spacedBy(EzerSpace.S8), verticalAlignment = Alignment.CenterVertically) {
        EzerSwitch(true, {})
        EzerSwitch(false, {})
        EzerSwitch(true, {}, enabled = false)
        EzerSwitch(false, {}, enabled = false)
        UpdateDot()
    }
    SelectChip(text, selected = true, onClick = {})
    SelectChip(text, selected = false, onClick = {}, small = true)
    SelectChip(text, selected = false, onClick = {}, enabled = false)
    PillTone.entries.forEach { StatusPill(text, it) }
    TagTone.entries.forEach { CapabilityTag(text, it) }
    ProgressDots(count = 5, current = 2)
}

@Composable
private fun Rows(long: Boolean) {
    val text = sample(long)
    val note = sampleNote(long)
    var open by remember { mutableStateOf(true) }
    var picked by remember { mutableIntStateOf(0) }
    GroupCard {
        TileTone.entries.forEachIndexed { i, tone -> ListRow(EzerIcons.Message, text, note, first = i == 0, tone = tone, onClick = {}) { RowChevron() } }
    }
    GroupCard {
        ValueTone.entries.forEachIndexed { i, tone -> ListRow(null, text, first = i == 0) { RowValue(S.design.galleryOn, tone) } }
    }
    GroupCard {
        repeat(2) { i -> RadioRow(text, selected = picked == i, onClick = { picked = i }, subtitle = note, first = i == 0) }
        RadioRow(S.design.galleryDisabled, selected = false, onClick = {}, enabled = false)
    }
    GroupCard {
        FoldRow(text, open, { open = !open }, icon = EzerIcons.Gear, subtitle = note, first = true) { FooterNote(note) }
    }
    FooterNote(note)
}

@Composable
private fun States(long: Boolean) {
    val error = S.design.galleryError
    LoadingNote(S.design.galleryLoading)
    EmptyNote(S.design.galleryEmpty)
    ErrorNote(error, onRetry = {})
    TileTone.entries.forEach { NoticeBanner(sampleNote(long), tone = it) }
    NoticePill(sampleNote(long))
    StateCard(EzerIcons.Wifi, sample(long), sampleNote(long), TileTone.Ok) { RowChevron() }
    DetailNote(sample(long), error)
}

@Composable
private fun Fields(long: Boolean) {
    var text by remember { mutableStateOf("") }
    val hint = sample(long)
    EzerTextField(text, { text = it }, Modifier.fillMaxWidth(), placeholder = { Text(hint) })
    EzerTextField(hint, {}, Modifier.fillMaxWidth(), isError = true, supportingText = { Text(S.design.galleryError) })
    EzerTextField(hint, {}, Modifier.fillMaxWidth(), enabled = false)
    SearchField(text, { text = it }, hint)
    GroupCard {
        InputRow(S.design.galleryOn, text, { text = it }, hint, first = true)
        InputRow(S.design.galleryDisabled, hint, {}, hint, secret = true)
    }
}

@Composable
private fun Steps(long: Boolean) {
    val states = StepState.entries
    GroupCard(Modifier.fillMaxWidth()) {
        states.forEachIndexed { i, state ->
            StepItem(state, first = i == 0, last = i == states.lastIndex, Modifier.padding(horizontal = EzerSpace.S16)) {
                Text(sample(long), Modifier.padding(vertical = EzerSpace.S8), style = EzerType.Body, color = EzerTheme.colors.ink)
            }
        }
    }
}

@Composable
private fun Texts(long: Boolean) {
    PageIntro(sampleNote(long))
    MarkdownText(S.design.galleryMarkdown, EzerType.Body.copy(color = EzerTheme.colors.ink))
    Row(horizontalArrangement = Arrangement.spacedBy(EzerSpace.S16), verticalAlignment = Alignment.CenterVertically) {
        EzerLogo(56.dp)
        QrCodeImage("https://example.com", sample(long), Modifier.size(96.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Overlays(long: Boolean) {
    var shown by remember { mutableStateOf<Overlay?>(null) }
    val close = { shown = null }
    EzerButton(S.design.galleryOpenDialog, { shown = Overlay.Dialog }, Modifier.fillMaxWidth(), ButtonKind.Secondary)
    EzerButton(S.design.galleryOpenSheet, { shown = Overlay.Sheet }, Modifier.fillMaxWidth(), ButtonKind.Secondary)
    EzerButton(S.design.galleryOpenMenu, { shown = Overlay.Menu }, Modifier.fillMaxWidth(), ButtonKind.Secondary)
    val text = sample(long)
    when (shown) {
        Overlay.Dialog -> EzerDialog(
            close,
            title = { Text(text) },
            text = { Text(sampleNote(long)) },
            confirmButton = { EzerButton(S.design.galleryOn, close) },
        )
        Overlay.Sheet -> EzerSheet(close) { Rows(long) }
        Overlay.Menu -> ActionSheet(
            text,
            listOf(SheetAction(text, EzerIcons.Copy) {}, SheetAction(S.design.galleryDisabled, EzerIcons.Trash, destructive = true) {}),
            onDismiss = close,
        )
        null -> Unit
    }
}

private enum class Overlay { Dialog, Sheet, Menu }
