package com.shlok.ezer.task.ui

import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.components.EzerTextField
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.findViewTreeViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import com.shlok.ezer.core.engine.run.trace.TraceArchive
import com.shlok.ezer.record.OtlpReceipt
import com.shlok.ezer.record.OtlpSender
import com.shlok.ezer.ui.components.ListRow
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.RowChevron
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.task

/** Keeps the in-flight request and its receipt for this run across activity recreation. */
internal class TraceSendState : ViewModel() {
    var busy by mutableStateOf(false)
        private set
    var receipt by mutableStateOf<OtlpReceipt?>(null)
        private set
    var failed by mutableStateOf(false)
        private set

    fun send(archive: TraceArchive, address: String, name: String, value: String) {
        if (busy) return
        busy = true
        receipt = null
        failed = false
        viewModelScope.launch {
            try { receipt = OtlpSender.send(archive, address, name, value) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed = true }
            finally { busy = false }
        }
    }
}

@Composable
internal fun TraceSendRow(archive: TraceArchive) {
    val owner = checkNotNull(LocalView.current.findViewTreeViewModelStoreOwner())
    val sender = remember(owner, archive.runId) {
        ViewModelProvider(owner)["otlp-send:${archive.runId}", TraceSendState::class.java]
    }
    var dialog by remember(archive.runId) { mutableStateOf(false) }
    ListRow(null, S.task.traceSend, note = S.task.traceNetworkHint,
        onClick = if (sender.busy) null else ({ dialog = true })) { RowChevron() }
    val message = when (val r = sender.receipt) {
        OtlpReceipt.Accepted -> S.task.traceSent
        OtlpReceipt.AcceptedWithWarning -> S.task.traceSentWarning
        is OtlpReceipt.Rejected -> S.task.traceRejected(count = r.spans)
        is OtlpReceipt.HttpError -> S.task.traceHttpError(code = r.code.toString())
        null -> if (sender.failed) S.task.traceSendFailed else null
    }
    if (message != null) Text(message, Modifier.padding(horizontal = EzerTheme.rowInset, vertical = 6.dp), style = EzerType.Hint)
    if (dialog) {
        // Credentials live only in this dialog and the single user-initiated request.
        var address by remember { mutableStateOf("") }
        var name by remember { mutableStateOf("Authorization") }
        var value by remember { mutableStateOf("") }
        val validAddress = OtlpSender.endpoint(address) != null
        val validHeader = OtlpSender.validHeader(name, value)
        EzerDialog(onDismissRequest = { dialog = false }, title = { Text(S.task.traceSend) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    EzerTextField(address, { address = it }, Modifier.testTag("trace-endpoint"), singleLine = true, isError = address.isNotBlank() && !validAddress,
                        label = { Text(S.task.traceEndpoint) },
                        supportingText = { Text(S.task.traceEndpointHint) })
                    EzerTextField(name, { name = it }, Modifier.testTag("trace-auth-name"), singleLine = true, isError = !validHeader,
                        label = { Text(S.task.traceHeaderName) })
                    EzerTextField(value, { value = it }, Modifier.testTag("trace-auth-value"), singleLine = true, isError = !validHeader,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                        label = { Text(S.task.traceHeaderValue) })
                }
            },
            confirmButton = { TextButton(enabled = validAddress && validHeader, onClick = {
                dialog = false
                sender.send(archive, address, name, value)
            }) { Text(S.task.traceSend) } },
            dismissButton = { TextButton(onClick = { dialog = false }) { Text(S.design.cancel) } })
    }
}
