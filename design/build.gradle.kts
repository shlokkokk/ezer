plugins {
    id("ezer.android.library")
    id("ezer.compose")
}

android {
    namespace = "com.shlok.ezer.design"
    testOptions.unitTests.isIncludeAndroidResources = true
}

// Robolectric downloads its Android runtime while a test runs. Taking it from Gradle keeps it in the build cache.
val robolectricRuntime: Configuration by configurations.creating { isTransitive = false }
val syncRobolectricRuntime by tasks.registering(Sync::class) {
    from(robolectricRuntime)
    into(layout.buildDirectory.dir("robolectric"))
}

dependencies {
    implementation(project(":core"))
    implementation(project(":platform"))
    implementation(project(":contracts"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.window)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.commonmark)
    implementation(libs.commonmark.ext.gfm.tables)
    implementation(libs.commonmark.ext.gfm.strikethrough)
    implementation(libs.zxing.core)

    debugImplementation(libs.compose.ui.test.manifest)
    testImplementation(testFixtures(project(":platform")))
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    robolectricRuntime(libs.robolectric.sdk35)
}

// Pictures of the component gallery. Record new ones with -PrecordUiSnapshots, on Linux only: text is drawn differently elsewhere.
tasks.withType<Test>().configureEach {
    dependsOn(syncRobolectricRuntime)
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
