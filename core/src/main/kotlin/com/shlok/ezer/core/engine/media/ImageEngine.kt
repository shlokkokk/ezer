package com.shlok.ezer.core.engine.media

import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.CapabilityKey
import com.shlok.ezer.core.capability.CapabilityStatus
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.model.GeneratedImage
import com.shlok.ezer.core.model.ImageAspect
import com.shlok.ezer.core.model.ImageCapabilities
import com.shlok.ezer.core.model.ImageError
import com.shlok.ezer.core.model.ImageReference
import com.shlok.ezer.core.model.ImageRequest
import com.shlok.ezer.core.model.ImageResponse
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.ArgError
import com.shlok.ezer.core.tool.Args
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
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

const val IMAGE = "image"

class StoredImage(val path: String, val bytes: Int, val width: Int, val height: Int)

class SavedImage(val savedAs: String, val uri: String, val bytes: Long)

interface ImagePort {
    val modelName: String
    val capabilities: ImageCapabilities
    suspend fun generate(request: ImageRequest): ImageResponse
    suspend fun readReference(path: String): ImageReference
    suspend fun store(image: GeneratedImage, nameHint: String?, prompt: String): StoredImage
    suspend fun saveToGallery(path: String, name: String?): SavedImage
}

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
    private val allowance = MediaShared.TaskAllowance(maxPerTask.coerceAtLeast(0))

    override fun status(): CapabilityStatus = CapabilityStatus.Available

    override fun tools(): List<AgentTool> = buildList {
        add(ImageGenerateTool)
        if (port.capabilities.supportsEdit) add(ImageEditTool)
        if (saveEnabled) add(ImageSaveTool(askBeforeSave))
    }

    override fun sections(env: PromptEnv): List<String> = emptyList()

    override fun onTaskStart(ctx: ToolContext) {
        ctx[KEY] = ImageState(port, saveEnabled, askBeforeSave, allowance)
    }

    companion object {
        val KEY = CapabilityKey<ImageState>("engine_image_state")
    }
}

private fun parseAspect(raw: String?, caps: ImageCapabilities): ImageAspect {
    if (raw == null) return if (ImageAspect.Square in caps.aspects) ImageAspect.Square else caps.aspects.firstOrNull() ?: ImageAspect.Square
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
        // Uncertain whether the paid service generated the image; keep allowance used (fixes F6).
        throw c
    } catch (e: ImageError.Unsupported) {
        state.allowance.refund(count)
        return fail("image_unsupported", e.message ?: "Image request unsupported.", false)
    } catch (e: ImageError.BadImage) {
        state.allowance.refund(count)
        return fail("image_bad_response", e.message ?: "Service returned invalid image.", true)
    } catch (e: ImageError.TooLarge) {
        return fail("image_too_large", e.message ?: "Generated image is too large.", true)
    } catch (e: ImageError.NotFetched) {
        // Service already generated the image, so DO NOT refund allowance.
        return fail("image_network_failed", e.message ?: "Image was made but could not be downloaded.", true)
    } catch (e: ModelError) {
        if (MediaShared.isSurelyNotBilled(e)) state.allowance.refund(count)
        val (code, recoverable) = MediaShared.mapModelError("image", e)
        return fail(code, e.message ?: "Image generation failed.", recoverable)
    } catch (e: Exception) {
        // Unknown error after calling the paid service: do NOT refund (fixes F6).
        return fail("image_failed", e.message ?: "Image generation failed; it may have been billed.", true)
    }

    if (response.images.isEmpty()) {
        state.allowance.refund(count)
        return fail("image_bad_response", "The image service returned no images.", true)
    }

    val stored = mutableListOf<StoredImage>()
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
        image = if (ctx.config.visionEnabled) response.images.first().bytes else null,
    )
}

private val imageGenerateDef = ToolDef(
    name = "image_generate",
    description = "Generate one or more images with the configured paid image model and save them under /workspace/.",
    props = mapOf(
        "prompt" to str("Prompt describing the image (up to 4000 chars)."),
        "aspect" to str("Aspect ratio (default 1:1)."),
        "count" to int("Number of images (1-4, default 1).", min = 1, max = 4),
        "name" to str("Optional output filename hint (up to 120 chars)."),
    ),
    required = listOf("prompt"),
)

private val imageEditDef = ToolDef(
    name = "image_edit",
    description = "Edit an image (with optional reference images) from /workspace/ using the paid image model.",
    props = mapOf(
        "paths" to strArray("1-4 image paths under /workspace/. First path is the image to edit.", max = 4),
        "prompt" to str("Edit instructions (up to 4000 chars)."),
        "aspect" to str("Aspect ratio (default 1:1)."),
        "count" to int("Number of edited images (1-4, default 1).", min = 1, max = 4),
        "name" to str("Optional output filename hint (up to 120 chars)."),
    ),
    required = listOf("paths", "prompt"),
)

private val imageSaveDef = ToolDef(
    name = "image_save",
    description = "Save an image from /workspace/ to the phone's gallery.",
    props = mapOf(
        "path" to str("Image path under /workspace/."),
        "name" to str("Optional gallery filename (up to 120 chars)."),
    ),
    required = listOf("path"),
)

internal object ImageGenerateTool : AgentTool {
    override val def = imageGenerateDef
    override val verb = Verb.ImageGenerate
    override val capability = IMAGE
    override val offScreen = true
    override val risk = Risk.External

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val state = ctx[ImageCapability.KEY] ?: return fail("image_unavailable", "Image port is unavailable.", false)
        val caps = state.port.capabilities
        // Validate ALL inputs before taking allowance or paying (fixes F3).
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
    override val risk = Risk.External

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val state = ctx[ImageCapability.KEY] ?: return fail("image_unavailable", "Image port is unavailable.", false)
        val caps = state.port.capabilities
        if (!caps.supportsEdit) return fail("image_unsupported", "${state.port.modelName} does not support image editing.", false)
        // Validate ALL inputs before reading references or taking allowance (fixes F3).
        val prompt = a.str("prompt", min = 1, max = 4000)!!
        val nameHint = MediaShared.optionalName(a.o, "name")
        val count = a.int("count", 1, 4) ?: 1
        if (count > caps.maxCount) {
            throw ArgError("count", "must be at most ${caps.maxCount} for ${state.port.modelName}")
        }
        val aspect = parseAspect(a.str("aspect", min = 1, max = 16), caps)
        val rawPaths = a.strList("paths", min = 1, max = 4, itemMax = 500)!!
        if (rawPaths.size > caps.maxReferences && caps.maxReferences > 0) {
            throw ArgError("paths", "must have at most ${caps.maxReferences} images for ${state.port.modelName}")
        }
        val paths = rawPaths.map { MediaShared.requireWorkspacePath(it, "paths") }

        // Read references BEFORE taking allowance so bad files never waste quota.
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

    override fun askFirst(args: JsonObject): ConfirmationRequest? {
        if (!askBeforeSave) return null
        val rawName = (args["name"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        val rawPath = (args["path"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val label = (rawName ?: rawPath.substringAfterLast('/')).take(120)
        return ConfirmationRequest(
            action = IrrevAction.submit,
            target = "gallery",
            content = label,
            amount = null,
            app = "ezer:gallery",
        )
    }

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val state = ctx[ImageCapability.KEY] ?: return fail("image_unavailable", "Image port is unavailable.", false)
        if (!state.saveEnabled) return fail("image_unsupported", "Saving images to the gallery is disabled.", false)
        val path = MediaShared.requireWorkspacePath(a.str("path", min = 1, max = 500)!!, "path")
        val name = MediaShared.optionalName(a.o, "name")
        return try {
            val saved = state.port.saveToGallery(path, name)
            ok {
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
