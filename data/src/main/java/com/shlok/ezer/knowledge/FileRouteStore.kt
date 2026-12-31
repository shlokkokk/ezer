package com.shlok.ezer.knowledge

import android.content.Context
import com.shlok.ezer.core.engine.assembly.knownTools
import com.shlok.ezer.core.engine.assembly.legacyNames
import com.shlok.ezer.core.engine.tool.FormerNames
import com.shlok.ezer.core.engine.workspace.FileSaver as AtomicFiles
import com.shlok.ezer.core.learn.replay.Route
import com.shlok.ezer.core.engine.replay.RouteCodec
import com.shlok.ezer.core.engine.replay.RouteStore
import com.shlok.ezer.core.engine.replay.inPlaceOf
import com.shlok.ezer.core.engine.replay.sameRequest
import com.shlok.ezer.core.engine.replay.withPresentNames
import com.shlok.ezer.core.tool.ToolIndex
import java.io.File

class FileRouteStore(
    private val dir: File, private val max: Int = 200,
    
    private val legacy: FormerNames = legacyNames(), private val tools: ToolIndex = knownTools(),
) : RouteStore {
    init { require(max > 0) { "max must be positive" } }

    private val lock = Any()

    override fun all(): List<Route> = synchronized(lock) { load().map { it.second } }

    override fun put(r: Route) = synchronized(lock) { putLocked(r, load()) }

    override fun putReplacing(r: Route) = synchronized(lock) {
        val existing = load()
        val old = existing.filter { sameRequest(it.second, r) }
        putLocked(inPlaceOf(old.map { it.second }, r), existing)
        old.filter { it.second.id != r.id }.forEach { it.first.delete() }
        pruneEmptyDirs()
    }

    override fun update(id: String, change: (Route) -> Route?) = synchronized(lock) {
        val existing = load()
        existing.firstOrNull { it.second.id == id }?.second?.let(change)?.let { putLocked(it, existing) }
        Unit
    }

    override fun remove(id: String) = synchronized(lock) {
        load().filter { it.second.id == id }.forEach { it.first.delete() }
        pruneEmptyDirs()
    }

    override fun clear() = synchronized(lock) { dir.deleteRecursively(); Unit }

    override fun count(): Int = synchronized(lock) { load().size }

    private fun putLocked(r: Route, existing: List<Pair<File, Route>>) {
        val bytes = RouteCodec.encode(r).toByteArray()
        require(r.steps.size <= RouteStore.MAX_STEPS && bytes.size <= RouteStore.MAX_BYTES) { "route ${r.id} too large" }
        val f = fileOf(r)
        f.parentFile?.mkdirs()
        AtomicFiles.write(f, bytes, durable = true)
        existing.filter { it.second.id == r.id && it.first.absoluteFile != f.absoluteFile }.forEach { it.first.delete() }
        val kept = existing.filter { it.second.id != r.id } + (f to r)
        kept.sortedBy { it.second.lastUsedMs }.take((kept.size - max).coerceAtLeast(0)).forEach { it.first.delete() }
        pruneEmptyDirs()
    }

    private fun fileOf(r: Route) = File(File(dir, safe(r.packages.firstOrNull() ?: NO_PACKAGE)), "${safe(r.id)}.json")

    private fun load(): List<Pair<File, Route>> =
        (dir.listFiles()?.filter { it.isDirectory } ?: emptyList()).flatMap { d ->
            (d.listFiles()?.filter { it.isFile && it.name.endsWith(".json") } ?: emptyList()).mapNotNull { f ->
                val text = try { f.readText() } catch (_: java.io.IOException) { return@mapNotNull null }
                try {
                    f to RouteCodec.decode(text).withPresentNames(legacy, tools)
                } catch (_: IllegalArgumentException) {
                    // Only what surely is broken goes. A file that cannot be read for a moment stays.
                    f.delete()
                    null
                }
            }
        }

    private fun pruneEmptyDirs() {
        dir.listFiles()?.filter { it.isDirectory && it.list()?.isEmpty() == true }?.forEach { it.delete() }
    }

    
    interface Owner {
        val routes: FileRouteStore
    }

    companion object {
        const val DIR = "routes"
        private const val NO_PACKAGE = "_"
        private val UNSAFE = Regex("[^A-Za-z0-9._-]")
        private fun safe(s: String) = UNSAFE.replace(s, "_").ifEmpty { "_" }.let { if (it == "." || it == "..") "_" else it }

        
        fun create(context: Context): FileRouteStore = FileRouteStore(File(context.applicationContext.filesDir, DIR))

        
        fun shared(context: Context): FileRouteStore = (context.applicationContext as? Owner)?.routes
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement FileRouteStore.Owner to give the route store")
    }
}
