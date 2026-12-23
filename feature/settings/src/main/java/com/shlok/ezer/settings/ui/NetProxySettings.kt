package com.shlok.ezer.settings.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import com.shlok.ezer.ui.components.DetailNote
import com.shlok.ezer.ui.components.EzerDialog
import com.shlok.ezer.ui.components.EzerTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.shlok.ezer.feature.settings.R
import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.cap.web.WebProxy
import com.shlok.ezer.core.net.ProxyAddress
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.settings.NetProxyStore
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

object NetProxyCopy {
    val TITLE: String get() = tr(R.string.net_proxy)
    val SUMMARY: String get() = tr(R.string.net_proxy_summary)
    val HINT: String get() = tr(R.string.net_proxy_hint)
    val INVALID: String get() = tr(R.string.net_proxy_invalid)

    
    fun value(proxy: String): String = NetProxyStore.display(proxy).ifEmpty { tr(DesignR.string.settings_not_set) }

    
    fun subtitle(proxy: String, browser: WebProxy.Mode?): String? {
        val address = ProxyAddress.parse(proxy)
        return when {
            address != null && !address.forApp -> tr(R.string.net_proxy_container_only)
            browser == WebProxy.Mode.Unsupported -> tr(R.string.net_proxy_browser_unsupported)
            browser == WebProxy.Mode.SocksWithCredentials -> tr(R.string.net_proxy_browser_socks_auth)
            else -> null
        }
    }
}

@Composable
fun NetProxyDialog(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    val ok = NetProxyStore.valid(text)
    EzerDialog(
        onDismissRequest = onDismiss,
        title = { Text(NetProxyCopy.TITLE) },
        text = {
            Column {
                DetailNote(NetProxyCopy.SUMMARY, NetProxyCopy.HINT, Modifier.padding(bottom = 4.dp))
                EzerTextField(
                    text, { text = it }, Modifier.fillMaxWidth().padding(top = 8.dp).testTag("net-proxy-input"),
                    singleLine = true, isError = !ok, placeholder = { Text("http://127.0.0.1:7890") },
                )
                if (!ok) Text(NetProxyCopy.INVALID, Modifier.padding(top = 4.dp), style = EzerType.Hint, color = EzerTheme.colors.bad)
            }
        },
        confirmButton = { TextButton({ onSave(text) }, enabled = ok) { Text(stringResource(DesignR.string.save)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(DesignR.string.cancel)) } },
    )
}
