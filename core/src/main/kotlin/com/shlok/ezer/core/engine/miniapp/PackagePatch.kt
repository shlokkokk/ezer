package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.FileChange
import com.shlok.ezer.core.miniapp.FileEdit
import com.shlok.ezer.core.miniapp.Rename
import java.nio.ByteBuffer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Small changes a model makes to a mini app: JSON Patch for the manifest, find and replace for the files. All of them or none. */
object PackagePatch {
    private class Wrong(message: String) : Exception(message, null, false, false)

    private fun wrong(message: String): Nothing = throw Wrong(message)

    private inline fun <T> orWrong(run: () -> T): Result<T> = try { Result.success(run()) } catch (e: Wrong) { Result.failure(IllegalArgumentException(e.message)) }

    private fun text(o: JsonObject, key: String): String? = (o[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    // The manifest

    /** The new manifest, and which columns only have another name now, so that their data comes along. */
    fun manifest(base: JsonObject, ops: JsonArray): Result<Pair<JsonObject, List<Rename>>> = orWrong {
        val work = Work(base)
        ops.forEachIndexed { i, op -> try { work.run(op as? JsonObject ?: wrong("not an object")) } catch (e: Wrong) { wrong("ops[$i]: ${e.message}") } }
        work.doc to work.renames.filter { it.from in columns(base, it.table) && it.to in columns(work.doc, it.table) }
    }

    private fun columns(doc: JsonObject, table: String): Set<String> =
        listOf("tables", table, "columns").fold(doc as JsonElement?) { at, key -> (at as? JsonObject)?.get(key) }.let { (it as? JsonObject)?.keys.orEmpty() }

    private class Work(var doc: JsonObject) {
        val renames = ArrayList<Rename>()

        fun run(op: JsonObject) {
            val name = text(op, "op") ?: wrong("missing op")
            val path = Pointer.of(text(op, "path") ?: wrong("missing path"))
            fun value() = op["value"] ?: wrong("missing value")
            when (name) {
                "add" -> value().let { change("path", path) { node, key -> add(node, key, it) } }
                "replace" -> value().let { change("path", path) { node, key -> replace(node, key, it) } }
                "remove" -> {
                    change("path", path, ::remove)
                    renames.removeAll { Pointer(listOf("tables", it.table, "columns", it.to)).isIn(path) }
                }
                "move" -> move(text(op, "from") ?: wrong("missing from"), path)
                else -> wrong("unknown op ${JsonPrimitive(name)}")
            }
        }

        private fun move(from: String, to: Pointer) {
            val source = Pointer.of(from)
            if (source.keys == to.keys) return
            if (to.isIn(source)) wrong("cannot move $from into itself")
            val old = source.column()
            val new = to.column()
            if (old != null && new != null && old.first != new.first) wrong("cannot move a column between tables")
            val value = source.keys.indices.fold(doc as JsonElement) { node, i -> child(node, source.keys[i]) ?: missing("from", source, i) }
            change("from", source, ::remove)
            change("path", to) { node, key -> add(node, key, value) }
            if (old == null || new == null) return
            // Renamed twice is renamed once, and back again is not renamed.
            val earlier = renames.indexOfFirst { it.table == old.first && it.to == old.second }
            val first = if (earlier >= 0) renames.removeAt(earlier).from else old.second
            if (first != new.second) renames.add(if (earlier >= 0) earlier else renames.size, Rename(old.first, first, new.second))
        }

        /** Runs [last] where [path] leads to. It gives null when there is nothing. */
        private fun change(label: String, path: Pointer, last: (JsonElement, String) -> JsonElement?) {
            fun at(node: JsonElement, i: Int): JsonElement {
                val key = path.keys[i]
                if (i == path.keys.lastIndex) return last(node, key) ?: missing(label, path, i)
                return replace(node, key, at(child(node, key) ?: missing(label, path, i), i + 1)) ?: missing(label, path, i)
            }
            doc = at(doc, 0) as JsonObject
        }

        private fun missing(label: String, path: Pointer, i: Int): Nothing = wrong("$label ${Pointer(path.keys.take(i + 1))} not found")
    }

    /** A place in a JSON document, like `/tables/notes/columns/title`. */
    private class Pointer(val keys: List<String>) {
        fun isIn(other: Pointer) = keys.size >= other.keys.size && keys.subList(0, other.keys.size) == other.keys

        /** The table and the name when this is a column. */
        fun column(): Pair<String, String>? = if (keys.size == 4 && keys[0] == "tables" && keys[2] == "columns") keys[1] to keys[3] else null

        override fun toString() = keys.joinToString("") { "/" + it.replace("~", "~0").replace("/", "~1") }

        companion object {
            fun of(text: String): Pointer = if (text.startsWith("/")) Pointer(text.drop(1).split("/").map { it.replace("~1", "/").replace("~0", "~") }) else wrong("bad path ${JsonPrimitive(text)}")
        }
    }

    private fun place(key: String, last: Int): Int? = key.toIntOrNull()?.takeIf { it in 0..last && it.toString() == key }

    private fun child(node: JsonElement, key: String): JsonElement? = when (node) {
        is JsonObject -> node[key]
        is JsonArray -> place(key, node.lastIndex)?.let { node[it] }
        else -> null
    }

    private fun add(node: JsonElement, key: String, v: JsonElement): JsonElement? = when (node) {
        is JsonObject -> JsonObject(node + (key to v))
        is JsonArray -> (if (key == "-") node.size else place(key, node.size))?.let { JsonArray(node.take(it) + v + node.drop(it)) }
        else -> null
    }

    private fun replace(node: JsonElement, key: String, v: JsonElement): JsonElement? = when (node) {
        is JsonObject -> if (key in node) JsonObject(node + (key to v)) else null
        is JsonArray -> place(key, node.lastIndex)?.let { at -> JsonArray(node.mapIndexed { i, old -> if (i == at) v else old }) }
        else -> null
    }

    private fun remove(node: JsonElement, key: String): JsonElement? = when (node) {
        is JsonObject -> if (key in node) JsonObject(node - key) else null
        is JsonArray -> place(key, node.lastIndex)?.let { at -> JsonArray(node.filterIndexed { i, _ -> i != at }) }
        else -> null
    }

    // The files

    fun files(base: Map<String, ByteArray>, changes: List<FileChange>): Result<Map<String, ByteArray>> = orWrong {
        val out = LinkedHashMap(base)
        for (change in changes) {
            val path = change.path
            val content = change.content
            if (listOf(content != null, change.edits.isNotEmpty(), change.delete).count { it } != 1) wrong("$path: give exactly one of content, edits, delete")
            if (content != null) { out[path] = content.toByteArray(); continue }
            val old = out[path] ?: wrong("$path: not found")
            if (change.delete) out.remove(path) else out[path] = edited(path, old, change.edits).toByteArray()
        }
        out
    }

    /** The model says how often it expects each text, so that a change never lands in a place it did not think of. */
    private fun edited(path: String, bytes: ByteArray, edits: List<FileEdit>): String {
        var text = runCatching { Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString() }.getOrElse { wrong("$path: not UTF-8 text") }
        edits.forEachIndexed { i, edit ->
            if (edit.find.isEmpty()) wrong("$path edits[$i]: find is empty")
            val found = text.windowedCount(edit.find)
            if (found != edit.expect) wrong("$path edits[$i]: found $found, expected ${edit.expect}")
            text = text.replace(edit.find, edit.replace)
        }
        return text
    }

    private fun String.windowedCount(find: String): Int = generateSequence(indexOf(find)) { indexOf(find, it + find.length) }.takeWhile { it >= 0 }.count()
}
