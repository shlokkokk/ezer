package com.shlok.ezer.chat.ui

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.chat
import com.shlok.ezer.strings.design
import com.shlok.ezer.ui.components.EmptyNote
import com.shlok.ezer.ui.components.FooterNote
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.LazyPage
import com.shlok.ezer.ui.components.LoadingNote
import com.shlok.ezer.ui.components.Screenshot
import com.shlok.ezer.ui.components.Unfold
import com.shlok.ezer.ui.components.arrives
import com.shlok.ezer.ui.components.rememberLoaded
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What a task saw before it answered: each screen with a picture of it, and the text of what was read without one. */
@Composable
fun SourceScreen(vm: SourceViewModel, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val loaded = rememberLoaded(vm) { vm.load() }
    val source = loaded.value
    val c = EzerTheme.colors
    LazyPage(S.design.proofTitle, onBack, rememberLazyListState()) {
        if (source == null) {
            item("loading") { LoadingNote() }
            return@LazyPage
        }
        if (source.legacyText.isNullOrBlank() && source.entries.isEmpty()) {
            item("empty") { EmptyNote(S.chat.sourceNone) }
            return@LazyPage
        }
        item("note") { FooterNote(S.chat.sourceNote, Modifier.arrives()) }
        source.legacyText?.takeIf(String::isNotBlank)?.let { legacy ->
            item("legacy") { GroupCard { Text(legacy, Modifier.arrives().padding(horizontal = EzerTheme.rowInset, vertical = 16.dp), style = EzerType.Body, color = c.ink) } }
        }
        // One picture may use most of the page. Of several, the next one should already peek in.
        val share = if (source.entries.sumOf { it.screenshots.size } == 1) 0.62f else 0.5f
        source.entries.forEachIndexed { index, entry ->
            item("source-$index") {
                GroupCard {
                    Column(Modifier.arrives().fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 8.dp)) {
                        Text(
                            listOfNotNull(S.design.stepNumber(number = entry.step), entry.place, entry.title).joinToString(" · "),
                            style = EzerType.BodyStrong, color = c.ink,
                        )
                        if (entry.screenshots.isEmpty()) {
                            entry.text?.let { Text(it, Modifier.padding(top = 6.dp), style = EzerType.Caption, color = c.ink2) }
                        }
                        entry.screenshots.forEach { id -> SourceShot(vm, id, share) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceShot(vm: SourceViewModel, id: Int, share: Float) {
    val image by produceState<ImageBitmap?>(null, vm, id) {
        value = withContext(Dispatchers.IO) { vm.screen(id)?.let { BitmapFactory.decodeFile(it.path) }?.asImageBitmap() }
    }
    Unfold(image != null) {
        image?.let { Screenshot(it, S.chat.sourceImage, Modifier.padding(top = 12.dp), maxShare = share) }
    }
}
