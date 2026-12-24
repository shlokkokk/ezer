import com.android.build.api.dsl.CommonExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.Sync
import org.gradle.api.tasks.testing.Test
import org.gradle.kotlin.dsl.dependencies
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.register
import org.gradle.kotlin.dsl.withType

/**
 * Unit tests that draw real screens on the computer, tap them and compare pictures. Such tests belong in `src/testDebug`.
 * Record new pictures with `-PrecordUiSnapshots`, on Linux only: text is drawn differently elsewhere.
 */
class ScreenTestsPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
        fun lib(name: String) = libs.findLibrary(name).get()
        extensions.getByType<CommonExtension>().testOptions.unitTests.isIncludeAndroidResources = true

        // Robolectric downloads its Android runtime while a test runs. Taking it from Gradle keeps it in the build cache.
        val runtime = configurations.create("robolectricRuntime") { isTransitive = false }
        val syncRuntime = tasks.register<Sync>("syncRobolectricRuntime") {
            from(runtime)
            into(layout.buildDirectory.dir("robolectric"))
        }
        dependencies {
            add("debugImplementation", lib("compose-ui-test-manifest"))
            add("testImplementation", platform(lib("compose-bom")))
            add("testImplementation", lib("compose-ui-test-junit4"))
            add("testImplementation", lib("robolectric"))
            add("testImplementation", lib("roborazzi"))
            add("testImplementation", lib("roborazzi-compose"))
            add(runtime.name, lib("robolectric-sdk35"))
        }

        tasks.withType<Test>().configureEach {
            dependsOn(syncRuntime)
            val record = providers.gradleProperty("recordUiSnapshots").isPresent
            val snapshots = layout.projectDirectory.dir("src/testDebug/snapshots")
            inputs.dir(snapshots).withPropertyName("uiSnapshots").withPathSensitivity(PathSensitivity.RELATIVE).optional()
            inputs.property("recordUiSnapshots", record)
            systemProperty("robolectric.offline", "true")
            systemProperty("robolectric.dependency.dir", layout.buildDirectory.dir("robolectric").get().asFile.path)
            systemProperty("ezer.uiSnapshotDir", snapshots.asFile.path)
            systemProperty("roborazzi.test.record", record.toString())
            systemProperty("roborazzi.test.verify", (!record).toString())
            systemProperty("roborazzi.compare.output.dir", layout.buildDirectory.dir("reports/ui-snapshots").get().asFile.path)
            if (record) outputs.upToDateWhen { false }
        }
    }
}
