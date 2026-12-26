package com.shlok.ezer.core.engine.sandbox

import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.screen.vision.ModelImage
import com.shlok.ezer.core.screen.vision.VisionService
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.fail
import com.shlok.ezer.core.tool.okObj
import com.shlok.ezer.core.workspace.WorkspaceFileGate
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put

/** Pictures of the workspace, for a model that sees them itself or for the one that describes them to it. */
internal class PictureFiles(private val gate: WorkspaceFileGate) {

    /** The picture with what is known of it. Null when the file is something else. [seen]: by the model that asked. */
    fun open(place: FilePlace, seen: Boolean): ToolExecution? = naming(place.path) { gate.openRead(place.root, place.rel) }.use { file ->
        val type = FileTypes.picture(file.read(0, TextReader.SNIFF))?.takeIf { it in SEEN } ?: return null
        if (file.size > MAX_BYTES) {
            return fail("file_too_large", "${place.path} is ${file.size shr 20} MB; images over ${MAX_BYTES shr 20} MB are not ${if (seen) "returned" else "viewed"}. Make a smaller copy first.")
        }
        ToolExecution(okObj { put("path", place.path); put("size", file.size); put("type", type) }, image = file.read(0, file.size.toInt()))
    }

    fun openOrRefuse(place: FilePlace): ToolExecution = open(place, seen = false) ?: naming(place.path) { gate.openRead(place.root, place.rel) }.use { file ->
        val type = FileTypes.of(place.path, file.read(0, TextReader.SNIFF))
        val told = fail("not_text", "This file is not an image (png/jpg/webp). ${place.path} is ${file.size} bytes ($type); its content is not returned.").content
        ToolExecution(JsonObject(told + mapOf("size" to JsonPrimitive(file.size), "type" to JsonPrimitive(type))))
    }

    companion object {
        private const val MAX_BYTES = 5L shl 20
        private val SEEN = setOf("image/png", "image/jpeg", "image/webp")
        private const val ALL = "Describe this image and transcribe any text in it."

        /** Asks [vision] about the picture in [found]. A broken one is not sent: the model would make something up, and it would cost money. */
        suspend fun describe(found: ToolExecution, vision: VisionService, question: String?): ToolExecution {
            val picture = found.images.firstOrNull() ?: return found
            if (ModelImage.part(picture, vision.ops) !is Part.Image) return fail("vision_failed", "The image is damaged or of an unsupported kind and could not be read.")
            val seen = try {
                vision.ask(Prompts.role("view_image"), question ?: ALL, listOf(picture))
            } catch (e: ModelError) {
                return fail("vision_failed", "The vision model could not read the image: ${e.message}")
            }
            return ToolExecution(JsonObject(found.content + ("seen" to JsonPrimitive(seen))))
        }
    }
}
