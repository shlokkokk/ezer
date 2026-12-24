package com.shlok.ezer.ui.viewer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import com.shlok.ezer.i18n.AppLanguage
import com.shlok.ezer.platform.FileViewer
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.shlok.ezer.ui.components.EzerNoticeHost
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.animationsOff
import com.shlok.ezer.ui.theme.systemBarsFor

class FileViewerActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val uri = intent.data
        if (uri == null) { finish(); return }
        val name = intent.getStringExtra(EXTRA_NAME) ?: uri.lastPathSegment.orEmpty()
        val kind = FileViewer.kindOf(this, uri, name)
        setContent {
            val appearance = com.shlok.ezer.settings.rememberAppearance()
            val dark = appearance.isDark(androidx.compose.foundation.isSystemInDarkTheme())
            androidx.compose.runtime.LaunchedEffect(dark) { systemBarsFor(dark) }
            androidx.compose.runtime.CompositionLocalProvider(
                com.shlok.ezer.ui.theme.LocalLogoVersion provides com.shlok.ezer.settings.rememberLogoVersion(),
            ) {
                EzerTheme(appearance = appearance, dark = dark, reduceMotion = animationsOff(this)) {
                    Box(Modifier.fillMaxSize()) {
                        com.shlok.ezer.ui.AdaptiveWindow {
                            FileViewerScreen(uri, name, kind, onBack = ::finish)
                        }
                        EzerNoticeHost()
                    }
                }
            }
        }
    }

    companion object {
        const val EXTRA_NAME = FileViewer.EXTRA_NAME
    }
}
