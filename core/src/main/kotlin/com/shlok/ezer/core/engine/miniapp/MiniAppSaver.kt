package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.MiniAppJson
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.RollbackResult
import com.shlok.ezer.core.miniapp.SaveOutcome
import com.shlok.ezer.core.miniapp.SaveRequest
import com.shlok.ezer.core.miniapp.SchemaStep
import com.shlok.ezer.core.miniapp.UiProbe
import java.time.ZoneId
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** Checks a mini app from every side before it is saved: the description, the data that would be lost, and the page itself. One at a time. */
class MiniAppSaver(private val store: MiniAppStore, private val probe: UiProbe, private val zone: ZoneId = ZoneId.systemDefault(), private val onVersionChanged: (id: String) -> Unit = {}) {
    private val one = Mutex()

    private class Stopped(val outcome: SaveOutcome) : Exception(null, null, false, false)

    private fun stop(outcome: SaveOutcome): Nothing = throw Stopped(outcome)

    private fun invalid(issue: String): Nothing = stop(SaveOutcome.Invalid(listOf(issue)))

    private suspend fun checked(run: suspend () -> SaveOutcome): SaveOutcome = one.withLock { try { run() } catch (e: Stopped) { e.outcome } }

    private fun <T> Result<T>.orInvalid(): T = getOrElse { invalid(it.message ?: "$it") }

    suspend fun save(req: SaveRequest): SaveOutcome = checked {
        if (req.manifest != null && req.manifestPatch != null) invalid("give either manifest or manifestPatch, not both")
        if (req.files.any { it.path == AppFolder.MANIFEST }) invalid("files: ${AppFolder.MANIFEST} must be changed through manifest or manifestPatch")
        checkPaths(req.files.map { it.path })
        if (req.id == null) create(req) else edit(req.id, req)
    }

    /** A mini app that came from someone else. */
    suspend fun install(m: MiniAppManifest, files: Map<String, ByteArray>, origin: AppOrigin, note: String): SaveOutcome = checked {
        checkPaths(files.keys)
        create(m, files, origin, null, note)
    }

    suspend fun rollback(id: String, version: Int, useSnapshot: Boolean): RollbackResult = one.withLock { store.rollback(id, version, useSnapshot).also { if (it == RollbackResult.Done) tell(id) } }

    private fun checkPaths(paths: Collection<String>) {
        for (path in paths) MiniAppStore.pathIssue(path)?.let { invalid("files: bad path \"$path\": $it") }
    }

    /** It is saved already, so a listener that fails changes nothing about that. */
    private fun tell(id: String) {
        try { onVersionChanged(id) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
    }

    private suspend fun create(req: SaveRequest): SaveOutcome {
        val json = req.manifest ?: invalid("manifest: required when creating a mini app (manifestPatch only changes an existing one)")
        for (file in req.files) if (file.content == null || file.edits.isNotEmpty() || file.delete) invalid("files.${file.path}: only content is allowed when creating a mini app")
        return create(manifest(json), PackagePatch.files(emptyMap(), req.files).orInvalid(), req.origin, req.conversationId, req.note)
    }

    private suspend fun create(m: MiniAppManifest, files: Map<String, ByteArray>, origin: AppOrigin, conversationId: String?, note: String): SaveOutcome {
        checkManifest(m, files)
        checkPage(m, files)
        return SaveOutcome.Saved(store.create(m, files, origin, conversationId, note), created = true, steps = emptyList())
    }

    private fun checkManifest(m: MiniAppManifest, files: Map<String, ByteArray>) { ManifestCheck.issues(m, files.keys).let { if (it.isNotEmpty()) stop(SaveOutcome.Invalid(it)) } }

    private suspend fun checkPage(m: MiniAppManifest, files: Map<String, ByteArray>) { probe.probe(m, files).let { if (it.isNotEmpty()) stop(SaveOutcome.ProbeFailed(it)) } }

    private fun manifest(json: JsonObject): MiniAppManifest =
        try { MiniAppJson.decodeFromJsonElement(MiniAppManifest.serializer(), json) } catch (e: SerializationException) { invalid("manifest: " + (e.message?.lineSequence()?.first() ?: "cannot be read")) }

    /** Stops when the app is not at [base] any more, or gone. */
    private fun at(id: String, base: Int?) = (store.entry(id) ?: invalid("id: no mini app \"$id\"")).also { if (it.version != base) stop(SaveOutcome.Conflict(it.version)) }

    private suspend fun edit(id: String, req: SaveRequest): SaveOutcome {
        val app = at(id, req.baseVersion)
        val old = store.manifest(id, app.version).copy(name = app.name)
        val patch = req.manifestPatch
        val (new, renames) = when {
            req.manifest != null -> manifest(req.manifest) to emptyList()
            patch != null -> PackagePatch.manifest(MiniAppJson.encodeToJsonElement(MiniAppManifest.serializer(), old).jsonObject, patch).orInvalid().let { (json, renames) -> manifest(json) to renames }
            else -> old to emptyList()
        }
        val before = store.files(id, app.version).keys.associateWith { store.read(id, it, app.version) ?: error("file $it of $id v${app.version} vanished") }
        val files = PackagePatch.files(before, req.files).orInvalid()
        checkManifest(new, files)
        val plan = try { SchemaDiff.plan(old, new, renames, store.db(id)) } catch (e: IllegalArgumentException) { invalid(e.message ?: "$e") }
        if (plan.destructive.isNotEmpty() && !req.confirmDestructive) stop(SaveOutcome.NeedsConfirm(plan.destructive))
        checkPage(new, files)
        // The page took a while to check, and a backup may have been put back meanwhile.
        at(id, app.version)
        val saved = store.commit(id, new, files, plan, req.note, zone)
        tell(id)
        return SaveOutcome.Saved(saved, created = false, steps = plan.steps.map(::words))
    }

    private fun words(step: SchemaStep): String = when (step) {
        is SchemaStep.AddTable -> "add table ${step.name}"
        is SchemaStep.AddColumn -> "add column ${step.table}.${step.column}"
        is SchemaStep.DropTable -> "drop table ${step.name}"
        is SchemaStep.Rebuild -> (step.renames.map { (from, to) -> "rename $from→$to" } + step.dropped.map { "drop $it" }).let { "rebuild table ${step.table}" + if (it.isEmpty()) "" else it.joinToString("; ", " (", ")") }
    }
}
