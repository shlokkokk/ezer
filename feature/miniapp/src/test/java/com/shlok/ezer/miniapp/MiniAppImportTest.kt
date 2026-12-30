package com.shlok.ezer.miniapp

import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.DataCheck
import com.shlok.ezer.core.miniapp.DataProblem
import com.shlok.ezer.core.miniapp.FeedOn
import com.shlok.ezer.core.miniapp.ImportedDataException
import com.shlok.ezer.core.miniapp.JdbcOpener
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.engine.miniapp.MiniAppPackage
import com.shlok.ezer.core.miniapp.MiniAppSamples
import com.shlok.ezer.core.engine.miniapp.MiniAppSaver
import com.shlok.ezer.core.engine.miniapp.MiniAppStore
import com.shlok.ezer.core.miniapp.PackageContent
import com.shlok.ezer.core.miniapp.PackageMeta
import com.shlok.ezer.core.miniapp.SaveOutcome
import com.shlok.ezer.core.miniapp.parseManifest
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.ZoneOffset

class MiniAppImportTest {
    @get:Rule val tmp = TemporaryFolder()

    private val store by lazy { MiniAppStore(tmp.root.resolve("miniapps"), JdbcOpener, { 1_800_000_000_000L }) }
    private val saver by lazy { MiniAppSaver(store, { _, _ -> emptyList() }, ZoneOffset.UTC) }

    @After fun closeAll() = store.list().forEach { store.delete(it.id) }

    private val ui = mapOf("ui/index.html" to MiniAppSamples.PARCEL_HTML.toByteArray())
    private val meta = PackageMeta(ezerVersion = "1", lib = 1, note = "from a friend", withData = false)

    
    private fun boundParcel(bound: List<String> = listOf("com.evil.reader")): MiniAppManifest {
        val m = parseManifest(MiniAppSamples.PARCEL_JSON).getOrThrow()
        val f = m.feeds.single()
        return m.copy(feeds = listOf(f.copy(on = FeedOn(notification = f.on.notification!!.copy(apps = bound)))))
    }

    private fun content(m: MiniAppManifest = boundParcel(), files: Map<String, ByteArray> = ui, data: ByteArray? = null) =
        PackageContent(m, files, meta.copy(withData = data != null), data)

    private fun apps(m: MiniAppManifest) = m.feeds.mapNotNull { it.on.notification?.apps }

    @Test fun previewStripsBindingsAgainAndChecksDataAgainstThat() {
        val checked = mutableListOf<MiniAppManifest>()
        val bytes = MiniAppPackage.export(content(data = byteArrayOf(1, 2, 3)))
        val p = MiniAppTransfer.previewOf(bytes) { d, m -> checked += m; assertEquals(3, d.size); DataCheck.Usable(mapOf("parcels" to 2)) }.getOrThrow()
        assertEquals(listOf(emptyList<String>()), apps(p.content.manifest))
        assertEquals(listOf(emptyList<String>()), checked.map(::apps).flatten())
        assertEquals(emptyList<String>(), p.issues)
        assertEquals(DataCheck.Usable(mapOf("parcels" to 2)), p.data)
        assertEquals(bytes.size.toLong(), p.size)
    }

    @Test fun previewWithoutDataDoesNotCheckAndListsIssues() {
        var checks = 0
        val p = MiniAppTransfer.previewOf(MiniAppPackage.export(content(files = emptyMap()))) { _, _ -> checks++; DataCheck.Usable(emptyMap()) }.getOrThrow()
        assertTrue(p.issues.toString(), p.issues.isNotEmpty())
        assertNull(p.data)
        assertEquals(0, checks)
        assertTrue(MiniAppTransfer.previewOf(byteArrayOf(1, 2)) { _, _ -> error("no") }.isFailure)
    }

    @Test fun importedAppsAreNeverOwn() = runTest {
        var saves = 0
        val thrown = runCatching {
            MiniAppTransfer.installWith(content(), AppOrigin.Own, { m, f, o, n -> saves++; saver.install(m, f, o, n) }) { _, _ -> 0 }
        }.exceptionOrNull()
        assertTrue(thrown is IllegalArgumentException)
        assertEquals(0, saves)
        assertEquals(emptyList<Any>(), store.list())
    }

    @Test fun installStripsBindingsAndLeavesFeedsOff() = runTest {
        val r = MiniAppTransfer.installWith(content(), AppOrigin.Imported, saver::install) { _, _ -> error("no data given") }
        val id = (r.outcome as SaveOutcome.Saved).entry.id
        assertEquals(listOf(emptyList<String>()), apps(store.manifest(id)))
        val entry = store.entry(id)!!
        assertTrue(entry.feeds.toString(), entry.feeds.values.none { it.enabled || it.triggerId != null })
        assertEquals(AppOrigin.Imported, entry.origin)
        assertNull(r.dataRows)
        assertNull(r.dataError)
    }

    @Test fun dataThatCannotBeCopiedStillInstallsTheApp() = runTest {
        val damaged = MiniAppTransfer.installWith(content(data = byteArrayOf(9)), AppOrigin.Directory, saver::install) { _, _ ->
            throw ImportedDataException(DataProblem.Damaged, "quick_check failed")
        }
        assertEquals(DataProblem.Damaged, damaged.dataError)
        assertNull(damaged.dataRows)
        val id = (damaged.outcome as SaveOutcome.Saved).entry.id
        assertTrue(store.entry(id) != null)
        val other = MiniAppTransfer.installWith(content(data = byteArrayOf(9)), AppOrigin.Imported, saver::install) { _, _ -> error("disk full") }
        assertEquals(DataProblem.CopyFailed, other.dataError)
        assertEquals(2, store.list().size)
    }

    @Test fun dataIsCopiedIntoTheNewApp() = runTest {
        val got = mutableListOf<Pair<String, Int>>()
        val r = MiniAppTransfer.installWith(content(data = byteArrayOf(4, 5)), AppOrigin.Imported, saver::install) { id, d -> got += id to d.size; 7 }
        assertEquals(listOf((r.outcome as SaveOutcome.Saved).entry.id to 2), got)
        assertEquals(7, r.dataRows)
        assertNull(r.dataError)
    }

    @Test fun notSavedMeansNoDataCopy() = runTest {
        var copies = 0
        val r = MiniAppTransfer.installWith(content(files = emptyMap(), data = byteArrayOf(1)), AppOrigin.Imported, saver::install) { _, _ -> copies++; 1 }
        assertTrue(r.outcome !is SaveOutcome.Saved)
        assertEquals(0, copies)
        assertEquals(emptyList<Any>(), store.list())
    }
}
