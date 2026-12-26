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
    private val onVersionChanged: (String) -> Unit = {},
) {
    private val mutex = Mutex()

    suspend fun save(req: SaveRequest): SaveOutcome {
        val result = mutex.withLock { saveLocked(req) }
        if (result is SaveOutcome.Saved) {
            notifyVersionChanged(result.entry.id)
        }
        return result
    }

    private suspend fun saveLocked(req: SaveRequest): SaveOutcome {
        val id = req.id
        if (id == null) {
            val manifestObj = req.manifest ?: return SaveOutcome.Invalid(listOf("manifest is required when creating a mini app"))
            val manifest = runCatching {
                MiniAppJson.decodeFromJsonElement(MiniAppManifest.serializer(), manifestObj)
            }.getOrElse {
                return SaveOutcome.Invalid(listOf(it.message ?: "invalid manifest"))
            }
            val files = PackagePatch.files(emptyMap(), req.files).getOrElse {
                return SaveOutcome.Invalid(listOf(it.message ?: "invalid files"))
            }
            val issues = ManifestCheck.issues(manifest, files.keys)
            if (issues.isNotEmpty()) return SaveOutcome.Invalid(issues)
            val probeErrors = probe.probe(manifest, files)
            if (probeErrors.isNotEmpty()) return SaveOutcome.ProbeFailed(probeErrors)

            val entry = store.create(manifest, files, req.origin, req.note, req.conversationId)
            return SaveOutcome.Saved(entry, created = true, steps = emptyList())
        }

        val current = store.entry(id) ?: return SaveOutcome.Invalid(listOf("no mini app \"$id\""))
        val baseVersion = req.baseVersion ?: return SaveOutcome.Invalid(listOf("baseVersion is required when changing a mini app"))
        if (baseVersion != current.version) return SaveOutcome.Conflict(current.version)

        val oldManifest = store.manifest(id, baseVersion) ?: return SaveOutcome.Invalid(listOf("cannot read current manifest"))
        val oldFiles = store.readAllFiles(id, baseVersion)

        val manifestReq = req.manifest
        val patchReq = req.manifestPatch
        val (newManifest, renames) = when {
            manifestReq != null && patchReq != null ->
                return SaveOutcome.Invalid(listOf("give either manifest or manifestPatch, not both"))
            manifestReq != null -> runCatching {
                MiniAppJson.decodeFromJsonElement(MiniAppManifest.serializer(), manifestReq) to emptyList<Rename>()
            }.getOrElse {
                return SaveOutcome.Invalid(listOf(it.message ?: "invalid manifest"))
            }
            patchReq != null -> runCatching {
                PackagePatch.patchManifest(oldManifest, patchReq)
            }.getOrElse {
                return SaveOutcome.Invalid(listOf(it.message ?: "invalid manifestPatch"))
            }
            else -> oldManifest to emptyList()
        }

        val newFiles = PackagePatch.files(oldFiles, req.files).getOrElse {
            return SaveOutcome.Invalid(listOf(it.message ?: "invalid file changes"))
        }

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
            manifest = newManifest,
            files = newFiles,
            plan = plan,
            note = req.note,
            zone = zone,
        )
        return SaveOutcome.Saved(saved, created = false, steps = plan.steps.map(::describeStep))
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
    ): SaveOutcome {
        if (origin == AppOrigin.Own) {
            return SaveOutcome.Invalid(listOf("cannot import a mini app with Own origin"))
        }
        val result = mutex.withLock {
            val issues = ManifestCheck.issues(m, files.keys)
            if (issues.isNotEmpty()) return@withLock SaveOutcome.Invalid(issues)
            val probeErrors = probe.probe(m, files)
            if (probeErrors.isNotEmpty()) return@withLock SaveOutcome.ProbeFailed(probeErrors)
            val entry = store.create(m, files, origin, note, conversationId = null)
            SaveOutcome.Saved(entry, created = true, steps = emptyList())
        }
        if (result is SaveOutcome.Saved) {
            notifyVersionChanged(result.entry.id)
        }
        return result
    }

    suspend fun rollback(id: String, version: Int, useSnapshot: Boolean): com.shlok.ezer.core.miniapp.RollbackResult {
        val res = mutex.withLock { store.rollback(id, version, useSnapshot) }
        if (res == com.shlok.ezer.core.miniapp.RollbackResult.Done) {
            notifyVersionChanged(id)
        }
        return res
    }

    private fun notifyVersionChanged(id: String) {
        try {
            onVersionChanged(id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
        }
    }

    companion object {
        const val APP_JSON = "app.json"
    }
}
