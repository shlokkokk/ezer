package com.shlok.ezer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class RepoRulesTest {
    private val sources = RepoSources()
    private val root = sources.root
    private val core = File(root, "core/src/main/kotlin/com/shlok/ezer/core")
    private val appKtFiles by lazy { sources.allKtFiles(includeCore = false, includeAppAndFeatures = true) }

    private fun rel(f: File) = f.relativeTo(root).invariantSeparatorsPath
    private fun appRel(f: File): String {
        val p = f.invariantSeparatorsPath
        val marker = "/com/shlok/ezer/"
        val idx = p.indexOf(marker)
        return if (idx >= 0) p.substring(idx + marker.length) else f.name
    }
    private fun kt(dir: File) = dir.walkTopDown().filter { it.isFile && it.extension == "kt" }
    private fun resource(name: String) = File(root, "core/src/test/resources/repo-rules/$name").readLines().filter { it.isNotBlank() }.toSet()

    
    private fun codeLines(f: File) = f.readLines().withIndex().filterNot { (_, l) ->
        val t = l.trim(); t.startsWith("//") || t.startsWith("*") || t.startsWith("/*")
    }

    @Test fun sourcesAreFound() {
        assertTrue("Cannot find core/app sources", sources.modules.size >= 2 && core.isDirectory && appKtFiles.size >= 500)
    }

    
    @Test fun repoRootHoldsOnlyKnownEntries() {
        val allowed = setOf(
            ".cursor", ".gitattributes", ".github", ".gitignore", "AGENTS.md", "LICENSE", "NOTICE", "README.md",
            "app", "build-logic", "build.gradle.kts", "companions", "contracts", "design", "core", "docs", "eval", "feature", "voice", "task", "data", "device", "gradle", "gradle.properties",
            "gradlew", "gradlew.bat", "licenses", "platform", "plugins", "settings.gradle.kts", "tools",
        )
        val tracked = gitFiles() ?: return
        val bad = tracked.map { it.substringBefore('/') }.toSet() - allowed
        assertTrue("New entry $bad at the repo root: companion programs go in companions/, dev scripts in tools/, designs, plans and prototypes in docs/design/", bad.isEmpty())
    }

    @Test fun designDocsUseKnownFolders() {
        val allowed = setOf("specs", "plans", "prototypes", "acceptance")
        val tracked = gitFiles() ?: return
        val bad = tracked.filter { it.startsWith("docs/design/") }.map { it.removePrefix("docs/design/") }
            .filter { '/' !in it || it.substringBefore('/') !in allowed }
        assertTrue("docs/design/ only uses four dirs: specs, plans, prototypes, acceptance:\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    
    @Test fun pagesLiveInFeatureUiPackages() {
        val baseline = setOf(
            "capsule/CapsuleCardParts.kt",
            "proactive/ProactiveLearnScreen.kt",
            "proactive/ProactiveScreen.kt",
        )
        val page = Regex("""fun\s+[A-Z]\w*Screen\s*\(""")
        val bad = appKtFiles.filter { f ->
            val r = appRel(f)
            r !in baseline && "@Composable" in f.readText() && codeLines(f).any { page.containsMatchIn(it.value) } &&
                !(r.contains("/ui/") || r.startsWith("ui/") && r.count { it == '/' } >= 2)
        }.map { appRel(it) }.toList()
        assertTrue("Screens belong in the ui/ subpackage of their feature package (e.g. settings/ui/, chat/ui/); the global ui/ root is for shared pieces only:\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    
    @Test fun coreHasNoTinyTopLevelPackages() {
        val baseline = setOf("capability")
        val bad = core.listFiles()!!.filter { it.isDirectory && it.name !in baseline }
            .map { it.name to kt(it).count() }.filter { it.second < 3 }
        assertTrue("Too few files in new core top-level package $bad: put them in an existing group first (agent, run, tool, cap, screen, safety, learn, model, device...)", bad.isEmpty())
    }

    
    @Test fun modelNamesAreNotCutToFit() {
        val namedHere = Regex("""(setTitle|rename)\(|(arg|scalar|str|string)\("(title|name)"\)""")
        val bad = (appKtFiles + kt(core)).flatMap { f ->
            codeLines(f).filter { (_, l) -> namedHere.containsMatchIn(l) && ".take(" in l }.map { (i, _) -> "${rel(f)}:${i + 1}" }
        }.toList()
        assertTrue("Model-chosen names are being truncated $bad: use ModelName.accept (rejects overlong), and fall back to the user's words or skip when rejected; see docs/dev/architecture.md \"Names the model gives\"", bad.isEmpty())
    }

    
    @Test fun pagesUseEzerComponents() {
        val baseline = setOf(
            "calls/ui/CallDialPad.kt",
        )
        val raw = Regex("""(?<![\w.])(AlertDialog|ModalBottomSheet|OutlinedTextField|TextField|OutlinedButton|Button|FilledTonalButton|ElevatedButton)\(""")
        val bad = appKtFiles.filter { f ->
            val r = appRel(f)
            !r.startsWith("ui/components/") && r !in baseline && "import androidx.compose.material3." in f.readText()
        }.flatMap { f ->
            codeLines(f).filter { raw.containsMatchIn(it.value) }.map { "${it.index + 1}".let { n -> "${appRel(f)}:$n" } }
        }.toList()
        assertTrue(
            "Screens use raw Material components; use the shared ui/components/ ones: AlertDialog -> EzerDialog, ModalBottomSheet -> EzerSheet (option lists use ActionSheet)," +
                "OutlinedTextField / TextField → EzerTextField,Button / OutlinedButton → EzerButton:\n" + bad.joinToString("\n"),
            bad.isEmpty(),
        )
    }

    /** A switch without a callback is only a picture. The row around it has to do the switching. */
    @Test fun everySwitchCanBeSwitched() {
        val silent = Regex("""EzerSwitch\([^{]*?,\s*null\s*[,)]""")
        val found = appKtFiles.filterNot { appRel(it).startsWith("ui/components/") }.flatMap { f ->
            val text = f.readText()
            silent.findAll(text).map { m -> "${appRel(f)}:${text.take(m.range.first).count { it == '\n' } + 1}" to text.take(m.range.first).takeLast(700) }
        }.toList()
        assertTrue("The rule no longer finds switches without a callback", found.isNotEmpty())
        val dead = found.filterNot { "toggleable(" in it.second }.map { it.first }
        assertTrue("These switches do nothing when tapped. Give them an onCheckedChange:\n" + dead.joinToString("\n"), dead.isEmpty())
    }

    /** When two modules use one resource name, the build silently keeps only one of them. */
    @Test fun resourceNamesAreUniqueAcrossModules() {
        val owners = sources.modules.flatMap { module -> module.resDirs.flatMap(::resourceNames).distinct().map { it to module.gradlePath } }
        assertTrue("Too few resources found (${owners.size})", owners.size > 25) // Pictures, themes and the few words Android reads itself. All other texts are in strings/en.yaml.
        val bad = duplicateOwners(owners)
        assertTrue("The same resource name exists in more than one module. Keep it in the lowest module that needs it:\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun duplicateResourceNamesAreReported() {
        val owners = listOf("string/a" to ":app", "string/b" to ":app", "string/a" to ":design", "drawable/a" to ":design")
        assertEquals(listOf("string/a in :app, :design"), duplicateOwners(owners))
    }

    private fun duplicateOwners(owners: List<Pair<String, String>>): List<String> =
        owners.groupBy({ it.first }, { it.second }).filterValues { it.size > 1 }.map { (name, modules) -> "$name in ${modules.joinToString()}" }.sorted()

    private fun resourceNames(res: File): List<String> = res.walkTopDown().filter { it.isFile }.flatMap { file ->
        val type = file.parentFile.name.substringBefore('-')
        if (type != "values") return@flatMap listOf("$type/${file.nameWithoutExtension}")
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement.childNodes
        (0 until nodes.length).mapNotNull { nodes.item(it) as? org.w3c.dom.Element }
            .map { "${it.tagName}/${it.getAttribute("name")}" }
    }.toList()

    
    @Test fun manifestComponentsKeepTheirNames() {
        val golden = resource("manifest-components.txt")
        val now = manifestComponents()
        val gone = golden - now
        val added = now - golden
        assertTrue("Manifest components keep their package and class names (the system stores full names). Missing:\n" + gone.joinToString("\n"), gone.isEmpty())
        assertTrue("Newly registered manifest components: add these lines to core/src/test/resources/repo-rules/manifest-components.txt so they stay protected:\n" +
            added.joinToString("\n"), added.isEmpty())
    }

    private fun manifestComponents(): Set<String> {
        val android = "http://schemas.android.com/apk/res/android"
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val manifests = sources.allMainManifests()
        assertTrue("No Android manifests discovered", manifests.isNotEmpty())
        return manifests.flatMap { manifest ->
            val moduleDir = manifest.parentFile.parentFile.parentFile
            val gradleText = File(moduleDir, "build.gradle.kts").takeIf { it.isFile }?.readText().orEmpty()
            val doc = factory.newDocumentBuilder().parse(manifest)
            val ns = Regex("""namespace\s*=\s*"([^"]+)"""").find(gradleText)?.groupValues?.get(1)
                ?: doc.documentElement.getAttribute("package")
            listOf("activity", "activity-alias", "service", "receiver", "provider").flatMap { tag ->
                val nodes = doc.getElementsByTagName(tag)
                (0 until nodes.length).map { i ->
                    val name = (nodes.item(i) as org.w3c.dom.Element).getAttributeNS(android, "name")
                    "$tag\t" + if (name.startsWith(".")) ns + name else name
                }
            }
        }.toSet()
    }

    
    @Test fun vendorNamesOnlyInDeviceProfile() {
        val brand = Regex(""""(?i)(xiaomi|redmi|poco|oppo|oneplus|realme|vivo|iqoo|honor|huawei|samsung|nubia|redmagic|meizu|zte|motorola|lenovo|asus|tecno|infinix|transsion|hyperos|miui|coloros|oxygenos|magicos|originos|funtouch|harmonyos|emui|one ?ui|flyme)"""")
        val home = File(core, "device/DeviceProfile.kt").canonicalFile
        val bad = (appKtFiles + kt(core)).filter { it.canonicalFile != home }.flatMap { f ->
            codeLines(f).filter { brand.containsMatchIn(it.value) }.map { "${rel(f)}:${it.index + 1}: ${it.value.trim()}" }
        }.toList()
        assertTrue("Brand lists live only in core/device/DeviceProfile.kt (VendorFamily / SystemSkin); everything else queries DeviceProfile and keeps a generic path:\n" +
            bad.joinToString("\n"), bad.isEmpty())
    }

    /**
     * The vendor is recognised only through the device profile entry: the app process uses `DeviceProfiles.family` /
     * `DeviceProfiles.current` instead of reading Build fields in several places and passing on only some of them
     * (without PRODUCT the official emulator is misread). The shell process has no app context, so `ShellCallAudio` reads
     * the three fields itself and hands them to core. Diagnostics (device info, diagnostic bundle, self-check, phone data)
     * only write the vendor into the report and decide nothing from it.
     */
    @Test fun vendorBuildFieldsOnlyReadThroughDeviceProfiles() {
        val read = Regex("""\bBuild\.(MANUFACTURER|BRAND)\b""")
        val allowed = setOf(
            "device/DeviceProfiles.kt", "cap/phone/shell/ShellCallAudio.kt",
            "ui/MainActivity.kt", "DiagnosticsCollector.kt", "selfcheck/AndroidSelfCheck.kt", "cap/phonedata/DeviceData.kt",
        )
        val bad = (appKtFiles + kt(core)).filter { f -> appRel(f) !in allowed }.flatMap { f ->
            codeLines(f).filter { read.containsMatchIn(it.value) }.map { "${rel(f)}:${it.index + 1}: ${it.value.trim()}" }
        }.toList()
        assertTrue("Read Build.MANUFACTURER / Build.BRAND only in the device profile entry (app/.../device/DeviceProfiles.kt), the shell process (ShellCallAudio) and diagnostics;" +
            "For per-vendor handling use DeviceProfiles.family (vendor family only) or DeviceProfiles.current (with system skin), and pass VendorFamily / DeviceProfile as parameters in tests:\n" +
            bad.joinToString("\n"), bad.isEmpty())
    }

    // Model providers

    /** New providers are reviewed first: mainstream and trusted, with real user demand, not a traffic funnel. Niche providers, third-party relays and aggregators are not accepted. */
    @Test fun providerPresetsAreReviewed() {
        val golden = resource("providers.txt")
        val src = sources.findSourceFile("settings/ProviderPresets.kt").readText()
        val now = Regex("""ProviderPreset\(\s*"([^"]+)"\s*,\s*ProviderConfig\.Kind\.\w+\s*,\s*"([^"]+)"""")
            .findAll(src).map { "${it.groupValues[1]}\t${it.groupValues[2]}" }.toSet()
        assertTrue("Provider presets not found; ProviderPresets.kt changed shape, update this test", now.size > 5)
        val added = now - golden
        val gone = golden - now
        assertTrue("New provider $added: review it first (mainstream and trusted, real user demand, not a traffic funnel), then add these lines to " +
            "core/src/test/resources/repo-rules/providers.txt", added.isEmpty())
        assertTrue("Provider preset removed $gone: once confirmed, delete the matching line from providers.txt", gone.isEmpty())
    }

    // Third-party attribution

    /** A source file whose header says it came from another project must be listed in licenses/THIRD_PARTY_NOTICES.md (full path or its directory). */
    @Test fun adaptedFilesAreListedInNotices() {
        val notices = File(root, "licenses/THIRD_PARTY_NOTICES.md").readText()
        val listed = Regex("`([^`\\s]+)`").findAll(notices).map { it.groupValues[1] }.filter { '/' in it }.toList()
        val origin = Regex("""(?i)(copyright(?!.*ezer authors)|(adapted|ported|derived|copied) from|\bportions\b)""")
        val comment = Regex("""^\s*(\*|//|#|/\*)""")
        val exts = setOf("kt", "java", "py", "go", "c", "h", "cpp", "js", "ts", "sh", "rs")
        val scanRoots = sources.allMainSourceDirs() + listOf("companions", "tools", "plugins").map { File(root, it) }.filter { it.isDirectory }
        val bad = scanRoots
            .flatMap { dir -> dir.walkTopDown().onEnter { it.name != "build" && it.name != "node_modules" }.filter { it.isFile && it.extension in exts }.toList() }
            .filter { f -> f.useLines { ls -> ls.take(25).any { comment.containsMatchIn(it) && origin.containsMatchIn(it) } } }
            .map { rel(it) }
            .filter { path -> listed.none { l -> path == l || (l.endsWith("/") && path.startsWith(l)) } }
        assertTrue("These files name an external origin in their header but are not registered in licenses/THIRD_PARTY_NOTICES.md (use the full path):\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun noticesPointAtRealFiles() {
        val notices = File(root, "licenses/THIRD_PARTY_NOTICES.md").readText()
        val roots = sources.modules.map { "${rel(it.dir)}/" } + listOf("companions/", "tools/", "plugins/", "licenses/", "docs/")
        val bad = Regex("`([^`\\s]+)`").findAll(notices).map { it.groupValues[1] }
            .filter { p -> roots.any { p.startsWith(it) } }.filterNot { File(root, it).exists() }.toList()
        assertTrue("Paths in THIRD_PARTY_NOTICES.md do not exist (file moved?):\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    
    private fun gitFiles(): List<String>? = runCatching {
        val p = ProcessBuilder("git", "ls-files").directory(root).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readLines()
        if (p.waitFor() == 0) out else null
    }.getOrNull()
}
