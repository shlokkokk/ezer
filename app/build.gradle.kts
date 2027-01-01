plugins {
    id("ezer.android.application")
    id("ezer.compose")
    id("ezer.screen-tests")
    id("ezer.hilt")
    alias(libs.plugins.kotlin.serialization)
}

val gitHash: String = runCatching {
    providers.exec { commandLine("git", "rev-parse", "--short=7", "HEAD") }.standardOutput.asText.get().trim()
}.getOrNull()?.takeIf { it.isNotEmpty() } ?: "dev"

android {
    namespace = "com.shlok.ezer"

    defaultConfig {
        applicationId = "com.shlok.ezer"
        versionCode = 79
        versionName = "1.0.10"
        buildConfigField("String", "GIT_HASH", "\"$gitHash\"")
        buildConfigField("boolean", "BETA", "false")
        buildConfigField("boolean", "ADB_LOGS", "false")
        buildConfigField("boolean", "RECORDER", "false")
    }

    packaging {
        // Code is stored compressed: the download is about 50 MB smaller and nothing is left out.
        dex { useLegacyPackaging = true }
        jniLibs {
            useLegacyPackaging = true
            excludes += listOf("armeabi-v7a", "x86", "x86_64").flatMap { abi -> listOf("lib/$abi/libsherpa-onnx*.so", "lib/$abi/libonnxruntime*.so") }
            // Tesseract4Android (Arabic-script screen reading) likewise ships arm64-v8a only
            excludes += listOf("armeabi-v7a", "x86", "x86_64").flatMap { abi ->
                listOf("libtesseract.so", "libleptonica.so", "libpngx.so", "libjpeg.so").map { "lib/$abi/$it" }
            }
        }
    }

    splits {
        abi {
            isEnable = gradle.startParameter.taskNames.any { Regex("(?i)(perf|release)").containsMatchIn(it) }
            reset()
            include("arm64-v8a")
            isUniversalApk = true
        }
    }
    androidResources {
        noCompress += "xz"
        // Tesseract assets.openFd() requires an uncompressed entry; traineddata is already compressed
        noCompress += "traineddata"
        ignoreAssetsPatterns += listOf(
            "!.svn", "!.git", "!.ds_store", "!*.scc", ".*", "<dir>_*", "!CVS", "!thumbs.db", "!picasa.ini", "!*~",
            "!test.html",
        )
    }

    sourceSets.getByName("androidTest").assets.directories.add(rootProject.file("eval/tasks").absolutePath)
    sourceSets.getByName("main").jniLibs.directories.add(layout.buildDirectory.dir("generated/tailscale/jniLibs").get().asFile.absolutePath)

    listOf("release", "perf", "logs").forEach { sourceSets.maybeCreate(it).kotlin.directories.add("src/noLeaks/java") }

    buildTypes {
        getByName("debug") { buildConfigField("boolean", "RECORDER", "true") }
        if (providers.gradleProperty("devInstall").isPresent) getByName("debug") {
            applicationIdSuffix = ".dev"
            resValue("string", "app_name", "Ezer Dev")
        }
        create("perf") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            isProfileable = true
            matchingFallbacks += "release"
            // The fast build for daily use on the author's phone. It updates the debug build in place and keeps the full log.
            if (providers.gradleProperty("devInstall").isPresent) {
                buildConfigField("boolean", "RECORDER", "true")
                applicationIdSuffix = ".dev"
                resValue("string", "app_name", "Ezer Dev")
            }
        }
        create("logs") {
            initWith(getByName("perf"))
            applicationIdSuffix = ".logs"
            versionNameSuffix = "-logs"
            isDebuggable = true
            isProfileable = false
            resValue("string", "app_name", "Ezer Logs")
            buildConfigField("boolean", "ADB_LOGS", "true")
            matchingFallbacks += "release"
        }
    }

    buildFeatures {
        buildConfig = true
        resValues = true
    }
}

val tailscaleBinary = tasks.register<Exec>("tailscaleBinary") {
    description = "Cross-compiles companions/tailscale into jniLibs/arm64-v8a/libezerts.so (needs Go)"
    val output = layout.buildDirectory.file("generated/tailscale/jniLibs/arm64-v8a/libezerts.so")
    workingDir(rootProject.file("companions/tailscale"))
    inputs.files(fileTree(rootProject.file("companions/tailscale")) { include("*.go", "go.mod", "go.sum"); exclude("*_test.go") })
    outputs.file(output)
    environment("GOOS", "android"); environment("GOARCH", "arm64"); environment("CGO_ENABLED", "0")
    environment("GOCACHE", rootProject.layout.buildDirectory.dir("go-cache").get().asFile.absolutePath)
    doFirst { output.get().asFile.parentFile.mkdirs() }
    commandLine("go", "build", "-trimpath", "-buildvcs=false", "-ldflags=-s -w", "-o", output.get().asFile.absolutePath, ".")
}
tasks.matching { it.name.startsWith("merge") && it.name.endsWith("JniLibFolders") }.configureEach { dependsOn(tailscaleBinary) }

dependencies {
    implementation(project(":core"))
    implementation(project(":platform"))
    implementation(project(":contracts"))
    implementation(project(":design"))
    implementation(project(":data"))
    implementation(project(":device"))
    implementation(project(":voice"))
    implementation(project(":task"))
    implementation(project(":feature:about"))
    implementation(project(":feature:tools"))
    implementation(project(":feature:memory"))
    implementation(project(":feature:channels"))
    implementation(project(":feature:mcp"))
    implementation(project(":feature:miniapp"))
    implementation(project(":feature:browser"))
    implementation(project(":feature:proactive"))
    implementation(project(":feature:setup"))
    implementation(project(":feature:self"))
    implementation(project(":feature:voice"))
    implementation(project(":feature:task"))
    implementation(project(":feature:capsule"))
    implementation(project(":feature:calls"))
    implementation(project(":feature:settings"))
    implementation(project(":feature:chat"))
    implementation(libs.protobuf.lite)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.window)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.tracing.ktx)
    implementation(libs.androidx.webkit)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.xz)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.mlkit.text.recognition)
    implementation(libs.mlkit.text.recognition.chinese)
    implementation(libs.zxing.core)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    implementation(files("libs/sherpa-onnx-2.0.3-static.aar"))
    implementation(files("libs/tesseract4android-4.9.0.aar"))

    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.hilt.android.testing)
    kspTest(libs.hilt.compiler)
    testImplementation(testFixtures(project(":platform")))
    testImplementation(testFixtures(project(":design")))
    testImplementation(testFixtures(project(":voice")))
    testImplementation(testFixtures(project(":device")))
    testImplementation(testFixtures(project(":task")))
    androidTestImplementation(testFixtures(project(":core")))

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.hilt.android.testing)
    kspAndroidTest(libs.hilt.compiler)
    debugImplementation(libs.compose.ui.test.manifest)
    // Finds memory leaks in debug builds, see src/debug/.../Leaks.kt. Not in any build that users get.
    debugImplementation(libs.leakcanary.watcher)
    debugImplementation(libs.leakcanary.watcher.androidx)
    debugImplementation(libs.shark.android)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.espresso)
    androidTestImplementation(libs.okhttp.mockwebserver)
    androidTestImplementation(libs.junit)
}

androidComponents {
    beforeVariants { variant ->
        if (variant.buildType != "debug") {
            (variant as? com.android.build.api.variant.HasHostTestsBuilder)
                ?.hostTests
                ?.get(com.android.build.api.variant.HostTestBuilder.UNIT_TEST_TYPE)
                ?.enable = false
        }
    }
}

val releaseSigning: Map<String, String?> =
    listOf("ezerReleaseStoreFile", "ezerReleaseStorePassword", "ezerReleaseKeyAlias")
        .associateWith { providers.gradleProperty(it).orNull }
val signReleaseApks = tasks.register("signReleaseApks") {
    description = "Signs the release APKs with the Ezer release key."
    onlyIf { releaseSigning.values.all { it != null } }
    val version = android.defaultConfig.versionName
    val buildToolsVersion = android.buildToolsVersion
    val sdkDir = androidComponents.sdkComponents.sdkDirectory
    val dir = layout.buildDirectory.dir("outputs/apk/release")
    val tool = if (System.getProperty("os.name").startsWith("Windows")) "apksigner.bat" else "apksigner"
    doLast {
        val apksigner = sdkDir.get().asFile.resolve("build-tools/$buildToolsVersion/$tool")
        val out = dir.get().asFile
        mapOf("universal" to "Ezer-v$version.apk", "arm64-v8a" to "Ezer-v$version-arm64.apk").forEach { (abi, name) ->
            val signed = out.resolve(name)
            val process = ProcessBuilder(
                apksigner.path, "sign",
                "--ks", releaseSigning.getValue("ezerReleaseStoreFile"),
                "--ks-pass", "env:EZER_RELEASE_STORE_PASSWORD", "--ks-key-alias", releaseSigning.getValue("ezerReleaseKeyAlias"),
                "--out", signed.path, out.resolve("app-$abi-release-unsigned.apk").path,
            ).inheritIO()
            process.environment()["EZER_RELEASE_STORE_PASSWORD"] = releaseSigning.getValue("ezerReleaseStorePassword")
            check(process.start().waitFor() == 0) { "apksigner failed for $name" }
            out.resolve("$name.idsig").delete()
        }
    }
}
tasks.matching { it.name == "assembleRelease" }.configureEach { finalizedBy(signReleaseApks) }

tasks.withType<Test>().configureEach {
    inputs.file(rootProject.file("licenses/THIRD_PARTY_NOTICES.md")).withPropertyName("thirdPartyNotices")
    // Guard tests read the sources, manifests and resources of every module, so a change in any of them must run them again.
    inputs.file(rootProject.file("settings.gradle.kts")).withPropertyName("moduleList").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(fileTree(rootProject.projectDir) {
        include("*/src/main/**", "*/*/src/main/**")
        exclude("**/build/**", "**/.gradle/**")
    }).withPropertyName("moduleSources").withPathSensitivity(PathSensitivity.RELATIVE)
}

val checkMergedManifest by tasks.registering {
    group = "verification"
    description = "Checks merged debug manifest permissions, components, exported flags, authorities, and intent filters against golden file."
    dependsOn("processDebugMainManifest")
    val manifestFile = layout.buildDirectory.file("intermediates/merged_manifest/debug/processDebugMainManifest/AndroidManifest.xml")
    val goldenFile = rootProject.file("core/src/test/resources/repo-rules/merged-manifest.txt")
    val update = providers.gradleProperty("updateMergedManifest").isPresent
    inputs.file(manifestFile).withPropertyName("mergedDebugManifest")
    if (goldenFile.isFile) inputs.file(goldenFile).withPropertyName("mergedManifestGolden")
    doLast {
        val androidNs = "http://schemas.android.com/apk/res/android"
        val doc = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(manifestFile.get().asFile)
        val pkg = doc.documentElement.getAttribute("package")
        val basePkg = pkg.removeSuffix(".dev").removeSuffix(".logs")
        fun norm(v: String): String = if (pkg != basePkg) v.replace(pkg, basePkg) else v

        val lines = mutableListOf<String>()
        listOf("uses-permission", "uses-permission-sdk-23", "permission").forEach { tag ->
            val nodes = doc.getElementsByTagName(tag)
            val entries = (0 until nodes.length).map { i ->
                val el = nodes.item(i) as org.w3c.dom.Element
                "$tag\t${norm(el.getAttributeNS(androidNs, "name"))}"
            }.sorted()
            lines += entries
        }

        val compEntries = listOf("activity", "activity-alias", "service", "receiver", "provider").flatMap { tag ->
            val nodes = doc.getElementsByTagName(tag)
            (0 until nodes.length).map { i ->
                val el = nodes.item(i) as org.w3c.dom.Element
                val rawName = el.getAttributeNS(androidNs, "name")
                val fullName = if (rawName.startsWith(".")) "$basePkg$rawName" else norm(rawName)
                val exported = el.getAttributeNS(androidNs, "exported").ifEmpty { "<unset>" }
                val perm = el.getAttributeNS(androidNs, "permission").takeIf { it.isNotEmpty() }?.let { " perm=${norm(it)}" }.orEmpty()
                val auth = el.getAttributeNS(androidNs, "authorities").takeIf { it.isNotEmpty() }?.let { " auth=${norm(it)}" }.orEmpty()
                val fgs = el.getAttributeNS(androidNs, "foregroundServiceType").takeIf { it.isNotEmpty() }?.let { " fgs=$it" }.orEmpty()

                val metaEls = el.getElementsByTagName("meta-data")
                val metas = (0 until metaEls.length).mapNotNull { mi ->
                    val mEl = metaEls.item(mi) as org.w3c.dom.Element
                    val mName = mEl.getAttributeNS(androidNs, "name").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    val mVal = mEl.getAttributeNS(androidNs, "resource").ifEmpty { mEl.getAttributeNS(androidNs, "value") }
                    if (mVal.isNotEmpty()) "${norm(mName)}=${norm(mVal)}" else norm(mName)
                }.sorted()
                val metaPart = if (metas.isNotEmpty()) " meta=[${metas.joinToString(",")}]" else ""

                val filterEls = el.getElementsByTagName("intent-filter")
                val filters = (0 until filterEls.length).map { fi ->
                    val fEl = filterEls.item(fi) as org.w3c.dom.Element
                    fun attrs(childTag: String, attr: String): List<String> {
                        val list = fEl.getElementsByTagName(childTag)
                        return (0 until list.length).mapNotNull { ci ->
                            (list.item(ci) as org.w3c.dom.Element).getAttributeNS(androidNs, attr).takeIf { it.isNotEmpty() }
                        }.map(::norm).sorted()
                    }
                    val actions = attrs("action", "name")
                    val cats = attrs("category", "name")
                    val schemes = attrs("data", "scheme")
                    val hosts = attrs("data", "host")
                    val mimes = attrs("data", "mimeType")
                    val paths = (attrs("data", "path") + attrs("data", "pathPrefix") + attrs("data", "pathPattern")).sorted()
                    buildList {
                        if (actions.isNotEmpty()) add("a=${actions.joinToString(",")}")
                        if (cats.isNotEmpty()) add("c=${cats.joinToString(",")}")
                        if (schemes.isNotEmpty()) add("s=${schemes.joinToString(",")}")
                        if (hosts.isNotEmpty()) add("h=${hosts.joinToString(",")}")
                        if (mimes.isNotEmpty()) add("m=${mimes.joinToString(",")}")
                        if (paths.isNotEmpty()) add("p=${paths.joinToString(",")}")
                    }.joinToString(" ")
                }.filter { it.isNotEmpty() }.sorted()
                val filterPart = if (filters.isNotEmpty()) " filters=[${filters.joinToString(" | ")}]" else ""
                "$tag\t$fullName\texported=$exported$perm$auth$fgs$metaPart$filterPart"
            }
        }.sorted()
        lines += compEntries

        val rendered = lines.joinToString("\n") + "\n"
        if (update) {
            goldenFile.parentFile.mkdirs()
            goldenFile.writeText(rendered, Charsets.UTF_8)
            logger.lifecycle("Updated ${goldenFile.relativeTo(rootProject.projectDir)} (${lines.size} entries)")
        } else {
            check(goldenFile.isFile) { "Missing ${goldenFile.path}; run :app:checkMergedManifest -PupdateMergedManifest to create it." }
            val expected = goldenFile.readText(Charsets.UTF_8).replace("\r\n", "\n")
            if (expected != rendered) {
                val expSet = expected.lines().filter { it.isNotBlank() }
                val actSet = rendered.lines().filter { it.isNotBlank() }
                val added = actSet - expSet.toSet()
                val removed = expSet - actSet.toSet()
                error(
                    "Merged debug manifest changed!\n" +
                        (if (added.isNotEmpty()) "Added:\n${added.joinToString("\n") { "  + $it" }}\n" else "") +
                        (if (removed.isNotEmpty()) "Removed:\n${removed.joinToString("\n") { "  - $it" }}\n" else "") +
                        "If intentional, run :app:checkMergedManifest -PupdateMergedManifest",
                )
            }
        }
    }
}
tasks.matching { it.name == "assembleDebug" }.configureEach { finalizedBy(checkMergedManifest) }

// The walk through every page of the app takes minutes, so it only runs when asked for: -Pwalk, or -Pwalk=dark,large,rtl,full.
// Add android10 or android17 for the oldest or the newest phone. Those bring their own runtime, and Android 17 needs Java 21.
val walkOnOtherPhone = "android1" in providers.gradleProperty("walk").getOrElse("")
if (!walkOnOtherPhone) tasks.withType<Test>().configureEach { exclude("**/walk/Android1*") }
providers.gradleProperty("walk").orNull?.let { walk ->
    // One configuration each: together, Gradle would keep only the newest of the three.
    val walkRuntimes = listOf(libs.robolectric.sdk29, libs.robolectric.sdk35, libs.robolectric.sdk37)
        .map { phone -> configurations.detachedConfiguration(dependencies.create(phone.get())).apply { isTransitive = false } }
    val syncWalkRuntime = tasks.register<Sync>("syncWalkRuntime") { from(walkRuntimes); into(layout.buildDirectory.dir("walk-runtime")) }
    tasks.withType<Test>().configureEach {
        systemProperty("ezer.walk", walk)
        providers.gradleProperty("walkMinutes").orNull?.let { systemProperty("ezer.walkMinutes", it) }
        if (walkOnOtherPhone) {
            dependsOn(syncWalkRuntime)
            doFirst { systemProperty("robolectric.dependency.dir", syncWalkRuntime.get().destinationDir.path) }
            javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(21) }
        }
    }
}
