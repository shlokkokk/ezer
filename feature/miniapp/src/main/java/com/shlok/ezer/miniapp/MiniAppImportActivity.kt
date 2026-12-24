package com.shlok.ezer.miniapp

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.PackageException
import com.shlok.ezer.core.miniapp.PackageProblem
import com.shlok.ezer.i18n.AppLanguage
import com.shlok.ezer.miniapp.ui.MiniAppImportScreen
import com.shlok.ezer.ui.components.EzerNoticeHost
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.animationsOff
import com.shlok.ezer.ui.theme.systemBarsFor

class MiniAppImportActivity : ComponentActivity() {
    private var handoffKey: String? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        handoffKey = intent.getStringExtra(EXTRA_HANDOFF)
        val handed = handoffKey?.let(MiniAppTransfer::handed)
        val uri = if (handoffKey == null) incoming(intent) else null
        val origin = handed?.origin ?: AppOrigin.Imported
        val load: suspend () -> Result<ByteArray> = when {
            handed != null -> { -> Result.success(handed.bytes) }
            uri != null -> { -> MiniAppTransfer.readBytes(this, uri) }
            else -> { -> Result.failure(PackageException("nothing to import", PackageProblem.Empty)) }
        }
        setContent {
            val appearance = com.shlok.ezer.settings.rememberAppearance()
            val dark = appearance.isDark(androidx.compose.foundation.isSystemInDarkTheme())
            LaunchedEffect(dark) { systemBarsFor(dark) }
            androidx.compose.runtime.CompositionLocalProvider(
                com.shlok.ezer.ui.theme.LocalLogoVersion provides com.shlok.ezer.settings.rememberLogoVersion(),
            ) {
                EzerTheme(appearance = appearance, dark = dark, reduceMotion = animationsOff(this)) {
                    Box(Modifier.fillMaxSize()) {
                        MiniAppImportScreen(origin, load, onBack = ::finish) { id ->
                            MiniAppActivity.open(this@MiniAppImportActivity, id)
                            finish()
                        }
                        EzerNoticeHost()
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing) handoffKey?.let(MiniAppTransfer::release)
        super.onDestroy()
    }

    
    private fun incoming(intent: Intent): Uri? = when (intent.action) {
        Intent.ACTION_VIEW -> intent.data
        Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        else -> intent.data
    }

    companion object {
        private const val EXTRA_HANDOFF = "handoff"

        
        fun openHanded(context: Context, key: String) {
            context.startActivity(Intent(context, MiniAppImportActivity::class.java).putExtra(EXTRA_HANDOFF, key))
        }

        
        fun openUri(context: Context, uri: Uri) {
            context.startActivity(
                Intent(context, MiniAppImportActivity::class.java).setAction(Intent.ACTION_VIEW).setData(uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            )
        }
    }
}
