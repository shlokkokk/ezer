package com.shlok.ezer.chat.ui

import com.shlok.ezer.ui.components.popsIn
import com.shlok.ezer.ui.components.PopupLeaves
import com.shlok.ezer.ui.components.rememberLoaded
import com.shlok.ezer.ui.components.LoadedContent
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Alignment
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.shlok.ezer.ui.components.PageBackground
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.EmptyNote
import com.shlok.ezer.ui.components.TopBar
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.ui.theme.EzerRadius
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.chat

@Composable
fun SourceScreen(vm: SourceViewModel, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val loaded = rememberLoaded(vm) { vm.load() }
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val c = EzerTheme.colors
    PageBackground {
        Column(Modifier.fillMaxSize()) {
            TopBar(S.chat.sourceLabel, left = EzerIcons.Back, leftLabel = S.design.back, onLeft = onBack)
            LoadedContent(loaded) { source ->
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = EzerTheme.rowInset, end = EzerTheme.rowInset, top = 8.dp, bottom = bottom + 16.dp),
                ) {
                    source.legacyText?.takeIf(String::isNotBlank)?.let { legacy ->
                        item("legacy") { GroupCard { Text(legacy, Modifier.padding(horizontal = EzerTheme.rowInset, vertical = 16.dp), style = EzerType.Body, color = c.ink) } }
                    }
                    source.entries.forEachIndexed { index, entry ->
                        item("source-$index") {
                            GroupCard {
                                Column(Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 14.dp)) {
                                    Text(
                                        listOfNotNull(S.design.stepNumber(number = entry.step), entry.place, entry.title).joinToString(" · "),
                                        style = EzerType.BodyStrong, color = c.ink,
                                    )
                                    if (entry.screenshots.isEmpty()) {
                                        entry.text?.let { Text(it, Modifier.padding(top = 6.dp), style = EzerType.Caption, color = c.ink2) }
                                    }
                                    entry.screenshots.forEach { id -> SourceShot(vm, id) }
                                }
                            }
                        }
                    }
                    if (source.legacyText.isNullOrBlank() && source.entries.isEmpty()) {
                        item("empty") { EmptyNote(S.chat.sourceNone) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceShot(vm: SourceViewModel, id: Int) {
    val image by produceState<ImageBitmap?>(null, vm, id) {
        value = withContext(Dispatchers.IO) { vm.screen(id)?.let { BitmapFactory.decodeFile(it.path) }?.asImageBitmap() }
    }
    var zoomed by remember { mutableStateOf(false) }
    image?.let {
        Image(it, S.chat.sourceImage, Modifier.fillMaxWidth().padding(top = 10.dp).clip(EzerShapes.Chip)
            .clickable(onClickLabel = S.chat.zoomIn) { zoomed = true },
            contentScale = ContentScale.FillWidth)
        if (zoomed) ZoomedShot(it) { zoomed = false }
    }
}

@Composable
private fun ZoomedShot(image: ImageBitmap, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        PopupLeaves()
        Box(
            Modifier.popsIn().fillMaxSize().background(Color.Black).clickable(onClickLabel = S.design.collapse, onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            Image(image, S.chat.sourceImage, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
    }
}
