package com.shlok.ezer.core.cap.image

import com.shlok.ezer.core.model.GeneratedImage
import com.shlok.ezer.core.model.ImageCapabilities
import com.shlok.ezer.core.model.ImageReference
import com.shlok.ezer.core.model.ImageRequest
import com.shlok.ezer.core.model.ImageResponse

interface ImagePort {
    
    val modelName: String

    
    val capabilities: ImageCapabilities

    
    suspend fun generate(request: ImageRequest): ImageResponse

    
    suspend fun readReference(path: String): ImageReference

    
    suspend fun store(image: GeneratedImage, nameHint: String?, prompt: String): StoredImage

    
    suspend fun saveToGallery(path: String, name: String?): SavedImage
}

class StoredImage(val path: String, val bytes: Int, val width: Int, val height: Int)

class SavedImage(val savedAs: String, val uri: String, val bytes: Long)
