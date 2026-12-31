package com.shlok.ezer.core.engine.web

import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.core.screen.observation.Trust
import com.shlok.ezer.core.screen.uistate.DwellStop
import com.shlok.ezer.core.screen.uistate.ScreenFamily
import com.shlok.ezer.core.screen.uistate.dwellStopped
import com.shlok.ezer.core.engine.screen.session.session
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.engine.tool.ArgError
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolDef
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.failCode
import kotlinx.serialization.json.JsonObject

const val WEB: String = "web"

/** What the screen tools need to know to work on a web page. */
val WEB_FAMILY: ScreenFamily = ScreenFamily(
    id = WEB, snapshotPrefix = "w", placeKey = ScreenFamily.SITE_PLACE,
    // Enter twice, Backspace, Delete, Tab, the arrows and the two page keys.
    keys = setOf(66, 160, 67, 112, 61, 19, 20, 21, 22, 92, 93),
    keysHint = "on a web page only Enter, Backspace, Delete, Tab, arrow and page keys are allowed",
    ownPrompts = setOf("observe", "back"), emptyHint = "empty_page",
)

/** The tools that only a browser has. [WebGroup] adds the ones that every screen has. */
internal val WEB_ONLY_TOOLS: List<AgentTool> = listOf(
    NavigateTool, ReadPageTool, EvaluateJsTool, SiteCommandTool, TabsTool, DownloadsTool, UploadTool, SiteModeTool, PageScriptTool, InteractTool, CaptureTool, WaitForTool, KeepOpenTool,
)

internal val ToolContext.web: WebCapability? get() = this[WebCapability.KEY]

/** What was read of the screen no longer fits: a tap by place has to look again. */
internal fun ToolContext.forgetScreen() { session.lastSnapshot = null }

internal sealed class WebTool(
    private val toolName: String, final override val verb: Verb, final override val risk: Risk, final override val label: String?,
    fields: Map<String, JsonObject> = emptyMap(), required: List<String> = emptyList(), words: List<Pair<String, Any?>> = emptyList(),
) : AgentTool {
    final override val def = ToolDef(toolName, Prompts.tool(toolName, *words.toTypedArray()), fields, required)
    final override val capability get() = WEB
    override fun available(ctx: ToolContext) = ctx.web?.port != null

    protected abstract suspend fun work(a: Args, port: WebPort, ctx: ToolContext): ToolExecution

    final override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val port = ctx.web?.port ?: return failCode("no_tab_open")
        return try {
            work(a, port, ctx)
        } catch (_: WebTabCrashed) {
            failCode("tab_crashed")
        } catch (_: WebTabHandedOver) {
            failCode("handed_over")
        } catch (_: WebDialogOpen) {
            failCode(DIALOG_OPEN)
        } catch (_: WebTabIsUsers) {
            failCode("users_page")
        } catch (_: DevtoolsUnavailable) {
            failCode(DEVTOOLS_UNAVAILABLE)
        } catch (e: DwellStop) {
            dwellStopped(e)
        }
    }

    override fun toString() = toolName
}

internal val ToolExecution.worked: Boolean get() = content.flag("ok")

internal fun Args.choice(name: String, options: List<String>, message: String): String = str(name)!!.takeIf { it in options } ?: throw ArgError(name, message)

/** What a page says is never taken for something the user or Ezer said. */
internal fun fromPage(kind: ObsKind, text: String, place: Place?, title: String? = null, authored: String? = null): List<Observation> =
    if (text.isBlank()) emptyList() else listOf(Observation(kind, text, source = WEB, place = place, title = title, trust = Trust.Untrusted, authored = authored))
