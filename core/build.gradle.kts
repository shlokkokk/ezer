import com.google.protobuf.gradle.*

plugins {
    alias(libs.plugins.protobuf)
    id("ezer.jvm.library")
    alias(libs.plugins.kotlin.serialization)
    `java-test-fixtures`
}

val traceSchemas by configurations.creating { isTransitive = false }
val extractTraceSchemas by tasks.registering(Sync::class) {
    from({ zipTree(traceSchemas.singleFile) }) {
        include("opentelemetry/proto/common/v1/common.proto", "opentelemetry/proto/resource/v1/resource.proto",
            "opentelemetry/proto/trace/v1/trace.proto", "opentelemetry/proto/collector/trace/v1/trace_service.proto")
    }
    into(layout.buildDirectory.dir("trace-schemas"))
}
sourceSets.main { proto.srcDir(extractTraceSchemas) }
protobuf {
    protoc { artifact = "com.google.protobuf:protoc:${libs.versions.protobuf.get()}" }
    generateProtoTasks {
        all().configureEach { builtins { named("java") { option("lite") } } }
    }
}

dependencies {
    implementation(libs.protobuf.lite)
    traceSchemas(libs.otel.proto)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.commons.compress)
    implementation(libs.snakeyaml.engine)
    implementation(libs.jsoup)
    implementation(libs.commonmark)
    implementation(libs.commonmark.ext.gfm.tables)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.conscrypt.openjdk.uber)
    testFixturesImplementation(libs.junit)
    testImplementation(libs.sqlite.jdbc)
    testFixturesImplementation(libs.sqlite.jdbc)
    testFixturesImplementation(libs.kotlinx.serialization.json)
    testFixturesImplementation(libs.kotlinx.coroutines.core)
    testFixturesImplementation(libs.okhttp)
    testFixturesImplementation(libs.snakeyaml.engine)
}

val knowledgeIndex by tasks.registering(JavaExec::class) {
    val resources = file("src/main/resources")
    val out = layout.buildDirectory.dir("generated/knowledge-index")
    inputs.dir(resources.resolve("knowledge")).withPropertyName("knowledge")
    inputs.dir(resources.resolve("skills")).withPropertyName("skills")
    outputs.dir(out)
    classpath = sourceSets.main.get().output.classesDirs + configurations.runtimeClasspath.get()
    mainClass.set("com.shlok.ezer.core.learn.knowledge.KnowledgeIndex")
    argumentProviders.add(CommandLineArgumentProvider {
        listOf(resources.absolutePath, out.get().file("knowledge/index.json").asFile.absolutePath)
    })
}
sourceSets.main { resources.srcDir(knowledgeIndex) }

val updateReadme by tasks.registering(JavaExec::class) {
    group = "documentation"
    description = "Regenerates the sections between generated markers in README.md"
    classpath = sourceSets["testFixtures"].runtimeClasspath
    mainClass.set("com.shlok.ezer.core.docs.ReadmeSections")
    args(rootProject.projectDir.absolutePath)
    outputs.upToDateWhen { false }
}

val translate by tasks.registering(JavaExec::class) {
    group = "documentation"
    description = "Writes a language pack with a model: -Planguage=hi -Purl=<service> -Pmodel=<name>, key in EZER_TRANSLATE_KEY; -Planguage=qps makes a test language"
    classpath = sourceSets["testFixtures"].runtimeClasspath
    mainClass.set("com.shlok.ezer.core.translate.TranslateRepoKt")
    args("root=${rootProject.projectDir.absolutePath}", "build=${layout.buildDirectory.dir("languages").get().asFile.absolutePath}")
    listOf("language", "url", "model").forEach { name -> providers.gradleProperty(name).orNull?.let { args("$name=$it") } }
    outputs.upToDateWhen { false }
}

val chatgptCheck by sourceSets.creating {
    compileClasspath += sourceSets.main.get().output
    runtimeClasspath += sourceSets.main.get().output
}
configurations[chatgptCheck.implementationConfigurationName].extendsFrom(configurations.implementation.get())
configurations[chatgptCheck.runtimeOnlyConfigurationName].extendsFrom(configurations.runtimeOnly.get())

val chatgptSignInCheck by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Runs the app's ChatGPT sign-in flow against OpenAI; -Ptimeout=<seconds> -Pmodel=<slug> -Pkeep"
    classpath = chatgptCheck.runtimeClasspath
    mainClass.set("com.shlok.ezer.core.model.chatgpt.check.ChatGptSignInCheckKt")
    args(listOfNotNull(
        providers.gradleProperty("timeout").orNull?.let { "--timeout=$it" },
        providers.gradleProperty("model").orNull?.let { "--model=$it" },
        if (providers.gradleProperty("keep").isPresent) "--keep" else null,
    ))
    outputs.upToDateWhen { false }
}

val repoTestClasses = listOf(
    "**/core/DocsConsistencyTest*",
    "**/core/RepoRulesTest*",
    "**/core/RepoSourcesTest*",
    "**/core/DurableSavesTest*",
    "**/core/FileLengthTest*",
    "**/core/SingleStoreTest*",
    "**/core/TypeScaleTest*",
    "**/core/NamedFieldsTest*",
    "**/core/HiddenScreensTest*",
    "**/core/AskFirstTest*",
    "**/docs/ReadmeSectionsTest*",
    "**/docs/UiPagesDocumentedTest*",
    "**/translate/LanguagePacksInRepoTest*",
    "**/capability/PackageDependencyTest*",
    "**/capability/ModuleDependencyTest*",
    "**/action/SingleEntryTest*",
    "**/prompt/RegexPortabilityTest*",
    "**/general/MemoryRequestsTest*",
    "**/eval/TaskSetTest*",
    "**/eval/RescoreEvalRun*",
)

val repoTest by tasks.registering(Test::class) {
    group = "verification"
    description = "Consistency tests across repo docs, README, app sources and the eval task set"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.main.get().output + sourceSets.test.get().runtimeClasspath
    include(repoTestClasses)
    inputs.dir(rootProject.file("eval")).withPropertyName("evalTasks")
    inputs.files(rootProject.file("README.md"), rootProject.file("tools/sandbox/README.md"), rootProject.file("settings.gradle.kts")).withPropertyName("docsFiles")
    inputs.dir(rootProject.file("docs")).withPropertyName("docsDir")
    inputs.files(fileTree(rootProject.projectDir) {
        include("*/src/**", "*/*/src/**", "*/build.gradle.kts", "*/*/build.gradle.kts")
        exclude("**/build/**", "**/.gradle/**")
    }).withPropertyName("moduleSources")
    inputs.dir(rootProject.file("licenses")).withPropertyName("licenses")
    inputs.files(fileTree(rootProject.projectDir) { include("companions/**", "tools/**", "plugins/**"); exclude("**/build/**", "**/node_modules/**", "**/__pycache__/**") })
        .withPropertyName("otherSources")
    rootProject.file(".git/index").takeIf { it.isFile }?.let { inputs.file(it).withPropertyName("gitIndex") }
    mustRunAfter(updateReadme)
}

tasks.test {
    exclude("**/RemoteCliContractTest*")
    exclude("**/RelayGatewayIntegrationTest*")
    exclude(repoTestClasses)
    dependsOn(repoTest)
    classpath = sourceSets.main.get().output + classpath
    mustRunAfter(updateReadme)
    // A CI machine only runs this; on a computer in use, half of it stays free.
    maxParallelForks = if (providers.environmentVariable("GITHUB_ACTIONS").isPresent) 4 else 2
    systemProperty("ezer.snapshotDir", file("src/test/resources/loop-snapshots").absolutePath)
    systemProperty("ezer.promptSurfaceDir", file("src/test/resources/prompt-surface").absolutePath)
    val updateSnapshots = project.hasProperty("updateSnapshots")
    inputs.property("updateSnapshots", updateSnapshots)
    if (updateSnapshots) {
        systemProperty("ezer.updateSnapshots", "true")
        outputs.upToDateWhen { false }
    }
}

val relayGatewayBinary = tasks.register<Exec>("relayGatewayBinary") {
    group = "verification"
    description = "Builds the self-hosted remote MCP gateway for cross-language integration tests"
    val output = layout.buildDirectory.file("relay-check/ezer-relay")
    workingDir(rootProject.file("companions/relay"))
    inputs.files(fileTree(rootProject.file("companions/relay")) { include("*.go", "go.mod", "go.sum", "web/**") })
    outputs.file(output)
    environment("GOCACHE", rootProject.layout.buildDirectory.dir("go-cache").get().asFile.absolutePath)
    doFirst { output.get().asFile.parentFile.mkdirs() }
    commandLine("go", "build", "-trimpath", "-o", output.get().asFile.absolutePath, ".")
}

tasks.register<Test>("relayTest") {
    group = "verification"
    description = "Connects the real Go gateway to the Kotlin phone tunnel to verify the full remote CLI / MCP path"
    dependsOn(relayGatewayBinary)
    inputs.file(layout.buildDirectory.file("relay-check/ezer-relay")).withPropertyName("relayGatewayBinary")
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    include("**/RelayGatewayIntegrationTest*")
    systemProperty("ezer.relayBinary", layout.buildDirectory.file("relay-check/ezer-relay").get().asFile.absolutePath)
}

val cliContractTest by tasks.registering(Test::class) {
    group = "verification"
    description = "Runs the real Python CLI against the Kotlin task API and checks it only uses /api/v1"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.main.get().output + sourceSets.test.get().runtimeClasspath
    include("**/RemoteCliContractTest*")
    inputs.dir(rootProject.file("companions/ezer/scripts"))
    systemProperty("ezer.python", providers.gradleProperty("ezerPython").getOrElse("python3"))
}

val cliTest by tasks.registering(Exec::class) {
    group = "verification"
    description = "CLI process, fake ADB, standalone skill and real HTTP contract tests (Python 3.10+)"
    dependsOn(cliContractTest)
    workingDir(rootProject.projectDir)
    commandLine(providers.gradleProperty("ezerPython").getOrElse("python3"), "-m", "unittest", "discover", "-s", "companions/ezer/tests", "-v")
}
