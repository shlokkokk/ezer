package com.shlok.ezer.core.docs

import com.shlok.ezer.core.RepoSources
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class UiPagesDocumentedTest {
    private val sources = RepoSources()
    private val root = sources.root

    
    private val docs by lazy {
        File(root, "docs/dev").listFiles()?.filter { it.extension == "md" }.orEmpty().joinToString("\n") { it.readText() }
    }

    
    private val routes by lazy {
        val text = sources.findSourceFile("ui/Navigation.kt").readText()
        PAGE.findAll(text.substringAfter("sealed interface AppRoute {").substringBefore("\n}")).map { it.groupValues[1] }.toList()
    }

    
    private val activities by lazy {
        sources.allMainManifests().flatMap { manifest ->
            ACTIVITY.findAll(manifest.readText()).map { it.groupValues[1].substringAfterLast('.') }.toList()
        }.distinct()
    }

    private val pages by lazy { routes + activities }

    @Test fun pagesAreFound() {
        assertTrue("Could not read the AppRoute pages (did `app/ui/Navigation.kt` change shape?)", routes.size >= 30)
        assertTrue("Could not read activities from the manifest", activities.size >= 9)
        assertTrue("Could not read docs under docs/dev", docs.length > 10_000)
    }

    @Test fun everyPageIsWrittenDownInTheDevDocs() {
        val missing = pages.filter { it !in NOT_A_PAGE }.filterNot { page ->
            page in docs || NAMED[page]?.let { it in docs } == true
        }
        assertTrue(
            "docs/dev says nothing about these screens (add a line to ui.md or the doc they belong in; if docs call them something else, register it in NAMED):\n" +
                missing.joinToString("\n") { "  $it" },
            missing.isEmpty(),
        )
    }

    @Test fun theTablesDoNotOutliveTheirPages() {
        val gone = (NAMED.keys + NOT_A_PAGE) - pages.toSet()
        assertTrue("These screens in NAMED / NOT_A_PAGE no longer exist in code; delete these lines:\n" + gone.joinToString("\n") { "  $it" }, gone.isEmpty())
    }

    @Test fun everyRegisteredWordingIsActuallyInTheDocs() {
        val unwritten = NAMED.filterValues { it !in docs }
        assertTrue("These names in NAMED are not found in docs/dev:\n" + unwritten.entries.joinToString("\n") { "  ${it.key} → ${it.value}" }, unwritten.isEmpty())
    }

    private companion object {
        private val PAGE = Regex("""\bdata (?:object|class) (\w+)""")

        
        // `:app` writes the names short, modules in full. Activities of libraries are not Ezer pages.
        private val ACTIVITY = Regex("""<activity\s[^>]*?android:name="(?:com\.shlok\.ezer)?\.([\w.]+)"""", RegexOption.DOT_MATCHES_ALL)

        /** Pages the docs refer to by this name instead of the class name. */
        private val NAMED = mapOf(
            "RealtimeVoice" to "Live voice",
            "MiniAppImportActivity" to "Mini apps",
            "EzerAssistActivity" to "Default digital assistant",
        )

        /** Entries that draw no UI: they hand off and finish, so there is no page to document. */
        private val NOT_A_PAGE = setOf(
            // Target of the notification PendingIntent; it finishes as soon as it receives it
            "SelfNotificationActivity",
        )
    }
}
