package com.shlok.ezer.cap.phonedata

import android.content.pm.PackageManager
import android.os.SystemClock
import com.shlok.ezer.core.cap.appactions.AppAction
import com.shlok.ezer.core.cap.appactions.AppActionAnswer
import com.shlok.ezer.core.cap.appactions.AppActionIndex
import com.shlok.ezer.core.cap.appactions.AppActionsPort
import com.shlok.ezer.core.device.shell.PermissionCommands.quote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.io.ByteArrayInputStream
import java.util.Base64
import java.util.zip.GZIPInputStream

/**
 * App actions (AppFunctions, Android 16 and later) through the phone's shell: Android lets no ordinary app call them.
 * [run] runs a shell command and gives its exit code and output, or null without a connection. [changed] says whether an app was
 * installed, updated or removed since the last time it was asked.
 */
internal class AndroidAppActions(
    private val run: suspend (String) -> Pair<Int?, String>?,
    private val user: Int,
    private val own: String,
    private val changed: () -> Boolean,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) : AppActionsPort {
    private class Kept(val index: AppActionIndex, val at: Long)

    private val asking = Mutex()
    @Volatile private var kept: Kept? = null

    override val known: AppActionIndex? get() = synchronized(this) {
        if (changed()) kept = null
        // The phone lists the actions of a new app a little after its installation, and an app can switch one on by itself.
        kept?.takeIf { clock() - it.at < KEEP_MS }?.index
    }

    override fun forget() { kept = null }

    override suspend fun index(): AppActionIndex? = asking.withLock {
        known ?: withContext(Dispatchers.IO) { read() }?.also { kept = Kept(it, clock()) }
    }

    /** The list is far longer than the answer of one command may be, so it comes packed and in pieces. */
    private suspend fun read(): AppActionIndex? {
        val packed = StringBuilder()
        for (i in 0 until PIECES_MAX) {
            val (exit, piece) = run(listCommand(user, i)) ?: return null
            if (exit != 0) return null
            packed.append(piece)
            if (piece.length < PIECE) break
        }
        val output = unpack(packed.toString()) ?: return null
        // A phone without the service has answered too: it has none. Anything else that is no list may be better the next time.
        return (AppActionIndex.parse(output) ?: AppActionIndex.EMPTY.takeIf { "Can't find service" in output })?.without { it == own }
    }

    override suspend fun run(action: AppAction, parameters: JsonObject): AppActionAnswer = withContext(Dispatchers.IO) {
        val answer = run(runCommand(user, action, parameters)) ?: return@withContext AppActionAnswer.Unsure("The connection to the phone's shell broke off.")
        AppActionAnswer.of(answer.first, answer.second)
    }

    internal companion object {
        const val PIECE = 48_000
        const val PIECES_MAX = 40
        const val KEEP_MS = 30 * 60_000L
        const val TIMEOUT_S = 30

        fun listCommand(user: Int, piece: Int) =
            "{ cmd app_function list-app-functions --user $user 2>&1; } | gzip | base64 -w 0 | tail -c +${piece * PIECE + 1} | head -c $PIECE"

        fun runCommand(user: Int, action: AppAction, parameters: JsonObject) =
            "cmd app_function execute-app-function --user $user --package ${quote(action.app)} --function ${quote(action.id)} " +
                "--parameters ${quote(parameters.toString())} --timeout-duration $TIMEOUT_S"

        fun unpack(text: String): String? = runCatching {
            GZIPInputStream(ByteArrayInputStream(Base64.getMimeDecoder().decode(text))).use { it.readBytes().decodeToString() }
        }.getOrNull()

        fun changes(pm: PackageManager): () -> Boolean {
            var seen = 0
            return {
                val now = runCatching { pm.getChangedPackages(seen) }.getOrNull()
                if (now != null) seen = now.sequenceNumber
                now != null
            }
        }
    }
}
