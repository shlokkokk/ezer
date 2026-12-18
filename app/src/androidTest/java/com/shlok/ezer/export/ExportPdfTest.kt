package com.shlok.ezer.export

import android.print.PrintManager
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.shlok.ezer.ui.MainActivity
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ExportPdfTest {
    
    @Test fun stagedHtmlBecomesASystemPrintJob() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(context.cacheDir, "exports/test-pdf").apply { deleteRecursively(); mkdirs() }
        File(dir, "document.html").writeText("<html><body><h1>Rain expected tomorrow</h1><p>hello</p></body></html>")
        val jobName = "ezer-export-test-${System.nanoTime()}"
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var manager: PrintManager? = null
            scenario.onActivity { activity ->
                manager = activity.getSystemService(PrintManager::class.java)
                ExportPdf.print(activity, ExportPreview.Html(dir, "document.html", emptyList()), jobName)
            }
            val deadline = System.currentTimeMillis() + 15_000
            var found = false
            while (!found && System.currentTimeMillis() < deadline) {
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                scenario.onActivity { found = manager!!.printJobs.any { it.info.label == jobName } }
                if (!found) Thread.sleep(200)
            }
            assertTrue("the system should have this print job", found)
            scenario.onActivity { manager!!.printJobs.filter { it.info.label == jobName }.forEach { it.cancel() } }
        }
    }
}
