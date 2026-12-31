package com.shlok.ezer.core.engine.media

import com.shlok.ezer.core.action.ActionRisk
import com.shlok.ezer.core.action.Risk as ApprovalRisk
import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.CapabilityKey
import com.shlok.ezer.core.capability.CapabilityStatus
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.media.ImagePort
import com.shlok.ezer.core.media.StoredImage
import com.shlok.ezer.core.model.ImageAspect
import com.shlok.ezer.core.model.ImageCapabilities
import com.shlok.ezer.core.model.ImageReference
import com.shlok.ezer.core.model.ImageRequest
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.engine.tool.ArgError
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.Entry
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolDef
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.fail
import com.shlok.ezer.core.tool.int
import com.shlok.ezer.core.tool.ok
import com.shlok.ezer.core.tool.str
import com.shlok.ezer.core.tool.strArray
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

private const val IMAGE = "image"

internal class ImageState(
    val port: ImagePort,
    val saveEnabled: Boolean,
    val askBeforeSave: Boolean,
    val allowance: MediaShared.TaskAllowance,
)

internal class ImageCapability(
    private val port: ImagePort,
    private val saveEnabled: Boolean = true,
    private val askBeforeSave: Boolean = false,
    private val maxPerTask: Int = 8,
) : Capability {
    override val id: String = IMAGE
    override val folds: Boolean = true
    private val allowance = MediaShared.TaskAllowance(maxPerTask.coerceAtLeast(0))

    override fun status(): CapabilityStatus = CapabilityStatus.Available

    override fun tools(): List<AgentTool> = buildList {
        add(ImageGenerateTool)
        add(ImageEditTool)
        if (saveEnabled) add(ImageSaveTool(askBeforeSave))
    }

    override fun sections(env: PromptEnv): List<String> =
        MediaShared.capabilitySections(id, tools().mapTo(mutableSetOf()) { it.name }, env)

    override fun onTaskStart(ctx: ToolContext) {
        ctx[KEY] = ImageState(port, saveEnabled, askBeforeSave, allowance)
    }

    companion object {
        val KEY = CapabilityKey<ImageState>("engine_image_state")
    }
}

private fun parseAspect(raw: String?, caps: ImageCapabilities): ImageAspect {
    if (raw == null) {
        return if (ImageAspect.Square in caps.aspects) ImageAspect.Square
        else caps.aspects.firstOrNull() ?: ImageAspect.Square
    }
    val found = ImageAspect.entries.firstOrNull { it.wire == raw }
        ?: throw ArgError("aspect", "unsupported aspect '$raw'")
    if (found !in caps.aspects) {
        throw ArgError("aspect", "unsupported aspect '$raw'; allowed: ${caps.aspects.joinToString { it.wire }}")
    }
    return found
}

private suspend fun runPaidImageCall(
    state: ImageState,
    ctx: ToolContext,
    prompt: String,
    aspect: ImageAspect,
    count: Int,
    references: List<ImageReference>,
    nameHint: String?,
): ToolExecution {
    val usedAfter = state.allowance.reserve(count)
        ?: return fail("task_image_limit_reached", "This task has used ${state.allowance.used} of its ${state.allowance.limit} images. Ask the user before making more, or finish with what you have.")

    val response = try {
        state.port.generate(ImageRequest(prompt = prompt, aspect = aspect, count = count, references = references))
    } catch (c: CancellationException) {
        throw c
    } catch (e: Throwable) {
        if (MediaShared.isSurelyNotBilled(e)) state.allowance.refund(count)
        return MediaErrors.image(e)
    }

    if (response.images.isEmpty()) {
        // Empty list stays used.
        return fail("image_bad_response", "The image service returned no images.", true)
    }

    val stored = mutableListOf<StoredImage>()
    var storeFailure: String? = null
    for ((idx, img) in response.images.withIndex()) {
        try {
            stored += state.port.store(img, nameHint, prompt)
        } catch (c: CancellationException) {
            throw c
        } catch (e: Throwable) {
            storeFailure = "Could not store image ${idx + 1} of ${response.images.size}: ${e.message?.takeWhole(300) ?: "unknown reason"}"
            break
        }
    }

    if (stored.isEmpty()) {
        return fail("image_failed", "The image was made and may be billed, but it could not be stored. ${storeFailure.orEmpty()}".trim(), true)
    }

    val revisedPrompt = response.images.mapNotNull { it.revisedPrompt?.trim()?.takeIf { r -> r.isNotEmpty() } }
        .distinct()
        .joinToString("\n")
        .takeIf { it.isNotEmpty() }

    return ToolExecution(
        content = ok {
            put("model", state.port.modelName)
            put("taskUsed", usedAfter)
            put("taskLimit", state.allowance.limit)
            if (revisedPrompt != null) put("revisedPrompt", revisedPrompt)
            if (storeFailure != null) put("warning", storeFailure)
            put(
                "images",
                buildJsonArray {
                    for (s in stored) {
                        add(
                            buildJsonObject {
                                put("path", s.path)
                                put("bytes", s.bytes)
                                put("width", s.width)
                                put("height", s.height)
                            },
                        )
                    }
                },
            )
        }.content,
        // A model that can see gets each picture that has a path, no other.
        images = if (ctx.config.visionEnabled) response.images.take(stored.size).map { it.bytes } else emptyList(),
    )
}

private val imageGenerateDef = ToolDef(
    name = "image_generate",
    description = Prompts.tool("image_generate"),
    props = linkedMapOf(
        "prompt" to str("What the image should show, 1-4000 characters."),
        "aspect" to str("Aspect ratio the model should produce: 1:1 | 2:3 | 3:2 | 9:16 | 16:9.", enum = listOf("1:1", "2:3", "3:2", "9:16", "16:9")),
        "count" to int("How many images to make, 1-4 (default 1).", min = 1, max = 4),
        "name" to str("Optional file name to suggest, without a path."),
    ),
    required = listOf("prompt"),
)

private val imageEditDef = ToolDef(
    name = "image_edit",
    description = Prompts.tool("image_edit"),
    props = linkedMapOf(
        "paths" to strArray("1-4 workspace image paths to edit, e.g. /workspace/inbox/photo.jpg.", max = 4),
        "prompt" to str("How the image should change, 1-4000 characters."),
        "aspect" to str("Aspect ratio the model should produce: 1:1 | 2:3 | 3:2 | 9:16 | 16:9.", enum = listOf("1:1", "2:3", "3:2", "9:16", "16:9")),
        "count" to int("How many images to make, 1-4 (default 1).", min = 1, max = 4),
        "name" to str("Optional file name to suggest, without a path."),
    ),
    required = listOf("paths", "prompt"),
)

private val imageSaveDef = ToolDef(
    name = "image_save",
    description = Prompts.tool("image_save"),
    props = linkedMapOf(
        "path" to str("Workspace image path, e.g. /workspace/out/images/cat.png."),
        "name" to str("Optional file name to save as, without a path (default: the image's own name)."),
    ),
    required = listOf("path"),
)

internal object ImageGenerateTool : AgentTool {
    override val def = imageGenerateDef
    override val verb = Verb.ImageGenerate
    override val capability = IMAGE
    override val offScreen = true
    override val risk = Risk.Write
    override val logged: Boolean = true
    override val wideTarget: Boolean = true
    override val entry: Entry = Entry.Opens
    override val label: String = "Generate image"

    override fun available(ctx: ToolContext): Boolean = ctx[ImageCapability.KEY] != null

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? = MediaShared.logged(o, "prompt")

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val state = ctx[ImageCapability.KEY] ?: return fail("image_unavailable", "Image tools are unavailable.", false)
        val caps = state.port.capabilities
        val prompt = a.str("prompt", min = 1, max = 4000)!!.trim()
        val nameHint = MediaShared.optionalName(a.o, "name")
        val count = a.int("count", 1, 4) ?: 1
        if (count > caps.maxCount) {
            throw ArgError("count", "must be at most ${caps.maxCount} for ${state.port.modelName}")
        }
        val aspect = parseAspect(a.str("aspect", min = 1, max = 16), caps)
        return runPaidImageCall(state, ctx, prompt, aspect, count, emptyList(), nameHint)
    }
}

internal object ImageEditTool : AgentTool {
    override fun available(ctx: ToolContext): Boolean = ctx[ImageCapability.KEY]?.port?.capabilities?.supportsEdit == true

    override val def = imageEditDef
    override val verb = Verb.ImageEdit
    override val capability = IMAGE
    override val offScreen = true
    override val risk = Risk.Write
    override val logged: Boolean = true
    override val wideTarget: Boolean = true
    override val label: String = "Edit image"

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? = MediaShared.logged(o, "prompt")

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val state = ctx[ImageCapability.KEY] ?: return fail("image_unavailable", "Image tools are unavailable.", false)
        val caps = state.port.capabilities
        if (!caps.supportsEdit) return fail("image_unsupported", "${state.port.modelName} does not support image editing.", false)
        val prompt = a.str("prompt", min = 1, max = 4000)!!.trim()
        val nameHint = MediaShared.optionalName(a.o, "name")
        val count = a.int("count", 1, 4) ?: 1
        if (count > caps.maxCount) {
            throw ArgError("count", "must be at most ${caps.maxCount} for ${state.port.modelName}")
        }
        val aspect = parseAspect(a.str("aspect", min = 1, max = 16), caps)
        val rawPaths = a.strList("paths", min = 1, max = 4, itemMax = 500)!!
        if (rawPaths.size > caps.maxReferences) throw ArgError("paths", "this model takes at most ${caps.maxReferences} reference image(s)")
        val paths = rawPaths.map { MediaShared.requireWorkspacePath(it, "paths") }

        val refs = try {
            paths.map { state.port.readReference(it) }
        } catch (c: CancellationException) {
            throw c
        } catch (e: Throwable) {
            return MediaErrors.image(e)
        }

        return runPaidImageCall(state, ctx, prompt, aspect, count, refs, nameHint)
    }
}

internal class ImageSaveTool(private val askBeforeSave: Boolean = true) : AgentTool {
    override val def = imageSaveDef
    override val verb = Verb.ImageSave
    override val capability = IMAGE
    override val offScreen = true
    override val risk = Risk.Write
    override val logged: Boolean = true
    override val label: String = "Save image"

    override fun available(ctx: ToolContext): Boolean = ctx[ImageCapability.KEY]?.saveEnabled == true

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? =
        (o["path"] as? JsonPrimitive)?.contentOrNull

    // Question lives inside approvalRisk, NOT askFirst.
    override fun approvalRisk(args: JsonObject): ApprovalRisk {
        if (!askBeforeSave) return ApprovalRisk(ActionRisk.Change)
        val rawName = (args["name"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        val rawPath = (args["path"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val label = (rawName ?: rawPath.substringAfterLast('/').ifEmpty { "image" }).takeWhole(120)
        return ApprovalRisk(
            level = ActionRisk.Change,
            ask = ConfirmationRequest(
                action = IrrevAction.other,
                target = "",
                content = "Save image to gallery: $label",
                amount = null,
                app = "ezer:gallery",
            ),
        )
    }

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val state = ctx[ImageCapability.KEY] ?: return fail("image_unavailable", "Image tools are unavailable.", false)
        if (!state.saveEnabled) return fail("image_unsupported", "Saving images to the gallery is disabled.", false)
        val path = MediaShared.requireWorkspacePath(a.str("path", min = 1, max = 500)!!, "path")
        val name = MediaShared.optionalName(a.o, "name")
        return try {
            val saved = state.port.saveToGallery(path, name)
            ok {
                put("path", path)
                put("savedAs", saved.savedAs)
                put("uri", saved.uri)
                put("bytes", saved.bytes)
            }
        } catch (c: CancellationException) {
            throw c
        } catch (e: Throwable) {
            MediaErrors.image(e)
        }
    }
}

internal object ImageGroup {
    val tools: List<AgentTool> = listOf(ImageGenerateTool, ImageEditTool, ImageSaveTool(askBeforeSave = true))
}
