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

@Composable
fun GalleryScreen(look: GalleryLook, onLook: (GalleryLook) -> Unit, onBack: () -> Unit) {
    PageScaffold(stringResource(R.string.gallery_title), onBack, scrollState = rememberScrollState()) {
        GroupCard {
            Toggle(R.string.gallery_dark, look.dark, first = true) { onLook(look.copy(dark = it)) }
            Toggle(R.string.gallery_large_text, look.largeText) { onLook(look.copy(largeText = it)) }
            Toggle(R.string.gallery_rtl, look.rightToLeft) { onLook(look.copy(rightToLeft = it)) }
            Toggle(R.string.gallery_no_motion, look.reduceMotion) { onLook(look.copy(reduceMotion = it)) }
            Toggle(R.string.gallery_long_text, look.longText) { onLook(look.copy(longText = it)) }
        }
        GroupLabel(stringResource(R.string.gallery_accent))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = EzerSpace.S8),
            horizontalArrangement = Arrangement.spacedBy(EzerSpace.S8),
        ) {
            ThemeAccent.entries.forEach { accent ->
                SelectChip(accent.name, selected = accent == look.accent, onClick = { onLook(look.copy(accent = accent)) }, small = true)
            }
        }
        GallerySection.entries.forEach { section ->
            GroupLabel(stringResource(section.title))
            section.Content(look.longText)
        }
    }
}

@Composable
private fun Toggle(title: Int, on: Boolean, first: Boolean = false, onChange: (Boolean) -> Unit) {
    ListRow(null, stringResource(title), first = first, onClick = { onChange(!on) }) {
        EzerSwitch(on, onChange, Modifier.testTag("gallery-switch-$title"))
    }
}
