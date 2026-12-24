package com.shlok.ezer.task.ui

import android.content.ClipData
import com.shlok.ezer.ui.components.EzerDialog
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.TransactionTooLargeException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.shlok.ezer.ui.components.showNotice
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.ui.theme.EzerRadius
import com.shlok.ezer.ui.theme.EzerShapes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.task

@Composable
internal fun ReportExportMenu(runId: String, report: TaskReport?) {
    val context = LocalContext.current
    val scope = LocalLifecycleOwner.current.lifecycleScope
    var open by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    var choosingShare by remember { mutableStateOf(false) }
    fun save(uri: Uri?, format: TaskReportExport.Format) {
        if (uri == null || report == null) return
        saving = true
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    (context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("No destination")).use {
                        TaskReportExport.write(report, format, it)
                    }
                    true
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { false }
            }
            saving = false
            context.showNotice(if (ok) S.task.reportSaved else S.task.reportSaveFailed, long = true)
        }
    }
    val resources = androidx.compose.ui.platform.LocalResources.current
    fun copy(text: String) {
        context.getSystemService(ClipboardManager::class.java)
            ?.setPrimaryClip(ClipData.newPlainText(S.task.reportTitle, text))
        context.showNotice(S.task.reportCopied)
    }
    fun shareText(text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        try {
            context.startActivity(Intent.createChooser(send, S.task.reportTitle))
        } catch (_: TransactionTooLargeException) {
            context.showNotice(S.task.reportShareTooLong, long = true)
        } catch (_: Exception) {
            context.showNotice(S.task.reportShareFailed, long = true)
        }
    }
    fun shareFile(format: TaskReportExport.Format) {
        val r = report ?: return
        sharing = true
        scope.launch {
            val uri = withContext(Dispatchers.IO) {
                try {
                    val dir = File(context.cacheDir, "report-share").apply { mkdirs() }
                    var file = File(dir, "Ezer-$runId.${format.extension}")
                    if (file.exists()) file = File(dir, "Ezer-$runId-${System.currentTimeMillis()}.${format.extension}")
                    file.outputStream().use { TaskReportExport.write(r, format, it) }
                    FileProvider.getUriForFile(context, "${context.packageName}.reportfiles", file)
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
            }
            sharing = false
            if (uri == null) {
                context.showNotice(S.task.reportShareFailed, long = true)
                return@launch
            }
            val send = Intent(Intent.ACTION_SEND).setType(format.mime).putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            send.clipData = ClipData.newUri(context.contentResolver, "", uri)
            try {
                context.startActivity(Intent.createChooser(send, S.task.reportTitle))
            } catch (_: Exception) {
                context.showNotice(S.task.reportShareFailed, long = true)
            }
        }
    }
    val md = rememberLauncherForActivityResult(CreateDocument(TaskReportExport.Format.Markdown.mime)) { save(it, TaskReportExport.Format.Markdown) }
    val word = rememberLauncherForActivityResult(CreateDocument(TaskReportExport.Format.Word.mime)) { save(it, TaskReportExport.Format.Word) }
    val txt = rememberLauncherForActivityResult(CreateDocument(TaskReportExport.Format.Text.mime)) { save(it, TaskReportExport.Format.Text) }
    Box {
        TextButton({ open = true }, enabled = report != null && !saving && !sharing) { Text(S.task.reportExport, style = EzerType.Caption) }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(text = { Text(S.task.reportCopyMarkdown) }, onClick = {
                open = false
                report?.let { copy(TaskReportExport.markdown(it)) }
            }, modifier = Modifier.testTag("report-copy-markdown"))
            DropdownMenuItem(text = { Text(S.task.reportCopyText) }, onClick = {
                open = false
                report?.let { copy(TaskReportExport.text(it)) }
            }, modifier = Modifier.testTag("report-copy-text"))
            DropdownMenuItem(text = { Text(S.task.reportShare) }, onClick = {
                open = false
                choosingShare = true
            }, modifier = Modifier.testTag("report-share"))
            HorizontalDivider()
            listOf("Markdown (.md)", "Word (.docx)", "TXT (.txt)").forEachIndexed { index, label ->
                DropdownMenuItem(text = { Text(label) }, onClick = {
                    open = false
                    val format = TaskReportExport.Format.entries[index]
                    val name = "Ezer-${runId}.${format.extension}"
                    when (index) { 0 -> md.launch(name); 1 -> word.launch(name); else -> txt.launch(name) }
                })
            }
        }
    }
    if (choosingShare) EzerDialog(
        onDismissRequest = { choosingShare = false },
        title = { Text(S.task.reportShare) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                ShareChoice(S.task.reportShareText, "report-share-text") {
                    choosingShare = false
                    report?.let { shareText(TaskReportExport.text(it)) }
                }
                ShareChoice(S.task.reportShareTxt, "report-share-txt") {
                    choosingShare = false
                    shareFile(TaskReportExport.Format.Text)
                }
                ShareChoice(S.task.reportShareMd, "report-share-md") {
                    choosingShare = false
                    shareFile(TaskReportExport.Format.Markdown)
                }
                ShareChoice(S.task.reportShareDocx, "report-share-docx") {
                    choosingShare = false
                    shareFile(TaskReportExport.Format.Word)
                }
            }
        },
        confirmButton = { TextButton({ choosingShare = false }) { Text(S.design.reportClose) } },
    )
}

@Composable
private fun ShareChoice(label: String, tag: String, onClick: () -> Unit) {
    Text(
        label,
        Modifier.fillMaxWidth().testTag(tag).clip(EzerShapes.Chip)
            .clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 14.dp),
        style = EzerType.Body, color = EzerTheme.colors.ink,
    )
}
