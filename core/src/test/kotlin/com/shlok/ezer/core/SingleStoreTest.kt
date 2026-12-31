package com.shlok.ezer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A store that keeps its values in memory must exist once. Two of them on the same data do not see each other's
 * changes, and the older copy can write old values back.
 */
class SingleStoreTest {
    private val getter = Regex("""\bfun get\(\w+: Context\)[^\n]*(?:\n[^\n]*){0,6}""")
    private val memory = Regex("""\bMutable(?:State|Shared)Flow\b|^    (?:@Volatile )?(?:private|internal|protected)? ?var """, RegexOption.MULTILINE)

    private val topClass = Regex("""^(?:\w+ )*class """, RegexOption.MULTILINE)

    /** True when get(context) builds a new object on every call while the class remembers values. */
    private fun copiesItsMemory(source: String): Boolean {
        val get = getter.find(source) ?: return false
        if (listOf("instance ?:", "shared ?:", "Owner").any { it in get.value }) return false
        // The class around this get: from the last class at the left margin to its companion.
        val before = source.substring(0, get.range.first).substringBeforeLast("companion object")
        return memory.containsMatchIn(before.substring(topClass.findAll(before).lastOrNull()?.range?.first ?: 0))
    }

    @Test fun storesWithMemoryExistOnce() {
        val files = RepoSources().modules.flatMap { it.mainSourceDirs }.flatMap { dir ->
            dir.walkTopDown().filter { it.extension == "kt" }.map { it.name to it.readText() }
        }
        assertTrue(files.count { (_, text) -> getter.containsMatchIn(text) } >= 15)
        assertEquals(emptyList<String>(), files.filter { (_, text) -> copiesItsMemory(text) }.map { it.first })
    }

    /** The app fills in the proxy setting of the new network part only. Whoever still asks the old one goes around the user's proxy. */
    @Test fun everybodyAsksTheSameProxySetting() {
        val old = Regex("""\bcom\.shlok\.ezer\.core\.net\.(?:NetProxy|\*)""")
        val left = listOf("core/net", "core/search").map { it.replace('/', java.io.File.separatorChar) }
        val files = RepoSources().modules.flatMap { it.mainSourceDirs }.flatMap { dir -> dir.walkTopDown().filter { it.extension == "kt" } }
        val askTheOld = files.filter { f -> left.none { f.parentFile.path.endsWith("ezer" + java.io.File.separatorChar + it) } && old.containsMatchIn(f.readText()) }
        assertEquals(emptyList<String>(), askTheOld.map { it.name })
        assertTrue(files.count { "core.engine.net.NetProxy" in it.readText() } >= 15)
    }

    @Test fun hiltMakesEveryObjectOnce() {
        val provided = RepoSources().modules.flatMap { it.mainSourceDirs }.flatMap { dir ->
            dir.walkTopDown().filter { it.extension == "kt" }.flatMap { file -> file.readLines().filter { "@Provides" in it } }
        }
        assertTrue("only ${provided.size} provided objects found", provided.size >= 20)
        assertEquals("write @Provides @Singleton on one line", emptyList<String>(), provided.filterNot { "@Provides @Singleton fun " in it }.map { it.trim() })
    }

    @Test fun theCheckSeesACopyAndAcceptsOneObject() {
        fun store(field: String, get: String) = "class A(p: P) {\n    $field\n    companion object {\n        $get\n    }\n}\n"
        val copy = "fun get(context: Context) = A(context.prefs())"
        val once = "fun get(context: Context): A = instance ?: synchronized(this) {\n            instance ?: A(context.prefs()).also { instance = it }\n        }"
        val state = "private val _state = MutableStateFlow(0)"
        assertTrue(copiesItsMemory(store(state, copy)))
        assertTrue(copiesItsMemory(store("private var cached = 0", copy)))
        assertTrue(copiesItsMemory("class B {\n    companion object {\n    }\n}\n" + store(state, copy)))
        assertEquals(false, copiesItsMemory("import kotlinx.coroutines.flow.MutableStateFlow\n" + store("val a = 1", copy)))
        assertEquals(false, copiesItsMemory(store(state, once)))
        assertEquals(false, copiesItsMemory(store("val on get() = p.on", copy)))
    }
}
