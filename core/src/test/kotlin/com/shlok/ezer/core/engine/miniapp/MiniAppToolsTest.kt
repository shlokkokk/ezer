package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.engine.model.TokenEstimate
import com.shlok.ezer.core.engine.screen.visual.Shots
import com.shlok.ezer.core.miniapp.ActionDecl
import com.shlok.ezer.core.miniapp.ActionKind
import com.shlok.ezer.core.miniapp.ColType
import com.shlok.ezer.core.miniapp.ColumnDecl
import com.shlok.ezer.core.miniapp.FileChange
import com.shlok.ezer.core.miniapp.JdbcOpener
import com.shlok.ezer.core.miniapp.MiniAppHost
import com.shlok.ezer.core.miniapp.MiniAppJson
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.SaveOutcome
import com.shlok.ezer.core.miniapp.SaveRequest
import com.shlok.ezer.core.miniapp.TableDecl
import com.shlok.ezer.core.miniapp.UiProbe
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.engine.tool.EvidenceLog
import com.shlok.ezer.core.tool.ToolConfig
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolIndex
import java.io.File
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MiniAppToolsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val zone = ZoneOffset.UTC
    private val okProbe = UiProbe { _, _ -> emptyList() }
    private val fakeHost = object : MiniAppHost {
        override fun scriptsAvailable(): Boolean = false
        override suspend fun askEzer(appId: String, goal: String): String = "ok"
        override suspend fun ai(appId: String, prompt: String): String = "{}"
        override suspend fun script(appId: String, file: File, input: String): String = "{}"
    }

    private fun testContext(cap: MiniAppCapability): ToolContext {
        val cfg = ToolConfig(
            visionEnabled = false,
            skills = null,
            recordFrames = false,
            vision = null,
            inlineScreen = false,
            adaptiveVision = false,
            memory = null,
            profile = null,
            utterances = null,
            conversationId = cap.spec.threadId,
            imageOps = null,
            runSpec = cap.spec,
        )
        return ToolContext(cfg, EvidenceLog(), ToolIndex(MiniAppGroup.tools), null, Shots()).also {
            cap.onTaskStart(it)
        }
    }

    private fun spec(
        origin: RunOrigin = RunOrigin.Ui,
        readOnly: Boolean = false,
        scope: String? = null,
    ) = RunSpec(
        id = RunId("r1"),
        goal = "manage tracker",
        threadId = "conv-1",
        provenance = RunProvenance(origin = origin),
        readOnly = readOnly,
        miniappScope = scope,
    )

    private fun isOk(res: com.shlok.ezer.core.tool.ToolExecution): Boolean =
        (res.content["ok"] as? JsonPrimitive)?.content == "true"

    @Test
    fun openTruncatesLargeFilesAtEightThousandTokens() = runBlocking {
        val store = MiniAppStore(tmp.newFolder("open"), JdbcOpener, { 1_800_000_000_000L })
        val saver = MiniAppSaver(store, okProbe, zone)
        val port = LocalMiniAppPort(store, saver, fakeHost, zone)
        val hugeText = "word ".repeat(12_000)
        val m = MiniAppManifest(name = "Big")
        val saved = saver.save(
            SaveRequest(
                id = null,
                baseVersion = null,
                manifest = MiniAppJson.encodeToJsonElement(MiniAppManifest.serializer(), m) as JsonObject,
                manifestPatch = null,
                files = listOf(FileChange("ui/index.html", content = hugeText)),
                note = "big",
                confirmDestructive = false,
                conversationId = "conv-1",
            ),
        ) as SaveOutcome.Saved

        val cap = MiniAppCapability(port, spec())
        val ctx = testContext(cap)
        val res = MiniAppOpen.execute(
            Args(
                MiniAppOpen.def,
                buildJsonObject {
                    put("id", saved.entry.id)
                    put("file", "ui/index.html")
                },
            ),
            ctx,
        )
        assertTrue(isOk(res))
        val content = (res.content["content"] as JsonPrimitive).content
        assertTrue("expected truncation flag", (res.content["truncated"] as? JsonPrimitive)?.content == "true")
        assertTrue("expected <= 8000 tokens, got ${TokenEstimate.of(content)}", TokenEstimate.of(content) <= 8_000)
        store.closeAll()
    }

    @Test
    fun saveRequiresUserAnswerAfterNeedsConfirm() = runBlocking {
        val store = MiniAppStore(tmp.newFolder("confirm"), JdbcOpener, { 1_800_000_000_000L })
        val saver = MiniAppSaver(store, okProbe, zone)
        val port = LocalMiniAppPort(store, saver, fakeHost, zone)
        val m1 = MiniAppManifest(
            name = "Tasks",
            tables = mapOf("t" to TableDecl(mapOf("title" to ColumnDecl(ColType.text, required = true)))),
            actions = mapOf("add" to ActionDecl(title = "Add", kind = ActionKind.insert, table = "t")),
        )
        val created = saver.save(
            SaveRequest(
                id = null,
                baseVersion = null,
                manifest = MiniAppJson.encodeToJsonElement(MiniAppManifest.serializer(), m1) as JsonObject,
                manifestPatch = null,
                files = listOf(FileChange("ui/index.html", content = "<p>v1</p>")),
                note = "v1",
                confirmDestructive = false,
                conversationId = "conv-1",
            ),
        ) as SaveOutcome.Saved

        val cap = MiniAppCapability(port, spec())
        val ctx = testContext(cap)
        val dropManifest = MiniAppJson.encodeToJsonElement(
            MiniAppManifest.serializer(),
            m1.copy(tables = emptyMap(), actions = emptyMap()),
        ) as JsonObject
        val dropArgs = Args(
            MiniAppSave.def,
            buildJsonObject {
                put("id", created.entry.id)
                put("baseVersion", 1)
                put("manifest", dropManifest)
                put("note", "drop table")
                put("confirmDestructive", true)
            },
        )

        val first = MiniAppSave.execute(dropArgs, ctx)
        assertFalse(isOk(first))
        assertEquals("miniapp_needs_confirm", (first.content["error"] as JsonPrimitive).content)

        val second = MiniAppSave.execute(dropArgs, ctx)
        assertFalse(isOk(second))

        cap.onUserAnswered(ctx)
        val third = MiniAppSave.execute(dropArgs, ctx)
        assertTrue(isOk(third))
        assertEquals(2, (third.content["version"] as JsonPrimitive).content.toInt())
        store.closeAll()
    }

    @Test
    fun capabilityTracksSignalsAndEnforcesScopeAndReadOnly() = runBlocking {
        val reported = mutableListOf<Pair<String, Set<String>>>()
        val store = MiniAppStore(tmp.newFolder("cap"), JdbcOpener, { 1_800_000_000_000L })
        val saver = MiniAppSaver(store, okProbe, zone)
        val port = LocalMiniAppPort(store, saver, fakeHost, zone) { id, sigs -> reported += id to sigs }
        val m = MiniAppManifest(
            name = "Ledger",
            tables = mapOf("t" to TableDecl(mapOf("x" to ColumnDecl(ColType.text)))),
            actions = mapOf("add" to ActionDecl(title = "Add", kind = ActionKind.insert, table = "t")),
        )
        val saved = saver.save(
            SaveRequest(
                id = null,
                baseVersion = null,
                manifest = MiniAppJson.encodeToJsonElement(MiniAppManifest.serializer(), m) as JsonObject,
                manifestPatch = null,
                files = listOf(FileChange("ui/index.html", content = "<p>ok</p>")),
                note = "init",
                confirmDestructive = false,
                conversationId = "conv-1",
            ),
        ) as SaveOutcome.Saved

        val scopedCap = MiniAppCapability(port, spec(origin = RunOrigin.Ui, scope = "other-0000"))
        val scopedCtx = testContext(scopedCap)
        assertFalse(MiniAppSave.available(scopedCtx))
        val outOfScope = MiniAppOpen.execute(
            Args(MiniAppOpen.def, buildJsonObject { put("id", saved.entry.id) }),
            scopedCtx,
        )
        assertEquals("miniapp_out_of_scope", (outOfScope.content["error"] as JsonPrimitive).content)

        val roCap = MiniAppCapability(port, spec(origin = RunOrigin.Trigger, readOnly = true))
        val roCtx = testContext(roCap)
        assertFalse(MiniAppRun.available(roCtx))
        assertFalse(MiniAppUndo.available(roCtx))
        assertFalse(MiniAppSave.available(roCtx))

        MiniAppQuery.execute(
            Args(MiniAppQuery.def, buildJsonObject { put("id", saved.entry.id); put("sql", "SELECT * FROM t") }),
            roCtx,
        )
        roCap.onTaskEnd(roCtx)
        assertTrue(reported.isEmpty())

        val uiCap = MiniAppCapability(port, spec(origin = RunOrigin.Ui))
        val uiCtx = testContext(uiCap)
        MiniAppQuery.execute(
            Args(MiniAppQuery.def, buildJsonObject { put("id", saved.entry.id); put("sql", "SELECT * FROM t") }),
            uiCtx,
        )
        uiCap.onTaskEnd(uiCtx)
        assertEquals(listOf(saved.entry.id to setOf("raw_sql")), reported)
        store.closeAll()
    }

    @Test
    fun groupHasAllFiveTools() {
        val names = MiniAppGroup.tools.map { it.name }.toSet()
        assertEquals(setOf("miniapp_open", "miniapp_query", "miniapp_run", "miniapp_undo", "miniapp_save"), names)
    }

    @Test
    fun saveRejectsStringDeleteAndInvalidExpect() = runBlocking {
        val store = MiniAppStore(tmp.newFolder("strict_files"), JdbcOpener, { 1_800_000_000_000L })
        val saver = MiniAppSaver(store, okProbe, zone)
        val port = LocalMiniAppPort(store, saver, fakeHost, zone)
        val cap = MiniAppCapability(port, spec())
        val ctx = testContext(cap)

        val badDelete = MiniAppSave.execute(
            Args(
                MiniAppSave.def,
                buildJsonObject {
                    put("note", "bad delete")
                    put(
                        "files",
                        kotlinx.serialization.json.buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("path", "ui/index.html")
                                    put("delete", "true")
                                },
                            )
                        },
                    )
                },
            ),
            ctx,
        )
        assertFalse(isOk(badDelete))
        assertEquals("miniapp_invalid", (badDelete.content["error"] as JsonPrimitive).content)

        val badExpect = runCatching { MiniAppSave.execute(
            Args(
                MiniAppSave.def,
                buildJsonObject {
                    put("note", "bad expect")
                    put(
                        "files",
                        kotlinx.serialization.json.buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("path", "ui/index.html")
                                    put(
                                        "edits",
                                        kotlinx.serialization.json.buildJsonArray {
                                            add(
                                                buildJsonObject {
                                                    put("find", "a")
                                                    put("replace", "b")
                                                    put("expect", "not-an-int")
                                                },
                                            )
                                        },
                                    )
                                },
                            )
                        },
                    )
                },
            ),
            ctx,
        ) }.exceptionOrNull()
        assertEquals("files", (badExpect as com.shlok.ezer.core.engine.tool.ArgError).field)
        store.closeAll()
    }
}
