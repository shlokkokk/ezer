plugins {
    id("ezer.android.library")
    id("ezer.compose")
    id("ezer.screen-tests")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.shlok.ezer.task"
    testFixtures { enable = true }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":platform"))
    implementation(project(":contracts"))
    implementation(project(":design"))
    implementation(project(":data"))
    implementation(project(":device"))
    implementation(libs.androidx.core)
    implementation(libs.androidx.webkit)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    testFixturesImplementation(project(":core"))
    testFixturesImplementation(libs.kotlinx.coroutines.android)
    testFixturesImplementation(platform(libs.compose.bom))
    testFixturesImplementation(libs.compose.ui)
    testImplementation(testFixtures(project(":platform")))
    testImplementation(testFixtures(project(":device")))
    testImplementation(libs.okhttp.mockwebserver)
}
