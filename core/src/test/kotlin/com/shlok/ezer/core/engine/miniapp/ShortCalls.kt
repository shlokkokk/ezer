package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.SchemaPlan
import com.shlok.ezer.core.miniapp.SqlDb
import kotlinx.serialization.json.JsonObject

/** The same calls for tests that do not care who writes. */
internal fun ActionEngine.run(name: String, params: JsonObject = JsonObject(emptyMap())): ActionResult = run(name, params, "ui")

internal fun ActionEngine.runBatch(writes: List<Pair<String, JsonObject>>): ActionResult = runBatch(writes, "ui")

internal fun ActionEngine.undo(batch: Long): ActionResult = undo(batch, "ui")

internal fun SchemaDiff.plan(from: MiniAppManifest, to: MiniAppManifest, db: SqlDb): SchemaPlan = plan(from, to, emptyList(), db)
