package com.shlok.ezer.ui.gallery

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.shlok.ezer.ui.theme.systemBarsFor

/** Shows every shared component. Debug builds only: this file is not compiled into any other build. */
class GalleryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val systemDark = isSystemInDarkTheme()
            var look by rememberSaveable(stateSaver = GalleryLook.Saver) { mutableStateOf(GalleryLook(dark = systemDark)) }
            LaunchedEffect(look.dark) { systemBarsFor(look.dark) }
            GalleryFrame(look) { GalleryScreen(look, { look = it }, onBack = ::finish) }
        }
    }
}
