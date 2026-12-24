package com.shlok.ezer.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What a page or list that has to be read first can show: a loader, an error with "Try again", or the value itself. */
class Loaded<T : Any> internal constructor(val value: T?, val failed: Boolean, val retry: () -> Unit)

/**
 * Reads a value away from the main thread. When a key changes, the value on screen stays until the new one is there, so a
 * refresh does not flicker. A read that throws becomes [Loaded.failed] instead of a page that loads forever or an empty list
 * that is not true.
 */
@Composable
fun <T : Any> rememberLoaded(vararg keys: Any?, read: suspend () -> T): Loaded<T> {
    var value by remember { mutableStateOf<T?>(null) }
    var failed by remember { mutableStateOf(false) }
    var again by remember { mutableIntStateOf(0) }
    val current by rememberUpdatedState(read)
    LaunchedEffect(*keys, again) {
        try {
            value = withContext(Dispatchers.IO) { current() }
            failed = false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            value = null
            failed = true
        }
    }
    return Loaded(value, failed, retry = { failed = false; again++ })
}

/** Shows [content] once [loaded] has a value, and before that the loader or the error. */
@Composable
fun <T : Any> LoadedContent(
    loaded: Loaded<T>, modifier: Modifier = Modifier, error: String = S.design.loadFailed, content: @Composable (T) -> Unit,
) {
    val value = loaded.value
    when {
        value != null -> content(value)
        loaded.failed -> ErrorNote(error, modifier, onRetry = loaded.retry)
        else -> LoadingNote(modifier = modifier)
    }
}
