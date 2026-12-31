package com.shlok.ezer.eval

import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.view.Display
import androidx.test.platform.app.InstrumentationRegistry
import com.shlok.ezer.cap.phone.a11y.AndroidScreen
import com.shlok.ezer.cap.phone.a11y.DeviceSupport
import com.shlok.ezer.core.eval.APP_CAPABILITIES
import com.shlok.ezer.core.eval.AppCapabilities
import com.shlok.ezer.core.eval.Checks
import com.shlok.ezer.core.eval.PROBE_ALLOWLIST
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.cap.phone.display.AgentDisplay
import com.shlok.ezer.core.engine.web.WebUrlPolicy
import com.shlok.ezer.cap.web.PageScript
import com.shlok.ezer.cap.web.WebHost
import com.shlok.ezer.cap.web.WebSites
import com.shlok.ezer.cap.web.WebTab
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import java.io.File

class EvalProbes(private val sh: (String) -> String, private val loggedIn: File) {

    
    fun run(name: String): String {
        val cmd = PROBE_ALLOWLIST[name] ?: error("probe not in allowlist: $name")
        return sh(cmd).trim()
    }

    
    fun appCandidates(capability: String): List<String> = APP_CAPABILITIES[capability].orEmpty()
        .flatMap { i -> AppCapabilities.commands(i).flatMap { cmd -> AppCapabilities.packagesIn(runCatching { sh(cmd) }.getOrDefault("")) } }
        .distinct()

    
    fun requirementMet(req: String): Pair<Boolean, String> {
        val kind = req.substringBefore(':')
        val pkg = req.substringAfter(':', "")
        when (kind) {
            "site" -> return siteSignedIn(pkg)?.let { if (it) true to "" else false to "not signed in: $pkg has not been signed in under Settings \"Site sign-ins\"" }
                ?: (false to "malformed precondition: $req")
            "signedIn" -> return if (siteSignedIn(pkg) == true || appMarked(pkg)) true to ""
                else false to "not signed in: $pkg (sites must be signed in under Settings \"Site sign-ins\", apps must be marked in ${loggedIn.name})"
            "app" -> return if (appCandidates(pkg).isNotEmpty()) true to "" else false to "no app on this phone can handle \"$pkg\""
        }
        if (!PACKAGE.matches(pkg)) return false to "malformed precondition: $req"
        return when (kind) {
            "installed" ->
                if (sh("pm path $pkg").contains("package:")) true to "" else false to "$pkg not installed"
            "login" -> if (appMarked(pkg)) true to "" else false to "not signed in: $pkg is not marked as signed in (${loggedIn.name})"
            else -> false to "unknown precondition: $req"
        }
    }

    
    private fun appMarked(pkg: String) = runCatching { loggedIn.readLines().map { it.trim() } }.getOrDefault(emptyList()).contains(pkg)

    
    private fun siteSignedIn(site: String): Boolean? {
        val host = WebUrlPolicy.host("https://$site") ?: return null
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val want = WebUrlPolicy.registrable(host) ?: host
        return WebSites.registry(ctx).list().any { it.loggedInByUser && (WebUrlPolicy.registrable(it.host) ?: it.host) == want }
    }

    
    suspend fun screenHas(pkg: String, text: String, deepLink: String?): Boolean {
        require(PACKAGE.matches(pkg)) { "bad package: $pkg" }
        val shell = DeviceSupport.shell()
        val metrics = DisplayMetrics().also {
            InstrumentationRegistry.getInstrumentation().targetContext.getSystemService(DisplayManager::class.java)
                .getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(it)
        }
        val display = AgentDisplay(shell, metrics.widthPixels, metrics.heightPixels, metrics.densityDpi, InstrumentationRegistry.getInstrumentation().targetContext.getSystemService(android.hardware.display.DisplayManager::class.java))
        try {
            val screen = AndroidScreen(DeviceSupport.service(), shell, DeviceSupport.ready(display))
            if (deepLink == null) {
                if (screen.openApp(pkg, cold = true) !is ActionResult.Ok) return false
            } else {
                require('\'' !in deepLink && '\n' !in deepLink) { "bad deep link" }
                sh("am start --display ${display.displayId} -a android.intent.action.VIEW -d '$deepLink' -p $pkg")
            }
            val end = System.currentTimeMillis() + SCREEN_WAIT_MS
            val opened = mutableSetOf<String>()
            while (true) {
                val shot = screen.snapshot()
                val names = shot.elements.map { it.name }
                if (Checks.screenShows(names, text)) return true
                val cut = Checks.truncatedAt(names, text).map { shot.elements[it] }.firstOrNull { it.name !in opened }
                if (cut != null && opened.size < MAX_OPENED && System.currentTimeMillis() <= end) {
                    opened += cut.name
                    if (screen.tapRef(cut.ref, shot.snapshotId) !is ActionResult.Ok) continue
                    if (insideShows(screen, text)) return true
                    if (screen.snapshot().elements.map { it.name } != names) {
                        screen.back()
                        delay(800)
                    }
                    continue
                }
                if (System.currentTimeMillis() > end) return false
                delay(500)
            }
        } finally {
            display.release()
        }
    }

    
    private suspend fun insideShows(screen: AndroidScreen, text: String): Boolean {
        val end = System.currentTimeMillis() + INSIDE_WAIT_MS
        while (System.currentTimeMillis() < end) {
            delay(500)
            if (Checks.screenShows(screen.snapshot().elements.map { it.name }, text)) return true
        }
        return false
    }

    
    suspend fun webHas(url: String, text: String): Boolean {
        require(WebUrlPolicy.checkNavigable(url) == null) { "bad url: $url" }
        val instr = InstrumentationRegistry.getInstrumentation()
        val ctx = instr.targetContext
        val metrics = DisplayMetrics().also {
            ctx.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(it)
        }
        lateinit var host: WebHost
        lateinit var tab: WebTab
        withContext(Dispatchers.Main) {
            host = WebHost(ctx, metrics.widthPixels, metrics.heightPixels, metrics.densityDpi)
            tab = WebTab(ctx, "probe", "eval", EvalSites.loaders(instr.context))
            host.attach(tab)
        }
        try {
            tab.load(url)
            val page = PageScript(tab)
            page.install()
            val want = text.replace(WS, "")
            var offset = 0
            repeat(WEB_PAGES) {
                val o = runCatching { Json.parseToJsonElement(page.readPage(30_000, offset)).jsonObject }.getOrNull() ?: return false
                val got = (o["text"] as? JsonPrimitive)?.content.orEmpty().replace(WS, "")
                if (want in got) return true
                offset = (o["nextOffset"] as? JsonPrimitive)?.intOrNull ?: return false
            }
            return false
        } finally {
            withContext(Dispatchers.Main + NonCancellable) {
                tab.destroy()
                host.close()
            }
        }
    }

    private companion object {
        const val WEB_PAGES = 5
        val PACKAGE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
        val WS = Regex("\\s+")
        const val SCREEN_WAIT_MS = 10_000L
        
        private const val MAX_OPENED = 3
        private const val INSIDE_WAIT_MS = 5_000L
    }
}
