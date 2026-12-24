package com.shlok.ezer.core.screen.vision

interface ImageOps {
    fun size(img: ByteArray): Pair<Int, Int>

    
    fun aHash(img: ByteArray): Long

    
    fun toJpeg(img: ByteArray, maxSide: Int = 1280, quality: Int = 80): ByteArray

    
    fun drawFrame(img: ByteArray, box: IntArray, expandPx: Int = 3, strokePx: Int = 4): ByteArray

    /** The picture with the [boxes] painted black, given in the 0 to 999 scale of the screen. */
    fun cover(img: ByteArray, boxes: List<IntArray>): ByteArray

    fun crop(img: ByteArray, box: IntArray): ByteArray

    fun scale(img: ByteArray, factor: Double): ByteArray

    
    fun pixels(img: ByteArray): IntArray

    
    fun isMostlyBlack(img: ByteArray): Boolean
}

fun hamming(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)
