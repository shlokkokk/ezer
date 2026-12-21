package com.shlok.ezer.cap.phone.a11y

import android.view.Gravity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.shlok.ezer.R
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** Narrow contract used by the screen-share consent overlay so `cap` does not depend on `settings`. */
interface ScreenShareAccess {
    fun protectUi(): AutoCloseable
    fun setShareAllowed(pkg: String, allowed: Boolean)
    fun setBlocked(pkg: String, blocked: Boolean)
}

/** Optional theme wrapper supplied by the app shell for accessibility overlay windows. */
@Volatile
var overlayThemeWrapper: @Composable (@Composable () -> Unit) -> Unit = { content -> content() }

internal suspend fun requestScreenShare(service: ScreenAccessibility, store: ScreenShareAccess, pkg: String, label: String): Boolean =
    suspendCancellableCoroutine { continuation ->
        val protection = store.protectUi()
        var window: OverlayWindow? = null
        fun finish(choice: Int) {
            if (!continuation.isActive) return
            val allowed = runCatching { applyShareChoice(choice, pkg, store) }.getOrDefault(false)
            window?.close()
            protection.close()
            continuation.resume(allowed)
        }
        window = service.overlays().open(OverlayPlacement(Gravity.CENTER), onOutside = { finish(0) }) {
            overlayThemeWrapper {
                Surface { Column(Modifier.widthIn(max = 340.dp).padding(20.dp)) {
                    Text(stringResource(R.string.appaccess_share_title, label))
                    Text(stringResource(R.string.appaccess_share_body))
                    TextButton({ finish(1) }) { Text(stringResource(R.string.appaccess_share_allow)) }
                    TextButton({ finish(2) }) { Text(stringResource(R.string.appaccess_share_unblock)) }
                    TextButton({ finish(0) }) { Text(stringResource(R.string.appaccess_share_cancel)) }
                } }
            }
        }
        if (window == null) finish(0)
        continuation.invokeOnCancellation { window?.close(); protection.close() }
    }
