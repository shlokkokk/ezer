package com.shlok.ezer.core.engine.screen

import kotlin.math.abs

object FrameTuning {
    const val GRID_COLS: Int = 24
    const val GRID_ROWS: Int = 48
    /** How much brighter or darker a cell has to be to count. */
    const val CELL_DELTA: Int = 16
    /** Share of the cells of the whole picture. */
    const val FRAME_VISIBLE: Double = 0.01
    /** Share of the cells around the target. */
    const val REGION_VISIBLE: Double = 0.15
    const val FRAME_LARGE: Double = 0.25
}

/** How bright a picture is in each cell of a coarse grid. */
class FrameGrid(val cols: Int, val rows: Int, internal val luma: IntArray) {
    companion object {
        /** Points looked at in each direction of a cell. */
        private const val POINTS = 2

        /** [pixel]: the colour at x, y. Null when the picture is too small. */
        fun sample(width: Int, height: Int, pixel: (Int, Int) -> Int): FrameGrid? {
            val cols = FrameTuning.GRID_COLS
            val rows = FrameTuning.GRID_ROWS
            if (width < cols || height < rows) return null
            fun at(cell: Int, point: Int, size: Int, cells: Int) = cell * size / cells + (2 * point + 1) * (size / cells) / (2 * POINTS)
            return FrameGrid(cols, rows, IntArray(cols * rows) { i ->
                var sum = 0
                for (py in 0 until POINTS) for (px in 0 until POINTS) sum += luma(pixel(at(i % cols, px, width, cols), at(i / cols, py, height, rows)))
                sum / (POINTS * POINTS)
            })
        }

        private fun luma(argb: Int): Int = (30 * (argb shr 16 and 0xff) + 60 * (argb shr 8 and 0xff) + 10 * (argb and 0xff)) / 100
    }
}

/** [whole], [region]: the share of cells that changed. [region] is null when none was named. */
data class FrameChange(val whole: Double, val region: Double?) {
    val visible: Boolean get() = whole >= FrameTuning.FRAME_VISIBLE || (region ?: 0.0) >= FrameTuning.REGION_VISIBLE
    val large: Boolean get() = whole >= FrameTuning.FRAME_LARGE
}

object FrameDiff {
    /** [roi]: left, top, right and bottom, 0 to 999. Null when the two cannot be compared. */
    fun compare(before: FrameGrid?, after: FrameGrid?, roi: List<Int>? = null): FrameChange? {
        if (before == null || after == null || before.cols != after.cols || before.rows != after.rows) return null
        val (cols, rows) = before.cols to before.rows
        fun changed(x: Int, y: Int) = (y * cols + x).let { abs(before.luma[it] - after.luma[it]) > FrameTuning.CELL_DELTA }
        fun share(xs: IntRange, ys: IntRange) = ys.sumOf { y -> xs.count { changed(it, y) } }.toDouble() / (xs.count() * ys.count())
        fun cells(from: Int, to: Int, count: Int): IntRange {
            // Half a cell more on each side, as a highlight reaches past its button.
            fun cell(v: Int, more: Int) = Math.floorDiv(2 * v * count + more, 2_000).coerceIn(0, count - 1)
            return cell(from, -1_000).let { it..maxOf(it, cell(to, 1_000)) }
        }
        return FrameChange(share(0 until cols, 0 until rows), roi?.takeIf { it.size == 4 }?.let { share(cells(it[0], it[2], cols), cells(it[1], it[3], rows)) })
    }
}
