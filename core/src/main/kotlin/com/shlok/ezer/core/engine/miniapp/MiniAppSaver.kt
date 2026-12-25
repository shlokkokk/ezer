package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.MiniAppJson
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.Rename
import com.shlok.ezer.core.miniapp.SaveOutcome
import com.shlok.ezer.core.miniapp.SaveRequest
import com.shlok.ezer.core.miniapp.SchemaPlan
import com.shlok.ezer.core.miniapp.SchemaStep
import com.shlok.ezer.core.miniapp.UiProbe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZoneId

/** Serializes create, edit, install, and rollback operations for mini apps. */
class MiniAppSaver(
    private val store: MiniAppStore,
    private val probe: UiProbe,
    private val zone: ZoneId,
    private val onVersionChanged: suspend (String) -> Unit = {},
) {
    private val mutex = Mutex()

    suspend fun save(req: SaveRequest): SaveOutcome = mutex.withLock {
        val id = req.id
        if (id == null) {
            val manifestObj = req.manifest ?: return SaveOutcome.Invalid(listOf("manifest is required when creating a mini app"))
            val manifest = runCatching {
                MiniAppJson.decodeFromJsonElement(MiniAppManifest.serializer(), manifestObj)
            }.getOrElse {
                return SaveOutcome.Invalid(listOf(it.message ?: "invalid manifest"))
            }
            val files = req.files?.let { changes ->
                runCatching { PackagePatch.files(emptyMap(), changes) }.getOrElse {
                    return SaveOutcome.Invalid(listOf(it.message ?: "invalid files"))
                }
            } ?: emptyMap()
            val issues = ManifestCheck.issues(manifest, files.keys)
            if (issues.isNotEmpty()) return SaveOutcome.Invalid(issues)
            val probeErrors = probe.probe(manifest, files)
            if (probeErrors.isNotEmpty()) return SaveOutcome.ProbeFailed(probeErrors)

            val newId = store.newId(manifest.name)
            val entry = store.create(newId, manifest, files, req.origin, req.note, req.conversationId)
            notifyVersionChanged(entry.id)
            return SaveOutcome.Saved(entry, created = true, steps = emptyList())
        }

        val current = store.entry(id) ?: return SaveOutcome.Invalid(listOf("no mini app \"$id\""))
        val baseVersion = req.baseVersion ?: return SaveOutcome.Invalid(listOf("baseVersion is required when changing a mini app"))
        if (baseVersion != current.version) return SaveOutcome.Conflict(current.version)

        val oldManifest = store.manifest(id, baseVersion) ?: return SaveOutcome.Invalid(listOf("cannot read current manifest"))
        val oldFiles = store.files(id, baseVersion)

        val (newManifest, renames) = when {
            req.manifest != null && req.manifestPatch != null ->
                return SaveOutcome.Invalid(listOf("give either manifest or manifestPatch, not both"))
            req.manifest != null -> runCatching {
                MiniAppJson.decodeFromJsonElement(MiniAppManifest.serializer(), req.manifest!!) to emptyList<Rename>()
            }.getOrElse {
                return SaveOutcome.Invalid(listOf(it.message ?: "invalid manifest"))
            }
            req.manifestPatch != null -> runCatching {
                PackagePatch.manifest(oldManifest, req.manifestPatch!!)
            }.getOrElse {
                return SaveOutcome.Invalid(listOf(it.message ?: "invalid manifestPatch"))
            }
            else -> oldManifest to emptyList()
        }

        val newFiles = req.files?.let { changes ->
            runCatching { PackagePatch.files(oldFiles, changes) }.getOrElse {
                return SaveOutcome.Invalid(listOf(it.message ?: "invalid file changes"))
            }
        } ?: oldFiles

        val issues = ManifestCheck.issues(newManifest, newFiles.keys)
        if (issues.isNotEmpty()) return SaveOutcome.Invalid(issues)

        val plan: SchemaPlan = SchemaDiff.plan(oldManifest, newManifest, renames, store.db(id))
        if (plan.destructive.isNotEmpty() && !req.confirmDestructive) {
            return SaveOutcome.NeedsConfirm(plan.destructive)
        }

        val probeErrors = probe.probe(newManifest, newFiles)
        if (probeErrors.isNotEmpty()) return SaveOutcome.ProbeFailed(probeErrors)

        val recheck = store.entry(id) ?: return SaveOutcome.Invalid(listOf("no mini app \"$id\""))
        if (recheck.version != baseVersion) return SaveOutcome.Conflict(recheck.version)

        val saved = store.commit(
            id = id,
            baseVersion = baseVersion,
            manifest = newManifest,
            files = newFiles,
            plan = plan,
            zone = zone,
            note = req.note,
            conversationId = req.conversationId,
        )
        notifyVersionChanged(saved.id)
        SaveOutcome.Saved(saved, created = false, steps = plan.steps.map(::describeStep))
    }

    private fun describeStep(step: SchemaStep): String = when (step) {
        is SchemaStep.AddTable -> "add table ${step.name}"
        is SchemaStep.AddColumn -> "add column ${step.table}.${step.column}"
        is SchemaStep.Rebuild -> "rebuild table ${step.table}"
        is SchemaStep.DropTable -> "drop table ${step.name}"
    }

    suspend fun install(
        m: MiniAppManifest,
        files: Map<String, ByteArray>,
        origin: AppOrigin,
        note: String,
    ): SaveOutcome = mutex.withLock {
        val issues = ManifestCheck.issues(m, files.keys)
        if (issues.isNotEmpty()) return SaveOutcome.Invalid(issues)
        val probeErrors = probe.probe(m, files)
        if (probeErrors.isNotEmpty()) return SaveOutcome.ProbeFailed(probeErrors)
        val newId = store.newId(m.name)
        val entry = store.create(newId, m, files, origin, note, conversationId = null)
        notifyVersionChanged(entry.id)
        SaveOutcome.Saved(entry, created = true, steps = emptyList())
    }

    suspend fun rollback(id: String, version: Int, useSnapshot: Boolean): com.shlok.ezer.core.miniapp.RollbackResult =
        mutex.withLock {
            val res = store.rollback(id, version, useSnapshot)
            if (res == com.shlok.ezer.core.miniapp.RollbackResult.Done) {
                notifyVersionChanged(id)
            }
            res
        }

    private suspend fun notifyVersionChanged(id: String) {
        try {
            onVersionChanged(id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
        }
    }
}
