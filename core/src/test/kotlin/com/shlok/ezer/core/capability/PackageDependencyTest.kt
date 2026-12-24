package com.shlok.ezer.core.capability

import com.shlok.ezer.core.RepoSources
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PackageDependencyTest {
    private val sources = RepoSources()
    private val core = File(sources.root, "core/src/main/kotlin/com/shlok/ezer/core")
    private val appKtFiles by lazy { sources.allKtFiles(includeCore = false, includeAppAndFeatures = true) }
    private val ref = Regex("""com\.shlok\.ezer\.(core\.)?(cap\.([a-z0-9_]+)|assembly|screen\.uistate)\b""")

    private class Use(val file: File, val line: Int, val text: String, val target: String)

    
    private fun uses(root: File): List<Use> = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { f ->
        f.readLines().asSequence().mapIndexedNotNull { i, line ->
            val t = line.trim()
            if (t.startsWith("//") || t.startsWith("*") || t.startsWith("/*") || t.startsWith("package ")) null else Triple(i, line, t)
        }.flatMap { (i, line, _) ->
            ref.findAll(line).map { m -> Use(f, i + 1, line.trim(), (m.groupValues[1] + m.groupValues[2]).removeSuffix(".")) }
        }.toList()
    }.toList()

    
    private fun capOf(root: File, f: File): String? {
        val rel = f.relativeTo(root).invariantSeparatorsPath
        return if (rel.startsWith("cap/")) rel.removePrefix("cap/").substringBefore('/') else null
    }

    private fun appRelPath(f: File): String {
        val p = f.invariantSeparatorsPath
        val marker = "/com/shlok/ezer/"
        val idx = p.indexOf(marker)
        return if (idx >= 0) p.substring(idx + marker.length) else f.name
    }

    private fun appCapOf(f: File): String? {
        val rel = appRelPath(f)
        return if (rel.startsWith("cap/")) rel.removePrefix("cap/").substringBefore('/') else null
    }

    private fun usesIn(files: List<File>): List<Use> = files.flatMap { f ->
        f.readLines().asSequence().mapIndexedNotNull { i, line ->
            val t = line.trim()
            if (t.startsWith("//") || t.startsWith("*") || t.startsWith("/*") || t.startsWith("package ")) null else Triple(i, line, t)
        }.flatMap { (i, line, _) ->
            ref.findAll(line).map { m -> Use(f, i + 1, line.trim(), (m.groupValues[1] + m.groupValues[2]).removeSuffix(".")) }
        }.toList()
    }

    private fun report(bad: List<Use>, root: File) = bad.joinToString("\n") { "${it.file.relativeTo(root)}:${it.line}: ${it.text}" }

    @Test fun sourcesAreFound() {
        assertTrue("Cannot find core/app source dirs", core.isDirectory && File(core, "cap").isDirectory && appKtFiles.size >= 500)
    }

    @Test fun coreDoesNotKnowCapabilities() {
        val bad = uses(core).filter { u ->
            val rel = u.file.relativeTo(core).invariantSeparatorsPath
            !rel.startsWith("cap/") && !rel.startsWith("assembly/") && (u.target.startsWith("core.cap.") || u.target == "core.assembly")
        }
        assertTrue("Core references capabilities or the assembly layer:\n" + report(bad, core), bad.isEmpty())
    }

    @Test fun toolEngineDoesNotKnowInterfaceState() {
        val bad = uses(core).filter { u -> u.file.relativeTo(core).invariantSeparatorsPath.startsWith("tool/") && u.target == "core.screen.uistate" }
        assertTrue("Tool engine references UI state:\n" + report(bad, core), bad.isEmpty())
    }

    @Test fun capabilitiesDoNotKnowEachOther() {
        val bad = uses(core).filter { u ->
            val own = capOf(core, u.file) ?: return@filter false
            u.target == "core.assembly" || (u.target.startsWith("core.cap.") && u.target != "core.cap.$own")
        }
        assertTrue("Capabilities reference each other, or the assembly layer:\n" + report(bad, core), bad.isEmpty())
    }

    @Test fun remoteDoesNotKnowMcp() {
        val mcp = Regex("""com\.shlok\.ezer\.core\.mcp\b""")
        val bad = File(core, "remote").walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, line ->
                val t = line.trim()
                if (t.startsWith("//") || t.startsWith("*") || t.startsWith("/*") || !mcp.containsMatchIn(line)) null
                else "${f.relativeTo(core)}:${i + 1}: $t"
            }
        }.toList()
        assertTrue("core/remote references core/mcp (MCP plugs in via ProtocolEndpoint):\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun appCapabilitiesDoNotKnowEachOther() {
        val bad = usesIn(appKtFiles).filter { u ->
            val own = appCapOf(u.file) ?: return@filter false
            val other = u.target.removePrefix("core.").removePrefix("cap.")
            u.target.contains("cap.") && other != own
        }
        assertTrue("Capability dirs in the app reference each other:\n" + report(bad, sources.root), bad.isEmpty())
    }

    
    // `design` is only the resource class of `:design`; its Kotlin packages are `ui.*`, which are checked on their own below.
    private val capAllowed = setOf(
        "cap", "contracts", "core", "design", "R", "BuildConfig", "EzerApp", "diag", "i18n", "strings", "media", "platform", "device", "shell",
        "a11y", "assist", "sandbox", "setup", "web",
    )
    private val appRef = Regex("""com\.shlok\.ezer\.([A-Za-z_][A-Za-z0-9_]*(?:\.[a-z][a-z0-9_]*)*)""")

    
    @Test fun appCapabilitiesDoNotKnowFeatures() {
        val capFiles = appKtFiles.filter { appRelPath(it).startsWith("cap/") }
        assertTrue("No cap/ files discovered", capFiles.size >= 50)
        val bad = capFiles.flatMap { f ->
            f.readLines().asSequence().mapIndexedNotNull { i, line ->
                val t = line.trim()
                if (t.startsWith("//") || t.startsWith("*") || t.startsWith("/*") || t.startsWith("package ")) return@mapIndexedNotNull null
                val code = t.replace(Regex(""""(?:[^"\\]|\\.)*""""), "\"\"").substringBefore("//")
                appRef.findAll(code).map { it.groupValues[1] }.firstOrNull { path ->
                    val parts = path.split('.')
                    val allowed = if (parts[0] == "ui") path == "ui.theme" || path.startsWith("ui.theme.") else parts[0] in capAllowed && "ui" !in parts
                    !allowed
                }?.let { "${appRelPath(f)}:${i + 1}: $t" }
            }.toList()
        }.toList()
        assertTrue(
            "The app capability layer (cap/) references UI or other features. Capabilities sit below features: inject what you need from above (constructor params, callbacks)" +
                " or register with the capability layer; move strings and plain data classes to the capability layer or core; open screens by component name. Allowed packages are in capAllowed.\n" + bad.joinToString("\n"),
            bad.isEmpty(),
        )
    }

    /** Every package may use `strings`, so it must not use any of them. */
    @Test fun textsKnowNoOtherPackage() {
        val files = appKtFiles.filter { appRelPath(it).startsWith("strings/") }
        assertTrue("The text runtime was not found", files.any { it.name == "Strings.kt" })
        val bad = files.flatMap { f -> f.readLines().filter { it.startsWith("import com.shlok.ezer.") }.map { "${f.name}: $it" } }
        assertTrue("strings/ uses other packages:\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun appPackageEdgesAreTrackedAndOnlyShrink() {
        val topPackages = appKtFiles.mapNotNull { f ->
            val rel = appRelPath(f)
            rel.substringBefore('/').takeIf { '/' in rel }
        }.toSet() - "strings"
        assertTrue("Too few top-level app packages (${topPackages.size})", topPackages.size >= 30)

        // `com.shlok.ezer.<module>.R` is the resource class of a module, not code of the package with that name.
        // Gradle already checks which module may use which.
        // `strings` holds the texts the build makes for every module. `textsKnowNoOtherPackage` keeps it at the bottom.
        val pkgRef = Regex("""\bcom\.shlok\.ezer\.([a-z][a-z0-9_]*)\b(?!\.R\b)""")
        val currentEdges = sortedSetOf<String>()
        val adj = mutableMapOf<String, MutableSet<String>>()
        topPackages.forEach { adj[it] = mutableSetOf() }

        appKtFiles.forEach { f ->
            val rel = appRelPath(f)
            val srcPkg = rel.substringBefore('/').takeIf { '/' in rel } ?: return@forEach
            if (srcPkg !in topPackages) return@forEach
            f.readLines().forEach { line ->
                val t = line.trim()
                if (t.startsWith("//") || t.startsWith("*") || t.startsWith("/*") || t.startsWith("package ")) return@forEach
                val code = t.replace(Regex(""""(?:[^"\\]|\\.)*""""), "\"\"").substringBefore("//")
                pkgRef.findAll(code).forEach { m ->
                    val dstPkg = m.groupValues[1]
                    if (dstPkg != srcPkg && dstPkg in topPackages) {
                        currentEdges += "$srcPkg -> $dstPkg"
                        adj.getValue(srcPkg) += dstPkg
                    }
                }
            }
        }

        val sccs = tarjanSccs(topPackages, adj).filter { it.size > 1 }
        val loopPackages = sccs.sumOf { it.size }
        println("PackageDependencyTest: ${topPackages.size} app packages, ${currentEdges.size} edges, cycle loop size = $loopPackages packages (SCCs: ${sccs.map { it.size }})")

        val goldenFile = File("../core/src/test/resources/repo-rules/package-edges.txt")
        if (System.getProperty("ezer.updatePackageEdges") == "true") {
            goldenFile.parentFile.mkdirs()
            goldenFile.writeText(currentEdges.joinToString("\n") + "\n", Charsets.UTF_8)
            return
        }

        assertTrue("Missing ${goldenFile.path}", goldenFile.isFile)
        val goldenEdges = goldenFile.readLines().map { it.trim() }.filter { it.isNotBlank() }.toSet()
        val added = currentEdges - goldenEdges
        val removed = goldenEdges - currentEdges
        assertTrue(
            "New app package dependencies added (cut edges, never add new ones):\n" + added.joinToString("\n"),
            added.isEmpty(),
        )
        assertTrue(
            "Listed app package dependencies no longer exist — remove them from core/src/test/resources/repo-rules/package-edges.txt:\n" +
                removed.joinToString("\n"),
            removed.isEmpty(),
        )
    }

    private fun loadModuleMap(): List<Pair<String, String>> {
        val mapFile = File(sources.root, "core/src/test/resources/repo-rules/module-map.txt")
        assertTrue("Missing ${mapFile.path}", mapFile.isFile)
        return mapFile.readLines()
            .map { it.substringBefore('#').trim() }
            .filter { it.isNotBlank() }
            .map { line ->
                val parts = line.split(Regex("""\s+"""), limit = 2)
                require(parts.size == 2) { "Bad module-map line: $line" }
                parts[0] to parts[1]
            }
            .sortedByDescending { it.first.length }
    }

    private fun lookupModule(moduleMap: List<Pair<String, String>>, key: String): String? =
        moduleMap.firstOrNull { (prefix, _) -> key == prefix || key.startsWith("$prefix.") }?.second

    private val refRegex = Regex("""\bcom\.shlok\.ezer\.([A-Za-z_][A-Za-z0-9_]*(?:\.[A-Za-z_][A-Za-z0-9_]*)*)""")

    private fun buildUiSymbolToFileKey(): Map<String, String> {
        val topDeclRegex = Regex("""^(?:(?:public|internal|sealed|open|abstract|data|value|inline|expect|actual|suspend|const)\s+)*(?:class|interface|object|enum\s+class|fun(?:\s+<[^>]*>)?|val|var|typealias)\s+([A-Za-z_][A-Za-z0-9_]*)(?!\.)""")
        val uiRootFiles = appKtFiles.filter { '/' in appRelPath(it) && appRelPath(it).substringBefore('/') == "ui" && appRelPath(it).count { c -> c == '/' } == 1 }
        val map = mutableMapOf<String, String>()
        uiRootFiles.forEach { f ->
            val fileKey = "ui." + f.nameWithoutExtension
            map[f.nameWithoutExtension] = fileKey
            f.readLines().forEach { raw ->
                if (raw.isNotEmpty() && !raw[0].isWhitespace()) {
                    topDeclRegex.find(raw.trim())?.let { m ->
                        map.putIfAbsent(m.groupValues[1], fileKey)
                    }
                }
            }
        }
        return map
    }

    private fun resolveTargetModule(
        path: String,
        moduleMap: List<Pair<String, String>>,
        uiSymbolToFileKey: Map<String, String>,
    ): String? {
        val first = path.substringBefore('.')
        if (first == "core" || first == "R" || first == "BuildConfig") return null
        if (first[0].isUpperCase()) return "app"
        if (first == "ui") {
            val rest = path.removePrefix("ui.")
            val second = rest.substringBefore('.')
            if (rest != path && second.isNotEmpty()) {
                uiSymbolToFileKey[second]?.let { return lookupModule(moduleMap, it) }
                if (second[0].isLowerCase()) return lookupModule(moduleMap, "ui.$second")
            }
            return "app"
        }
        return lookupModule(moduleMap, path)
    }

    @Test fun sharedUiDoesNotKnowShellOrFeatures() {
        val moduleMap = loadModuleMap()
        val uiSymbolToFileKey = buildUiSymbolToFileKey()
        val sharedFiles = appKtFiles.filter { f ->
            val rel = appRelPath(f)
            '/' in rel && lookupModule(moduleMap, rel.removeSuffix(".kt").replace('/', '.')) == "design"
        }
        assertTrue("Too few design files discovered (${sharedFiles.size})", sharedFiles.size >= 20)

        val nonDesignUiSymbols = uiSymbolToFileKey.entries
            .filter { (_, fileKey) -> lookupModule(moduleMap, fileKey) != "design" }
            .map { it.key }
        val shellSymbols = Regex("""(?<!\b(?:val|var|fun|class|interface|object)\s)\b(""" + nonDesignUiSymbols.joinToString("|") + """)\b""")
        val allowedModules = setOf("design", "platform", "contracts")
        val bad = sharedFiles.flatMap { f ->
            val rel = appRelPath(f)
            f.readLines().asSequence().mapIndexedNotNull { i, line ->
                val t = line.trim()
                if (t.startsWith("//") || t.startsWith("*") || t.startsWith("/*") || t.startsWith("package ")) return@mapIndexedNotNull null
                val code = t.replace(Regex(""""(?:[^"\\]|\\.)*""""), "\"\"").substringBefore("//")
                val badRef = refRegex.findAll(code).map { it.groupValues[1] }.firstOrNull { path ->
                    val targetMod = resolveTargetModule(path, moduleMap, uiSymbolToFileKey)
                    targetMod != null && targetMod !in allowedModules
                }
                val hasShellSym = nonDesignUiSymbols.isNotEmpty() && shellSymbols.containsMatchIn(code)
                if (badRef != null || hasShellSym) "$rel:${i + 1}: $t" else null
            }.toList()
        }
        assertTrue(
            "Design module references non-design UI, app shell, or features:\n" + bad.joinToString("\n"),
            bad.isEmpty(),
        )
    }

    @Test fun settingsDoesNotKnowOtherFeatureScreens() {
        val screens = Regex("""\bcom\.shlok\.ezer\.(calls|capsule|chat|task|voice|proactive)\.ui\b""")
        val settingsFiles = appKtFiles.filter { appRelPath(it).startsWith("settings/") }
        assertTrue("Too few settings files discovered (${settingsFiles.size})", settingsFiles.size >= 90)
        val bad = settingsFiles.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, line -> if (screens.containsMatchIn(line)) "${appRelPath(f)}:${i + 1}: ${line.trim()}" else null }
        }
        assertTrue(
            "Settings opens other features through SettingsNavigator, or shows them through a slot filled by the app shell:\n" + bad.joinToString("\n"),
            bad.isEmpty(),
        )
    }

    /** `fun a(app): A = a(app)` compiles, because the function hides the top-level one it meant, and never ends. */
    @Test fun noServiceProviderCallsItself() {
        val provider = Regex("""@Provides[^\n]*?\bfun (\w+)\([^)]*\): [^=\n]+=\s*(\w+)\(""")
        val found = appKtFiles.flatMap { f -> provider.findAll(f.readText()).map { appRelPath(f) to it.groupValues }.toList() }
        assertTrue("No provider found: the pattern no longer fits the code", found.size > 40)
        val bad = found.filter { (_, g) -> g[1] == g[2] }.map { (path, g) -> "$path: ${g[1]}" }
        assertTrue("Write the full name of the function that is meant:\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun ezerAppCastsCanOnlyShrink() {
        val castRegex = Regex("""\bas\??\s+(?:com\.shlok\.ezer\.)?EzerApp\b""")
        val goldenFile = File(sources.root, "core/src/test/resources/repo-rules/ezer-app-casts.txt")
        assertTrue("Missing ${goldenFile.path}", goldenFile.isFile)
        val golden = goldenFile.readLines()
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .associate { line ->
                val (path, count) = line.split("=", limit = 2)
                path.trim() to count.trim().toInt()
            }

        val current = sortedMapOf<String, Int>()
        appKtFiles.forEach { f ->
            val rel = appRelPath(f)
            val count = f.readLines().sumOf { line ->
                val t = line.trim()
                if (t.startsWith("//") || t.startsWith("*") || t.startsWith("/*")) 0
                else castRegex.findAll(t.replace(Regex(""""(?:[^"\\]|\\.)*""""), "\"\"").substringBefore("//")).count()
            }
            if (count > 0) current[rel] = count
        }

        val increased = current.filter { (path, count) -> count > (golden[path] ?: 0) }
        val decreased = golden.filter { (path, count) -> (current[path] ?: 0) < count }
        assertTrue(
            "New or increased casts to EzerApp (use narrow Owner interfaces or constructor injection):\n" +
                increased.entries.joinToString("\n") { (p, c) -> "$p: ${golden[p] ?: 0} -> $c" },
            increased.isEmpty(),
        )
        assertTrue(
            "Casts to EzerApp decreased — update core/src/test/resources/repo-rules/ezer-app-casts.txt:\n" +
                decreased.entries.joinToString("\n") { (p, c) -> "$p: $c -> ${current[p] ?: 0}" },
            decreased.isEmpty(),
        )
    }

    private fun tarjanSccs(nodes: Set<String>, adj: Map<String, Set<String>>): List<List<String>> {
        var index = 0
        val indices = mutableMapOf<String, Int>()
        val lowlink = mutableMapOf<String, Int>()
        val stack = ArrayDeque<String>()
        val onStack = mutableSetOf<String>()
        val out = mutableListOf<List<String>>()

        fun strongConnect(v: String) {
            indices[v] = index
            lowlink[v] = index
            index++
            stack.addLast(v)
            onStack += v

            for (w in adj[v].orEmpty()) {
                if (w !in indices) {
                    strongConnect(w)
                    lowlink[v] = minOf(lowlink.getValue(v), lowlink.getValue(w))
                } else if (w in onStack) {
                    lowlink[v] = minOf(lowlink.getValue(v), indices.getValue(w))
                }
            }

            if (lowlink.getValue(v) == indices.getValue(v)) {
                val comp = mutableListOf<String>()
                while (true) {
                    val w = stack.removeLast()
                    onStack -= w
                    comp += w
                    if (w == v) break
                }
                out += comp
            }
        }

        nodes.sorted().forEach { if (it !in indices) strongConnect(it) }
        return out
    }

    @Test fun appMainUsesAppearanceEzerTheme() {
        val bareTheme = Regex("""\bEzerTheme\s*\{""")
        val themeCall = Regex("""\bEzerTheme\s*\(""")
        val bad = mutableListOf<String>()
        appKtFiles.forEach { f ->
            val rel = appRelPath(f)
            if (rel == "ui/theme/Theme.kt") return@forEach
            val lines = f.readLines()
            lines.forEachIndexed { idx, raw ->
                val t = raw.trim()
                if (t.startsWith("//") || t.startsWith("*") || t.startsWith("/*")) return@forEachIndexed
                if (bareTheme.containsMatchIn(t)) {
                    bad += "$rel:${idx + 1}: bare EzerTheme { } ignores user appearance"
                } else if (themeCall.containsMatchIn(t)) {
                    val window = lines.subList(idx, minOf(idx + 5, lines.size)).joinToString(" ")
                    if (!window.contains("appearance =") && !window.contains("appearance=")) {
                        bad += "$rel:${idx + 1}: EzerTheme(...) must pass appearance ="
                    }
                }
            }
        }
        assertTrue(
            "Every production EzerTheme call must pass appearance = (never fall back to system/blue defaults):\n" + bad.joinToString("\n"),
            bad.isEmpty(),
        )
    }

    @Test fun plannedModuleGraphAndLayerRulesAreTracked() {
        val moduleMap = loadModuleMap()
        val uiSymbolToFileKey = buildUiSymbolToFileKey()

        val unmapped = mutableListOf<String>()
        val fileModule = mutableMapOf<File, String>()
        appKtFiles.forEach { f ->
            val rel = appRelPath(f)
            val mod = if ('/' !in rel) {
                "app"
            } else {
                val fileKey = rel.removeSuffix(".kt").replace('/', '.')
                lookupModule(moduleMap, fileKey)
            }
            if (mod == null) unmapped += rel else fileModule[f] = mod
        }
        assertTrue("Unmapped app files in module-map.txt:\n" + unmapped.joinToString("\n"), unmapped.isEmpty())

        val allModules = (moduleMap.map { it.second } + "app").toSortedSet()
        val refRegex = Regex("""\bcom\.shlok\.ezer\.([A-Za-z_][A-Za-z0-9_]*(?:\.[A-Za-z_][A-Za-z0-9_]*)*)""")
        val moduleEdges = sortedSetOf<String>()
        val adj = mutableMapOf<String, MutableSet<String>>()
        allModules.forEach { adj[it] = mutableSetOf() }

        fun layerViolation(src: String, dst: String): Boolean {
            if (src == dst || dst == "core" || dst == "contracts") return false
            return when {
                src == "app" -> false
                src.startsWith("feature:") -> dst == "app" || (dst.startsWith("feature:") && dst != src)
                src == "task" -> dst == "app" || dst.startsWith("feature:") || dst == "voice" || dst == "design"
                src == "voice" -> dst == "app" || dst.startsWith("feature:") || dst == "task"
                src == "data" -> dst == "app" || dst.startsWith("feature:") || dst == "task" || dst == "voice" || dst == "design" || dst == "device"
                src == "device" -> dst == "app" || dst.startsWith("feature:") || dst == "task" || dst == "voice" || dst == "data" || dst == "design"
                src == "design" -> dst != "platform"
                src == "contracts" -> true
                src == "platform" -> true
                else -> true
            }
        }

        val violations = sortedSetOf<String>()
        appKtFiles.forEach { f ->
            val srcMod = fileModule.getValue(f)
            f.readLines().forEach { line ->
                val t = line.trim()
                if (t.startsWith("//") || t.startsWith("*") || t.startsWith("/*") || t.startsWith("package ")) return@forEach
                val code = t.replace(Regex(""""(?:[^"\\]|\\.)*""""), "\"\"").substringBefore("//")
                refRegex.findAll(code).forEach { m ->
                    val dstMod = resolveTargetModule(m.groupValues[1], moduleMap, uiSymbolToFileKey) ?: return@forEach
                    if (dstMod != srcMod) {
                        val edge = "$srcMod -> $dstMod"
                        moduleEdges += edge
                        adj.getValue(srcMod) += dstMod
                        if (layerViolation(srcMod, dstMod)) violations += edge
                    }
                }
            }
        }

        val sccs = tarjanSccs(allModules, adj).filter { it.size > 1 }
        println("ModuleGraph: ${allModules.size} modules, ${moduleEdges.size} edges, loop modules = ${sccs.sumOf { it.size }} (SCCs: ${sccs.map { it.size }})")
        if (sccs.isNotEmpty()) {
            sccs.forEach { comp -> println("  Module SCC (${comp.size}): ${comp.joinToString(", ")}") }
        }
        println("Layer violations (${violations.size}):")
        violations.forEach { println("  VIOLATION: $it") }

        val goldenFile = File(sources.root, "core/src/test/resources/repo-rules/module-edges.txt")
        if (System.getProperty("ezer.updateModuleEdges") == "true") {
            goldenFile.parentFile.mkdirs()
            goldenFile.writeText(violations.joinToString("\n") + "\n", Charsets.UTF_8)
            return
        }

        assertTrue("Missing ${goldenFile.path}", goldenFile.isFile)
        val golden = goldenFile.readLines().map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("#") }.toSet()
        val added = violations - golden
        val removed = golden - violations
        assertTrue(
            "New module layer violations added (never add new ones):\n" + added.joinToString("\n"),
            added.isEmpty(),
        )
        assertTrue(
            "Listed module layer violations no longer exist — remove them from core/src/test/resources/repo-rules/module-edges.txt:\n" +
                removed.joinToString("\n"),
            removed.isEmpty(),
        )
    }
}
