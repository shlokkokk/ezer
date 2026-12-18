package com.shlok.ezer.ui.viewer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.shlok.ezer.ui.FIND_LIMIT
import com.shlok.ezer.ui.MdBlock
import com.shlok.ezer.ui.findRanges

internal class FindState {
    var active by mutableStateOf(false)
        private set
    var query by mutableStateOf("")
        private set
    var count by mutableStateOf(0)
        private set
    var index by mutableStateOf(0)
        private set

    
    var more by mutableStateOf(false)
        private set

    fun open() { active = true }

    fun close() {
        active = false
        query = ""
        count = 0
        index = 0
        more = false
    }

    
    fun updateQuery(value: String) {
        if (value == query) return
        query = value
        index = 0
    }

    fun next() { if (count > 0) index = (index + 1) % count }

    fun prev() { if (count > 0) index = (index + count - 1) % count }

    
    fun report(hits: Int, more: Boolean) {
        count = hits
        this.more = more
        if (index >= count) index = 0
    }
}

internal data class TextHit(val chunk: Int, val range: IntRange)

internal class TextFinds(val hits: List<TextHit>, val more: Boolean) {
    
    val byChunk: Map<Int, List<IntRange>> = hits.groupBy({ it.chunk }, { it.range })
}

internal fun findInChunks(chunks: List<String>, query: String): TextFinds {
    if (query.isEmpty()) return TextFinds(emptyList(), more = false)
    val hits = ArrayList<TextHit>()
    chunks.forEachIndexed { index, chunk ->
        findRanges(chunk, query, FIND_LIMIT + 1 - hits.size).forEach { hits += TextHit(index, it) }
        if (hits.size > FIND_LIMIT) return TextFinds(hits.take(FIND_LIMIT), more = true)
    }
    return TextFinds(hits, more = false)
}

internal data class BlockHit(val block: Int, val text: CharSequence, val occurrence: Int, val piece: Int)

internal class BlockFinds(val hits: List<BlockHit>, val more: Boolean)

internal fun findInBlocks(blocks: List<MdBlock>, query: String): BlockFinds {
    if (query.isEmpty()) return BlockFinds(emptyList(), more = false)
    val hits = ArrayList<BlockHit>()
    val pieces = ArrayList<CharSequence>()
    blocks.forEachIndexed { index, block ->
        pieces.clear()
        block.textPieces(pieces)
        pieces.forEachIndexed { at, piece ->
            findRanges(piece, query, FIND_LIMIT + 1 - hits.size).forEachIndexed { occurrence, _ ->
                hits += BlockHit(index, piece, occurrence, at)
            }
            if (hits.size > FIND_LIMIT) return BlockFinds(hits.take(FIND_LIMIT), more = true)
        }
    }
    return BlockFinds(hits, more = false)
}

internal fun MdBlock.textPieces(out: MutableList<CharSequence>) {
    when (this) {
        is MdBlock.Para -> out += text
        is MdBlock.Heading -> out += text
        is MdBlock.Code -> out += code
        is MdBlock.Quote -> blocks.forEach { it.textPieces(out) }
        is MdBlock.ListBlock -> items.forEach { item -> item.forEach { it.textPieces(out) } }
        is MdBlock.Table -> {
            out += header
            rows.forEach { row -> out += row }
        }
        MdBlock.Rule -> Unit
    }
}
