package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.shell.BuiltinShellPlatform
import com.shlok.ezer.core.device.shell.RootStart
import com.shlok.ezer.core.device.shell.ShizukuPlatformState
import kotlinx.coroutines.CancellationException

/** The ways a helper can be started, best first. */
internal enum class HelperRoute { Shizuku, Root, LocalPort, Wireless }

/**
 * The platform as the engine sees it: a state read that throws gives the careful answer, a failed save is noted and
 * does not stop what comes after it. Launching and pairing stay on [platform], their errors carry meaning.
 */
internal class ShellPhone(val platform: BuiltinShellPlatform, private val note: (Throwable) -> Unit) {
    val paired: Boolean get() = ask(false) { platform.paired() }
    val usbStarted: Boolean get() = ask(false) { platform.usbStarted() }
    val localPort: Boolean get() = ask(false) { platform.localPortAuthorized() }
    val root: RootStart get() = ask(RootStart.Off) { platform.rootStart() }
    val shizuku: ShizukuPlatformState get() = ask(ShizukuPlatformState.Unavailable) { platform.shizukuState() }
    val wirelessDebugging: Boolean? get() = ask(null) { platform.wirelessDebugging() }
    val wifi: Boolean get() = ask(true) { platform.wifiConnected() }

    fun routes(): List<HelperRoute> = HelperRoute.entries.filter {
        when (it) {
            HelperRoute.Shizuku -> shizuku.ready
            HelperRoute.Root -> root == RootStart.Ready
            HelperRoute.LocalPort -> localPort
            HelperRoute.Wireless -> paired
        }
    }

    fun tell(action: BuiltinShellPlatform.() -> Unit) = ask(Unit) { platform.action() }

    private inline fun <T> ask(fallback: T, read: () -> T): T = try {
        read()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        note(e)
        fallback
    }
}
