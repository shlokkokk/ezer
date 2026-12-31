package com.shlok.ezer.walk

import org.robolectric.android.controller.ServiceController
import org.robolectric.Robolectric
import android.app.Service
import org.robolectric.shadows.ShadowDialog
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.Json
import com.shlok.ezer.settings.connect
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.core.model.ListedModel
import com.shlok.ezer.settings.ProviderConfig
import com.shlok.ezer.settings.ProviderStore
import org.junit.Assume.assumeTrue
import org.robolectric.RuntimeEnvironment
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.test.hasSetTextAction
import android.os.Looper
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.shlok.ezer.EzerApp
import com.shlok.ezer.ui.MainActivity
import com.shlok.ezer.ui.gallery.assertForEveryone
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Opens the real app and taps through every page it can reach, as a curious person would. A crash fails the test.
 * Pictures go to `build/walk`, with a list of what is cut off or has no name. Runs only with `-Pwalk`, because it takes minutes.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = EzerApp::class, shadows = [PhoneLikeApplication::class], qualifiers = "en-rUS-w400dp-h1500dp-notnight-xhdpi")
open class WalkTest {
    /** The phone this walk is for; only the one asked for runs. */
    protected open val phone: String? = null

    @get:Rule val compose = createEmptyComposeRule()
    private lateinit var scenario: ActivityScenario<MainActivity>
    private val out = File("build/walk/${System.currentTimeMillis() / 1000}").apply { mkdirs() }
    private val notes = StringBuilder()
    private val seen = HashSet<String>()
    private var shot = 0
    private val until = System.currentTimeMillis() + (System.getProperty("ezer.walkMinutes")?.toLong() ?: 20) * 60_000

    private fun note(line: String) { notes.appendLine(line); File(out, "notes.txt").writeText(notes.toString()) }

    private fun settle() {
        repeat(4) {
            compose.mainClock.advanceTimeBy(400)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(40)
        }
        runServices()
    }

    /** Robolectric only writes down that a service should start; a phone starts it. */
    private val services = HashMap<String, ServiceController<out Service>>()
    private fun runServices() {
        val app = shadowOf(RuntimeEnvironment.getApplication())
        while (true) {
            val wanted = app.nextStartedService ?: return
            val name = wanted.component?.className ?: continue
            if (!name.endsWith("TaskService")) { note("service left out: $name"); continue }
            compose.runOnUiThread {
                @Suppress("UNCHECKED_CAST")
                val service = services.getOrPut(name) { Robolectric.buildService(Class.forName(name) as Class<out Service>, wanted).create() }
                service.get().onStartCommand(wanted, 0, services.size)
            }
        }
    }

    private fun SemanticsNode.words(): String = (config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
        config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()).joinToString(" | ").trim()

    private fun tapable(): List<SemanticsNode> = compose.onAllNodes(hasClickAction()).fetchSemanticsNodes()
        .filter { SemanticsProperties.Disabled !in it.config && it.boundsInRoot.let { b -> b.width > 2 && b.height > 2 && b.right > 2 && b.left < 798 && b.bottom > 2 } }

    private fun labels(): List<String> = tapable().map { it.words() }.filter { it.isNotEmpty() }.distinct()

    private fun texts(): String = compose.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().joinToString("\n") { r -> all(r).joinToString("\n") }
    private fun all(n: SemanticsNode): List<String> = listOf(n.words()).filter { it.isNotEmpty() } + n.children.flatMap(::all)

    @OptIn(ExperimentalRoborazziApi::class)
    private fun picture(path: List<String>) {
        val name = "%03d-%s".format(++shot, path.joinToString("~") { it.substringBefore(" | ").take(18).replace(Regex("[^A-Za-z0-9]+"), "_") }.takeLast(90))
        runCatching { captureScreenRoboImage(File(out, "$name.png"), RoborazziOptions(taskType = RoborazziTaskType.Record)) }.onFailure { note("NO PICTURE $name: $it") }
        val bad = runCatching { compose.assertForEveryone() }.exceptionOrNull()?.message
        note("PAGE $name" + (bad?.let { "\n   ! " + it.replace('\n', ' ').take(400) } ?: ""))
    }

    private fun tap(label: String): Boolean {
        fun plain(t: String) = t.replace(Regex("[0-9]+"), "#")
        val now = tapable()
        val node = now.firstOrNull { it.words() == label } ?: now.firstOrNull { plain(it.words()) == plain(label) } ?: return false
        compose.runOnUiThread { node.config[SemanticsActions.OnClick].action?.invoke() }
        settle()
        return true
    }

    private fun back() {
        labels().firstOrNull { it.startsWith("Discard") }?.let { tap(it); return }
        scenario.onActivity { page ->
            val over = ShadowDialog.getShownDialogs().lastOrNull { it.isShowing }
            if (over is androidx.activity.ComponentDialog) over.onBackPressedDispatcher.onBackPressed() else page.onBackPressedDispatcher.onBackPressed()
        }
        settle()
    }

    /** Numbers and times change by themselves, so they do not make a new page. */
    private fun kind(): String = texts().replace(Regex("[0-9]+"), "#")

    private fun start() {
        if (::scenario.isInitialized) scenario.close()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        settle(); settle()
    }

    private fun atChat() = ShadowDialog.getShownDialogs().none { it.isShowing } && labels().let { l -> "Menu" in l && "Voice chat" in l && "Settings" !in l && l.none { it in OVER } }

    /** Back to the chat page, then along [path] again. */
    private fun goTo(path: List<String>): Boolean {
        var tries = 0
        while (!atChat() && tries++ < 10) back()
        if (!atChat()) {
            note("NO WAY BACK from ${labels().take(12)}")
            start()
            if (!atChat()) return false
        }
        return path.drop(1).all(::tap)
    }

    /** Page after page, near ones first. [before]: what could be tapped one page earlier and shows through a sheet or drawer. */
    private fun walk() {
        class Stop(val path: List<String>, val before: Set<String>)
        val next = ArrayDeque(listOf(Stop(listOf("chat"), emptySet())))
        val opened = HashSet<String>()
        while (next.isNotEmpty() && System.currentTimeMillis() < until) {
            val stop = next.removeFirst()
            if (!goTo(stop.path)) { note("NO WAY to ${stop.path}"); continue }
            if (!seen.add(kind())) continue
            picture(stop.path)
            val here = labels()
            if (stop.path.size > 7) continue
            for (label in here) {
                if (label in stop.before || SKIP.any { label.startsWith(it, ignoreCase = true) } || DAY.containsMatchIn(label) || !opened.add((stop.path.last() + ">" + label).replace(Regex("[0-9]+"), "#"))) continue
                next += Stop(stop.path + label, here.toSet())
            }
        }
        note("left to see: ${next.size}")
    }

    /** `-Pwalk=dark,large,rtl,full,android10,android17`: how the phone is set, and whether something has happened in the app before. */
    private val look = System.getProperty("ezer.walk").orEmpty().split(',').toSet()

    private fun say(words: String) {
        val field = compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().last()
        compose.runOnUiThread { field.config[SemanticsActions.SetText].action?.invoke(AnnotatedString(words)) }
        settle()
        note("send: ${tap(labels().firstOrNull { it.startsWith("Send") } ?: "Send")}")
        repeat(25) { settle() }
    }

    /** The first days of somebody with the app: a service, a few chats, a schedule, a note to keep. */
    private fun live(ai: FakeAi) {
        val app = RuntimeEnvironment.getApplication() as EzerApp
        val store = ProviderStore.get(app)
        val all = Capabilities(toolCalls = true, vision = true, contextTokens = 200_000, reasoning = false)
        val p = store.connect("Made up AI", ProviderConfig.Kind.OpenAiCompat, ai.url, "key-1", listOf(ListedModel("made-up-large"), ListedModel("made-up-small")))
        note("model: ${store.use(ModelRole.Main, p.id, "made-up-large", all)}")
        fun args(text: String) = Json.parseToJsonElement(text).jsonObject
        ai.scenes += FakeAi.Scene("capital of Australia", "**Capital** of Australia", emptyList(), "The capital is **Canberra**.\n\n- Sydney is the largest city\n- Canberra was picked in 1908")
        fun task(wish: String, title: String, answer: String, vararg moves: Pair<String, String>) {
            ai.scenes += FakeAi.Scene(wish, title, listOf(FakeAi.Move("dispatch_task", args("""{"words":"$wish","title":"$title"}"""))) + moves.map { (tool, a) -> FakeAi.Move(tool, args(a)) }, answer)
        }
        task("Tell me the weather every morning at 8", "Morning weather", "I'll tell you the weather every morning at 8.",
            "schedule_task" to """{"goal":"Tell me the weather","repeatAt":"08:00"}""")
        task("Remember that I like window seats", "Window seats", "I'll keep that in mind.", "memory_save" to """{"kind":"preference","content":"Likes window seats on trains","quote":"I like window seats"}""")
        task("Book a table for Friday", "Table for Friday", "The table is booked.", "ask_user" to """{"prompt":"For how many people, and at what time?","options":["2 at 19:00","4 at 20:00"]}""")
        ai.scenes += FakeAi.Scene("Translate good morning", "Good morning", emptyList(), "", refuse = 401)
        say("What is the capital of Australia?")
        picture(listOf("asked"))
        for (wish in listOf("Tell me the weather every morning at 8", "Remember that I like window seats", "Book a table for Friday", "Translate good morning")) {
            tap("New chat"); say(wish); picture(listOf("asked"))
        }
        ai.log.forEach { note("  ai: $it") }
    }

    @Test fun everyPageOpens() {
        assumeTrue("Runs only with -Pwalk", System.getProperty("ezer.walk") != null)
        assumeTrue("Another phone was asked for", look.firstOrNull { it.startsWith("android") } == phone)
        FakeKeys.install()
        if ("dark" in look) RuntimeEnvironment.setQualifiers("+night")
        if ("rtl" in look) RuntimeEnvironment.setQualifiers("+ldrtl")
        if ("large" in look) RuntimeEnvironment.setFontScale(1.6f)
        compose.mainClock.autoAdvance = false
        val ai = FakeAi().also { it.start() }
        start()
        try {
            picture(listOf("start"))
            for (w in listOf("Get started", "Not now", "Got it")) { note("$w: ${tap(w)}"); picture(listOf(w)) }
            if ("full" in look) live(ai)
            walk()
        } finally { note("pages $shot, kinds ${seen.size}"); ai.stop() }
    }

    private companion object { val SKIP = listOf("Today", "Back", "Close", "Cancel", "Collapse", "New chat", "Star a", "Share Ezer", "Send")
        val DAY = Regex("day, [A-Z]")
        val OVER = listOf("Collapse", "Close sheet", "Close menu") }
}

/** The oldest phone Ezer runs on. */
@Config(sdk = [29], application = EzerApp::class, shadows = [PhoneLikeApplication::class], qualifiers = "en-rUS-w400dp-h1500dp-notnight-xhdpi")
class Android10WalkTest : WalkTest() { override val phone = "android10" }

/** The newest one. */
@Config(sdk = [37], application = EzerApp::class, shadows = [PhoneLikeApplication::class], qualifiers = "en-rUS-w400dp-h1500dp-notnight-xhdpi")
class Android17WalkTest : WalkTest() { override val phone = "android17" }
