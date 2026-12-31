package com.shlok.ezer.core.cap.image

import com.shlok.ezer.core.action.ActionRisk
import com.shlok.ezer.core.media.ImagePort
import com.shlok.ezer.core.media.StoredImage
import com.shlok.ezer.core.model.BackupStopped
import com.shlok.ezer.core.model.ImageAspect
import com.shlok.ezer.core.model.ImageError
import com.shlok.ezer.core.model.ImageRequest
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.net.neverSent
import com.shlok.ezer.core.prompt.Prompts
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
import com.shlok.ezer.core.tool.okObj
import com.shlok.ezer.core.tool.str
import com.shlok.ezer.core.tool.strArray
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import com.shlok.ezer.core.action.Risk as ApprovalRisk

private const val GALLERY_CONFIRM_APP = "ezer:gallery"

internal object ImageGenerate : AgentTool {
    override val capability: String get() = IMAGE
    override val verb = Verb.ImageGenerate
    override val label = "Generate image"
    override val risk = Risk.Write
    override val offScreen = true
    override val logged = true
    override val wideTarget = true
    override val entry = Entry.Opens
    override val def = ToolDef("image_generate",
        Prompts.tool("image_generate"),
        mapOf(
            "prompt" to str("What the image should show, 1-4000 characters."),
            "aspect" to str("Aspect ratio the model should produce: ${aspects()}.", ImageAspect.entries.map { it.wire }),
            "count" to int("How many images to make, 1-4 (default 1).", 1, 4),
            "name" to str("Optional file name to suggest, without a path."),
        ), listOf("prompt"))

    override fun available(ctx: ToolContext) = ctx[ImageCapability.KEY]?.port != null
    override fun offered(ctx: ToolContext) = available(ctx)

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val cap = ctx[ImageCapability.KEY] ?: return fail("image_unavailable", "No image model is configured.")
        val port = cap.port ?: return fail("image_unavailable", "No image model is configured.")
        val prompt = a.str("prompt", max = 4000)!!.trim()
        val aspect = aspectOf(a.str("aspect"))
        val count = a.int("count", 1, 4) ?: 1
        if (count > port.capabilities.maxCount) throw ArgError("count", "this model makes at most ${port.capabilities.maxCount} images per call")
        if (aspect !in port.capabilities.aspects) throw ArgError("aspect", "this model does not support ${aspect.wire}")
        val name = a.str("name", min = 0, max = 120)?.takeIf { it.isNotBlank() }
        if (!cap.reserve(count)) {
            return fail("task_image_limit_reached",
                "This task has used ${cap.used()} of its ${cap.maxPerTask} images. Ask the user before making more, or finish with what you have.")
        }
        val response = try {
            port.generate(ImageRequest(prompt, aspect, count))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (notMade(e)) cap.refund(count)
            return failure(e)
        }
        if (response.images.isEmpty()) return fail("image_bad_response", "The image service returned no image.")
        val stored = try {
            response.images.map { port.store(it, name, prompt) }
        } catch (e: Throwable) {
            return failure(e)
        }
        return result(port, cap, stored, response.images.map { it.bytes }, ctx, response.images.mapNotNull { it.revisedPrompt })
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? =
        (o["prompt"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.take(200)

    private fun aspects() = ImageAspect.entries.joinToString(" | ") { it.wire }
}

internal object ImageEdit : AgentTool {
    override val capability: String get() = IMAGE
    override val verb = Verb.ImageEdit
    override val label = "Edit image"
    override val risk = Risk.Write
    override val offScreen = true
    override val logged = true
    override val wideTarget = true
    override val def = ToolDef("image_edit",
        Prompts.tool("image_edit"),
        mapOf(
            "paths" to strArray("1-4 workspace image paths to edit, e.g. /workspace/inbox/photo.jpg.", 4),
            "prompt" to str("How the image should change, 1-4000 characters."),
            "aspect" to str("Aspect ratio the model should produce: ${aspects()}.", ImageAspect.entries.map { it.wire }),
            "count" to int("How many images to make, 1-4 (default 1).", 1, 4),
            "name" to str("Optional file name to suggest, without a path."),
        ), listOf("paths", "prompt"))

    override fun available(ctx: ToolContext) = ctx[ImageCapability.KEY]?.port?.capabilities?.supportsEdit == true

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val cap = ctx[ImageCapability.KEY] ?: return fail("image_unavailable", "No image model is configured.")
        val port = cap.port ?: return fail("image_unavailable", "No image model is configured.")
        val paths = a.strList("paths", 1, port.capabilities.maxReferences.coerceAtLeast(1), itemMax = 500)!!
        if (paths.size > port.capabilities.maxReferences) {
            throw ArgError("paths", "this model takes at most ${port.capabilities.maxReferences} reference image(s)")
        }
        val prompt = a.str("prompt", max = 4000)!!.trim()
        val aspect = aspectOf(a.str("aspect"))
        val count = a.int("count", 1, 4) ?: 1
        if (count > port.capabilities.maxCount) throw ArgError("count", "this model makes at most ${port.capabilities.maxCount} images per call")
        if (aspect !in port.capabilities.aspects) throw ArgError("aspect", "this model does not support ${aspect.wire}")
        val references = try {
            paths.map { port.readReference(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            return failure(e)
        }
        val name = a.str("name", min = 0, max = 120)?.takeIf { it.isNotBlank() }
        if (!cap.reserve(count)) {
            return fail("task_image_limit_reached",
                "This task has used ${cap.used()} of its ${cap.maxPerTask} images. Ask the user before making more, or finish with what you have.")
        }
        val response = try {
            port.generate(ImageRequest(prompt, aspect, count, references))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (notMade(e)) cap.refund(count)
            return failure(e)
        }
        if (response.images.isEmpty()) return fail("image_bad_response", "The image service returned no image.")
        val stored = try {
            response.images.map { port.store(it, name, prompt) }
        } catch (e: Throwable) {
            return failure(e)
        }
        return result(port, cap, stored, response.images.map { it.bytes }, ctx, response.images.mapNotNull { it.revisedPrompt })
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? =
        (o["prompt"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.take(200)

    private fun aspects() = ImageAspect.entries.joinToString(" | ") { it.wire }
}

internal class ImageSave(private val ask: Boolean) : AgentTool {
    override val capability: String get() = IMAGE
    override val verb = Verb.ImageSave
    override val label = "Save image"
    override val risk = Risk.Write
    override val offScreen = true
    override val logged = true
    override val def = ToolDef("image_save",
        Prompts.tool("image_save"),
        mapOf(
            "path" to str("Workspace image path, e.g. /workspace/out/images/cat.png."),
            "name" to str("Optional file name to save as, without a path (default: the image's own name)."),
        ), listOf("path"))

    override fun available(ctx: ToolContext) = ctx[ImageCapability.KEY]?.let { it.port != null && it.saveEnabled } == true

    
    override fun approvalRisk(args: JsonObject): ApprovalRisk = if (ask) {
        ApprovalRisk(ActionRisk.Change, ask = ConfirmationRequest(
            IrrevAction.other, "", "Save image to gallery: ${nameOf(args)}", null, GALLERY_CONFIRM_APP,
        ))
    } else {
        ApprovalRisk(ActionRisk.Change)
    }

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val cap = ctx[ImageCapability.KEY] ?: return fail("image_unavailable", "No image model is configured.")
        val port = cap.port ?: return fail("image_unavailable", "No image model is configured.")
        val path = a.str("path", max = 500)!!
        return try {
            val saved = port.saveToGallery(path, a.str("name", max = 120))
            ToolExecution(okObj {
                put("path", path)
                put("savedAs", saved.savedAs)
                put("uri", saved.uri)
                put("bytes", saved.bytes)
            })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            failure(e)
        }
    }

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? =
        (o["path"] as? kotlinx.serialization.json.JsonPrimitive)?.content

    private fun nameOf(args: JsonObject): String =
        ((args["name"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
            ?: (args["path"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.substringAfterLast('/')
            ?: "image").take(120)
}

private fun result(
    port: ImagePort,
    cap: ImageCapability,
    stored: List<StoredImage>,
    bytes: List<ByteArray>,
    ctx: ToolContext,
    revised: List<String>,
): ToolExecution = ToolExecution(okObj {
    put("model", port.modelName)
    put("taskUsed", cap.used())
    put("taskLimit", cap.maxPerTask)
    if (revised.isNotEmpty()) put("revisedPrompt", revised.singleOrNull() ?: revised.joinToString("\n"))
    putJsonArray("images") {
        stored.forEach { img ->
            addJsonObject {
                put("path", img.path)
                put("bytes", img.bytes)
                put("width", img.width)
                put("height", img.height)
            }
        }
    }
}, images = if (ctx.config.visionEnabled) bytes else emptyList())

/**
 * Whether the service surely made no image, so that the task gets its allowance back. A lost answer or a server error
 * leaves that open, and the image may be billed. With backup models this has to hold for each model that was asked.
 */
private fun notMade(e: Throwable): Boolean = when (e) {
    is ImageError.Unsupported, is ModelError.Auth, is ModelError.IllegalHeader, is ModelError.QuotaExceeded,
    is ModelError.RateLimited, is ModelError.ContentRefused, is ModelError.ContextTooLong, is ModelError.ModelNotFound,
    is ModelError.ModelNotAvailable, is ModelError.ReasoningEffortRejected, is ModelError.Proxy -> true
    is ModelError.Server -> e.status in 400..499 || e.status == 503 || e.status == 529
    is ModelError.Network -> neverSent(e)
    else -> false
} && e.suppressed.all { it !is ModelError && it !is ImageError || notMade(it) }

private fun failure(e: Throwable): ToolExecution = when (e) {
    is BackupStopped -> fail("image_stopped_by_user", "The image model ${e.failed} failed and the user stopped the backup model. Do not try again unless the user asks.", recoverable = false)
    is ImageError.Unsupported -> fail("image_unsupported", e.message ?: "This image model does not support that request.")
    is ImageError.BadImage -> fail("image_bad_response", e.message ?: "The image service returned something that is not an image.")
    is ImageError.NotFetched -> fail("image_bad_response", "The image was made, but it could not be downloaded. It is probably billed; ask the user before making it again.")
    is ImageError.TooLarge -> fail("image_too_large", "The image is larger than 20 MB; make a smaller one or choose another model.")
    is ModelError.Auth -> fail("image_auth_failed", "The image service rejected the API key or does not allow this model. Check Settings › Models › Image model.", recoverable = false)
    is ModelError.QuotaExceeded -> fail("image_quota_exceeded", "The image service's quota is used up. Tell the user; do not retry.", recoverable = false)
    is ModelError.RateLimited -> fail("image_rate_limited", "The image service is rate limiting. Wait a little, then try once more if the task still needs it.")
    is ModelError.ContentRefused -> fail("image_content_filtered", "The image service refused this content. Rephrase the request or ask the user; do not try to bypass the filter.")
    is ModelError.ModelNotFound -> fail("image_model_missing", "The image service does not have this model. Check the model name in Settings › Models › Image model.", recoverable = false)
    is ModelError.ModelNotAvailable -> fail("image_model_unavailable", "This account cannot use this image model. Check Settings › Models › Image model or the provider's console.", recoverable = false)
    is ModelError.Network, is ModelError.Proxy ->
        if (e is ModelError.Proxy || neverSent(e)) fail("image_network_failed", "Could not reach the image service. Check the network or proxy, then try again.")
        else fail("image_unconfirmed", "The answer was lost after the request was sent, so the image may have been made and billed. Do not try again unless the user asks.", recoverable = false)
    is ModelError.Server -> fail("image_server_error", "The image service had a server error. Try again later.")
    is ModelError.BadResponse -> fail("image_bad_response", "The image service returned something unreadable (${e.message ?: "bad response"}).")
    else -> fail("image_failed", e.message?.take(300) ?: "Image generation failed.")
}

private fun aspectOf(wire: String?): ImageAspect =
    if (wire == null) ImageAspect.Square
    else ImageAspect.entries.firstOrNull { it.wire == wire }
        ?: throw ArgError("aspect", "must be one of ${ImageAspect.entries.joinToString(" | ") { it.wire }}")
