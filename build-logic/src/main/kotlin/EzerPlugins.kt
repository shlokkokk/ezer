import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.dsl.CommonExtension
import com.android.build.api.dsl.LibraryExtension
import com.android.build.api.variant.AndroidComponentsExtension
import org.gradle.api.JavaVersion
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.dependencies
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.project
import org.gradle.kotlin.dsl.withType
import org.jetbrains.kotlin.gradle.dsl.KotlinBaseExtension
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile
import java.io.File

private const val MIN_SDK = 29
private const val JVM = 17

private val Project.libs: VersionCatalog get() = extensions.getByType<VersionCatalogsExtension>().named("libs")
private fun Project.lib(name: String) = libs.findLibrary(name).get()

/** SDK levels, Java level and lint rules shared by every Android module. */
private fun Project.android(extension: CommonExtension) {
    extension.compileSdk { version = release(37) { minorApiLevel = 1 } }
    extension.defaultConfig.minSdk = MIN_SDK
    extension.defaultConfig.testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    extension.compileOptions.sourceCompatibility = JavaVersion.VERSION_17
    extension.compileOptions.targetCompatibility = JavaVersion.VERSION_17
    // One rule file for all modules. A baseline exists only where old issues were frozen.
    // A pull request lints only the code of the app: -PlintTests=false.
    extension.lint.ignoreTestSources = providers.gradleProperty("lintTests").orNull == "false"
    extension.lint.lintConfig = rootProject.file("app/lint.xml")
    file("lint-baseline.xml").takeIf { it.isFile }?.let { extension.lint.baseline = it }
    extensions.configure<KotlinBaseExtension> { jvmToolchain(JVM) }
    testsSeeInternals()
}

/**
 * Tests may use `internal` names of the Android modules they are built on, so nothing has to become public for a test.
 * App and feature code may not. `:core` stays closed, as it always was.
 */
private fun Project.testsSeeInternals() {
    val root = rootDir.path + File.separator
    val core = rootDir.resolve("core").path + File.separator
    tasks.withType<KotlinCompile>().matching { it.name.endsWith("TestKotlin") }.configureEach {
        friendPaths.from(libraries.filter { it.path.startsWith(root) && !it.path.startsWith(core) })
    }
}

/** `:feature:task` is `S.task`. Two modules below the features have the same last word, and one name can be there only once. */
internal fun textsName(path: String): String = when (path) {
    ":task", ":voice" -> path.drop(1) + "_engine"
    else -> path.substringAfterLast(':')
}

/** A module with a `strings/en.yaml` gets its texts as Kotlin. */
private fun Project.typedStrings() {
    val english = layout.projectDirectory.file("strings/en.yaml")
    if (!english.asFile.isFile) return
    val generate = tasks.register("generateStrings", GenerateStrings::class.java) {
        group = "build"
        description = "Turns strings/en.yaml into Kotlin."
        texts.set(english)
        packs.from(rootProject.fileTree("app/src/main/assets/languages"))
        module.set(textsName(this@typedStrings.path))
    }
    extensions.getByType(AndroidComponentsExtension::class.java).onVariants { variant ->
        variant.sources.kotlin?.addGeneratedSourceDirectory(generate, GenerateStrings::folder)
        variant.sources.assets?.addGeneratedSourceDirectory(generate, GenerateStrings::assets)
        variant.sources.res?.addGeneratedSourceDirectory(generate, GenerateStrings::resources)
    }
}

private fun Project.unitTests() = dependencies {
    add("testImplementation", lib("junit"))
    add("testImplementation", lib("kotlinx-coroutines-test"))
    add("testImplementation", testFixtures(project(":core")))
}

class AndroidApplicationPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("com.android.application")
        extensions.configure<ApplicationExtension> {
            android(this)
            defaultConfig.targetSdk = 35
        }
        unitTests()
        typedStrings()
    }
}

/** A module below the app. The app's `perf` and `logs` builds use its `release` variant through `matchingFallbacks`. */
class AndroidLibraryPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("com.android.library")
        extensions.configure<LibraryExtension> { android(this) }
        unitTests()
        typedStrings()
    }
}

/** A library with screens and injected objects. */
class AndroidFeaturePlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        listOf("ezer.android.library", "ezer.compose", "ezer.hilt").forEach(pluginManager::apply)
        dependencies { add("implementation", project(":core")) }
    }
}

class ComposePlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("org.jetbrains.kotlin.plugin.compose")
        extensions.getByType<CommonExtension>().buildFeatures.compose = true
        dependencies {
            add("implementation", platform(lib("compose-bom")))
            add("implementation", lib("compose-ui"))
            add("implementation", lib("compose-material3"))
        }
    }
}

class HiltPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        listOf("com.google.devtools.ksp", "com.google.dagger.hilt.android").forEach(pluginManager::apply)
        dependencies {
            add("implementation", lib("hilt-android"))
            add("ksp", lib("hilt-compiler"))
            // Hilt brings a version that cannot read classes of our newer Kotlin. Build time only, not in the app.
            add("ksp", lib("kotlin-metadata"))
        }
    }
}

class JvmLibraryPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("org.jetbrains.kotlin.jvm")
        extensions.configure<KotlinBaseExtension> { jvmToolchain(JVM) }
        dependencies { add("testImplementation", lib("junit")) }
    }
}
