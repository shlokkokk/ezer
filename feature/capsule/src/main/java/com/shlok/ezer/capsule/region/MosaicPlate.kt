package com.shlok.ezer.capsule.region

import android.graphics.Bitmap
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize

internal class MosaicPlate {
    private var base: IntArray? = null
    private var baked: IntArray? = null
    private var width = 0
    private var height = 0
    private var stamp: List<RegionMark.Mosaic> = emptyList()
    private var uploaded: List<RegionMark.Mosaic> = emptyList()
    private val patches = ArrayList<Bitmap>()

    fun dispose() {
        patches.forEach { if (!it.isRecycled) it.recycle() }
        patches.clear()
    }

    fun draw(
        scope: DrawScope,
        src: Bitmap,
        dst: ViewRect,
        map: FrameMap,
        marks: List<RegionMark>,
        preview: RegionMark.Mosaic?,
    ) {
        if (src.isRecycled) return
        val mosaics = marks.filterIsInstance<RegionMark.Mosaic>()
        if (mosaics.isEmpty() && preview == null) return
        sync(src, mosaics)
        val pixels = baked ?: return
        val dirty = uploaded != mosaics
        if (dirty) uploaded = mosaics
        scope.clipRect(dst.l, dst.t, dst.r, dst.b) {
            mosaics.forEachIndexed { index, mark ->
                val area = mosaicStrokeBounds(width, height, mark.points, mark.radius) ?: return@forEachIndexed
                val bmp = bitmapAt(index, area.width, area.height)
                if (dirty) bmp.setPixels(slice(pixels, area), 0, area.width, 0, 0, area.width, area.height)
                blit(map, area, bmp)
            }
            if (preview != null && preview.points.isNotEmpty()) {
                val patch = mosaicPatch(pixels, width, height, preview.points, preview.radius) ?: return@clipRect
                val bmp = bitmapAt(mosaics.size, patch.first.width, patch.first.height)
                bmp.setPixels(patch.second, 0, patch.first.width, 0, 0, patch.first.width, patch.first.height)
                blit(map, patch.first, bmp)
            }
        }
    }

    private fun sync(src: Bitmap, mosaics: List<RegionMark.Mosaic>) {
        if (base == null || width != src.width || height != src.height) {
            width = src.width
            height = src.height
            base = IntArray(width * height).also { src.getPixels(it, 0, width, 0, 0, width, height) }
            baked = null
            stamp = emptyList()
        }
        if (baked != null && stamp == mosaics) return
        var px = base ?: return
        for (mark in mosaics) px = mosaicStrokePixels(px, width, height, mark.points, mark.radius)
        baked = if (mosaics.isEmpty()) base else px
        stamp = mosaics
    }

    private fun slice(pixels: IntArray, area: PxRect): IntArray {
        val out = IntArray(area.width * area.height)
        for (row in 0 until area.height) {
            System.arraycopy(pixels, (area.t + row) * width + area.l, out, row * area.width, area.width)
        }
        return out
    }

    private fun bitmapAt(index: Int, w: Int, h: Int): Bitmap {
        val widthPx = w.coerceAtLeast(1)
        val heightPx = h.coerceAtLeast(1)
        while (patches.size <= index) patches.add(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888))
        val current = patches[index]
        if (!current.isRecycled && current.width == widthPx && current.height == heightPx) return current
        if (!current.isRecycled) current.recycle()
        return Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888).also { patches[index] = it }
    }

    private fun DrawScope.blit(map: FrameMap, area: PxRect, bmp: Bitmap) {
        val (x1, y1) = map.bitmapToView(area.l.toFloat(), area.t.toFloat())
        val (x2, y2) = map.bitmapToView(area.r.toFloat(), area.b.toFloat())
        drawImage(
            bmp.asImageBitmap(),
            dstOffset = IntOffset(x1.toInt(), y1.toInt()),
            dstSize = IntSize((x2 - x1).toInt().coerceAtLeast(1), (y2 - y1).toInt().coerceAtLeast(1)),
            filterQuality = FilterQuality.None,
        )
    }
}
