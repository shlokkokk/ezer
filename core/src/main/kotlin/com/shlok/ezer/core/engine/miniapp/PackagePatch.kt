package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.FileChange
import com.shlok.ezer.core.miniapp.MiniAppJson
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.Rename
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** Applies RFC 6902 JSON Patch operations to manifests and edit lists to files. */
object PackagePatch {
    private val TABLE_COL_PATH = Regex("^/tables/([^/]+)/columns/([^/]+)$")

    fun manifest(base: JsonObject, ops: JsonArray): Result<Pair<JsonObject, List<Rename>>> = runCatching {
        var root: JsonElement = base
        val rawRenames = mutableListOf<Rename>()

        for ((index, opEl) in ops.withIndex()) {
            val opObj = opEl as? JsonObject
                ?: throw IllegalArgumentException("patch #$index must be an object")
            val op = opObj["op"]?.let { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
                ?: throw IllegalArgumentException("patch #$index missing \"op\"")
            val path = opObj["path"]?.let { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
                ?: throw IllegalArgumentException("patch #$index missing \"path\"")
            val tokens = decodePointer(path)

            when (op) {
                "add" -> {
                    val value = opObj["value"] ?: throw IllegalArgumentException("patch #$index missing \"value\"")
                    root = applyAdd(root, tokens, value)
                }
                "replace" -> {
                    val value = opObj["value"] ?: throw IllegalArgumentException("patch #$index missing \"value\"")
                    root = applyReplace(root, tokens, value)
                }
                "remove" -> {
                    root = applyRemove(root, tokens)
                }
                "move" -> {
                    val fromPath = opObj["from"]?.let { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
                        ?: throw IllegalArgumentException("patch #$index missing \"from\"")
                    if (fromPath == path || path.startsWith("$fromPath/")) {
                        throw IllegalArgumentException("patch #$index cannot move path into itself")
                    }
                    val fromMatch = TABLE_COL_PATH.matchEntire(fromPath)
                    val toMatch = TABLE_COL_PATH.matchEntire(path)
                    if (fromMatch != null || toMatch != null) {
                        val fTable = fromMatch?.groupValues?.get(1)?.let(::unescapeToken)
                        val tTable = toMatch?.groupValues?.get(1)?.let(::unescapeToken)
                        if (fromMatch != null && toMatch != null && fTable != tTable) {
                            throw IllegalArgumentException("patch #$index cannot move column between tables")
                        }
                        if (fromMatch != null && toMatch != null && fTable == tTable) {
                            val fromCol = unescapeToken(fromMatch.groupValues[2])
                            val toCol = unescapeToken(toMatch.groupValues[2])
                            rawRenames += Rename(fTable!!, fromCol, toCol)
                        }
                    }
                    val fromTokens = decodePointer(fromPath)
                    val moved = getAt(root, fromTokens)
                    root = applyRemove(root, fromTokens)
                    root = applyAdd(root, tokens, moved)
                }
                else -> throw IllegalArgumentException("patch #$index unsupported op \"$op\"")
            }
        }

        val resultObj = root as? JsonObject ?: throw IllegalArgumentException("patched manifest must be an object")
        val oldManifest = runCatching { MiniAppJson.decodeFromJsonElement(MiniAppManifest.serializer(), base) }.getOrNull()
        val newManifest = runCatching { MiniAppJson.decodeFromJsonElement(MiniAppManifest.serializer(), resultObj) }.getOrNull()
        val collapsed = if (oldManifest != null && newManifest != null) {
            collapseRenames(rawRenames, oldManifest, newManifest)
        } else {
            rawRenames.filter { it.from != it.to }
        }
        resultObj to collapsed
    }

    internal fun patchManifest(base: MiniAppManifest, ops: JsonArray): Pair<MiniAppManifest, List<Rename>> {
        val baseObj = MiniAppJson.encodeToJsonElement(MiniAppManifest.serializer(), base) as JsonObject
        val (patchedObj, renames) = manifest(baseObj, ops).getOrThrow()
        val updated = MiniAppJson.decodeFromJsonElement(MiniAppManifest.serializer(), patchedObj)
        return updated to renames
    }

    fun files(base: Map<String, ByteArray>, changes: List<FileChange>): Result<Map<String, ByteArray>> = runCatching {
        val out = LinkedHashMap<String, ByteArray>(base)
        for (change in changes) {
            val issue = MiniAppStore.pathIssue(change.path)
            if (issue != null) throw IllegalArgumentException("${change.path}: $issue")

            val modes = listOf(change.content != null, change.edits.isNotEmpty(), change.delete).count { it }
            if (modes != 1) {
                throw IllegalArgumentException("${change.path}: set exactly one of content, edits, or delete")
            }

            when {
                change.delete -> out.remove(change.path)
                change.content != null -> out[change.path] = change.content!!.toByteArray(Charsets.UTF_8)
                else -> {
                    val existing = out[change.path]
                        ?: throw IllegalArgumentException("${change.path}: file does not exist")
                    var text = decodeUtf8(change.path, existing)
                    for (edit in change.edits) {
                        if (edit.find.isEmpty()) {
                            throw IllegalArgumentException("${change.path}: edit find must not be empty")
                        }
                        val count = countOccurrences(text, edit.find)
                        if (count != edit.expect) {
                            throw IllegalArgumentException("${change.path}: expected ${edit.expect} match(es) for edit, found $count")
                        }
                        text = text.replace(edit.find, edit.replace)
                    }
                    out[change.path] = text.toByteArray(Charsets.UTF_8)
                }
            }
        }
        out
    }

    private fun collapseRenames(
        raw: List<Rename>,
        old: MiniAppManifest,
        new: MiniAppManifest,
    ): List<Rename> {
        if (raw.isEmpty()) return emptyList()
        val byTable = LinkedHashMap<String, MutableMap<String, String>>()
        for (r in raw) {
            val map = byTable.getOrPut(r.table) { LinkedHashMap() }
            val origin = map.entries.firstOrNull { it.value == r.from }
            if (origin != null) {
                map[origin.key] = r.to
            } else {
                map[r.from] = r.to
            }
        }
        val out = mutableListOf<Rename>()
        for ((table, mapping) in byTable) {
            val oldCols = old.tables[table]?.columns ?: continue
            val newCols = new.tables[table]?.columns ?: continue
            for ((from, to) in mapping) {
                if (from != to && from in oldCols && to in newCols) {
                    out += Rename(table, from, to)
                }
            }
        }
        return out
    }

    private fun decodePointer(path: String): List<String> {
        if (path.isEmpty()) return emptyList()
        if (!path.startsWith('/')) throw IllegalArgumentException("invalid JSON pointer \"$path\"")
        return path.substring(1).split('/').map(::unescapeToken)
    }

    private fun unescapeToken(token: String): String =
        token.replace("~1", "/").replace("~0", "~")

    private fun getAt(root: JsonElement, tokens: List<String>): JsonElement {
        var cur = root
        for (t in tokens) {
            cur = when (cur) {
                is JsonObject -> cur[t] ?: throw IllegalArgumentException("missing path token \"$t\"")
                is JsonArray -> {
                    val idx = t.toIntOrNull() ?: throw IllegalArgumentException("bad array index \"$t\"")
                    cur.getOrNull(idx) ?: throw IllegalArgumentException("array index out of bounds: $idx")
                }
                else -> throw IllegalArgumentException("cannot traverse scalar at \"$t\"")
            }
        }
        return cur
    }

    private fun applyAdd(node: JsonElement, tokens: List<String>, value: JsonElement): JsonElement {
        if (tokens.isEmpty()) return value
        val head = tokens.first()
        val tail = tokens.drop(1)
        return when (node) {
            is JsonObject -> {
                val map = LinkedHashMap(node)
                map[head] = if (tail.isEmpty()) value else applyAdd(map[head] ?: JsonObject(emptyMap()), tail, value)
                JsonObject(map)
            }
            is JsonArray -> {
                val list = node.toMutableList()
                if (tail.isEmpty()) {
                    if (head == "-") list.add(value)
                    else {
                        val idx = head.toIntOrNull() ?: throw IllegalArgumentException("bad array index \"$head\"")
                        if (idx !in 0..list.size) throw IllegalArgumentException("array index out of bounds: $idx")
                        list.add(idx, value)
                    }
                } else {
                    val idx = head.toIntOrNull() ?: throw IllegalArgumentException("bad array index \"$head\"")
                    if (idx !in list.indices) throw IllegalArgumentException("array index out of bounds: $idx")
                    list[idx] = applyAdd(list[idx], tail, value)
                }
                JsonArray(list)
            }
            else -> throw IllegalArgumentException("cannot add into scalar at \"$head\"")
        }
    }

    private fun applyReplace(node: JsonElement, tokens: List<String>, value: JsonElement): JsonElement {
        if (tokens.isEmpty()) return value
        val head = tokens.first()
        val tail = tokens.drop(1)
        return when (node) {
            is JsonObject -> {
                if (head !in node) throw IllegalArgumentException("missing path token \"$head\"")
                val map = LinkedHashMap(node)
                map[head] = if (tail.isEmpty()) value else applyReplace(map.getValue(head), tail, value)
                JsonObject(map)
            }
            is JsonArray -> {
                val idx = head.toIntOrNull() ?: throw IllegalArgumentException("bad array index \"$head\"")
                if (idx !in node.indices) throw IllegalArgumentException("array index out of bounds: $idx")
                val list = node.toMutableList()
                list[idx] = if (tail.isEmpty()) value else applyReplace(list[idx], tail, value)
                JsonArray(list)
            }
            else -> throw IllegalArgumentException("cannot replace inside scalar at \"$head\"")
        }
    }

    private fun applyRemove(node: JsonElement, tokens: List<String>): JsonElement {
        require(tokens.isNotEmpty()) { "cannot remove root" }
        val head = tokens.first()
        val tail = tokens.drop(1)
        return when (node) {
            is JsonObject -> {
                if (head !in node) throw IllegalArgumentException("missing path token \"$head\"")
                val map = LinkedHashMap(node)
                if (tail.isEmpty()) map.remove(head) else map[head] = applyRemove(map.getValue(head), tail)
                JsonObject(map)
            }
            is JsonArray -> {
                val idx = head.toIntOrNull() ?: throw IllegalArgumentException("bad array index \"$head\"")
                if (idx !in node.indices) throw IllegalArgumentException("array index out of bounds: $idx")
                val list = node.toMutableList()
                if (tail.isEmpty()) list.removeAt(idx) else list[idx] = applyRemove(list[idx], tail)
                JsonArray(list)
            }
            else -> throw IllegalArgumentException("cannot remove inside scalar at \"$head\"")
        }
    }

    private fun decodeUtf8(path: String, bytes: ByteArray): String =
        runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        }.getOrElse { throw IllegalArgumentException("$path: file is not valid UTF-8") }

    private fun countOccurrences(haystack: String, needle: String): Int {
        var count = 0
        var from = 0
        while (true) {
            val idx = haystack.indexOf(needle, from)
            if (idx < 0) break
            count++
            from = idx + needle.length
        }
        return count
    }
}
