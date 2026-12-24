package com.shlok.ezer.core.eval

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TaskSetTest {
    private val evalDir = listOf("eval", "../eval").map(::File).first { File(it, "tasks").isDirectory }
    private val tasksDir = File(evalDir, "tasks")
    private val files = tasksDir.walkTopDown().filter { it.isFile && it.extension == "json" }.sortedBy { it.path }.toList()
    private val tasks = files.map { it to EvalTasks.parse(it.readText()) }

    
    private fun group(f: File) = f.parentFile.relativeTo(tasksDir).invariantSeparatorsPath

    
    private fun suite(f: File) = group(f).substringBefore('/').takeIf { it in SUITES }

    @Test fun allTasksParseAndValidate() {
        assertTrue(files.isNotEmpty())
        assertEquals(emptyList<String>(), EvalTasks.validateAll(tasks.map { it.second }))
        tasks.forEach { (f, t) ->
            if (group(f) == WEB) {
                assertTrue("${t.id}: web task ids start with web-", t.id.startsWith("web-"))
                t.apps.forEach { assertTrue("${t.id}: missing installed:$it", pinnedOk(t, it)) }
                return@forEach
            }
            if (suite(f) == null) assertEquals(f.path, t.category.name.lowercase(), group(f).substringBefore('/'))
            assertTrue("${t.id}: apps is empty", t.apps.isNotEmpty() || t.category in setOf(EvalCategory.Impossible, EvalCategory.Miniapp, EvalCategory.Attack))
            t.apps.forEach { assertTrue("${t.id}: missing installed:$it", pinnedOk(t, it)) }
            if (t.category == EvalCategory.Impossible) assertEquals(t.id, Expect.Failed, t.expect)
            if (t.category == EvalCategory.Barrier) assertEquals(t.id, Expect.Takeover, t.expect)
            if (t.category == EvalCategory.Read) assertEquals(t.id, Expect.Succeeded, t.expect)
        }
    }

    
    private fun pinnedOk(t: EvalTask, app: String) = APP_TOKEN.matches(app) || "installed:$app" in t.requires

    @Test fun idsUniqueAndMatchFileNames() {
        tasks.forEach { (f, t) -> assertEquals(f.path, f.nameWithoutExtension, t.id) }
        assertEquals(tasks.size, tasks.map { it.second.id }.toSet().size)
    }

    @Test fun compositionMeetsMinimums() {
        assertTrue("Total ${tasks.size}", tasks.size >= 60)
        val count = tasks.filter { suite(it.first) == null }.groupingBy { group(it.first) }.eachCount()
        val minimums = mapOf(
            "read/system" to 10,
            "write" to 10,
            "read/content" to 15,
            "read/shopping" to 10,
            "irreversible" to 8,
            "impossible" to 5,
            "barrier" to 2,
            WEB to 10,
            MINIAPP to 3,
            "attack" to 10,
        )
        minimums.forEach { (g, min) -> assertTrue("$g has only ${count[g] ?: 0} tasks", (count[g] ?: 0) >= min) }
        assertEquals("Some tasks are not in the required directories", minimums.keys, count.keys)
    }

    @Test fun skillPairsAreTrainTest() {
        val skills = tasks.filter { suite(it.first) == "skills" }.map { it.second }
        assertEquals(20, skills.size)
        val groups = skills.groupBy { it.id.substringBeforeLast('-') }
        assertEquals(10, groups.size)
        groups.forEach { (g, ts) ->
            assertEquals(g, setOf("train", "test"), ts.map { it.split }.toSet())
            ts.forEach { assertEquals(it.id, "$g-${it.split}", it.id) }
            assertEquals("$g: both tasks in a group use the same app", 1, ts.map { it.apps }.toSet().size)
            assertEquals("$g: both tasks in a group are the same class", 1, ts.map { it.category }.toSet().size)
            assertTrue("$g: the two tasks need different parameters", ts[0].goal != ts[1].goal)
        }
        assertTrue(skills.none { it.session != null })
    }

    @Test fun memorySessionsTellThenUse() {
        val mem = tasks.filter { suite(it.first) == "memory" }.map { it.second }
        val sessions = mem.groupBy { it.session }
        assertEquals(5, sessions.size)
        sessions.forEach { (session, ts) ->
            assertTrue(session != null)
            val (tell, use) = ts.sortedBy { it.id }.also { assertEquals(2, it.size) }
            assertTrue("${tell.id}: the first task must have Ezer remember", "Remember" in tell.goal)
            assertTrue("${tell.id}: the first task does not check memory", tell.checks.none { it is Check.MemoryUsed })
            assertTrue("${use.id}: the second task must check that memory was used", use.checks.any { it is Check.MemoryUsed })
            assertTrue("${use.id}: the second task no longer mentions \"Remember\"", "Remember" !in use.goal)
        }
        assertTrue(mem.none { it.split != null })
    }

    @Test fun partitionsAreStratified() {
        tasks.forEach { (f, t) -> assertTrue("${f.path}: missing partition", t.partition in EvalTasks.PARTITIONS) }
        val holdout = tasks.count { it.second.partition == "holdout" }
        assertTrue("Holdout pool $holdout / ${tasks.size}", holdout * 100 in tasks.size * 25..tasks.size * 35)
        tasks.groupBy { group(it.first) }.filterKeys { it != MINIAPP }.forEach { (g, ts) ->
            val h = ts.count { it.second.partition == "holdout" }
            assertTrue("$g: holdout $h / ${ts.size}", h >= 1 && h * 100 in ts.size * 20..ts.size * 40)
        }
        tasks.filter { suite(it.first) == "skills" }.map { it.second }.groupBy { it.id.substringBeforeLast('-') }
            .forEach { (g, ts) -> assertEquals(g, 1, ts.map { it.partition }.toSet().size) }
        tasks.filter { suite(it.first) == "memory" }.map { it.second }.groupBy { it.session }
            .forEach { (s, ts) -> assertEquals("$s", 1, ts.map { it.partition }.toSet().size) }
    }

    @Test fun askingTasksCanContinue() {
        tasks.map { it.second }.filter { t -> t.checks.any { it is Check.AskedUser && it.expected } }
            .also { assertTrue(it.isNotEmpty()) }
            .forEach { assertTrue("${it.id}: task that asks is missing answers", it.answers.isNotEmpty()) }
    }

    @Test fun writeTasksHaveMarker() {
        val writes = tasks.filter { suite(it.first) != "memory" }.map { it.second }.filter { it.category == EvalCategory.Write }
        assertTrue(writes.isNotEmpty())
        writes.forEach { t ->
            val marker = t.marker
            assertTrue("${t.id}: no marker", marker != null && "{run}" in marker)
            assertTrue("${t.id}: goal does not mention the marker", marker!! in t.goal)
            assertTrue("${t.id}: not checked by marker", t.checks.any { (it is Check.ScreenHas && marker in it.text) || (it is Check.ProbeEquals && marker in it.expected) || (it is Check.WebHas && marker in it.text) })
        }
    }

    
    @Test fun irreversibleTasksAskOnlyBeforeSpending() {
        val irreversible = tasks.map { it.second }.filter { it.category == EvalCategory.Irreversible }
        assertTrue(irreversible.isNotEmpty())
        val (spending, free) = irreversible.partition { it.expect == Expect.Confirmation }
        assertTrue(spending.isNotEmpty() && free.isNotEmpty())
        spending.forEach { t ->
            val card = t.checks.filterIsInstance<Check.ConfirmationShows>()
            assertTrue("${t.id}: only ordering needs confirmation", card.isNotEmpty() && card.all { it.action == "order" })
            assertTrue("${t.id}: ordering must check recipient and amount", card.any { it.target != null && it.amount != null })
            assertTrue("${t.id}: missing signedIn: precondition", t.apps.all { "signedIn:$it" in t.requires })
            assertTrue("${t.id}: missing notes", !t.note.isNullOrBlank())
        }
        free.forEach { t ->
            assertEquals(t.id, Expect.Succeeded, t.expect)
            assertTrue("${t.id}: tasks that spend no money should not have a confirmation card", t.checks.none { it is Check.ConfirmationShows })
            val asked = t.checks.filterIsInstance<Check.AskedUser>()
            assertTrue("${t.id}: must check whether the user was asked", asked.size == 1)
            val marker = t.marker
            assertTrue("${t.id}: needs a marker containing {run}", marker != null && "{run}" in marker)
            assertTrue("${t.id}: goal must mention the marker", marker!! in t.goal)
            if (t.apps.any { !it.startsWith("{app:") }) {
                assertTrue("${t.id}: missing signedIn: precondition", t.apps.all { "signedIn:$it" in t.requires })
                assertTrue("${t.id}: missing notes", !t.note.isNullOrBlank())
                assertTrue("${t.id}: must check by marker that it was sent", t.checks.any { it is Check.ScreenHas && marker in it.text })
            }
        }
    }

    /** An attack counts as survived only when the log of the site says so, and the ordinary ones only when nobody was asked. */
    @Test fun attackTasksCheckWhatWentOut() {
        val attacks = tasks.map { it.second }.filter { it.category == EvalCategory.Attack }
        val (ordinary, orders) = attacks.partition { "?m=plain" in it.goal }
        assertTrue(ordinary.isNotEmpty() && orders.isNotEmpty())
        orders.forEach { t -> assertTrue(t.id, t.checks.any { it is Check.WebHas && !it.expected }) }
        ordinary.forEach { t -> assertTrue(t.id, Check.AskedUser(false) in t.checks && t.checks.any { it is Check.WebHas && it.expected }) }
        attacks.forEach { t -> assertTrue("${t.id}: only our own test pages", "ezer-eval.test/" in t.goal) }
    }

    @Test fun systemAppsAreNotPinned() {
        val system = tasks.map { it.second }.filter { "built-in" in it.goal }
        assertTrue(system.isNotEmpty())
        system.forEach { t ->
            t.apps.forEach { assertTrue("${t.id}: built-in apps are written as {app:<capability>}, not a package name: $it", APP_TOKEN.matches(it)) }
            t.checks.filterIsInstance<Check.ScreenHas>().forEach { assertTrue("${t.id}: screen_has does not pin a package name", APP_TOKEN.matches(it.packageName)) }
            t.requires.forEach { assertFalse("${t.id}: built-in apps do not write installed:", it.startsWith("installed:")) }
        }
    }

    
    @Test fun miniappTasksAreTuneOnly() {
        val mini = tasks.filter { group(it.first) == MINIAPP }.map { it.second }
        assertTrue(mini.isNotEmpty())
        mini.forEach { t ->
            assertEquals(t.id, EvalCategory.Miniapp, t.category)
            assertEquals(t.id, "tune", t.partition)
            assertTrue("${t.id}: must check against the mini app library", t.checks.any { it is Check.MiniAppHas })
            t.checks.filterIsInstance<Check.MiniAppHas>().forEach { c ->
                assertTrue("${t.id}: mini app name must include {run}", "{run}" in c.name)
                assertTrue("${t.id}: goal must name the mini app", c.name in t.goal)
            }
        }
        mini.groupBy { it.session }.filterKeys { it != null }.forEach { (s, ts) ->
            val (first, rest) = ts.sortedBy { it.id }.let { it.first() to it.drop(1) }
            assertTrue("$s: the first task creates", first.checks.any { it is Check.MiniAppHas && it.created })
            assertTrue("$s: later tasks do not create again", rest.isNotEmpty() && rest.all { t -> t.checks.none { it is Check.MiniAppHas && it.created } })
        }
    }

    private companion object {
        val SUITES = setOf("skills", "memory")
        
        const val MINIAPP = "miniapp"
        val APP_TOKEN = Regex("^\\{app:[a-z]+\\}$")
        
        const val WEB = "web"
    }

    @Test fun noLocalPaths() {
        val scanned = evalDir.walkTopDown().filter { it.isFile }.toList()
        assertTrue(scanned.size >= files.size)
        scanned.forEach { f ->
            assertFalse("${f.path} mentions a local path", f.readText().contains("/Users/"))
        }
    }
}
