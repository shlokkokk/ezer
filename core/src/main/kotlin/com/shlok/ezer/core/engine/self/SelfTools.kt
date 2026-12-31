package com.shlok.ezer.core.engine.self

import com.shlok.ezer.core.action.AskWords
import com.shlok.ezer.core.engine.general.GeneralTool
import com.shlok.ezer.core.engine.general.answer
import com.shlok.ezer.core.engine.general.choice
import com.shlok.ezer.core.engine.general.textField
import com.shlok.ezer.core.engine.tool.Leaves
import com.shlok.ezer.core.engine.tool.RunningCall
import com.shlok.ezer.core.engine.tool.ToolArgs
import com.shlok.ezer.core.engine.tool.failed
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.self.SelfConfig
import com.shlok.ezer.core.self.SelfPort
import com.shlok.ezer.core.self.SelfResult
import com.shlok.ezer.core.self.SelfScreen
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Tools for Ezer's own app: its settings, pages and notifications, and the browser the user looks at. */
internal object SelfTools {
    /** The settings, for a task the user lets change them. */
    fun settings(config: SelfConfig): List<GeneralTool> = listOf(SettingsListTool(config), SettingsSetTool(config))

    /** [operate] is there only when the user lets Ezer open things in front of them. Their browser is a part of that, also for looking. */
    fun app(read: SelfPort, operate: SelfPort?): List<GeneralTool> = listOf(StatusTool(read)) + operate?.let {
        listOf(OpenScreenTool(it), OpenFileTool(it), NotifyTool(it), CopyTool(it), OpenInBrowserTool(it), SearchInBrowserTool(it),
            SitesTool(it), UserPageTool(it), LoginSiteTool(it), ConfirmLoginTool(it), FavoritesTool(it))
    }.orEmpty()
}

private class SettingsListTool(private val config: SelfConfig) : GeneralTool("settings_list", Verb.SettingsList, Risk.Read, Leaves.Nothing, "Read settings") {
    override val sheet = sheet()

    override suspend fun run(args: ToolArgs, call: RunningCall) = answer {
        putJsonArray("settings") {
            config.options().forEach { o -> addJsonObject {
                put("key", o.key); put("label", o.label); put("value", o.value)
                if (o.choices.isNotEmpty()) putJsonArray("choices") { o.choices.forEach { add(JsonPrimitive(it)) } }
            } }
        }
    }
}

private const val SETTINGS_APP = "ezer:settings"

private class SettingsSetTool(private val config: SelfConfig) : GeneralTool("settings_set", Verb.SettingsSet, Risk.Write, Leaves.Phone, "Change a setting", offScreen = true) {
    override val sheet = sheet("key" to textField("The setting key from settings_list."), "value" to textField("The new value, one of that setting's choices."), required = listOf("key", "value"))

    /** Asked about in "ask first", with what will be set. */
    override fun card(args: JsonObject) = ConfirmationRequest(IrrevAction.other, "", AskWords.lines("Change a setting", args), null, SETTINGS_APP)

    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val key = args.text("key")!!.trim()
        val value = args.text("value")!!.trim()
        config.set(key, value)?.let { return failed("bad_value", it) }
        // What holds from now on, which may be more exact than what was asked for.
        return answer { put("key", key); put("value", config.options().firstOrNull { it.key == key }?.value ?: value) }.committing()
    }
}

private class StatusTool(private val port: SelfPort) : GeneralTool("ezer_status", Verb.SelfStatus, Risk.Read, Leaves.Nothing, "Look at Ezer’s state") {
    override val sheet = sheet()
    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val now = port.status().words()
        return answer { put("status", now) }
    }
}

private val SCREENS = SelfScreen.entries.map { it.wire }
private fun ToolArgs.screen(): SelfScreen? = choice("screen", SCREENS)?.let { wire -> SelfScreen.entries.first { it.wire == wire } }
private fun SelfResult.told() = ToolExecution(words())

private class OpenScreenTool(private val port: SelfPort) : GeneralTool("ezer_open_screen", Verb.SelfOpenScreen, Risk.Write, Leaves.Screen, "Open an Ezer page", offScreen = true) {
    override val sheet = sheet("screen" to textField("Which Ezer screen to open.", SCREENS), "note" to textField("Optional short reason shown to the user, in the user's language."), required = listOf("screen"))
    override suspend fun run(args: ToolArgs, call: RunningCall) = port.openScreen(args.screen()!!, args.text("note")).told()
}

private class OpenFileTool(private val port: SelfPort) : GeneralTool("ezer_open_file", Verb.SelfOpenFile, Risk.Write, Leaves.Screen, "Open a file", offScreen = true) {
    override val sheet = sheet("path" to textField("Sandbox path of a file under /workspace, e.g. /workspace/out/report.pdf."), "name" to textField("Optional display name; defaults to the file name."), required = listOf("path"))

    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val path = args.text("path")!!.trim()
        val inside = path.startsWith(ROOM) && path.length > ROOM.length && path.split('/').none { it == ".." } && path.none(Char::isISOControl)
        if (!inside) return failed("invalid_path", "path must be a file under $ROOM")
        return port.openFile(path, args.text("name")).told()
    }

    private companion object { const val ROOM = "/workspace/" }
}

private class NotifyTool(private val port: SelfPort) : GeneralTool("ezer_notify", Verb.SelfNotify, Risk.Write, Leaves.Phone, "Send a notification", offScreen = true) {
    private val sent = AtomicInteger()

    override val sheet = sheet("title" to textField("Short notification title, in the user's language."), "body" to textField("What happened, in one or two sentences, in the user's language."),
        "screen" to textField("Optional Ezer screen to open from the notification.", SCREENS), required = listOf("title", "body"))

    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val screen = args.screen()
        if (sent.getAndUpdate { minOf(it + 1, MOST) } == MOST) return failed("rate_limited", "At most $MOST notifications per task.", recoverable = false)
        val result = port.notify(args.text("title")!!, args.text("body")!!, screen)
        // One that was never shown is none.
        if (!result.ok) sent.decrementAndGet()
        return result.told()
    }

    private companion object { const val MOST = 3 }
}

private class CopyTool(private val port: SelfPort) : GeneralTool("ezer_copy", Verb.SelfCopy, Risk.Write, Leaves.Phone, "Copy text", offScreen = true) {
    override val sheet = sheet("text" to textField("The text to put on the clipboard."), required = listOf("text"))

    override suspend fun run(args: ToolArgs, call: RunningCall): ToolExecution {
        val text = args.text("text")!!
        return if (port.copy(text)) answer { put("copied", text.length) } else failed("copy_failed", "The clipboard is not available.")
    }
}
