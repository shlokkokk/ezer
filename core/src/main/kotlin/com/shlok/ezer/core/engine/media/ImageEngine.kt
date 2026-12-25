package com.shlok.ezer.core.engine.media

import com.shlok.ezer.core.action.ActionRisk
import com.shlok.ezer.core.action.Risk as ApprovalRisk
import com.shlok.ezer.core.cap.image.IMAGE
import com.shlok.ezer.core.cap.image.ImagePort
import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.CapabilityKey
import com.shlok.ezer.core.capability.CapabilityStatus
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.model.BackupStopped
import com.shlok.ezer.core.model.ImageAspect
import com.shlok.ezer.core.model.ImageCapabilities
import com.shlok.ezer.core.model.ImageError
import com.shlok.ezer.core.model.ImageReference
import com.shlok.ezer.core.model.ImageRequest
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.ArgError
import com.shlok.ezer.core.tool.Args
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
        if (port.capabilities.supportsEdit) add(ImageEditTool)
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
        ?: return fail("task_image_limit_reached", "Image limit for this task (${state.allowance.limit}) has been reached.", false)

    val response = try {
        state.port.generate(ImageRequest(prompt = prompt, aspect = aspect, count = count, references = references))
    } catch (c: CancellationException) {
        throw c
    } catch (e: BackupStopped) {
        if (MediaShared.isSurelyNotBilled(e)) state.allowance.refund(count)
        return fail("image_stopped_by_user", e.message ?: "the user stopped the backup model", false)
    } catch (e: ImageError.Unsupported) {
        state.allowance.refund(count)
        return fail("image_unsupported", e.message ?: "Image request unsupported.", false)
    } catch (e: ImageError.BadImage) {
        // Repair point 9: unreadable picture stays counted.
        return fail("image_bad_response", e.message ?: "Service returned unreadable image.", true)
    } catch (e: ImageError.TooLarge) {
        return fail("image_too_large", e.message ?: "Generated image is too large.", true)
    } catch (e: ImageError.NotFetched) {
        // Repair point 8: made but not downloaded -> image_bad_response, probably billed.
        return fail("image_bad_response", "The image was made and is probably billed, but could not be downloaded: ${e.reason.message}", true)
    } catch (e: ModelError.Proxy) {
        // Proxy failure means request never reached the service -> refund & image_network_failed.
        state.allowance.refund(count)
        return fail("image_network_failed", e.message ?: "Cannot reach the network proxy.", true)
    } catch (e: ModelError.Network) {
        // Repair point 8: answer lost after sending -> image_unconfirmed, not recoverable, keep allowance used.
        return fail("image_unconfirmed", "The connection failed after sending the image request; it may have been billed. Do not retry automatically.", false)
    } catch (e: ModelError.StreamCut) {
        return fail("image_unconfirmed", "The connection closed before the image reply finished; it may have been billed. Do not retry automatically.", false)
    } catch (e: ModelError) {
        if (MediaShared.isSurelyNotBilled(e)) state.allowance.refund(count)
        val (code, recoverable) = MediaShared.mapModelError("image", e)
        return fail(code, e.message ?: "Image generation failed.", recoverable)
    } catch (e: Exception) {
        return fail("image_unconfirmed", "Image request failed after sending; it may have been billed. Do not retry automatically.", false)
    }

    if (response.images.isEmpty()) {
        // Repair point 9: empty list stays used.
        return fail("image_bad_response", "The image service returned no images.", true)
    }

    val stored = mutableListOf<com.shlok.ezer.core.cap.image.StoredImage>()
    var storeFailure: String? = null
    for ((idx, img) in response.images.withIndex()) {
        try {
            stored += state.port.store(img, nameHint, prompt)
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            storeFailure = "Could not store image ${idx + 1} of ${response.images.size}: ${e.message ?: e.javaClass.simpleName}"
            break
        }
    }

    if (stored.isEmpty()) {
        return fail("image_failed", storeFailure ?: "Could not store generated images.", true)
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
        // Repair point 4: give ALL made pictures to a model that can see.
        images = if (ctx.config.visionEnabled) response.images.map { it.bytes } else emptyList(),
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

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val state = ctx[ImageCapability.KEY] ?: return fail("image_unavailable", "Image tools are unavailable.", false)
        val caps = state.port.capabilities
        val prompt = a.str("prompt", min = 1, max = 4000)!!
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
    override val def = imageEditDef
    override val verb = Verb.ImageEdit
    override val capability = IMAGE
    override val offScreen = true
    override val risk = Risk.Write
    override val logged: Boolean = true
    override val wideTarget: Boolean = true
    override val label: String = "Edit image"

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val state = ctx[ImageCapability.KEY] ?: return fail("image_unavailable", "Image tools are unavailable.", false)
        val caps = state.port.capabilities
        if (!caps.supportsEdit) return fail("image_unsupported", "${state.port.modelName} does not support image editing.", false)
        val prompt = a.str("prompt", min = 1, max = 4000)!!
        val nameHint = MediaShared.optionalName(a.o, "name")
        val count = a.int("count", 1, 4) ?: 1
        if (count > caps.maxCount) {
            throw ArgError("count", "must be at most ${caps.maxCount} for ${state.port.modelName}")
        }
        val aspect = parseAspect(a.str("aspect", min = 1, max = 16), caps)
        val rawPaths = a.strList("paths", min = 1, max = 4, itemMax = 500)!!
        if (caps.maxReferences > 0 && rawPaths.size > caps.maxReferences) {
            throw ArgError("paths", "must have at most ${caps.maxReferences} images for ${state.port.modelName}")
        }
        val paths = rawPaths.map { MediaShared.requireWorkspacePath(it, "paths") }

        val refs = try {
            paths.map { state.port.readReference(it) }
        } catch (c: CancellationException) {
            throw c
        } catch (e: ImageError.TooLarge) {
            return fail("image_too_large", e.message ?: "Reference image exceeds size limit.")
        } catch (e: ImageError.BadImage) {
            return fail("image_bad_response", e.message ?: "Invalid reference image.")
        } catch (e: Exception) {
            return fail("image_failed", e.message ?: "Could not read reference image.")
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

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? =
        (o["path"] as? JsonPrimitive)?.contentOrNull

    // Repair point 5: question lives inside approvalRisk, NOT askFirst.
    override fun approvalRisk(args: JsonObject): ApprovalRisk {
        if (!askBeforeSave) return ApprovalRisk(ActionRisk.Change)
        val rawName = (args["name"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        val rawPath = (args["path"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val label = (rawName ?: rawPath.substringAfterLast('/')).take(120)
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
        } catch (e: ImageError.TooLarge) {
            fail("image_too_large", e.message ?: "Image exceeds gallery size limit.")
        } catch (e: ImageError.BadImage) {
            fail("image_bad_response", e.message ?: "Invalid image file.")
        } catch (e: Exception) {
            fail("image_failed", e.message ?: "Could not save image to gallery.")
        }
    }
}

internal object ImageGroup {
    val tools: List<AgentTool> = listOf(ImageGenerateTool, ImageEditTool, ImageSaveTool(askBeforeSave = true))
}
