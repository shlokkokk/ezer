package com.shlok.ezer.ui.components

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import android.provider.Settings
import android.view.Window
import android.view.WindowManager
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.platform.findActivity
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import java.util.WeakHashMap

/**
 * Asks for the fingerprint, face or screen lock before something only the owner may see or change. It guards the page, it does
 * not encrypt anything. Stopping a task never goes through it.
 */
fun interface OwnerCheck {
    /** Runs [onOwner] when it is the owner. [always]: also when they were checked a moment ago, for a choice and not a look. */
    fun ask(why: String, always: Boolean, onOwner: () -> Unit)
}

/** Without [ProvideOwnerCheck] nothing is asked: previews and tests of single pages. */
val LocalOwnerCheck = staticCompositionLocalOf { OwnerCheck { _, _, onOwner -> onOwner() } }

/** What decides whether to ask, kept apart from Android so it can be tested. */
internal class OwnerCheckRules(private val now: () -> Long) {
    private var checkedAt: Long? = null

    /** The user has no screen lock and went on without one. Asked again after the app was closed. */
    var goesWithoutLock = false

    fun checked() { checkedAt = now() }

    enum class Next { Go, OfferLock, Prompt }

    fun next(hasLock: Boolean, always: Boolean): Next = when {
        !hasLock -> if (goesWithoutLock && !always) Next.Go else Next.OfferLock
        !always && checkedAt?.let { now() - it in 0 until STAYS_MS } == true -> Next.Go
        else -> Next.Prompt
    }

    companion object {
        /** Long enough to look at a few keys one after the other. */
        const val STAYS_MS = 60_000L
    }
}

private val rules = OwnerCheckRules(SystemClock::elapsedRealtime)

@Composable
fun ProvideOwnerCheck(content: @Composable () -> Unit) {
    val context = LocalContext.current
    var offer by remember { mutableStateOf<(() -> Unit)?>(null) }
    val cancel = remember { CancellationSignal() }
    DisposableEffect(Unit) { onDispose { cancel.cancel() } }
    val check = remember(context) {
        OwnerCheck { why, always, onOwner ->
            val hasLock = context.getSystemService(KeyguardManager::class.java).isDeviceSecure
            when (rules.next(hasLock, always)) {
                OwnerCheckRules.Next.Go -> onOwner()
                OwnerCheckRules.Next.OfferLock -> offer = onOwner
                OwnerCheckRules.Next.Prompt -> prompt(context, why, cancel) { rules.checked(); onOwner() }
            }
        }
    }
    CompositionLocalProvider(LocalOwnerCheck provides check, content = content)
    offer?.let { go ->
        EzerDialog(
            onDismissRequest = { offer = null },
            title = { Text(S.design.ownerNoLockTitle) },
            text = { Text(S.design.ownerNoLockBody) },
            confirmButton = {
                TextButton({
                    offer = null
                    runCatching { context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        .onFailure { EzerLog.w("OwnerCheck", "no page for the screen lock", it) }
                }) { Text(S.design.ownerNoLockSet) }
            },
            dismissButton = {
                TextButton({ offer = null; rules.goesWithoutLock = true; go() }) { Text(S.design.ownerNoLockGo) }
            },
        )
    }
}

private fun prompt(context: Context, why: String, cancel: CancellationSignal, onOwner: () -> Unit) {
    val activity = context.findActivity() ?: return
    val seal = FingerprintSeal()
    // A finger that was added since the last check does not count until the PIN was entered once.
    val pinOnly = seal.changed()
    @Suppress("DEPRECATION")
    val prompt = BiometricPrompt.Builder(activity).setTitle(why).apply {
        if (pinOnly) setDescription(S.design.ownerNewFinger)
        when {
            Build.VERSION.SDK_INT < 30 -> setDeviceCredentialAllowed(true)
            pinOnly -> setAllowedAuthenticators(Authenticators.DEVICE_CREDENTIAL)
            else -> setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL)
        }
    }.build()
    runCatching {
        prompt.authenticate(cancel, activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                seal.renew()
                onOwner()
            }

            override fun onAuthenticationError(code: Int, message: CharSequence) {
                if (code != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED && code != BiometricPrompt.BIOMETRIC_ERROR_CANCELED) activity.showNotice(message.toString())
            }
        })
    }.onFailure { EzerLog.w("OwnerCheck", "the check did not open", it); activity.showNotice(S.design.ownerFailed) }
}

/** A value that is hidden until the owner asks to see it. While it can be seen, the page is kept out of screenshots. */
@Stable
class Reveal internal constructor(private val saved: () -> Boolean, private val check: OwnerCheck) {
    var shown by mutableStateOf(false)
        private set

    fun toggle() {
        if (shown || !saved()) shown = !shown
        else check.ask(S.design.ownerWhyKey, always = false) { shown = true }
    }
}

/** [saved]: the value was there before. What is being typed right now needs no check. */
@Composable
fun rememberReveal(saved: Boolean): Reveal {
    val check = LocalOwnerCheck.current
    val stored = remember { mutableStateOf(saved) }
    stored.value = saved
    val reveal = remember(check) { Reveal({ stored.value }, check) }
    if (saved && reveal.shown) HiddenFromScreenshots()
    return reveal
}

private val hiddenWindows = WeakHashMap<Window, Int>()

/** Keeps the window out of screenshots, recordings and the list of recent apps for as long as this is on the page. */
@Composable
fun HiddenFromScreenshots() {
    val view = LocalView.current
    val window = (generateSequence(view.parent) { it.parent }.firstOrNull { it is DialogWindowProvider } as? DialogWindowProvider)?.window
        ?: view.context.findActivity()?.window ?: return
    DisposableEffect(window) {
        if (hiddenWindows.merge(window, 1, Int::plus) == 1) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            val left = (hiddenWindows[window] ?: 1) - 1
            if (left == 0) { hiddenWindows.remove(window); window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) } else hiddenWindows[window] = left
        }
    }
}
