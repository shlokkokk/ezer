package com.shlok.ezer.about.ui

import android.app.Application
import android.content.ClipData
import com.shlok.ezer.ui.components.EzerSheet
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.shlok.ezer.about.Diagnostics
import com.shlok.ezer.diag.CrashGuard
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.diag.LogZip
import com.shlok.ezer.ui.components.ButtonKind
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.components.showNotice
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.ui.theme.EzerRadius
import com.shlok.ezer.ui.theme.EzerShapes
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.shlok.ezer.about.ui.AboutCopy

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticsSheet(load: () -> String, onDismiss: () -> Unit) {
    val c = EzerTheme.colors
    val context = LocalContext.current
    val text by produceState<String?>(null) {
        value = withContext(Dispatchers.IO) {
            runCatching(load).getOrElse { Diagnostics.sanitize("${Diagnostics.HEADER}\n(failed to collect: ${it.javaClass.simpleName})\n") }
        }
    }
    EzerSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = EzerTheme.rowInset, end = EzerTheme.rowInset, bottom = 16.dp).testTag("diagnostics-sheet")) {
            Text(AboutCopy.DIAGNOSTICS_TITLE, style = EzerType.Title, color = c.ink)
            Text(AboutCopy.DIAGNOSTICS_NOTE, Modifier.padding(top = 2.dp), style = EzerType.Caption, color = c.ink3)
            Box(
                Modifier.padding(top = 12.dp).fillMaxWidth().heightIn(min = 120.dp, max = 360.dp)
                    .background(c.fill, EzerShapes.Chip).verticalScroll(rememberScrollState())
                    .horizontalScroll(rememberScrollState()).padding(12.dp),
            ) {
                Text(
                    text ?: AboutCopy.DIAGNOSTICS_LOADING, Modifier.testTag("diagnostics-text"),
                    fontFamily = FontFamily.Monospace, style = EzerType.Hint, color = if (text == null) c.ink3 else c.ink2,
                )
            }
            Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val ready = text != null
                EzerButton(
                    AboutCopy.DIAGNOSTICS_COPY, { text?.let { copyDiagnostics(context, it) } },
                    Modifier.weight(1f).testTag("diagnostics-copy"), enabled = ready,
                )
                EzerButton(
                    AboutCopy.DIAGNOSTICS_SHARE, { text?.let { shareDiagnostics(context, it) } },
                    Modifier.weight(1f).testTag("diagnostics-share"), kind = ButtonKind.Tonal, enabled = ready,
                )
            }
            val scope = rememberCoroutineScope()
            var packing by remember { mutableStateOf(false) }
            EzerButton(
                AboutCopy.DIAGNOSTICS_LOG_SHARE,
                {
                    packing = true
                    scope.launch {
                        shareLog(context, text)
                        packing = false
                    }
                },
                Modifier.padding(top = 10.dp).fillMaxWidth().testTag("diagnostics-log"), kind = ButtonKind.Tonal, enabled = text != null && !packing,
            )
            Text(AboutCopy.DIAGNOSTICS_LOG_NOTE, Modifier.padding(top = 6.dp), style = EzerType.Caption, color = c.ink3)
        }
    }
}

private suspend fun shareLog(context: Context, diagnostics: String?) {
    val uri = withContext(Dispatchers.IO) {
        runCatching {
            EzerLog.flush()
            EzerLog.snapshotLogcat(LOGCAT_LINES)
            val crashes = CrashGuard.records(context.applicationContext as Application).list().map { it.file }
            val file = File(File(context.cacheDir, "report-share").apply { mkdirs() }, "Ezer-log.zip")
            file.outputStream().use { LogZip.write(it, diagnostics, EzerLog.files(), crashes) }
            FileProvider.getUriForFile(context, "${context.packageName}.reportfiles", file)
        }.onFailure { EzerLog.w("EzerDiagnostics", "could not put the log together", it) }.getOrNull()
    }
    val shown = uri != null && runCatching {
        val send = Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newUri(context.contentResolver, "", uri)
        context.startActivity(Intent.createChooser(send, AboutCopy.DIAGNOSTICS_LOG_SHARE))
    }.isSuccess
    if (!shown) context.showNotice(AboutCopy.DIAGNOSTICS_LOG_FAILED, long = true)
}

private const val LOGCAT_LINES = 3_000

private fun copyDiagnostics(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(Diagnostics.HEADER, text))
    context.showNotice(AboutCopy.DIAGNOSTICS_COPIED)
}

private fun shareDiagnostics(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    runCatching { context.startActivity(Intent.createChooser(send, AboutCopy.DIAGNOSTICS_TITLE)) }
}
