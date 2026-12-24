package com.shlok.ezer.ui.gallery

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.shlok.ezer.contracts.ThemeAccent
import com.shlok.ezer.design.R
import com.shlok.ezer.ui.components.EzerSwitch
import com.shlok.ezer.ui.components.GroupCard
import com.shlok.ezer.ui.components.GroupLabel
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.PageScaffold
import com.shlok.ezer.ui.components.SelectChip
import com.shlok.ezer.ui.theme.EzerSpace
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design

@Composable
fun GalleryScreen(look: GalleryLook, onLook: (GalleryLook) -> Unit, onBack: () -> Unit) {
    PageScaffold(stringResource(R.string.gallery_title), onBack, scrollState = rememberScrollState()) {
        GroupCard {
            Toggle(S.design.galleryDark, look.dark, first = true) { onLook(look.copy(dark = it)) }
            Toggle(S.design.galleryLargeText, look.largeText) { onLook(look.copy(largeText = it)) }
            Toggle(S.design.galleryRtl, look.rightToLeft) { onLook(look.copy(rightToLeft = it)) }
            Toggle(S.design.galleryNoMotion, look.reduceMotion) { onLook(look.copy(reduceMotion = it)) }
            Toggle(S.design.galleryLongText, look.longText) { onLook(look.copy(longText = it)) }
        }
        GroupLabel(S.design.galleryAccent)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = EzerSpace.S8),
            horizontalArrangement = Arrangement.spacedBy(EzerSpace.S8),
        ) {
            ThemeAccent.entries.forEach { accent ->
                SelectChip(accent.name, selected = accent == look.accent, onClick = { onLook(look.copy(accent = accent)) }, small = true)
            }
        }
        GallerySection.entries.forEach { section ->
            GroupLabel(section.title())
            section.Content(look.longText)
        }
    }
}

@Composable
private fun Toggle(title: String, on: Boolean, first: Boolean = false, onChange: (Boolean) -> Unit) {
    ListRow(null, title, first = first, onClick = { onChange(!on) }) {
        EzerSwitch(on, onChange, Modifier.testTag("gallery-switch-$title"))
    }
}
