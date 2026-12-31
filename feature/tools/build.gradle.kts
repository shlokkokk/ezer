plugins {
    id("ezer.android.library")
    id("ezer.compose")
    id("ezer.screen-tests")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.shlok.ezer.feature.tools"
}

dependencies {
    implementation(project(":core"))
    implementation(project(":platform"))
    implementation(project(":contracts"))
    implementation(project(":design"))
    implementation(project(":data"))
    implementation(project(":device"))
    implementation(project(":task"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core)
    implementation(libs.androidx.webkit)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.commonmark)
    implementation(libs.commonmark.ext.gfm.strikethrough)
    implementation(libs.commonmark.ext.gfm.tables)
    implementation(libs.commonmark.ext.gfm.tables)
    implementation(libs.commonmark.ext.gfm.strikethrough)
    testImplementation(testFixtures(project(":platform")))
    testImplementation(testFixtures(project(":design")))
    testImplementation(testFixtures(project(":device")))
    testImplementation(testFixtures(project(":task")))
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(project(":voice"))
    testImplementation(testFixtures(project(":voice")))
}
