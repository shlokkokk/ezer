package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.JdbcOpener
import com.shlok.ezer.core.miniapp.ColType
import com.shlok.ezer.core.miniapp.ColumnDecl
import com.shlok.ezer.core.miniapp.DataCheck
import com.shlok.ezer.core.miniapp.FeedDecl
import com.shlok.ezer.core.miniapp.FeedOn
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.NotificationOn
import com.shlok.ezer.core.miniapp.PackageContent
import com.shlok.ezer.core.miniapp.PackageException
import com.shlok.ezer.core.miniapp.PackageMeta
import com.shlok.ezer.core.miniapp.PackageProblem
import com.shlok.ezer.core.miniapp.TableDecl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PackageAndImportTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun exportAndReadRoundTripAndStripBindings() {
        val m = MiniAppManifest(
            name = "Tracker",
            tables = mapOf("items" to TableDecl(mapOf("title" to ColumnDecl(ColType.text, required = true)))),
            feeds = listOf(
                FeedDecl(
                    id = "f1",
                    title = "N",
                    on = FeedOn(notification = NotificationOn(apps = listOf("com.example"), match = "hi")),
                    then = "add",
                ),
            ),
        )
        val stripped = MiniAppPackage.stripBindings(m)
        assertTrue(stripped.feeds.single().on.notification!!.apps.isEmpty())

        val content = PackageContent(
            manifest = stripped,
            files = mapOf("ui/index.html" to "<h1>ok</h1>".toByteArray(Charsets.UTF_8)),
            meta = PackageMeta(format = 1, ezerVersion = "1.0.0", lib = 1, note = "test", withData = false),
            data = null,
        )
        val zip = MiniAppPackage.export(content)
        val read = MiniAppPackage.read(zip).getOrThrow()
        assertEquals("Tracker", read.manifest.name)
        assertEquals("<h1>ok</h1>", read.files.getValue("ui/index.html").toString(Charsets.UTF_8))
        assertEquals(null, read.data)
    }

    @Test
    fun readRejectsNewerFormatAndMismatch() {
        val badMetaZip = buildZip(
            mapOf(
                "app.json" to """{"name":"X"}""".toByteArray(),
                "meta.json" to """{"format":2,"ezerVersion":"2.0","lib":1,"note":"n","withData":false}""".toByteArray(),
            ),
        )
        val err1 = MiniAppPackage.read(badMetaZip).exceptionOrNull() as PackageException
        assertEquals(PackageProblem.NewerFormat, err1.problem)

        val mismatchZip = buildZip(
            mapOf(
                "app.json" to """{"name":"X"}""".toByteArray(),
                "meta.json" to """{"format":1,"ezerVersion":"1.0","lib":1,"note":"n","withData":true}""".toByteArray(),
            ),
        )
        val err2 = MiniAppPackage.read(mismatchZip).exceptionOrNull() as PackageException
        assertEquals(PackageProblem.Invalid, err2.problem)
    }

    @Test
    fun exportDataAndImportedDataCheckAndCopy() {
        val m = MiniAppManifest(
            name = "Copy",
            tables = mapOf(
                "items" to TableDecl(
                    mapOf(
                        "title" to ColumnDecl(ColType.text, required = true),
                        "note" to ColumnDecl(ColType.text),
                    ),
                ),
            ),
        )
        val srcFile = tmp.newFile("src.db")
        val exportedFile = tmp.newFile("exp.db")
        val dstFile = tmp.newFile("dst.db")
        JdbcOpener.open(srcFile, false).use { db ->
            SchemaSql.init(db, m)
            db.exec("INSERT INTO \"items\" (\"title\", \"note\", \"_created\", \"_updated\", \"_source\") VALUES ('A', 'ok', 1, 1, 'ui')")
            MiniAppPackage.exportData(db, exportedFile, JdbcOpener)
        }
        val check = ImportedData.check(exportedFile, m, JdbcOpener) as DataCheck.Usable
        assertEquals(1, check.total)
        val copied = JdbcOpener.open(dstFile, false).use { dst ->
            SchemaSql.init(dst, m)
            ImportedData.copy(exportedFile, dst, m, JdbcOpener)
        }
        assertEquals(1, copied)
    }

    private fun buildZip(entries: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            entries.forEach { (k, v) ->
                zip.putNextEntry(ZipEntry(k))
                zip.write(v)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
